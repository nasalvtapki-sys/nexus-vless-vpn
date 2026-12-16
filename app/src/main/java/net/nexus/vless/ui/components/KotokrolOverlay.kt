package net.nexus.vless.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.nexus.vless.model.AppSettings
import net.nexus.vless.model.KotokrolChattiness
import net.nexus.vless.model.KotokrolSkin
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun KotokrolOverlay(settings: AppSettings) {
    if (!settings.kotokrolEnabled) return

    val config = LocalConfiguration.current
    val screenW = config.screenWidthDp.toFloat()
    val screenH = config.screenHeightDp.toFloat()

    val durationMs = (5000 / settings.kotokrolFrenzy.coerceIn(1, 5)).coerceAtLeast(800)
    val infinite = rememberInfiniteTransition(label = "kotokrol_tygidyk")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val phrases = remember {
        listOf("тыгыдык!", "пинг топ :)", "VLESS летит", "дай морковку", "мяу-прыг", "Reality ON")
    }

    val accessory = when (settings.kotokrolSkin) {
        KotokrolSkin.NEXUS -> "⚡"
        KotokrolSkin.ARMY -> "🪖"
        KotokrolSkin.SANTA -> "🎅"
        KotokrolSkin.ASTRONAUT -> "👨‍🚀"
        KotokrolSkin.CHONKY -> "🍙"
        KotokrolSkin.ROYAL -> "👑"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val count = settings.kotokrolCount.coerceIn(1, 12)
        for (i in 0 until count) {
            val baseX = ((i + 1) * (screenW / (count + 1))) - 24f
            val baseY = (screenH * 0.18f) + ((i % 4) * (screenH * 0.18f))
            val hopX = sin(phase + i * 1.1f) * (18f * settings.kotokrolFrenzy)
            val hopY = -kotlin.math.abs(sin(phase * 2f + i)) * (14f * settings.kotokrolFrenzy)

            Column(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (baseX + hopX).dp.roundToPx(),
                            (baseY + hopY).dp.roundToPx()
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val showBubble = when (settings.kotokrolChattiness) {
                    KotokrolChattiness.SILENT -> false
                    KotokrolChattiness.SOMETIMES -> (i % 2 == 0) && sin(phase + i) > 0.45f
                    KotokrolChattiness.OFTEN -> sin(phase + i) > -0.2f
                }
                if (showBubble) {
                    Text(
                        text = phrases[i % phrases.size],
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .background(Color(0xCC1E1E1E), RoundedCornerShape(10.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = "$accessory🐰",
                    fontSize = (24 * settings.kotokrolSize.scale).roundToInt().sp
                )
            }
        }
    }
}
