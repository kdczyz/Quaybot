package com.dsh.remote.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import com.dsh.remote.ssh.KnownHostsStore
import com.dsh.remote.ui.screens.GatewayApp
import com.dsh.remote.ui.screens.chat.DshTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SshKeyStore.init(this)
        SshKeyStore.cleanupTemps()
        KnownHostsStore.init(this)
        enableEdgeToEdge()

        // 应用从后台回到前台：主动触发网关链路自愈（WebSocket/SSH/cookie），
        // 退后台/熄屏时立即落盘未结算卡片与对话缓存，保证重启 App 不丢失待操作卡片。
        val vm: GatewayViewModel = ViewModelProvider(this)[GatewayViewModel::class.java]
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.onAppResumed()
                Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
                else -> Unit
            }
        })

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
}
