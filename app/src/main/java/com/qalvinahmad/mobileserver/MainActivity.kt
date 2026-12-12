package com.qalvinahmad.mobileserver

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.AppRoot
import com.qalvinahmad.mobileserver.ui.theme.MobileServerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app draws its own bar backgrounds, so no contrast scrim is needed.
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val controller = (application as MobileServerApp).controller
        setContent {
            MobileServerTheme {
                AppRoot(controller)
            }
        }
        controller.resumeInterrupted()
        handleIntent(intent, controller)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent, (application as MobileServerApp).controller)
    }

    /**
     * Test hooks used from adb. Debug builds only: the activity is exported, so in a release
     * any other app on the phone could start the server or an install this way.
     */
    private fun handleIntent(intent: Intent?, controller: ServerController) {
        if (intent == null || !BuildConfig.DEBUG) return
        if (intent.getBooleanExtra("autoInstall", false)) controller.installRootfs()
        if (intent.getBooleanExtra("autoStack", false)) {
            controller.installStack(intent.getBooleanExtra("maria", false))
        }
        if (intent.getBooleanExtra("autoStart", false)) controller.startAll()
    }
}
