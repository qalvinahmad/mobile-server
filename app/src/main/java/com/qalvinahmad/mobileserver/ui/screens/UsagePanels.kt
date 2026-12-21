package com.qalvinahmad.mobileserver.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalvinahmad.mobileserver.core.AppRelease
import com.qalvinahmad.mobileserver.core.BatteryState
import com.qalvinahmad.mobileserver.core.PeriodStats
import com.qalvinahmad.mobileserver.core.TrafficLimits
import com.qalvinahmad.mobileserver.core.TrafficMeter
import com.qalvinahmad.mobileserver.core.TrafficState
import com.qalvinahmad.mobileserver.core.TrafficWindow
import com.qalvinahmad.mobileserver.core.Usage
import com.qalvinahmad.mobileserver.ui.AppTextButton
import com.qalvinahmad.mobileserver.ui.BlurScrollColumn
import com.qalvinahmad.mobileserver.ui.Divider
import com.qalvinahmad.mobileserver.ui.Panel
import com.qalvinahmad.mobileserver.ui.alignLabelStart
import com.qalvinahmad.mobileserver.ui.bytes
import com.qalvinahmad.mobileserver.ui.rate
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Overlay
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import com.qalvinahmad.mobileserver.ui.theme.Warning
import com.qalvinahmad.mobileserver.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun UpdateBanner(release: AppRelease, onOpen: () -> Unit) {
    Panel(onClick = onOpen) {
        Text("Mobile Server ${release.version} is available", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(2.dp))
        Text("Tap to install it from Settings.", style = MaterialTheme.typography.bodyMedium, color = Accent)
    }
}

@Composable
fun BatteryPanel(battery: BatteryState) {
    if (!battery.known) return
    Panel {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Battery", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Spacer(Modifier.height(2.dp))
                Text(
                    batteryHeadline(battery),
                    style = MaterialTheme.typography.titleLarge.tabular(),
                    color = if (!battery.plugged && battery.percent <= 20) Danger else TextPrimary,
                    maxLines = 1,
                )
            }
            Text(
                "${battery.percent}%",
                style = MaterialTheme.typography.titleLarge.tabular(),
                color = TextSecondary,
            )
        }
        Text(
            batteryDetail(battery),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = TextSecondary,
        )
    }
}

internal fun batteryHeadline(battery: BatteryState): String = when {
    battery.full -> "Full, on power"
    battery.plugged -> battery.minutesToFull?.let { "Full in ${minutes(it)}" } ?: "Charging"
    else -> battery.minutesLeft?.let { "About ${minutes(it)} left" } ?: "Estimating…"
}

internal fun batteryDetail(battery: BatteryState): String = when {
    battery.plugged -> "The server can run as long as it stays plugged in."
    battery.drainPerHour != null ->
        String.format(Locale.US, "Dropping %.1f%% per hour at the current load.", battery.drainPerHour)
    battery.minutesLeft != null -> "From the current the battery reports. Gets more precise as the level drops."
    else -> "Needs the level to drop by 2% first."
}

internal fun minutes(total: Long): String {
    val hours = total / 60
    val mins = total % 60
    return when {
        hours >= 48 -> "${hours / 24} days"
        hours > 0 -> "$hours h $mins min"
        else -> "$mins min"
    }
}

@Composable
fun TrafficPanel(traffic: TrafficState, meter: TrafficMeter) {
    var history by rememberSaveable { mutableStateOf(false) }
    var editLimits by rememberSaveable { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            exportMessage = withContext(Dispatchers.IO) {
                runCatching {
                    val csv = meter.exportCsv()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) }
                        ?: error("Could not open the file.")
                    "Exported ${csv.lineSequence().count { it.isNotBlank() } - 1} rows."
                }.getOrElse { "Export failed: ${it.message}" }
            }
        }
    }
    Panel {
        if (!traffic.supported) {
            Text("This phone does not report traffic per app.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            return@Panel
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            UsageCell("Today", traffic.today.usage, Modifier.weight(1f))
            UsageCell("This month", traffic.month.usage, Modifier.weight(1f))
            UsageCell("All time", traffic.allTime.usage, Modifier.weight(1f))
        }
        if (traffic.allTime.period.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Counted since ${longDay(traffic.allTime.period)}.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }

        Spacer(Modifier.height(14.dp))
        Divider()
        Spacer(Modifier.height(10.dp))
        TableHead("Bandwidth")
        for (window in TrafficWindow.values()) {
            val usage = traffic.window(window)
            val limit = traffic.limits.of(window)
            val over = window in traffic.over
            val label = when (window) {
                TrafficWindow.SECOND -> "Last second"
                TrafficWindow.MINUTE -> "Last minute"
                TrafficWindow.HOUR -> "Last hour"
            }
            TableRow(
                label,
                bytes(usage.rx),
                bytes(usage.tx),
                note = if (limit > 0) "${bytes(usage.total)} of ${bytes(limit)} limit" else null,
                alert = over,
            )
        }
        TableRow("Peak today", rate(traffic.today.peakRx), rate(traffic.today.peakTx), note = peakNote(traffic.today, today = true))
        TableRow("Average today", rate(traffic.today.avgRx), rate(traffic.today.avgTx))
        TableRow("Peak this month", rate(traffic.month.peakRx), rate(traffic.month.peakTx), note = peakNote(traffic.month, today = false))
        TableRow("Average this month", rate(traffic.month.avgRx), rate(traffic.month.avgTx))
        if (traffic.over.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Over the limit ${traffic.over.joinToString(" and ") { it.label }}.",
                style = MaterialTheme.typography.labelSmall,
                color = Warning,
            )
        }

        if (traffic.projects.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(10.dp))
            TableHead("Per project")
            for (project in traffic.projects) {
                if (project.measured) {
                    TableRow(
                        project.name,
                        bytes(project.month.rx),
                        bytes(project.month.tx),
                        note = "This month, ${project.month.requests} requests · today ${bytes(project.today.usage.total)}",
                    )
                } else {
                    TableRow(project.name, "–", "–", note = "Not measured: it does not go through the web server.")
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            "Inbound is what the server receives, outbound what it sends. Counts Mobile Server and the programs in Debian; other apps are not counted.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
        exportMessage?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.labelSmall, color = if (it.startsWith("Export failed")) Danger else TextSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppTextButton(modifier = Modifier.alignLabelStart(), onClick = { history = true }) {
                Text("History", color = Accent)
            }
            AppTextButton(onClick = { export.launch("mobile-server-traffic-${LocalDate.now()}.csv") }) {
                Text("Export CSV", color = Accent)
            }
            AppTextButton(onClick = { editLimits = true }) {
                Text(if (traffic.limits.any) "Limits" else "Set limits", color = Accent)
            }
        }
    }
    if (history) TrafficHistoryDialog(traffic) { history = false }
    if (editLimits) {
        TrafficLimitsDialog(traffic.limits, onDismiss = { editLimits = false }) {
            meter.setLimits(it)
            editLimits = false
        }
    }
}

private fun peakNote(stats: PeriodStats, today: Boolean): String? {
    val pattern = if (today) "HH:mm" else "d MMM HH:mm"
    fun at(ms: Long) = if (ms > 0) {
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Locale.US))
    } else null
    val inbound = at(stats.peakRxAt)?.let { "in at $it" }
    val outbound = at(stats.peakTxAt)?.let { "out at $it" }
    return listOfNotNull(inbound, outbound).joinToString(", ").ifEmpty { null }
}

@Composable
private fun TableHead(title: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Text(title, Modifier.weight(1.4f), style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        Text("In", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = TextSecondary, textAlign = TextAlign.End)
        Text("Out", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = TextSecondary, textAlign = TextAlign.End)
    }
}

@Composable
private fun TableRow(label: String, inbound: String, outbound: String, note: String? = null, alert: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1)
            for (value in listOf(inbound, outbound)) {
                Text(
                    value,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = if (alert) Danger else TextPrimary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                )
            }
        }
        if (note != null) {
            Text(note, style = MaterialTheme.typography.labelSmall.tabular(), color = if (alert) Danger else TextSecondary)
        }
    }
}

@Composable
private fun UsageCell(label: String, usage: Usage, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Spacer(Modifier.height(2.dp))
        Text(bytes(usage.total), style = MaterialTheme.typography.titleMedium.tabular(), color = TextPrimary, maxLines = 1)
        Text("In ${bytes(usage.rx)}", style = MaterialTheme.typography.labelSmall.tabular(), color = TextSecondary, maxLines = 1)
        Text("Out ${bytes(usage.tx)}", style = MaterialTheme.typography.labelSmall.tabular(), color = TextSecondary, maxLines = 1)
    }
}

@Composable
private fun TrafficHistoryDialog(traffic: TrafficState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Traffic history") },
        text = {
            BlurScrollColumn(modifier = Modifier.heightIn(max = 460.dp), background = Overlay, edge = 28.dp) {
                HistoryTable("Months", traffic.months) { monthLabel(it) }
                Spacer(Modifier.height(16.dp))
                HistoryTable("Days", traffic.days) { dayLabel(it) }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) { Text("Close", color = Accent) }
        },
        containerColor = Overlay,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
    )
}

@Composable
private fun HistoryTable(title: String, rows: List<PeriodStats>, label: (String) -> String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
    Spacer(Modifier.height(6.dp))
    if (rows.isEmpty()) {
        Text("Nothing counted yet.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("", Modifier.weight(1.3f))
        for (head in listOf("In", "Out", "Total")) {
            Text(head, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = TextSecondary, textAlign = TextAlign.End)
        }
    }
    for (row in rows) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Row {
                Text(label(row.period), Modifier.weight(1.3f), style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1)
                for ((value, strong) in listOf(row.usage.rx to false, row.usage.tx to false, row.usage.total to true)) {
                    Text(
                        bytes(value),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = if (strong) TextPrimary else TextSecondary,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
            Text(
                "Peak ${rate(row.peakRx)} in, ${rate(row.peakTx)} out · average ${rate(row.avgRx)} in, ${rate(row.avgTx)} out",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = TextSecondary,
            )
        }
    }
}

private fun dayLabel(key: String): String = runCatching {
    val date = LocalDate.parse(key)
    when (date) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.US))
    }
}.getOrDefault(key)

private fun longDay(key: String): String = runCatching {
    LocalDate.parse(key).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.US))
}.getOrDefault(key)

private fun monthLabel(key: String): String = runCatching {
    YearMonth.parse(key).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
}.getOrDefault(key)

@Composable
private fun TrafficLimitsDialog(current: TrafficLimits, onDismiss: () -> Unit, onSave: (TrafficLimits) -> Unit) {
    var second by remember { mutableStateOf(megabytes(current.second)) }
    var minute by remember { mutableStateOf(megabytes(current.minute)) }
    var hour by remember { mutableStateOf(megabytes(current.hour)) }
    val parsed = listOf(second, minute, hour).map { parseMegabytes(it) }
    val valid = parsed.all { it != null }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Traffic limits") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "In MB, received and sent together. Leave a field empty for no limit. You get a Telegram " +
                        "alert and a notification when a limit is passed. Android does not let an app slow its own " +
                        "traffic down, so nothing is blocked.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Field(second, { second = it }, "Per second (MB)", "Off")
                Text(
                    "Counts when every second for ${TrafficMeter.SUSTAINED_SECONDS} s in a row is above it.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
                Field(minute, { minute = it }, "Per minute (MB)", "Off")
                Field(hour, { hour = it }, "Per hour (MB)", "Off")
                if (!valid) {
                    Text("Use numbers such as 5 or 0.5.", style = MaterialTheme.typography.labelSmall, color = Danger)
                }
            }
        },
        confirmButton = {
            AppTextButton(enabled = valid, onClick = {
                onSave(TrafficLimits(parsed[0] ?: 0, parsed[1] ?: 0, parsed[2] ?: 0))
            }) { Text("Save", color = Accent) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        },
        containerColor = Overlay,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
    )
}

private const val MB = 1024L * 1024L

internal fun megabytes(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes % MB == 0L -> (bytes / MB).toString()
    else -> String.format(Locale.US, "%.2f", bytes / MB.toDouble()).trimEnd('0').trimEnd('.')
}

/** Empty means no limit, returned as 0. Null means the text is not a number. */
internal fun parseMegabytes(text: String): Long? {
    val value = text.trim().replace(',', '.')
    if (value.isEmpty()) return 0
    val number = value.toDoubleOrNull() ?: return null
    if (number < 0 || number.isNaN() || number > 1_000_000) return null
    return (number * MB).toLong()
}
