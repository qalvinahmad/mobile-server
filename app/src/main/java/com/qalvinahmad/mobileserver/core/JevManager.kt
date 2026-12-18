package com.qalvinahmad.mobileserver.core

import android.system.Os
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class JevState(
    val enabled: Boolean = false,
    val typesafeKeySet: Boolean = false,
    val textKeySet: Boolean = false,
) {
    val ready: Boolean get() = typesafeKeySet && textKeySet
}

/**
 * Settings of the Jev Ultrafast browser agent. Its two API keys live in the .env file the
 * agent reads, inside app-private storage. The app only reports whether they are set.
 */
class JevManager(private val paths: Paths, private val settings: Settings) {

    private val dir get() = File(paths.rootfs, "root/jev-ultrafast")
    private val envFile get() = File(dir, ".env")

    /** The installer writes the launcher last, so it marks a complete installation. */
    val installed: Boolean get() = File(paths.rootfs, LAUNCHER).exists()

    private val _state = MutableStateFlow(read())
    val state: StateFlow<JevState> = _state.asStateFlow()

    fun refresh() {
        _state.value = read()
    }

    fun setEnabled(value: Boolean) {
        settings.jevEnabled = value
        refresh()
    }

    /** A blank key keeps the saved one. Returns an error message, or null on success. */
    fun saveKeys(typesafe: String, text: String): String? {
        if (!installed) return "Install Jev Ultrafast first."
        val result = runCatching {
            val updates = buildMap {
                if (typesafe.isNotBlank()) put(TYPESAFE, typesafe.trim())
                if (text.isNotBlank()) put(TEXT, text.trim())
            }
            val old = if (envFile.exists()) envFile.readText() else File(dir, ".env.example").readText()
            val tmp = File(dir, ".env.tmp")
            tmp.writeText("")
            Os.chmod(tmp.path, OWNER_ONLY)
            tmp.writeText(mergeEnv(old, updates))
            check(tmp.renameTo(envFile))
        }
        refresh()
        return if (result.isSuccess) null else "Could not save the keys."
    }

    private fun read(): JevState {
        val env = runCatching { envFile.readText() }.getOrDefault("")
        return JevState(
            enabled = settings.jevEnabled,
            typesafeKeySet = envValue(env, TYPESAFE).isNotEmpty(),
            textKeySet = envValue(env, TEXT).isNotEmpty(),
        )
    }

    companion object {
        const val PORT = 8766
        const val LAUNCHER = "root/.avps/jev.sh"
        const val TYPESAFE = "TYPESAFE_API_KEY"
        const val TEXT = "TEXT_MODEL_API_KEY"
        private const val OWNER_ONLY = 384 // 0600

        fun envValue(text: String, key: String): String =
            text.lineSequence().lastOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim().orEmpty()

        /** Replaces or appends the given keys and leaves every other line as it is. */
        fun mergeEnv(text: String, updates: Map<String, String>): String {
            require(updates.values.none { value -> value.any { it.isWhitespace() || it.isISOControl() } })
            val lines = text.trimEnd('\n').lines().filterNot { line ->
                updates.keys.any { line.startsWith("$it=") }
            }
            return (lines.filterIndexed { i, l -> l.isNotEmpty() || i > 0 } + updates.map { "${it.key}=${it.value}" })
                .joinToString("\n", postfix = "\n")
        }
    }
}
