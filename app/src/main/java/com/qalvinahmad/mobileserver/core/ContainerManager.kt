package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.GZIPInputStream

data class Container(
    val id: String,
    val name: String,
    val image: String,
    /** Replaces the image's CMD when set. `{port}` here and in [env] is [port]. */
    val command: String,
    val env: List<String>,
    /** The port the program in the image listens on, 0 for none. */
    val innerPort: Int,
    /** The port it gets on this phone. */
    val port: Int,
    /** Other devices on the network may connect. */
    val lan: Boolean,
    /** `/root/folder:/path/in/container` */
    val folders: List<String>,
    val enabled: Boolean,
    val ready: Boolean = false,
) {
    val serviceId: String get() = "container:$id"
}

/**
 * Runs Docker images without Docker: the layers are unpacked into app storage and proot starts
 * the image's command in them. There is no daemon, no build and no isolation: a container runs
 * as this app and shares its network.
 */
class ContainerManager(
    private val paths: Paths,
    private val proot: Proot,
    private val rootfs: Rootfs,
    private val ctx: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registry = Registry()
    private val home = File(paths.files, "containers")
    private val manifest = File(paths.files, "containers.json")

    private val _state = MutableStateFlow<List<Container>>(emptyList())
    val state: StateFlow<List<Container>> = _state.asStateFlow()

    /** Id of the container whose image is being downloaded. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, String>>(emptyMap())
    val progress: StateFlow<Map<String, String>> = _progress.asStateFlow()

    /** The container's definition or files changed; `start` asks to run it. */
    var onChanged: ((id: String, start: Boolean) -> Unit)? = null
    var onStop: ((String) -> Unit)? = null

    /** Ports that projects and services already use. */
    var takenPorts: () -> Set<Int> = { emptySet() }

    init {
        load()
    }

    fun find(id: String) = _state.value.firstOrNull { it.id == id }

    fun config(id: String): ImageConfig? =
        runCatching { ImageConfig.parse(File(home, "$id/image.json").readText()) }.getOrNull()

    /** Creates a container, or changes it when [id] is set. Returns what is wrong, or null. */
    fun save(
        id: String?,
        name: String,
        image: String,
        command: String,
        env: String,
        innerPort: Int?,
        port: Int,
        lan: Boolean,
        folders: String,
    ): String? {
        if (!rootfs.installed) return "Install Debian first."
        val old = id?.let { find(it) }
        if (ImageRef.parse(image) == null) return "That is not an image name. Try nginx:alpine or ghcr.io/owner/app."
        val label = name.trim().ifBlank { image.trim().substringAfterLast('/').substringBefore('@').substringBefore(':') }
        if (label.length > 48) return "Keep the name under 48 characters."
        if (port !in 1024..65535) return "Port must be between 1024 and 65535."
        if (port in takenPorts() || _state.value.any { it.id != id && it.port == port }) return "Port $port is already used."
        if (innerPort != null && innerPort !in 0..65535) return "The container port must be between 0 and 65535."
        val variables = env.lines().map { it.trim() }.filter { it.isNotEmpty() }
        variables.firstOrNull { !ENV.matches(it) }?.let { return "\"${it.take(30)}\" is not a NAME=value line." }
        val mounts = folders.lines().map { it.trim() }.filter { it.isNotEmpty() }
        mounts.firstOrNull { mount(it) == null }?.let { return "\"${it.take(40)}\" must look like /root/folder:/path/in/container." }
        if (splitCommand(command) == null) return "The command has an open quote."
        if (_busy.value != null && (old == null || old.image != image.trim())) return "Wait for the other download to finish."

        val container = Container(
            id = old?.id ?: UUID.randomUUID().toString().take(8),
            name = label,
            image = image.trim(),
            command = command.trim(),
            env = variables,
            innerPort = innerPort ?: old?.innerPort?.takeIf { old.image == image.trim() } ?: -1,
            port = port,
            lan = lan,
            folders = mounts,
            enabled = old?.enabled ?: true,
            ready = old?.ready == true && old.image == image.trim(),
        )
        _state.update { list -> if (old == null) list + container else list.map { if (it.id == container.id) container else it } }
        store()
        if (container.ready) onChanged?.invoke(container.id, container.enabled) else pull(container.id)
        return null
    }

    /** Downloads the image again. Volumes are kept; other files in the container are not. */
    fun pull(id: String) {
        val container = find(id) ?: return
        if (!_busy.compareAndSet(null, id)) return
        scope.launch {
            val dir = File(home, id)
            val fresh = File(dir, "rootfs.new")
            try {
                dir.mkdirs()
                remove(fresh)
                say(id, "Looking up ${container.image}")
                val image = registry.resolve(ImageRef.parse(container.image) ?: throw IOException("Invalid image name."))
                val total = image.layers.sumOf { it.size }
                val free = StatFs(paths.files.path).availableBytes
                // Unpacked layers are usually two to three times their download size.
                if (free < total * 4 + 200 * MB) {
                    throw IOException("Not enough storage: ${free / MB} MB free, about ${(total * 4) / MB + 200} MB needed.")
                }
                val tar = Tar(fresh, layers = true)
                val archive = File(paths.tmp, "layer-$id")
                var done = 0L
                var shown = 0L
                for (layer in image.layers) {
                    registry.download(image, layer, archive) {
                        done += it
                        if (done - shown > MB) {
                            shown = done
                            say(id, "Downloading ${done / MB} of ${total / MB} MB")
                        }
                    }
                    GZIPInputStream(archive.inputStream().buffered(1 shl 18), 1 shl 16).use { tar.extract(it) }
                    archive.delete()
                }
                if (find(id) == null) throw IOException("Removed.")
                onStop?.invoke(container.serviceId)
                val current = File(dir, "rootfs")
                remove(current)
                if (!fresh.renameTo(current)) throw IOException("Could not move the files into place.")
                File(dir, "image.json").writeText(image.configJson)
                val config = ImageConfig.parse(image.configJson)
                _state.update { list ->
                    list.map {
                        if (it.id != id) it
                        else it.copy(ready = true, innerPort = if (it.innerPort < 0) config.ports.firstOrNull() ?: 0 else it.innerPort)
                    }
                }
                store()
                _progress.update { it - id }
                onChanged?.invoke(id, find(id)?.enabled == true)
            } catch (e: Exception) {
                say(id, e.message ?: "The download failed.")
            } finally {
                File(paths.tmp, "layer-$id").delete()
                remove(fresh)
                if (find(id) == null) remove(dir)
                _busy.value = null
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val container = find(id) ?: return
        _state.update { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
        store()
        if (!enabled) onStop?.invoke(container.serviceId)
        if (enabled && !container.ready) pull(id) else onChanged?.invoke(id, enabled)
    }

    /** Deletes the container with its files and volumes. Mounted folders stay. */
    fun delete(id: String) {
        val container = find(id) ?: return
        onStop?.invoke(container.serviceId)
        _state.update { list -> list.filterNot { it.id == id } }
        _progress.update { it - id }
        store()
        onChanged?.invoke(id, false)
        if (_busy.value != id) scope.launch { remove(File(home, id)) }
    }

    fun nextPort(): Int {
        val used = takenPorts() + _state.value.map { it.port }
        return (8200..8999).firstOrNull { it !in used } ?: 8200
    }

    fun start(container: Container): Process {
        val dir = File(home, container.id)
        val root = File(dir, "rootfs")
        val config = ImageConfig.parse(File(dir, "image.json").readText())
        val inside = Tar(root)

        prepareFiles(root, inside)
        val binds = mutableListOf("/dev", "/proc", "/sys")
        val shm = File(paths.tmp, "shm-${container.id}").also { it.mkdirs() }
        binds += "${shm.path}:/dev/shm"
        for (volume in config.volumes) {
            if (!volume.startsWith("/") || ".." in volume.split('/') || ':' in volume) continue
            val host = File(dir, "volumes/${volume.trim('/').replace('/', '_')}")
            if (!host.exists()) {
                host.parentFile?.mkdirs()
                val original = inside.resolve(volume.trim('/'), followLast = true)
                if (original.isDirectory) run("/system/bin/cp", "-a", original.path, host.path)
                host.mkdirs()
            }
            binds += "${host.path}:$volume"
        }
        for (folder in container.folders) {
            val (from, to) = mount(folder) ?: continue
            val host = Tar(paths.rootfs).resolve(from.trim('/'), followLast = true)
            if (!host.exists()) host.mkdirs()
            binds += "${host.path}:$to"
        }

        val (ids, userHome) = user(config.user, inside)
        val env = linkedMapOf(
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "HOME" to userHome,
            "HOSTNAME" to "container",
        )
        // Programs that take their port from here need no mapping.
        if (container.innerPort > 0) env["PORT"] = container.port.toString()
        for (line in config.env) env[line.substringBefore('=')] = line.substringAfter('=', "")
        for (line in container.env) env[line.substringBefore('=')] = withPort(line.substringAfter('=', ""), container)

        val command = splitCommand(container.command).orEmpty().map { withPort(it, container) }
        val argv = config.entrypoint + command.ifEmpty { config.cmd }
        if (argv.isEmpty()) throw IOException("The image has no command. Set one in Edit.")

        if (container.innerPort > 0) env["MS_PORT"] = "${container.innerPort}:${container.port}"
        if (!container.lan) env["MS_LOCAL"] = "1"
        return proot.startIn(root, argv, env, config.workdir, ids, binds, preload = "/.mobile-server/net.so") {
            inside.resolve(it.trimStart('/'), followLast = true).isFile
        }
    }

    private fun withPort(text: String, container: Container) = text.replace("{port}", container.port.toString())

    private fun prepareFiles(root: File, inside: Tar) {
        val shim = File(root, ".mobile-server/net.so")
        shim.parentFile?.mkdirs()
        ctx.assets.open("scripts/container-net.so").use { input -> shim.outputStream().use { input.copyTo(it) } }
        val etc = inside.resolve("etc", followLast = true).also { it.mkdirs() }
        for ((name, text) in mapOf(
            "resolv.conf" to rootfs.dnsServers().joinToString("") { "nameserver $it\n" },
            "hosts" to "127.0.0.1 localhost container host.docker.internal\n::1 localhost\n",
            "hostname" to "container\n",
        )) {
            val file = File(etc, name)
            file.delete()
            file.writeText(text)
        }
        for (name in listOf("tmp", "dev", "proc", "sys", "run")) inside.resolve(name, followLast = true).mkdirs()
    }

    /** `uid:gid` for an image's USER, and that user's home. Null ids mean root. */
    private fun user(text: String, inside: Tar): Pair<String?, String> {
        fun entries(file: String) = runCatching {
            inside.resolve(file, followLast = true).readLines().map { it.split(':') }
        }.getOrDefault(emptyList())
        val name = text.substringBefore(':').ifBlank { "root" }
        val entry = entries("etc/passwd").firstOrNull { it.size >= 6 && (it[0] == name || it[2] == name) }
        val uid = entry?.get(2) ?: name.takeIf { it.toIntOrNull() != null } ?: "0"
        val group = text.substringAfter(':', "")
        val gid = when {
            group.isBlank() -> entry?.get(3) ?: "0"
            group.toIntOrNull() != null -> group
            else -> entries("etc/group").firstOrNull { it.size >= 3 && it[0] == group }?.get(2) ?: "0"
        }
        val home = entry?.get(5)?.ifBlank { null } ?: "/root"
        return (if (uid == "0") null else "$uid:$gid") to home
    }

    private fun say(id: String, text: String) = _progress.update { it + (id to text) }

    /** rm does not follow the absolute symlinks in an image, File.deleteRecursively() would. */
    private fun remove(dir: File) {
        if (dir.exists()) {
            // Images may hold folders without write permission, which rm cannot empty.
            run("/system/bin/chmod", "-R", "u+rwX", dir.path)
            run("/system/bin/rm", "-rf", "--", dir.path)
        }
    }

    private fun run(vararg argv: String) {
        val process = ProcessBuilder(*argv).redirectErrorStream(true).start()
        process.inputStream.use { it.readBytes() }
        process.waitFor()
    }

    private fun load() {
        _state.value = runCatching {
            val list = JSONArray(manifest.readText())
            List(list.length()) { i ->
                val o = list.getJSONObject(i)
                Container(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    image = o.getString("image"),
                    command = o.optString("command"),
                    env = o.getJSONArray("env").let { a -> List(a.length()) { a.getString(it) } },
                    innerPort = o.getInt("innerPort"),
                    port = o.getInt("port"),
                    lan = o.getBoolean("lan"),
                    folders = o.getJSONArray("folders").let { a -> List(a.length()) { a.getString(it) } },
                    enabled = o.getBoolean("enabled"),
                    ready = o.getBoolean("ready"),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun store() {
        val list = JSONArray()
        for (c in _state.value) {
            list.put(
                JSONObject()
                    .put("id", c.id).put("name", c.name).put("image", c.image).put("command", c.command)
                    .put("env", JSONArray(c.env)).put("innerPort", c.innerPort).put("port", c.port)
                    .put("lan", c.lan).put("folders", JSONArray(c.folders)).put("enabled", c.enabled)
                    .put("ready", c.ready),
            )
        }
        val temp = File(manifest.path + ".new")
        temp.writeText(list.toString())
        temp.renameTo(manifest)
    }

    companion object {
        private const val MB = 1024L * 1024
        private val ENV = Regex("[A-Za-z_][A-Za-z0-9_.-]*=.*")

        /** Debian folder and container path of a `from:to` line. Only /root can be shared. */
        fun mount(line: String): Pair<String, String>? {
            val from = line.substringBefore(':').trimEnd('/')
            val to = line.substringAfter(':', "")
            val valid = from.startsWith("/root/") && to.startsWith("/") && to.length > 1 && ':' !in to &&
                (from.split('/') + to.split('/')).none { it == ".." || it == "." } &&
                from.split('/')[2] != ".avps"
            return if (valid) from to to else null
        }

        /** Splits a command line on spaces, with '…' and "…" for arguments that have some. Null: open quote. */
        fun splitCommand(text: String): List<String>? {
            val out = mutableListOf<String>()
            val word = StringBuilder()
            var started = false
            var quote: Char? = null
            for (c in text) {
                when {
                    quote != null -> if (c == quote) quote = null else word.append(c)
                    c == '"' || c == '\'' -> { quote = c; started = true }
                    c.isWhitespace() -> {
                        if (started) out += word.toString()
                        word.clear()
                        started = false
                    }
                    else -> { word.append(c); started = true }
                }
            }
            if (quote != null) return null
            if (started) out += word.toString()
            return out
        }
    }
}
