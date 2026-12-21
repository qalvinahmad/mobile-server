package com.qalvinahmad.mobileserver.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Feeds [UptimeBook] every 10 seconds from the services, the projects' health checks and the
 * paired phones, and keeps it in `uptime.json`.
 */
class UptimeTracker(
    files: File,
    private val server: StateFlow<ServerState>,
    private val projects: ProjectManager,
    private val health: HealthMonitor,
    private val cluster: ClusterManager,
) {
    private val file = File(files, "uptime.json")
    private val book = UptimeBook()
    private val lock = Any()
    private val _state = MutableStateFlow<List<UptimeSummary>>(emptyList())
    val state: StateFlow<List<UptimeSummary>> = _state.asStateFlow()
    private val lastHealth = HashMap<String, Long>()
    private val lastStatus = HashMap<String, SvcStatus>()

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            synchronized(lock) {
                runCatching { book.load(JSONObject(file.readText()), System.currentTimeMillis()) }
                publish()
            }
            var tick = 0
            while (isActive) {
                val now = System.currentTimeMillis()
                val latencies = if (tick % PROBE_EVERY == 0) probe() else emptyMap()
                synchronized(lock) {
                    runCatching { observe(now, latencies) }
                    publish()
                    if (tick % SAVE_EVERY == 0) runCatching { save() }
                }
                tick++
                delay(TICK_MS)
            }
        }
    }

    /** A process ended by itself and is being started again. */
    fun restarted(id: String, label: String) = synchronized(lock) {
        val group = if (id.startsWith("project:")) UptimeGroup.PROJECT else UptimeGroup.SERVICE
        val name = if (group == UptimeGroup.PROJECT) projects.find(id.removePrefix("project:"))?.name ?: label else label
        book.restarted(id, name, group, System.currentTimeMillis())
    }

    fun summaries(): List<UptimeSummary> = _state.value

    fun forget(id: String) = synchronized(lock) {
        book.forget(id)
        publish()
    }

    private fun observe(now: Long, latencies: Map<String, Long>) {
        val state = server.value
        val seen = LinkedHashMap<String, Observation>()
        if (state.running) {
            for (s in state.services) {
                if (s.id.startsWith("project:")) continue
                seen[s.id] = Observation(s.label, UptimeGroup.SERVICE, up(s), s.message)
                lastStatus[s.id] = s.status
            }
            val services = state.services.associateBy { it.id }
            val checks = health.state.value
            for (p in projects.state.value.filter { it.enabled && !it.isWorker }) {
                val id = "project:${p.id}"
                val process = services[p.serviceId]
                val check = checks[p.id]
                val up = when {
                    process != null && process.status == SvcStatus.ERROR -> false
                    process != null && process.status == SvcStatus.STOPPED -> null
                    check?.up != null -> check.up
                    process != null -> up(process)
                    else -> null
                }
                val reason = when {
                    process?.status == SvcStatus.ERROR -> process.message
                    check?.up == false -> check.message ?: check.code?.let { "HTTP $it" } ?: "No answer"
                    else -> null
                }
                seen[id] = Observation(p.name, UptimeGroup.PROJECT, up, reason)
                if (check?.latencyMs != null && check.checkedAt != lastHealth[id]) {
                    lastHealth[id] = check.checkedAt
                    book.latency(id, p.name, UptimeGroup.PROJECT, check.latencyMs, now)
                }
                process?.let { lastStatus[it.id] = it.status }
            }
        }
        // Phones are watched whether or not this server runs.
        for (d in cluster.state.value.devices) {
            val id = "device:${d.id}"
            seen[id] = Observation(d.name, UptimeGroup.DEVICE, d.status != null, d.error)
            d.latencyMs?.let { if (d.checkedAt != lastHealth[id]) { lastHealth[id] = d.checkedAt; book.latency(id, d.name, UptimeGroup.DEVICE, it, now) } }
        }
        for ((id, ms) in latencies) {
            val o = seen[id] ?: continue
            book.latency(id, o.label, o.group, ms, now)
        }
        book.tick(now, seen)
    }

    /** A restart in progress is still down; a first start is not watched yet. */
    private fun up(s: ServiceUi): Boolean? = when (s.status) {
        SvcStatus.RUNNING -> true
        SvcStatus.ERROR -> false
        SvcStatus.STARTING -> if (lastStatus[s.id] == SvcStatus.ERROR) false else null
        SvcStatus.STOPPED -> null
    }

    /** How long a TCP connection to each running service's port takes. */
    private fun probe(): Map<String, Long> {
        val state = server.value
        if (!state.running) return emptyMap()
        return state.services
            .filter { it.status == SvcStatus.RUNNING && it.port != null && !it.id.startsWith("project:") }
            .mapNotNull { s ->
                val started = System.nanoTime()
                runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", s.port!!), 2_000) }
                    s.id to (System.nanoTime() - started) / 1_000_000
                }.getOrNull()
            }.toMap()
    }

    private fun publish() {
        _state.value = book.summaries(System.currentTimeMillis())
            .sortedWith(compareBy<UptimeSummary> { it.group.ordinal }.thenBy { it.label.lowercase() })
    }

    private fun save() {
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(book.toJson().toString())
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    fun flush() = synchronized(lock) { runCatching { save() } }

    companion object {
        private const val TICK_MS = 10_000L
        private const val PROBE_EVERY = 3
        private const val SAVE_EVERY = 6
    }
}
