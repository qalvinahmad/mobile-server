package com.qalvinahmad.mobileserver.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.R
import com.qalvinahmad.mobileserver.core.Rootfs
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.ServiceUi
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.Expandable
import com.qalvinahmad.mobileserver.ui.LogText
import com.qalvinahmad.mobileserver.ui.MetricsPanel
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.PrimaryButton
import com.qalvinahmad.mobileserver.ui.SectionHeader
import com.qalvinahmad.mobileserver.ui.StatusDot
import com.qalvinahmad.mobileserver.ui.StatusPill
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.statusColor
import com.qalvinahmad.mobileserver.ui.statusLabel
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

@Composable
fun HomeScreen(
    state: ServerState,
    controller: ServerController,
    onServices: () -> Unit,
    onTunnel: () -> Unit,
    onSettings: () -> Unit,
) {
    val metrics by controller.metrics.state.collectAsStateWithLifecycle()
    val battery by controller.battery.state.collectAsStateWithLifecycle()
    val traffic by controller.traffic.state.collectAsStateWithLifecycle()
    val update by controller.updates.available.collectAsStateWithLifecycle()
    BlurScrollColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(onSettings)
        update?.let { UpdateBanner(it, onSettings) }

        when (val phase = state.phase) {
            is Rootfs.Phase.Ready -> if (!state.stackInstalled) StackCard(state, controller)
            else -> SetupCard(phase, state, controller)
        }
        if (state.phase is Rootfs.Phase.Ready && (state.stackInstalled || state.services.isNotEmpty())) {
            ServerCard(state, controller)
        }

        SectionHeader("System")
        MetricsPanel(metrics)
        BatteryPanel(battery)
        ResourcesPanel(state, controller)

        SectionHeader("Traffic")
        TrafficPanel(traffic, controller.traffic)

        SectionHeader(
            "Services",
            if (state.services.isNotEmpty()) "Manage" else null,
            onServices,
        )
        Panel {
            if (state.services.isEmpty()) {
                EmptyHint(
                    if (state.phase is Rootfs.Phase.Ready) {
                        "Install the stack to add nginx, PHP, Node.js and MariaDB."
                    } else {
                        "Install Debian first."
                    }
                )
            } else {
                state.services.forEachIndexed { index, service ->
                    if (index > 0) Divider()
                    ServiceLine(service)
                }
            }
        }

        TunnelCard(state, onTunnel)

        SectionHeader("Activity")
        Panel {
            LogText(state.activity.takeLast(8), maxLines = 8)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Header(onSettings: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).background(Brand, ControlShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.app_name),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
        )
        // The icon, not its 48 dp target, sits on the right margin.
        IconButton(onClick = onSettings, modifier = Modifier.offset(x = 12.dp)) {
            Icon(Lucide.Settings, contentDescription = "Settings", tint = TextPrimary)
        }
    }
}

@Composable
private fun ServerCard(state: ServerState, controller: ServerController) {
    val context = LocalContext.current
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Server",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
            )
            StatusPill(if (state.running) SvcStatus.RUNNING else SvcStatus.STOPPED)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.running) {
                "Debian is serving on this network."
            } else {
                "Start it to bring every service online."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        val url = state.localIp?.let { "http://$it:8080" }
        Expandable(state.running && url != null) {
            AppTextButton(
                onClick = { url?.let { openUrl(context, it) } },
                modifier = Modifier.alignLabelStart(),
            ) {
                Text(url.orEmpty(), style = MaterialTheme.typography.labelLarge, color = Accent)
                Spacer(Modifier.width(6.dp))
                Icon(
                    Lucide.ExternalLink,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            text = if (state.running) "Stop server" else "Start server",
            icon = if (state.running) Lucide.Square else Lucide.Play,
            tone = if (state.running) ButtonTone.DANGER else ButtonTone.PRIMARY,
            onClick = { if (state.running) controller.stopAll() else controller.startAll() },
        )
    }
}

@Composable
private fun SetupCard(phase: Rootfs.Phase, state: ServerState, controller: ServerController) {
    Panel {
        Text("Set up Debian", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "One download, about 300 MB on disk. Debian runs inside the app with no root and no Termux.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(14.dp))
        when (phase) {
            is Rootfs.Phase.Downloading -> {
                val fraction = if (phase.total > 0) {
                    (phase.bytes.toFloat() / phase.total.toFloat()).coerceIn(0f, 1f)
                } else null
                Text(
                    if (phase.total > 0) {
                        "Downloading ${mb(phase.bytes)} of ${mb(phase.total)}"
                    } else {
                        "Downloading ${mb(phase.bytes)}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = TextSecondary.copy(alpha = 0.15f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = TextSecondary.copy(alpha = 0.15f),
                    )
                }
            }
            is Rootfs.Phase.Extracting -> {
                Text(
                    "Unpacking Debian · ${phase.entries} files",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = Accent,
                    trackColor = TextSecondary.copy(alpha = 0.15f),
                )
            }
            is Rootfs.Phase.Failed -> {
                Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = Danger)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Retry", enabled = !state.installing) { controller.installRootfs() }
            }
            else -> {
                PrimaryButton(
                    "Install Debian",
                    enabled = !state.installing,
                ) { controller.installRootfs() }
            }
        }
    }
}

@Composable
private fun StackCard(state: ServerState, controller: ServerController) {
    var maria by rememberSaveable { mutableStateOf(false) }
    Panel {
        Text("Install the stack", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "nginx on 8080, PHP 8 with SQLite, Node.js on 3000. MariaDB is optional and still experimental under proot.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = maria,
                    enabled = !state.stackInstalling,
                    role = Role.Checkbox,
                    onValueChange = { maria = it },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = maria,
                onCheckedChange = null,
                enabled = !state.stackInstalling,
                colors = CheckboxDefaults.colors(checkedColor = Accent, checkmarkColor = AccentInk),
            )
            Spacer(Modifier.width(12.dp))
            Text("Include MariaDB", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        }
        Spacer(Modifier.height(10.dp))
        if (state.stackInstalling) {
            Text(
                "Installing packages…",
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
                trackColor = TextSecondary.copy(alpha = 0.15f),
            )
        } else {
            PrimaryButton("Install stack") { controller.installStack(maria) }
        }
        if (state.installLog.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            LogText(state.installLog.takeLast(10), maxLines = 10)
        }
    }
}

@Composable
private fun ServiceLine(service: ServiceUi) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(service.status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(service.label, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(service.detail, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Text(
            statusLabel(service.status),
            style = MaterialTheme.typography.labelSmall,
            color = statusColor(service.status),
        )
    }
}

@Composable
private fun TunnelCard(state: ServerState, onTunnel: () -> Unit) {
    val tunnel = state.services.firstOrNull { it.id == "tunnel" }
    Panel(onClick = onTunnel) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Lucide.Cloud, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Cloudflare Tunnel", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            StatusPill(
                when {
                    !state.tokenSet -> SvcStatus.STOPPED
                    tunnel == null -> SvcStatus.STOPPED
                    else -> tunnel.status
                },
                when {
                    !state.tokenSet -> "No token"
                    tunnel == null -> "Idle"
                    else -> statusLabel(tunnel.status)
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (state.tokenSet) {
                tunnel?.message ?: "Token saved. Start the server to connect."
            } else {
                "Paste a tunnel token to publish this server."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
    }
}

private fun mb(bytes: Long): String = "${bytes / 1024 / 1024} MB"

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
