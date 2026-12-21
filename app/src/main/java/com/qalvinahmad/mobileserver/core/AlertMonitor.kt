package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlertSettings(
    val enabled: Boolean,
    val info: Boolean,
    val warning: Boolean,
    val critical: Boolean,
) {
    fun allows(level: AlertLevel): Boolean = enabled && when (level) {
        AlertLevel.INFO -> info
        AlertLevel.WARNING -> warning
        AlertLevel.CRITICAL -> critical
    }
}

/**
 * Decides what is worth a message: services, project ports, workers and the phone itself.
 * Only watches while the server runs. [ConditionTracker] keeps it to one alert per outage.
 */
class AlertMonitor(
    private val ctx: Context,
    private val settings: Settings,
    private val telegram: Telegram,
    private val server: StateFlow<ServerState>,
    private val projects: ProjectManager,
    private val health: HealthMonitor,
    private val workers: WorkerMonitor,
    private val metrics: MetricsSampler,
) {
    private val _prefs = MutableStateFlow(
        AlertSettings(
            enabled = settings.alertsEnabled,
            info = settings.alertInfo,
            warning = settings.alertWarning,
            critical = settings.alertCritical,
        ),
    )
    val prefs: StateFlow<AlertSettings> = _prefs.asStateFlow()

    private val conditions = ConditionTracker(COOLDOWN_MS)
    private val lastExit = HashMap<String, Long>()

    fun setEnabled(value: Boolean) {
        settings.alertsEnabled = value
        _prefs.update { it.copy(enabled = value) }
        if (!value) telegram.clearQueue()
    }

    fun setLevel(level: AlertLevel, value: Boolean) {
        when (level) {
            AlertLevel.INFO -> settings.alertInfo = value
            AlertLevel.WARNING -> settings.alertWarning = value
            AlertLevel.CRITICAL -> settings.alertCritical = value
        }
        _prefs.update {
            when (level) {
                AlertLevel.INFO -> it.copy(info = value)
                AlertLevel.WARNING -> it.copy(warning = value)
                AlertLevel.CRITICAL -> it.copy(critical = value)
            }
        }
    }

    private fun emit(alert: Alert) {
        if (_prefs.value.allows(alert.level)) telegram.enqueue(alert)
    }

    fun serverStarted() = emit(Alert(AlertLevel.INFO, "Server started"))

    fun serverStopped() = emit(Alert(AlertLevel.INFO, "Server stopped", "Stopped from the app."))

    fun serverWasKilled(restarted: Boolean) = emit(AutoStart.wentDownAlert(restarted))

    fun updateAvailable(release: AppRelease) = emit(
        Alert(AlertLevel.INFO, "Mobile Server ${release.version} is available", "Install it from Settings → Updates in the app."),
    )

    /** [bytes] is the traffic of the window when the limit was crossed or cleared. */
    fun trafficLimit(window: TrafficWindow, raised: Boolean, bytes: Long, limit: Long, lastedMs: Long) {
        val title = "Traffic limit ${window.label}"
        emit(
            if (raised) {
                Alert(AlertLevel.WARNING, "$title reached", trafficText(window, bytes, limit))
            } else {
                Alert(AlertLevel.WARNING, "$title: back under", "Over the limit for ${duration(lastedMs)}.", recovered = true)
            },
        )
    }

    fun pressureChanged(pressure: Pressure, previous: Pressure, reasons: List<String>, paused: Collection<String>, resumed: Collection<String>) {
        val why = reasons.joinToString("; ")
        when {
            paused.isNotEmpty() -> emit(Alert(AlertLevel.WARNING, "Paused heavy services", "$why. Paused: ${paused.joinToString(", ")}. They start again once the phone recovers."))
            resumed.isNotEmpty() -> emit(Alert(AlertLevel.WARNING, "Resumed heavy services", "The phone recovered. Started again: ${resumed.joinToString(", ")}.", recovered = true))
            pressure == Pressure.HIGH && previous == Pressure.NORMAL -> emit(Alert(AlertLevel.INFO, "Phone under pressure", "$why. Heavy services run at a lower priority."))
        }
    }

    fun nodeChanged(name: String, up: Boolean, lastedMs: Long) = emit(
        if (up) {
            Alert(AlertLevel.WARNING, "$name is back", "It was away for ${duration(lastedMs)}.", recovered = true)
        } else {
            Alert(AlertLevel.WARNING, "$name stopped answering", "Requests go to the other phones until it is back.")
        },
    )

    fun failover(service: String, from: String, to: String) = emit(
        Alert(AlertLevel.WARNING, "Moved $service to $to", "$from has not answered for a minute."),
    )

    fun backupFinished(automatic: Boolean, result: Result<BackupResult>) {
        result.onSuccess {
            if (automatic) emit(Alert(AlertLevel.INFO, "Backup done", "${size(it.bytes)}, ${it.projects} projects, ${it.databases} databases. Checked."))
        }.onFailure {
            emit(Alert(AlertLevel.CRITICAL, "Backup failed", it.message ?: "Unknown error."))
        }
    }

    fun selfHeal(label: String, attempt: Int, last: Boolean) = emit(
        if (last) {
            Alert(AlertLevel.CRITICAL, "$label keeps failing", "Tried to restart it $attempt times. Open the app to look at its log.")
        } else {
            Alert(AlertLevel.WARNING, "Restarting $label", "It stopped after repeated failures. Attempt $attempt.")
        },
    )

    /** A process ended by itself. The supervisor is about to start it again. */
    fun serviceExited(id: String, label: String, code: Int) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lastExit) {
            if (lastExit[id]?.let { now - it < COOLDOWN_MS } == true) return
            lastExit[id] = now
        }
        emit(Alert(AlertLevel.WARNING, "$label stopped unexpectedly", "Exit code $code. Restarting it."))
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            var tick = 0
            while (true) {
                if (server.value.running && _prefs.value.enabled && telegram.state.value.configured) {
                    if (tick++ % WORKER_TICKS == 0) runCatching { workers.refresh() }
                    runCatching { check() }
                } else {
                    tick = 0
                    conditions.forgetAll()
                }
                delay(TICK_MS)
            }
        }
    }

    private fun check() {
        checkServices()
        checkProjects()
        checkWorkers()
        checkDevice()
    }

    private fun checkServices() {
        val services = server.value.services
        conditions.retain(SERVICE, services.mapTo(HashSet()) { SERVICE + it.id })
        for (service in services) {
            val key = SERVICE + service.id
            if (service.status == SvcStatus.STOPPED) {
                conditions.forget(key)
                continue
            }
            watch(
                key, service.status == SvcStatus.ERROR, AlertLevel.CRITICAL,
                raiseAfterMs = 20_000, clearAfterMs = 20_000,
                raised = { "${service.label} is down" to service.message.orEmpty().replaceFirstChar(Char::uppercase) },
                cleared = { "${service.label} is running again" to "Down for $it." },
            )
        }
    }

    private fun checkProjects() {
        val state = server.value
        val probes = health.state.value
        val projects = projects.state.value.filter { it.enabled && it.urlPort != null }
        conditions.retain(PROJECT, projects.mapTo(HashSet()) { PROJECT + it.id })
        for (project in projects) {
            // When the process or web server behind it is down, that alert says it already.
            val host = if (project.isSite) state.webServer else project.serviceId
            if (state.services.firstOrNull { it.id == host }?.status != SvcStatus.RUNNING) continue
            val up = probes[project.id]?.up ?: continue
            watch(
                PROJECT + project.id, !up, AlertLevel.CRITICAL,
                raiseAfterMs = 30_000, clearAfterMs = 10_000,
                raised = { "${project.name} does not respond" to "Nothing answers on port ${project.port}." },
                cleared = { "${project.name} responds again" to "Down for $it." },
            )
        }
    }

    private fun checkWorkers() {
        val states = workers.state.value
        val running = projects.state.value.filter { it.enabled && it.isWorker }
        conditions.retain(WORKER, running.mapTo(HashSet()) { WORKER + it.slug })
        for (project in running) {
            val worker = states[project.slug] ?: continue
            watch(
                WORKER + project.slug, worker.status == SvcStatus.ERROR, AlertLevel.CRITICAL,
                raiseAfterMs = 0, clearAfterMs = 0,
                raised = { "Worker ${project.name} is down" to "Supervisor: ${worker.detail}" },
                cleared = { "Worker ${project.name} is running again" to "Down for $it." },
            )
        }
    }

    private fun checkDevice() {
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val percent = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
            val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val celsius = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
            watch(
                "device:battery", !plugged && percent <= 20, AlertLevel.WARNING,
                raised = { "Battery at $percent%" to "Plug the phone in, or the server goes down with it." },
                cleared = { "Battery is fine again" to "$percent%${if (plugged) ", charging" else ""}." },
            )
            watch(
                "device:heat", celsius >= 45, AlertLevel.WARNING,
                raiseAfterMs = 60_000, clearAfterMs = 300_000,
                raised = { "Phone is hot" to "Battery temperature is $celsius °C." },
                cleared = { "Phone cooled down" to "Battery temperature is $celsius °C." },
            )
        }

        val now = metrics.state.value
        if (now.diskTotal > 0) {
            val free = now.diskTotal - now.diskUsed
            watch(
                "device:disk", free < MIN_FREE_BYTES, AlertLevel.WARNING,
                raised = { "Storage is almost full" to "${free / MB} MB free." },
                cleared = { "Storage is fine again" to "${free / MB} MB free." },
            )
        }
        if (now.memTotal > 0) {
            val percent = (now.memUsed * 100 / now.memTotal).toInt()
            watch(
                "device:memory", percent >= 92, AlertLevel.WARNING,
                raiseAfterMs = 60_000, clearAfterMs = 60_000,
                raised = { "Memory is almost full" to "$percent% used. Android may kill the server." },
                cleared = { "Memory is fine again" to "$percent% used." },
            )
        }

        // Nothing can be sent while offline, so this one is only reported afterwards.
        val offline = conditions.update(
            "device:network", !online(), SystemClock.elapsedRealtime(), raiseAfterMs = 30_000,
        )
        if (offline.kind == ConditionTracker.Kind.CLEARED) {
            emit(
                Alert(
                    AlertLevel.WARNING,
                    "Phone was offline",
                    "No internet for ${duration(offline.lastedMs)}.",
                    recovered = true,
                ),
            )
        }
    }

    private fun watch(
        key: String,
        active: Boolean,
        level: AlertLevel,
        raiseAfterMs: Long = 0,
        clearAfterMs: Long = 0,
        raised: () -> Pair<String, String>,
        cleared: (String) -> Pair<String, String>,
    ) {
        val change = conditions.update(key, active, SystemClock.elapsedRealtime(), raiseAfterMs, clearAfterMs)
        when (change.kind) {
            ConditionTracker.Kind.NONE -> Unit
            ConditionTracker.Kind.RAISED -> raised().let { (title, detail) -> emit(Alert(level, title, detail)) }
            ConditionTracker.Kind.CLEARED -> cleared(duration(change.lastedMs)).let { (title, detail) ->
                emit(Alert(level, title, detail, recovered = true))
            }
        }
    }

    private fun online(): Boolean {
        val manager = ctx.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    companion object {
        private const val SERVICE = "service:"
        private const val PROJECT = "project:"
        private const val WORKER = "worker:"
        private const val TICK_MS = 5_000L
        private const val WORKER_TICKS = 12
        private const val COOLDOWN_MS = 10 * 60_000L
        private const val MB = 1024 * 1024L
        private const val MIN_FREE_BYTES = 1024 * MB

        fun trafficText(window: TrafficWindow, bytes: Long, limit: Long): String = when (window) {
            TrafficWindow.SECOND -> "Above ${size(limit)}/s for ${TrafficMeter.SUSTAINED_SECONDS} s in a row, ${size(bytes)} in the last second."
            TrafficWindow.MINUTE -> "${size(bytes)} in the last minute. The limit is ${size(limit)}."
            TrafficWindow.HOUR -> "${size(bytes)} in the last hour. The limit is ${size(limit)}."
        }

        fun size(bytes: Long): String = when {
            bytes >= 1024 * MB -> "%.1f GB".format(java.util.Locale.US, bytes / (1024.0 * MB))
            bytes >= MB -> "%.1f MB".format(java.util.Locale.US, bytes / MB.toDouble())
            bytes >= 1024 -> "%.0f KB".format(java.util.Locale.US, bytes / 1024.0)
            else -> "$bytes B"
        }

        fun duration(ms: Long): String {
            val seconds = ms / 1000
            return when {
                seconds < 60 -> "$seconds s"
                seconds < 3600 -> "${seconds / 60} min"
                else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
            }
        }
    }
}
