package com.qalvinahmad.mobileserver.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.JevManager
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

/** API keys and on/off switch of the Jev browser agent, shown in its runtime card. */
@Composable
fun JevPanel(controller: ServerController) {
    val context = LocalContext.current
    val jev by controller.jev.state.collectAsStateWithLifecycle()
    val server by controller.state.collectAsStateWithLifecycle()
    val running = server.services.any { it.id == "jev" && it.status == SvcStatus.RUNNING }
    var typesafe by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Column {
        Spacer(Modifier.height(8.dp))
        Field(
            value = typesafe,
            onValueChange = { typesafe = it.trim() },
            label = "TypeSafe API key",
            placeholder = if (jev.typesafeKeySet) "Saved. Paste a new one to replace it." else "From typesafe.ai",
            secret = true,
        )
        Spacer(Modifier.height(10.dp))
        Field(
            value = text,
            onValueChange = { text = it.trim() },
            label = "Text model API key",
            placeholder = if (jev.textKeySet) "Saved. Paste a new one to replace it." else "OpenRouter key",
            secret = true,
        )
        Spacer(Modifier.height(10.dp))
        Row {
            AppButton(
                onClick = {
                    message = controller.saveJevKeys(typesafe, text) ?: "Keys saved."
                    typesafe = ""
                    text = ""
                },
                enabled = typesafe.isNotBlank() || text.isNotBlank(),
            ) {
                Text("Save keys")
            }
            if (running) {
                Spacer(Modifier.weight(1f))
                AppButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:${JevManager.PORT}")),
                            )
                        }
                    },
                    tone = ButtonTone.SECONDARY,
                ) {
                    Text("Open")
                }
            }
        }
        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Run with the server", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Text(
                    "Only this phone can open it. Chromium runs without its sandbox here, so use it on sites you trust.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = jev.enabled,
                onCheckedChange = { controller.setJevEnabled(it) },
                enabled = jev.ready || jev.enabled,
                modifier = Modifier.semantics { contentDescription = "Run Jev Ultrafast with the server" },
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
