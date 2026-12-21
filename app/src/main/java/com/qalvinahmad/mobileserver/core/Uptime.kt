package com.qalvinahmad.mobileserver.core

import java.time.Instant
import java.time.ZoneId
import java.util.TreeMap

/** What a target looked like at one check. [up] null means not watched now, such as stopped by the user. */
data class Observation(val label: String, val group: UptimeGroup, val up: Boolean?, val reason: String? = null)

enum class UptimeGroup(val label: String) { SERVICE("Services"), PROJECT("Projects"), DEVICE("Phones") }

/** One day of one target. Times in milliseconds. */
data class UptimeDay(
    val watchedMs: Long = 0,
    val downMs: Long = 0,
    val restarts: Int = 0,
    val latencySum: Long = 0,
    val latencyCount: Int = 0,
    val latencyMax: Long = 0,
) {
    operator fun plus(o: UptimeDay) = UptimeDay(
        watchedMs + o.watchedMs, downMs + o.downMs, restarts + o.restarts,
        latencySum + o.latencySum, latencyCount + o.latencyCount, maxOf(latencyMax, o.latencyMax),
    )
}

data class Outage(val start: Long, val end: Long? = null, val reason: String? = null) {
    fun lengthMs(now: Long): Long = (end ?: now) - start
}

/** Totals over a period. Availability is the share of watched time a target was up. */
data class UptimeSummary(
    val id: String,
    val label: String,
    val group: UptimeGroup,
    val up: Boolean?,
    val total: UptimeDay,
    /** Day key to that day, newest first. */
    val days: List<Pair<String, UptimeDay>>,
    /** Month key to that month, newest first. */
    val months: List<Pair<String, UptimeDay>>,
    /** Newest first. */
    val outages: List<Outage>,
) {
    val availability: Double? get() = total.availability
    val averageLatency: Long? get() = total.averageLatency
}

val UptimeDay.availability: Double?
    get() = if (watchedMs <= 0) null else (watchedMs - downMs).coerceAtLeast(0) * 100.0 / watchedMs

val UptimeDay.averageLatency: Long?
    get() = if (latencyCount == 0) null else latencySum / latencyCount

/**
 * Uptime of services, projects and paired phones. Only time while the server runs counts, and a
 * target its user stopped is not down. Not thread safe: the tracker feeds it from one loop.
 */
class UptimeBook(private val zone: ZoneId = ZoneId.systemDefault()) {

    private class Target(var label: String, var group: UptimeGroup) {
        val days = TreeMap<String, UptimeDay>()
        val outages = ArrayList<Outage>()
        var up: Boolean? = null
    }

    private val targets = LinkedHashMap<String, Target>()
    private var lastTick = 0L

    fun dayOf(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()

    private fun target(id: String, label: String, group: UptimeGroup) =
        targets.getOrPut(id) { Target(label, group) }.also { it.label = label; it.group = group }

    private fun bump(t: Target, at: Long, change: (UptimeDay) -> UptimeDay) {
        val key = dayOf(at)
        t.days[key] = change(t.days[key] ?: UptimeDay())
        while (t.days.size > KEEP_DAYS) t.days.pollFirstEntry()
    }

    /**
     * Counts the time since the last tick for every target seen now. A gap longer than
     * [maxGapMs], such as the server being off, is not counted at all.
     */
    fun tick(now: Long, seen: Map<String, Observation>, maxGapMs: Long = 60_000) {
        val elapsed = if (lastTick == 0L) 0L else (now - lastTick).coerceIn(0, maxGapMs + 1)
        val counted = if (elapsed > maxGapMs) 0L else elapsed
        lastTick = now
        for ((id, o) in seen) {
            val t = target(id, o.label, o.group)
            val was = t.up
            if (o.up != null && counted > 0 && was != null) {
                // The state seen now held since the last check.
                bump(t, now) { it.copy(watchedMs = it.watchedMs + counted, downMs = it.downMs + if (o.up) 0 else counted) }
            }
            if (o.up == false && was != false) {
                t.outages += Outage(start = now, reason = o.reason)
                while (t.outages.size > KEEP_OUTAGES) t.outages.removeAt(0)
            }
            if (o.up != false && was == false) closeOutage(t, now)
            t.up = o.up
        }
        // Targets that went away, and all of them when the server stops: nothing is down any more.
        for ((id, t) in targets) {
            if (id !in seen) {
                if (t.up == false) closeOutage(t, now)
                t.up = null
            }
        }
    }

    private fun closeOutage(t: Target, now: Long) {
        val last = t.outages.lastOrNull() ?: return
        if (last.end == null) t.outages[t.outages.size - 1] = last.copy(end = now)
    }

    fun restarted(id: String, label: String, group: UptimeGroup, at: Long) {
        bump(target(id, label, group), at) { it.copy(restarts = it.restarts + 1) }
    }

    fun latency(id: String, label: String, group: UptimeGroup, ms: Long, at: Long) {
        if (ms < 0) return
        bump(target(id, label, group), at) {
            it.copy(latencySum = it.latencySum + ms, latencyCount = it.latencyCount + 1, latencyMax = maxOf(it.latencyMax, ms))
        }
    }

    /** Totals of the last [days] days, today included. */
    fun summaries(now: Long, days: Int = 30): List<UptimeSummary> {
        val from = dayOf(now - (days - 1) * DAY_MS)
        return targets.map { (id, t) ->
            val recent = t.days.tailMap(from, true)
            UptimeSummary(
                id = id,
                label = t.label,
                group = t.group,
                up = t.up,
                total = recent.values.fold(UptimeDay()) { a, b -> a + b },
                days = recent.entries.reversed().map { it.key to it.value },
                months = t.days.entries.groupBy { it.key.take(7) }
                    .map { (month, entries) -> month to entries.fold(UptimeDay()) { a, e -> a + e.value } }
                    .sortedByDescending { it.first },
                outages = t.outages.reversed(),
            )
        }
    }

    fun forget(id: String) {
        targets.remove(id)
    }

    // ---- Saving ----

    fun toJson(): org.json.JSONObject {
        val root = org.json.JSONObject()
        for ((id, t) in targets) {
            val days = org.json.JSONObject()
            for ((k, d) in t.days) {
                days.put(k, org.json.JSONArray(listOf(d.watchedMs, d.downMs, d.restarts, d.latencySum, d.latencyCount, d.latencyMax)))
            }
            val outages = org.json.JSONArray()
            for (o in t.outages) outages.put(org.json.JSONArray(listOf(o.start, o.end ?: 0L, o.reason ?: "")))
            root.put(id, org.json.JSONObject().put("label", t.label).put("group", t.group.name).put("days", days).put("outages", outages))
        }
        return root
    }

    fun load(json: org.json.JSONObject, now: Long) {
        targets.clear()
        for (id in json.keys()) {
            val o = json.optJSONObject(id) ?: continue
            val group = runCatching { UptimeGroup.valueOf(o.optString("group")) }.getOrDefault(UptimeGroup.SERVICE)
            val t = Target(o.optString("label", id), group)
            val days = o.optJSONObject("days") ?: org.json.JSONObject()
            for (k in days.keys()) {
                val a = days.optJSONArray(k) ?: continue
                t.days[k] = UptimeDay(a.optLong(0), a.optLong(1), a.optInt(2), a.optLong(3), a.optInt(4), a.optLong(5))
            }
            val outages = o.optJSONArray("outages") ?: org.json.JSONArray()
            for (i in 0 until outages.length()) {
                val a = outages.optJSONArray(i) ?: continue
                // An outage still open when the app closed ends when it closed; that time is unknown, so at load.
                val end = a.optLong(1).takeIf { it > 0 } ?: now
                t.outages += Outage(a.optLong(0), end, a.optString(2).ifEmpty { null })
            }
            targets[id] = t
        }
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val KEEP_DAYS = 400
        const val KEEP_OUTAGES = 200
    }
}
