package com.claudevision.app

import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.claudevision.app.ui.VisionClaudeApp
import com.claudevision.app.ui.VisionClaudeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            VisionClaudeTheme {
                VisionClaudeApp()
            }
        }
    }
}
