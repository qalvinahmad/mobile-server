package com.qalvinahmad.mobileserver.core

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneId
import java.util.TreeMap
import kotlin.math.abs

data class TrafficState(
    val supported: Boolean = true,
    val today: PeriodStats = PeriodStats(""),
    val month: PeriodStats = PeriodStats(""),
    val allTime: PeriodStats = PeriodStats(""),
    val days: List<PeriodStats> = emptyList(),
    val months: List<PeriodStats> = emptyList(),
    val lastSecond: Usage = Usage(),
    val lastMinute: Usage = Usage(),
    val lastHour: Usage = Usage(),
    val projects: List<ProjectTraffic> = emptyList(),
    val limits: TrafficLimits = TrafficLimits(),
    val over: Set<TrafficWindow> = emptySet(),
) {
    fun window(window: TrafficWindow): Usage = when (window) {
        TrafficWindow.SECOND -> lastSecond
        TrafficWindow.MINUTE -> lastMinute
        TrafficWindow.HOUR -> lastHour
    }
}

/** A project as the meter sees it: [site] projects go through the web server and can be measured. */
data class MeteredProject(val slug: String, val name: String, val site: Boolean)

/**
 * Counts what this app sends and receives: the app itself and every program in Debian, which
 * run under the same Android user. Other apps on the phone are not counted.
 *
 * Per project, only sites can be measured, from the web server's access logs: Android does not
 * tell an app how much each of its processes sends.
 *
 * Android cannot slow an app's own traffic down, so a limit only warns.
 */
class TrafficMeter(
    files: File,
    rootfs: File,
    private val settings: Settings,
    private val projects: () -> List<MeteredProject>,
    private val onLimit: (window: TrafficWindow, raised: Boolean, bytes: Long, limit: Long, lastedMs: Long) -> Unit,
) {
    private val file = File(files, "traffic.json")
    private val siteLogs = File(rootfs, SITE_LOG_DIR.removePrefix("/"))
    private val zone: ZoneId = ZoneId.systemDefault()
    private val ledger = TrafficLedger(zone)
    /** slug → day → traffic. */
    private val sites = HashMap<String, TreeMap<String, SiteDay>>()
    private val conditions = ConditionTracker(COOLDOWN_MS)
    private val _state = MutableStateFlow(TrafficState(limits = settings.trafficLimits))
    val state: StateFlow<TrafficState> = _state.asStateFlow()

    private var lastRx = -1L
    private var lastTx = -1L
    private var dirty = false
    private val lock = Any()

    fun setLimits(limits: TrafficLimits) {
        settings.trafficLimits = limits
        for (window in TrafficWindow.values()) if (limits.of(window) <= 0) conditions.forget(window.name)
        _state.value = _state.value.copy(limits = limits, over = _state.value.over.filterTo(HashSet()) { limits.of(it) > 0 })
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            synchronized(lock) { load() }
            var tick = 0
            while (isActive) {
                synchronized(lock) {
                    runCatching { sample() }
                    if (tick % SITE_EVERY == 0) runCatching { readSites() }
                    if (tick % SAVE_EVERY == 0 && dirty) runCatching { save() }
                }
                tick++
                delay(1000)
            }
        }
    }

    private fun sample() {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        if (rx < 0 || tx < 0) {
            _state.value = _state.value.copy(supported = false)
            return
        }
        val now = System.currentTimeMillis()
        val dRx = if (lastRx < 0) 0 else TrafficLedger.missed(lastRx, rx, sameBoot = true)
        val dTx = if (lastTx < 0) 0 else TrafficLedger.missed(lastTx, tx, sameBoot = true)
        lastRx = rx
        lastTx = tx
        dirty = true
        ledger.record(now, dRx, dTx, live = true)
        ledger.pushSecond(dRx, dTx)
        publish(now, checkLimits())
    }

    /** Adds what the sites served since the last read, and empties their logs. */
    private fun readSites() {
        val day = ledger.dayOf(System.currentTimeMillis())
        val logs = siteLogs.listFiles { f -> f.isFile && f.name.endsWith(".log") } ?: return
        for (log in logs) {
            val slug = log.name.removeSuffix(".log")
            val text = runCatching {
                RandomAccessFile(log, "rw").use { raf ->
                    val bytes = ByteArray(raf.length().toInt().coerceAtMost(MAX_READ))
                    raf.readFully(bytes)
                    // The web server appends, so cutting the file to what was read keeps it small.
                    raf.setLength(0)
                    String(bytes)
                }
            }.getOrNull() ?: continue
            // nginx and Caddy write each line in one go, so there is no half line to keep.
            val served = AccessLog.parse(text)
            if (served.requests == 0L) continue
            val history = sites.getOrPut(slug) { TreeMap() }
            history[day] = (history[day] ?: SiteDay()) + served
            while (history.size > TrafficLedger.KEEP_DAYS) history.pollFirstEntry()
            dirty = true
        }
    }

    private fun checkLimits(): Set<TrafficWindow> {
        val limits = settings.trafficLimits
        val over = HashSet<TrafficWindow>()
        val elapsed = SystemClock.elapsedRealtime()
        for (window in TrafficWindow.values()) {
            val limit = limits.of(window)
            if (limit <= 0) continue
            val bytes = ledger.window(window).total
            val active = when (window) {
                // One busy second is normal; a limit per second means a sustained rate.
                TrafficWindow.SECOND -> ledger.sustainedOver(limit, SUSTAINED_SECONDS)
                else -> bytes > limit
            }
            if (active) over += window
            val change = conditions.update(window.name, active, elapsed, clearAfterMs = clearAfter(window))
            when (change.kind) {
                ConditionTracker.Kind.RAISED -> onLimit(window, true, bytes, limit, 0)
                ConditionTracker.Kind.CLEARED -> onLimit(window, false, bytes, limit, change.lastedMs)
                ConditionTracker.Kind.NONE -> Unit
            }
        }
        return over
    }

    private fun publish(now: Long, over: Set<TrafficWindow>) {
        val today = ledger.dayOf(now)
        val month = today.take(7)
        val list = runCatching { projects() }.getOrDefault(emptyList()).map { project ->
            val history = sites[project.slug]
            ProjectTraffic(
                slug = project.slug,
                name = project.name,
                measured = project.site,
                today = history?.get(today) ?: SiteDay(),
                month = history?.subMap("$month-00", "$month-99")?.values?.fold(SiteDay()) { a, b -> a + b } ?: SiteDay(),
            )
        }
        _state.value = TrafficState(
            supported = true,
            today = ledger.day(today),
            month = ledger.month(month),
            allTime = ledger.allTime(),
            days = ledger.recentDays(31),
            months = ledger.recentMonths(12),
            lastSecond = ledger.window(TrafficWindow.SECOND),
            lastMinute = ledger.window(TrafficWindow.MINUTE),
            lastHour = ledger.window(TrafficWindow.HOUR),
            projects = list.sortedWith(compareByDescending<ProjectTraffic> { it.measured }.thenByDescending { it.month.usage.total }),
            limits = settings.trafficLimits,
            over = over,
        )
    }

    /** Every day kept, server and sites, as CSV. */
    fun exportCsv(): String = synchronized(lock) {
        val names = runCatching { projects() }.getOrDefault(emptyList()).associate { it.slug to it.name }
        buildCsv(ledger.snapshot(), sites, names, zone)
    }

    private fun bootTime(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private fun load() {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        val json = runCatching { JSONObject(file.readText()) }.getOrNull()
        if (json != null) {
            ledger.restore(readDays(json.optJSONObject("days") ?: JSONObject()))
            val saved = json.optJSONObject("sites") ?: JSONObject()
            for (slug in saved.keys()) {
                val days = saved.optJSONObject(slug) ?: continue
                val history = TreeMap<String, SiteDay>()
                for (day in days.keys()) {
                    val row = days.optJSONArray(day) ?: continue
                    history[day] = SiteDay(row.optLong(0), row.optLong(1), row.optLong(2))
                }
                sites[slug] = history
            }
            // Traffic while the app was closed still shows in Android's counters.
            val sameBoot = abs(json.optLong("bootAt") - bootTime()) < BOOT_TOLERANCE_MS
            if (rx >= 0 && tx >= 0) {
                ledger.record(
                    System.currentTimeMillis(),
                    TrafficLedger.missed(json.optLong("rx"), rx, sameBoot),
                    TrafficLedger.missed(json.optLong("tx"), tx, sameBoot),
                    live = false,
                )
            }
        }
        lastRx = rx
        lastTx = tx
        siteLogs.mkdirs()
        save()
    }

    private fun save() {
        val days = JSONObject()
        for ((key, d) in ledger.snapshot()) {
            days.put(key, JSONArray(listOf(d.rx, d.tx, d.peakRx, d.peakTx, d.peakRxAt, d.peakTxAt, d.firstAt, d.lastAt)))
        }
        val saved = JSONObject()
        for ((slug, history) in sites) {
            val rows = JSONObject()
            for ((day, s) in history) rows.put(day, JSONArray(listOf(s.rx, s.tx, s.requests)))
            saved.put(slug, rows)
        }
        val json = JSONObject()
            .put("bootAt", bootTime())
            .put("rx", lastRx)
            .put("tx", lastTx)
            .put("days", days)
            .put("sites", saved)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        dirty = false
    }

    companion object {
        const val SUSTAINED_SECONDS = 5
        /** Where the web server writes one access log per site, inside Debian. */
        const val SITE_LOG_DIR = "/root/.avps/traffic"
        private const val SAVE_EVERY = 30
        private const val SITE_EVERY = 10
        private const val MAX_READ = 8 * 1024 * 1024
        private const val COOLDOWN_MS = 10 * 60_000L
        private const val BOOT_TOLERANCE_MS = 60_000L

        fun clearAfter(window: TrafficWindow): Long = when (window) {
            TrafficWindow.SECOND -> 30_000
            TrafficWindow.MINUTE -> 60_000
            TrafficWindow.HOUR -> 5 * 60_000
        }

        /** Reads both the current format and the first one, which only had inbound and outbound. */
        fun readDays(json: JSONObject): Map<String, DayRecord> {
            val days = HashMap<String, DayRecord>()
            for (key in json.keys()) {
                val row = json.optJSONArray(key) ?: continue
                days[key] = DayRecord(
                    rx = row.optLong(0), tx = row.optLong(1),
                    peakRx = row.optLong(2), peakTx = row.optLong(3),
                    peakRxAt = row.optLong(4), peakTxAt = row.optLong(5),
                    firstAt = row.optLong(6), lastAt = row.optLong(7),
                )
            }
            return days
        }

        const val CSV_HEADER =
            "period,date,scope,name,inbound_bytes,outbound_bytes,total_bytes,peak_inbound_bytes_per_s," +
                "peak_inbound_at,peak_outbound_bytes_per_s,peak_outbound_at,average_inbound_bytes_per_s," +
                "average_outbound_bytes_per_s,requests"

        /**
         * One row per day and per month for the whole server, then one per day and per month for
         * each site. Peaks and averages exist only for the whole server; requests only for sites.
         */
        fun buildCsv(
            days: Map<String, DayRecord>,
            sites: Map<String, Map<String, SiteDay>>,
            names: Map<String, String>,
            zone: ZoneId,
        ): String = buildString {
            appendLine(CSV_HEADER)
            fun time(ms: Long) = if (ms > 0) Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().withNano(0).toString() else ""
            fun server(period: String, stats: PeriodStats) {
                val u = stats.usage
                appendLine(
                    listOf(
                        period, stats.period, "server", "", u.rx, u.tx, u.total,
                        stats.peakRx, time(stats.peakRxAt), stats.peakTx, time(stats.peakTxAt),
                        stats.avgRx, stats.avgTx, "",
                    ).joinToString(","),
                )
            }
            val sorted = days.toSortedMap()
            for ((day, record) in sorted) server("day", PeriodStats.of(day, listOf(record)))
            for ((month, entries) in sorted.entries.groupBy { it.key.take(7) }) {
                server("month", PeriodStats.of(month, entries.map { it.value }))
            }
            for ((slug, history) in sites.toSortedMap()) {
                val name = csv(names[slug] ?: slug)
                fun site(period: String, date: String, s: SiteDay) {
                    appendLine(listOf(period, date, "site:$slug", name, s.rx, s.tx, s.rx + s.tx, "", "", "", "", "", "", s.requests).joinToString(","))
                }
                val ordered = history.toSortedMap()
                for ((day, s) in ordered) site("day", day, s)
                for ((month, entries) in ordered.entries.groupBy { it.key.take(7) }) {
                    site("month", month, entries.fold(SiteDay()) { a, e -> a + e.value })
                }
            }
        }

        private fun csv(value: String): String =
            if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
