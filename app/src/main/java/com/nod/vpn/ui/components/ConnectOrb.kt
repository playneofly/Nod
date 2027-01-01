package com.nod.vpn.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.ui.theme.LocalReduceMotion
import kotlin.math.roundToInt

/**
 * Calm, animated primary Connect button with distinct states:
 * - idle: slow breathing glow
 * - searching: outward rippling rings
 * - connecting: filling arc
 * - connected: smooth calm green morph with gentle pulse
 * - error: soft horizontal shake
 * Respects system reduce-motion preference.
 */
@Composable
fun ConnectOrb(
    phase: VpnPhase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "orb_press_scale"
    )

    val scheme = MaterialTheme.colorScheme
    val accent by animateColorAsState(
        targetValue = when (phase) {
            VpnPhase.CONNECTED -> scheme.primary
            VpnPhase.UNSTABLE -> scheme.tertiary
            VpnPhase.TESTING, VpnPhase.SWITCHING -> scheme.secondary
            VpnPhase.CONNECTING -> scheme.tertiary
            VpnPhase.ERROR -> scheme.error
            VpnPhase.DISCONNECTED -> scheme.outline
        },
        animationSpec = tween(420),
        label = "orb_accent"
    )

    val coreBg by animateColorAsState(
        targetValue = when (phase) {
            VpnPhase.CONNECTED -> scheme.primaryContainer
            VpnPhase.UNSTABLE -> scheme.tertiaryContainer
            VpnPhase.TESTING, VpnPhase.SWITCHING -> scheme.secondaryContainer
            VpnPhase.CONNECTING -> scheme.tertiaryContainer
            VpnPhase.ERROR -> scheme.errorContainer
            VpnPhase.DISCONNECTED -> scheme.surfaceVariant
        },
        animationSpec = tween(420),
        label = "orb_core_bg"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "orb_motion")
    val breath by if (reduceMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_breath"
        )
    }

    val ripplePhase by if (reduceMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orb_ripple"
        )
    }

    val arcSweep by if (reduceMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(200f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 20f,
            targetValue = 300f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_arc"
        )
    }

    val spinAngle by if (reduceMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orb_spin"
        )
    }

    // Soft shake on error
    val shakeOffset = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        if (phase == VpnPhase.ERROR && !reduceMotion) {
            for (delta in listOf(14f, -12f, 9f, -6f, 3f, 0f)) {
                shakeOffset.animateTo(delta, animationSpec = tween(55))
            }
        }
        if (phase == VpnPhase.CONNECTED) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val labelText = when (phase) {
        VpnPhase.DISCONNECTED -> stringResource(R.string.action_connect)
        VpnPhase.CONNECTED, VpnPhase.UNSTABLE -> stringResource(R.string.action_disconnect)
        VpnPhase.TESTING, VpnPhase.CONNECTING, VpnPhase.SWITCHING -> stringResource(R.string.action_cancel)
        VpnPhase.ERROR -> stringResource(R.string.action_connect)
    }

    Box(
        modifier = modifier
            .size(256.dp)
            .offset { IntOffset(shakeOffset.value.roundToInt(), 0) },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(256.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.36f

            // Ambient soft glow for idle / connected
            val glowAlpha = when (phase) {
                VpnPhase.CONNECTED -> 0.16f + (breath * 0.10f)
                VpnPhase.DISCONNECTED -> 0.08f + (breath * 0.07f)
                else -> 0.14f
            }
            val glowColor = if (phase == VpnPhase.DISCONNECTED) scheme.primary else accent
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = glowAlpha), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.5f
                ),
                radius = size.minDimension * 0.5f,
                center = center
            )

            // Searching outward rippling rings
            if (phase == VpnPhase.TESTING || phase == VpnPhase.SWITCHING) {
                for (i in 0..1) {
                    val t = (ripplePhase + i * 0.5f) % 1f
                    val r = baseRadius + (t * size.minDimension * 0.14f)
                    drawCircle(
                        color = accent.copy(alpha = (1f - t) * 0.45f),
                        radius = r,
                        center = center,
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }

            // Filling rotating arc during CONNECTING
            if (phase == VpnPhase.CONNECTING) {
                val stroke = 4.dp.toPx()
                val arcSize = Size(baseRadius * 2.28f, baseRadius * 2.28f)
                val topLeft = Offset(center.x - arcSize.width / 2f, center.y - arcSize.height / 2f)
                drawArc(
                    color = accent.copy(alpha = 0.2f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke)
                )
                drawArc(
                    color = accent,
                    startAngle = spinAngle,
                    sweepAngle = arcSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }

            // Calm pulse halo when CONNECTED
            if (phase == VpnPhase.CONNECTED) {
                drawCircle(
                    color = accent.copy(alpha = 0.28f - breath * 0.14f),
                    radius = baseRadius * (1.14f + breath * 0.08f),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        // Main interactive circular orb
        Box(
            modifier = Modifier
                .size(168.dp)
                .scale(pressScale)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(coreBg.copy(alpha = 0.98f), coreBg.copy(alpha = 0.85f))
                    )
                )
                .border(
                    width = 2.dp,
                    color = if (phase == VpnPhase.DISCONNECTED) scheme.outline.copy(alpha = 0.65f) else accent.copy(alpha = 0.85f),
                    shape = CircleShape
                )
                .semantics {
                    contentDescription = labelText
                }
                .testTag("connect_orb_button")
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = accent),
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val iconColor = if (phase == VpnPhase.DISCONNECTED) scheme.onSurface else accent
                val iconModifier = if (phase == VpnPhase.TESTING || phase == VpnPhase.CONNECTING || phase == VpnPhase.SWITCHING) {
                    Modifier.size(44.dp).graphicsLayer { rotationZ = spinAngle }
                } else {
                    Modifier.size(44.dp)
                }

                Icon(
                    imageVector = when (phase) {
                        VpnPhase.CONNECTED -> Icons.Rounded.Check
                        VpnPhase.UNSTABLE -> Icons.Rounded.ErrorOutline
                        VpnPhase.TESTING, VpnPhase.CONNECTING, VpnPhase.SWITCHING -> Icons.Rounded.Sync
                        VpnPhase.ERROR -> Icons.Rounded.ErrorOutline
                        VpnPhase.DISCONNECTED -> Icons.Rounded.PowerSettingsNew
                    },
                    contentDescription = null,
                    tint = iconColor,
                    modifier = iconModifier
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = iconColor
                )
            }
        }
    }
}
