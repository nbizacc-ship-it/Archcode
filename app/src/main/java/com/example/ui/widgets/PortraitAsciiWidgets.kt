package com.example.ui.widgets

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private fun DrawScope.drawStarFlare(
    center: Offset,
    radius: Float,
    color: Color,
    alpha: Float,
    rotation: Float = 0f
) {
    if (alpha <= 0.02f) return
    // Soft glowing bloom circle
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                color.copy(alpha = alpha * 0.72f),
                color.copy(alpha = alpha * 0.22f),
                Color.Transparent
            ),
            center = center,
            radius = radius * 1.65f
        ),
        radius = radius * 1.65f,
        center = center
    )
    // Sharp 4-point anime glint cross
    val stroke = (radius * 0.11f).coerceAtLeast(1.2f)
    for (k in 0..1) {
        val ang = rotation + k * (Math.PI.toFloat() * 0.5f)
        val dx = cos(ang) * radius * 1.35f
        val dy = sin(ang) * radius * 1.35f
        drawLine(
            color = Color.White.copy(alpha = alpha * 0.92f),
            start = Offset(center.x - dx, center.y - dy),
            end = Offset(center.x + dx, center.y + dy),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
    drawCircle(Color.White.copy(alpha = alpha), radius = stroke * 1.1f, center = center)
}

private fun DrawScope.drawBlinkShade(
    center: Offset,
    rx: Float,
    ry: Float,
    closeAmount: Float,
    tint: Color
) {
    if (closeAmount <= 0.04f) return
    // Upper eyelid sweeps smoothly down during signature blink
    drawRect(
        color = tint.copy(alpha = closeAmount * 0.88f),
        topLeft = Offset(center.x - rx, center.y - ry),
        size = Size(rx * 2f, ry * 2f * closeAmount)
    )
    // Crisp dark eyelash line moving downward with blink
    val ly = center.y - ry + ry * 2f * closeAmount
    drawLine(
        color = Color(0xFF0A0A0E).copy(alpha = closeAmount * 0.95f),
        start = Offset(center.x - rx, ly),
        end = Offset(center.x + rx, ly),
        strokeWidth = (ry * 0.26f).coerceAtLeast(2f),
        cap = StrokeCap.Round
    )
}

private fun computeBlink(t: Float, period: Float, phase: Float): Float {
    val cycle = (t + phase) % period
    val dur = 0.22f
    if (cycle > dur) return 0f
    return sin((cycle / dur) * Math.PI.toFloat()).coerceIn(0f, 1f)
}

/**
 * 1. Reze — Daisy Rain (212×132 = 27,984 RGB chars!)
 * Signature animation: gentle breathing & wind hair-sway + diagonal falling rain streaks across
 * window glass + periodic soft blink & emerald eye glints + glowing daisy petals & pollen drifting!
 */
@Composable
fun PortraitRezeDaisyWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.35f else 1f
    val glyphPaint = androidx.compose.runtime.remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
    }

    PortraitAsciiWidget(
        assetName = "reze_daisy.aart",
        title = "REZE // DAISY RAIN",
        badge = "212×132 · 28K CH",
        accentColor = Color(0xFF6EE7B7),
        speed = speed,
        breathAmp = 0.011f,
        hairSwayAmp = 0.015f,
        tiltAmp = 0.008f,
        underlayDraw = { t, ox, oy, dw, dh ->
            // Subtle rainy window glow shifting across the back
            val shimmer = 0.5f + 0.5f * sin(t * 0.8f)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0A2422).copy(alpha = 0.35f + shimmer * 0.12f),
                        Color.Black
                    )
                ),
                topLeft = Offset(ox, oy),
                size = Size(dw, dh)
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            // Measured exact landmarks in reze_daisy.aart
            val sway = sin(t * 1.45f) * 0.006f
            val breath = sin(t * 2.15f) * 0.004f
            val leftEye = Offset(ox + (0.387f + sway) * dw, oy + (0.331f - breath) * dh)
            val rightEye = Offset(ox + (0.591f + sway) * dw, oy + (0.297f - breath) * dh)
            val daisy = Offset(ox + (0.622f + sway * 0.6f) * dw, oy + (0.653f - breath * 1.2f) * dh)

            // Signature blink + glowing emerald eye sparkles
            val blink = computeBlink(t, period = 4.6f, phase = 0.8f)
            drawBlinkShade(leftEye, dw * 0.068f, dh * 0.032f, blink, Color(0xFF28222C))
            drawBlinkShade(rightEye, dw * 0.065f, dh * 0.030f, blink, Color(0xFF28222C))

            val glintPulse = (0.45f + 0.55f * sin(t * 3.1f)) * (1f - blink)
            drawStarFlare(leftEye, dw * 0.032f, Color(0xFF6EE7B7), glintPulse * 0.72f, t * 0.4f)
            drawStarFlare(rightEye, dw * 0.030f, Color(0xFF6EE7B7), glintPulse * 0.68f, -t * 0.4f)

            // Gentle white/gold daisy aura pulsing & pollen motes floating upward from the flower
            val daisyPulse = 0.5f + 0.5f * sin(t * 2.4f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFEF08A).copy(alpha = 0.24f + daisyPulse * 0.14f),
                        Color(0xFFECFDF5).copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = daisy,
                    radius = dw * 0.15f
                ),
                radius = dw * 0.15f,
                center = daisy
            )
            // Drifting white petals & golden pollen escaping the daisy
            for (i in 0 until 14) {
                val p = (hash2d(i, 41) + t * (0.14f + hash2d(i, 53) * 0.10f)) % 1f
                val ang = -1.9f + (hash2d(i, 19) - 0.5f) * 1.9f
                val spread = p * dw * 0.34f
                val px = daisy.x + cos(ang) * spread + sin(t * 2.2f + i) * 8f
                val py = daisy.y + sin(ang) * spread * 0.85f - p * dh * 0.14f
                val alpha = sin(p * Math.PI.toFloat()).coerceIn(0f, 1f)
                val col = if (i % 3 == 0) Color(0xFFFDE68A) else Color(0xFFF8FAFC)
                drawCircle(col.copy(alpha = alpha * 0.85f), radius = 2.4f + (1f - p) * 2.2f, center = Offset(px, py))
            }

            // Diagonal falling rain streaks across the window scene (classic Reze rain mood!)
            for (i in 0 until 42) {
                val spd = 0.72f + hash2d(i, 17) * 0.65f
                val prog = (hash2d(i, 31) + t * spd) % 1.15f
                val rx = ox + ((hash2d(i, 7) * 1.2f - prog * 0.18f + 1.2f) % 1f) * dw
                val ry = oy + prog * dh
                val len = dh * (0.045f + hash2d(i, 43) * 0.05f)
                val inFace = rx in (ox + dw * 0.25f)..(ox + dw * 0.72f) && ry in (oy + dh * 0.15f)..(oy + dh * 0.58f)
                val a = (if (inFace) 0.12f else 0.42f) * (0.65f + 0.35f * hash2d(i, 61))
                drawLine(
                    color = Color(0xFFCCFBF1).copy(alpha = a),
                    start = Offset(rx, ry),
                    end = Offset(rx - len * 0.22f, ry + len),
                    strokeWidth = if (inFace) 1.0f else 1.6f,
                    cap = StrokeCap.Round
                )
            }

            // Crisp floating ASCII rain droplets along outer margins
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                glyphPaint.textSize = (dw * 0.022f).coerceIn(8f, 16f)
                for (i in 0 until 12) {
                    val side = if (i % 2 == 0) 0.06f + hash2d(i, 89) * 0.14f else 0.80f + hash2d(i, 97) * 0.16f
                    val prog = (hash2d(i, 71) + t * 0.55f) % 1f
                    glyphPaint.color = withAlphaRgb(rgb(130, 240, 215), sin(prog * Math.PI.toFloat()) * 0.75f)
                    nc.drawText(if (i % 2 == 0) "|" else ":", ox + side * dw, oy + prog * dh, glyphPaint)
                }
            }
        }
    )
}

/**
 * 2. Reze — Violet Nocturne (180×150 = 27,000 cells, 20K+ solid portrait glyphs on pure OLED black!)
 * Signature animation: playful gentle head-tilt & hair sway + swirling moonlit violet halo BEHIND
 * her silhouette + periodic emerald eye flash/blink + Reze's signature choker-pin spark burst!
 */
@Composable
fun PortraitRezeBunWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.38f else 1f
    PortraitAsciiWidget(
        assetName = "reze_bun.aart",
        title = "REZE // VIOLET NOCTURNE",
        badge = "180×150 · 27K CELL",
        accentColor = Color(0xFFC4B5FD),
        speed = speed,
        breathAmp = 0.012f,
        hairSwayAmp = 0.017f,
        tiltAmp = 0.011f,
        underlayDraw = { t, ox, oy, dw, dh ->
            // Orbiting sacred nocturnal ring & pulsing violet aura behind her pure-black silhouette
            val cx = ox + dw * 0.49f
            val cy = oy + dh * 0.44f
            val pulse = 0.5f + 0.5f * sin(t * 2.0f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF6D28D9).copy(alpha = 0.34f + pulse * 0.16f),
                        Color(0xFF312E81).copy(alpha = 0.18f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = dw * 0.58f
                ),
                radius = dw * 0.58f,
                center = Offset(cx, cy)
            )
            // Counter-rotating crescent arcs glowing in pure black void behind her hair
            val r1 = dw * (0.43f + pulse * 0.025f)
            drawArc(
                color = Color(0xFFA78BFA).copy(alpha = 0.52f),
                startAngle = (t * 28f) % 360f,
                sweepAngle = 115f,
                useCenter = false,
                topLeft = Offset(cx - r1, cy - r1),
                size = Size(r1 * 2f, r1 * 2f),
                style = Stroke(width = 2.2f, cap = StrokeCap.Round)
            )
            drawArc(
                color = Color(0xFF34D399).copy(alpha = 0.40f),
                startAngle = (-t * 22f + 180f) % 360f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(cx - r1 * 1.07f, cy - r1 * 1.07f),
                size = Size(r1 * 2.14f, r1 * 2.14f),
                style = Stroke(width = 1.6f, cap = StrokeCap.Round)
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            val sway = sin(t * 1.45f) * 0.008f
            val breath = sin(t * 2.15f) * 0.004f
            // Measured exact eye & choker coordinates in reze_bun.aart
            val leftEye = Offset(ox + (0.285f + sway) * dw, oy + (0.509f - breath) * dh)
            val rightEye = Offset(ox + (0.519f + sway) * dw, oy + (0.417f - breath) * dh)
            val chokerPin = Offset(ox + (0.64f + sway * 0.4f) * dw, oy + (0.72f - breath) * dh)

            // Signature blink & glowing emerald eye cross-flare
            val blink = computeBlink(t, period = 4.2f, phase = 1.9f)
            drawBlinkShade(leftEye, dw * 0.068f, dh * 0.032f, blink, Color(0xFF1F1E33))
            drawBlinkShade(rightEye, dw * 0.072f, dh * 0.032f, blink, Color(0xFF1F1E33))

            val flare = (0.48f + 0.52f * sin(t * 3.4f)) * (1f - blink)
            drawStarFlare(leftEye, dw * 0.036f, Color(0xFF34D399), flare * 0.85f, t * 0.6f)
            drawStarFlare(rightEye, dw * 0.038f, Color(0xFF34D399), flare * 0.85f, -t * 0.6f)

            // Reze's signature choker-pin spark burst every 3.0 seconds!
            val sparkCycle = t % 3.0f
            if (sparkCycle < 0.72f) {
                val p = sparkCycle / 0.72f
                val alpha = (1f - p)
                drawStarFlare(chokerPin, dw * (0.04f + p * 0.065f), Color(0xFFFDE047), alpha * 0.95f, p * 2.2f)
                for (si in 0 until 8) {
                    val ang = si * (Math.PI.toFloat() / 4f) + t * 0.4f
                    val len = dw * (0.03f + p * 0.14f)
                    val end = Offset(chokerPin.x + cos(ang) * len, chokerPin.y + sin(ang) * len)
                    drawLine(
                        color = if (si % 2 == 0) Color(0xFFFDE68A).copy(alpha = alpha) else Color(0xFFC4B5FD).copy(alpha = alpha),
                        start = Offset(chokerPin.x + cos(ang) * (len * 0.45f), chokerPin.y + sin(ang) * (len * 0.45f)),
                        end = end,
                        strokeWidth = 2.0f * alpha + 0.8f,
                        cap = StrokeCap.Round
                    )
                }
            }

            // Orbiting violet/emerald fireflies around her pure-black silhouette
            for (i in 0 until 18) {
                val ang = t * (0.55f + hash2d(i, 11) * 0.5f) + i * (Math.PI.toFloat() * 2f / 18f)
                val rad = dw * (0.40f + hash2d(i, 23) * 0.16f)
                val fx = ox + dw * 0.49f + cos(ang) * rad
                val fy = oy + dh * 0.45f + sin(ang * 1.15f) * rad * 0.82f
                val tw = 0.4f + 0.6f * sin(t * 3.8f + i * 1.7f)
                val col = if (i % 3 == 0) Color(0xFF6EE7B7) else Color(0xFFC4B5FD)
                drawCircle(col.copy(alpha = tw * 0.9f), radius = 1.8f + tw * 2.0f, center = Offset(fx, fy))
            }
        }
    )
}

/**
 * 3. Ellen — Crimson Shark (186×146 = 27,156 RGB chars!)
 * Signature animation: calm breathing & crimson hair-tip flutter + sweeping diagonal crimson
 * speedline slashes behind her + ruby-red glowing eye flares + lollipop glint + rising red embers!
 */
@Composable
fun PortraitEllenRedWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.42f else 1f
    PortraitAsciiWidget(
        assetName = "ellen_red.aart",
        title = "ELLEN // CRIMSON SHARK",
        badge = "186×146 · 27K CH",
        accentColor = Color(0xFFFB7185),
        speed = speed,
        breathAmp = 0.012f,
        hairSwayAmp = 0.019f,
        tiltAmp = 0.009f,
        underlayDraw = { t, ox, oy, dw, dh ->
            val pulse = 0.5f + 0.5f * sin(t * 2.6f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF9F1239).copy(alpha = 0.30f + pulse * 0.14f),
                        Color.Black
                    ),
                    center = Offset(ox + dw * 0.42f, oy + dh * 0.52f),
                    radius = dw * 0.72f
                ),
                topLeft = Offset(ox, oy),
                size = Size(dw, dh)
            )
        },
        overlayDraw = { t, ox, oy, dw, dh ->
            val sway = sin(t * 1.45f) * 0.007f
            val breath = sin(t * 2.15f) * 0.004f
            // Measured exact eye & crimson hair landmarks in ellen_red.aart
            val leftEye = Offset(ox + (0.325f + sway) * dw, oy + (0.480f - breath) * dh)
            val rightEye = Offset(ox + (0.621f + sway) * dw, oy + (0.534f - breath) * dh)
            val lollipop = Offset(ox + (0.39f + sway * 0.5f) * dw, oy + (0.70f - breath) * dh)

            // Signature cool shark blink & blazing ruby-red eye glow flares
            val blink = computeBlink(t, period = 5.1f, phase = 2.7f)
            drawBlinkShade(leftEye, dw * 0.075f, dh * 0.036f, blink, Color(0xFF231820))
            drawBlinkShade(rightEye, dw * 0.078f, dh * 0.036f, blink, Color(0xFF231820))

            val rubyPulse = (0.55f + 0.45f * sin(t * 3.6f)) * (1f - blink)
            drawStarFlare(leftEye, dw * 0.042f, Color(0xFFFB7185), rubyPulse * 0.90f, t * 0.5f)
            drawStarFlare(rightEye, dw * 0.044f, Color(0xFFFB7185), rubyPulse * 0.90f, -t * 0.5f)

            // Subtle glint traveling on lollipop stick
            val lolliGlint = max(0f, sin(t * 2.8f - 1.2f))
            if (lolliGlint > 0.7f) {
                drawStarFlare(lollipop, dw * 0.025f, Color.White, (lolliGlint - 0.7f) * 3f, 0.35f)
            }

            // Signature diagonal crimson slash flash sweeping periodically across the frame!
            val slashCycle = t % 3.6f
            if (slashCycle < 0.48f) {
                val p = slashCycle / 0.48f
                val alpha = sin(p * Math.PI.toFloat())
                val startX = ox + dw * (-0.08f + p * 0.35f)
                val startY = oy + dh * (0.95f - p * 0.25f)
                val endX = ox + dw * (0.75f + p * 0.32f)
                val endY = oy + dh * (0.08f - p * 0.14f)
                drawLine(
                    color = Color(0xFFE11D48).copy(alpha = alpha * 0.48f),
                    start = Offset(startX, startY),
                    end = Offset(endX, endY),
                    strokeWidth = 9f * alpha,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color(0xFFFFE4E6).copy(alpha = alpha * 0.85f),
                    start = Offset(startX, startY),
                    end = Offset(endX, endY),
                    strokeWidth = 2.6f * alpha,
                    cap = StrokeCap.Round
                )
            }

            // Rising glowing crimson embers streaming off her vibrant red inner hair tips
            for (i in 0 until 26) {
                val originX = if (i < 18) 0.04f + hash2d(i, 5) * 0.22f else 0.78f + hash2d(i, 11) * 0.19f
                val prog = (hash2d(i, 29) + t * (0.28f + hash2d(i, 37) * 0.32f)) % 1f
                val px = ox + (originX + sin(t * 2.8f + i) * 0.025f) * dw
                val py = oy + (0.76f - prog * 0.72f) * dh
                val fade = sin(prog * Math.PI.toFloat()).coerceIn(0f, 1f)
                val col = if (i % 4 == 0) Color(0xFFFDE68A) else if (i % 2 == 0) Color(0xFFFB7185) else Color(0xFFE11D48)
                drawCircle(col.copy(alpha = fade * 0.9f), radius = 1.6f + fade * 2.6f, center = Offset(px, py))
            }
        }
    )
}
