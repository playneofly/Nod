package com.nod.vpn.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.ui.theme.NodAmber
import com.nod.vpn.ui.theme.NodCoral
import com.nod.vpn.ui.theme.NodJade
import com.nod.vpn.ui.theme.NodOutline
import com.nod.vpn.ui.theme.NodSky
import com.nod.vpn.ui.theme.NodSurfaceElevated

@Composable
fun ConnectOrb(
    phase: VpnPhase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetAccent = when (phase) {
        VpnPhase.CONNECTED -> NodJade
        VpnPhase.TESTING, VpnPhase.CONNECTING -> NodSky
        VpnPhase.SWITCHING -> NodAmber
        VpnPhase.ERROR -> NodCoral
        VpnPhase.DISCONNECTED -> NodOutline
    }
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = spring(stiffness = 280f),
        label = "orbAccent"
    )

    val transition = rememberInfiniteTransition(label = "orbPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.0f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep"
    )

    val isBusy = phase == VpnPhase.TESTING || phase == VpnPhase.CONNECTING || phase == VpnPhase.SWITCHING
    val buttonLabel = when (phase) {
        VpnPhase.CONNECTED -> stringResource(R.string.action_disconnect)
        VpnPhase.TESTING, VpnPhase.CONNECTING, VpnPhase.SWITCHING -> stringResource(R.string.action_cancel)
        VpnPhase.DISCONNECTED, VpnPhase.ERROR -> stringResource(R.string.action_connect)
    }
    val centerIcon = when (phase) {
        VpnPhase.CONNECTED -> Icons.Rounded.Shield
        VpnPhase.TESTING, VpnPhase.CONNECTING -> Icons.Rounded.Radar
        VpnPhase.SWITCHING -> Icons.Rounded.SwapHoriz
        VpnPhase.ERROR -> Icons.Rounded.WarningAmber
        VpnPhase.DISCONNECTED -> Icons.Rounded.PowerSettingsNew
    }

    Box(
        modifier = modifier.size(276.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(276.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.34f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = if (phase == VpnPhase.DISCONNECTED) 0.14f else 0.30f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension * 0.50f
                ),
                center = center,
                radius = size.minDimension * 0.50f
            )

            drawCircle(
                color = accent.copy(alpha = 0.18f),
                radius = size.minDimension * 0.44f,
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )

            if (phase == VpnPhase.CONNECTED || isBusy) {
                val waveRadius = baseRadius + pulse * (size.minDimension * 0.16f)
                val waveAlpha = (1f - pulse) * 0.42f
                drawCircle(
                    color = accent.copy(alpha = waveAlpha),
                    radius = waveRadius,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            if (isBusy) {
                val arcRadius = size.minDimension * 0.405f
                drawArc(
                    color = accent,
                    startAngle = sweepAngle,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        val interactionSource = remember { MutableInteractionSource() }
        val innerFill = when (phase) {
            VpnPhase.CONNECTED -> Brush.verticalGradient(listOf(Color(0xFF144B3F), Color(0xFF0C2A24)))
            VpnPhase.TESTING, VpnPhase.CONNECTING -> Brush.verticalGradient(listOf(Color(0xFF163252), Color(0xFF0E1D30)))
            VpnPhase.SWITCHING -> Brush.verticalGradient(listOf(Color(0xFF3E2D12), Color(0xFF231A0B)))
            VpnPhase.ERROR -> Brush.verticalGradient(listOf(Color(0xFF3D1A1F), Color(0xFF241014)))
            VpnPhase.DISCONNECTED -> Brush.verticalGradient(listOf(Color(0xFF1A2638), NodSurfaceElevated))
        }

        Box(
            modifier = Modifier
                .size(184.dp)
                .clip(CircleShape)
                .background(innerFill)
                .border(
                    width = 2.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            accent.copy(alpha = if (phase == VpnPhase.DISCONNECTED) 0.55f else 0.95f),
                            accent.copy(alpha = 0.25f)
                        )
                    ),
                    shape = CircleShape
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = accent),
                    onClick = onClick
                )
                .testTag("main_connect_button"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = centerIcon,
                    contentDescription = buttonLabel,
                    tint = if (phase == VpnPhase.DISCONNECTED) MaterialTheme.colorScheme.onSurface else accent,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = buttonLabel,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (phase == VpnPhase.DISCONNECTED) MaterialTheme.colorScheme.onSurface else accent
                )
            }
        }
    }
}
