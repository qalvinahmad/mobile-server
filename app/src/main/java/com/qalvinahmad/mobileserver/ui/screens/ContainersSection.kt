package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.Container
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.LogText
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.StatusPill
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

@Composable
fun ContainersSection(state: ServerState, controller: ServerController) {
    val containers by controller.containers.state.collectAsStateWithLifecycle()
    val busy by controller.containers.busy.collectAsStateWithLifecycle()
    val progress by controller.containers.progress.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Container?>(null) }
    var remove by remember { mutableStateOf<Container?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }

    if (!controller.rootfs.installed) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Panel { EmptyHint("Install Debian from Home before adding containers.") }
        }
        return
    }

    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "overview") {
            Panel {
                Text("Docker images", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(
                    "Runs public arm64 images without Docker. Android gives them no isolation: a container can " +
                        "reach everything this app can, so only run images you trust.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                AppButton(onClick = { showCreate = true }, enabled = busy == null) {
                    Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New container")
                }
            }
        }
        items(containers, key = { it.id }) { container ->
            val service = state.services.firstOrNull { it.id == container.serviceId }
            val host = if (container.lan) state.localIp ?: "127.0.0.1" else "127.0.0.1"
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(container.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(container.image, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        if (container.innerPort > 0) {
                            Text(
                                "$host:${container.port}, port ${container.innerPort} in the container",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }
                    StatusPill(service?.status ?: SvcStatus.STOPPED)
                }
                (progress[container.id] ?: service?.message)?.let {
                    Spacer(Modifier.height(8.dp))
                    val failed = (busy != container.id && container.id in progress) || service?.status == SvcStatus.ERROR
                    Text(it, style = MaterialTheme.typography.labelSmall, color = if (failed) Danger else TextSecondary)
                }
                if (busy == container.id) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = TextSecondary.copy(alpha = 0.15f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                val idle = busy != container.id
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextButton(
                        modifier = Modifier.alignLabelStart(),
                        enabled = idle,
                        onClick = { controller.containers.setEnabled(container.id, !container.enabled || !container.ready) },
                    ) {
                        Text(
                            when {
                                !container.ready -> "Download"
                                container.enabled -> "Stop"
                                else -> "Start"
                            },
                            color = Accent,
                        )
                    }
                    AppTextButton(onClick = { expanded = if (expanded == container.id) null else container.id }) {
                        Text("Logs", color = TextSecondary)
                    }
                    AppTextButton(onClick = { edit = container }, enabled = idle) { Text("Edit", color = TextSecondary) }
                    if (container.ready) {
                        AppTextButton(onClick = { controller.containers.pull(container.id) }, enabled = busy == null) {
                            Text("Update", color = TextSecondary)
                        }
                    }
                    AppTextButton(onClick = { remove = container }) { Text("Remove", color = Danger) }
                }
                if (expanded == container.id) {
                    LogText(service?.logs.orEmpty().takeLast(40).ifEmpty { listOf("No output yet.") }, maxLines = 40)
                }
            }
        }
    }

    if (showCreate) ContainerDialog(controller, null) { showCreate = false }
    edit?.let { ContainerDialog(controller, it) { edit = null } }
    remove?.let { container ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("Remove ${container.name}?") },
            text = { Text("Its files and volumes are deleted and cannot be brought back. Folders you shared with it stay.") },
            confirmButton = {
                AppTextButton(onClick = {
                    remove = null
                    controller.containers.delete(container.id)
                }) { Text("Remove", color = Danger) }
            },
            dismissButton = { AppTextButton(onClick = { remove = null }) { Text("Cancel", color = TextSecondary) } },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}

@Composable
private fun ContainerDialog(controller: ServerController, container: Container?, onDismiss: () -> Unit) {
    var image by remember { mutableStateOf(container?.image.orEmpty()) }
    var name by remember { mutableStateOf(container?.name.orEmpty()) }
    var inner by remember { mutableStateOf(container?.innerPort?.takeIf { it >= 0 }?.toString().orEmpty()) }
    var port by remember { mutableStateOf((container?.port ?: controller.containers.nextPort()).toString()) }
    var command by remember { mutableStateOf(container?.command.orEmpty()) }
    var env by remember { mutableStateOf(container?.env.orEmpty().joinToString("\n")) }
    var folders by remember { mutableStateOf(container?.folders.orEmpty().joinToString("\n")) }
    var lan by remember { mutableStateOf(container?.lan ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (container == null) "New container" else "Edit ${container.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(image, { image = it }, "Image", "nginx:alpine")
                Field(name, { name = it }, "Name", "From the image")
                Field(port, { port = it }, "Port on this phone", "8200")
                Field(inner, { inner = it }, "Port in the container", "From the image")
                Field(env, { env = it }, "Environment", "NAME=value, one per line", lines = 5)
                Field(folders, { folders = it }, "Shared folders", "/root/site:/usr/share/nginx/html", lines = 4)
                Field(command, { command = it }, "Command", "From the image")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Allow other devices", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            "Off keeps the port on this phone. Cloudflare Tunnel works either way. Statically linked " +
                                "programs, such as many written in Go, ignore this switch and the port mapping. Give those " +
                                "their port with {port} in the command or environment.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = lan,
                        onCheckedChange = { lan = it },
                        modifier = Modifier.semantics { contentDescription = "Allow other devices" },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentInk,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceRaised,
                        ),
                    )
                }
                error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Danger) }
            }
        },
        confirmButton = {
            AppTextButton(onClick = {
                val innerPort = inner.trim().let { if (it.isEmpty()) null else it.toIntOrNull() ?: -1 }
                error = controller.containers.save(
                    container?.id, name, image, command, env, innerPort, port.trim().toIntOrNull() ?: 0, lan, folders,
                )
                if (error == null) onDismiss()
            }) { Text(if (container == null) "Create" else "Save", color = Accent) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) } },
        containerColor = Overlay,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
    )
}
