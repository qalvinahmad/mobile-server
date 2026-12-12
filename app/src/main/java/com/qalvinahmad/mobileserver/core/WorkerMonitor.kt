package com.qalvinahmad.mobileserver.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One program as supervisor sees it, for example `RUNNING` with `pid 812, uptime 0:04:10`. */
data class WorkerState(val status: SvcStatus, val detail: String)

/**
 * What supervisor reports for each worker, keyed by project slug. Supervisord itself running
 * says nothing about the programs under it, so those are asked for separately.
 *
 * Every refresh starts supervisorctl under proot, so nothing polls here: the Workers tab
 * refreshes while it is open, and the alert monitor once a minute.
 */
class WorkerMonitor(
    private val proot: Proot,
    private val supervisorUp: () -> Boolean,
) {
    private val _state = MutableStateFlow<Map<String, WorkerState>>(emptyMap())
    val state: StateFlow<Map<String, WorkerState>> = _state.asStateFlow()

    private val mutex = Mutex()

    suspend fun refresh() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!supervisorUp()) {
                _state.value = emptyMap()
                return@withContext
            }
            val lines = mutableListOf<String>()
            // The exit code is not zero when any program is down, so only the output counts.
            runCatching {
                proot.run(listOf("/usr/bin/supervisorctl", "status")) { lines += it }
            }
            _state.value = parse(lines)
        }
    }

    companion object {
        private val LINE = Regex("""^avps-(\S+)\s+([A-Z]+)\s*(.*)$""")

        fun parse(lines: List<String>): Map<String, WorkerState> = lines
            .mapNotNull { LINE.find(it.trim()) }
            .associate { match ->
                val (slug, name, detail) = match.destructured
                val status = when (name) {
                    "RUNNING" -> SvcStatus.RUNNING
                    "STARTING" -> SvcStatus.STARTING
                    "STOPPED", "STOPPING" -> SvcStatus.STOPPED
                    // BACKOFF, EXITED, FATAL, UNKNOWN
                    else -> SvcStatus.ERROR
                }
                slug to WorkerState(status, detail.ifBlank { name.lowercase() })
            }
    }
}
