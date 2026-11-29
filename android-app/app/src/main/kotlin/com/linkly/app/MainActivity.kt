package com.linkly.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.linkly.app.net.LinklyTransportManager
import com.linkly.app.ui.home.LinklyAppRoot
import com.linkly.app.ui.theme.LinklyTheme

class MainActivity : ComponentActivity() {
    private lateinit var transportManager: LinklyTransportManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        transportManager = LinklyTransportManager(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            LinklyTheme(darkTheme = true) {
                LinklyAppRoot(transportManager = transportManager)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        transportManager.sendReleaseAll()
    }

    override fun onDestroy() {
        transportManager.disconnect()
        super.onDestroy()
    }
}
