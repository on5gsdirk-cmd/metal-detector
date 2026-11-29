package be.on5gs.pidetector.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import be.on5gs.pidetector.data.AppTheme
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun ThemedBackground(theme: AppTheme, level: () -> Float) {
    when (theme) {
        AppTheme.STANDARD -> StandardBackground(level)
        AppTheme.COIN_HUNTERS -> PsychedelicBackground(level)
    }
}

/** Standaard: bijna zwart, rode gloed van onder en een vaag radarraster. */
@Composable
private fun StandardBackground(level: () -> Float) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(0xFF07080B))
        val l = level().coerceIn(0f, 1f)
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFFFF2D55).copy(alpha = 0.16f + 0.25f * l), Color.Transparent),
                center = Offset(size.width / 2, size.height * 1.02f),
                radius = size.height * 0.75f,
            )
        )
        val c = Offset(size.width / 2, size.height * 0.33f)
        val grid = Color(0x14FF2D55)
        for (i in 1..6) drawCircle(grid, radius = size.width * 0.16f * i, center = c, style = Stroke(1.2f))
        for (k in 0 until 12) {
            val a = k * Math.PI / 6
            drawLine(grid, c, Offset(c.x + cos(a).toFloat() * size.height, c.y + sin(a).toFloat() * size.height), 1f)
        }
    }
}

/**
 * Muntenshuppers: een levende caleidoscoop. Lagen (van onder naar boven):
 * schuivend regenbooggradiënt, draaiende regenboog-sweep, spiegelende
 * caleidoscoop-bloemblaadjes (additief, gloeiend), spiraalarmen, moiré-ringen
 * en pulserende ringen. Alles draait sneller en feller naarmate het signaal stijgt.
 */
@Composable
private fun PsychedelicBackground(level: () -> Float) {
    val tr = rememberInfiniteTransition(label = "psy")
    val time by tr.animateFloat(0f, 10_000f, infiniteRepeatable(tween(10_000_000, easing = LinearEasing)), label = "time")

    Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val l = level().coerceIn(0f, 1f)
        val t = time                         // seconden
        val hue = (t * 40f) % 360f
        val c = Offset(size.width / 2, size.height * 0.40f)
        val maxR = size.height
        fun col(h: Float, s: Float = 1f, v: Float = 1f, a: Float = 1f) =
            Color.hsv(((h % 360f) + 360f) % 360f, s, v).copy(alpha = a)

        // 1. schuivend regenbooggradiënt als basis
        val ang = t * 0.15f
        drawRect(
            Brush.linearGradient(
                (0..6).map { col(hue + it * 55f, 0.95f, 0.55f) },
                start = Offset(c.x + cos(ang) * maxR, c.y + sin(ang) * maxR),
                end = Offset(c.x - cos(ang) * maxR, c.y - sin(ang) * maxR),
            )
        )

        // 2. draaiende regenboog-sweep
        rotate(t * (25f + 90f * l), c) {
            drawCircle(Brush.sweepGradient((0..8).map { col(hue + it * 45f) }, c), radius = maxR, center = c, alpha = 0.45f)
        }

        // 3. caleidoscoop: 12 spiegelende segmenten met gloeiende bloemblaadjes
        val segs = 12
        val speed = 1f + 2.5f * l
        for (k in 0 until segs) {
            rotate(k * 360f / segs + t * 8f * speed, c) {
                scale(if (k % 2 == 0) 1f else -1f, 1f, c) {
                    for (i in 0 until 6) {
                        val r = size.width * (0.10f + 0.07f * i + 0.05f * sin(t * (0.7f + 0.23f * i) * speed + i))
                        val a = (0.25f + 0.2f * sin(t * (0.5f + 0.17f * i) + i * 1.7f))   // radialen binnen het segment
                        val p = Offset(c.x + cos(a) * r, c.y + sin(a) * r)
                        val pr = size.width * (0.05f + 0.035f * sin(t * 1.3f + i * 2f).let { it * it }) * (1f + 0.6f * l)
                        drawCircle(
                            Brush.radialGradient(listOf(col(hue + i * 50f, 0.85f, 1f, 0.9f), Color.Transparent), center = p, radius = pr),
                            radius = pr, center = p, blendMode = BlendMode.Plus,
                        )
                    }
                }
            }
        }

        // 4. spiraalarmen
        for (arm in 0 until 8) {
            val base = arm * 45f + t * 30f * speed
            var prev: Offset? = null
            for (s in 0..50) {
                val r = s / 50f * maxR * 0.85f
                val a = Math.toRadians((base + s * 8f).toDouble())
                val p = Offset(c.x + cos(a).toFloat() * r, c.y + sin(a).toFloat() * r)
                prev?.let { drawLine(col(hue + arm * 45f + s * 6f), it, p, strokeWidth = 2f + s * 0.4f, alpha = 0.35f, blendMode = BlendMode.Screen) }
                prev = p
            }
        }

        // 5. moiré: twee zwevende sets dunne ringen
        val off = size.width * 0.06f
        for (set in 0..1) {
            val mc = Offset(c.x + off * cos(t * 0.6f + set * 3.1f), c.y + off * sin(t * 0.8f + set * 3.1f))
            for (i in 1..28) drawCircle(col(hue + 180f + set * 90f, 0.6f, 1f, 0.18f), radius = i * size.width * 0.045f, center = mc, style = Stroke(2.2f))
        }

        // 6. pulserende ringen naar buiten
        for (i in 0 until 8) {
            val ph = ((t * (0.4f + 0.8f * l)) + i / 8f) % 1f
            val r = ph * min(size.width, size.height) * (0.95f + 0.5f * l)
            drawCircle(col(hue + i * 45f), radius = r, center = c, alpha = (1f - ph) * (0.5f + 0.4f * l),
                style = Stroke(width = 5f + 20f * l), blendMode = BlendMode.Plus)
        }

        // 7. lichte waas zodat de tekst op de kaarten leesbaar blijft
        drawRect(Color.Black.copy(alpha = 0.22f - 0.12f * l))
    }
}
