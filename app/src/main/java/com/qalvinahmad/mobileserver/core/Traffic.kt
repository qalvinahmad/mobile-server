package com.qalvinahmad.mobileserver.core

import java.time.Instant
import java.time.ZoneId
import java.util.TreeMap

/** [rx] is inbound, [tx] is outbound. */
data class Usage(val rx: Long = 0, val tx: Long = 0) {
    val total: Long get() = rx + tx
    operator fun plus(other: Usage) = Usage(rx + other.rx, tx + other.tx)
}

/**
 * One day of server traffic. Peaks are the busiest second, in bytes per second. [firstAt] and
 * [lastAt] bound the time the day was measured over, for the average.
 */
data class DayRecord(
    val rx: Long = 0,
    val tx: Long = 0,
    val peakRx: Long = 0,
    val peakTx: Long = 0,
    val peakRxAt: Long = 0,
    val peakTxAt: Long = 0,
    val firstAt: Long = 0,
    val lastAt: Long = 0,
) {
    val usage: Usage get() = Usage(rx, tx)
    val seconds: Long get() = if (firstAt == 0L) 0 else ((lastAt - firstAt) / 1000 + 1).coerceAtLeast(1)
}

/** A day, a month or all time. Averages are bytes per second over the time measured. */
data class PeriodStats(
    val period: String,
    val usage: Usage = Usage(),
    val peakRx: Long = 0,
    val peakTx: Long = 0,
    val peakRxAt: Long = 0,
    val peakTxAt: Long = 0,
    val seconds: Long = 0,
) {
    val avgRx: Long get() = if (seconds > 0) usage.rx / seconds else 0
    val avgTx: Long get() = if (seconds > 0) usage.tx / seconds else 0

    companion object {
        fun of(period: String, records: Collection<DayRecord>): PeriodStats {
            val rxPeak = records.maxByOrNull { it.peakRx }
            val txPeak = records.maxByOrNull { it.peakTx }
            return PeriodStats(
                period = period,
                usage = records.fold(Usage()) { acc, day -> acc + day.usage },
                peakRx = rxPeak?.peakRx ?: 0,
                peakTx = txPeak?.peakTx ?: 0,
                peakRxAt = rxPeak?.peakRxAt ?: 0,
                peakTxAt = txPeak?.peakTxAt ?: 0,
                seconds = records.sumOf { it.seconds },
            )
        }
    }
}

enum class TrafficWindow(val label: String, val seconds: Int) {
    SECOND("per second", 1),
    MINUTE("per minute", 60),
    HOUR("per hour", 3600),
}

/** Bytes, inbound and outbound together. 0 means no limit. */
data class TrafficLimits(val second: Long = 0, val minute: Long = 0, val hour: Long = 0) {
    fun of(window: TrafficWindow): Long = when (window) {
        TrafficWindow.SECOND -> second
        TrafficWindow.MINUTE -> minute
        TrafficWindow.HOUR -> hour
    }

    val any: Boolean get() = second > 0 || minute > 0 || hour > 0
}

/**
 * Traffic per day, and the bytes of the last second, minute and hour. Not thread safe: one
 * sampler feeds it once a second.
 */
class TrafficLedger(private val zone: ZoneId = ZoneId.systemDefault()) {

    private val days = TreeMap<String, DayRecord>()
    private val rxSeconds = LongArray(WINDOW)
    private val txSeconds = LongArray(WINDOW)
    private var head = 0
    private var filled = 0

    fun dayOf(atMs: Long): String = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate().toString()

    /**
     * Adds traffic to the day it happened on. [live] is a measured second, which can set a
     * peak; traffic caught up after the app was closed cannot.
     */
    fun record(atMs: Long, rx: Long, tx: Long, live: Boolean) {
        val key = dayOf(atMs)
        val day = days[key] ?: DayRecord(firstAt = atMs)
        val inbound = rx.coerceAtLeast(0)
        val outbound = tx.coerceAtLeast(0)
        days[key] = day.copy(
            rx = day.rx + inbound,
            tx = day.tx + outbound,
            peakRx = if (live && inbound > day.peakRx) inbound else day.peakRx,
            peakRxAt = if (live && inbound > day.peakRx) atMs else day.peakRxAt,
            peakTx = if (live && outbound > day.peakTx) outbound else day.peakTx,
            peakTxAt = if (live && outbound > day.peakTx) atMs else day.peakTxAt,
            firstAt = if (day.firstAt == 0L) atMs else minOf(day.firstAt, atMs),
            lastAt = maxOf(day.lastAt, atMs),
        )
        while (days.size > KEEP_DAYS) days.pollFirstEntry()
    }

    /** One second of traffic, for the rolling windows. */
    fun pushSecond(rx: Long, tx: Long) {
        rxSeconds[head] = rx.coerceAtLeast(0)
        txSeconds[head] = tx.coerceAtLeast(0)
        head = (head + 1) % WINDOW
        if (filled < WINDOW) filled++
    }

    /** Inbound and outbound over the last [count] seconds that were pushed. */
    fun last(count: Int): Usage {
        var rx = 0L
        var tx = 0L
        for (i in 1..minOf(count, filled)) {
            val index = (head - i + WINDOW) % WINDOW
            rx += rxSeconds[index]
            tx += txSeconds[index]
        }
        return Usage(rx, tx)
    }

    fun window(window: TrafficWindow): Usage = last(window.seconds)

    /** True when each of the last [count] seconds went over [limit], inbound and outbound together. */
    fun sustainedOver(limit: Long, count: Int): Boolean {
        if (limit <= 0 || filled < count) return false
        for (i in 1..count) {
            val index = (head - i + WINDOW) % WINDOW
            if (rxSeconds[index] + txSeconds[index] <= limit) return false
        }
        return true
    }

    fun day(key: String): PeriodStats = PeriodStats.of(key, listOfNotNull(days[key]))

    fun month(key: String): PeriodStats = PeriodStats.of(key, days.subMap("$key-00", "$key-99").values)

    fun allTime(): PeriodStats = PeriodStats.of(days.firstKey() ?: "", days.values)

    /** Newest first. */
    fun recentDays(count: Int): List<PeriodStats> =
        days.descendingMap().entries.take(count).map { PeriodStats.of(it.key, listOf(it.value)) }

    /** Newest first. */
    fun recentMonths(count: Int): List<PeriodStats> =
        days.entries.groupBy { it.key.take(7) }
            .map { (month, entries) -> PeriodStats.of(month, entries.map { it.value }) }
            .sortedByDescending { it.period }
            .take(count)

    fun snapshot(): Map<String, DayRecord> = HashMap(days)

    fun restore(values: Map<String, DayRecord>) {
        days.clear()
        days.putAll(values)
    }

    private fun TreeMap<String, DayRecord>.firstKey(): String? = if (isEmpty()) null else firstEntry()?.key

    companion object {
        const val WINDOW = 3600
        const val KEEP_DAYS = 400

        /**
         * Traffic the counters gained while the app was not sampling. Android's per-app counters
         * start at zero on every boot, so on a new boot everything counted so far is new.
         */
        fun missed(saved: Long, current: Long, sameBoot: Boolean): Long = when {
            current < 0 -> 0
            !sameBoot -> current
            current >= saved -> current - saved
            else -> current
        }
    }
}

/** HTTP traffic of one site on one day, from the web server's access log. */
data class SiteDay(val rx: Long = 0, val tx: Long = 0, val requests: Long = 0) {
    val usage: Usage get() = Usage(rx, tx)
    operator fun plus(other: SiteDay) = SiteDay(rx + other.rx, tx + other.tx, requests + other.requests)
}

data class ProjectTraffic(
    val slug: String,
    val name: String,
    /** False for projects that do not go through the web server, which cannot be measured. */
    val measured: Boolean,
    val today: SiteDay = SiteDay(),
    val month: SiteDay = SiteDay(),
)

/**
 * Reads the access logs the web server writes per site. Both nginx and Caddy write one line per
 * request; this keeps only the request and response sizes.
 */
object AccessLog {
    /** The app's own health checks send this, and are not counted. */
    const val HEALTH_AGENT = "MobileServer-health"

    /**
     * nginx lines are `<request_length> <bytes_sent> "<user agent>"`. Caddy lines are JSON with
     * `bytes_read` and `size`. Health checks and anything else are skipped.
     */
    fun parse(text: String): SiteDay {
        var rx = 0L
        var tx = 0L
        var requests = 0L
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.contains(HEALTH_AGENT)) continue
            if (trimmed.startsWith("{")) {
                val read = CADDY_READ.find(trimmed)?.groupValues?.get(1)?.toLongOrNull() ?: continue
                val size = CADDY_SIZE.find(trimmed)?.groupValues?.get(1)?.toLongOrNull() ?: continue
                rx += read
                tx += size
            } else {
                val parts = trimmed.split(' ', limit = 3)
                if (parts.size < 2) continue
                rx += parts[0].toLongOrNull() ?: continue
                tx += parts[1].toLongOrNull() ?: continue
            }
            requests++
        }
        return SiteDay(rx, tx, requests)
    }

    private val CADDY_READ = Regex("\"bytes_read\":(\\d+)")
    private val CADDY_SIZE = Regex("\"size\":(\\d+)")
}
