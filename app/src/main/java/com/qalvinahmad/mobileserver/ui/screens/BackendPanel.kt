package com.qalvinahmad.mobileserver.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.BackendManager
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

/** Address, keys, Studio and on/off switch of the backend, shown in its runtime card. */
@Composable
fun BackendPanel(controller: ServerController) {
    val context = LocalContext.current
    val backend by controller.backend.state.collectAsStateWithLifecycle()
    val server by controller.state.collectAsStateWithLifecycle()
    val running = server.services.any { it.id == "backend" && it.status == SvcStatus.RUNNING }

    Column {
        Spacer(Modifier.height(8.dp))
        Text(
            "http://${server.localIp ?: "127.0.0.1"}:${BackendManager.PORT}",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
        )
        Text(
            "Use this address and the anon key in your app. The service key skips all access rules, so keep it on servers.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppTextButton(onClick = { copy(context, "Anon key", backend.anonKey, secret = false) }) {
                Text("Copy anon key", color = Accent)
            }
            AppTextButton(onClick = { copy(context, "Service key", backend.serviceKey, secret = true) }) {
                Text("Copy service key", color = Accent)
            }
        }
        if (running) {
            AppButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(controller.backend.studioUrl())))
                    }
                },
            ) {
                Text("Open Studio")
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Run with the server", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Text(
                    "Other devices on this network can reach port ${BackendManager.PORT}; the keys decide what they may do.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = backend.enabled,
                onCheckedChange = { controller.setBackendEnabled(it) },
                modifier = Modifier.semantics { contentDescription = "Run the backend with the server" },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AccentInk,
                    checkedTrackColor = Accent,
                    uncheckedThumbColor = TextSecondary,
                    uncheckedTrackColor = SurfaceRaised,
                ),
            )
        }
    }
}

internal fun copy(context: Context, label: String, value: String, secret: Boolean) {
    val clip = ClipData.newPlainText(label, value)
    if (secret) {
        // Hides the value in the clipboard preview of Android 13 and newer.
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
