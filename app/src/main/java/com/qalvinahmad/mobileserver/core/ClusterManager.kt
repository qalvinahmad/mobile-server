package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/** What a paired phone reports about itself. */
data class DeviceStatus(
    val cpu: Float,
    val memAvailable: Long,
    val battery: Int,
    val charging: Boolean,
    val running: Boolean,
    /** Battery temperature in °C; null from phones that do not report it or run an older version. */
    val temperature: Float? = null,
    /** [Pressure] name as the other phone sees itself. */
    val pressure: String = Pressure.NORMAL.name,
    val version: String = "",
    val uptimeSeconds: Long = 0,
) {
    /** Has room for another copy. A phone that is protecting itself from heat or low battery does not. */
    val available: Boolean
        get() = running && cpu < HIGH_CPU && memAvailable > 300L * 1024 * 1024 && (charging || battery >= 20) &&
            pressure != Pressure.CRITICAL.name
}

/** Requests the balancer sent to one phone today. [device] is [ClusterManager.SELF] for this phone. */
data class NodeLoad(val service: String, val device: String, val requests: Long = 0, val bytes: Long = 0)

data class Device(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val key: String,
    val status: DeviceStatus? = null,
    val error: String? = null,
    /** How long the last status call took. */
    val latencyMs: Long? = null,
    val checkedAt: Long = 0,
    val lastSeen: Long = 0,
    /** When it stopped answering; 0 while it answers. */
    val offlineSince: Long = 0,
)

enum class ShareMode(val label: String) { OFF("Off"), AUTO("When busy"), ALWAYS("Always") }

/** A project or container whose requests may be spread over several phones. */
data class Share(val mode: ShareMode, val port: Int)

/** A copy of [service] on a paired phone. */
data class Copy(
    val service: String,
    val device: String,
    val remoteId: String,
    val port: Int,
    /** Matches [ClusterManager.revision] of what was sent. */
    val revision: Int,
    val up: Boolean = false,
)

data class ClusterState(
    val helping: Boolean = false,
    val code: String = "",
    val devices: List<Device> = emptyList(),
    val shares: Map<String, Share> = emptyMap(),
    val copies: List<Copy> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
    /** Today's requests per shared service and phone, from the balancer's log. */
    val load: List<NodeLoad> = emptyList(),
    val loadDay: String = "",
)

/** Copies go up on sustained load and come down much more slowly, so they do not flap. */
class LoadWatch {
    private var highSince = 0L
    private var lowSince = 0L

    /** 1: add a copy, -1: remove one, 0: leave it. */
    fun step(cpu: Float, now: Long): Int {
        if (cpu < HIGH_CPU) highSince = 0 else if (highSince == 0L) highSince = now
        if (cpu > LOW_CPU) lowSince = 0 else if (lowSince == 0L) lowSince = now
        return when {
            highSince != 0L && now - highSince >= 30_000 -> { highSince = 0; 1 }
            lowSince != 0L && now - lowSince >= 300_000 -> { lowSince = 0; -1 }
            else -> 0
        }
    }
}

private const val HIGH_CPU = 70f
private const val LOW_CPU = 25f

/**
 * Lets paired phones on the same network take over part of the load.
 *
 * The main phone sends a project's files, or a container's definition, to a helper and puts its
 * own web server in front as a load balancer. A helper runs an agent that only answers phones
 * with its pairing code.
 */
class ClusterManager(
    private val ctx: Context,
    private val paths: Paths,
    private val proot: Proot,
    private val projects: ProjectManager,
    private val containers: ContainerManager,
    private val runtimes: RuntimeManager,
    private val metrics: MetricsSampler,
    private val secrets: () -> SharedPreferences,
    private val log: (String) -> Unit,
) {
    private val _state = MutableStateFlow(ClusterState())
    val state: StateFlow<ClusterState> = _state.asStateFlow()

    /** The balancer's configuration changed. */
    var onBalancer: (() -> Unit)? = null

    /** A paired phone stopped or started answering. [lastedMs] is how long it was away. */
    var onNode: ((device: Device, up: Boolean, lastedMs: Long) -> Unit)? = null

    /** A copy moved to another phone because its phone went away. */
    var onFailover: ((service: String, from: Device, to: Device) -> Unit)? = null

    /** Pairing and sharing changes, for the audit log. */
    var onAudit: ((action: String, detail: String) -> Unit)? = null

    /** More to report about this phone when another asks: temperature, pressure, version. */
    var ownExtras: (() -> Map<String, Any>)? = null

    /** Balancer upstream address to service and phone. */
    @Volatile private var upstreams: Map<String, Pair<String, String>> = emptyMap()

    /** Copies already replaced on another phone, so a phone that is away is replaced once. */
    private val replaced = HashSet<String>()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val watch = LoadWatch()
    private var serverRunning: () -> Boolean = { false }

    /** Goes up when a shared project changed, so its copies are sent again. */
    private val revisions = HashMap<String, Int>()

    /** Ids of projects and containers that run here for another phone. */
    private var hosted: Set<String> = emptySet()
    private var listener: ServerSocket? = null

    fun start(scope: CoroutineScope, running: () -> Boolean) {
        serverRunning = running
        scope.launch(Dispatchers.IO) {
            runCatching { load() }.onFailure { log("Devices: ${it.message}") }
            while (isActive) {
                runCatching { agent(_state.value.helping && running()) }.onFailure { log("Devices: ${it.message}") }
                runCatching { balance() }.onFailure { log("Devices: ${it.message}") }
                withTimeoutOrNull(10_000) { wake.receive() }
            }
        }
    }

    fun poke() {
        wake.trySend(Unit)
    }

    fun setHelping(enabled: Boolean) {
        onAudit?.invoke(if (enabled) "Help another phone on" else "Help another phone off", "")
        if (enabled && _state.value.code.isEmpty()) newCode()
        _state.update { it.copy(helping = enabled) }
        save()
        poke()
    }

    /** Phones paired with the old code lose access. */
    fun newCode() {
        onAudit?.invoke("New pairing code", "Phones paired with the old code lost access")
        val key = ByteArray(16).also { SecureRandom().nextBytes(it) }
        _state.update { it.copy(code = encode(key)) }
        save()
    }

    /** [text] is `code@host:port` as shown on the helper. Returns what is wrong, or null. */
    fun addDevice(text: String): String? {
        val pairing = parsePairing(text) ?: return "Copy the whole pairing code from the other phone."
        if (pairing.key == _state.value.code) return "That is this phone's own code."
        val id = Registry.sha256(pairing.key.toByteArray()).take(8)
        val old = _state.value.devices.firstOrNull { it.id == id }
        val device = Device(id, old?.name ?: pairing.host, pairing.host, pairing.port, pairing.key)
        onAudit?.invoke("Phone paired", pairing.host)
        _state.update { s -> s.copy(devices = s.devices.filterNot { it.id == id } + device) }
        save()
        poke()
        return null
    }

    fun removeDevice(id: String) {
        val device = _state.value.devices.firstOrNull { it.id == id } ?: return
        onAudit?.invoke("Phone removed", device.name)
        val copies = _state.value.copies.filter { it.device == id }
        _state.update { s -> s.copy(devices = s.devices - device, copies = s.copies - copies.toSet()) }
        save()
        poke()
        thread { for (copy in copies) runCatching { removeCopy(device, copy) } }
    }

    fun setShare(service: String, mode: ShareMode) {
        onAudit?.invoke("Load sharing changed", "${projects.find(service.substringAfter(':'))?.name ?: service}: ${mode.label}")
        _state.update { s ->
            val port = s.shares[service]?.port ?: nextPort()
            s.copy(
                shares = if (mode == ShareMode.OFF) s.shares - service else s.shares + (service to Share(mode, port)),
                errors = s.errors - service,
            )
        }
        save()
        poke()
    }

    /** The files or settings of a project or container changed. */
    fun changed(service: String) {
        synchronized(revisions) { revisions[service] = revision(service) + 1 }
        poke()
    }

    fun ports(): Set<Int> = _state.value.shares.values.map { it.port }.toSet()

    private fun revision(service: String) = synchronized(revisions) { revisions[service] ?: 0 }

    private fun nextPort(): Int {
        val used = projects.state.value.map { it.port } + containers.state.value.map { it.port } + ports()
        return (8600..8999).first { it !in used && it !in ProjectManager.RESERVED_PORTS }
    }

    // ---- Main phone ----

    private data class Target(val service: String, val slug: String, val port: Int)

    private fun target(service: String): Target? {
        val id = service.substringAfter(':')
        return if (service.startsWith("project:")) {
            projects.find(id)?.takeIf { it.enabled && it.port > 0 }?.let { Target(service, it.slug, it.port) }
        } else {
            containers.find(id)?.takeIf { it.enabled && it.ready && it.innerPort > 0 }?.let { Target(service, "container-$id", it.port) }
        }
    }

    private suspend fun balance() {
        val devices = _state.value.devices
        if (devices.isNotEmpty()) {
            val seen = coroutineScope {
                devices.map { device -> async { device.id to runCatching { status(device) } } }.awaitAll().toMap()
            }
            val now = System.currentTimeMillis()
            val before = _state.value.devices.associateBy { it.id }
            _state.update { s ->
                s.copy(devices = s.devices.map { d ->
                    val result = seen[d.id] ?: return@map d
                    result.getOrNull()?.let { (name, status, ms) ->
                        d.copy(name = name, status = status, error = null, latencyMs = ms, checkedAt = now, lastSeen = now, offlineSince = 0)
                    } ?: d.copy(
                        status = null,
                        error = result.exceptionOrNull()?.message ?: "Not reachable",
                        checkedAt = now,
                        offlineSince = if (d.offlineSince == 0L) now else d.offlineSince,
                    )
                })
            }
            for (d in _state.value.devices) {
                val old = before[d.id] ?: continue
                // The first check after the app starts has nothing to compare with.
                if (old.checkedAt == 0L) continue
                if (old.status != null && d.status == null) onNode?.invoke(d, false, 0)
                if (old.status == null && d.status != null) onNode?.invoke(d, true, if (old.offlineSince > 0) now - old.offlineSince else 0)
            }
        }
        val running = serverRunning()
        val targets = if (running) _state.value.shares.keys.mapNotNull { target(it) } else emptyList()

        // Copies nobody wants any more. Phones that are away now are asked again later.
        for (copy in _state.value.copies.filter { c -> targets.none { it.service == c.service } }) drop(copy)

        val recent = metrics.state.value.cpuHistory.takeLast(10)
        val cpu = if (recent.isEmpty()) 0f else recent.average().toFloat()
        val step = if (running) watch.step(cpu, System.currentTimeMillis()) else 0
        val auto = targets.filter { _state.value.shares[it.service]?.mode == ShareMode.AUTO }
        for (target in targets) {
            val stale = _state.value.copies.filter { it.service == target.service && it.revision != revision(target.service) }
            for (copy in stale) _state.value.devices.firstOrNull { it.id == copy.device && it.status != null }?.let { send(target, it) }
            if (_state.value.shares[target.service]?.mode == ShareMode.ALWAYS) {
                for (n in _state.value.devices) send(target, candidate(target) ?: break)
            }
        }
        if (step > 0) {
            auto.sortedBy { t -> _state.value.copies.count { it.service == t.service } }
                .firstNotNullOfOrNull { t -> candidate(t)?.let { t to it } }
                ?.let { (target, device) ->
                    log("CPU at ${cpu.toInt()}%, sending ${target.slug} to ${device.name}")
                    send(target, device)
                }
        } else if (step < 0) {
            _state.value.copies.lastOrNull { c -> auto.any { it.service == c.service } }?.let {
                log("Load is low again, removing a copy")
                drop(it)
            }
        }

        failover(targets)

        val checked = _state.value.copies.map { copy ->
            val host = _state.value.devices.firstOrNull { it.id == copy.device }?.host
            copy.copy(up = host != null && answers(host, copy.port))
        }
        _state.update { s -> s.copy(copies = s.copies.map { c -> checked.firstOrNull { it.same(c) }?.let { c.copy(up = it.up) } ?: c }) }
        save()
        writeBalancer(targets)
        runCatching { readLoad() }
    }

    /**
     * A copy whose phone has not answered for a minute moves to another phone that has room,
     * once. The copy on the missing phone stays listed and is used again when it comes back.
     */
    private fun failover(targets: List<Target>) {
        val now = System.currentTimeMillis()
        val s = _state.value
        for (copy in s.copies) {
            val key = "${copy.service} ${copy.device}"
            val device = s.devices.firstOrNull { it.id == copy.device } ?: continue
            if (device.offlineSince == 0L) {
                replaced.remove(key)
                continue
            }
            if (now - device.offlineSince < FAILOVER_AFTER_MS || key in replaced) continue
            val target = targets.firstOrNull { it.service == copy.service } ?: continue
            val other = candidate(target) ?: continue
            replaced += key
            log("${device.name} is away, moving ${target.slug} to ${other.name}")
            send(target, other)
            if (_state.value.copies.any { it.service == copy.service && it.device == other.id }) {
                onFailover?.invoke(copy.service, device, other)
            }
        }
    }

    private val loadFile = File(paths.files, "cluster-load.json")

    /** Adds what the balancer logged since the last read, per phone, and empties the logs. */
    private fun readLoad() {
        val day = java.time.LocalDate.now().toString()
        var s = _state.value
        if (s.loadDay.isEmpty() && loadFile.exists()) {
            runCatching {
                val o = JSONObject(loadFile.readText())
                val list = o.getJSONArray("load")
                s = s.copy(loadDay = o.getString("day"), load = List(list.length()) { i ->
                    list.getJSONObject(i).let { NodeLoad(it.getString("s"), it.getString("d"), it.getLong("r"), it.getLong("b")) }
                })
            }
        }
        val counts = if (s.loadDay == day) s.load.associateBy { it.service to it.device }.toMutableMap() else HashMap()
        val dir = File(paths.rootfs, LOAD_DIR.removePrefix("/"))
        var changed = s.loadDay != day
        for (log in dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty()) {
            val text = runCatching {
                java.io.RandomAccessFile(log, "rw").use { raf ->
                    val bytes = ByteArray(raf.length().toInt().coerceAtMost(4 * 1024 * 1024))
                    raf.readFully(bytes)
                    raf.setLength(0)
                    String(bytes)
                }
            }.getOrNull() ?: continue
            for ((addr, sent) in parseUpstreamLog(text)) {
                val (service, device) = upstreams[addr] ?: continue
                val key = service to device
                val old = counts[key] ?: NodeLoad(service, device)
                counts[key] = old.copy(requests = old.requests + 1, bytes = old.bytes + sent)
                changed = true
            }
        }
        if (!changed) return
        val load = counts.values.sortedWith(compareBy({ it.service }, { -it.requests }))
        _state.update { it.copy(load = load, loadDay = day) }
        val array = JSONArray()
        for (l in load) array.put(JSONObject().put("s", l.service).put("d", l.device).put("r", l.requests).put("b", l.bytes))
        runCatching { loadFile.writeText(JSONObject().put("day", day).put("load", array).toString()) }
    }

    private fun Copy.same(other: Copy) = service == other.service && device == other.device

    private val failed = HashMap<String, Long>()

    /** The least busy phone that has no copy of this yet and did not just refuse it. */
    private fun candidate(target: Target): Device? {
        val s = _state.value
        val now = System.currentTimeMillis()
        return s.devices
            .filter { d -> d.status?.available == true && s.copies.none { it.service == target.service && it.device == d.id } }
            .filter { d -> now - (failed["${target.service} ${d.id}"] ?: 0L) > 120_000 }
            .minByOrNull { it.status!!.cpu }
    }

    private fun send(target: Target, device: Device) {
        val revision = revision(target.service)
        val id = target.service.substringAfter(':')
        try {
            val reply = if (target.service.startsWith("project:")) {
                sendProject(device, projects.find(id) ?: return)
            } else {
                val container = containers.find(id) ?: return
                if (container.folders.isNotEmpty()) throw IOException("Containers with shared folders cannot be copied.")
                call(device, JSONObject().put("op", "container").put("name", container.name).put("image", container.image)
                    .put("command", container.command).put("env", JSONArray(container.env)).put("innerPort", container.innerPort)
                    .put("source", target.service))
            }
            val copy = Copy(target.service, device.id, reply.getString("id"), reply.getInt("port"), revision)
            _state.update { s -> s.copy(copies = s.copies.filterNot { it.same(copy) } + copy, errors = s.errors - target.service) }
            failed.remove("${target.service} ${device.id}")
            log("${target.slug} also runs on ${device.name}")
        } catch (e: Exception) {
            failed["${target.service} ${device.id}"] = System.currentTimeMillis()
            _state.update { it.copy(errors = it.errors + (target.service to "${device.name}: ${e.message}")) }
            log("${device.name} did not take ${target.slug}: ${e.message}")
        }
        save()
    }

    private fun sendProject(device: Device, project: Project): JSONObject {
        val archive = File(paths.shared, "send-${project.slug}.tar.gz")
        try {
            val code = proot.run(
                listOf("/bin/tar", "-czf", "/mnt/shared/${archive.name}", "--exclude=./.git", "--exclude=.l2s.*", "-C", project.path, "."),
            ) { }
            // .l2s.* is how proot stores hard links: tar cannot open those, only the linked files.
            // 1: a file changed while tar read it, which logs do all the time.
            if (code > 1 || !archive.exists()) throw IOException("Could not pack the project.")
            val request = JSONObject().put("op", "project").put("name", project.name).put("slug", project.slug)
                .put("runtime", project.runtime.key).put("version", project.version).put("webRoot", project.webRoot)
                .put("command", project.command).put("mode", project.mode.key).put("size", archive.length())
                .put("source", project.serviceId)
            return call(device, request, archive)
        } finally {
            archive.delete()
        }
    }

    private fun drop(copy: Copy) {
        val device = _state.value.devices.firstOrNull { it.id == copy.device }
        if (device != null && device.status == null) return
        if (device != null && runCatching { removeCopy(device, copy) }.isFailure) return
        _state.update { s -> s.copy(copies = s.copies.filterNot { it.same(copy) }) }
        save()
    }

    private fun removeCopy(device: Device, copy: Copy) = call(device, JSONObject().put("op", "remove").put("id", copy.remoteId))

    private fun status(device: Device): Triple<String, DeviceStatus, Long> {
        val started = System.nanoTime()
        val reply = call(device, JSONObject().put("op", "status"), timeout = 4_000)
        val ms = (System.nanoTime() - started) / 1_000_000
        return Triple(reply.getString("name").take(40), DeviceStatus(
            cpu = reply.getDouble("cpu").toFloat(),
            memAvailable = reply.getLong("memAvailable"),
            battery = reply.getInt("battery"),
            charging = reply.getBoolean("charging"),
            running = reply.getBoolean("running"),
            temperature = if (reply.has("temperature")) reply.getDouble("temperature").toFloat() else null,
            pressure = reply.optString("pressure", Pressure.NORMAL.name),
            version = reply.optString("version").take(20),
            uptimeSeconds = reply.optLong("uptime"),
        ), ms)
    }

    private fun call(device: Device, request: JSONObject, file: File? = null, timeout: Int = 120_000): JSONObject {
        Socket().use { socket ->
            try {
                socket.connect(InetSocketAddress(device.host, device.port), 3_000)
            } catch (e: IOException) {
                throw IOException("Not reachable at ${device.host}. Check that its server and \"Help another phone\" are on.", e)
            }
            socket.soTimeout = timeout
            SecureChannel.open(socket, decode(device.key), server = false).use { channel ->
                channel.send(request.toString().toByteArray())
                file?.inputStream()?.use { input ->
                    val buffer = ByteArray(SecureChannel.MAX_MESSAGE)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        channel.send(buffer, n)
                    }
                }
                val reply = JSONObject(String(channel.receive()))
                reply.optString("error").takeIf { it.isNotEmpty() }?.let { throw IOException(it) }
                return reply
            }
        }
    }

    /** Any HTTP answer counts. An open port alone does not show that the program behind it is ready. */
    private fun answers(host: String, port: Int) = runCatching {
        Socket().use {
            it.connect(InetSocketAddress(host, port), 1_500)
            it.soTimeout = 5_000
            it.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
            val start = ByteArray(5)
            java.io.DataInputStream(it.getInputStream()).readFully(start)
            String(start) == "HTTP/"
        }
    }.getOrDefault(false)

    private fun writeBalancer(targets: List<Target>) {
        val s = _state.value
        val nginx = StringBuilder()
        val caddy = StringBuilder()
        val addresses = HashMap<String, Pair<String, String>>()
        for (target in targets) {
            val port = s.shares[target.service]?.port ?: continue
            val others = s.copies.filter { it.service == target.service && it.up }.mapNotNull { copy ->
                s.devices.firstOrNull { it.id == copy.device }?.let { device ->
                    // An address, because nginx does not start when it cannot look up a name.
                    runCatching { java.net.InetAddress.getByName(device.host).hostAddress }.getOrNull()
                        ?.let { if (':' in it) "[$it]:${copy.port}" else "$it:${copy.port}" }
                        ?.also { addresses[it] = target.service to device.id }
                }
            }
            addresses["127.0.0.1:${target.port}"] = target.service to SELF
            nginx.append(nginxBalancer(target.slug, port, listOf("127.0.0.1:${target.port}") + others))
            caddy.append(caddyBalancer(port, listOf("127.0.0.1:${target.port}") + others))
        }
        upstreams = addresses
        if (nginx.isNotEmpty()) {
            File(paths.rootfs, LOAD_DIR.removePrefix("/")).mkdirs()
            nginx.insert(0, "map \$http_upgrade \$ms_connection { default upgrade; '' ''; }\nlog_format ms_upstream '\$upstream_addr \$bytes_sent';\n")
        }
        val changed = listOf("etc/nginx/conf.d/avps-balancer.conf" to nginx, "etc/caddy/conf.d/avps-balancer.caddy" to caddy)
            .map { (path, text) ->
                val file = File(paths.rootfs, path)
                val old = if (file.exists()) file.readText() else ""
                if (old == text.toString() || file.parentFile?.isDirectory != true) return@map false
                if (text.isEmpty()) file.delete() else file.writeText(text.toString())
                true
            }
        if (changed.any { it }) onBalancer?.invoke()
    }

    // ---- Helping phone ----

    private fun agent(run: Boolean) {
        if (!run) {
            listener?.close()
            listener = null
            return
        }
        if (listener?.isClosed == false) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(PORT))
        listener = socket
        val slots = Semaphore(8)
        thread(name = "device-agent") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) {
                    client.close()
                    continue
                }
                thread(name = "device-request") {
                    try {
                        client.soTimeout = 15_000
                        SecureChannel.open(client, decode(_state.value.code), server = true).use { serve(it) }
                    } catch (_: Exception) {
                        // Anyone on the network can connect; without the key there is nothing to answer.
                    } finally {
                        runCatching { client.close() }
                        slots.release()
                    }
                }
            }
        }
    }

    private fun serve(channel: SecureChannel) {
        val request = JSONObject(String(channel.receive()))
        val reply = try {
            when (request.getString("op")) {
                "status" -> ownStatus()
                "project" -> hostProject(request, channel)
                "container" -> hostContainer(request)
                "remove" -> unhost(request.getString("id"))
                else -> throw IOException("The other phone has a newer version of Mobile Server.")
            }
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "Failed")
        }
        channel.send(reply.toString().toByteArray())
    }

    private fun ownStatus(): JSONObject {
        val battery = ctx.getSystemService(BatteryManager::class.java)
        val now = metrics.state.value
        val recent = now.cpuHistory.takeLast(10)
        val extras = runCatching { ownExtras?.invoke() }.getOrNull().orEmpty()
        return JSONObject(extras)
            .put("name", Build.MODEL)
            .put("cpu", if (recent.isEmpty()) 0.0 else recent.average())
            .put("memAvailable", now.memTotal - now.memUsed)
            .put("battery", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("charging", battery.isCharging)
            .put("running", serverRunning())
    }

    @Synchronized
    private fun hostProject(request: JSONObject, channel: SecureChannel): JSONObject {
        val slug = request.getString("slug")
        val runtime = ProjectRuntime.entries.first { it.key == request.getString("runtime") }
        val version = request.getString("version")
        val size = request.getLong("size")
        val archive = File(paths.shared, "receive-$slug.tar.gz")
        if (!Regex("[a-z0-9][a-z0-9-]{0,63}").matches(slug)) throw IOException("Invalid folder name.")
        // Read everything first: the sender only looks for an answer once it has sent the files.
        val problem = when {
            size > paths.files.usableSpace / 4 -> "Not enough storage."
            !hasRuntime(runtime, version) -> "Install ${runtime.label} $version there first.".replace("  ", " ")
            else -> null
        }
        try {
            archive.outputStream().use { out ->
                var left = size
                while (left > 0) {
                    val part = channel.receive()
                    if (problem == null) out.write(part)
                    left -= part.size
                }
            }
            problem?.let { throw IOException(it) }
            val existing = projects.state.value.firstOrNull { it.slug == slug }
            val folder = File(paths.rootfs, "root/projects/$slug")
            if (existing != null && existing.serviceId !in hosted) throw IOException("It has its own project in $slug.")
            if (existing == null && folder.exists()) throw IOException("The folder ${slug} already exists there.")
            existing?.let { projects.remove(it.id) }
            val path = "/root/projects/$slug"
            val code = proot.run(
                listOf("/bin/sh", "-c", "rm -rf \"\$1\" && mkdir -p \"\$1\" && tar -xzf \"\$2\" -C \"\$1\"", "sh", path, "/mnt/shared/${archive.name}"),
            ) { }
            if (code != 0) throw IOException("Could not unpack the project.")
            val project = projects.host(
                name = request.getString("name"),
                slug = slug,
                runtime = runtime,
                version = version,
                mode = ProjectMode.entries.first { it.key == request.getString("mode") },
                webRoot = request.getString("webRoot"),
                command = request.getString("command"),
                port = existing?.port,
            )
            setHosted(hosted - listOfNotNull(existing?.serviceId).toSet() + project.serviceId)
            projects.start(project.id)
            log("Running ${project.name} for another phone")
            return JSONObject().put("id", project.serviceId).put("port", project.port)
        } finally {
            archive.delete()
        }
    }

    private fun hasRuntime(runtime: ProjectRuntime, version: String): Boolean {
        val kind = RuntimeKind.entries.firstOrNull { it.key == runtime.key } ?: return runtime == ProjectRuntime.STATIC
        return version.isBlank() || runtimes.state.value.any { it.kind == kind && it.version == version }
    }

    @Synchronized
    private fun hostContainer(request: JSONObject): JSONObject {
        val source = request.getString("source")
        val key = secrets().getString("hosted_$source", null)
        val old = key?.let { containers.find(it) }
        val port = old?.port ?: containers.nextPort()
        val env = request.getJSONArray("env").let { a -> List(a.length()) { a.getString(it) } }
        val id = old?.id
        containers.save(
            id, request.getString("name"), request.getString("image"), request.getString("command"),
            env.joinToString("\n"), request.getInt("innerPort"), port, lan = true, folders = "",
        )?.let { throw IOException(it) }
        val container = containers.state.value.first { it.port == port }
        secrets().edit().putString("hosted_$source", container.id).apply()
        setHosted(hosted + container.serviceId)
        log("Running ${container.name} for another phone")
        return JSONObject().put("id", container.serviceId).put("port", port)
    }

    @Synchronized
    private fun unhost(service: String): JSONObject {
        // Only what came from another phone can be removed by one.
        if (service in hosted) {
            val id = service.substringAfter(':')
            if (service.startsWith("project:")) {
                projects.find(id)?.let { project ->
                    projects.remove(id)
                    proot.run(listOf("/bin/rm", "-rf", "--", "/root/projects/${project.slug}")) { }
                }
            } else {
                containers.delete(id)
            }
            setHosted(hosted - service)
            log("Another phone took back its copy")
        }
        return JSONObject()
    }

    private fun setHosted(value: Set<String>) {
        hosted = value
        secrets().edit().putStringSet("cluster_hosted", value).apply()
    }

    // ---- Storage ----

    private fun load() {
        val store = secrets()
        hosted = store.getStringSet("cluster_hosted", emptySet()).orEmpty().toSet()
        val o = JSONObject(store.getString("cluster", null) ?: return)
        val devices = o.getJSONArray("devices")
        val copies = o.getJSONArray("copies")
        val shares = o.getJSONObject("shares")
        _state.value = ClusterState(
            helping = o.getBoolean("helping"),
            code = o.getString("code"),
            devices = List(devices.length()) { i ->
                devices.getJSONObject(i).let { Device(it.getString("id"), it.getString("name"), it.getString("host"), it.getInt("port"), it.getString("key")) }
            },
            shares = shares.keys().asSequence().associateWith { key ->
                shares.getJSONObject(key).let { Share(ShareMode.valueOf(it.getString("mode")), it.getInt("port")) }
            },
            // The files may have changed while the app was not running, so send them again.
            copies = List(copies.length()) { i ->
                copies.getJSONObject(i).let { Copy(it.getString("service"), it.getString("device"), it.getString("remoteId"), it.getInt("port"), -1) }
            },
        )
    }

    @Synchronized
    private fun save() {
        val s = _state.value
        val devices = JSONArray()
        for (d in s.devices) {
            devices.put(JSONObject().put("id", d.id).put("name", d.name).put("host", d.host).put("port", d.port).put("key", d.key))
        }
        val copies = JSONArray()
        for (c in s.copies) {
            copies.put(JSONObject().put("service", c.service).put("device", c.device).put("remoteId", c.remoteId).put("port", c.port))
        }
        val shares = JSONObject()
        for ((id, share) in s.shares) shares.put(id, JSONObject().put("mode", share.mode.name).put("port", share.port))
        val text = JSONObject().put("helping", s.helping).put("code", s.code).put("devices", devices)
            .put("copies", copies).put("shares", shares).toString()
        val store = secrets()
        if (store.getString("cluster", null) != text) store.edit().putString("cluster", text).apply()
    }

    data class Pairing(val key: String, val host: String, val port: Int)

    companion object {
        const val PORT = 8790
        const val SELF = "self"

        /** Where the balancer logs which phone answered each request, inside Debian. */
        const val LOAD_DIR = "/root/.avps/cluster"
        private const val FAILOVER_AFTER_MS = 60_000L

        /**
         * Lines are `<upstream_addr> <bytes_sent>`. When nginx tried several phones the address
         * is a list, and the last one answered.
         */
        fun parseUpstreamLog(text: String): List<Pair<String, Long>> = text.lineSequence().mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val sent = trimmed.substringAfterLast(' ').toLongOrNull() ?: return@mapNotNull null
            // "a, b" means nginx tried a then b; "a : b" an internal redirect. The last one answered.
            val addr = trimmed.substringBeforeLast(' ').split(", ", " : ").last().trim()
            if (addr.isEmpty() || addr == "-") null else addr to sent
        }.toList()

        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        private val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")

        /** Base32 in groups of five, which can be typed if it has to be. */
        fun encode(key: ByteArray): String {
            val bits = key.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }
            return bits.chunked(5).joinToString("") { ALPHABET[it.padEnd(5, '0').toInt(2)].toString() }.chunked(5).joinToString("-")
        }

        fun decode(code: String): ByteArray {
            val bits = code.filter { it != '-' }.map { ALPHABET.indexOf(it).toString(2).padStart(5, '0') }.joinToString("")
            return ByteArray(16) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        }

        fun parsePairing(text: String): Pairing? {
            val clean = text.filterNot { it.isWhitespace() }
            val letters = clean.substringBefore('@').uppercase().filter { it != '-' }
            val address = clean.substringAfter('@', "")
            val host = address.substringBeforeLast(':', address)
            val port = if (':' in address) address.substringAfterLast(':').toIntOrNull() ?: return null else PORT
            if (letters.length != 26 || letters.any { it !in ALPHABET } || !HOST.matches(host) || port !in 1..65535) return null
            return Pairing(letters.chunked(5).joinToString("-"), host, port)
        }

        fun nginxBalancer(name: String, port: Int, servers: List<String>): String = buildString {
            appendLine("upstream ms_$name {")
            appendLine("    least_conn;")
            for (server in servers) appendLine("    server $server max_fails=2 fail_timeout=15s;")
            appendLine("}")
            appendLine(
                """
                server {
                    listen $port;
                    listen [::]:$port;
                    server_name _;
                    client_max_body_size 64m;
                    access_log $LOAD_DIR/$name.log ms_upstream;
                    location / {
                        proxy_pass http://ms_$name;
                        proxy_http_version 1.1;
                        proxy_connect_timeout 2s;
                        proxy_read_timeout 120s;
                        proxy_set_header Host ${'$'}http_host;
                        proxy_set_header X-Forwarded-For ${'$'}proxy_add_x_forwarded_for;
                        proxy_set_header Upgrade ${'$'}http_upgrade;
                        proxy_set_header Connection ${'$'}ms_connection;
                    }
                }
                """.trimIndent(),
            )
        }

        fun caddyBalancer(port: Int, servers: List<String>): String = buildString {
            appendLine(":$port {")
            appendLine("\timport avps_allow")
            appendLine("\treverse_proxy ${servers.joinToString(" ")} {")
            appendLine("\t\tlb_policy least_conn")
            appendLine("\t\tlb_try_duration 5s")
            appendLine("\t\tfail_duration 15s")
            appendLine("\t}")
            appendLine("}")
        }
    }
}
