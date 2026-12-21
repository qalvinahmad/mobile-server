package com.qalvinahmad.mobileserver

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.AppRoot
import com.qalvinahmad.mobileserver.ui.screens.LockScreen
import com.qalvinahmad.mobileserver.ui.theme.MobileServerTheme

class MainActivity : ComponentActivity() {
    private var locked by mutableStateOf(false)
    private var hiddenAt = 0L
    private var prompting = false

    private val controller get() = (application as MobileServerApp).controller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app draws its own bar backgrounds, so no contrast scrim is needed.
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val controller = controller
        locked = controller.settings.appLock && secure()
        setContent {
            MobileServerTheme {
                if (locked) LockScreen { unlock() } else AppRoot(controller)
            }
        }
        controller.resumeInterrupted()
        handleIntent(intent, controller)
    }

    override fun onStart() {
        super.onStart()
        val away = hiddenAt > 0 && SystemClock.elapsedRealtime() - hiddenAt > RELOCK_MS
        if (controller.settings.appLock && away && secure()) locked = true
        if (locked) unlock()
    }

    override fun onStop() {
        super.onStop()
        hiddenAt = SystemClock.elapsedRealtime()
    }

    private fun secure() = getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Fingerprint, face or the screen lock, whichever the phone has. */
    private fun unlock() {
        if (prompting) return
        if (!secure()) {
            locked = false
            return
        }
        val builder = BiometricPrompt.Builder(this)
            .setTitle("Unlock Mobile Server")
            .setSubtitle("The app controls your server.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        prompting = true
        builder.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                prompting = false
                locked = false
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                prompting = false
            }
        })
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

    companion object {
        private const val RELOCK_MS = 60_000L
    }
}
