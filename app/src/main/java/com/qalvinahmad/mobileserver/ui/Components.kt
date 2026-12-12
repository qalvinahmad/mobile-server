package com.qalvinahmad.mobileserver.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.qalvinahmad.mobileserver.core.SvcStatus
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.CardShape
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.GeistMono
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.LocalPalette
import com.qalvinahmad.mobileserver.ui.theme.Motion
import com.qalvinahmad.mobileserver.ui.theme.Success
import com.qalvinahmad.mobileserver.ui.theme.Surface
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TerminalForeground
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary
import com.qalvinahmad.mobileserver.ui.theme.Warning
import kotlin.math.floor

fun statusLabel(status: SvcStatus): String = when (status) {
    SvcStatus.RUNNING -> "Running"
    SvcStatus.STARTING -> "Starting"
    SvcStatus.ERROR -> "Error"
    SvcStatus.STOPPED -> "Stopped"
}

@Composable
fun statusColor(status: SvcStatus): Color = when (status) {
    SvcStatus.RUNNING -> Success
    SvcStatus.STARTING -> Warning
    SvcStatus.ERROR -> Danger
    SvcStatus.STOPPED -> TextSecondary
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressScale(source) else Modifier)
            .clip(CardShape)
            .background(Surface)
            .border(1.dp, Line, CardShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(source, ripple(), role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(16.dp),
        content = content,
    )
}

/** Colour change marks a state change; only a starting service keeps moving. */
@Composable
fun StatusDot(status: SvcStatus, size: Dp = 8.dp) {
    val color by animateColorAsState(statusColor(status), tween(Motion.COLOR), label = "status")
    val pulse = if (status == SvcStatus.STARTING) {
        rememberInfiniteTransition(label = "starting").animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
            label = "starting",
        )
    } else {
        null
    }
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = pulse?.value ?: 1f }
            .clip(CircleShape)
            .background(color)
    )
}

/** Content that opens under a row. Closes faster than it opens. */
@Composable
fun Expandable(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(Motion.EXPAND, easing = Motion.EaseOut)) +
            fadeIn(tween(Motion.EXPAND, easing = Motion.EaseOut)),
        exit = shrinkVertically(tween(Motion.COLLAPSE, easing = Motion.EaseOut)) +
            fadeOut(tween(Motion.COLLAPSE, easing = Motion.EaseOut)),
    ) {
        Column(content = content)
    }
}

/**
 * Segmented control with a thumb that slides to the selected segment. Segments share the width
 * equally; when the labels do not fit, the row scrolls and keeps the selected one in view.
 */
@Composable
fun SegmentedRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    // The thumb is always the lighter of the two, so it reads as raised in both themes.
    val dark = LocalPalette.current.isDark
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val widestLabel = remember(labels, style, density) {
        with(density) { labels.maxOf { measurer.measure(it, style).size.width }.toDp() }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (dark) Surface else SurfaceRaised)
            .padding(4.dp),
    ) {
        val viewport = maxWidth
        val needed = widestLabel + 20.dp
        val segment = if (needed * labels.size <= viewport) {
            viewport / labels.size
        } else {
            // Always cut one segment in half at the edge, so it shows that the row scrolls.
            maxOf(needed, viewport / (floor(viewport / needed - 0.5f) + 0.5f))
        }
        val offset by animateDpAsState(
            segment * selected,
            tween(Motion.MOVE, easing = Motion.EaseOut),
            label = "segment",
        )
        LaunchedEffect(selected, segment, viewport) {
            // Centre the selected segment, so its neighbours stay reachable.
            val target = with(density) { (segment * selected - (viewport - segment) / 2).roundToPx() }
            scroll.animateScrollTo(target.coerceAtLeast(0), tween(Motion.MOVE, easing = Motion.EaseOut))
        }
        Box(Modifier.horizontalScroll(scroll)) {
            Box(
                Modifier
                    .offset { IntOffset(offset.roundToPx(), 0) }
                    .width(segment)
                    .height(48.dp)
                    .background(if (dark) SurfaceRaised else Surface, ControlShape)
                    .border(1.dp, Line, ControlShape),
            )
            Row(Modifier.selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    val color by animateColorAsState(
                        if (index == selected) TextPrimary else TextSecondary,
                        tween(Motion.COLOR),
                        label = "segment label",
                    )
                    Box(
                        modifier = Modifier
                            .width(segment)
                            .height(48.dp)
                            .clip(ControlShape)
                            .selectable(selected = index == selected, role = Role.Tab) { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = style, color = color, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun StatusPill(status: SvcStatus, label: String = statusLabel(status)) {
    val color = statusColor(status)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(status, 6.dp)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
fun SectionHeader(
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
        )
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) {
            AppTextButton(onClick = onAction, modifier = Modifier.offset(x = 10.dp)) {
                Text(action, style = MaterialTheme.typography.labelLarge, color = Accent)
            }
        }
    }
}

@Composable
fun LogText(
    lines: List<String>,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val shown = if (lines.size > maxLines) lines.takeLast(maxLines) else lines
    Text(
        text = if (shown.isEmpty()) "No output yet." else shown.joinToString("\n"),
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = GeistMono,
            fontSize = MaterialTheme.typography.labelSmall.fontSize,
        ),
        color = TextSecondary,
        maxLines = maxLines,
    )
}

@Composable
fun KeyCap(text: String, onClick: () -> Unit) {
    AppTextButton(
        onClick = onClick,
        modifier = Modifier
            .clip(ControlShape)
            .border(1.dp, Line, ControlShape),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = TextPrimary)
    }
}

@Composable
fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Line)
    )
}

@Composable
fun EmptyHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
}

@Composable
fun TerminalText(text: String) {
    Text(
        text = text.ifEmpty { " " },
        style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = GeistMono,
            fontSize = MaterialTheme.typography.labelSmall.fontSize,
        ),
        color = TerminalForeground,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
    }
}
