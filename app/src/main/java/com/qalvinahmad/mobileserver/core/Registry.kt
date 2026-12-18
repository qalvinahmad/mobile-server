package com.qalvinahmad.mobileserver.core

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** `nginx`, `bitnami/redis:7`, `ghcr.io/owner/app@sha256:…` split the way Docker does it. */
data class ImageRef(val host: String, val repository: String, val reference: String) {
    companion object {
        private val REPOSITORY = Regex("[a-z0-9]+([._-]+[a-z0-9]+)*(/[a-z0-9]+([._-]+[a-z0-9]+)*)*")
        private val HOST = Regex("[A-Za-z0-9.-]+(:\\d{1,5})?")
        private val REFERENCE = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,127}|sha256:[a-f0-9]{64}")

        fun parse(text: String): ImageRef? {
            val image = text.trim().removePrefix("docker://")
            val first = image.substringBefore('/')
            val hasHost = '/' in image && (first.contains('.') || first.contains(':') || first == "localhost")
            var path = if (hasHost) image.substringAfter('/') else image
            var reference = "latest"
            if ('@' in path) {
                reference = path.substringAfter('@')
                path = path.substringBefore('@').substringBefore(':')
            } else if (':' in path) {
                reference = path.substringAfter(':')
                path = path.substringBefore(':')
            }
            val hub = !hasHost || first == "docker.io" || first == "index.docker.io"
            if (hub && '/' !in path) path = "library/$path"
            val host = if (hub) "registry-1.docker.io" else first
            if (!REPOSITORY.matches(path) || !REFERENCE.matches(reference) || !HOST.matches(host)) return null
            return ImageRef(host, path, reference)
        }
    }
}

data class Layer(val digest: String, val size: Long)

/** The parts of an image's configuration that decide how it runs. */
data class ImageConfig(
    val entrypoint: List<String> = emptyList(),
    val cmd: List<String> = emptyList(),
    val env: List<String> = emptyList(),
    val workdir: String = "/",
    val user: String = "",
    val ports: List<Int> = emptyList(),
    val volumes: List<String> = emptyList(),
) {
    companion object {
        fun parse(json: String): ImageConfig {
            val config = JSONObject(json).optJSONObject("config") ?: JSONObject()
            return ImageConfig(
                entrypoint = config.optJSONArray("Entrypoint").strings(),
                cmd = config.optJSONArray("Cmd").strings(),
                env = config.optJSONArray("Env").strings(),
                workdir = config.optString("WorkingDir").ifBlank { "/" },
                user = config.optString("User"),
                ports = config.optJSONObject("ExposedPorts").keyList()
                    .filterNot { it.endsWith("/udp") }
                    .mapNotNull { it.substringBefore('/').toIntOrNull() }
                    .sorted(),
                volumes = config.optJSONObject("Volumes").keyList().sorted(),
            )
        }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else List(length()) { getString(it) }

        private fun JSONObject?.keyList(): List<String> = this?.keys()?.asSequence()?.toList().orEmpty()
    }
}

/** Reads public images from a Docker registry. Everything is checked against its SHA-256 digest. */
class Registry {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    class Image(val ref: ImageRef, val configJson: String, val layers: List<Layer>, val token: String?)

    fun resolve(ref: ImageRef): Image {
        var token: String? = null
        fun manifest(reference: String): JSONObject {
            val url = "https://${ref.host}/v2/${ref.repository}/manifests/$reference"
            var response = get(url, token, MANIFESTS)
            if (response.code == 401 && token == null) {
                val challenge = response.header("WWW-Authenticate").orEmpty()
                response.close()
                token = anonymousToken(challenge, ref)
                response = get(url, token, MANIFESTS)
            }
            val body = response.use {
                when (it.code) {
                    200 -> readText(it)
                    401, 403, 404 -> throw IOException("Image not found, or it is private.")
                    429 -> throw IOException("The registry limits downloads for now. Try again later.")
                    else -> throw IOException("The registry answered HTTP ${it.code}.")
                }
            }
            if (reference.startsWith("sha256:")) check(reference, sha256(body.toByteArray()))
            return JSONObject(body)
        }

        var manifest = manifest(ref.reference)
        manifest.optJSONArray("manifests")?.let { list ->
            val match = (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull {
                val platform = it.optJSONObject("platform")
                platform?.optString("architecture") == "arm64" && platform.optString("os") == "linux"
            } ?: throw IOException("This image has no linux/arm64 version.")
            manifest = manifest(match.getString("digest"))
        }
        val configDigest = manifest.optJSONObject("config")?.getString("digest")
            ?: throw IOException("This image uses an old format that is not supported.")
        val config = get(blobUrl(ref, configDigest), token, null).use {
            if (!it.isSuccessful) throw IOException("The registry answered HTTP ${it.code}.")
            readText(it)
        }
        check(configDigest, sha256(config.toByteArray()))
        JSONObject(config).optString("architecture").let {
            if (it.isNotEmpty() && it != "arm64") throw IOException("This image is built for $it, not arm64.")
        }
        val list = manifest.getJSONArray("layers")
        val layers = List(list.length()) { i ->
            val layer = list.getJSONObject(i)
            val type = layer.optString("mediaType")
            if (!type.endsWith("gzip")) throw IOException("A layer is compressed in a way that is not supported ($type).")
            Layer(layer.getString("digest"), layer.optLong("size"))
        }
        return Image(ref, config, layers, token)
    }

    fun download(image: Image, layer: Layer, dest: File, onBytes: (Long) -> Unit) {
        get(blobUrl(image.ref, layer.digest), image.token, null).use { response ->
            if (!response.isSuccessful) throw IOException("The registry answered HTTP ${response.code}.")
            val body = response.body ?: throw IOException("Empty response")
            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        onBytes(n.toLong())
                    }
                }
            }
            check(layer.digest, hex(digest.digest()))
        }
    }

    private fun blobUrl(ref: ImageRef, digest: String) = "https://${ref.host}/v2/${ref.repository}/blobs/$digest"

    private fun get(url: String, token: String?, accept: String?): Response {
        val request = Request.Builder().url(url)
        // OkHttp drops this header by itself when the registry redirects to another host.
        token?.let { request.header("Authorization", "Bearer $it") }
        accept?.let { request.header("Accept", it) }
        return client.newCall(request.build()).execute()
    }

    private fun anonymousToken(challenge: String, ref: ImageRef): String {
        val fields = Regex("(\\w+)=\"([^\"]*)\"").findAll(challenge).associate { it.groupValues[1] to it.groupValues[2] }
        val realm = fields["realm"]?.takeIf { it.startsWith("https://") } ?: throw IOException("This registry needs a login.")
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("localhost").build().resolve(realm)
            ?.newBuilder()
            ?.apply { fields["service"]?.let { addQueryParameter("service", it) } }
            ?.addQueryParameter("scope", "repository:${ref.repository}:pull")
            ?.build() ?: throw IOException("This registry needs a login.")
        get(url.toString(), null, null).use {
            if (!it.isSuccessful) throw IOException("Image not found, or it is private.")
            val json = JSONObject(readText(it))
            return json.optString("token").ifBlank { json.optString("access_token") }
        }
    }

    private fun readText(response: Response): String {
        val source = response.body?.source() ?: throw IOException("Empty response")
        if (source.request(MAX_JSON + 1)) throw IOException("The registry sent too much data.")
        return source.readUtf8()
    }

    private fun check(digest: String, actual: String) {
        if (digest != "sha256:$actual") throw IOException("The download does not match its checksum.")
    }

    companion object {
        private const val MAX_JSON = 4L * 1024 * 1024
        private const val MANIFESTS =
            "application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, " +
                "application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json"

        fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(data))

        fun hex(data: ByteArray): String = data.joinToString("") { "%02x".format(it) }
    }
}
