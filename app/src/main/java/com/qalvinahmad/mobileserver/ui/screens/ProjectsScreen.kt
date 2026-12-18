package com.qalvinahmad.mobileserver.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.Project
import com.qalvinahmad.mobileserver.core.ProjectHealth
import com.qalvinahmad.mobileserver.core.ProjectMode
import com.qalvinahmad.mobileserver.core.ProjectRuntime
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.core.WorkerState
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.Expandable
import com.qalvinahmad.mobileserver.ui.LogText
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.ScreenTitle
import com.qalvinahmad.mobileserver.ui.StatusPill
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.bytes
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.pressScale
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.Success
import com.qalvinahmad.mobileserver.ui.theme.Surface
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

@Composable
fun ProjectsScreen(state: ServerState, controller: ServerController) {
    val projects by controller.projects.state.collectAsStateWithLifecycle()
    val busy by controller.projects.busy.collectAsStateWithLifecycle()
    val operationLog by controller.projects.log.collectAsStateWithLifecycle()
    val diskUsage by controller.projects.diskUsage.collectAsStateWithLifecycle()
    val health by controller.health.state.collectAsStateWithLifecycle()
    val workerStates by rememberWorkerStates(controller, projects)
    var showCreate by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<Project?>(null) }
    var removeTarget by remember { mutableStateOf<Project?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var fileLogs by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }

    LaunchedEffect(projects) {
        controller.projects.refreshDiskUsage()
    }

    LaunchedEffect(expanded, projects) {
        val id = expanded ?: return@LaunchedEffect
        val project = projects.firstOrNull { it.id == id } ?: return@LaunchedEffect
        if (!project.hasProcess) {
            fileLogs = fileLogs + (id to controller.projects.readLogs(project))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            val totalDisk = projects.sumOf { diskUsage[it.slug] ?: 0L }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenTitle(
                    "Projects",
                    if (totalDisk > 0) {
                        "Sites, apps and workers · ${bytes(totalDisk)} on disk."
                    } else {
                        "Sites, apps and workers with their own port and runtime."
                    },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                AppButton(onClick = { showCreate = true }, enabled = controller.rootfs.installed) {
                    Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New")
                }
            }
        }

        if (!controller.rootfs.installed) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Panel { EmptyHint("Install Debian from Home before creating projects.") }
            }
            return@Column
        }

        BlurLazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (projects.isEmpty()) {
                item {
                    Panel {
                        Text("No projects yet", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Create a PHP site, a Node app, a static page or a queue worker. Each project gets its own port and generated server config.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        AppButton(onClick = { showCreate = true }, tone = ButtonTone.SECONDARY) {
                            Text("Create the first project")
                        }
                    }
                }
            }

            items(projects, key = { it.id }) { project ->
                ProjectCard(
                    project = project,
                    state = state,
                    controller = controller,
                    worker = workerStates[project.slug],
                    health = health[project.id],
                    diskBytes = diskUsage[project.slug],
                    expanded = expanded == project.id,
                    logs = if (project.hasProcess) {
                        state.services.firstOrNull { it.id == project.serviceId }?.logs.orEmpty()
                    } else {
                        fileLogs[project.id].orEmpty()
                    },
                    onToggleLogs = { expanded = if (expanded == project.id) null else project.id },
                    onEdit = { editTarget = project },
                    onRemove = { removeTarget = project },
                )
            }

            if (operationLog.isNotEmpty()) {
                item {
                    Panel {
                        Text(
                            if (busy != null) "Working…" else "Last project operation",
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
                        LogText(operationLog.takeLast(14), maxLines = 14)
                    }
                }
            }
        }
    }

    if (showCreate) {
        ProjectDialog(
            state = state,
            controller = controller,
            project = null,
            onDismiss = { showCreate = false },
        )
    }

    editTarget?.let { project ->
        ProjectDialog(
            state = state,
            controller = controller,
            project = project,
            onDismiss = { editTarget = null },
        )
    }

    removeTarget?.let { project ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${project.name}?") },
            text = {
                Text(
                    "Its process is stopped first, then the project entry and generated server " +
                        "config are removed. Files in ${project.path} are kept.",
                )
            },
            confirmButton = {
                AppTextButton(onClick = {
                    removeTarget = null
                    controller.projects.remove(project.id)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProjectCard(
    project: Project,
    state: ServerState,
    controller: ServerController,
    worker: WorkerState?,
    health: ProjectHealth?,
    diskBytes: Long?,
    expanded: Boolean,
    logs: List<String>,
    onToggleLogs: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val status = projectStatus(project, state, worker)
    val context = LocalContext.current
    val running = project.enabled && (status == SvcStatus.RUNNING || status == SvcStatus.STARTING)

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(
                    buildString {
                        append(project.runtime.label)
                        if (project.version.isNotBlank()) append(" ${project.version}")
                        append(" · ${project.mode.label}")
                        if (project.urlPort != null) append(" · :${project.port}")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            StatusPill(status)
        }

        Spacer(Modifier.height(10.dp))
        Text(
            project.path,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
            color = TextSecondary,
            maxLines = 1,
        )
        if (!project.isSite && project.command.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                project.command,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
                color = TextSecondary,
                maxLines = 2,
            )
        }
        if (project.isWorker && project.enabled && worker != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                worker.detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (worker.status == SvcStatus.ERROR) Danger else TextSecondary,
            )
        }
        if (project.isSite && project.webRoot != ".") {
            Spacer(Modifier.height(4.dp))
            Text(
                "web root: ${project.webRoot}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        if (diskBytes != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "${bytes(diskBytes)} on disk",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }

        if (project.urlPort != null && status == SvcStatus.RUNNING) {
            val host = state.localIp ?: "127.0.0.1"
            AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { openUrl(context, "http://$host:${project.port}") }) {
                Icon(Lucide.ExternalLink, contentDescription = null, tint = Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("http://$host:${project.port}", color = Accent)
            }
            health?.let { probe ->
                val color = when (probe.up) {
                    true -> Success
                    false -> Danger
                    null -> TextSecondary
                }
                Text(
                    when {
                        probe.up == true -> "Healthy · HTTP ${probe.code} · ${probe.latencyMs} ms"
                        probe.up == false -> "No response on port ${project.port}"
                        else -> "Checking…"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Divider()
        Spacer(Modifier.height(6.dp))

        FlowRow(Modifier.alignLabelStart()) {
            AppTextButton(onClick = {
                if (running) controller.projects.stop(project.id) else controller.projects.start(project.id)
            }) {
                Text(
                    when {
                        running -> "Stop"
                        status == SvcStatus.ERROR -> "Retry"
                        else -> "Start"
                    },
                    color = if (running) Danger else Accent,
                )
            }
            if (project.enabled) {
                AppTextButton(onClick = { controller.projects.restart(project.id) }) {
                    Text("Restart", color = TextSecondary)
                }
            }
            AppTextButton(onClick = onToggleLogs) {
                Text(if (expanded) "Hide logs" else "Logs", color = TextSecondary)
            }
            AppTextButton(onClick = onEdit) {
                Text("Edit", color = Accent)
            }
            AppTextButton(onClick = onRemove) {
                Text("Remove", color = Danger)
            }
        }

        Expandable(expanded) {
            Spacer(Modifier.height(8.dp))
            Divider()
            Spacer(Modifier.height(10.dp))
            LogText(logs.takeLast(60), maxLines = 60)
            if (project.isWorker) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Worker output: /root/.avps/logs/${project.slug}.log",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
                    color = TextSecondary,
                )
            }
        }
    }
}

/**
 * Creates or edits a project. With [workerOnly] the runtime is fixed, so the Workers tab does
 * not ask for something it already knows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProjectDialog(
    state: ServerState,
    controller: ServerController,
    project: Project?,
    onDismiss: () -> Unit,
    workerOnly: Boolean = false,
) {
    val isEdit = project != null
    val projects by controller.projects.state.collectAsStateWithLifecycle()
    val busy by controller.projects.busy.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(project?.name.orEmpty()) }
    var runtime by remember { mutableStateOf(project?.runtime ?: if (workerOnly) ProjectRuntime.WORKER else ProjectRuntime.PHP) }
    val versions = remember(runtime, project?.id, projects) {
        val installed = controller.projects.runtimeVersions(runtime)
        if (project != null && runtime == project.runtime &&
            project.version.isNotBlank() && installed.none { it == project.version }
        ) {
            installed + project.version
        } else {
            installed
        }
    }
    var version by remember(runtime, versions) {
        mutableStateOf(
            project?.version?.takeIf { runtime == project.runtime && it.isNotBlank() }
                ?: controller.projects.defaultVersion(runtime).ifBlank { versions.firstOrNull().orEmpty() },
        )
    }
    var mode by remember(runtime) { mutableStateOf(project?.mode ?: defaultMode(runtime)) }
    var port by remember {
        mutableStateOf(
            project?.port?.takeIf { it > 0 }?.toString()
                ?: controller.projects.nextPort().toString(),
        )
    }
    var webRoot by remember(runtime) {
        mutableStateOf(project?.webRoot ?: if (runtime == ProjectRuntime.PHP) "public" else ".")
    }
    var command by remember(runtime) { mutableStateOf(project?.command.orEmpty()) }
    var gitUrl by remember { mutableStateOf(project?.gitUrl.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    val modes = modesFor(runtime)
    val needsVersion = runtime != ProjectRuntime.STATIC && runtime != ProjectRuntime.WORKER
    val canSave = name.isNotBlank() && (!needsVersion || versions.isNotEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${if (isEdit) "Edit" else "New"} ${if (workerOnly) "worker" else "project"}") },
        text = {
            BlurScrollColumn(
                modifier = Modifier.heightIn(max = 520.dp),
                background = Overlay,
                edge = 28.dp,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FieldLabel("Name")
                ProjectField(
                    value = name,
                    onValueChange = { name = it.take(48) },
                    placeholder = if (workerOnly) "queue" else "my-laravel-app",
                )

                if (!workerOnly) FieldLabel("Runtime")
                if (workerOnly) {
                    if (isEdit) {
                        Text(
                            project?.path.orEmpty(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
                            color = TextSecondary,
                        )
                    }
                } else if (isEdit) {
                    Text(
                        "${runtime.label} · ${project?.path.orEmpty()}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                    )
                    Text(
                        "Runtime and folder cannot change. Create a new project for a different runtime.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                } else {
                    FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                        ProjectRuntime.entries.forEach { item ->
                            ChoiceChip(
                                label = item.label,
                                selected = runtime == item,
                                onClick = {
                                    runtime = item
                                    mode = defaultMode(item)
                                    version = controller.projects.defaultVersion(item)
                                    webRoot = if (item == ProjectRuntime.PHP) "public" else "."
                                    command = ""
                                    error = null
                                },
                            )
                        }
                    }
                }

                if (needsVersion) {
                    FieldLabel("Version")
                    if (versions.isEmpty()) {
                        Text(
                            "No ${runtime.label} version installed. Add one in Services → Runtimes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Danger,
                        )
                    } else {
                        FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                            versions.forEach { item ->
                                ChoiceChip(
                                    label = if (item.isBlank()) "System" else item,
                                    selected = version == item,
                                    onClick = {
                                        version = item
                                        error = null
                                    },
                                )
                            }
                        }
                    }
                    if (runtime == ProjectRuntime.PHP && mode == ProjectMode.SITE) {
                        Text(
                            "Site mode uses the default PHP-FPM version; change it in Runtimes.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                }

                if (modes.size > 1) {
                    FieldLabel("Process mode")
                    FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                        modes.forEach { item ->
                            ChoiceChip(
                                label = item.label,
                                selected = mode == item,
                                enabled = item != ProjectMode.PM2 || controller.projects.pm2Available(version),
                                onClick = {
                                    mode = item
                                    error = null
                                },
                            )
                        }
                    }
                    if (mode == ProjectMode.PM2 && !controller.projects.pm2Available(version)) {
                        Text(
                            "PM2 is installed with a Node version from Runtimes. Use Direct for now.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Danger,
                        )
                    }
                }

                if (mode != ProjectMode.SUPERVISOR) {
                    FieldLabel("Port")
                    ProjectField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                        placeholder = "8081",
                        keyboardType = KeyboardType.Number,
                    )
                    Text(
                        "Ports 1024–65535. 8080, 3000, 2222, 3306, 5432, 8000 and a few internal ports are reserved. " +
                            "Changing it restarts the project.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }

                if (mode == ProjectMode.SITE) {
                    FieldLabel("Web root")
                    ProjectField(
                        value = webRoot,
                        onValueChange = { webRoot = it },
                        placeholder = if (runtime == ProjectRuntime.PHP) "public" else ".",
                    )
                    Text(
                        if (runtime == ProjectRuntime.PHP) {
                            "Use public for Laravel. The PHP socket is shared with the default PHP version."
                        } else {
                            "Use . for the project root, or a subfolder such as dist."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                } else {
                    FieldLabel("Start command")
                    ProjectField(
                        value = command,
                        onValueChange = { command = it },
                        placeholder = if (runtime == ProjectRuntime.WORKER) {
                            "php artisan queue:work"
                        } else {
                            defaultCommand(runtime, mode)
                        },
                    )
                    Text(
                        when (runtime) {
                            ProjectRuntime.WORKER ->
                                "Required. Supervisor keeps it running. It starts in its own folder; to work on " +
                                    "another project, begin with cd, for example " +
                                    "cd /root/projects/shop && php artisan queue:work."
                            ProjectRuntime.PHP ->
                                "Use \$PHP_BIN for the selected PHP version, for example " +
                                    "\"\$PHP_BIN\" artisan serve --host=0.0.0.0 --port={port}."
                            else ->
                                "Supports {port}, {host} and {webroot}. Examples: " +
                                    "npm run dev, pnpm run dev, node server.js, php artisan serve --port={port}."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }

                if (!isEdit) {
                    FieldLabel("Git URL (optional)")
                    ProjectField(
                        value = gitUrl,
                        onValueChange = { gitUrl = it },
                        placeholder = "https://github.com/user/repo.git",
                    )
                    Text(
                        "When set, the app clones into /root/projects/<slug> instead of writing a starter app.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }

                error?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Danger)
                }
            }
        },
        confirmButton = {
            AppTextButton(
                enabled = canSave && busy == null,
                onClick = {
                    val failure = if (project == null) {
                        controller.projects.create(
                            name = name,
                            runtime = runtime,
                            version = version,
                            mode = mode,
                            port = port.toIntOrNull() ?: 0,
                            webRoot = webRoot,
                            command = command,
                            gitUrl = gitUrl,
                        )
                    } else {
                        controller.projects.update(
                            id = project.id,
                            name = name,
                            version = version,
                            mode = mode,
                            port = port.toIntOrNull() ?: 0,
                            webRoot = webRoot,
                            command = command,
                        )
                    }
                    if (failure == null) onDismiss() else error = failure
                },
            ) {
                Text(if (isEdit) "Save" else "Create", color = Accent)
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
        containerColor = Overlay,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
    )
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
}

@Composable
private fun ProjectField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text(placeholder, color = TextSecondary.copy(alpha = 0.7f)) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = ControlShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Accent,
            unfocusedBorderColor = Line,
            focusedContainerColor = Ink,
            unfocusedContainerColor = Ink,
            cursorColor = Accent,
        ),
    )
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Text(
        label,
        modifier = Modifier
            .pressScale(source)
            .clip(ControlShape)
            .background(if (selected) Accent else Surface)
            .border(1.dp, if (selected) Accent else Line, ControlShape)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = ripple(),
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        style = MaterialTheme.typography.labelSmall,
        color = when {
            !enabled -> TextSecondary.copy(alpha = 0.45f)
            selected -> AccentInk
            else -> TextPrimary
        },
    )
}

private fun projectStatus(project: Project, state: ServerState, worker: WorkerState?): SvcStatus {
    if (!project.enabled) return SvcStatus.STOPPED
    return when (project.mode) {
        ProjectMode.SITE -> state.services.firstOrNull { it.id == state.webServer }?.status ?: SvcStatus.STOPPED
        ProjectMode.SUPERVISOR -> {
            val supervisor = state.services.firstOrNull { it.id == "supervisord" }?.status ?: SvcStatus.STOPPED
            // Until supervisorctl has answered, a worker is at best on its way.
            if (supervisor == SvcStatus.RUNNING) worker?.status ?: SvcStatus.STARTING else supervisor
        }
        else -> state.services.firstOrNull { it.id == project.serviceId }?.status ?: SvcStatus.STOPPED
    }
}

private fun modesFor(runtime: ProjectRuntime): List<ProjectMode> = when (runtime) {
    ProjectRuntime.PHP -> listOf(ProjectMode.SITE, ProjectMode.DIRECT)
    ProjectRuntime.STATIC -> listOf(ProjectMode.SITE)
    ProjectRuntime.NODE -> listOf(ProjectMode.DIRECT, ProjectMode.PM2)
    ProjectRuntime.PYTHON, ProjectRuntime.GO, ProjectRuntime.RUST -> listOf(ProjectMode.DIRECT)
    ProjectRuntime.WORKER -> listOf(ProjectMode.SUPERVISOR)
}

private fun defaultMode(runtime: ProjectRuntime): ProjectMode = when (runtime) {
    ProjectRuntime.PHP, ProjectRuntime.STATIC -> ProjectMode.SITE
    ProjectRuntime.NODE, ProjectRuntime.PYTHON, ProjectRuntime.GO, ProjectRuntime.RUST -> ProjectMode.DIRECT
    ProjectRuntime.WORKER -> ProjectMode.SUPERVISOR
}

private fun defaultCommand(runtime: ProjectRuntime, mode: ProjectMode): String = when (runtime) {
    ProjectRuntime.NODE -> "node server.js"
    ProjectRuntime.PYTHON -> "python3 app.py"
    ProjectRuntime.GO -> "go run ."
    ProjectRuntime.RUST -> "cargo run --release"
    ProjectRuntime.PHP ->
        if (mode == ProjectMode.DIRECT) "\"\$PHP_BIN\" -S 0.0.0.0:{port} -t {webroot}" else ""
    ProjectRuntime.WORKER, ProjectRuntime.STATIC -> ""
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
