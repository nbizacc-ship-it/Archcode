package com.example.ui.widgets

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.cos
import kotlin.math.sin

/**
 * 1. Reze — Daisy Rain (212×132 = 27,984 RGB chars)
 * Clean organic motion: gentle breathing & wind hair-sway + diagonal falling rain streaks +
 * soft daisy glow & drifting white/gold pollen petals. No eye overlays or flashes.
 */
@Composable
fun PortraitRezeDaisyWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.3f else 1f
    val glyphPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            isFakeBoldText = false
            textAlign = Paint.Align.CENTER
        }
    }

    PortraitAsciiWidget(
        assetName = "reze_daisy.aart",
        title = "REZE // DAISY RAIN",
        badge = "212×132 · 28K CH",
        accentColor = Color(0xFF6EE7B7),
        speed = speed,
        breathAmp = 0.006f,
        hairSwayAmp = 0.008f,
        tiltAmp = 0.004f,
        underlayDraw = { t, ox, oy, dw, dh ->
            val shimmer = 0.5f + 0.5f * sin(t * 0.7f)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0A2422).copy(alpha = 0.28f + shimmer * 0.10f),
                        Color.Black
                    )
                ),
                topLeft = Offset(ox, oy),
                size = Size(dw, dh)
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            val sway = sin(t * 1.25f) * 0.004f
            val breath = sin(t * 1.95f) * 0.003f
            val daisy = Offset(ox + (0.622f + sway * 0.5f) * dw, oy + (0.653f - breath) * dh)

            // Soft warm daisy glow & gently rising white/gold petals
            val daisyPulse = 0.5f + 0.5f * sin(t * 1.8f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFEF08A).copy(alpha = 0.16f + daisyPulse * 0.08f),
                        Color(0xFFECFDF5).copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = daisy,
                    radius = dw * 0.14f
                ),
                radius = dw * 0.14f,
                center = daisy
            )
            for (i in 0 until 12) {
                val p = (hash2d(i, 41) + t * (0.10f + hash2d(i, 53) * 0.08f)) % 1f
                val ang = -1.9f + (hash2d(i, 19) - 0.5f) * 1.8f
                val spread = p * dw * 0.30f
                val px = daisy.x + cos(ang) * spread + sin(t * 1.8f + i) * 5f
                val py = daisy.y + sin(ang) * spread * 0.85f - p * dh * 0.14f
                val alpha = sin(p * Math.PI.toFloat()).coerceIn(0f, 1f)
                val col = if (i % 3 == 0) Color(0xFFFDE68A) else Color(0xFFF8FAFC)
                drawCircle(col.copy(alpha = alpha * 0.68f), radius = 1.6f + (1f - p) * 1.5f, center = Offset(px, py))
            }

            // Diagonal falling rain streaks across the window scene
            for (i in 0 until 32) {
                val spd = 0.62f + hash2d(i, 17) * 0.50f
                val prog = (hash2d(i, 31) + t * spd) % 1.12f
                val rx = ox + ((hash2d(i, 7) * 1.2f - prog * 0.16f + 1.2f) % 1f) * dw
                val ry = oy + prog * dh
                val len = dh * (0.04f + hash2d(i, 43) * 0.045f)
                val inFace = rx in (ox + dw * 0.24f)..(ox + dw * 0.74f) && ry in (oy + dh * 0.14f)..(oy + dh * 0.60f)
                val a = (if (inFace) 0.07f else 0.34f) * (0.65f + 0.35f * hash2d(i, 61))
                drawLine(
                    color = Color(0xFFCCFBF1).copy(alpha = a),
                    start = Offset(rx, ry),
                    end = Offset(rx - len * 0.20f, ry + len),
                    strokeWidth = if (inFace) 0.9f else 1.3f,
                    cap = StrokeCap.Round
                )
            }

            // Subtle falling ASCII rain ticks along outer margins only
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                glyphPaint.textSize = (dw * 0.022f).coerceIn(7f, 13f)
                for (i in 0 until 10) {
                    val side = if (i % 2 == 0) 0.05f + hash2d(i, 89) * 0.11f else 0.84f + hash2d(i, 97) * 0.11f
                    val prog = (hash2d(i, 71) + t * 0.45f) % 1f
                    glyphPaint.color = withAlphaRgb(rgb(130, 240, 215), sin(prog * Math.PI.toFloat()) * 0.60f)
                    nc.drawText(if (i % 2 == 0) "|" else ":", ox + side * dw, oy + prog * dh, glyphPaint)
                }
            }
        }
    )
}

/**
 * 2. Reze — Violet Nocturne (180×150 = 27,000 cells on pure OLED black)
 * Clean organic motion: gentle breathing, head-tilt & hair sway + soft counter-rotating
 * violet/emerald halo arcs behind silhouette + gentle orbiting motes. No eye overlays or flashes.
 */
@Composable
fun PortraitRezeBunWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.3f else 1f
    PortraitAsciiWidget(
        assetName = "reze_bun.aart",
        title = "REZE // VIOLET NOCTURNE",
        badge = "180×150 · 27K CELL",
        accentColor = Color(0xFFC4B5FD),
        speed = speed,
        breathAmp = 0.006f,
        hairSwayAmp = 0.009f,
        tiltAmp = 0.005f,
        underlayDraw = { t, ox, oy, dw, dh ->
            val cx = ox + dw * 0.49f
            val cy = oy + dh * 0.44f
            val pulse = 0.5f + 0.5f * sin(t * 1.4f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF6D28D9).copy(alpha = 0.28f + pulse * 0.12f),
                        Color(0xFF312E81).copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = dw * 0.56f
                ),
                radius = dw * 0.56f,
                center = Offset(cx, cy)
            )
            // Counter-rotating nocturnal halo arcs behind her silhouette
            val r1 = dw * (0.44f + pulse * 0.02f)
            drawArc(
                color = Color(0xFFA78BFA).copy(alpha = 0.45f),
                startAngle = (t * 22f) % 360f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = Offset(cx - r1, cy - r1),
                size = Size(r1 * 2f, r1 * 2f),
                style = Stroke(width = 1.8f, cap = StrokeCap.Round)
            )
            drawArc(
                color = Color(0xFF34D399).copy(alpha = 0.34f),
                startAngle = (-t * 18f + 180f) % 360f,
                sweepAngle = 86f,
                useCenter = false,
                topLeft = Offset(cx - r1 * 1.07f, cy - r1 * 1.07f),
                size = Size(r1 * 2.14f, r1 * 2.14f),
                style = Stroke(width = 1.3f, cap = StrokeCap.Round)
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            // Gentle orbiting violet/emerald motes around outer silhouette
            for (i in 0 until 14) {
                val ang = t * (0.42f + hash2d(i, 11) * 0.35f) + i * (Math.PI.toFloat() * 2f / 14f)
                val rad = dw * (0.44f + hash2d(i, 23) * 0.12f)
                val fx = ox + dw * 0.49f + cos(ang) * rad
                val fy = oy + dh * 0.45f + sin(ang * 1.1f) * rad * 0.82f
                val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2.8f + i * 1.7f))
                val col = if (i % 3 == 0) Color(0xFF6EE7B7) else Color(0xFFC4B5FD)
                drawCircle(col.copy(alpha = tw * 0.72f), radius = 1.3f + tw * 1.4f, center = Offset(fx, fy))
            }
        }
    )
}

/**
 * 3. Ellen — Crimson Shark (186×146 = 27,156 RGB chars)
 * Clean organic motion: calm breathing & hair-tip sway + deep crimson halo behind silhouette +
 * rising glowing crimson embers along outer hair edges. No eye overlays or flashes.
 */
@Composable
fun PortraitEllenRedWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.32f else 1f
    PortraitAsciiWidget(
        assetName = "ellen_red.aart",
        title = "ELLEN // CRIMSON SHARK",
        badge = "186×146 · 27K CH",
        accentColor = Color(0xFFFB7185),
        speed = speed,
        breathAmp = 0.006f,
        hairSwayAmp = 0.009f,
        tiltAmp = 0.004f,
        underlayDraw = { t, ox, oy, dw, dh ->
            val pulse = 0.5f + 0.5f * sin(t * 1.8f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF9F1239).copy(alpha = 0.25f + pulse * 0.11f),
                        Color.Black
                    ),
                    center = Offset(ox + dw * 0.42f, oy + dh * 0.52f),
                    radius = dw * 0.70f
                ),
                topLeft = Offset(ox, oy),
                size = Size(dw, dh)
            )
            // Subtle slow diagonal crimson light sheen behind portrait
            val sweep = ((t * 0.22f) % 1.4f) - 0.2f
            drawLine(
                color = Color(0xFFE11D48).copy(alpha = 0.16f),
                start = Offset(ox + dw * (sweep - 0.25f), oy + dh),
                end = Offset(ox + dw * (sweep + 0.45f), oy),
                strokeWidth = dw * 0.12f,
                cap = StrokeCap.Round
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            // Gentle rising crimson embers drifting off outer hair tips (never crossing eyes)
            for (i in 0 until 20) {
                val originX = if (i < 13) 0.04f + hash2d(i, 5) * 0.16f else 0.82f + hash2d(i, 11) * 0.14f
                val prog = (hash2d(i, 29) + t * (0.20f + hash2d(i, 37) * 0.22f)) % 1f
                val px = ox + (originX + sin(t * 2.1f + i) * 0.018f) * dw
                val py = oy + (0.78f - prog * 0.72f) * dh
                val fade = sin(prog * Math.PI.toFloat()).coerceIn(0f, 1f)
                val col = if (i % 4 == 0) Color(0xFFFDE68A) else if (i % 2 == 0) Color(0xFFFB7185) else Color(0xFFE11D48)
                drawCircle(col.copy(alpha = fade * 0.78f), radius = 1.3f + fade * 1.8f, center = Offset(px, py))
            }
        }
    )
}
