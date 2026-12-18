package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import com.qalvinahmad.mobileserver.core.ClusterManager
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.ShareMode
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.SegmentedRow
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

private data class Shareable(val id: String, val name: String, val detail: String)

/** Pairing with other phones, and which projects and containers they may help with. */
@Composable
fun DevicesSection(state: ServerState, controller: ServerController) {
    val context = LocalContext.current
    val cluster by controller.cluster.state.collectAsStateWithLifecycle()
    val projects by controller.projects.state.collectAsStateWithLifecycle()
    val containers by controller.containers.state.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }

    if (!controller.rootfs.installed) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Panel { EmptyHint("Install Debian from Home before pairing phones.") }
        }
        return
    }
    val shareable = projects.filter { it.port > 0 }.map { Shareable(it.serviceId, it.name, it.runtime.label) } +
        containers.filter { it.innerPort > 0 }.map { Shareable(it.serviceId, it.name, "Container") }

    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "help") {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Help another phone", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            "A phone with this code can run its projects here while this server is on. " +
                                "That includes any command, so treat the code like a password.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = cluster.helping,
                        onCheckedChange = { controller.cluster.setHelping(it) },
                        modifier = Modifier.semantics { contentDescription = "Help another phone" },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentInk,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceRaised,
                        ),
                    )
                }
                if (cluster.helping) {
                    val code = "${cluster.code}@${state.localIp ?: "no-network"}:${ClusterManager.PORT}"
                    Spacer(Modifier.height(10.dp))
                    Text(code, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = GeistMono), color = TextPrimary)
                    Row {
                        AppTextButton(
                            modifier = Modifier.alignLabelStart(),
                            onClick = { copy(context, "Pairing code", code, secret = true) },
                        ) { Text("Copy code", color = Accent) }
                        AppTextButton(onClick = { controller.cluster.newCode() }) {
                            Text("New code", color = TextSecondary)
                        }
                    }
                }
            }
        }
        item(key = "devices") {
            Panel {
                Text("Phones that help this one", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                if (cluster.devices.isEmpty()) {
                    Text(
                        "Install Mobile Server on another phone on this network, turn on \"Help another phone\" there, " +
                            "and add its code here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
                for (device in cluster.devices) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(device.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            val status = device.status
                            Text(
                                when {
                                    status != null ->
                                        "CPU ${status.cpu.toInt()}%, ${status.memAvailable / 1048576} MB free, " +
                                            "battery ${status.battery}%" + if (status.available) "" else ", too busy for copies"
                                    device.error != null -> device.error
                                    else -> "Connecting"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (device.error != null) Danger else TextSecondary,
                            )
                        }
                        AppTextButton(onClick = { controller.cluster.removeDevice(device.id) }) {
                            Text("Remove", color = Danger)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                AppButton(onClick = { adding = true }) { Text("Add phone") }
            }
        }
        if (cluster.devices.isNotEmpty()) {
            item(key = "about") {
                Text(
                    "Shared apps get a second port that spreads requests over the phones. Copies do not share files, " +
                        "sessions or local databases, and requests between phones are not encrypted.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            items(shareable, key = { it.id }) { app ->
                val share = cluster.shares[app.id]
                val copies = cluster.copies.filter { it.service == app.id }
                Panel {
                    Text(app.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text(app.detail, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Spacer(Modifier.height(10.dp))
                    SegmentedRow(ShareMode.entries.map { it.label }, (share?.mode ?: ShareMode.OFF).ordinal) {
                        controller.cluster.setShare(app.id, ShareMode.entries[it])
                    }
                    if (share != null) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Point your tunnel route at port ${share.port}. " + when {
                                copies.isNotEmpty() -> "Also on " + copies.joinToString {
                                    val name = cluster.devices.firstOrNull { d -> d.id == it.device }?.name ?: "a removed phone"
                                    if (it.up) name else "$name (starting)"
                                } + "."
                                share.mode == ShareMode.AUTO -> "A copy starts when this phone's CPU stays above 70% for 30 seconds."
                                else -> "Waiting for a phone that has room."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    cluster.errors[app.id]?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.labelSmall, color = Danger)
                    }
                }
            }
        }
    }

    if (adding) {
        var code by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add phone") },
            text = {
                Column {
                    Field(code, { code = it }, "Pairing code", "ABCDE-…@192.168.1.5:8790")
                    error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Danger) }
                }
            },
            confirmButton = {
                AppTextButton(onClick = {
                    error = controller.cluster.addDevice(code)
                    if (error == null) adding = false
                }) { Text("Add", color = Accent) }
            },
            dismissButton = { AppTextButton(onClick = { adding = false }) { Text("Cancel", color = TextSecondary) } },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}
