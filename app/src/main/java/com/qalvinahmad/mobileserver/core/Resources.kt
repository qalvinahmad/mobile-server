package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How hard the phone is pushed. Each level adds to the one before. */
enum class Pressure(val label: String) {
    /** Nothing to do. */
    NORMAL("Normal"),

    /** Heavy services run at a lower CPU priority. */
    HIGH("High"),

    /** Heavy services are paused until the phone recovers. */
    CRITICAL("Critical"),
}

/** One look at the phone. Null temperature means the phone does not report it. */
data class DeviceReading(
    val temperature: Float? = null,
    /** PowerManager.THERMAL_STATUS_*, 0 when unknown. */
    val thermal: Int = 0,
    val battery: Int = 100,
    val charging: Boolean = true,
    /** Average over the last minute. */
    val cpu: Float = 0f,
    val memoryPercent: Int = 0,
)

data class Assessment(val pressure: Pressure, val reasons: List<String>)

/**
 * Turns a reading into a pressure level. Every limit has a lower one to come back under, so a
 * phone sitting right at a limit does not switch back and forth.
 */
object ResourcePolicy {
    const val HOT = 45f
    const val WARM = 41f
    const val COOL_MARGIN = 3f

    fun assess(reading: DeviceReading, previous: Pressure): Assessment {
        val critical = mutableListOf<String>()
        val high = mutableListOf<String>()
        val wasCritical = previous == Pressure.CRITICAL
        val wasHigh = previous >= Pressure.HIGH

        reading.temperature?.let { t ->
            val label = "Battery at %.0f °C".format(java.util.Locale.US, t)
            when {
                t >= HOT - if (wasCritical) COOL_MARGIN else 0f -> critical += label
                t >= WARM - if (wasHigh) COOL_MARGIN else 0f -> high += label
            }
        }
        when {
            reading.thermal >= PowerManager.THERMAL_STATUS_SEVERE -> critical += "Android reports the phone is overheating"
            reading.thermal >= PowerManager.THERMAL_STATUS_MODERATE -> high += "Android reports the phone is warm"
        }
        if (!reading.charging) {
            val margin = if (wasHigh) 5 else 0
            when {
                reading.battery <= 10 + (if (wasCritical) 5 else 0) -> critical += "Battery at ${reading.battery}%, not charging"
                reading.battery <= 20 + margin -> high += "Battery at ${reading.battery}%, not charging"
            }
        }
        when {
            reading.memoryPercent >= 95 - (if (wasCritical) 3 else 0) -> critical += "Memory ${reading.memoryPercent}% used"
            reading.memoryPercent >= 90 - (if (wasHigh) 3 else 0) -> high += "Memory ${reading.memoryPercent}% used"
        }
        if (reading.cpu >= 90f - (if (wasHigh) 10f else 0f)) high += "CPU at ${reading.cpu.toInt()}% for a minute"

        return when {
            critical.isNotEmpty() -> Assessment(Pressure.CRITICAL, critical + high)
            high.isNotEmpty() -> Assessment(Pressure.HIGH, high)
            else -> Assessment(Pressure.NORMAL, emptyList())
        }
    }
}

/**
 * Pressure only rises after it held for [raiseAfterMs] and only falls after the lower level held
 * for [settleAfterMs], so a short spike does not pause anything and services do not flap.
 */
class PressureFilter(private val raiseAfterMs: Long = 30_000, private val settleAfterMs: Long = 180_000) {
    var level: Pressure = Pressure.NORMAL
        private set
    private var candidate: Pressure = Pressure.NORMAL
    private var since = 0L

    fun step(seen: Pressure, now: Long): Pressure {
        if (seen == level) {
            candidate = level
            return level
        }
        if (seen != candidate) {
            candidate = seen
            since = now
        }
        val wait = if (seen > level) raiseAfterMs else settleAfterMs
        if (now - since >= wait) level = seen
        return level
    }
}

data class ResourceState(
    val enabled: Boolean = true,
    val reading: DeviceReading = DeviceReading(),
    val pressure: Pressure = Pressure.NORMAL,
    val reasons: List<String> = emptyList(),
    /** Service ids that may be slowed down and paused. */
    val heavy: Set<String> = emptySet(),
    /** Service ids paused by this, with their labels. */
    val paused: Map<String, String> = emptyMap(),
    val pausedAt: Long = 0,
)

/** What the governor needs from the server. */
interface ResourceHost {
    fun running(): Boolean

    /** Running services: id to label. */
    fun runningServices(): Map<String, String>
    fun pids(id: String): List<Int>
    fun pause(id: String)
    fun resume(id: String)
    fun changed(pressure: Pressure, previous: Pressure, reasons: List<String>, paused: Collection<String>, resumed: Collection<String>)
}

/**
 * Watches temperature, battery, memory and CPU, and makes room when the phone is under
 * pressure: first heavy services get a lower CPU priority, then they are paused, and they come
 * back by themselves once the phone has recovered. Important services are never touched.
 */
class ResourceGovernor(
    private val ctx: Context,
    private val settings: Settings,
    private val metrics: MetricsSampler,
    private val host: ResourceHost,
) {
    private val filter = PressureFilter()
    private val _state = MutableStateFlow(ResourceState(enabled = settings.resourceManagement, heavy = settings.heavyServices))
    val state: StateFlow<ResourceState> = _state.asStateFlow()
    private var niced = emptySet<Int>()

    fun setEnabled(value: Boolean) {
        settings.resourceManagement = value
        _state.update { it.copy(enabled = value) }
        if (!value) release()
    }

    fun setHeavy(id: String, heavy: Boolean) {
        val next = if (heavy) _state.value.heavy + id else _state.value.heavy - id
        settings.heavyServices = next
        _state.update { it.copy(heavy = next) }
    }

    /** The user started a paused service by hand: leave it running. */
    fun forget(id: String) {
        _state.update { it.copy(paused = it.paused - id) }
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { tick() }
                delay(TICK_MS)
            }
        }
    }

    fun read(): DeviceReading {
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) ?: scale
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val m = metrics.state.value
        val recent = m.cpuHistory.takeLast(60)
        return DeviceReading(
            temperature = if (tenths == Int.MIN_VALUE || tenths <= 0) null else tenths / 10f,
            thermal = runCatching { ctx.getSystemService(PowerManager::class.java).currentThermalStatus }.getOrDefault(0),
            battery = level * 100 / scale,
            charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            cpu = if (recent.isEmpty()) 0f else recent.average().toFloat(),
            memoryPercent = if (m.memTotal > 0) (m.memUsed * 100 / m.memTotal).toInt() else 0,
        )
    }

    private fun tick() {
        val reading = read()
        val previous = filter.level
        val seen = ResourcePolicy.assess(reading, previous)
        val level = filter.step(seen.pressure, SystemClock.elapsedRealtime())
        val enabled = _state.value.enabled
        _state.update { it.copy(reading = reading, pressure = level, reasons = if (level == Pressure.NORMAL) emptyList() else seen.reasons) }
        if (!enabled || !host.running()) {
            if (_state.value.paused.isNotEmpty() && !host.running()) _state.update { it.copy(paused = emptyMap()) }
            return
        }
        val heavy = _state.value.heavy
        val running = host.runningServices().filterKeys { id -> heavy.any { matches(it, id) } }

        // Lower priority while under any pressure; renice runs again each tick for new children.
        if (level >= Pressure.HIGH) nice(running.keys) else if (niced.isNotEmpty()) release()

        val paused = mutableListOf<String>()
        val resumed = mutableListOf<String>()
        if (level == Pressure.CRITICAL) {
            for ((id, label) in running) {
                host.pause(id)
                _state.update { it.copy(paused = it.paused + (id to label), pausedAt = System.currentTimeMillis()) }
                paused += label
            }
        } else if (_state.value.paused.isNotEmpty() && level == Pressure.NORMAL) {
            for ((id, label) in _state.value.paused) {
                host.resume(id)
                resumed += label
            }
            _state.update { it.copy(paused = emptyMap(), pausedAt = 0) }
        }
        if (level != previous || paused.isNotEmpty() || resumed.isNotEmpty()) {
            host.changed(level, previous, seen.reasons, paused, resumed)
        }
    }

    private fun nice(ids: Collection<String>) {
        val pids = Proc.trees(ids.flatMap { host.pids(it) })
        val fresh = pids - niced
        if (fresh.isNotEmpty()) renice(LOW_PRIORITY, fresh)
        niced = pids
    }

    private fun release() {
        if (niced.isNotEmpty()) renice(0, niced)
        niced = emptySet()
    }

    private fun renice(value: Int, pids: Collection<Int>) {
        // An app may only raise the nice value of its own processes; going back to 0 can fail,
        // in which case the process keeps the lower priority until it restarts.
        for (chunk in pids.chunked(50)) {
            runCatching {
                ProcessBuilder(listOf("/system/bin/renice", "-n", value.toString(), "-p") + chunk.map { it.toString() })
                    .redirectErrorStream(true).start().apply { inputStream.readBytes(); waitFor() }
            }
        }
    }

    companion object {
        private const val TICK_MS = 15_000L
        private const val LOW_PRIORITY = 10

        /** Services that may be slowed down and paused unless the user says otherwise. */
        val DEFAULT_HEAVY = setOf("cron", "supervisord", "jev", "container:*")

        /** `container:*` covers every container. */
        fun matches(rule: String, id: String): Boolean =
            if (rule.endsWith(":*")) id.startsWith(rule.dropLast(1)) else rule == id
    }
}
