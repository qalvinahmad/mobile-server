package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.qalvinahmad.mobileserver.service.ServerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SvcStatus { STOPPED, STARTING, RUNNING, ERROR }

data class ServiceUi(
    val id: String,
    val label: String,
    val detail: String,
    val port: Int?,
    val status: SvcStatus = SvcStatus.STOPPED,
    val message: String? = null,
    val logs: List<String> = emptyList(),
)

data class ServerState(
    val phase: Rootfs.Phase = Rootfs.Phase.Absent,
    val stackInstalled: Boolean = false,
    val installing: Boolean = false,
    val stackInstalling: Boolean = false,
    val installLog: List<String> = emptyList(),
    val running: Boolean = false,
    val services: List<ServiceUi> = emptyList(),
    val activity: List<String> = emptyList(),
    val tokenSet: Boolean = false,
    val localIp: String? = null,
    val webServer: String = "nginx",
    val sshEnabled: Boolean = false,
    val sshPort: Int = 2222,
    val sshPasswordAuth: Boolean = false,
    val autoStart: Boolean = false,
    val error: String? = null,
)

private data class ServiceDef(
    val id: String,
    val label: String,
    val detail: String,
    val port: Int?,
    val argv: List<String>,
    val env: Map<String, String> = emptyMap(),
    val direct: Boolean = false,
    val workdir: String = "/root",
    /** Starts the process instead of [argv]. */
    val launch: (() -> Process)? = null,
)

class ServerController(private val ctx: Context) {

    val paths = Paths(ctx).also { it.ensure() }
    val proot = Proot(ctx, paths)
    val rootfs = Rootfs(ctx, paths)
    val terminal = TerminalSession(proot, paths)
    val settings = Settings(ctx)

    private val secrets by lazy {
        val key = MasterKey.Builder(ctx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            ctx,
            "avps_secrets",
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    val runtimes = RuntimeManager(ctx, paths, proot, rootfs)
    val projects = ProjectManager(ctx, paths, proot, runtimes, rootfs)
    val schedules = ScheduleManager(paths, proot, rootfs)
    val databases = DatabaseManager(ctx, paths, proot)
    val backups = BackupManager(paths, proot, projects, rootfs)
    val tunnels = TunnelManager(ctx, paths, secrets)
    val jev = JevManager(paths, settings)
    val backend = BackendManager(paths, settings)
    val containers = ContainerManager(paths, proot, rootfs, ctx)
    val health = HealthMonitor(projects)
    val metrics = MetricsSampler(paths) { serverRootPids() }
    val cluster = ClusterManager(ctx, paths, proot, projects, containers, runtimes, metrics, { secrets }, ::logActivity)
    val workers = WorkerMonitor(proot) { runners["supervisord"]?.pid() != null }
    val telegram = Telegram(runCatching { secrets }.getOrNull())
    val notifier = Notifier(ctx)
    val battery = BatteryMonitor(ctx)
    val audit = AuditLog(paths.files)
    val scanner = ExposureScanner()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runners = LinkedHashMap<String, Runner>()
    private var stackJob: Job? = null
    private var rootfsJob: Job? = null

    /** The last run was cut off and nothing has brought the server back yet. */
    private var interrupted = false
    private var interruptionReported = false

    private val _state = MutableStateFlow(
        ServerState(
            phase = if (rootfs.installed) Rootfs.Phase.Ready else Rootfs.Phase.Absent,
            stackInstalled = stackInstalled(),
            tokenSet = token().isNotBlank(),
            localIp = localIp(),
            webServer = settings.webServer,
            sshEnabled = settings.sshEnabled,
            sshPort = settings.sshPort,
            sshPasswordAuth = settings.sshPasswordAuth,
            autoStart = settings.autoStart,
            activity = listOf("Ready. Install Debian to begin."),
        )
    )
    val state: StateFlow<ServerState> = _state.asStateFlow()

    val alerts = AlertMonitor(ctx, settings, telegram, state, projects, health, workers, metrics)

    val traffic = TrafficMeter(
        paths.files,
        paths.rootfs,
        settings,
        projects = { projects.state.value.map { MeteredProject(it.slug, it.name, site = it.isSite && it.enabled) } },
    ) { window, raised, bytes, limit, lastedMs ->
        alerts.trafficLimit(window, raised, bytes, limit, lastedMs)
        if (raised) {
            notifier.trafficLimit(window, AlertMonitor.trafficText(window, bytes, limit))
            logActivity("Traffic limit ${window.label} reached")
        } else {
            notifier.clearTrafficLimit(window)
        }
    }

    val updates = UpdateChecker(Updater(ctx), settings) { release ->
        notifier.update(release.version)
        alerts.updateAvailable(release)
        logActivity("Mobile Server ${release.version} is available")
    }

    val resources = ResourceGovernor(ctx, settings, metrics, object : ResourceHost {
        override fun running() = _state.value.running
        override fun runningServices() = _state.value.services.filter { it.status == SvcStatus.RUNNING }.associate { it.id to it.label }
        override fun pids(id: String) = listOfNotNull(runners[id]?.pid())
        override fun pause(id: String) {
            runners[id]?.stop()
        }
        override fun resume(id: String) {
            if (_state.value.running && buildDefs().any { it.id == id }) startService(id)
        }
        override fun changed(pressure: Pressure, previous: Pressure, reasons: List<String>, paused: Collection<String>, resumed: Collection<String>) {
            val why = reasons.joinToString("; ")
            if (paused.isNotEmpty()) {
                logActivity("Under pressure ($why), paused ${paused.joinToString(", ")}")
                audit.record("Paused heavy services", "${paused.joinToString(", ")}: $why")
            }
            if (resumed.isNotEmpty()) {
                logActivity("Phone recovered, resumed ${resumed.joinToString(", ")}")
                audit.record("Resumed heavy services", resumed.joinToString(", "))
            }
            if (paused.isEmpty() && resumed.isEmpty() && pressure != previous) {
                logActivity("Pressure ${pressure.label.lowercase()}${if (why.isNotEmpty()) ": $why" else ""}")
            }
            alerts.pressureChanged(pressure, previous, reasons, paused, resumed)
        }
    })

    val uptime = UptimeTracker(paths.files, state, projects, health, cluster)

    val backupSchedule = BackupScheduler(ctx, settings, backups, resources.state) { automatic, result, pruned ->
        result.onSuccess {
            logActivity("${if (automatic) "Scheduled backup" else "Backup"} ${it.file.name} done and checked")
            audit.record(if (automatic) "Scheduled backup" else "Backup created", "${it.file.name}, ${AlertMonitor.size(it.bytes)}")
        }.onFailure {
            logActivity("Backup failed: ${it.message}")
            audit.record("Backup failed", it.message ?: "")
        }
        if (pruned.isNotEmpty()) logActivity("Removed old backups: ${pruned.joinToString(", ")}")
        alerts.backupFinished(automatic, result)
    }

    /** Restart attempts per service after it gave up, reset once it stays up. */
    private val healAttempts = HashMap<String, Int>()

    init {
        runtimes.onDefaultChanged = { kind ->
            if (kind == RuntimeKind.PHP && _state.value.running) {
                prepareRuntime()
                runners["php"]?.stop()
                startService("php")
            }
        }
        projects.onChanged = { change, id -> handleProjectChange(change, id) }
        projects.onStopService = { id -> stopService(id) }
        projects.otherPorts = { containers.state.value.map { it.port }.toSet() + cluster.ports() + settings.sshPort }
        containers.takenPorts = {
            projects.state.value.map { it.port }.toSet() + ProjectManager.RESERVED_PORTS + cluster.ports() + settings.sshPort
        }
        containers.onStop = { id -> stopService(id) }
        containers.onChanged = { id, start ->
            reconcile()
            cluster.changed("container:$id")
            if (start) {
                stopService("container:$id")
                startService("container:$id")
            }
        }
        schedules.onChanged = {
            reconcile()
            if (_state.value.running && schedules.jobs.value.any { it.enabled }) {
                startService("cron")
            }
        }
        runtimes.onChanged = {
            jev.refresh()
            backend.refresh()
            reconcile()
            scope.launch { databases.refresh() }
        }
        tunnels.onApplied = {
            if (_state.value.running) startService("tunnel")
        }
        tunnels.onConnectorToken = { token -> setToken(token) }
        cluster.onBalancer = { reloadWebServer() }
        cluster.onNode = { device, up, lastedMs ->
            logActivity(if (up) "${device.name} is back" else "${device.name} stopped answering")
            alerts.nodeChanged(device.name, up, lastedMs)
        }
        cluster.onFailover = { service, from, to ->
            val name = projects.find(service.substringAfter(':'))?.name ?: service
            audit.record("Failover", "$name moved from ${from.name} to ${to.name}")
            alerts.failover(name, from.name, to.name)
        }
        cluster.onAudit = { action, detail -> audit.record(action, detail) }
        cluster.ownExtras = {
            val r = resources.state.value
            buildMap {
                r.reading.temperature?.let { put("temperature", it.toDouble()) }
                put("pressure", r.pressure.name)
                put("version", com.qalvinahmad.mobileserver.BuildConfig.VERSION_NAME)
                put("uptime", android.os.SystemClock.elapsedRealtime() / 1000)
            }
        }
        metrics.start(scope)
        cluster.start(scope) { _state.value.running }
        health.start(scope) { _state.value.running }
        telegram.start(scope)
        alerts.start(scope)
        battery.start(scope)
        traffic.start(scope)
        updates.start(scope)
        resources.start(scope)
        uptime.start(scope)
        backupSchedule.start(scope)
        handleInterruption()
        killOrphans()
        reconcile()
    }

    private fun handleInterruption() {
        val wasRunning = settings.serverRunning
        val stoppedByUser = wasRunning &&
            AutoStart.stoppedByUser(AutoStart.processExits(ctx), settings.serverStartedAt)
        when (AutoStart.decide(wasRunning, settings.autoStart, stoppedByUser)) {
            AfterInterruption.NOTHING -> return
            AfterInterruption.REPORT -> {
                settings.serverRunning = false
                alerts.serverWasKilled(restarted = false)
            }
            // Application.onCreate is too early to start a foreground service: Android only
            // lifts the background limits once the receiver, service or activity runs.
            AfterInterruption.RESTART -> interrupted = true
        }
        logActivity("The server was still running when the app was last closed")
    }

    /**
     * Starts the server again when the last run was cut off and "Start automatically" is on.
     * Does nothing otherwise. [service] is set when Android recreated the service itself.
     */
    fun resumeInterrupted(service: ServerService? = null) {
        if (!interrupted || !rootfs.installed) return
        if (service == null) {
            try {
                ServerService.start(ctx)
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException, which only exists on Android 12+.
                resumeRefused()
                return
            }
        }
        interrupted = false
        if (!interruptionReported) alerts.serverWasKilled(restarted = true)
        logActivity("Starting the server again")
        bringUp(startService = false)
    }

    /** Android did not allow the foreground service. The next time the app opens it tries again. */
    fun resumeRefused() {
        if (!interrupted || interruptionReported) return
        interruptionReported = true
        logActivity("Android did not allow starting the server in the background")
        alerts.serverWasKilled(restarted = false)
        ServerService.notifyRefused(ctx)
    }

    fun setAutoStart(enabled: Boolean) {
        audit.record(if (enabled) "Start automatically on" else "Start automatically off")
        settings.autoStart = enabled
        _state.update { it.copy(autoStart = enabled) }
        // Whether Android recreates the service depends on its last onStartCommand.
        if (_state.value.running) ServerService.start(ctx)
        logActivity(if (enabled) "Start automatically enabled" else "Start automatically disabled")
    }

    /** Roots for the CPU sampler: the app process plus every supervised tree. */
    private fun serverRootPids(): List<Int> = buildList {
        add(android.os.Process.myPid())
        terminal.pid()?.let { add(it) }
        for (runner in runners.values) runner.pid()?.let { add(it) }
    }

    /**
     * proot's tracees can outlive a force-stopped app. At process start every other process
     * with our uid is a leftover from the previous run, so remove it before binding ports.
     */
    private fun killOrphans() {
        val myPid = android.os.Process.myPid()
        val myUid = android.os.Process.myUid()
        val keep = setOfNotNull(myPid, terminal.pid())
        var killed = 0
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid in keep) return@forEach
            val uid = runCatching {
                File(dir, "status").useLines { lines ->
                    lines.firstOrNull { it.startsWith("Uid:") }
                        ?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toInt()
                }
            }.getOrNull()
            // A tracee under proot can be ptraced in a way that hides its status from
            // another process. Fall back to the command line for known guest programs.
            if (uid != null && uid != myUid) return@forEach
            if (uid == null && !looksLikeGuestProcess(dir)) return@forEach
            if (runCatching { Os.kill(pid, OsConstants.SIGKILL) }.isSuccess) killed++
        }
        if (killed > 0) logActivity("Cleaned up $killed leftover processes")
    }

    private fun looksLikeGuestProcess(dir: File): Boolean {
        val comm = runCatching { File(dir, "comm").readText().trim() }.getOrDefault("")
        val cmd = runCatching {
            File(dir, "cmdline").readText().replace('\u0000', ' ')
        }.getOrDefault("")
        val haystack = "$comm $cmd".lowercase()
        return GUEST_MARKERS.any { haystack.contains(it) }
    }

    fun token(): String = runCatching { secrets.getString("cf_token", "").orEmpty() }.getOrDefault("")

    fun setToken(value: String) {
        val token = value.trim()
        audit.record(if (token.isBlank()) "Tunnel token removed" else "Tunnel token set")
        runCatching { secrets.edit().putString("cf_token", token).apply() }
        _state.update { it.copy(tokenSet = token.isNotBlank()) }
        runners["tunnel"]?.stop()
        reconcile()
        if (token.isNotBlank() && _state.value.running) {
            startService("tunnel")
        }
    }

    fun setWebServer(value: String) {
        if (value == settings.webServer) return
        settings.webServer = value
        audit.record("Web server changed", value)
        _state.update { it.copy(webServer = value) }
        prepareRuntime()
        runners[if (value == "caddy") "nginx" else "caddy"]?.stop()
        reconcile()
        if (_state.value.running) startService(value)
        logActivity("Web server set to $value")
    }

    fun setSshEnabled(enabled: Boolean) {
        settings.sshEnabled = enabled
        audit.record(if (enabled) "SSH on" else "SSH off", "port ${settings.sshPort}")
        _state.update { it.copy(sshEnabled = enabled) }
        reconcile()
        if (!enabled) {
            runners["ssh"]?.stop()
        } else if (_state.value.running) {
            startService("ssh")
        }
        logActivity(if (enabled) "SSH enabled" else "SSH disabled")
    }

    fun setSshPasswordAuth(enabled: Boolean) {
        settings.sshPasswordAuth = enabled
        audit.record(if (enabled) "SSH password login on" else "SSH password login off")
        _state.update { it.copy(sshPasswordAuth = enabled) }
        reconcile()
        if (settings.sshEnabled && _state.value.running) {
            runners["ssh"]?.stop()
            startService("ssh")
        }
    }

    fun setSshPort(port: Int) {
        val safe = port.coerceIn(1024, 65535)
        settings.sshPort = safe
        audit.record("SSH port changed", safe.toString())
        _state.update { it.copy(sshPort = safe) }
        reconcile()
        if (settings.sshEnabled && _state.value.running) {
            runners["ssh"]?.stop()
            startService("ssh")
        }
    }

    fun setJevEnabled(enabled: Boolean) {
        jev.setEnabled(enabled)
        restartJev()
        logActivity(if (enabled) "Jev Ultrafast enabled" else "Jev Ultrafast disabled")
    }

    /** Returns an error message, or null on success. */
    fun saveJevKeys(typesafe: String, text: String): String? =
        jev.saveKeys(typesafe, text).also { if (it == null) restartJev() }

    fun setBackendEnabled(enabled: Boolean) {
        backend.setEnabled(enabled)
        if (!enabled) runners["backend"]?.stop()
        reconcile()
        if (enabled && _state.value.running) startService("backend")
        logActivity(if (enabled) "Backend enabled" else "Backend disabled")
    }

    private fun restartJev() {
        runners["jev"]?.stop()
        reconcile()
        if (jev.state.value.enabled && _state.value.running) startService("jev")
    }

    fun installRootfs() {
        if (rootfsJob?.isActive == true || _state.value.installing) return
        rootfsJob = scope.launch {
            _state.update { it.copy(installing = true, error = null) }
            logActivity("Installing Debian…")
            try {
                rootfs.install { phase -> _state.update { it.copy(phase = phase) } }
                _state.update {
                    it.copy(
                        phase = Rootfs.Phase.Ready,
                        installing = false,
                        stackInstalled = stackInstalled(),
                    )
                }
                _state.update { it.copy(activity = emptyList()) }
                logActivity("Debian installed")
                runtimes.refresh()
                projects.ensureConfigs()
                reconcile()
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        installing = false,
                        phase = Rootfs.Phase.Failed(e.message ?: "Install failed"),
                        error = e.message,
                    )
                }
                logActivity("Install failed: ${e.message}")
            }
        }
    }

    fun installStack(withMariaDb: Boolean) {
        if (stackJob?.isActive == true || !rootfs.installed) return
        stackJob = scope.launch {
            _state.update { it.copy(stackInstalling = true, installLog = emptyList(), error = null) }
            logActivity("Installing stack…")
            try {
                val script = File(paths.scripts, "install-stack.sh")
                ctx.assets.open("scripts/install-stack.sh").use { input ->
                    script.outputStream().use { input.copyTo(it) }
                }
                script.setExecutable(true)
                val rc = proot.run(
                    listOf("/bin/sh", "/mnt/shared/scripts/install-stack.sh"),
                    mapOf("AVPS_MARIADB" to if (withMariaDb) "1" else "0"),
                ) { line -> appendInstall(line) }
                flushInstall()
                if (rc == 0) {
                    File(paths.rootfs, "root/.avps-stack").writeText("1\n")
                    prepareRuntime()
                    appendInstall("Stack ready.")
                    _state.update { it.copy(stackInstalling = false, stackInstalled = true) }
                    logActivity("Stack installed")
                    runtimes.refresh()
                    projects.ensureConfigs()
                    reconcile()
                } else {
                    appendInstall("Installer exited with code $rc")
                    _state.update { it.copy(stackInstalling = false) }
                    logActivity("Stack install failed ($rc)")
                }
            } catch (e: Exception) {
                flushInstall()
                appendInstall("Installer failed: ${e.message}")
                _state.update { it.copy(stackInstalling = false) }
                logActivity("Stack install failed: ${e.message}")
            }
        }
    }

    fun startAll() {
        if (!rootfs.installed) return
        if (!_state.value.running) {
            alerts.serverStarted()
            audit.record("Server started")
        }
        interrupted = false
        bringUp(startService = true)
        logActivity("Server started")
    }

    private fun bringUp(startService: Boolean) {
        rootfs.refresh()
        prepareRuntime()
        writeAllowlist()
        Logs.rotateAll(File(paths.rootfs, "var/log/nginx"))
        schedules.writeCronFiles()
        projects.ensureConfigs()
        reconcile()
        settings.serverStartedAt = System.currentTimeMillis()
        settings.serverRunning = true
        _state.update { it.copy(running = true, localIp = localIp(), error = null) }
        cluster.poke()
        if (startService) ServerService.start(ctx)
        for (def in buildDefs()) runner(def).start()
    }

    fun stopAll() {
        for (runner in runners.values.toList()) runner.stop()
        health.clear()
        interrupted = false
        if (_state.value.running) {
            alerts.serverStopped()
            audit.record("Server stopped")
        }
        settings.serverRunning = false
        _state.update { it.copy(running = false) }
        cluster.poke()
        ServerService.stop(ctx)
        logActivity("Server stopped")
    }

    fun startService(id: String) {
        if (!_state.value.running) {
            startAll()
            return
        }
        val def = buildDefs().firstOrNull { it.id == id } ?: return
        runner(def).start()
    }

    fun stopService(id: String) {
        runners[id]?.stop()
    }

    /** Started from the app: recorded, and no longer paused by the resource manager. */
    fun userStartService(id: String) {
        resources.forget(id)
        healAttempts.remove(id)
        audit.record("Service started", labelOf(id))
        startService(id)
    }

    fun userStopService(id: String) {
        resources.forget(id)
        audit.record("Service stopped", labelOf(id))
        stopService(id)
    }

    private fun labelOf(id: String) = _state.value.services.firstOrNull { it.id == id }?.label ?: id

    // ---- Security ----

    fun setAppLock(enabled: Boolean) {
        settings.appLock = enabled
        audit.record(if (enabled) "App lock on" else "App lock off")
    }

    /** Returns what is wrong with the list, or null after it was saved and applied. */
    fun setAllowlist(enabled: Boolean, entries: List<String>): String? {
        entries.firstNotNullOfOrNull { Allowlist.problem(it) }?.let { return it }
        if (enabled && entries.isEmpty()) return "Add at least one address, or switch the allowlist off."
        settings.allowlistEnabled = enabled
        settings.allowlist = entries
        audit.record(if (enabled) "IP allowlist on" else "IP allowlist off", entries.joinToString(", "))
        writeAllowlist()
        reloadWebServer()
        return null
    }

    private fun writeAllowlist() {
        val entries = settings.allowlist.takeIf { settings.allowlistEnabled }
        runCatching {
            val nginx = File(paths.rootfs, "etc/nginx/conf.d/avps-00-allowlist.conf")
            if (entries != null && nginx.parentFile?.isDirectory == true) nginx.writeText(Allowlist.nginx(entries)) else nginx.delete()
            val caddy = File(paths.rootfs, "etc/caddy/conf.d/avps-00-allow.caddy")
            if (caddy.parentFile?.isDirectory == true) caddy.writeText(Allowlist.caddy(entries))
        }
    }

    /** Looks for open ports and risky settings. */
    suspend fun scanSecurity(): SecurityReport {
        val s = _state.value
        val known = HashMap<Int, String>()
        for (svc in s.services) svc.port?.let { known[it] = svc.label }
        for (p in projects.state.value) if (p.port in 1..65535) known.putIfAbsent(p.port, p.name)
        for (c in containers.state.value) if (c.port > 0) known.putIfAbsent(c.port, c.name)
        for ((id, share) in cluster.state.value.shares) known[share.port] = "Balancer for ${projects.find(id.substringAfter(':'))?.name ?: id}"
        known[ClusterManager.PORT] = "Help another phone"
        known.putIfAbsent(settings.sshPort, "OpenSSH")
        val report = scanner.scan(localIp(), known) { open -> findings(open) }
        audit.record("Security scan", "Open ports: ${report.ports.size}. Findings: ${report.findings.size}.")
        return report
    }

    private fun findings(open: List<OpenPort>): List<SecurityFinding> = buildList {
        val s = _state.value
        val network = open.filter { it.reach == Reach.NETWORK }
        for (p in network.filter { it.port in ExposureScanner.SENSITIVE }) {
            add(SecurityFinding(AlertLevel.CRITICAL, "${p.owner} is open to the network", "Port ${p.port} answers on ${localIp() ?: "the phone's address"}. Bind it to 127.0.0.1 or stop it."))
        }
        if (s.sshEnabled && s.sshPasswordAuth) {
            add(SecurityFinding(AlertLevel.WARNING, "SSH accepts passwords", "Keys cannot be guessed; passwords can. Switch password login off once your key works."))
        }
        if (network.isNotEmpty() && !settings.allowlistEnabled) {
            add(SecurityFinding(AlertLevel.WARNING, "Anyone on this network can reach the server", "${if (network.size == 1) "1 port answers" else "${network.size} ports answer"} on the network. An IP allowlist limits the web server to the addresses you name."))
        }
        if (s.tokenSet) {
            add(SecurityFinding(AlertLevel.INFO, "Public through Cloudflare Tunnel", "The tunnel's hostnames reach the server from the internet. Protect admin pages with Cloudflare Access."))
        }
        if (cluster.state.value.helping) {
            add(SecurityFinding(AlertLevel.INFO, "Other phones can send work here", "Only phones with the pairing code get in. Make a new code if it was shared too widely."))
        }
        if (!settings.appLock) {
            add(SecurityFinding(AlertLevel.INFO, "The app opens without a screen lock", "Anyone holding the unlocked phone can stop the server or read tokens. Turn on App lock."))
        }
        if (isEmpty()) add(SecurityFinding(AlertLevel.INFO, "Nothing to fix", "No sensitive port is open to the network."))
    }

    // ---- Backups ----

    /** Makes a safety backup first, so a restore can be undone. */
    suspend fun restoreBackup(file: File): Result<Unit> {
        audit.record("Backup restore started", file.name)
        val safety = backupSchedule.run(automatic = false)
        if (safety.isFailure) return Result.failure(IllegalStateException("Could not make a safety backup first: ${safety.exceptionOrNull()?.message}"))
        val result = backups.restore(file)
        audit.record(if (result.isSuccess) "Backup restored" else "Backup restore failed", "${file.name}${result.exceptionOrNull()?.message?.let { ": $it" } ?: ""}")
        if (result.isSuccess) logActivity("Restored ${file.name}; the state before is in ${safety.getOrNull()?.file?.name}")
        return result
    }

    fun deleteBackup(file: File) {
        backups.delete(file)
        audit.record("Backup deleted", file.name)
    }

    fun setSelfHealing(enabled: Boolean) {
        settings.selfHealing = enabled
        audit.record(if (enabled) "Self-healing on" else "Self-healing off")
    }

    /**
     * A service that gave up after repeated failures gets up to three more tries, after 5, 15
     * and 30 minutes, in case what it needed came back. Then it waits for the user.
     */
    private fun heal(id: String, label: String) {
        if (!settings.selfHealing) return
        val attempt = synchronized(healAttempts) { (healAttempts[id] ?: 0) + 1 }
        if (attempt > HEAL_DELAYS_MIN.size) {
            alerts.selfHeal(label, attempt - 1, last = true)
            return
        }
        synchronized(healAttempts) { healAttempts[id] = attempt }
        scope.launch {
            delay(HEAL_DELAYS_MIN[attempt - 1] * 60_000L)
            val now = _state.value
            val svc = now.services.firstOrNull { it.id == id } ?: return@launch
            if (!now.running || svc.status != SvcStatus.ERROR || id in resources.state.value.paused) return@launch
            logActivity("Self-healing: starting $label again (attempt $attempt)")
            audit.record("Self-healing restart", "$label, attempt $attempt")
            alerts.selfHeal(label, attempt, last = false)
            startService(id)
        }
    }

    fun reset() {
        audit.record("Debian removed")
        stopAll()
        projects.clear()
        runners.clear()
        val job = scope.launch {
            _state.update { it.copy(installing = true, phase = Rootfs.Phase.Absent) }
            runCatching {
                ProcessBuilder("/system/bin/rm", "-rf", "--", paths.rootfs.path).start().waitFor()
            }
            runCatching { File(paths.tmp, "debian-arm64.tar.xz").delete() }
            _state.update {
                ServerState(
                    phase = Rootfs.Phase.Absent,
                    tokenSet = token().isNotBlank(),
                    localIp = localIp(),
                    autoStart = settings.autoStart,
                    activity = listOf("Root filesystem removed."),
                )
            }
        }
        rootfsJob = job
    }

    fun exportLogs(): String = buildString {
        appendLine("Mobile Server diagnostics")
        appendLine("phase=${_state.value.phase}")
        appendLine("stack=${_state.value.stackInstalled} running=${_state.value.running}")
        appendLine("ip=${_state.value.localIp}")
        appendLine()
        appendLine("== activity ==")
        _state.value.activity.forEach(::appendLine)
        appendLine()
        appendLine("== install ==")
        _state.value.installLog.forEach(::appendLine)
        appendLine()
        appendLine("== projects ==")
        for (project in projects.state.value) {
            appendLine(
                "${project.name} runtime=${project.runtime.key} version=${project.version} " +
                    "mode=${project.mode.key} port=${project.port} enabled=${project.enabled} path=${project.path}",
            )
        }
        appendLine()
        appendLine("== project operations ==")
        projects.log.value.forEach(::appendLine)
        appendLine()
        appendLine("== scheduled jobs ==")
        appendLine("cron=${schedules.cronInstalled} jobs=${schedules.jobs.value.size}")
        schedules.jobs.value.forEach {
            appendLine("${it.name} schedule=${it.schedule} enabled=${it.enabled} wd=${it.workdir} cmd=${it.command}")
        }
        appendLine()
        val pgVersion = File(paths.rootfs, "usr/lib/postgresql").list()
            ?.filter { it.toIntOrNull() != null }?.maxByOrNull { it.toInt() }
        appendLine("== databases ==")
        appendLine(
            "mariadb=${File(paths.rootfs, "usr/sbin/mariadbd").exists()} " +
                "postgres=${pgVersion != null && File(paths.rootfs, "var/lib/postgresql/$pgVersion/main/PG_VERSION").exists()} " +
                "pg_version=${pgVersion ?: "none"}",
        )
        appendLine()
        appendLine("== tunnel routes ==")
        val tunnelState = tunnels.state.value
        appendLine(
            "api=${tunnelState.apiTokenSet} account=${tunnelState.accountName} " +
                "tunnel=${tunnelState.tunnelName} routes=${tunnelState.routes.size}",
        )
        tunnelState.log.forEach(::appendLine)
        for (service in _state.value.services) {
            appendLine()
            appendLine("== ${service.id} ==")
            service.logs.forEach(::appendLine)
        }
    }

    fun reconcile() {
        val defs = buildDefs()
        val existing = _state.value.services.associateBy { it.id }
        val list = defs.map { def ->
            existing[def.id]?.copy(label = def.label, detail = def.detail, port = def.port)
                ?: ServiceUi(def.id, def.label, def.detail, def.port)
        }
        _state.update { it.copy(services = list) }
        for ((id, runner) in runners.toList()) {
            if (defs.none { it.id == id }) {
                runner.stop()
                runners.remove(id)
            }
        }
    }

    private fun handleProjectChange(change: ProjectChange, projectId: String?) {
        val name = projectId?.let { projects.find(it)?.name } ?: projectId.orEmpty()
        when (change) {
            ProjectChange.CREATED -> audit.record("Project created", name)
            ProjectChange.REMOVED -> {
                audit.record("Project removed", name)
                projectId?.let { uptime.forget("project:$it") }
            }
            ProjectChange.UPDATED -> audit.record("Project changed", name)
            ProjectChange.REFRESHED -> audit.record("Projects imported", "")
            else -> Unit
        }
        reconcile()
        if (change == ProjectChange.UPDATED || change == ProjectChange.RESTARTED) {
            projectId?.let { cluster.changed("project:$it") }
        } else {
            cluster.poke()
        }
        if ((change == ProjectChange.CREATED || change == ProjectChange.STARTED) &&
            !_state.value.running && projects.state.value.any { it.enabled }
        ) {
            startAll()
        }
        if (_state.value.running) {
            val target = projectId?.let { projects.find(it) }
            when {
                // A manifest import replaces every definition and stops running processes
                // first, so bring the enabled ones back with their new config.
                change == ProjectChange.REFRESHED ->
                    projects.state.value
                        .filter { it.enabled && it.hasProcess }
                        .forEach { startService(it.serviceId) }
                // A worker's command lives in its launcher script, which supervisor does
                // not watch. Restart the program so the new command takes effect.
                target != null && target.isWorker && target.enabled &&
                    (change == ProjectChange.UPDATED || change == ProjectChange.RESTARTED) ->
                    restartWorker(target)
                change == ProjectChange.RESTARTED && target != null -> {
                    stopService(target.serviceId)
                    if (target.enabled && target.hasProcess) startService(target.serviceId)
                }
                target != null && target.enabled && target.hasProcess ->
                    startService(target.serviceId)
                change == ProjectChange.STARTED || change == ProjectChange.CREATED ->
                    projects.state.value
                        .filter { it.enabled && it.hasProcess }
                        .forEach { startService(it.serviceId) }
            }
            if (projects.state.value.any { it.enabled && it.isWorker }) {
                startService("supervisord")
            }
            reloadWebServer()
            reloadSupervisor()
        }
    }

    /** Restarts one supervisor program so it rereads its launcher script. */
    private fun restartWorker(project: Project) {
        if (runners["supervisord"]?.pid() == null) return
        scope.launch {
            delay(600)
            proot.run(listOf("/usr/bin/supervisorctl", "restart", "avps-${project.slug}")) { line ->
                if (line.isNotBlank()) logActivity("supervisor: ${line.take(140)}")
            }
        }
    }

    private var reloadJob: Job? = null

    /** Ask the active web server to reread its vhost directory. */
    private fun reloadWebServer() {
        if (!_state.value.running) return
        reloadJob?.cancel()
        reloadJob = scope.launch {
            if (settings.webServer == "caddy") {
                if (runners["caddy"]?.pid() == null) return@launch
                proot.run(
                    listOf("/usr/local/bin/caddy", "reload", "--config", "/etc/caddy/Caddyfile", "--adapter", "caddyfile"),
                ) { line -> if (line.isNotBlank()) logActivity("caddy: ${line.take(140)}") }
            } else {
                if (runners["nginx"]?.pid() == null) return@launch
                var failed: String? = null
                val test = proot.run(listOf("/usr/sbin/nginx", "-t")) { line ->
                    if (line.contains("emerg") || line.contains("error")) failed = line
                }
                if (test == 0) {
                    proot.run(listOf("/usr/sbin/nginx", "-s", "reload")) { line ->
                        if (line.isNotBlank()) logActivity("nginx: ${line.take(140)}")
                    }
                } else {
                    logActivity("nginx config test failed: ${failed ?: "exit $test"}")
                }
            }
        }
    }

    /** supervisord only rereads program blocks when told to. */
    private fun reloadSupervisor() {
        if (runners["supervisord"]?.pid() == null) return
        scope.launch {
            // Give a just-started supervisord a moment to create its control socket.
            delay(1_500)
            proot.run(listOf("/usr/bin/supervisorctl", "update")) { line ->
                if (line.isNotBlank()) logActivity("supervisor: ${line.take(140)}")
            }
        }
    }

    private fun stackInstalled(): Boolean = File(paths.rootfs, "root/.avps-stack").exists()

    private fun prepareRuntime() {
        for (dir in listOf(
            "run/php", "run/mysqld", "run/postgresql", "run/sshd", "var/log/nginx",
            "var/log/postgresql", "var/www/html",
            "var/lib/mysql", "root/app", "etc/nginx/conf.d", "etc/caddy/conf.d",
            "root/.avps/workers", "root/.avps/logs", "root/.avps/logs/jobs", "root/.avps/jobs",
            "etc/supervisor/conf.d", "etc/cron.d",
        )) {
            File(paths.rootfs, dir).mkdirs()
        }
        syncPhpSocket()
        ensureCaddyImport()
    }

    private fun ensureCaddyImport() {
        val caddyfile = File(paths.rootfs, "etc/caddy/Caddyfile")
        if (!caddyfile.exists()) return
        val text = caddyfile.readText()
        if (!text.contains("import /etc/caddy/conf.d/*.caddy")) {
            caddyfile.appendText("\nimport /etc/caddy/conf.d/*.caddy\n")
        }
    }

    /**
     * nginx points at /run/php/php-fpm.sock. PHP-FPM pools listen on versioned sockets,
     * so keep the stable name linked to whichever PHP version is currently the default.
     */
    private fun syncPhpSocket() {
        val version = runtimes.defaultVersion(RuntimeKind.PHP) ?: return
        val link = File(paths.rootfs, "run/php/php-fpm.sock")
        runCatching {
            link.delete()
            Os.symlink("/run/php/php$version-fpm.sock", link.path)
        }
    }

    private fun buildDefs(): List<ServiceDef> {
        if (!rootfs.installed) return emptyList()
        val defs = mutableListOf<ServiceDef>()
        val caddyInstalled = File(paths.rootfs, "usr/local/bin/caddy").exists()
        if (settings.webServer == "caddy" && caddyInstalled) {
            defs += ServiceDef(
                "caddy", "Caddy", "Web server · port 8080", 8080,
                listOf("/usr/local/bin/caddy", "run", "--config", "/etc/caddy/Caddyfile", "--adapter", "caddyfile"),
            )
        } else if (File(paths.rootfs, "usr/sbin/nginx").exists()) {
            defs += ServiceDef("nginx", "nginx", "Web server · port 8080", 8080, listOf("/usr/sbin/nginx", "-g", "daemon off;"))
        }
        val phpVersion = runtimes.defaultVersion(RuntimeKind.PHP)
        val phpBin = phpVersion
            ?.takeIf { File(paths.rootfs, "usr/sbin/php-fpm$it").exists() }
            ?.let { "/usr/sbin/php-fpm$it" }
            ?: phpFpm()
        phpBin?.let { bin ->
            val ver = phpVersion ?: "default"
            // proot fakes uid 0; PHP-FPM only agrees to run as root with -R.
            defs += ServiceDef(
                "php", "PHP-FPM", "FastCGI · /run/php/php$ver-fpm.sock", null,
                listOf(bin, "-F", "-R"),
            )
        }
        if (File(paths.rootfs, "root/app/server.js").exists()) {
            val node = when {
                File(paths.rootfs, "usr/local/bin/node").exists() -> "/usr/local/bin/node"
                else -> "/usr/bin/node"
            }
            defs += ServiceDef("node", "Node.js", "Demo app · port 3000", 3000, listOf(node, "/root/app/server.js"))
        }
        val projectList = projects.state.value
        for (project in projectList.filter { it.enabled && it.hasProcess }) {
            defs += ServiceDef(
                id = project.serviceId,
                label = project.name,
                detail = "${project.runtime.label} · port ${project.port}",
                port = project.port,
                argv = projects.processArgv(project),
                env = projects.processEnv(project),
                workdir = project.path,
            )
        }
        if (projectList.any { it.enabled && it.isWorker } && File(paths.rootfs, "usr/bin/supervisord").exists()) {
            val workers = projectList.count { it.enabled && it.isWorker }
            defs += ServiceDef(
                "supervisord", "Supervisor", "Workers · $workers enabled", null,
                listOf("/usr/bin/supervisord", "-n", "-c", "/etc/supervisor/supervisord.conf"),
            )
        }
        if (File(paths.rootfs, "usr/sbin/mariadbd").exists()) {
            defs += ServiceDef(
                "mariadb", "MariaDB", "SQL · port 3306", 3306,
                listOf(
                    "/usr/sbin/mariadbd",
                    "--user=root",
                    "--datadir=/var/lib/mysql",
                    "--socket=/run/mysqld/mysqld.sock",
                    "--port=3306",
                    "--bind-address=127.0.0.1",
                    "--innodb-use-native-aio=0",
                ),
            )
        }
        val pgVersion = File(paths.rootfs, "usr/lib/postgresql")
            .list()?.filter { it.toIntOrNull() != null }
            ?.sortedBy { it.toInt() }
            ?.lastOrNull()
        if (pgVersion != null &&
            File(paths.rootfs, "var/lib/postgresql/$pgVersion/main/PG_VERSION").exists()
        ) {
            // proot reports uid 0, and PostgreSQL refuses to run as root. setpriv drops to
            // the postgres user; proot's --sysvipc extension supplies the shared memory and
            // semaphores PostgreSQL expects on Android.
            defs += ServiceDef(
                "postgres", "PostgreSQL", "SQL · port 5432", 5432,
                listOf(
                    "/usr/bin/setpriv",
                    "--reuid=postgres", "--regid=postgres", "--init-groups",
                    "/usr/lib/postgresql/$pgVersion/bin/postgres",
                    "-D", "/var/lib/postgresql/$pgVersion/main",
                ),
                workdir = "/var/lib/postgresql",
            )
        }
        if (backend.installed && backend.state.value.enabled) {
            defs += ServiceDef(
                "backend", "Backend", "Tables, auth, buckets, functions · port ${BackendManager.PORT}",
                BackendManager.PORT, listOf("/bin/bash", "/root/.avps/backend/start.sh"),
            )
        }
        for (container in containers.state.value.filter { it.enabled && it.ready }) {
            defs += ServiceDef(
                id = container.serviceId,
                label = container.name,
                detail = if (container.innerPort > 0) "Container · port ${container.port}" else "Container · ${container.image}",
                port = container.port.takeIf { container.innerPort > 0 },
                argv = emptyList(),
                launch = { containers.start(container) },
            )
        }
        if (schedules.cronInstalled) {
            val active = schedules.jobs.value.count { it.enabled }
            if (active > 0) {
                defs += ServiceDef(
                    "cron", "Cron", "Scheduled jobs · $active active", null,
                    listOf("/usr/sbin/cron", "-f"),
                )
            }
        }
        if (settings.sshEnabled && File(paths.rootfs, "usr/sbin/sshd").exists()) {
            defs += ServiceDef(
                "ssh", "OpenSSH", "Remote shell · port ${settings.sshPort}", settings.sshPort,
                listOf(
                    "/usr/sbin/sshd", "-D", "-p", settings.sshPort.toString(),
                    "-o", "UsePAM=no",
                    "-o", "PermitRootLogin=yes",
                    // proot reports uid 0 but files keep the Android app uid, so sshd's
                    // ownership check rejects a valid authorized_keys. Keys are still
                    // protected by the app sandbox and the .ssh permissions.
                    "-o", "StrictModes=no",
                    "-o", "PasswordAuthentication=${if (settings.sshPasswordAuth) "yes" else "no"}",
                ),
            )
        }
        if (jev.installed && jev.state.value.enabled) {
            defs += ServiceDef(
                "jev", "Jev Ultrafast", "Browser agent · port ${JevManager.PORT}", JevManager.PORT,
                listOf("/bin/bash", "/root/.avps/jev.sh"),
                workdir = "/root/jev-ultrafast",
            )
        }
        if (token().isNotBlank() && File(paths.exe("cloudflared")).exists()) {
            defs += ServiceDef(
                "tunnel", "Cloudflare Tunnel", "Connector · token", null,
                listOf(paths.exe("cloudflared"), "tunnel", "--no-autoupdate", "run", "--token", token()),
                direct = true,
            )
        }
        return defs
    }

    private fun phpFpm(): String? {
        val sbin = File(paths.rootfs, "usr/sbin")
        val name = sbin.list()?.firstOrNull { it.startsWith("php-fpm") } ?: return null
        return "/usr/sbin/$name"
    }

    private fun runner(def: ServiceDef): Runner {
        runners[def.id]?.let { it.def = def; return it }
        return Runner(def).also { runners[def.id] = it }
    }

    private fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    private fun logActivity(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { it.copy(activity = (it.activity + "$time  $message").takeLast(200)) }
    }

    private val installBuffer = ArrayList<String>()
    private var lastInstallPublish = 0L

    private fun appendInstall(line: String) {
        synchronized(installBuffer) {
            installBuffer += line
            val now = System.currentTimeMillis()
            if (now - lastInstallPublish < 200) return
            lastInstallPublish = now
            val chunk = installBuffer.toList()
            installBuffer.clear()
            _state.update { it.copy(installLog = (it.installLog + chunk).takeLast(600)) }
        }
    }

    private fun flushInstall() {
        synchronized(installBuffer) {
            if (installBuffer.isEmpty()) return
            val chunk = installBuffer.toList()
            installBuffer.clear()
            _state.update { it.copy(installLog = (it.installLog + chunk).takeLast(600)) }
        }
    }

    private inner class Runner(var def: ServiceDef) {
        private var job: Job? = null
        @Volatile private var process: Process? = null
        @Volatile private var stopping = false
        private var runId = 0
        private val logs = ArrayDeque<String>()

        fun start() {
            if (job?.isActive == true) return
            stopping = false
            val myRun = ++runId
            job = scope.launch {
                var backoff = 1000L
                var failures = 0
                var gaveUp = false
                while (!stopping && isActive) {
                    set(SvcStatus.STARTING, "starting")
                    val startedAt = System.currentTimeMillis()
                    try {
                        val p = def.launch?.invoke() ?: if (def.direct) {
                            ProcessBuilder(def.argv).redirectErrorStream(true).start()
                        } else {
                            proot.start(def.argv, def.env, def.workdir)
                        }
                        if (stopping) {
                            Proc.killTree(p)
                            process = null
                            break
                        }
                        process = p
                        set(SvcStatus.RUNNING, null)
                        p.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                append(line)
                                if (def.id == "tunnel") inspectTunnel(line)
                            }
                        }
                        val code = p.waitFor()
                        process = null
                        if (stopping) break
                        if (System.currentTimeMillis() - startedAt > 15_000) {
                            failures = 0
                            backoff = 1000
                            if (System.currentTimeMillis() - startedAt > 600_000) synchronized(healAttempts) { healAttempts.remove(def.id) }
                        }
                        uptime.restarted(def.id, def.label)
                        failures++
                        set(SvcStatus.ERROR, "exited ($code)")
                        logActivity("${def.label} exited ($code)")
                        if (failures >= MAX_FAILURES) {
                            gaveUp = true
                            append("Gave up after $failures failed starts.")
                            break
                        }
                        alerts.serviceExited(def.id, def.label, code)
                    } catch (e: Exception) {
                        process = null
                        if (stopping) break
                        failures++
                        set(SvcStatus.ERROR, e.message ?: "failed to start")
                        logActivity("${def.label} failed: ${e.message}")
                        if (failures >= MAX_FAILURES) {
                            gaveUp = true
                            break
                        }
                    }
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(30_000)
                }
                process = null
                if (runId == myRun) {
                    // Stays an error until the user starts it again; it did not stop on request.
                    if (gaveUp) {
                        set(SvcStatus.ERROR, "stopped after $failures failed starts")
                        heal(def.id, def.label)
                    } else {
                        set(SvcStatus.STOPPED, null)
                    }
                }
            }
        }

        fun pid(): Int? = process?.let { Proc.pidOf(it) }

        fun stop() {
            stopping = true
            runId++
            val p = process
            process = null
            job?.cancel()
            job = null
            if (p != null) {
                // proot's --kill-on-exit does not always reach tracees when the tracer is
                // SIGKILLed, so take the whole tree down explicitly.
                val pid = Proc.pidOf(p)
                val killed = Proc.killTree(p)
                logActivity("Stopped ${def.id} (pid=$pid, killed=$killed)")
            }
            set(SvcStatus.STOPPED, null)
        }

        private fun set(status: SvcStatus, message: String?) {
            _state.update { state ->
                state.copy(
                    services = state.services.map {
                        if (it.id == def.id) it.copy(status = status, message = message, logs = logs.toList()) else it
                    }
                )
            }
        }

        private fun append(line: String) {
            val clean = line.trimEnd()
            if (clean.isEmpty()) return
            logs.addLast(clean.take(500))
            while (logs.size > MAX_LOG_LINES) logs.removeFirst()
            _state.update { state ->
                state.copy(
                    services = state.services.map {
                        if (it.id == def.id) it.copy(logs = logs.toList()) else it
                    }
                )
            }
        }

        private fun inspectTunnel(line: String) {
            when {
                line.contains("Registered tunnel connection") -> set(SvcStatus.RUNNING, "Connected")
                line.contains("Connection terminated") || line.contains("failed to") ->
                    set(SvcStatus.ERROR, line.take(160))
            }
        }
    }

    companion object {
        private const val MAX_LOG_LINES = 200
        private const val MAX_FAILURES = 6
        private val HEAL_DELAYS_MIN = listOf(5, 15, 30)

        /**
         * Command-line fragments that identify processes started inside the guest. They are
         * only used when /proc/<pid>/status is unreadable, which happens for proot tracees.
         */
        private val GUEST_MARKERS = listOf(
            "libproot.so",
            "nginx",
            "php-fpm",
            "sshd",
            "supervisord",
            "mariadbd",
            "mysqld",
            "caddy",
            "cloudflared",
            "server.js",
            "app.py",
            "chromium-headless-shell",
            "jev_ultrafast",
            "postgrest",
            "./auth",
            "gateway.ts",
            "/root/projects/",
        )
    }
}
