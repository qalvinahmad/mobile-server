package com.qalvinahmad.mobileserver.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** What to do at launch about a server that was still marked as running. */
enum class AfterInterruption { NOTHING, REPORT, RESTART }

/** One past exit of the app process. */
data class ProcessExit(val timestamp: Long, val byUser: Boolean)

object AutoStart {

    fun decide(wasRunning: Boolean, enabled: Boolean, stoppedByUser: Boolean): AfterInterruption = when {
        !wasRunning -> AfterInterruption.NOTHING
        enabled && !stoppedByUser -> AfterInterruption.RESTART
        else -> AfterInterruption.REPORT
    }

    /** Exits from before [startedAt] belong to an earlier run and say nothing about this one. */
    fun stoppedByUser(exits: List<ProcessExit>, startedAt: Long): Boolean =
        exits.any { it.byUser && it.timestamp >= startedAt }

    /**
     * Force stop in the system settings and Stop in the notification shade's list of active
     * apps end the process without telling the app. Android 11+ records the reason.
     */
    fun processExits(ctx: Context): List<ProcessExit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            ctx.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(ctx.packageName, 0, 0)
                .map { ProcessExit(it.timestamp, it.reason == ApplicationExitInfo.REASON_USER_REQUESTED) }
        }.getOrDefault(emptyList())
    }

    fun wentDownAlert(restarted: Boolean): Alert = if (restarted) {
        Alert(
            AlertLevel.WARNING,
            "Server went down and was started again",
            "Android closed the app or the phone restarted.",
        )
    } else {
        Alert(
            AlertLevel.CRITICAL,
            "Server went down",
            "Android closed the app or the phone restarted. Open the app and start the server again.",
        )
    }
}
