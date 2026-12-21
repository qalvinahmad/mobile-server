package com.qalvinahmad.mobileserver.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qalvinahmad.mobileserver.core.AlertMonitor
import com.qalvinahmad.mobileserver.core.Outage
import com.qalvinahmad.mobileserver.core.Pressure
import com.qalvinahmad.mobileserver.core.ResourceGovernor
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.UptimeDay
import com.qalvinahmad.mobileserver.core.UptimeGroup
import com.qalvinahmad.mobileserver.core.UptimeSummary
import com.qalvinahmad.mobileserver.core.availability
import com.qalvinahmad.mobileserver.core.averageLatency
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurLazyColumn
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.EmptyHint
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.AccentInk
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.Success
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import com.qalvinahmad.mobileserver.ui.theme.Warning
import com.qalvinahmad.mobileserver.ui.theme.tabular
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A title, a line of help and a switch: the settings row used all over. */
@Composable
internal fun ToggleRow(title: String, detail: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentInk,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceRaised,
            ),
        )
    }
}

@Composable
internal fun Badge(text: String, color: Color) {
    Text(
        text,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

@Composable
private fun pressureColor(p: Pressure) = when (p) {
    Pressure.NORMAL -> Success
    Pressure.HIGH -> Warning
    Pressure.CRITICAL -> Danger
}

// ---- Resources (Home) ----

@Composable
fun ResourcesPanel(state: ServerState, controller: ServerController) {
    val r by controller.resources.state.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Resources", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text(
                    when (r.pressure) {
                        Pressure.NORMAL -> "Running normally"
                        Pressure.HIGH -> "Heavy services slowed down"
                        Pressure.CRITICAL -> if (r.paused.isEmpty()) "Under critical pressure" else "Heavy services paused"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                )
            }
            Badge(r.pressure.label, pressureColor(r.pressure))
        }
        Spacer(Modifier.height(10.dp))
        val reading = r.reading
        val cells = listOf(
            "Temperature" to (reading.temperature?.let { "%.1f °C".format(Locale.US, it) } ?: "–"),
            "Thermal" to thermalLabel(reading.thermal),
            "CPU, 1 min" to "${reading.cpu.toInt()}%",
            "Memory" to "${reading.memoryPercent}%",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value) in cells) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
                    Text(value, style = MaterialTheme.typography.titleSmall.tabular(), color = TextPrimary, maxLines = 1)
                }
            }
        }
        if (r.reasons.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(r.reasons.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = pressureColor(r.pressure))
        }
        if (r.paused.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Paused: ${r.paused.values.joinToString(", ")}. They start again after the phone has been fine for 3 minutes.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Divider()
        Spacer(Modifier.height(10.dp))
        ToggleRow(
            "Smart resource management",
            "When the phone gets hot, the battery runs low or memory fills up, heavy services first run at a lower priority, then pause. Web server, databases, sites and the tunnel are never touched.",
            r.enabled,
        ) { controller.resources.setEnabled(it) }
        AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { choosing = true }) {
            Text("Heavy services (${r.heavy.size})", color = Accent)
        }
    }
    if (choosing) {
        val options = buildList {
            for (s in state.services) if (!s.id.startsWith("container:")) add(s.id to s.label)
            add("container:*" to "All containers")
        }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Heavy services") },
            text = {
                BlurScrollColumn(modifier = Modifier.heightIn(max = 420.dp), background = Overlay, edge = 24.dp) {
                    Text(
                        "These may run slower and pause under pressure. Keep anything visitors need off this list.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    for ((id, label) in options) {
                        val on = r.heavy.any { ResourceGovernor.matches(it, id) } || id in r.heavy
                        Row(
                            Modifier.fillMaxWidth().clickable { controller.resources.setHeavy(id, !on) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = on,
                                onCheckedChange = { controller.resources.setHeavy(id, it) },
                                colors = CheckboxDefaults.colors(checkedColor = Accent, checkmarkColor = AccentInk),
                            )
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        }
                    }
                }
            },
            confirmButton = { AppTextButton(onClick = { choosing = false }) { Text("Done", color = Accent) } },
            containerColor = Overlay,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
        )
    }
}

private fun thermalLabel(status: Int) = when (status) {
    0 -> "Normal"
    1 -> "Light"
    2 -> "Moderate"
    3 -> "Severe"
    4 -> "Critical"
    else -> "Shutdown"
}

// ---- Uptime (Services) ----

@Composable
fun UptimeSection(controller: ServerController) {
    val list by controller.uptime.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    BlurLazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (list.isEmpty()) {
            item(key = "empty") { Panel { EmptyHint("Nothing measured yet. Uptime is counted while the server runs.") } }
        }
        item(key = "about") {
            Text(
                "Last 30 days. Only time while the server runs counts, and a service you stopped is not down.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        for (group in UptimeGroup.values()) {
            val rows = list.filter { it.group == group }
            if (rows.isEmpty()) continue
            item(key = "g-${group.name}") {
                Panel {
                    Text(group.label, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    for ((i, row) in rows.withIndex()) {
                        if (i > 0) Divider()
                        UptimeRow(row) { open = row.id }
                    }
                }
            }
        }
    }
    list.firstOrNull { it.id == open }?.let { UptimeDialog(it) { open = null } }
}

@Composable
private fun UptimeRow(row: UptimeSummary, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(
                    when (row.up) {
                        true -> Success
                        false -> Danger
                        null -> TextSecondary.copy(alpha = 0.4f)
                    },
                ),
            )
            Spacer(Modifier.width(10.dp))
            Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1)
            Text(percent(row.availability), style = MaterialTheme.typography.titleSmall.tabular(), color = availabilityColor(row.availability))
        }
        Spacer(Modifier.height(6.dp))
        DayStrip(row.days.map { it.first to it.second }, 30)
        Spacer(Modifier.height(4.dp))
        Text(
            listOfNotNull(
                "down ${AlertMonitor.duration(row.total.downMs)}",
                "${row.total.restarts} restarts",
                row.averageLatency?.let { "${it} ms average" },
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = TextSecondary,
        )
    }
}

/** One bar per day, oldest left; grey where nothing was measured. */
@Composable
private fun DayStrip(days: List<Pair<String, UptimeDay>>, count: Int) {
    val byDay = days.toMap()
    val today = LocalDate.now()
    Row(Modifier.fillMaxWidth().height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in count - 1 downTo 0) {
            val day = byDay[today.minusDays(i.toLong()).toString()]
            val a = day?.availability
            Box(
                Modifier.weight(1f).fillMaxWidth().height(14.dp).clip(RoundedCornerShape(2.dp)).background(
                    when {
                        a == null -> TextSecondary.copy(alpha = 0.15f)
                        a >= 99.9 -> Success
                        a >= 99.0 -> Success.copy(alpha = 0.6f)
                        a >= 95.0 -> Warning
                        else -> Danger
                    },
                ),
            )
        }
    }
}

@Composable
private fun availabilityColor(a: Double?) = when {
    a == null -> TextSecondary
    a >= 99.0 -> Success
    a >= 95.0 -> Warning
    else -> Danger
}

private fun percent(a: Double?) = when {
    a == null -> "–"
    a >= 99.995 -> "100%"
    else -> "%.2f%%".format(Locale.US, a)
}

@Composable
private fun UptimeDialog(row: UptimeSummary, onDismiss: () -> Unit) {
    val now = System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.label) },
        text = {
            BlurScrollColumn(modifier = Modifier.heightIn(max = 480.dp), background = Overlay, edge = 28.dp) {
                Text("Availability per month", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                for ((month, d) in row.months.take(12)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(
                            runCatching { YearMonth.parse(month).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)) }.getOrDefault(month),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                        )
                        Text(
                            "${percent(d.availability)} · ${d.restarts} restarts" + (d.averageLatency?.let { " · $it ms" } ?: ""),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = availabilityColor(d.availability),
                            textAlign = TextAlign.End,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Response time, 30 days", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                    row.averageLatency?.let { "Average $it ms, slowest ${row.total.latencyMax} ms, ${row.total.latencyCount} checks." } ?: "Not measured.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                Text("Downtime history", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                if (row.outages.isEmpty()) Text("No downtime recorded.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                for (o in row.outages.take(50)) OutageRow(o, now)
            }
        },
        confirmButton = { AppTextButton(onClick = onDismiss) { Text("Close", color = Accent) } },
        containerColor = Overlay,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
    )
}

@Composable
private fun OutageRow(o: Outage, now: Long) {
    val format = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            Instant.ofEpochMilli(o.start).atZone(ZoneId.systemDefault()).format(format) +
                " · " + AlertMonitor.duration(o.lengthMs(now)) + if (o.end == null) ", still down" else "",
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = if (o.end == null) Danger else TextPrimary,
        )
        o.reason?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 2) }
    }
}

internal fun dateTime(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US))

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Mobile Server is locked", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text("The server keeps running.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(16.dp))
            AppTextButton(onClick = onUnlock) { Text("Unlock", color = Accent) }
        }
    }
}
