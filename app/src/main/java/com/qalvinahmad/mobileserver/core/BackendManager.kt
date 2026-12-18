package com.qalvinahmad.mobileserver.core

import android.system.Os
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.SecureRandom

data class BackendState(
    val enabled: Boolean = true,
    /** For apps and web pages; row level security limits it. */
    val anonKey: String = "",
    /** Skips row level security. Only for servers and the admin page. */
    val serviceKey: String = "",
)

/** The Supabase-compatible backend installed by backend.sh. */
class BackendManager(private val paths: Paths, private val settings: Settings) {

    private val dir get() = File(paths.rootfs, "root/.avps/backend")

    val installed: Boolean get() = File(paths.rootfs, LAUNCHER).exists()

    private val _state = MutableStateFlow(read())
    val state: StateFlow<BackendState> = _state.asStateFlow()

    fun refresh() {
        _state.value = read()
    }

    fun setEnabled(value: Boolean) {
        settings.backendEnabled = value
        refresh()
    }

    /** Studio trades the one-time code in the fragment for the service key. */
    fun studioUrl(): String {
        val code = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val file = File(dir, "studio-code")
        file.writeText("")
        Os.chmod(file.path, 384) // 0600
        file.writeText(code)
        return "http://127.0.0.1:$PORT/studio#code=$code"
    }

    private fun read(): BackendState {
        val env = runCatching { File(dir, "keys.env").readText() }.getOrDefault("")
        return BackendState(
            enabled = settings.backendEnabled,
            anonKey = JevManager.envValue(env, "ANON_KEY"),
            serviceKey = JevManager.envValue(env, "SERVICE_KEY"),
        )
    }

    companion object {
        const val PORT = 8000
        const val LAUNCHER = "root/.avps/backend/start.sh"
    }
}
