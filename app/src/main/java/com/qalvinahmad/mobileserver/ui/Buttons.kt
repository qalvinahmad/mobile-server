package com.qalvinahmad.mobileserver.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.qalvinahmad.mobileserver.ui.theme.Accent
import com.qalvinahmad.mobileserver.ui.theme.Brand
import com.qalvinahmad.mobileserver.ui.theme.BrandInk
import com.qalvinahmad.mobileserver.ui.theme.ControlShape
import com.qalvinahmad.mobileserver.ui.theme.Danger
import com.qalvinahmad.mobileserver.ui.theme.Line
import com.qalvinahmad.mobileserver.ui.theme.Motion
import com.qalvinahmad.mobileserver.ui.theme.Surface
import com.qalvinahmad.mobileserver.ui.theme.SurfaceRaised
import com.qalvinahmad.mobileserver.ui.theme.TextPrimary
import com.qalvinahmad.mobileserver.ui.theme.TextSecondary

/** Shrinks slightly while held, so a control answers the finger before the action does. */
@Composable
fun Modifier.pressScale(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) Motion.PRESSED_SCALE else 1f,
        animationSpec = tween(Motion.PRESS, easing = Motion.EaseOut),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Pulls a leading [AppTextButton] left so its label, not its padding, lines up with the text above. */
fun Modifier.alignLabelStart(): Modifier = offset(x = (-10).dp)

enum class ButtonTone {
    /** Solid orange. One per panel: the thing this panel is for. */
    PRIMARY,

    /** Outlined neutral, for everything that is not the main action. */
    SECONDARY,

    /** Outlined, red label. Stops or deletes something. */
    DANGER,
}

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ButtonTone = ButtonTone.PRIMARY,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val primary = tone == ButtonTone.PRIMARY
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).pressScale(source),
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) Brand else Surface,
            contentColor = when (tone) {
                ButtonTone.PRIMARY -> BrandInk
                ButtonTone.SECONDARY -> TextPrimary
                ButtonTone.DANGER -> Danger
            },
            disabledContainerColor = SurfaceRaised,
            disabledContentColor = TextSecondary.copy(alpha = 0.7f),
        ),
        border = if (primary || !enabled) null else BorderStroke(1.dp, Line),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        interactionSource = source,
        content = content,
    )
}

@Composable
fun PrimaryButton(
    text: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tone: ButtonTone = ButtonTone.PRIMARY,
    onClick: () -> Unit,
) {
    AppButton(onClick, Modifier.fillMaxWidth(), enabled, tone) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Inline text action. The label sets its own colour, so disabled state fades the whole thing. */
@Composable
fun AppTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        // Material's 58 dp minimum would centre a short label and push it off the text above.
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp)
            .pressScale(source)
            .alpha(if (enabled) 1f else 0.45f),
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.textButtonColors(
            contentColor = Accent,
            disabledContentColor = TextSecondary,
        ),
        // Two dp tighter than Material, so the five actions on a project card share one row.
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        interactionSource = source,
        content = content,
    )
}

@Composable
fun AppFilledIconButton(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp).pressScale(source),
        shape = ControlShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        interactionSource = source,
        content = content,
    )
}
