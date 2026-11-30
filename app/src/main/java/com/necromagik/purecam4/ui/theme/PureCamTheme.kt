package com.necromagik.purecam4.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class PureCamThemeConfig(
    val accentColor: Color = Color(0xFF00E676),
    val cardCornerRadius: Dp = 20.dp,
    val is3dEnabled: Boolean = true,
    val isGlowEnabled: Boolean = true,
    val depthIntensityDp: Dp = 8.dp
)

val LocalPureCamConfig = staticCompositionLocalOf { PureCamThemeConfig() }

@Composable
fun PureCamTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dynamicAccent = remember(context) {
        try {
            dynamicDarkColorScheme(context).primary
        } catch (_: Exception) {
            Color(0xFF00E676)
        }
    }

    val onAccent = if (dynamicAccent.luminance() > 0.45f) Color.Black else Color.White

    val colorScheme = darkColorScheme(
        primary = dynamicAccent,
        onPrimary = onAccent,
        primaryContainer = dynamicAccent.copy(alpha = 0.2f),
        onPrimaryContainer = dynamicAccent,
        background = Color(0xFF000000),
        onBackground = Color.White,
        surface = Color(0xFF141417),
        onSurface = Color.White,
        surfaceVariant = Color(0xFF22242D),
        onSurfaceVariant = Color(0xFFB0B3C0),
        outline = Color(0xFF333644)
    )

    val config = PureCamThemeConfig(accentColor = dynamicAccent)

    CompositionLocalProvider(LocalPureCamConfig provides config) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

fun Modifier.pure3DEffect(
    shape: Shape = RoundedCornerShape(20.dp),
    accentColor: Color = Color(0xFF00E676),
    depthDp: Dp = 8.dp,
    is3dEnabled: Boolean = true,
    isGlowEnabled: Boolean = true,
    surfaceColor: Color = Color(0xFF141417)
): Modifier {
    if (!is3dEnabled) {
        return this
            .clip(shape)
            .background(surfaceColor)
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
    }

    val elevation = if (depthDp > 0.dp) depthDp else 4.dp
    val ambientAlpha = if (isGlowEnabled) 0.55f else 0.25f
    val borderAlpha = if (isGlowEnabled) 0.50f else 0.20f

    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = accentColor.copy(alpha = ambientAlpha),
            spotColor = accentColor.copy(alpha = if (isGlowEnabled) 0.35f else 0.15f)
        )
        .clip(shape)
        .background(
            brush = Brush.verticalGradient(
                colors = listOf(surfaceColor, surfaceColor.copy(alpha = 0.82f))
            )
        )
        .border(
            width = 1.2.dp,
            brush = Brush.verticalGradient(
                colors = listOf(
                    accentColor.copy(alpha = borderAlpha),
                    Color.White.copy(alpha = 0.15f),
                    accentColor.copy(alpha = borderAlpha * 0.2f),
                    Color.Transparent
                )
            ),
            shape = shape
        )
}

@Composable
fun PureSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val config = LocalPureCamConfig.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val trackWidth = 54.dp
    val trackHeight = 32.dp
    val thumbSize = 24.dp
    val thumbPadding = 4.dp

    val trackColor by animateColorAsState(
        targetValue = if (checked) config.accentColor else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "SwitchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbSize - thumbPadding else thumbPadding,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "SwitchThumb"
    )
    val thumbStretch by animateDpAsState(
        targetValue = if (isPressed) thumbSize + 6.dp else thumbSize,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "SwitchStretch"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (checked && config.isGlowEnabled) 0.45f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "SwitchGlow"
    )

    Box(
        modifier = modifier
            .width(trackWidth)
            .height(trackHeight)
            .then(
                if (checked && config.is3dEnabled) {
                    Modifier.shadow(
                        elevation = 6.dp,
                        shape = RoundedCornerShape(trackHeight / 2),
                        ambientColor = config.accentColor.copy(alpha = glowAlpha),
                        spotColor = config.accentColor.copy(alpha = glowAlpha * 0.7f)
                    )
                } else Modifier
            )
            .clip(RoundedCornerShape(trackHeight / 2))
            .background(trackColor)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = if (checked) 0.35f else 0.12f), Color.Transparent)
                ),
                shape = RoundedCornerShape(trackHeight / 2)
            )
            .clickable(interactionSource = interactionSource, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(width = thumbStretch, height = thumbSize)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(if (checked) MaterialTheme.colorScheme.surface else Color.White)
        )
    }
}