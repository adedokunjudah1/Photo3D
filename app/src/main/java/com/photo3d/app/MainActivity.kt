package com.photo3d.app

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.photo3d.app.depth.DepthEngine
import com.photo3d.app.ui.Photo3DScreen
import com.photo3d.app.ui.theme.Photo3DTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        val startedAt = SystemClock.elapsedRealtime()
        // Keep the splash screen up while the depth model loads, but never longer than 4 s.
        splash.setKeepOnScreenCondition {
            !DepthEngine.ready && SystemClock.elapsedRealtime() - startedAt < 4_000L
        }

        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DepthEngine.warmUp(this)
        setContent {
            Photo3DTheme {
                Photo3DScreen()
            }
        }
    }
}
