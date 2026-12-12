package com.qalvinahmad.mobileserver.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AlertLevel(val label: String, val mark: String) {
    INFO("Info", "🔵"),
    WARNING("Warning", "🟠"),
    CRITICAL("Critical", "🔴"),
}

data class Alert(
    val level: AlertLevel,
    val title: String,
    val detail: String = "",
    val recovered: Boolean = false,
    val at: Long = System.currentTimeMillis(),
) {
    /** Plain text, sent without a parse mode, so names and commands need no escaping. */
    fun render(device: String): String = buildString {
        append(if (recovered) "🟢" else level.mark).append(' ').appendLine(title)
        if (detail.isNotBlank()) appendLine(detail)
        appendLine()
        append(if (recovered) "Recovered" else level.label)
        append(" · ").append(device)
        append(" · ").append(SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date(at)))
    }
}

/**
 * Turns a condition that is sampled over and over into at most one alert when it starts and
 * one when it ends.
 *
 * A condition has to hold for `raiseAfterMs` before it counts and stay gone for `clearAfterMs`
 * before it is over. Once announced, the same condition stays quiet for [cooldownMs], so a
 * service that flaps does not fill the chat. If it is still bad after that, it is announced.
 */
class ConditionTracker(private val cooldownMs: Long) {

    enum class Kind { NONE, RAISED, CLEARED }

    /** [lastedMs] is how long the condition held; only set for [Kind.CLEARED]. */
    data class Change(val kind: Kind, val lastedMs: Long = 0)

    private class Entry(var active: Boolean, var since: Long) {
        var announced = false
        var raisedAt = 0L
        var lastAnnounced: Long? = null
    }

    private val entries = HashMap<String, Entry>()

    fun update(
        key: String,
        active: Boolean,
        now: Long,
        raiseAfterMs: Long = 0,
        clearAfterMs: Long = 0,
    ): Change {
        val entry = entries[key] ?: run {
            if (!active) return NONE
            Entry(active = true, since = now).also { entries[key] = it }
        }
        if (entry.active != active) {
            // A short gap while announced is still the same outage, so keep its start time.
            if (!active || !entry.announced) entry.since = now
            entry.active = active
        }
        val held = now - entry.since
        val quiet = entry.lastAnnounced?.let { now - it < cooldownMs } == true
        return when {
            active && !entry.announced && held >= raiseAfterMs && !quiet -> {
                entry.announced = true
                entry.lastAnnounced = now
                entry.raisedAt = entry.since
                Change(Kind.RAISED)
            }
            !active && entry.announced && held >= clearAfterMs -> {
                entry.announced = false
                Change(Kind.CLEARED, entry.since - entry.raisedAt)
            }
            else -> NONE
        }
    }

    /** Drops a condition without announcing that it ended, for example when the user stops it. */
    fun forget(key: String) {
        entries.remove(key)
    }

    fun forgetAll() = entries.clear()

    /** Drops conditions of one kind whose subject no longer exists. */
    fun retain(prefix: String, keys: Set<String>) {
        entries.keys.removeAll { it.startsWith(prefix) && it !in keys }
    }

    private companion object {
        val NONE = Change(Kind.NONE)
    }
}
