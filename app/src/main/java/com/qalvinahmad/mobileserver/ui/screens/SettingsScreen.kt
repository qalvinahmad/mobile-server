package com.qalvinahmad.mobileserver.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.BuildConfig
import com.qalvinahmad.mobileserver.core.AppRelease
import com.qalvinahmad.mobileserver.core.Rootfs
import com.qalvinahmad.mobileserver.core.RuntimeKind
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.ui.AppButton
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.ButtonTone
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.ScreenTitle
import com.qalvinahmad.mobileserver.ui.SectionHeader
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.bytes
import com.qalvinahmad.mobileserver.ui.icons.Lucide
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import java.io.File
import kotlinx.coroutines.launch

private const val PHANTOM_COMMAND =
    "adb shell device_config put activity_manager max_phantom_processes 2147483647"

@Composable
fun SettingsScreen(state: ServerState, controller: ServerController, onBack: () -> Unit) {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    var ignoring by remember {
        mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName))
    }
    var confirmReset by remember { mutableStateOf(false) }
    val runtimes by controller.runtimes.state.collectAsStateWithLifecycle()
    val sshInstalled = runtimes.any { it.kind == RuntimeKind.SSH }
    val caddyInstalled = runtimes.any { it.kind == RuntimeKind.CADDY }
    var portText by remember(state.sshPort) { mutableStateOf(state.sshPort.toString()) }
    var manifestMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val exportManifest = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val result = runCatching {
            context.contentResolver.openOutputStream(uri)?.use {
                it.write(controller.projects.manifestJson().toByteArray())
            } ?: error("Could not open the selected file.")
        }
        manifestMessage = result.fold(
            onSuccess = { "Manifest exported." },
            onFailure = { "Export failed: ${it.message}" },
        )
    }
    val importManifest = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val result = runCatching {
            val text = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: error("Could not read the selected file.")
            controller.projects.importManifest(text)
        }
        manifestMessage = result.fold(
            onSuccess = { it ?: "Manifest imported. Check the Projects tab." },
            onFailure = { "Import failed: ${it.message}" },
        )
    }

    var backupBusy by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<File?>(null) }

    val saveBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        val file = pendingBackup
        pendingBackup = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        val result = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: error("Could not open the selected file.")
        }
        backupMessage = result.fold(
            onSuccess = { "Backup saved." },
            onFailure = { "Save failed: ${it.message}" },
        )
    }

    val pickRestore = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        backupMessage = "Restoring…"
        scope.launch {
            val result = runCatching {
                val staged = File(context.cacheDir, "avps-restore.tar.gz")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    staged.outputStream().use { input.copyTo(it) }
                } ?: error("Could not read the selected file.")
                controller.backups.restore(staged).getOrThrow()
            }
            backupBusy = false
            backupMessage = result.fold(
                onSuccess = { "Backup restored. Project files were merged into their folders." },
                onFailure = { "Restore failed: ${it.message}" },
            )
        }
    }

    fun createBackup() {
        if (backupBusy) return
        backupBusy = true
        backupMessage = "Creating backup…"
        scope.launch {
            controller.backups.create().fold(
                onSuccess = { result ->
                    pendingBackup = result.file
                    backupMessage = buildString {
                        append("${result.projects} project(s)")
                        if (result.databases > 0) append(", ${result.databases} database(s)")
                        append(", ${bytes(result.bytes)}. Choose where to save it.")
                    }
                    backupBusy = false
                    saveBackup.launch("mobile-server-backup.tar.gz")
                },
                onFailure = {
                    backupBusy = false
                    backupMessage = "Backup failed: ${it.message}"
                },
            )
        }
    }

    val updater = controller.updates.updater
    val autoCheck by controller.updates.enabled.collectAsStateWithLifecycle()
    var releases by remember { mutableStateOf(updater.cachedReleases()) }
    var checking by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var showChangelog by remember { mutableStateOf(false) }
    var changelog by remember { mutableStateOf(updater.cachedChangelog()) }
    var changelogLoading by remember { mutableStateOf(false) }
    val latest = releases.firstOrNull { !it.prerelease && it.apk != null }
    val hasUpdate = latest?.let { updater.isNewer(it.tag) } == true

    fun checkForUpdates() {
        if (checking) return
        checking = true
        updateError = null
        scope.launch {
            runCatching { controller.updates.check() }
                .onSuccess { releases = it }
                .onFailure { updateError = it.message ?: "Could not reach GitHub." }
            checking = false
        }
    }

    fun downloadAndInstall(release: AppRelease) {
        if (downloading) return
        if (!updater.canInstallPackages()) {
            updateError = "Allow this app to install unknown apps, then tap again."
            updater.requestInstallPermission()
            return
        }
        downloading = true
        progress = 0f
        updateError = null
        scope.launch {
            runCatching { updater.download(release) { value -> progress = value } }
                .onSuccess { apk -> runCatching { updater.install(apk) } }
                .onFailure { updateError = it.message ?: "Download failed." }
            downloading = false
        }
    }

    fun openChangelog() {
        showChangelog = true
        if (changelogLoading) return
        changelogLoading = true
        scope.launch {
            changelog = updater.changelog()
            changelogLoading = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoring = power.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Lucide.ArrowLeft,
                    contentDescription = "Back to Home",
                    tint = TextPrimary,
                )
            }
            Spacer(Modifier.width(4.dp))
            ScreenTitle("Settings")
        }
        BlurScrollColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader("Device")
            Panel {
                Text("Battery optimization", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ignoring) {
                        "Exempt. Android will not freeze the server when the screen is off."
                    } else {
                        "Not exempt. Some phones stop background processes after a while."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                AppButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}"),
                                )
                            )
                        }
                    },
                    enabled = !ignoring,
                ) {
                    Text(if (ignoring) "Already exempt" else "Request exemption")
                }
            }

            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Start automatically", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            "Starts the server again after a reboot or after Android closes the app, if it was running before. A server you stopped stays stopped.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = state.autoStart,
                        onCheckedChange = { controller.setAutoStart(it) },
                        modifier = Modifier.semantics {
                            contentDescription = "Start automatically"
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentInk,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceRaised,
                        ),
                    )
                }
                if (state.autoStart && !ignoring) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Request the battery exemption above as well. Without it, Android 12 and newer may not allow the restart in the background.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
            }

            Panel {
                Text("Phantom process killer", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Android 12+ may kill child processes with signal 9 when more than 32 are running. If services die without a log, raise the limit once from a computer with ADB:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ControlShape)
                        .background(Ink)
                        .border(1.dp, Line, ControlShape)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        PHANTOM_COMMAND,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = GeistMono),
                        color = TextPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    AppTextButton(onClick = { copy(context, PHANTOM_COMMAND) }) {
                        Text("Copy", color = Accent)
                    }
                }
            }

            SectionHeader("Server")
            Panel {
                Row {
                    Column(Modifier.weight(1f)) {
                        Text("Local address", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            state.localIp?.let { "http://$it:8080" } ?: "Not connected to Wi-Fi",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                AppTextButton(
                    modifier = Modifier.alignLabelStart(),
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Mobile Server diagnostics")
                            putExtra(Intent.EXTRA_TEXT, controller.exportLogs())
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, "Export logs"))
                        }
                    },
                ) {
                    Text("Export logs", color = Accent)
                }
            }

            SectionHeader("Notifications")
            TelegramPanel(controller)

            SectionHeader("Projects")
            Panel {
                Text("Project manifest", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Export the project list — name, runtime, port, command and web root — as JSON, or import it on another install. Project files are not included.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Row {
                    AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { exportManifest.launch("mobile-server-projects.json") }) {
                        Text("Export", color = Accent)
                    }
                    AppTextButton(
                        onClick = { importManifest.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    ) {
                        Text("Import", color = Accent)
                    }
                }
                manifestMessage?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
            }

            SectionHeader("Backups")
            Panel {
                Text("Project backup", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "One .tar.gz with every project folder, the manifest, and MariaDB dumps. node_modules, vendor and .git are skipped because they can be reinstalled.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Row {
                    AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { createBackup() }, enabled = !backupBusy) {
                        Text(if (backupBusy) "Working…" else "Create backup", color = Accent)
                    }
                    AppTextButton(
                        onClick = { pickRestore.launch(arrayOf("application/gzip", "application/x-gzip", "*/*")) },
                        enabled = !backupBusy,
                    ) {
                        Text("Restore", color = Accent)
                    }
                }
                if (backupBusy) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = TextSecondary.copy(alpha = 0.15f),
                    )
                }
                backupMessage?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Restoring merges files into the project folders and imports the archived manifest. Backups skip node_modules, vendor and .git, so reinstall dependencies if you restore onto a new install.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }

            SectionHeader("Remote access")
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("SSH server", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            when {
                                !sshInstalled -> "Install OpenSSH from Services → Runtimes first."
                                state.sshEnabled -> "Listening on port ${state.sshPort}. Key auth is enabled."
                                else -> "Installed but stopped."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    Switch(
                        checked = state.sshEnabled,
                        onCheckedChange = { controller.setSshEnabled(it) },
                        modifier = Modifier.semantics {
                            contentDescription = "Enable SSH server"
                        },
                        enabled = sshInstalled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentInk,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceRaised,
                        ),
                    )
                }
                if (sshInstalled) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { raw -> portText = raw.filter { it.isDigit() }.take(5) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Port", color = TextSecondary) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = ControlShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Accent,
                            unfocusedBorderColor = Line,
                            focusedContainerColor = Ink,
                            unfocusedContainerColor = Ink,
                            cursorColor = Accent,
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Password sign-in", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text(
                                if (state.sshPasswordAuth) {
                                    "Allowed. Set a root password in the terminal with passwd."
                                } else {
                                    "Disabled. Use a key in ~/.ssh/authorized_keys."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                        Switch(
                            checked = state.sshPasswordAuth,
                            onCheckedChange = { controller.setSshPasswordAuth(it) },
                            modifier = Modifier.semantics {
                                contentDescription = "Allow SSH password sign-in"
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AccentInk,
                                checkedTrackColor = Accent,
                                uncheckedThumbColor = TextSecondary,
                                uncheckedTrackColor = SurfaceRaised,
                            ),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Allowed range: 1024–65535. Put your public key in ~/.ssh/authorized_keys.",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                        AppTextButton(
                            onClick = { portText.toIntOrNull()?.let(controller::setSshPort) },
                            enabled = (portText.toIntOrNull() ?: 0) in 1024..65535 &&
                                portText.toIntOrNull() != state.sshPort,
                        ) {
                            Text("Apply", color = Accent)
                        }
                    }
                }
            }

            SectionHeader("Web server")
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("nginx", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            "Installed with the stack. Listens on port 8080.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    RadioButton(
                        selected = state.webServer == "nginx",
                        onClick = { controller.setWebServer("nginx") },
                        modifier = Modifier.semantics {
                            contentDescription = "Use nginx as the web server"
                        },
                        colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = TextSecondary),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Caddy", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            if (caddyInstalled) {
                                "Installed. Uses /etc/caddy/Caddyfile and port 8080."
                            } else {
                                "Install Caddy from Services → Runtimes to use it."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                    RadioButton(
                        selected = state.webServer == "caddy",
                        onClick = { controller.setWebServer("caddy") },
                        modifier = Modifier.semantics {
                            contentDescription = "Use Caddy as the web server"
                        },
                        enabled = caddyInstalled,
                        colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = TextSecondary),
                    )
                }
            }

            Panel {
                Text("Debian root filesystem", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        state.installing -> "Working…"
                        state.phase is Rootfs.Phase.Ready -> "Installed in app storage. Removing it deletes every file inside Debian."
                        else -> "Not installed."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                AppButton(
                    onClick = { confirmReset = true },
                    enabled = state.phase is Rootfs.Phase.Ready && !state.installing,
                    tone = ButtonTone.DANGER,
                ) {
                    Text("Remove Debian")
                }
            }

            SectionHeader("Updates")
            Panel {
                Text(
                    "Mobile Server ${updater.currentVersion}",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        checking -> "Checking GitHub releases…"
                        updateError != null -> updateError!!
                        latest == null -> "No release found yet."
                        hasUpdate -> "${latest.name} is available. You have ${updater.currentVersion}."
                        else -> "You are on the latest release."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (updateError != null) Danger else TextSecondary,
                )
                if (hasUpdate && latest != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append(latest.tag)
                            latest.apk?.size?.takeIf { it > 0 }?.let {
                                append(" · ")
                                append("%.1f MB".format(it / 1024.0 / 1024.0))
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent,
                        trackColor = TextSecondary.copy(alpha = 0.15f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Downloading ${(progress * 100).toInt()}%…",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Check automatically", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            "Twice a day while the app runs. A new version shows on Home, as a notification and on Telegram.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = autoCheck,
                        onCheckedChange = { controller.updates.setEnabled(it) },
                        modifier = Modifier.semantics { contentDescription = "Check for updates automatically" },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AccentInk,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceRaised,
                        ),
                    )
                }
                Spacer(Modifier.height(12.dp))
                AppButton(
                    onClick = { checkForUpdates() },
                    enabled = !checking && !downloading,
                    modifier = Modifier.fillMaxWidth(),
                    tone = ButtonTone.SECONDARY,
                ) {
                    Text(if (checking) "Checking…" else "Check for updates")
                }
                if (hasUpdate && latest != null) {
                    Spacer(Modifier.height(8.dp))
                    AppButton(
                        onClick = { downloadAndInstall(latest) },
                        enabled = !downloading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (downloading) "Downloading…" else "Download and install")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { openChangelog() }) {
                        Text("Changelog", color = Accent)
                    }
                    Spacer(Modifier.weight(1f))
                    AppTextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(
                                            latest?.let {
                                                "https://github.com/qalvinahmad/mobile-server/releases/tag/${it.tag}"
                                            } ?: "https://github.com/qalvinahmad/mobile-server/releases",
                                        ),
                                    ),
                                )
                            }
                        },
                    ) {
                        Text("GitHub", color = TextSecondary)
                    }
                }
            }

            SectionHeader("About")
            Panel {
                Text("Mobile Server ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Debian runs under proot. proot and its loader are bundled from Homedroid (GPL-2.0-or-later). cloudflared is bundled from Cloudflare (Apache-2.0). The font is Geist (OFL-1.1), the icons are Lucide (ISC) and the blur is Haze (Apache-2.0). The app is GPL-3.0 and is based on AndroidVPS by bayurifkialghifari. Not affiliated with Cloudflare.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Remove Debian?") },
            text = { Text("Every file, database and site inside Debian will be deleted. This cannot be undone.") },
            confirmButton = {
                AppTextButton(onClick = {
                    confirmReset = false
                    controller.reset()
                }) {
                    Text("Remove", color = Danger)
                }
            },
            dismissButton = {
                AppTextButton(onClick = { confirmReset = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }

    if (showChangelog) {
        AlertDialog(
            onDismissRequest = { showChangelog = false },
            title = { Text("Changelog") },
            text = {
                Column {
                    if (changelogLoading) {
                        Text(
                            "Fetching the latest changelog…",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    BlurScrollColumn(
                        modifier = Modifier.heightIn(max = 460.dp),
                        background = Overlay,
                        edge = 28.dp,
                    ) {
                        SelectionContainer {
                            Text(
                                changelog.ifBlank { "No changelog yet." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                AppTextButton(onClick = { showChangelog = false }) {
                    Text("Close", color = Accent)
                }
            },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Mobile Server", text))
}
