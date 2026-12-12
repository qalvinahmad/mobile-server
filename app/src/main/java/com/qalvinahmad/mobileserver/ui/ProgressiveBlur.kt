package com.qalvinahmad.mobileserver.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qalvinahmad.mobileserver.ui.theme.Ink
import com.qalvinahmad.mobileserver.ui.theme.Motion
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/**
 * Wraps a vertical scroller so its content blurs out towards the top and bottom edge.
 *
 * An edge only shows while there is more to scroll to on that side, so it doubles as the hint
 * that the list goes on and never covers the first or last row. The edges take no touches.
 *
 * Android 12+ gets a real blur that grows towards the edge. Android 10 and 11 cannot blur live
 * content cheaply, so there the same shape is a fade to [background].
 */
@Composable
fun ProgressiveBlur(
    scroll: ScrollableState,
    modifier: Modifier = Modifier,
    background: Color = Ink,
    edge: Dp = 40.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val haze = remember { HazeState() }
    Box(modifier) {
        Box(Modifier.hazeSource(haze), content = content)
        BlurEdge(haze, scroll.canScrollBackward, top = true, background, edge, Modifier.align(Alignment.TopCenter))
        BlurEdge(haze, scroll.canScrollForward, top = false, background, edge, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun BlurEdge(
    haze: HazeState,
    visible: Boolean,
    top: Boolean,
    background: Color,
    height: Dp,
    modifier: Modifier,
) {
    val shown by animateFloatAsState(
        if (visible) 1f else 0f,
        tween(Motion.MOVE, easing = Motion.EaseOut),
        label = "blur edge",
    )
    // Nothing to blur: skip the effect instead of drawing it fully transparent every frame.
    if (shown == 0f) return
    val style = remember(background) {
        HazeStyle(
            backgroundColor = background,
            tints = listOf(HazeTint(background.copy(alpha = 0.55f))),
            blurRadius = 14.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(background.copy(alpha = 0.94f)),
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .hazeEffect(haze, style) {
                alpha = shown
                progressive = HazeProgressive.verticalGradient(
                    startIntensity = if (top) 1f else 0f,
                    endIntensity = if (top) 0f else 1f,
                    // Android 12 draws the stepped version in many layers; a mask is enough there.
                    preferPerformance = true,
                )
            },
    )
}

/** A vertically scrolling [Column] with blurred edges. */
@Composable
fun BlurScrollColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    background: Color = Ink,
    edge: Dp = 40.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    ProgressiveBlur(scroll, modifier, background, edge) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll).padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

/** A [LazyColumn] with blurred edges. */
@Composable
fun BlurLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    background: Color = Ink,
    content: LazyListScope.() -> Unit,
) {
    ProgressiveBlur(state, modifier, background) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}
