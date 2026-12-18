package com.dsh.remote.ui

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import com.dsh.remote.SshKeyStore
import com.dsh.remote.localdsh.LocalDshService
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ssh.KnownHostsStore
import com.dsh.remote.ui.screens.GatewayApp
import com.dsh.remote.ui.screens.chat.DshTheme
import com.dsh.remote.ui.screens.chat.FullscreenOverlayController
import com.dsh.remote.ui.screens.chat.LocalFullscreenOverlayController
import com.dsh.remote.ui.screens.chat.ThinkingEffectPrefs

/** 空点击反馈：不绘制任何按压效果，用于全局取消灰色涟漪。 */
private object NoRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = NoRippleNode()
    override fun hashCode(): Int = System.identityHashCode(this)
    override fun equals(other: Any?): Boolean = other === this

    // 必须是 class（每次 create 返回新实例）：Modifier.Node 有生命周期与 parent/coordinator 状态，
    // 单例复用会被多个 clickable 同时 attach → IllegalStateException 闪退。
    private class NoRippleNode : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            drawContent()
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var vm: GatewayViewModel

    private val requestNotificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (::vm.isInitialized) {
                vm.refreshNotificationPermission()
            }
        }

    /** 供设置页主动请求通知权限；若系统不再弹窗或 < Android 13，则跳转系统通知设置页。 */
    fun requestNotificationPermissionOrOpenSettings() {
        if (DshNotificationManager.hasNotificationPermission(this)) {
            if (::vm.isInitialized) vm.refreshNotificationPermission()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val askedBefore = DshNotificationManager.hasRequestedPermissionOnce(this)
            val canShowRationale = shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            if (!askedBefore || canShowRationale) {
                DshNotificationManager.markPermissionRequested(this)
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        DshNotificationManager.openSystemNotificationSettings(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 冒烟闪退诊断：未捕获异常完整堆栈落盘到 files/crash/，下次闪退可直接读取定位。
        CrashLogger.install(applicationContext)
        // 开发者包专用：把 logcat 实时回传开发机（仅 debuggable 构建生效，正式包为空操作）。
        // 端点可用 `adb shell am start -e devlog_endpoint http://IP:8799 ...` 覆盖。
        com.dsh.remote.dev.DevLogUploader.startIfEnabled(this, intent)
        SshKeyStore.init(this)
        SshKeyStore.cleanupTemps()
        KnownHostsStore.init(this)
        ThinkingEffectPrefs.init(this)
        DshNotificationManager.ensureChannels(this)
        enableEdgeToEdge()

        // 应用从后台回到前台：主动触发网关链路自愈（WebSocket/SSH/cookie），
        // 退后台/熄屏时立即落盘未结算卡片与对话缓存，并按需挂载后台连接保活服务。
        vm = ViewModelProvider(this)[GatewayViewModel::class.java]
        // 冷启动经 GitHub 深链打开时，intent 在 onCreate 里，需主动处理一次。
        vm.handleNotificationIntent(intent)
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.onAppResumed()
                Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
                else -> Unit
            }
        })

        // 首次启动时在 Android 13+ 自动申请通知权限，确保任务完成/报错/中断/审批/提问均可及时送达
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !DshNotificationManager.hasNotificationPermission(this) &&
            !DshNotificationManager.hasRequestedPermissionOnce(this)
        ) {
            DshNotificationManager.markPermissionRequested(this)
            requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // 处理通过点击系统通知冷启动进入指定会话
        vm.handleNotificationIntent(intent)

        // 主题预置：在进入组合之前先算好全局调色板。
        // 组合函数体里绝不能写 Compose 状态（DshTheme.palette 是全局 snapshot state），
        // 否则系统深色/浅色切换触发重组时会出现「组合期状态被并发修改」，表现为 App 闪退。
        DshTheme.apply(vm.uiPrefs, isSystemDarkNow())
        com.dsh.remote.device.DeviceControlOverlay.setAppearancePreference(vm.uiPrefs.appearance)
        com.dsh.remote.device.DeviceControlOverlay.setAppInForeground(this, true)

        setContent {
            // 跟随系统：uiMode 已声明在 AndroidManifest 的 configChanges 中，
            // 系统切深浅色时 Activity 不重建（不再闪一下/闪退），Compose 通过 LocalConfiguration
            // 感知配置变化就地重组，本行随即可拿到新的系统深色状态。
            val sysDark = isSystemInDarkTheme()
            val prefs = vm.uiPrefs
            // 组合提交后再把调色板写回全局状态：BgBlack / TextWhite / SurfaceWhite 等颜色读取点
            // 下一帧统一换色，既有确定顺序，也不会在组合期改状态（组合期写状态正是闪退的根因）。
            SideEffect {
                DshTheme.apply(prefs, sysDark)
                com.dsh.remote.device.DeviceControlOverlay.setAppearancePreference(prefs.appearance)
            }
            // MaterialTheme 与自绘颜色都只读这一份全局调色板，换肤因此是一次原子翻转，
            // 不会出现「背景已变深、文字还是浅色」的中间帧。
            val palette = DshTheme.palette
            // 系统栏图标（时间/电量/手势条）跟着界面深浅色走：深色界面用亮图标，浅色用暗图标。
            LaunchedEffect(palette.isLight) { applySystemBarAppearance(palette.isLight) }
            val colorScheme = DshTheme.colorSchemeFor(palette)
            MaterialTheme(colorScheme = colorScheme) {
                val fullscreenOverlayController = remember { FullscreenOverlayController() }
                // 全局取消灰色点击涟漪反馈：切换主机、按钮、列表等所有可点击组件统一无 ripple。
                // 同时提供根级全屏浮层宿主，让 BOT 虚拟屏全屏直接渲染在 Activity 的 edge-to-edge
                // 物理全屏窗口上，横竖屏均以纯黑边 100% 铺满整个屏幕。
                CompositionLocalProvider(
                    LocalIndication provides NoRippleIndication,
                    LocalFullscreenOverlayController provides fullscreenOverlayController,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            GatewayApp(vm = vm)
                        }
                        fullscreenOverlayController.content?.invoke()
                    }
                    if (vm.localDshControlDialogVisible) {
                        val stats = LocalDshService.latestStats
                        AlertDialog(
                            onDismissRequest = { vm.dismissLocalDshControlDialog() },
                            title = { Text("本机 DSH 正在后台运行") },
                            text = {
                                Text(
                                    buildString {
                                        if (stats != null) {
                                            append("主机 ${stats.hostName}\n")
                                            append("CPU ${stats.cpuPercent}% · 内存 ${stats.memorySummary}\n")
                                            append("网络 ${stats.networkSummary}\n\n")
                                        }
                                        append("是否关闭本机 DSH？关闭后将停止后台进程与前台保活服务。")
                                    },
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = { vm.stopLocalDshFromNotification() }) {
                                    Text("关闭本机 DSH")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { vm.dismissLocalDshControlDialog() }) {
                                    Text("取消")
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    /** 非组合环境（onCreate 预置主题）读取系统深色状态：uiMode 的 night 位。 */
    private fun isSystemDarkNow(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /**
     * 统一设置系统栏图标的明暗（edge-to-edge 下状态栏/导航栏背景透明，只由图标颜色表达深浅）。
     * 深浅色切换不再重建 Activity，所以这里必须在每次界面变色时主动同步一次。
     */
    private fun applySystemBarAppearance(light: Boolean) {
        runCatching {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = light
            controller.isAppearanceLightNavigationBars = light
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::vm.isInitialized) {
            vm.handleNotificationIntent(intent)
        }
    }
}
