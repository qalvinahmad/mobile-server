package com.qalvinahmad.mobileserver.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Looks for a newer release on GitHub twice a day while the app runs, and says so once per
 * version. Installing stays a tap in Settings: Android asks the user for every install anyway.
 */
class UpdateChecker(
    val updater: Updater,
    private val settings: Settings,
    private val onNewVersion: (AppRelease) -> Unit,
) {
    private val _available = MutableStateFlow(newest(updater.cachedReleases()))
    /** The newest release that is newer than this app, from the last check. */
    val available: StateFlow<AppRelease?> = _available.asStateFlow()

    private val _enabled = MutableStateFlow(settings.autoUpdateCheck)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        settings.autoUpdateCheck = value
        _enabled.value = value
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            delay(FIRST_CHECK_MS)
            while (true) {
                val due = System.currentTimeMillis() - settings.updateCheckedAt >= INTERVAL_MS
                if (_enabled.value && due) runCatching { check() }
                delay(POLL_MS)
            }
        }
    }

    /** Asks GitHub now. Used by the button in Settings as well. */
    suspend fun check(): List<AppRelease> {
        val releases = updater.releases()
        settings.updateCheckedAt = System.currentTimeMillis()
        val latest = newest(releases)
        _available.value = latest
        if (latest != null && shouldAnnounce(latest.tag, settings.updateAnnounced)) {
            settings.updateAnnounced = latest.tag
            onNewVersion(latest)
        }
        return releases
    }

    private fun newest(releases: List<AppRelease>): AppRelease? =
        releases.firstOrNull { !it.prerelease && it.apk != null }?.takeIf { updater.isNewer(it.tag) }

    companion object {
        const val INTERVAL_MS = 12 * 3_600_000L
        private const val POLL_MS = 15 * 60_000L
        private const val FIRST_CHECK_MS = 30_000L

        /** Each version is announced once, also after the app restarts. */
        fun shouldAnnounce(tag: String, announced: String): Boolean =
            Updater.compareVersions(tag, announced.ifBlank { "0" }) > 0
    }
}
