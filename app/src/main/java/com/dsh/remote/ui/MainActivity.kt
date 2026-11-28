package com.dsh.remote.ui

import android.Manifest
import android.content.Intent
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import com.dsh.remote.SshKeyStore
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ssh.KnownHostsStore
import com.dsh.remote.ui.screens.GatewayApp
import com.dsh.remote.ui.screens.chat.DshTheme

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
        SshKeyStore.init(this)
        SshKeyStore.cleanupTemps()
        KnownHostsStore.init(this)
        DshNotificationManager.ensureChannels(this)
        enableEdgeToEdge()

        // 应用从后台回到前台：主动触发网关链路自愈（WebSocket/SSH/cookie），
        // 退后台/熄屏时立即落盘未结算卡片与对话缓存，并按需挂载后台连接保活服务。
        vm = ViewModelProvider(this)[GatewayViewModel::class.java]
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

        setContent {
            val sysDark = isSystemInDarkTheme()
            val prefs = vm.uiPrefs
            DshTheme.apply(prefs, sysDark)
            LaunchedEffect(prefs, sysDark) {
                DshTheme.apply(prefs, sysDark)
            }
            val colorScheme = if (DshTheme.isLight) lightColorScheme() else darkColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                // 全局取消灰色点击涟漪反馈：切换主机、按钮、列表等所有可点击组件统一无 ripple。
                // 自实现空 Indication：不绘制任何按压效果，覆盖 Material3 默认的灰块涟漪。
                CompositionLocalProvider(LocalIndication provides NoRippleIndication) {
                    Surface {
                        GatewayApp(vm = vm)
                    }
                }
            }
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
