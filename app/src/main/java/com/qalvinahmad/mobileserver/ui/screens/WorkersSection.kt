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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.Project
import com.qalvinahmad.mobileserver.core.RuntimeKind
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.WorkerState
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.LogText
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.StatusPill
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What supervisor reports per worker, refreshed while the calling screen is open. */
@Composable
internal fun rememberWorkerStates(
    controller: ServerController,
    projects: List<Project>,
): State<Map<String, WorkerState>> {
    val active = projects.any { it.enabled && it.isWorker }
    LaunchedEffect(active) {
        while (active) {
            controller.workers.refresh()
            delay(5_000)
        }
    }
    return controller.workers.state.collectAsStateWithLifecycle()
}

/**
 * Long-running commands without a port: queue workers, bots, consumers. They are projects of
 * the Worker runtime, so they also show up in Projects; this tab is the short way to them.
 */
@Composable
fun WorkersSection(state: ServerState, controller: ServerController) {
    val projects by controller.projects.state.collectAsStateWithLifecycle()
    val runtimes by controller.runtimes.state.collectAsStateWithLifecycle()
    val installing by controller.runtimes.busy.collectAsStateWithLifecycle()
    val installLog by controller.runtimes.log.collectAsStateWithLifecycle()
    val states by rememberWorkerStates(controller, projects)
    var showCreate by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<Project?>(null) }
    var removeTarget by remember { mutableStateOf<Project?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var logs by remember { mutableStateOf<List<String>>(emptyList()) }

    val workers = projects.filter { it.isWorker }
    val supervisorInstalled = runtimes.any { it.kind == RuntimeKind.SUPERVISOR }
    val installingSupervisor = installing?.startsWith("${RuntimeKind.SUPERVISOR.key}:") == true

    LaunchedEffect(expanded) {
        logs = emptyList()
        while (expanded != null) {
            val project = controller.projects.find(expanded.orEmpty()) ?: break
            logs = withContext(Dispatchers.IO) { controller.projects.readLogs(project) }
            delay(3_000)
        }
    }

    if (!controller.rootfs.installed) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Panel { EmptyHint("Install Debian from Home before adding workers.") }
        }
        return
    }

    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "overview") {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Supervisor", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            when {
                                !supervisorInstalled ->
                                    "Keeps queue workers, bots and other long-running commands alive. Install it to add workers."
                                workers.isEmpty() ->
                                    "Installed. Add a command that should keep running, such as a queue worker or a bot."
                                else -> "${workers.count { it.enabled }} of ${workers.size} workers enabled."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    state.services.firstOrNull { it.id == "supervisord" }?.let {
                        Spacer(Modifier.width(12.dp))
                        StatusPill(it.status)
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (supervisorInstalled) {
                    AppButton(onClick = { showCreate = true }) {
                        Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New worker")
                    }
                } else {
                    AppButton(
                        onClick = { controller.runtimes.install(RuntimeKind.SUPERVISOR, "") },
                        enabled = installing == null,
                    ) {
                        Text(if (installingSupervisor) "Installing…" else "Install Supervisor")
                    }
                    if (installingSupervisor) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Accent,
                            trackColor = TextSecondary.copy(alpha = 0.15f),
                        )
                    }
                    if (installLog.isNotEmpty() && (installingSupervisor || installing == null)) {
                        Spacer(Modifier.height(10.dp))
                        LogText(installLog.takeLast(8), maxLines = 8)
                    }
                }
            }
        }

        items(workers, key = { it.id }) { worker ->
            ProjectCard(
                project = worker,
                state = state,
                controller = controller,
                worker = states[worker.slug],
                health = null,
                diskBytes = null,
                expanded = expanded == worker.id,
                logs = if (expanded == worker.id) logs else emptyList(),
                onToggleLogs = { expanded = if (expanded == worker.id) null else worker.id },
                onEdit = { editTarget = worker },
                onRemove = { removeTarget = worker },
            )
        }
    }

    if (showCreate) {
        ProjectDialog(state, controller, project = null, onDismiss = { showCreate = false }, workerOnly = true)
    }
    editTarget?.let { worker ->
        ProjectDialog(state, controller, project = worker, onDismiss = { editTarget = null }, workerOnly = true)
    }
    removeTarget?.let { worker ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${worker.name}?") },
            text = { Text("The command is stopped and removed from Supervisor. Files in ${worker.path} are kept.") },
            confirmButton = {
                AppTextButton(onClick = {
                    removeTarget = null
                    controller.projects.remove(worker.id)
                }) {
                    Text("Remove", color = Danger)
                }
            },
            dismissButton = {
                AppTextButton(onClick = { removeTarget = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}
