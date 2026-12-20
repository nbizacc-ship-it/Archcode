package com.example.ui.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// ── 1. Mythic Saturn — Golden/Amber/Rose Phosphor Ringed Planet (inspired by Screenshot_20261221-010440)
@Composable
fun MythicSaturnWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 1f)
    val glyphs = ".,:+*ox08%#@"
    MythicGlyphCanvas(
        title = "SATURN // PHOSPHOR RING",
        badge = "OLED 60FPS",
        accentColor = Color(0xFFFDE68A),
        cols = 88,
        rows = 46,
        cellAspect = 0.60f,
        bloomStrength = 1.25f
    ) { w, h ->
        // Subtle distant twinkling starfield
        for (i in 0 until 42) {
            val sx = (hash2d(i, 101) * w).toInt()
            val sy = (hash2d(i, 211) * h).toInt()
            val tw = 0.45f + 0.55f * sin(t * 2.2f + i * 1.9f)
            if (tw > 0.55f) {
                val sc = rgb((120 * tw).toInt(), (135 * tw).toInt(), (185 * tw).toInt())
                plot(sx, sy, if (tw > 0.9f) '+' else '.', sc, z = -10f, bloom = if (tw > 0.9f) 0.3f else 0f)
            }
        }

        val cx = w * 0.50f
        val cy = h * 0.52f
        val tilt = 0.36f // iconic diagonal tilt matching reference
        val cosT = cos(tilt)
        val sinT = sin(tilt)

        // Light coming from upper-left-front
        val lx = -0.58f
        val ly = -0.44f
        val lz = 0.68f

        val planetR = 12.2f
        val ringInner = 15.8f
        val ringOuter = 30.8f

        // Sphere shading (planet body)
        for (py in 0 until h) {
            val dy = (py - cy) * 1.66f // compensate tall monospace cell aspect
            for (px in 0 until w) {
                val dx = px - cx
                val rx = dx * cosT + dy * sinT
                val ry = -dx * sinT + dy * cosT
                val d2 = rx * rx + ry * ry
                if (d2 <= planetR * planetR) {
                    val nz = sqrt((planetR * planetR - d2).coerceAtLeast(0f)) / planetR
                    val nx = rx / planetR
                    val ny = ry / planetR

                    // Atmospheric bands + slight swirl
                    val band = sin(ny * 10.5f + sin(nx * 2.5f + t * 0.45f) * 0.4f) * 0.5f + 0.5f
                    val band2 = cos(ny * 21f - t * 0.25f) * 0.5f + 0.5f
                    val lambert = (nx * lx + ny * ly + nz * lz).coerceIn(0f, 1f)
                    val lit = (0.14f + 0.86f * lambert * (0.72f + 0.28f * band)).coerceIn(0f, 1f)
                    val rim = (1f - nz)
                    val color = exactGradient(
                        (lit * 0.82f + band2 * 0.14f).coerceIn(0f, 1f),
                        rgb(38, 18, 52),     // shadow violet
                        rgb(165, 72, 108),   // rose terminator
                        rgb(235, 138, 72),   // amber band
                        rgb(254, 212, 102),  // golden midtone
                        rgb(255, 248, 210)   // cream highlight
                    )
                    val edgeTint = if (rim > 0.72f && lambert > 0.25f) {
                        blendRgb(color, rgb(255, 224, 245), (rim - 0.72f) * 1.4f)
                    } else color

                    val chIdx = (lit * (glyphs.length - 1)).toInt().coerceIn(0, glyphs.length - 1)
                    plot(px, py, glyphs[chIdx], edgeTint, z = nz, bloom = if (lit > 0.58f) lit * 0.85f else 0.18f)
                }
            }
        }

        // Elliptical tilted phosphor rings (front & back depth-tested properly)
        val ringSteps = 440
        val radSteps = 32
        for (ri in 0..radSteps) {
            val frac = ri.toFloat() / radSteps
            val rad = ringInner + (ringOuter - ringInner) * frac
            // Cassini division gap
            if (frac in 0.56f..0.64f) continue
            // Subtle inner gap
            if (frac in 0.19f..0.22f) continue

            val ringDensity = when {
                frac < 0.20f -> 0.55f
                frac < 0.56f -> 0.96f
                frac < 0.76f -> 0.82f
                else -> 0.62f * (1f - (frac - 0.76f) / 0.24f) + 0.25f
            }

            for (ai in 0 until ringSteps) {
                val a = (ai.toFloat() / ringSteps) * (2f * Math.PI.toFloat()) + t * 0.18f
                val ux = cos(a) * rad
                val uy = sin(a) * rad * 0.34f // perspective foreshortening of ring plane
                val uz = sin(a) * 1.2f        // > 0 means in front of planet

                val wx = ux * cosT - uy * sinT
                val wy = ux * sinT + uy * cosT
                val px = (cx + wx).toInt()
                val py = (cy + wy / 1.66f).toInt()
                if (px !in 0 until w || py !in 0 until h) continue

                // Planet shadow cone cast on back-right ring
                var shadow = 1f
                if (uz < 0f && ux > 1.5f && abs(uy) < planetR * 0.52f) {
                    shadow = 0.20f
                }

                val shimmer = 0.84f + 0.16f * sin(a * 9f + frac * 18f - t * 2.1f)
                val b = (ringDensity * shadow * shimmer).coerceIn(0.08f, 1f)
                if (b < 0.14f) continue

                val col = exactGradient(
                    frac,
                    rgb(255, 240, 175), // bright inner cream-gold
                    rgb(251, 191, 90),  // warm amber
                    rgb(244, 155, 190), // soft pink-gold dust
                    rgb(186, 155, 252), // violet outer halo
                    rgb(255, 250, 232)  // icy white edge
                )
                val litCol = scaleRgb(col, 0.35f + 0.85f * b)
                val glyph = when {
                    b > 0.86f -> '@'
                    b > 0.72f -> '%'
                    b > 0.58f -> '8'
                    b > 0.44f -> '0'
                    b > 0.30f -> 'x'
                    b > 0.20f -> '+'
                    else -> ':'
                }
                val depthZ = if (uz > 0f) 2f + uz else -2f + uz
                plot(px, py, glyph, litCol, z = depthZ, bloom = if (b > 0.50f) b * 0.9f else 0.12f)
            }
        }
    }
}

// ── 2. Mythic Waves + live waves.py panel (inspired by Screenshot_20261221-010538)
@Composable
fun MythicWavesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.35f else 1f)
    val foamChars = " .,:~+oxO8@"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.68f)
        ) {
            MythicGlyphCanvas(
                title = "WAVES // SURF SHADER",
                badge = "LIVE",
                accentColor = Color(0xFF5EEAD4),
                cols = 86,
                rows = 30,
                cellAspect = 0.62f,
                bloomStrength = 1.15f
            ) { w, h ->
                for (y in 0 until h) {
                    val yn = y.toFloat() / h
                    for (x in 0 until w) {
                        val xn = x.toFloat() / w
                        // Diagonal shoreline running bottom-left -> top-right
                        val diag = xn - (0.78f - yn * 0.56f)
                        val swell = sin(yn * 11f - t * 2.2f + xn * 2.5f) * 0.055f +
                            sin(yn * 21f + t * 1.6f) * 0.025f
                        val turb = fbm(xn * 5.5f + t * 0.55f, yn * 4.5f - t * 0.35f) * 0.18f
                        val edge = diag - swell - (turb - 0.09f) * 0.6f

                        if (edge < 0.03f) {
                            // Deep dark sea with luminous cyan wave crests
                            val waveBand = (sin((edge * 26f) + t * 3.1f + turb * 6f) * 0.5f + 0.5f)
                            val crestMask = exp(-abs(edge) * 7.5f)
                            val foam = (crestMask * (0.62f + 0.65f * turb) + waveBand * exp(-abs(edge) * 3.2f) * 0.45f)
                                .coerceIn(0f, 1f)
                            val deepNoise = (waveBand * 0.25f + turb * 0.35f) * exp(-abs(edge) * 1.4f)
                            val v = maxOf(foam, deepNoise)
                            if (v > 0.09f) {
                                val col = exactGradient(
                                    v,
                                    rgb(6, 26, 30),      // midnight sea
                                    rgb(18, 92, 96),     // deep teal
                                    rgb(56, 178, 172),   // luminous turquoise
                                    rgb(168, 244, 236),  // seafoam
                                    rgb(252, 255, 254)   // white breaker
                                )
                                val ch = foamChars[(v * (foamChars.length - 1)).toInt().coerceIn(0, foamChars.length - 1)]
                                plot(x, y, ch, col, bloom = if (v > 0.52f) v * 0.95f else 0.1f)
                            }
                        } else if (edge < 0.28f) {
                            // Scattered warm wet-sand sparkles receding behind the foam
                            val sparkle = hash2d(x, y + (t * 2f).toInt() % 3)
                            val falloff = (1f - edge / 0.28f)
                            if (sparkle > 0.72f + (1f - falloff) * 0.2f) {
                                val col = blendRgb(rgb(96, 62, 42), rgb(210, 175, 138), falloff * 0.7f)
                                val ch = if (sparkle > 0.92f) '+' else '.'
                                plot(x, y, ch, col, bloom = 0.18f * falloff)
                            }
                        }
                    }
                }
            }
        }

        // macOS-style live syntax-highlighted waves.py panel
        val pulse = ((t * 10f).toInt() % 100)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.32f)
                .padding(horizontal = 8.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF16161B))
                .border(1.dp, Color(0xFF2B2B35), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFFF5F56)))
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFFFBD2E)))
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF27C93F)))
                Spacer(Modifier.weight(1f))
                Text(
                    text = "waves.py",
                    fontFamily = tokens.codeFont,
                    fontSize = 9.5.sp,
                    color = Color(0xFFC4C8D4)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "t=0.${pulse.toString().padStart(2, '0')}",
                    fontFamily = tokens.codeFont,
                    fontSize = 8.5.sp,
                    color = Color(0xFF5EEAD4)
                )
            }
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF5A6072))) { append(" 7 ") }
                    withStyle(SpanStyle(color = Color(0xFF7AA2F7))) { append("FOAM") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append(" = ") }
                    withStyle(SpanStyle(color = Color(0xFFF38BA8))) { append("\".,~+oxO8@\"") }
                },
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1
            )
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF5A6072))) { append("10 ") }
                    withStyle(SpanStyle(color = Color(0xFFCBA6F7))) { append("def ") }
                    withStyle(SpanStyle(color = Color(0xFFF9E2AF))) { append("waves") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append("(t): ") }
                    withStyle(SpanStyle(color = Color(0xFF7AA2F7))) { append("SECONDS") }
                },
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1
            )
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF5A6072))) { append("12 ") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append("  edge, v = ") }
                    withStyle(SpanStyle(color = Color(0xFFF9E2AF))) { append("drift") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append("(t, ") }
                    withStyle(SpanStyle(color = Color(0xFF7AA2F7))) { append("SWELL") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append(")") }
                },
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1
            )
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF5A6072))) { append("14 ") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append("  surf = ") }
                    withStyle(SpanStyle(color = Color(0xFFF9E2AF))) { append("sea") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append("(t, edge, ") }
                    withStyle(SpanStyle(color = Color(0xFF7AA2F7))) { append("FOAM") }
                    withStyle(SpanStyle(color = Color(0xFFCBD5E1))) { append(")") }
                },
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1
            )
        }
    }
}

// ── 3. Mythic Koi School (inspired by Screenshot_20261221-010329)
@Composable
fun MythicKoiWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.35f else 1f)
    MythicGlyphCanvas(
        title = "KOI // PHOSPHOR SCHOOL",
        badge = "5 KOI",
        accentColor = Color(0xFFFCA5A5),
        cols = 92,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 1.2f
    ) { w, h ->
        data class Fish(
            val yBase: Float,
            val dir: Float,
            val speed: Float,
            val phase: Float,
            val len: Float,
            val thickness: Float,
            val primary: Int,
            val spot: Int
        )

        val school = listOf(
            Fish(0.24f, 1f, 6.8f, 0.0f, 30f, 3.6f, rgb(255, 250, 238), rgb(250, 204, 85)),
            Fish(0.32f, -1f, 5.4f, 1.9f, 26f, 3.0f, rgb(245, 240, 236), rgb(225, 75, 72)),
            Fish(0.46f, 1f, 4.9f, 3.2f, 28f, 3.4f, rgb(252, 246, 240), rgb(245, 118, 66)),
            Fish(0.62f, -1f, 6.1f, 4.6f, 31f, 3.8f, rgb(255, 244, 244), rgb(220, 48, 56)),
            Fish(0.76f, 1f, 5.2f, 2.4f, 25f, 3.0f, rgb(255, 252, 242), rgb(251, 191, 36))
        )

        school.forEachIndexed { idx, f ->
            val span = w + 42f
            val rawX = (t * f.speed + idx * 24f) % span - 21f
            val headX = if (f.dir > 0f) rawX else w - rawX
            val headY = h * f.yBase + sin(t * 1.15f + f.phase) * 2.8f

            // Wake shimmer trailing behind each fish
            for (wk in 1..18) {
                val wx = (headX - f.dir * (f.len + wk * 1.2f)).toInt()
                val wy = (headY + sin(t * 3.8f - wk * 0.45f + f.phase) * 1.5f).toInt()
                val fade = (1f - wk / 18f)
                if (fade > 0.15f && wx in 0 until w && wy in 0 until h) {
                    val wakeCol = scaleRgb(f.primary, fade * 0.24f)
                    plotAdditive(wx, wy, if (fade > 0.55f) '-' else '.', wakeCol, bloom = fade * 0.12f)
                }
            }

            // Sleek undulating body + calico/gold/crimson markings + flowing tail & fins
            val samples = (f.len * 1.5f).toInt()
            for (si in 0..samples) {
                val s = si.toFloat() / samples // 0 = head, 1 = tail tip
                val wagAmp = s * s * 3.2f
                val sway = sin(t * 4.6f - s * 4.4f + f.phase) * wagAmp
                val bx = headX - f.dir * (s * f.len)
                val by = headY + sway

                // Body width profile (tapers sharply at snout and widens into forked tail)
                val halfH = when {
                    s < 0.22f -> f.thickness * sqrt((s / 0.22f).coerceIn(0f, 1f))
                    s < 0.78f -> f.thickness * (1f - (s - 0.22f) / 0.56f * 0.78f)
                    else -> f.thickness * (0.22f + (s - 0.78f) / 0.22f * 0.85f)
                }

                val hSteps = (halfH * 2f).toInt().coerceAtLeast(1)
                for (hi in -hSteps..hSteps) {
                    val vy = hi * 0.55f
                    if (abs(vy) > halfH) continue
                    // Forked tail cutout
                    if (s > 0.86f && abs(vy) < (s - 0.86f) * 8.5f) continue

                    val px = bx.toInt()
                    val py = (by + vy).toInt()
                    if (px !in 0 until w || py !in 0 until h) continue

                    val pat = fbm(s * 6f + idx * 3.1f, vy * 0.7f + idx)
                    val isSpot = pat > 0.54f
                    val isWhiteFlash = (abs(vy) < halfH * 0.35f && s in 0.14f..0.48f) || (pat > 0.68f)
                    val core = 1f - (abs(vy) / (halfH + 0.01f))
                    val col = when {
                        isWhiteFlash -> rgb(255, 255, 255)
                        isSpot -> f.spot
                        else -> scaleRgb(f.primary, 0.55f + 0.45f * core)
                    }
                    val glyph = when {
                        isWhiteFlash && core > 0.5f -> '█'
                        isSpot || core > 0.65f -> '8'
                        core > 0.4f -> 'X'
                        s > 0.75f -> 'x'
                        else -> ':'
                    }
                    val safeGlyph = if (glyph == '█') '#' else glyph
                    plot(px, py, safeGlyph, col, z = 10f - idx * 0.1f + core, bloom = if (isWhiteFlash) 0.95f else 0.42f)
                }

                // Side pectoral fins sweeping gracefully near s = 0.28
                if (s in 0.22f..0.34f) {
                    val finReach = (1f - abs(s - 0.28f) / 0.06f) * 2.8f
                    for (side in listOf(-1f, 1f)) {
                        val fy = (by + side * (halfH + finReach * 0.75f)).toInt()
                        val fx = (bx - f.dir * 1.1f).toInt()
                        plot(fx, fy, if (side < 0f) 'x' else 'X', scaleRgb(f.primary, 0.75f), z = 9f, bloom = 0.35f)
                    }
                }
            }
        }
    }
}
