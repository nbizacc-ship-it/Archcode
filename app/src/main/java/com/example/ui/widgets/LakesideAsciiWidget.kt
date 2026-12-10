package com.example.ui.widgets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private val LAKESIDE_CODE_LINES = listOf(
    "def wind(t):",
    "    return 0.8 * sin(TAU * 0.15 * t) + 0.35 * sin(TAU * 0.25 * t)",
    "def seasons(t):",
    "    k = int(t // T_STEP) % 4  # spring -> summer -> autumn -> winter",
    "    m = smooth((t - k * T_STEP - T_SEASON) / T_CHANGE)",
    "    return blend_palette(k, (k + 1) % 4, m)",
    "def lake(self, img, t, w):",
    "    rip = 0.015 * sin(y * 54.0 - t * 3.4 + x * 11.0)",
    "    glint = max(0.0, sin(x * 78.0 + t * 5.2) * cos(y * 42.0 - t * 2.1))",
    "    return mix(reflect(sky, rip), water_tint(w), glint)",
    "def swing(self, img, t):",
    "    th = 0.068 * sin(TAU * t / SWING_PERIOD)",
    "    for rx in ROPES: draw_rope(rx, SEAT_Y, th)",
    "def canopy(img, t, w, leafage):",
    "    sway = wind(t) * (hang_depth ** 1.3)",
    "    col = lerp(leaf_sun(w), leaf_shade(w), noise(gx, gy))",
    "def snow(self, img, t, w):",
    "    yf = (y0 + t * fall_speed) % 1.0",
    "    xf = x0 + 0.02 * sin(t * 1.8 + seed)",
    "    if w.winter > 0.15: plot_flake(xf, yf, w.winter)"
)

private fun smooth01(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun hash01(x: Int, y: Int): Float {
    var n = x * 374761393 + y * 668265263
    n = (n xor (n ushr 13)) * 1274126177
    return ((n xor (n ushr 16)) and 0x7fffffff) / 2147483647f
}

@Composable
fun LakesideAsciiWidget(
    telemetry: WidgetTelemetry,
    compactPreview: Boolean = false
) {
    val tokens = LocalRiceTokens.current
    var elapsedSec by remember { mutableFloatStateOf(1.2f) }

    LaunchedEffect(telemetry.isStreaming) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    val speed = if (telemetry.isStreaming) 1.35f else 1.0f
                    elapsedSec = (elapsedSec + dt * speed) % 20f
                }
                lastNanos = now
            }
        }
    }

    // Season cycle over 20s: 0..5 spring, 5..10 summer, 10..15 autumn, 15..20 winter
    val stepLen = 5.0f
    val k = ((elapsedSec / stepLen).toInt()).coerceIn(0, 3)
    val localPhase = (elapsedSec - k * stepLen) / stepLen
    val blendM = smooth01((localPhase - 0.68f) / 0.32f)
    val seasonNames = remember { arrayOf("spring", "summer", "autumn", "winter") }
    val seasonWeights = remember(elapsedSec) {
        FloatArray(4).also { w ->
            w[k] = 1f - blendM
            w[(k + 1) % 4] = blendM
        }
    }
    val wSpring = seasonWeights[0]
    val wSummer = seasonWeights[1]
    val wAutumn = seasonWeights[2]
    val wWinter = seasonWeights[3]

    val activeSeason = seasonNames[k]
    val swingDeg = (3.8f * sin(elapsedSec * 1.45f))
    val windVal = 0.8f * sin(elapsedSec * 0.9f) + 0.35f * sin(elapsedSec * 1.6f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070A0F))
    ) {
        // Dot-matrix ASCII lakeside scene
        Box(
            modifier = Modifier
                .weight(if (compactPreview) 1f else 0.70f)
                .fillMaxWidth()
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cols = if (compactPreview) 48 else 64
                val rows = if (compactPreview) 22 else 34
                val cellW = size.width / cols
                val cellH = size.height / rows
                val dotW = (cellW * 0.78f).coerceAtLeast(1.5f)
                val dotH = (cellH * 0.78f).coerceAtLeast(1.5f)
                val dotRadius = CornerRadius(min(dotW, dotH) * 0.25f)

                val skyTopR = lerpF(0.06f, 0.11f, wSummer) * (1f - wAutumn - wWinter) + 0.14f * wAutumn + 0.06f * wWinter
                val skyTopG = lerpF(0.18f, 0.24f, wSummer) * (1f - wAutumn - wWinter) + 0.09f * wAutumn + 0.09f * wWinter
                val skyTopB = lerpF(0.22f, 0.28f, wSummer) * (1f - wAutumn - wWinter) + 0.12f * wAutumn + 0.18f * wWinter

                val skyHorR = 0.62f * wSpring + 0.74f * wSummer + 0.88f * wAutumn + 0.45f * wWinter
                val skyHorG = 0.84f * wSpring + 0.92f * wSummer + 0.56f * wAutumn + 0.55f * wWinter
                val skyHorB = 0.72f * wSpring + 0.78f * wSummer + 0.34f * wAutumn + 0.72f * wWinter

                val leafSunR = 0.58f * wSpring + 0.68f * wSummer + 0.95f * wAutumn + 0.62f * wWinter
                val leafSunG = 0.88f * wSpring + 0.92f * wSummer + 0.46f * wAutumn + 0.68f * wWinter
                val leafSunB = 0.34f * wSpring + 0.32f * wSummer + 0.14f * wAutumn + 0.76f * wWinter

                val leafShadeR = 0.10f * wSpring + 0.08f * wSummer + 0.38f * wAutumn + 0.18f * wWinter
                val leafShadeG = 0.36f * wSpring + 0.34f * wSummer + 0.14f * wAutumn + 0.20f * wWinter
                val leafShadeB = 0.18f * wSpring + 0.14f * wSummer + 0.08f * wAutumn + 0.28f * wWinter

                val leafDensity = (0.92f * wSpring + 1.0f * wSummer + 0.75f * wAutumn + 0.06f * wWinter)
                val sunGlowStrength = (1f - 0.65f * wWinter)
                val swingRad = swingDeg * (PI.toFloat() / 180f)
                val pivotY = 0.18f
                val ropeLen = 0.48f
                val swingShiftX = sin(swingRad) * ropeLen
                val seatY = pivotY + cos(swingRad) * ropeLen

                for (gy in 0 until rows) {
                    val ny = gy / (rows - 1f)
                    for (gx in 0 until cols) {
                        val nx = gx / (cols - 1f)
                        val seed = hash01(gx, gy)

                        // 1. Base Sky + Sunbeams + Horizon
                        val sunDist = kotlin.math.hypot((nx - 0.30f) * 1.2f, ny - 0.26f)
                        val sunCore = (1f - (sunDist / 0.34f).coerceIn(0f, 1f)).pow(2.2f) * sunGlowStrength
                        val beamCoord = (nx * 0.82f + ny * 0.55f)
                        val beamWave = max(0f, sin(beamCoord * 28f - elapsedSec * 0.25f)) *
                            smooth01(1f - abs(nx - 0.42f) * 1.5f) *
                            smooth01(1f - abs(ny - 0.36f) * 1.6f) * 0.32f * sunGlowStrength

                        var r = lerpF(skyTopR, skyHorR, ny.coerceIn(0f, 0.72f) / 0.72f)
                        var g = lerpF(skyTopG, skyHorG, ny.coerceIn(0f, 0.72f) / 0.72f)
                        var b = lerpF(skyTopB, skyHorB, ny.coerceIn(0f, 0.72f) / 0.72f)

                        r += sunCore * 0.34f + beamWave * 0.30f
                        g += sunCore * 0.32f + beamWave * 0.26f
                        b += sunCore * 0.18f + beamWave * 0.10f

                        // 2. Distant Treeline Silhouette (horizon ~ 0.58)
                        val farShoreY = 0.56f + 0.025f * sin(nx * 19f) + 0.015f * cos(nx * 41f)
                        if (ny in farShoreY..0.61f) {
                            r = lerpF(r, leafShadeR * 0.9f, 0.72f)
                            g = lerpF(g, leafShadeG * 0.9f, 0.72f)
                            b = lerpF(b, leafShadeB * 1.1f, 0.72f)
                        }

                        // 3. Lake Reflection & Shimmer (ny in 0.60..0.86)
                        if (ny > 0.60f && ny <= 0.87f) {
                            val waterDepth = ((ny - 0.60f) / 0.27f).coerceIn(0f, 1f)
                            val rip = sin(ny * 62f - elapsedSec * 3.3f + nx * 10f)
                            val glint = max(0f, sin(nx * 54f + elapsedSec * 2.2f + ny * 18f) * rip)
                            val reflectGlow = smooth01(1f - abs(nx - 0.34f) * 2.2f) * (1f - waterDepth * 0.55f)
                            val waterR = (0.06f * wSpring + 0.07f * wSummer + 0.14f * wAutumn + 0.12f * wWinter) + reflectGlow * skyHorR * 0.48f
                            val waterG = (0.30f * wSpring + 0.34f * wSummer + 0.22f * wAutumn + 0.24f * wWinter) + reflectGlow * skyHorG * 0.48f
                            val waterB = (0.44f * wSpring + 0.48f * wSummer + 0.28f * wAutumn + 0.42f * wWinter) + reflectGlow * skyHorB * 0.45f
                            val sparkle = if (glint > 0.72f && seed > 0.35f) (glint - 0.72f) * 2.6f else 0f
                            r = waterR + sparkle * (0.6f + 0.3f * wWinter)
                            g = waterG + sparkle * (0.7f + 0.2f * wWinter)
                            b = waterB + sparkle * 0.8f

                            // Expanding fish ripple ring
                            val ripAge = (elapsedSec % 5f) / 2.2f
                            if (ripAge < 1f) {
                                val distRip = kotlin.math.hypot((nx - 0.32f) * 1.4f, (ny - 0.74f) * 3.5f)
                                if (abs(distRip - ripAge * 0.18f) < 0.025f) {
                                    r += 0.25f * (1f - ripAge)
                                    g += 0.30f * (1f - ripAge)
                                    b += 0.35f * (1f - ripAge)
                                }
                            }
                        }

                        // 4. Grassy Bank (ny > 0.85 or foreground hill on right/left)
                        val hillY = 0.85f - 0.06f * smooth01((nx - 0.65f) / 0.35f) - 0.025f * sin(nx * 14f)
                        if (ny >= hillY) {
                            val bladeLight = 0.75f + 0.35f * seed
                            r = (0.12f * wSpring + 0.14f * wSummer + 0.46f * wAutumn + 0.68f * wWinter) * bladeLight
                            g = (0.44f * wSpring + 0.48f * wSummer + 0.24f * wAutumn + 0.75f * wWinter) * bladeLight
                            b = (0.16f * wSpring + 0.14f * wSummer + 0.10f * wAutumn + 0.88f * wWinter) * bladeLight
                            // Fallen autumn leaves / winter snow litter
                            if (wAutumn > 0.2f && seed > 0.82f) {
                                r = 0.85f; g = 0.34f; b = 0.14f
                            }
                        }

                        // 5. Willow Trunk & Arching Upper Limb
                        val trunkCenterX = 0.86f + 0.015f * sin(ny * 8f)
                        val trunkHalfW = 0.048f + (ny - 0.5f).coerceAtLeast(0f) * 0.06f
                        val inTrunk = ny >= 0.14f && ny <= 0.88f && abs(nx - trunkCenterX) < trunkHalfW
                        val limbCurveY = 0.16f + (0.86f - nx) * 0.05f + 0.03f * sin(nx * 9f)
                        val limbHalfH = 0.032f * smooth01((nx - 0.24f) / 0.6f)
                        val inLimb = nx in 0.26f..0.88f && abs(ny - limbCurveY) < limbHalfH
                        if (inTrunk || inLimb) {
                            val grain = 0.72f + 0.35f * sin(ny * 45f + nx * 60f)
                            r = lerpF(0.24f, 0.55f, wWinter) * grain
                            g = lerpF(0.16f, 0.58f, wWinter) * grain
                            b = lerpF(0.12f, 0.68f, wWinter) * grain
                        }

                        // 6. Willow Swing (2 ropes + wooden seat)
                        val rxLeftTop = 0.44f
                        val rxRightTop = 0.56f
                        if (ny in pivotY..seatY) {
                            val frac = ((ny - pivotY) / ropeLen).coerceIn(0f, 1f)
                            val xL = rxLeftTop + swingShiftX * frac
                            val xR = rxRightTop + swingShiftX * frac
                            if (abs(nx - xL) < 0.012f || abs(nx - xR) < 0.012f) {
                                r = 0.82f; g = 0.76f; b = 0.62f
                            }
                        }
                        val seatMinX = rxLeftTop + swingShiftX - 0.025f
                        val seatMaxX = rxRightTop + swingShiftX + 0.025f
                        if (nx in seatMinX..seatMaxX && abs(ny - seatY) < 0.020f) {
                            r = 0.76f; g = 0.48f; b = 0.24f
                            if (wWinter > 0.3f && ny < seatY) {
                                r = lerpF(r, 0.88f, wWinter)
                                g = lerpF(g, 0.92f, wWinter)
                                b = lerpF(b, 0.98f, wWinter)
                            }
                        }

                        // 7. Swaying Hanging Willow Canopy & Curtain Vines
                        val vineWave = (nx * 44f).toInt()
                        val vineAnchor = 0.05f + 0.14f * hash01(vineWave, 7)
                        val vineReach = 0.32f + 0.36f * hash01(vineWave, 19)
                        val swayX = windVal * 0.028f * ((ny - vineAnchor).coerceAtLeast(0f))
                        val vineCol = (((nx + swayX) * 44f).toInt())
                        val isVineStrand = (vineCol % 2 == 0) || nx > 0.64f
                        val inCanopyCrown = ny < 0.26f && (nx > 0.18f || ny < 0.14f)
                        val inHangingVine = ny in vineAnchor..(vineAnchor + vineReach) && isVineStrand &&
                            (nx < 0.36f || nx > 0.60f || ny < 0.25f) // Keep center clearing slightly open around the swing

                        if ((inCanopyCrown || inHangingVine) && seed < (0.18f + leafDensity * 0.78f)) {
                            val sunMix = (1f - nx * 0.55f) * 0.6f + 0.4f * seed
                            r = lerpF(leafShadeR, leafSunR, sunMix.coerceIn(0f, 1f))
                            g = lerpF(leafShadeG, leafSunG, sunMix.coerceIn(0f, 1f))
                            b = lerpF(leafShadeB, leafSunB, sunMix.coerceIn(0f, 1f))
                        }

                        // 8. Falling Autumn Leaves & Drifting Winter Snowflakes
                        if (wAutumn > 0.15f) {
                            val leafSlot = gx % 7 == 0
                            val fallY = ((seed * 3.1f + elapsedSec * (0.16f + (gx % 3) * 0.04f)) % 0.88f)
                            if (leafSlot && abs(ny - fallY) < 0.022f && seed > 0.45f) {
                                r = 0.96f; g = 0.44f + 0.3f * seed; b = 0.12f
                            }
                        }
                        if (wWinter > 0.12f) {
                            val snowRate = 0.14f + (gx % 4) * 0.05f
                            val snowY = ((hash01(gx, 91) + elapsedSec * snowRate) % 1.0f)
                            val snowX = (hash01(gx, 37) + 0.03f * sin(elapsedSec * 1.4f + gx)) % 1.0f
                            if (abs(ny - snowY) < 0.024f && abs(nx - snowX) < 0.03f && hash01(gx, gy) > 0.55f) {
                                r = lerpF(r, 0.94f, wWinter)
                                g = lerpF(g, 0.97f, wWinter)
                                b = lerpF(b, 1.00f, wWinter)
                            }
                        }

                        val cr = r.coerceIn(0f, 1f)
                        val cg = g.coerceIn(0f, 1f)
                        val cb = b.coerceIn(0f, 1f)
                        val luma = cr * 0.3f + cg * 0.59f + cb * 0.11f

                        val px = gx * cellW + (cellW - dotW) * 0.5f
                        val py = gy * cellH + (cellH - dotH) * 0.5f

                        // Subtle bloom halo on sunlit/sparkle pixels
                        if (luma > 0.62f) {
                            drawRoundRect(
                                color = Color(cr, cg, cb, 0.24f),
                                topLeft = Offset(px - cellW * 0.25f, py - cellH * 0.25f),
                                size = Size(dotW + cellW * 0.5f, dotH + cellH * 0.5f),
                                cornerRadius = dotRadius
                            )
                        }
                        drawRoundRect(
                            color = Color(cr, cg, cb, 1f),
                            topLeft = Offset(px, py),
                            size = Size(dotW, dotH),
                            cornerRadius = dotRadius
                        )
                    }
                }
            }

            // Top-right frame timer HUD matching the video
            Text(
                text = String.format(Locale.US, "t %05.2fs", elapsedSec),
                fontFamily = tokens.codeFont,
                fontSize = 9.5.sp,
                color = Color(0xFFE6EDF3).copy(alpha = 0.85f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            )

            // Bottom-left seasonal HUD overlay matching the video
            Text(
                text = String.format(Locale.US, "%s · swing %+.1f°", activeSeason, swingDeg),
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                color = Color(0xFFE6EDF3).copy(alpha = 0.88f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(Color(0x66070A0F))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        // Bottom live scrolling code strip (`lakeside.py`) in full mode
        if (!compactPreview) {
            Column(
                modifier = Modifier
                    .weight(0.30f)
                    .fillMaxWidth()
                    .background(Color(0xFF0A0D14))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "lakeside.py",
                        fontFamily = tokens.codeFont,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accent
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(tokens.statusGreen)
                        )
                        Text(
                            text = "running · 30 fps",
                            fontFamily = tokens.codeFont,
                            fontSize = 9.sp,
                            color = tokens.textMuted
                        )
                    }
                }

                val startLine = ((elapsedSec * 1.1f).toInt()) % LAKESIDE_CODE_LINES.size
                for (offset in 0..2) {
                    val idx = (startLine + offset) % LAKESIDE_CODE_LINES.size
                    val codeLine = LAKESIDE_CODE_LINES[idx]
                    val lineNum = 175 + idx * 18
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = tokens.textMuted)) {
                                append("$lineNum  ")
                            }
                            val color = when {
                                codeLine.trimStart().startsWith("def ") -> tokens.secondaryAccent
                                "#" in codeLine -> tokens.statusGreen
                                else -> tokens.textPrimary
                            }
                            withStyle(SpanStyle(color = color)) {
                                append(codeLine)
                            }
                        },
                        fontFamily = tokens.codeFont,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
