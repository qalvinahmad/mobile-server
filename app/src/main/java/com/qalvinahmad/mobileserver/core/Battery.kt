package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

data class BatteryState(
    val known: Boolean = false,
    val percent: Int = 0,
    val plugged: Boolean = false,
    val full: Boolean = false,
    /** How long the battery lasts at the current use. Null until there is enough to go on. */
    val minutesLeft: Long? = null,
    val minutesToFull: Long? = null,
    /** Percent per hour, measured from the level dropping. */
    val drainPerHour: Float? = null,
)

/**
 * Estimates how long the battery lasts from how fast its level falls.
 *
 * The level moves in whole percents, so a reliable rate needs a few of them. Until then the
 * current the battery reports is used, when the phone reports a plausible one.
 */
class BatteryEstimator(
    private val minWindowMs: Long = 5 * 60_000L,
    private val minDrop: Int = 2,
    private val keepMs: Long = 3 * 3_600_000L,
) {
    private data class Point(val at: Long, val percent: Int)

    private val points = ArrayDeque<Point>()
    private var current: Double? = null
    private var lastPercent: Int? = null
    private var wasPlugged: Boolean? = null

    data class Estimate(val minutesLeft: Long?, val drainPerHour: Float?)

    /**
     * [currentUa] and [chargeUah] come from BatteryManager and are null when the phone does not
     * report them. Phones disagree on the sign of the current, so only its size counts.
     */
    fun update(now: Long, percent: Int, plugged: Boolean, currentUa: Long?, chargeUah: Long?): Estimate {
        if (plugged || wasPlugged != plugged) {
            points.clear()
            current = null
            lastPercent = null
        }
        wasPlugged = plugged
        if (plugged) return Estimate(null, null)

        // The first level seen may have been reached long before, so it does not start a span.
        if (lastPercent != null && percent != lastPercent) points.addLast(Point(now, percent))
        lastPercent = percent
        while (points.size > 2 && now - points.first().at > keepMs) points.removeFirst()

        val usable = currentUa?.let { abs(it) }?.takeIf { it in MIN_CURRENT_UA..MAX_CURRENT_UA }
        if (usable != null) current = current?.let { it * 0.8 + usable * 0.2 } ?: usable.toDouble()

        val first = points.firstOrNull()
        val last = points.lastOrNull()
        if (first != null && last != null) {
            val drop = first.percent - last.percent
            val span = last.at - first.at
            if (drop >= minDrop && span >= minWindowMs) {
                val perMs = drop.toDouble() / span
                val perHour = (perMs * 3_600_000).toFloat()
                return Estimate((percent / perMs / 60_000).toLong(), perHour)
            }
        }
        val amps = current
        if (amps != null && chargeUah != null && plausibleCharge(chargeUah, percent)) {
            return Estimate((chargeUah / amps * 60).toLong(), null)
        }
        return Estimate(null, null)
    }

    companion object {
        const val MIN_CURRENT_UA = 10_000L
        const val MAX_CURRENT_UA = 10_000_000L

        /**
         * The charge left has to fit a phone battery of 1 to 30 Ah at this level. Emulators and
         * some phones report a fixed or scaled value instead.
         */
        fun plausibleCharge(chargeUah: Long, percent: Int): Boolean {
            if (chargeUah <= 0 || percent <= 0) return false
            val capacity = chargeUah * 100 / percent
            return capacity in 1_000_000L..30_000_000L
        }
    }
}

class BatteryMonitor(private val ctx: Context) {
    private val estimator = BatteryEstimator()
    private val _state = MutableStateFlow(BatteryState())
    val state: StateFlow<BatteryState> = _state.asStateFlow()

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { sample() }
                delay(SAMPLE_MS)
            }
        }
    }

    private fun sample() {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        if (level < 0) return
        val percent = level * 100 / scale
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val manager = ctx.getSystemService(BatteryManager::class.java)
        val currentUa = manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Long.MIN_VALUE && it != 0L }
        val chargeUah = manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it != Long.MIN_VALUE && it > 0 }
        val estimate = estimator.update(SystemClock.elapsedRealtime(), percent, plugged, currentUa, chargeUah)
        val toFull = if (plugged) {
            manager?.computeChargeTimeRemaining()?.takeIf { it > 0 }?.let { it / 60_000 }
        } else {
            null
        }
        _state.value = BatteryState(
            known = true,
            percent = percent,
            plugged = plugged,
            full = status == BatteryManager.BATTERY_STATUS_FULL || (plugged && percent >= 100),
            minutesLeft = estimate.minutesLeft,
            minutesToFull = toFull,
            drainPerHour = estimate.drainPerHour,
        )
    }

    private companion object {
        const val SAMPLE_MS = 20_000L
    }
}
