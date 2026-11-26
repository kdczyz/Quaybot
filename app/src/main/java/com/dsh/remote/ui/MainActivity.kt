package com.dsh.remote.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import com.dsh.remote.SshKeyStore
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ssh.KnownHostsStore
import com.dsh.remote.ui.screens.GatewayApp
import com.dsh.remote.ui.screens.chat.DshTheme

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
                Surface {
                    GatewayApp(vm = vm)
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
