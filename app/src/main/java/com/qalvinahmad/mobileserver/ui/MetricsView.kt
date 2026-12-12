package com.qalvinahmad.mobileserver.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.qalvinahmad.mobileserver.core.Metrics
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import com.qalvinahmad.mobileserver.ui.theme.tabular
import java.util.Locale

@Composable
fun MetricsPanel(metrics: Metrics) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MetricCell(
                "CPU",
                "${metrics.cpuPercent.toInt()}%",
                "${metrics.cores} cores",
                Modifier.weight(1f),
            )
            Text(
                "Last 60 s",
                modifier = Modifier.align(Alignment.Top),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Sparkline(metrics.cpuHistory, Modifier.fillMaxWidth().height(56.dp))

        Spacer(Modifier.height(16.dp))
        Divider()
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            MetricCell(
                "Memory",
                bytes(metrics.memUsed),
                "of ${bytes(metrics.memTotal)}",
                Modifier.weight(1f),
                fraction = ratio(metrics.memUsed, metrics.memTotal),
            )
            MetricCell(
                "Storage",
                bytes(metrics.diskUsed),
                "of ${bytes(metrics.diskTotal)}",
                Modifier.weight(1f),
                fraction = ratio(metrics.diskUsed, metrics.diskTotal),
            )
        }

        Spacer(Modifier.height(16.dp))
        Divider()
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            MetricCell(
                "Download",
                rate(metrics.rxRate),
                "${bytes(metrics.rxTotal)} total",
                Modifier.weight(1f),
            )
            MetricCell(
                "Upload",
                rate(metrics.txRate),
                "${bytes(metrics.txTotal)} total",
                Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Up ${uptime(metrics.uptimeSeconds)} · " +
                if (metrics.processCount == 1) "1 process" else "${metrics.processCount} processes",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = TextSecondary,
        )
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    support: String,
    modifier: Modifier = Modifier,
    fraction: Float? = null,
) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleLarge.tabular(),
            color = TextPrimary,
            maxLines = 1,
        )
        Text(
            support,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = TextSecondary,
            maxLines = 1,
        )
        if (fraction != null) {
            Spacer(Modifier.height(8.dp))
            Meter(fraction)
        }
    }
}

/** Turns red only when the resource is nearly full. */
@Composable
private fun Meter(fraction: Float) {
    val track = SurfaceRaised
    val fill = if (fraction > 0.9f) Danger else Accent
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        drawRoundRect(fill, size = size.copy(width = size.width * fraction), cornerRadius = radius)
    }
}

@Composable
private fun Sparkline(values: List<Float>, modifier: Modifier = Modifier) {
    val grid = Line
    Canvas(modifier) {
        for (i in 0..2) {
            val y = size.height * i / 2
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        if (values.size < 2) return@Canvas
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = index * step
            val y = size.height - (value.coerceIn(0f, 100f) / 100f) * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val area = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, Brand.copy(alpha = 0.14f))
        drawPath(
            path = path,
            color = Brand,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun ratio(used: Long, total: Long): Float =
    if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f

private fun uptime(seconds: Long): String {
    if (seconds <= 0) return "0m"
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val minutes = (seconds % 3_600) / 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}

fun bytes(value: Long): String {
    if (value <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = value.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024
        i++
    }
    return if (i == 0) "${v.toLong()} ${units[i]}" else String.format(Locale.US, "%.1f %s", v, units[i])
}

fun rate(value: Long): String = "${bytes(value)}/s"
