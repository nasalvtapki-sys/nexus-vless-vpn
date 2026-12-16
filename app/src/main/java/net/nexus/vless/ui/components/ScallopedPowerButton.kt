package net.nexus.vless.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ScallopedPowerButton(
    isConnected: Boolean,
    isConnecting: Boolean,
    shapeIndex: Int,
    idleColor: Color,
    activeColor: Color,
    iconTint: Color,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press_scale"
    )

    val animatedFillColor by animateColorAsState(
        targetValue = if (isConnected || isConnecting) activeColor else idleColor,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "fill_color"
    )

    val infinite = rememberInfiniteTransition(label = "pulse_transition")
    val pulseScale by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isConnected) 1.045f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val rotationAnim = remember { Animatable(0f) }
    LaunchedEffect(isConnecting, isConnected) {
        var lastNanos = 0L
        while (isConnecting || isConnected) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dtSec = (frameNanos - lastNanos) / 1_000_000_000f
                    val degPerSec = if (isConnecting) 140f else 22f
                    val next = (rotationAnim.value + degPerSec * dtSec) % 360f
                    rotationAnim.snapTo(next)
                }
                lastNanos = frameNanos
            }
        }
    }

    Box(
        modifier = Modifier
            .size(204.dp)
            .scale(pressScale * pulseScale)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(196.dp)
                .rotate(rotationAnim.value)
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val baseRadius = size.minDimension * 0.44f

            when (shapeIndex) {
                1 -> {
                    drawCircle(color = animatedFillColor, radius = baseRadius)
                }
                2 -> {
                    drawRoundRect(
                        color = animatedFillColor,
                        cornerRadius = CornerRadius(44.dp.toPx())
                    )
                }
                else -> {
                    val lobes = 16
                    val amplitude = size.minDimension * 0.032f
                    val steps = 360
                    val path = Path()
                    for (i in 0..steps) {
                        val theta = (i.toDouble() / steps.toDouble()) * 2.0 * PI
                        val r = baseRadius + amplitude * cos(lobes * theta)
                        val x = (cx + r * cos(theta)).toFloat()
                        val y = (cy + r * sin(theta)).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                    drawPath(path = path, color = animatedFillColor)
                }
            }
        }

        Icon(
            imageVector = Icons.Rounded.PowerSettingsNew,
            contentDescription = "Подключить VPN",
            tint = iconTint,
            modifier = Modifier.size(64.dp)
        )
    }
}
