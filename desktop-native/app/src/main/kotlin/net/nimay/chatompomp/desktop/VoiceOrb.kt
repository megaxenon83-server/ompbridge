package net.nimay.chatompomp.desktop

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Den levende orben: en glodende kule som puster, med baand som flyter rundt
 * inni den og ringer som svarer paa stemmen.
 *
 * Alt tegnes i én Canvas og drives av tre uendelige animasjoner, saa den koster
 * nesten ingenting - ogsaa paa telefon.
 */
@Composable
fun VoiceOrb(
    level: Float,
    phase: AssistantPhase,
    brand: Color,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(15_000, easing = LinearEasing)),
        label = "spin",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.955f, targetValue = 1.045f,
        animationSpec = infiniteRepeatable(
            tween(3_600, easing = FastOutSlowInEasing), RepeatMode.Reverse,
        ),
        label = "breathe",
    )
    val ripple by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2_200, easing = LinearEasing)),
        label = "ripple",
    )

    val listening = phase == AssistantPhase.Listening
    val speaking = phase == AssistantPhase.Speaking
    val thinking = phase == AssistantPhase.Thinking || phase == AssistantPhase.Transcribing
    val energy = when {
        speaking -> 1.12f
        thinking -> 0.88f
        listening -> 1f
        else -> 0.72f
    }

    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = minOf(size.width, size.height) / 2f
        val levelClamped = level.coerceIn(0f, 1f)
        val radius = maxR * 0.80f * breathe * (1f + levelClamped * 0.14f) * energy

        // Ytre glod som svarer paa stemmen.
        val haloRadius = radius * (1.65f + levelClamped * 0.25f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to brand.copy(alpha = 0.38f + levelClamped * 0.30f),
                0.45f to brand.copy(alpha = 0.15f),
                1f to Color.Transparent,
                center = center,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = center,
        )

        // Selve kulen: lys fra overste venstre, morkere i kanten.
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.55f),
                0.30f to brand.copy(alpha = 0.96f),
                0.80f to brand.copy(alpha = 0.90f),
                1f to accent,
                center = center + Offset(-radius * 0.36f, -radius * 0.42f),
                radius = radius * 1.9f,
            ),
            radius = radius,
            center = center,
        )

        val orbPath = Path().apply { addOval(Rect(center = center, radius = radius)) }

        // Baand som glir rundt inni kulen - dette er det som gjor den levende.
        clipPath(orbPath) {
            repeat(3) { index ->
                val a = (spin + index / 3f) * 2f * PI.toFloat()
                val y = center.y + sin(a * 0.9f + index) * radius * 0.42f
                val lift = radius * 0.62f * (0.75f + 0.25f * sin(a * 1.3f + index))
                val band = Path().apply {
                    moveTo(center.x - radius * 1.3f, y)
                    quadraticBezierTo(center.x, y - lift, center.x + radius * 1.3f, y + radius * 0.06f)
                    lineTo(center.x + radius * 1.3f, y + radius * 0.46f)
                    quadraticBezierTo(center.x, y + radius * 0.40f - lift * 0.55f, center.x - radius * 1.3f, y + radius * 0.35f)
                    close()
                }
                drawPath(
                    band,
                    brush = Brush.linearGradient(
                        0f to Color.Transparent,
                        0.35f to accent.copy(alpha = 0.30f * energy),
                        0.55f to Color.White.copy(alpha = 0.26f * energy),
                        0.75f to accent.copy(alpha = 0.18f),
                        1f to Color.Transparent,
                        start = Offset(center.x - radius, y - lift),
                        end = Offset(center.x + radius, y + lift),
                    ),
                )
            }

            // Myke lysflekker som driver, gir dybde.
            repeat(2) { index ->
                val a = (spin * 1.4f + index * 0.5f) * 2f * PI.toFloat()
                val point = center + Offset(
                    cos(a) * radius * 0.40f,
                    sin(a * 0.8f + index) * radius * 0.36f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.18f),
                        1f to Color.Transparent,
                        center = point,
                        radius = radius * 0.55f,
                    ),
                    radius = radius * 0.55f,
                    center = point,
                )
            }

            // Vignett: morkere kant gir volum.
            drawCircle(
                brush = Brush.radialGradient(
                    0.55f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.28f),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
        }

        // Speilrefleksen oeverst til venstre - myk, ikke en flat prikk.
        val highlight = center + Offset(-radius * 0.33f, -radius * 0.40f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.55f),
                0.45f to Color.White.copy(alpha = 0.18f),
                1f to Color.Transparent,
                center = highlight,
                radius = radius * 0.34f,
            ),
            radius = radius * 0.34f,
            center = highlight,
        )
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.22f),
                1f to Color.Transparent,
                center = center + Offset(-radius * 0.17f, -radius * 0.53f),
                radius = radius * 0.18f,
            ),
            radius = radius * 0.18f,
            center = center + Offset(-radius * 0.17f, -radius * 0.53f),
        )

        // Ringer: rolige naar hun lytter, tydelige naar hun snakker.
        val rings = if (speaking) 3 else if (listening) 2 else 0
        repeat(rings) { index ->
            val k = (ripple + index.toFloat() / rings) % 1f
            val alpha = (1f - k) * (if (speaking) 0.30f else 0.12f + levelClamped * 0.25f)
            drawCircle(
                color = brand.copy(alpha = alpha),
                radius = radius * (1.02f + k * 0.55f),
                center = center,
                style = Stroke(width = (1.6f - k) * density + 0.4f),
            )
        }
    }
}
