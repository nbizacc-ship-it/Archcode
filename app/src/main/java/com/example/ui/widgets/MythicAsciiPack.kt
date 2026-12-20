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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// ── 1. Mythic Saturn — Golden/Amber/Rose Phosphor Ringed Planet
@Composable
fun MythicSaturnWidget(telemetry: WidgetTelemetry) {
    val glyphs = ".,:+*ox08%#@"
    MythicGlyphCanvas(
        title = "SATURN // PHOSPHOR RING",
        badge = "OLED 60FPS",
        accentColor = Color(0xFFFDE68A),
        cols = 88,
        rows = 46,
        cellAspect = 0.60f,
        bloomStrength = 0.72f,
        speed = if (telemetry.isStreaming) 1.35f else 1f
    ) { w, h, t ->
        // Calm distant twinkling starfield
        for (i in 0 until 40) {
            val sx = (hash2d(i, 101) * w).toInt()
            val sy = (hash2d(i, 211) * h).toInt()
            val tw = 0.4f + 0.6f * (0.5f + 0.5f * sin(t * 1.6f + i * 1.9f))
            if (tw > 0.55f) {
                val sc = rgb((120 * tw).toInt(), (135 * tw).toInt(), (185 * tw).toInt())
                plot(sx, sy, if (tw > 0.92f) '+' else '.', sc, z = -10f, bloom = 0f)
            }
        }

        val cx = w * 0.50f
        val cy = h * 0.51f + sin(t * 0.45f) * 0.6f
        val tilt = 0.38f + sin(t * 0.25f) * 0.04f
        val cosT = cos(tilt)
        val sinT = sin(tilt)

        // Subtle key light
        val lx = -0.58f
        val ly = -0.42f
        val lz = 0.69f

        val planetR = 11.8f
        val ringInner = 15.6f
        val ringOuter = 31.0f

        // Sphere shading with smooth rotating cloud bands
        for (py in 0 until h) {
            val dy = (py - cy) * 1.66f
            for (px in 0 until w) {
                val dx = px - cx
                val rx = dx * cosT + dy * sinT
                val ry = -dx * sinT + dy * cosT
                val d2 = rx * rx + ry * ry
                if (d2 <= planetR * planetR) {
                    val nz = sqrt((planetR * planetR - d2).coerceAtLeast(0f)) / planetR
                    val nx = rx / planetR
                    val ny = ry / planetR

                    val lon = atan2(nx, nz) + t * 0.45f
                    val band = sin(ny * 10.5f + sin(lon * 2.0f) * 0.35f) * 0.5f + 0.5f
                    val band2 = cos(ny * 20f + lon * 1.2f) * 0.5f + 0.5f

                    val lambert = (nx * lx + ny * ly + nz * lz).coerceIn(0f, 1f)
                    val lit = (0.14f + 0.86f * lambert * (0.72f + 0.28f * band)).coerceIn(0f, 1f)
                    val rim = 1f - nz
                    val color = exactGradient(
                        (lit * 0.82f + band2 * 0.14f).coerceIn(0f, 1f),
                        rgb(42, 20, 56),
                        rgb(168, 76, 112),
                        rgb(235, 142, 74),
                        rgb(254, 214, 108),
                        rgb(255, 248, 216)
                    )
                    val edgeTint = if (rim > 0.72f && lambert > 0.20f) {
                        blendRgb(color, rgb(255, 224, 245), (rim - 0.72f) * 1.4f)
                    } else color

                    val chIdx = (lit * (glyphs.length - 1)).toInt().coerceIn(0, glyphs.length - 1)
                    plot(px, py, glyphs[chIdx], edgeTint, z = nz, bloom = if (lit > 0.62f) lit * 0.7f else 0f)
                }
            }
        }

        // Elliptical phosphor rings with crisp Cassini division and steady Keplerian spin
        val ringSteps = 440
        val radSteps = 30
        for (ri in 0..radSteps) {
            val frac = ri.toFloat() / radSteps
            val rad = ringInner + (ringOuter - ringInner) * frac
            if (frac in 0.55f..0.64f) continue
            if (frac in 0.19f..0.22f) continue

            val ringDensity = when {
                frac < 0.20f -> 0.52f
                frac < 0.55f -> 0.94f
                frac < 0.76f -> 0.80f
                else -> 0.58f * (1f - (frac - 0.76f) / 0.24f) + 0.22f
            }

            val spinSpeed = 0.42f - frac * 0.18f
            for (ai in 0 until ringSteps) {
                val a = (ai.toFloat() / ringSteps) * (2f * Math.PI.toFloat()) + t * spinSpeed
                val ux = cos(a) * rad
                val uy = sin(a) * rad * 0.34f
                val uz = sin(a) * 1.2f

                val wx = ux * cosT - uy * sinT
                val wy = ux * sinT + uy * cosT
                val px = (cx + wx).toInt()
                val py = (cy + wy / 1.66f).toInt()
                if (px !in 0 until w || py !in 0 until h) continue

                var shadow = 1f
                if (uz < 0f && ux > 1.5f && abs(uy) < planetR * 0.50f) {
                    shadow = 0.18f
                }

                val shimmer = 0.82f + 0.18f * sin(a * 8f + frac * 16f - t * 1.8f)
                val b = (ringDensity * shadow * shimmer).coerceIn(0.08f, 1f)
                if (b < 0.14f) continue

                val col = exactGradient(
                    frac,
                    rgb(255, 240, 178),
                    rgb(251, 192, 96),
                    rgb(244, 158, 194),
                    rgb(186, 158, 252),
                    rgb(255, 250, 232)
                )
                val litCol = scaleRgb(col, 0.36f + 0.86f * b)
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
                plot(px, py, glyph, litCol, z = depthZ, bloom = if (b > 0.62f) b * 0.75f else 0f)
            }
        }

        // Calm orbiting shepherd moonlet
        val moonAng = t * 0.65f
        val mx = cos(moonAng) * (ringOuter + 3.0f)
        val my = sin(moonAng) * (ringOuter + 3.0f) * 0.35f
        val mz = sin(moonAng)
        val mpx = (cx + mx * cosT - my * sinT).toInt()
        val mpy = (cy + (mx * sinT + my * cosT) / 1.66f).toInt()
        plot(mpx, mpy, 'o', rgb(255, 252, 224), z = if (mz > 0f) 10f else -5f, bloom = 0.85f)
    }
}

// ── 2. Mythic Waves + live waves.py panel
@Composable
fun MythicWavesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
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
                bloomStrength = 0.68f,
                speed = if (telemetry.isStreaming) 1.3f else 1f
            ) { w, h, t ->
                val tideSurge = sin(t * 0.85f) * 0.08f
                for (y in 0 until h) {
                    val yn = y.toFloat() / h
                    for (x in 0 until w) {
                        val xn = x.toFloat() / w
                        val diag = xn - (0.75f - yn * 0.52f + tideSurge)
                        val swell = sin(yn * 10f - t * 2.4f + xn * 2.8f) * 0.055f +
                            sin(yn * 19f + t * 1.5f) * 0.025f
                        val turb = fbm(xn * 5.2f + t * 0.68f, yn * 4.4f - t * 0.45f) * 0.20f
                        val edge = diag - swell - (turb - 0.09f) * 0.62f

                        if (edge < 0.032f) {
                            val waveBand = sin((edge * 26f) + t * 3.4f + turb * 6.5f) * 0.5f + 0.5f
                            val crestMask = exp(-abs(edge) * 7.2f)
                            val foam = (crestMask * (0.68f + 0.64f * turb) + waveBand * exp(-abs(edge) * 2.8f) * 0.46f)
                                .coerceIn(0f, 1f)
                            val deepNoise = (waveBand * 0.26f + turb * 0.34f) * exp(-abs(edge) * 1.35f)
                            val v = maxOf(foam, deepNoise)
                            if (v > 0.08f) {
                                val col = exactGradient(
                                    v,
                                    rgb(6, 28, 32),
                                    rgb(20, 96, 100),
                                    rgb(56, 182, 176),
                                    rgb(172, 244, 236),
                                    rgb(252, 255, 254)
                                )
                                val ch = foamChars[(v * (foamChars.length - 1)).toInt().coerceIn(0, foamChars.length - 1)]
                                plot(x, y, ch, col, bloom = if (v > 0.60f) v * 0.72f else 0f)
                            }
                        } else if (edge < 0.28f) {
                            val sparkle = hash2d(x, y + (t * 4f).toInt() % 3)
                            val falloff = 1f - edge / 0.28f
                            if (sparkle > 0.72f + (1f - falloff) * 0.20f) {
                                val col = blendRgb(rgb(96, 62, 42), rgb(225, 195, 152), falloff * 0.78f)
                                val ch = if (sparkle > 0.92f) '*' else if (sparkle > 0.82f) '+' else '.'
                                plot(x, y, ch, col, bloom = 0f)
                            }
                        }
                    }
                }
                // Light cyan sea-spray droplets along crest
                for (i in 0 until 14) {
                    val py = ((hash2d(i, 37) * h + t * 1.6f) % h).toInt()
                    val yn = py.toFloat() / h
                    val burst = (t * 1.05f + hash2d(i, 53)) % 1f
                    val px = (w * (0.75f - yn * 0.52f + tideSurge) + burst * 6.5f).toInt()
                    plot(px, py, if (burst < 0.35f) 'o' else '.', rgb(195, 252, 248), z = 5f, bloom = (1f - burst) * 0.6f)
                }
            }
        }

        // macOS-style syntax-highlighted waves.py panel (static composition, zero 60fps recomposition!)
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
                    text = "60fps",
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

// ── 3. Mythic Koi School — Graceful swimming white/gold/crimson koi
@Composable
fun MythicKoiWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "KOI // PHOSPHOR SCHOOL",
        badge = "5 KOI",
        accentColor = Color(0xFFFCA5A5),
        cols = 92,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.68f,
        speed = if (telemetry.isStreaming) 1.3f else 1f
    ) { w, h, t ->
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
            Fish(0.22f, 1f, 6.8f, 0.0f, 30f, 3.5f, rgb(255, 250, 238), rgb(250, 204, 85)),
            Fish(0.35f, -1f, 5.6f, 1.9f, 26f, 2.9f, rgb(245, 240, 236), rgb(225, 75, 72)),
            Fish(0.49f, 1f, 5.2f, 3.2f, 28f, 3.3f, rgb(252, 246, 240), rgb(245, 118, 66)),
            Fish(0.64f, -1f, 6.2f, 4.6f, 31f, 3.6f, rgb(255, 244, 244), rgb(220, 48, 56)),
            Fish(0.79f, 1f, 5.4f, 2.4f, 25f, 2.9f, rgb(255, 252, 242), rgb(251, 191, 36))
        )

        // Gentle expanding pond ripples
        for (ri in 0 until 3) {
            val rp = (t * 0.36f + ri * 0.33f) % 1f
            val rcx = hash2d(ri, 77) * w
            val rcy = hash2d(ri, 91) * h
            val rr = 3f + rp * 16f
            val fade = (1f - rp) * 0.36f
            for (ai in 0 until 24) {
                val ang = ai * (2f * Math.PI.toFloat() / 24f)
                plotAdditive((rcx + cos(ang) * rr).toInt(), (rcy + sin(ang) * rr * 0.45f).toInt(), '.', scaleRgb(rgb(180, 225, 235), fade), bloom = 0f)
            }
        }

        school.forEachIndexed { idx, f ->
            val span = w + 42f
            val rawX = (t * f.speed + idx * 24f) % span - 21f
            val headX = if (f.dir > 0f) rawX else w - rawX
            val headY = h * f.yBase + sin(t * 1.15f + f.phase) * 2.2f

            // Subtle trailing wake
            for (wk in 1..16) {
                val wx = (headX - f.dir * (f.len + wk * 1.3f)).toInt()
                val wy = (headY + sin(t * 4.2f - wk * 0.42f + f.phase) * 1.4f).toInt()
                val fade = 1f - wk / 16f
                if (fade > 0.18f && wx in 0 until w && wy in 0 until h) {
                    val wakeCol = scaleRgb(f.primary, fade * 0.28f)
                    plotAdditive(wx, wy, if (fade > 0.6f) '~' else '.', wakeCol, bloom = 0f)
                }
            }

            // Smooth S-curve undulating body & forked tail
            val samples = (f.len * 1.5f).toInt()
            for (si in 0..samples) {
                val s = si.toFloat() / samples
                val wagAmp = 0.25f + s * s * 2.8f
                val sway = sin(t * 4.5f - s * 4.4f + f.phase) * wagAmp
                val bx = headX - f.dir * (s * f.len)
                val by = headY + sway

                val halfH = when {
                    s < 0.22f -> f.thickness * sqrt((s / 0.22f).coerceIn(0f, 1f))
                    s < 0.78f -> f.thickness * (1f - (s - 0.22f) / 0.56f * 0.78f)
                    else -> f.thickness * (0.22f + (s - 0.78f) / 0.22f * 0.80f)
                }

                val hSteps = (halfH * 2f).toInt().coerceAtLeast(1)
                for (hi in -hSteps..hSteps) {
                    val vy = hi * 0.55f
                    if (abs(vy) > halfH) continue
                    if (s > 0.86f && abs(vy) < (s - 0.86f) * 8.2f) continue

                    val px = bx.toInt()
                    val py = (by + vy).toInt()
                    if (px !in 0 until w || py !in 0 until h) continue

                    val pat = fbm(s * 6f + idx * 3.1f, vy * 0.7f + idx)
                    val isSpot = pat > 0.54f
                    val isWhiteFlash = (abs(vy) < halfH * 0.34f && s in 0.14f..0.48f) || (pat > 0.69f)
                    val core = 1f - (abs(vy) / (halfH + 0.01f))
                    val col = when {
                        isWhiteFlash -> rgb(255, 255, 255)
                        isSpot -> f.spot
                        else -> scaleRgb(f.primary, 0.56f + 0.44f * core)
                    }
                    val glyph = when {
                        isWhiteFlash && core > 0.52f -> '@'
                        isSpot || core > 0.65f -> '8'
                        core > 0.40f -> 'X'
                        s > 0.76f -> 'x'
                        else -> ':'
                    }
                    plot(px, py, glyph, col, z = 10f - idx * 0.1f + core, bloom = if (isWhiteFlash) 0.70f else 0f)
                }

                // Graceful pectoral fins
                if (s in 0.22f..0.34f) {
                    val finReach = (1f - abs(s - 0.28f) / 0.06f) * 2.5f
                    for (side in listOf(-1f, 1f)) {
                        val fy = (by + side * (halfH + finReach * 0.72f)).toInt()
                        val fx = (bx - f.dir * 1.1f).toInt()
                        plot(fx, fy, if (side < 0f) 'x' else 'X', scaleRgb(f.primary, 0.75f), z = 9f, bloom = 0f)
                    }
                }
            }
        }
    }
}
