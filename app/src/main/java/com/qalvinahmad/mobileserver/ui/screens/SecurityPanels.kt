package com.qalvinahmad.mobileserver.ui.screens

import android.app.KeyguardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.AlertLevel
import com.qalvinahmad.mobileserver.core.Allowlist
import com.qalvinahmad.mobileserver.core.BackupInfo
import com.qalvinahmad.mobileserver.core.BackupSchedule
import com.qalvinahmad.mobileserver.core.Reach
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.SegmentedRow
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.bytes
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.Success
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import com.qalvinahmad.mobileserver.ui.theme.Warning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

// ---- Security (Settings) ----

@Composable
fun SecurityPanels(controller: ServerController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val report by controller.scanner.report.collectAsStateWithLifecycle()
    val audit by controller.audit.recent.collectAsStateWithLifecycle()
    var scanning by remember { mutableStateOf(false) }
    var lock by remember { mutableStateOf(controller.settings.appLock) }
    var lockMessage by remember { mutableStateOf<String?>(null) }
    var allowOn by remember { mutableStateOf(controller.settings.allowlistEnabled) }
    var allowText by remember { mutableStateOf(controller.settings.allowlist.joinToString("\n")) }
    var allowMessage by remember { mutableStateOf<String?>(null) }
    var showAudit by remember { mutableStateOf(false) }
    var auditMessage by remember { mutableStateOf<String?>(null) }

    val exportAudit = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/tab-separated-values")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            auditMessage = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(controller.audit.export().toByteArray()) } ?: error("Could not open the file.")
                    "Audit log exported."
                }.getOrElse { "Export failed: ${it.message}" }
            }
        }
    }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Open ports and access", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(
                    if (report.scannedAt == 0L) "Checks which ports answer on this phone and on the network, and which settings let people in."
                    else "Checked ${dateTime(report.scannedAt)}" + (report.address?.let { " from $it" } ?: ", no network address"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        }
        if (scanning) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent, trackColor = TextSecondary.copy(alpha = 0.15f))
        }
        for (f in report.findings) {
            Spacer(Modifier.height(8.dp))
            Text(
                f.title,
                style = MaterialTheme.typography.bodyMedium,
                color = when (f.level) {
                    AlertLevel.CRITICAL -> Danger
                    AlertLevel.WARNING -> Warning
                    AlertLevel.INFO -> TextPrimary
                },
            )
            Text(f.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        if (report.ports.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Divider()
            Spacer(Modifier.height(6.dp))
            for (p in report.ports) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.port.toString(), Modifier.width(56.dp), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(p.owner, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1)
                    Badge(if (p.reach == Reach.NETWORK) "Network" else "Local", if (p.reach == Reach.NETWORK) Warning else Success)
                }
            }
        }
        AppTextButton(modifier = Modifier.alignLabelStart(), enabled = !scanning, onClick = {
            scanning = true
            scope.launch {
                runCatching { controller.scanSecurity() }
                scanning = false
            }
        }) { Text(if (scanning) "Scanning…" else "Scan now", color = Accent) }
    }

    Panel {
        ToggleRow(
            "App lock",
            "Ask for your fingerprint, face or screen lock when the app opens and after a minute in the background.",
            lock,
        ) { on ->
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            if (on && !keyguard.isDeviceSecure) {
                lockMessage = "Set a screen lock in Android's settings first."
            } else {
                lock = on
                lockMessage = null
                controller.setAppLock(on)
            }
        }
        lockMessage?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Danger) }
    }

    Panel {
        ToggleRow(
            "IP allowlist",
            "Only these addresses reach the web server: sites, port 8080 and shared apps. The tunnel still works, because it connects from this phone.",
            allowOn,
        ) { allowOn = it }
        Spacer(Modifier.height(8.dp))
        Field(allowText, { allowText = it }, "Allowed addresses", "192.168.1.20\n192.168.1.0/24", lines = 4)
        Spacer(Modifier.height(4.dp))
        Text(
            "One per line. Apps on their own port, SSH and the Caddy main site on 8080 are not covered. A phone that helps this one must be on the list.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        allowMessage?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = if (it.startsWith("Saved")) Success else Danger) }
        AppTextButton(modifier = Modifier.alignLabelStart(), onClick = {
            val entries = Allowlist.parse(allowText)
            allowMessage = controller.setAllowlist(allowOn, entries) ?: "Saved. The web server reloads now."
        }) { Text("Save allowlist", color = Accent) }
    }

    Panel {
        Text("Audit log", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text(
            "Starts and stops, access settings, projects, backups and paired phones. Kept on this phone, without passwords or tokens.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(6.dp))
        for (e in audit.take(5)) AuditRow(e.at, e.action, e.detail)
        if (audit.isEmpty()) Text("Nothing recorded yet.", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        auditMessage?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = TextSecondary) }
        Row {
            AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { showAudit = true }) { Text("Show all", color = Accent) }
            AppTextButton(onClick = { exportAudit.launch("mobile-server-audit-${LocalDate.now()}.tsv") }) { Text("Export", color = Accent) }
        }
    }

    if (showAudit) {
        AlertDialog(
            onDismissRequest = { showAudit = false },
            title = { Text("Audit log") },
            text = {
                BlurScrollColumn(modifier = Modifier.heightIn(max = 480.dp), background = Overlay, edge = 28.dp) {
                    for (e in audit) AuditRow(e.at, e.action, e.detail)
                }
            },
            confirmButton = { AppTextButton(onClick = { showAudit = false }) { Text("Close", color = Accent) } },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}

@Composable
private fun AuditRow(at: Long, action: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Text(action, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(dateTime(at), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 2)
    }
}

// ---- Backups and recovery (Settings) ----

@Composable
fun BackupPanels(controller: ServerController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val plan by controller.backupSchedule.state.collectAsStateWithLifecycle()
    val list by controller.backups.list.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var hourText by remember(plan.hour) { mutableStateOf(plan.hour.toString()) }
    var keepText by remember(plan.keep) { mutableStateOf(plan.keep.toString()) }
    var confirmRestore by remember { mutableStateOf<File?>(null) }
    var pendingSave by remember { mutableStateOf<File?>(null) }
    var healing by remember { mutableStateOf(controller.settings.selfHealing) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
        val file = pendingSave
        pendingSave = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Could not open the file.")
                    "Saved ${file.name}."
                }.getOrElse { "Save failed: ${it.message}" }
            }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        controller.backupSchedule.setFolder(uri.toString())
        message = "Every new backup is also copied to that folder."
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(context.cacheDir, "avps-restore.tar.gz")
                    context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: error("Could not read the file.")
                    f
                }
            }
            staged.onSuccess { confirmRestore = it }.onFailure { message = "Could not read it: ${it.message}" }
        }
    }

    Panel {
        Text("Automatic backups", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text(
            "Every project folder, the manifest and MariaDB dumps in one .tar.gz, checked after it is made. node_modules, vendor and .git are skipped.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        SegmentedRow(BackupSchedule.values().map { it.label }, plan.schedule.ordinal) {
            controller.backupSchedule.set(BackupSchedule.values()[it], plan.hour, plan.keep)
        }
        Spacer(Modifier.height(8.dp))
        Row {
            Column(Modifier.weight(1f)) { Field(hourText, { hourText = it.filter(Char::isDigit).take(2) }, "Hour (0–23)", "3") }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Field(keepText, { keepText = it.filter(Char::isDigit).take(2) }, "Keep", "7") }
        }
        AppTextButton(modifier = Modifier.alignLabelStart(), onClick = {
            controller.backupSchedule.set(plan.schedule, hourText.toIntOrNull() ?: plan.hour, keepText.toIntOrNull() ?: plan.keep)
            message = "Saved."
        }) { Text("Save", color = Accent) }
        Text(
            buildString {
                append(plan.nextAt?.let { "Next: ${dateTime(it)}. " } ?: "")
                append(if (plan.lastAt > 0) "Last: ${dateTime(plan.lastAt)}. " else "No backup yet. ")
                append("Waits while the phone is overheating or the battery is under 20% and not charging.")
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Divider()
        Spacer(Modifier.height(8.dp))
        Text("Copy to a folder", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        Text(
            if (plan.folder.isEmpty()) "Backups live inside the app and go away with it. Pick a folder, such as one synced to the cloud, to keep copies outside."
            else "Copies go to ${android.net.Uri.parse(plan.folder).lastPathSegment ?: "the folder you picked"}, keeping as many as here.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        Row {
            AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { pickFolder.launch(null) }) {
                Text(if (plan.folder.isEmpty()) "Pick folder" else "Change folder", color = Accent)
            }
            if (plan.folder.isNotEmpty()) {
                AppTextButton(onClick = { controller.backupSchedule.setFolder("") }) { Text("Stop copying", color = TextSecondary) }
            }
        }
    }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Backups on this phone", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            AppTextButton(enabled = busy == null && !plan.running, onClick = {
                busy = "Backing up…"
                scope.launch {
                    controller.backupSchedule.run(automatic = false)
                    busy = null
                }
            }) { Text("Back up now", color = Accent) }
        }
        if (busy != null || plan.running) {
            Text(busy ?: plan.message ?: "Working…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent, trackColor = TextSecondary.copy(alpha = 0.15f))
        } else {
            (message ?: plan.message)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = TextSecondary) }
        }
        if (list.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        for (b in list) {
            Spacer(Modifier.height(6.dp))
            Divider()
            BackupRow(b, enabled = busy == null && !plan.running,
                onVerify = {
                    busy = "Checking ${b.file.name}…"
                    scope.launch {
                        message = controller.backups.verify(b.file).fold({ "${b.file.name} is intact." }, { "${b.file.name} is damaged: ${it.message}" })
                        busy = null
                    }
                },
                onRestore = { confirmRestore = b.file },
                onSave = { pendingSave = b.file; save.launch(b.file.name) },
                onDelete = { controller.deleteBackup(b.file) },
            )
        }
        Spacer(Modifier.height(6.dp))
        AppTextButton(modifier = Modifier.alignLabelStart(), enabled = busy == null, onClick = {
            pickFile.launch(arrayOf("application/gzip", "application/x-gzip", "*/*"))
        }) { Text("Restore from a file", color = Accent) }
    }

    Panel {
        ToggleRow(
            "Self-healing",
            "A service that stops after repeated failures is tried again after 5, 15 and 30 minutes, and you get a message each time. After that it waits for you.",
            healing,
        ) {
            healing = it
            controller.setSelfHealing(it)
        }
    }

    confirmRestore?.let { file ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("Restore ${file.name}?") },
            text = {
                Text(
                    "Project files from the backup replace the ones on the phone and its databases are imported. A backup of the current state is made first, so you can go back.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                AppTextButton(onClick = {
                    confirmRestore = null
                    busy = "Making a safety backup, then restoring…"
                    scope.launch {
                        message = controller.restoreBackup(file).fold(
                            { "Restored ${file.name}. Reinstall dependencies if projects need them." },
                            { "Restore failed: ${it.message}" },
                        )
                        busy = null
                    }
                }) { Text("Restore", color = Danger) }
            },
            dismissButton = { AppTextButton(onClick = { confirmRestore = null }) { Text("Cancel", color = TextSecondary) } },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}

@Composable
private fun BackupRow(b: BackupInfo, enabled: Boolean, onVerify: () -> Unit, onRestore: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dateTime(b.createdAt) + if (b.automatic) " · scheduled" else "", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Text(bytes(b.bytes), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
            when (b.verified) {
                true -> Badge("Checked", Success)
                false -> Badge("Damaged", Danger)
                null -> Badge("Not checked", TextSecondary)
            }
        }
        Row {
            AppTextButton(modifier = Modifier.alignLabelStart(), enabled = enabled, onClick = onVerify) { Text("Check", color = Accent) }
            AppTextButton(enabled = enabled && b.verified != false, onClick = onRestore) { Text("Restore", color = Accent) }
            AppTextButton(enabled = enabled, onClick = onSave) { Text("Save", color = Accent) }
            AppTextButton(enabled = enabled, onClick = onDelete) { Text("Delete", color = Danger) }
        }
    }
}
