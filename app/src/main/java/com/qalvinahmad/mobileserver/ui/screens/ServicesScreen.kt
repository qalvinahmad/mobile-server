package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.RuntimeKind
import com.qalvinahmad.mobileserver.core.RuntimeUi
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppFilledIconButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.Expandable
import com.qalvinahmad.mobileserver.ui.LogText
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.ScreenTitle
import com.qalvinahmad.mobileserver.ui.SegmentedRow
import com.qalvinahmad.mobileserver.ui.StatusPill
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.BrandInk
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import kotlinx.coroutines.delay

@Composable
fun ServicesScreen(state: ServerState, controller: ServerController) {
    var mode by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            ScreenTitle("Services", "Processes, uptime, workers, containers, devices, runtimes, databases and schedules.")
            Spacer(Modifier.height(14.dp))
            SegmentedRow(listOf("Processes", "Uptime", "Workers", "Containers", "Devices", "Runtimes", "Databases", "Schedules"), mode) { mode = it }
        }
        when (mode) {
            0 -> ServicesList(state, controller)
            1 -> UptimeSection(controller)
            2 -> WorkersSection(state, controller)
            3 -> ContainersSection(state, controller)
            4 -> DevicesSection(state, controller)
            5 -> RuntimesList(controller)
            6 -> DatabasesList(state, controller)
            else -> SchedulesSection(state, controller)
        }
    }
}

@Composable
private fun ServicesList(state: ServerState, controller: ServerController) {
    var expanded by remember { mutableStateOf<String?>(null) }

    if (state.services.isEmpty()) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Panel {
                EmptyHint("No services installed. Install the stack from Home.")
            }
        }
        return
    }

    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(state.services, key = { it.id }) { service ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(service.label, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(service.detail, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    StatusPill(service.status)
                }

                if (service.message != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        service.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (service.status == SvcStatus.ERROR) Danger else TextSecondary,
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextButton(modifier = Modifier.alignLabelStart(), onClick = {
                        expanded = if (expanded == service.id) null else service.id
                    }) {
                        Text(
                            if (expanded == service.id) "Hide logs" else "Logs",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (service.status == SvcStatus.RUNNING || service.status == SvcStatus.STARTING) {
                        AppFilledIconButton(
                            onClick = { controller.userStopService(service.id) },
                            containerColor = SurfaceRaised,
                            contentColor = Danger,
                        ) {
                            Icon(
                                Lucide.Square,
                                contentDescription = "Stop ${service.label}",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        AppFilledIconButton(
                            onClick = { controller.userStartService(service.id) },
                            containerColor = Brand,
                            contentColor = BrandInk,
                        ) {
                            Icon(
                                Lucide.Play,
                                contentDescription = "Start ${service.label}",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Expandable(expanded == service.id) {
                    Spacer(Modifier.height(12.dp))
                    Divider()
                    Spacer(Modifier.height(12.dp))
                    LogText(service.logs.takeLast(40), maxLines = 40)
                }
            }
        }
    }
}

@Composable
private fun RuntimesList(controller: ServerController) {
    val runtimes by controller.runtimes.state.collectAsStateWithLifecycle()
    val busy by controller.runtimes.busy.collectAsStateWithLifecycle()
    val log by controller.runtimes.log.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    // Jump to the operation log as soon as an install starts, then keep it in view.
    LaunchedEffect(busy, log.size) {
        if (busy != null && log.isNotEmpty()) {
            delay(120)
            runCatching { listState.animateScrollToItem(RuntimeKind.entries.size) }
        }
    }

    if (!controller.rootfs.installed) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Panel { EmptyHint("Install Debian from Home before adding runtimes.") }
        }
        return
    }

    BlurLazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(RuntimeKind.entries, key = { it.name }) { kind ->
            RuntimeCard(
                kind = kind,
                entries = runtimes.filter { it.kind == kind },
                busyId = busy,
                controller = controller,
            )
        }
        if (log.isNotEmpty()) {
            item {
                Panel {
                    Text(
                        if (busy != null) "Working…" else "Last operation",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                    )
                    if (busy != null) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Accent,
                            trackColor = TextSecondary.copy(alpha = 0.15f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    LogText(log.takeLast(14), maxLines = 14)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuntimeCard(
    kind: RuntimeKind,
    entries: List<RuntimeUi>,
    busyId: String?,
    controller: ServerController,
) {
    val busy = busyId != null
    val default = controller.runtimes.defaultVersion(kind)
    val available = controller.runtimes.availableVersions(kind)
        .filter { version -> entries.none { it.version == version } }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(kind.label, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            if (default != null) {
                Text(
                    "default $default",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Accent.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            } else if (entries.isEmpty()) {
                Text("not installed", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
        }

        if (entries.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(description(kind), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }

        entries.forEachIndexed { index, entry ->
            if (index > 0) Divider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(entry.label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        entry.detail,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
                        color = TextSecondary,
                        maxLines = 1,
                    )
                }
                if (supportsDefault(kind)) {
                    if (entry.version == default) {
                        Text("default", style = MaterialTheme.typography.labelSmall, color = Accent)
                    } else {
                        AppTextButton(
                            onClick = { controller.runtimes.setDefault(kind, entry.version) },
                            enabled = !busy,
                        ) {
                            Text("Set default", style = MaterialTheme.typography.labelSmall, color = Accent)
                        }
                    }
                }
                AppTextButton(
                    onClick = { controller.runtimes.uninstall(kind, entry.version) },
                    enabled = !busy,
                ) {
                    Text("Remove", style = MaterialTheme.typography.labelSmall, color = Danger)
                }
            }
        }

        if (kind == RuntimeKind.BACKEND && entries.isNotEmpty()) BackendPanel(controller)
        if (kind == RuntimeKind.JEV && entries.isNotEmpty()) JevPanel(controller)

        if (available.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                available.forEach { version ->
                    val id = "${kind.key}:$version"
                    val installing = busyId == id
                    AppButton(
                        onClick = { controller.runtimes.install(kind, version) },
                        enabled = !busy,
                        tone = ButtonTone.SECONDARY,
                    ) {
                        Text(
                            when {
                                installing -> "Installing…"
                                version.isBlank() -> "Install"
                                else -> "Install $version"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (installing) TextSecondary else Accent,
                        )
                    }
                }
            }
        }

        if (busyId != null && busyId.startsWith("${kind.key}:")) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
                trackColor = TextSecondary.copy(alpha = 0.15f),
            )
        }
    }
}

@Composable
private fun DatabasesList(state: ServerState, controller: ServerController) {
    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DatabasesSection(state, controller)
        }
    }
}

private fun supportsDefault(kind: RuntimeKind): Boolean = when (kind) {
    RuntimeKind.PHP, RuntimeKind.NODE, RuntimeKind.GO -> true
    else -> false
}

private fun description(kind: RuntimeKind): String = when (kind) {
    RuntimeKind.PHP -> "Install several PHP versions side by side from the Sury repository. The default one runs PHP-FPM."
    RuntimeKind.NODE -> "Node versions come from nvm. The stack's Node 22 at /usr/local/bin/node keeps running the demo app."
    RuntimeKind.GO -> "Official Go arm64 tarballs, kept in a GVM-style directory."
    RuntimeKind.PYTHON -> "Optional. Uses uv with python-build-standalone; projects pick their own interpreter."
    RuntimeKind.RUST -> "Optional. The stable toolchain from rustup, with the C linker that cargo needs."
    RuntimeKind.CADDY -> "A second web server. Switch to it in Settings; nginx stays installed."
    RuntimeKind.MARIADB -> "MySQL-compatible database, bound to 127.0.0.1. Experimental under proot."
    RuntimeKind.POSTGRES -> "Supervised SQL on 127.0.0.1:5432. Credentials are in /root/.avps/postgres.cnf."
    RuntimeKind.SSH -> "OpenSSH server for remote shell access. Enable and set the port in Settings."
    RuntimeKind.SUPERVISOR -> "Runs Laravel queue workers and other long-lived commands for projects."
    RuntimeKind.BACKEND -> "Tables with a REST API, sign-in, file buckets and edge functions on port 8000, for apps that use supabase-js. Also installs PostgreSQL."
    RuntimeKind.JEV -> "Browser agent by Browser Use, with its own Chromium. Needs a TypeSafe and an OpenRouter API key; both are paid services."
}
