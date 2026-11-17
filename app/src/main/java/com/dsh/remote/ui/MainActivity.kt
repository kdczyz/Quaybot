package com.dsh.remote.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import com.dsh.remote.SshKeyStore
import com.dsh.remote.ui.screens.GatewayApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SshKeyStore.init(this)
        enableEdgeToEdge()

        // 应用从后台回到前台：主动触发网关链路自愈（WebSocket/SSH/cookie），
        // 否则退后台再回来时连接是假的，发消息和切会话都会超时。
        val vm: GatewayViewModel = ViewModelProvider(this)[GatewayViewModel::class.java]
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onAppResumed()
        })

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface {
                    GatewayApp(vm = vm)
                }
            }
        }
    }
}
