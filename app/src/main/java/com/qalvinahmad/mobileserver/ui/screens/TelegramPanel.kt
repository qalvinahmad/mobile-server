package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.AlertLevel
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/** Connects a Telegram bot and picks which alerts it sends. */
@Composable
fun TelegramPanel(controller: ServerController) {
    val telegram by controller.telegram.state.collectAsStateWithLifecycle()
    val alerts by controller.alerts.prefs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var chatId by remember(telegram.chatId) { mutableStateOf(telegram.chatId) }
    var busy by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            action()
            busy = false
        }
    }

    Panel {
        if (telegram.configured) {
            ToggleRow(
                title = "Telegram alerts",
                detail = if (telegram.queued > 0) "${telegram.queued} waiting for a connection." else "Sent to chat ${telegram.chatId}.",
                checked = alerts.enabled,
                onChange = controller.alerts::setEnabled,
            )
        } else {
            Text("Telegram alerts", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Get a message when a service goes down, the phone runs low or the server stops. " +
                    "Create a bot with @BotFather, paste its token here, then send /start to the bot.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
        }

        Spacer(Modifier.height(14.dp))
        Field(
            value = token,
            onValueChange = { token = it.trim() },
            label = "Bot token",
            placeholder = if (telegram.tokenSet) "Saved. Paste a new one to replace it." else "123456789:AA…",
            secret = true,
        )
        Spacer(Modifier.height(10.dp))
        Field(
            value = chatId,
            onValueChange = { chatId = it.trim() },
            label = "Chat ID",
            placeholder = "-1001234567890",
        )
        AppTextButton(
            modifier = Modifier.alignLabelStart(),
            enabled = !busy && (token.isNotBlank() || telegram.tokenSet),
            onClick = { run { controller.telegram.findChat(token)?.let { chatId = it.id } } },
        ) {
            Text("Find my chat ID", color = Accent)
        }

        Spacer(Modifier.height(6.dp))
        Row {
            AppButton(
                onClick = {
                    controller.telegram.save(token, chatId)
                    token = ""
                },
                enabled = !busy && chatId.isNotBlank() && (token.isNotBlank() || telegram.tokenSet) &&
                    (token.isNotBlank() || chatId != telegram.chatId),
            ) {
                Text("Save")
            }
            if (telegram.configured) {
                Spacer(Modifier.weight(1f))
                AppButton(
                    onClick = { run { controller.telegram.sendTest() } },
                    enabled = !busy,
                    tone = ButtonTone.SECONDARY,
                ) {
                    Text("Send test")
                }
            }
        }
        telegram.message?.let {
            Spacer(Modifier.height(10.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = if (telegram.failed) Danger else TextSecondary,
            )
        }

        if (telegram.configured) {
            Spacer(Modifier.height(16.dp))
            Divider()
            Spacer(Modifier.height(12.dp))
            ToggleRow(
                title = "Critical",
                detail = "A service, runtime, worker, project or the tunnel is down, and when it is back.",
                checked = alerts.critical,
                enabled = alerts.enabled,
                onChange = { controller.alerts.setLevel(AlertLevel.CRITICAL, it) },
            )
            Spacer(Modifier.height(12.dp))
            ToggleRow(
                title = "Warning",
                detail = "A process restarted, low battery, heat, full storage or memory, no internet.",
                checked = alerts.warning,
                enabled = alerts.enabled,
                onChange = { controller.alerts.setLevel(AlertLevel.WARNING, it) },
            )
            Spacer(Modifier.height(12.dp))
            ToggleRow(
                title = "Info",
                detail = "The server was started or stopped.",
                checked = alerts.info,
                enabled = alerts.enabled,
                onChange = { controller.alerts.setLevel(AlertLevel.INFO, it) },
            )
            AppTextButton(
                modifier = Modifier.alignLabelStart(),
                onClick = {
                    controller.telegram.disconnect()
                    token = ""
                },
            ) {
                Text("Disconnect bot", color = Danger)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.semantics { contentDescription = title },
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentInk,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceRaised,
            ),
        )
    }
}

@Composable
internal fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    secret: Boolean = false,
    lines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = lines == 1,
        maxLines = lines,
        label = { Text(label) },
        placeholder = { Text(placeholder, color = TextSecondary.copy(alpha = 0.7f)) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        // A chat id may start with a minus, which number keyboards often leave out.
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii,
            autoCorrectEnabled = false,
        ),
        shape = ControlShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Accent,
            unfocusedBorderColor = Line,
            focusedContainerColor = Ink,
            unfocusedContainerColor = Ink,
            cursorColor = Accent,
            focusedLabelColor = Accent,
            unfocusedLabelColor = TextSecondary,
        ),
    )
}
