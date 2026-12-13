package com.example.ui.widgets

import androidx.compose.runtime.Composable
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun RadarSweepWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "RADAR // PHOSPHOR SONAR",
        badge = "360° sweep · 3 targets",
        accentColor = tokens.statusGreen,
        bgHex = 0xFF030B06
    ) { w, h ->
        val cx = w * 0.5f
        val cy = h * 0.5f
        val beamAngle = (t * 2.1f) % (2f * PI.toFloat())
        val targets = listOf(0.55f to 5.2f, 2.35f to 8.4f, 4.40f to 6.8f)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx) * 0.45f
                val dy = y - cy
                val r = hypot(dx, dy)
                if (r > 11.8f) continue
                val ang = (atan2(dy, dx) + 2f * PI.toFloat()) % (2f * PI.toFloat())
                val lag = ((beamAngle - ang) + 2f * PI.toFloat()) % (2f * PI.toFloat())

                when {
                    abs(r - 11.4f) < 0.45f -> plot(x, y, '#', 0xFF166534.toInt(), 1f)
                    abs(r - 7.5f) < 0.25f || abs(r - 3.8f) < 0.25f -> plot(x, y, ':', 0xFF14532D.toInt(), 0f)
                    abs(dx) < 0.25f || abs(dy) < 0.25f -> plot(x, y, '+', 0xFF15803D.toInt(), 0f)
                    lag < 0.14f -> plot(x, y, '*', 0xFF86EFAC.toInt(), 3f)
                    lag < 1.25f -> {
                        val decay = 1f - (lag / 1.25f)
                        val ch = if (decay > 0.6f) '%' else if (decay > 0.3f) ':' else '.'
                        plot(x, y, ch, blendRgb(0xFF052E16.toInt(), 0xFF22C55E.toInt(), decay), 1.5f)
                    }
                }
            }
        }
        targets.forEach { (ta, tr) ->
            val tx = (cx + cos(ta) * (tr / 0.45f)).roundToInt()
            val ty = (cy + sin(ta) * tr).roundToInt()
            val pingAge = ((beamAngle - ta) + 2f * PI.toFloat()) % (2f * PI.toFloat())
            val glow = pingAge < 1.8f
            plotText(tx - 1, ty, if (glow) "[@]" else "(.)", if (glow) 0xFF4ADE80.toInt() else 0xFF15803D.toInt(), 5f)
        }
    }
}

@Composable
fun RocketLaunchWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.3f else 1.0f)

    HighResAsciiCanvas(
        title = "LIFTOFF // STAGE 1 BOOSTER",
        badge = if (telemetry.isStreaming) "MAX-Q THROTTLE" else "T+00:14 ASCENT",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF070913
    ) { w, h ->
        // Starfield
        for (i in 0 until 26) {
            plot((i * 19 + 5) % w, (i * 7 + 1) % (h - 5), if (i % 3 == 0) '*' else '.', 0xFF94A3B8.toInt())
        }
        // Launch tower
        val cx = w / 2
        for (y in 5 until h - 2) {
            plotText(cx - 15, y, "|#|/", 0xFF475569.toInt())
        }
        plotText(0, h - 2, "_".repeat(w), 0xFF334155.toInt())

        // Rocket hovering & pulsing thrust
        val bob = (sin(t * 5f) * 1.1f).roundToInt()
        val ry = 4 + bob
        val rocket = listOf(
            "   /\\   ",
            "  /  \\  ",
            " | () | ",
            " |ARCH| ",
            " |    | ",
            "/| || |\\",
            "/_|__|_\\"
        )
        rocket.forEachIndexed { idx, line ->
            plotText(cx - 4, ry + idx, line, if (idx < 2) 0xFFEF4444.toInt() else 0xFFE2E8F0.toInt(), 3f)
        }
        // Exhaust plume & billowing smoke
        val plumeTop = ry + rocket.size
        for (py in plumeTop until h - 2) {
            val spread = 2 + (py - plumeTop) / 2
            for (dx in -spread..spread) {
                val jitter = abs(sin(t * 14f + py + dx))
                val ch = if (py < plumeTop + 3) '#' else if (jitter > 0.5f) '@' else '~'
                val col = when {
                    py < plumeTop + 3 -> 0xFFFEF08A.toInt()
                    py < plumeTop + 6 -> 0xFFFB923C.toInt()
                    else -> 0xFF94A3B8.toInt()
                }
                plot(cx + dx, py, ch, col, 2f)
            }
        }
    }
}

@Composable
fun OceanWavesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "TIDES // NIGHT HARBOR",
        badge = "moonlit swell",
        accentColor = tokens.accent,
        bgHex = 0xFF040B16
    ) { w, h ->
        // Full moon & shimmering horizon
        plotText(w - 14, 2, " .---. ", 0xFFFDE68A.toInt(), 2f)
        plotText(w - 14, 3, "/     \\", 0xFFFDE68A.toInt(), 2f)
        plotText(w - 14, 4, "\\     /", 0xFFFDE68A.toInt(), 2f)
        plotText(w - 14, 5, " '---' ", 0xFFFDE68A.toInt(), 2f)
        for (s in 0 until 18) {
            plot((s * 11 + 3) % (w - 18), (s * 5 + 1) % 8, '.', 0xFFCBD5E1.toInt())
        }
        // Layered ocean swells
        for (layer in 0 until 5) {
            val baseY = 10 + layer * 3
            val col = blendRgb(0xFF0369A1.toInt(), 0xFF38BDF8.toInt(), layer / 4f)
            for (x in 0 until w) {
                val y = (baseY + sin(x * 0.22f + t * (1.5f + layer * 0.35f) + layer) * 1.4f).roundToInt()
                val isFoam = sin(x * 0.3f + t * 2f) > 0.65f
                plot(x, y, if (isFoam) '*' else '~', if (isFoam) 0xFFE0F2FE.toInt() else col, layer.toFloat())
                for (fy in (y + 1) until h) {
                    plot(x, fy, if ((x + fy) % 2 == 0) ':' else '~', 0xFF0C4A6E.toInt(), 0f)
                }
            }
        }
        // Sailboat riding swell
        val boatX = ((t * 4.5f) % (w + 16)).toInt() - 8
        val boatY = (12 + sin(boatX * 0.22f + t * 1.85f) * 1.3f).roundToInt()
        plotText(boatX, boatY - 3, "   /| ", 0xFFF8FAFC.toInt(), 6f)
        plotText(boatX, boatY - 2, "  /_| ", 0xFFF8FAFC.toInt(), 6f)
        plotText(boatX, boatY - 1, "\\____/", 0xFFD97706.toInt(), 6f)
    }
}

@Composable
fun CampfireNightWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "WOODS // CAMPFIRE NIGHT",
        badge = "pines · embers · stars",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF06080E
    ) { w, h ->
        // Pine tree silhouettes flanking fire
        listOf(6, 15, 57, 65).forEach { tx ->
            for (row in 0 until 9) {
                val half = row / 2 + 1
                for (dx in -half..half) {
                    plot(tx + dx, h - 10 + row, '^', 0xFF14532D.toInt(), 0.5f)
                }
            }
            plot(tx, h - 1, '|', 0xFF78350F.toInt(), 0.5f)
        }
        // Tent
        plotText(20, h - 4, "  /\\  ", 0xFF38BDF8.toInt(), 2f)
        plotText(20, h - 3, " /  \\ ", 0xFF0284C7.toInt(), 2f)
        plotText(20, h - 2, "/_/\\_\\", 0xFF0369A1.toInt(), 2f)

        // Central crackling fire
        val fx = 40
        plotText(fx - 4, h - 2, "==/\\==", 0xFF78350F.toInt(), 3f)
        for (dy in 0..7) {
            val width = max(1, 5 - dy)
            for (dx in -width..width) {
                val flicker = sin(t * 10f + dx * 1.3f + dy)
                if (flicker > -0.35f) {
                    val col = if (dy < 3) 0xFFFEF08A.toInt() else if (dy < 6) 0xFFFB923C.toInt() else 0xFFEF4444.toInt()
                    plot(fx + dx, h - 3 - dy, if (dy < 2) '#' else '*', col, 4f)
                }
            }
        }
        // Stars & drifting fireflies
        for (s in 0 until 20) {
            plot((s * 13 + 3) % w, (s * 3) % 7, if (s % 4 == 0) '+' else '.', 0xFFE2E8F0.toInt())
        }
    }
}

@Composable
fun SnowGlobeWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "ALPINE // SNOW GLOBE",
        badge = "35 drifting flakes",
        accentColor = tokens.accent,
        bgHex = 0xFF080D16
    ) { w, h ->
        val cx = w / 2f
        val cy = h * 0.48f
        val rx = 25f
        val ry = 10.8f
        for (y in 0 until (h - 3)) {
            for (x in 0 until w) {
                val d = hypot((x - cx) / rx, (y - cy) / ry)
                if (abs(d - 1.0f) < 0.055f) {
                    plot(x, y, if (y < cy) '.' else ':', 0xFF7DD3FC.toInt())
                }
            }
        }
        for (x in (cx.toInt() - 22)..(cx.toInt() + 22)) {
            val mH = max(0f, 8f - abs(x - (cx - 7)) * 0.72f) + max(0f, 6.5f - abs(x - (cx + 9)) * 0.75f)
            val topY = (h - 5 - mH.roundToInt()).coerceAtLeast(6)
            for (y in topY..(h - 5)) {
                val d = hypot((x - cx) / rx, (y - cy) / ry)
                if (d < 0.96f) {
                    val isSnowCap = y < topY + 3
                    plot(x, y, if (isSnowCap) '^' else '#', if (isSnowCap) 0xFFF8FAFC.toInt() else 0xFF475569.toInt())
                }
            }
        }
        val cabinX = (cx + 2).toInt()
        val cabinY = h - 8
        plotText(cabinX, cabinY,     "  /\\  ", 0xFFE2E8F0.toInt(), 3f)
        plotText(cabinX, cabinY + 1, " /##\\ ", 0xFF92400E.toInt(), 3f)
        plotText(cabinX, cabinY + 2, " |[]| ", 0xFFFDE047.toInt(), 3f)
        // Falling snow inside dome
        for (f in 0 until 35) {
            val fx = (cx + sin(f * 1.9f + t * 0.9f) * 20f).roundToInt()
            val fy = (3 + ((t * (2.8f + (f % 3)) + f * 1.7f) % (h - 8)).toInt())
            val d = hypot((fx - cx) / rx, (fy - cy) / ry)
            if (d < 0.92f) {
                plot(fx, fy, if (f % 3 == 0) '*' else '.', 0xFFFFFFFF.toInt(), 4f)
            }
        }
        plotText(cx.toInt() - 12, h - 3, "+----------------------+", 0xFF92400E.toInt(), 5f)
        plotText(cx.toInt() - 11, h - 2, "|=== WINTER  SANCTUM ==|", 0xFFB45309.toInt(), 5f)
    }
}

@Composable
fun LightningStormWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "TEMPEST // CLOUD DISCHARGE",
        badge = "1.21 GW bolt",
        accentColor = tokens.accent,
        bgHex = 0xFF070910
    ) { w, h ->
        // Storm clouds
        for (y in 1..5) {
            for (x in 4 until w - 4) {
                if (sin(x * 0.25f + y) > -0.35f) {
                    plot(x, y, if (y > 3) '#' else '@', if (y > 3) 0xFF334155.toInt() else 0xFF475569.toInt())
                }
            }
        }
        // Rain sheets
        for (r in 0 until 55) {
            val rx = (r * 17 + (t * 9).toInt()) % w
            val ry = 6 + ((r * 7 + (t * 20).toInt()) % (h - 7))
            plot(rx, ry, '/', 0xFF38BDF8.toInt(), 0.5f)
        }
        // Flash bolt periodically
        val flash = (t * 2.2f) % 3f < 0.65f
        if (flash) {
            var bx = w / 2 + ((t * 7).toInt() % 11) - 5
            for (y in 5 until h - 1) {
                plotText(bx, y, "\\\\", 0xFFFEF08A.toInt(), 4f)
                bx += if (y % 2 == 0) 2 else -1
            }
        }
    }
}

@Composable
fun VuSpectrumWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1.0f)

    HighResAsciiCanvas(
        title = "SPECTRUM // 16-BAND FFT",
        badge = if (telemetry.isStreaming) "ACTIVE STREAM" else "IDLE NOISE FLOOR",
        accentColor = tokens.statusGreen,
        bgHex = 0xFF080A10
    ) { w, h ->
        val bands = 16
        val amp = if (telemetry.isStreaming) 1.0f else 0.45f
        for (b in 0 until bands) {
            val bx = 5 + b * 4
            val level = ((sin(t * 4.5f + b * 0.7f) * 0.5f + 0.5f) * amp * (h - 4)).roundToInt().coerceIn(2, h - 3)
            for (y in (h - 2) downTo (h - 1 - level)) {
                val ratio = (h - 1 - y).toFloat() / (h - 3)
                val col = when {
                    ratio > 0.75f -> 0xFFEF4444.toInt()
                    ratio > 0.45f -> 0xFFFACC15.toInt()
                    else -> 0xFF4ADE80.toInt()
                }
                plotText(bx, y, "###", col, 2f)
            }
            plotText(bx, h - 1, String.format("%02d", b + 1), 0xFF64748B.toInt(), 3f)
        }
    }
}

@Composable
fun HeartbeatEcgWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 1.0f)

    HighResAsciiCanvas(
        title = "CARDIO // TELEMETRY ECG",
        badge = if (telemetry.isStreaming) "118 BPM" else "72 BPM · SINUS",
        accentColor = tokens.statusRed,
        bgHex = 0xFF070C0A
    ) { w, h ->
        val midY = h / 2
        // Background grid
        for (y in 1 until h - 1 step 4) {
            for (x in 0 until w step 4) plot(x, y, '.', 0xFF14532D.toInt(), 0f)
        }
        val sweepX = ((t * 28f) % w).toInt()
        for (x in 0 until w) {
            val phase = ((x - (t * 28f).toInt() + w * 4) % 24) / 24f
            val spike = when {
                phase in 0.10f..0.18f -> -2f
                phase in 0.28f..0.32f -> 2f
                phase in 0.32f..0.38f -> -8f
                phase in 0.38f..0.44f -> 4f
                phase in 0.55f..0.68f -> -2.5f
                else -> 0f
            }
            val py = (midY + spike).roundToInt().coerceIn(2, h - 3)
            val distFromHead = (sweepX - x + w) % w
            val col = if (distFromHead < 12) 0xFF86EFAC.toInt() else 0xFF22C55E.toInt()
            plot(x, py, if (abs(spike) > 3f) '|' else '*', col, 2f)
        }
        plot(sweepX, midY, '@', 0xFFFFFFFF.toInt(), 5f)
    }
}

@Composable
fun DigitalSakuraWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "KYOTO // SAKURA TWILIGHT",
        badge = "blossom · breeze",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF0D0812
    ) { w, h ->
        // Distant Mt. Fuji & Mist Horizon
        for (x in 0 until w) {
            val fuji = max(0f, 9f - abs(x - 52) * 0.55f)
            val yTop = (h - 5 - fuji.roundToInt()).coerceAtLeast(8)
            for (y in yTop until (h - 3)) {
                val snow = y < yTop + 3
                plot(x, y, if (snow) '^' else ':', if (snow) 0xFFE2E8F0.toInt() else 0xFF3B2D4A.toInt())
            }
        }
        // Traditional Vermilion Torii Gate Silhouette
        val gx = 48
        plotText(gx, h - 8, "==============", 0xFFEF4444.toInt(), 2f)
        plotText(gx + 1, h - 7, " ---------- ", 0xFFDC2626.toInt(), 2f)
        for (ty in (h - 6) until (h - 2)) {
            plotText(gx + 3, ty, "||", 0xFFB91C1C.toInt(), 2f)
            plotText(gx + 9, ty, "||", 0xFFB91C1C.toInt(), 2f)
        }
        // Gnarled Cherry Tree Bough sweeping from left
        val branchArt = listOf(
            "@@@@@@@",
            "  \\@@@@@@@",
            "====\\==\\@@@@",
            "      \\__@@@@",
            "  @@@@@@@/   "
        )
        branchArt.forEachIndexed { idx, line ->
            plotText(2, 2 + idx, line, 0xFFF472B6.toInt(), 3f)
        }
        for (y in 6 until h - 2) {
            plotText(4, y, "|##|", 0xFF78350F.toInt(), 2f)
        }
        // Drifting pink cherry petals
        for (p in 0 until 30) {
            val px = ((p * 9 + (t * 8f).toInt()) % w)
            val py = ((p * 5 + (t * 4f).toInt()) % (h - 2))
            plot(px, py, if (p % 2 == 0) '*' else '.', if (p % 3 == 0) 0xFFFBCFE8.toInt() else 0xFFF472B6.toInt(), 4f)
        }
    }
}

@Composable
fun BlackHoleWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "GARGANTUA // SINGULARITY",
        badge = "accretion disk",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF040308
    ) { w, h ->
        val cx = w / 2f
        val cy = h / 2f
        val ramp = ".:-=+*#%@"
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx) * 0.45f
                val dy = (y - cy) * 1.1f
                val r = hypot(dx, dy)
                if (r < 3.4f) {
                    plot(x, y, ' ', 0xFF000000.toInt(), 5f)
                } else if (abs(dy) < 2.3f && r < 15.5f) {
                    val ang = atan2(dy, dx) + t * 2.4f
                    val swirl = (sin(ang * 3f - r) * 0.5f + 0.5f)
                    val idx = (swirl * (ramp.length - 1)).roundToInt().coerceIn(0, ramp.lastIndex)
                    plot(x, y, ramp[idx], blendRgb(0xFFEA580C.toInt(), 0xFFFEF08A.toInt(), swirl), 3f)
                } else if (abs(r - 4.8f) < 1.2f) {
                    plot(x, y, '*', 0xFFFBBF24.toInt(), 2f)
                }
            }
        }
    }
}

@Composable
fun NyanPulseWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1.0f)

    HighResAsciiCanvas(
        title = "NYAN // RAINBOW TELEMETRY",
        badge = "0xNYAN · 60fps",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF081026
    ) { w, h ->
        // Twinkling space stars
        for (s in 0 until 24) {
            val sx = ((s * 17 - (t * 12).toInt()) % w + w) % w
            val sy = (s * 5 + 1) % h
            plot(sx, sy, if ((s + (t * 4).toInt()) % 3 == 0) '+' else '.', 0xFFFFFFFF.toInt(), 0f)
        }
        val rainbow = listOf(
            0xFFEF4444.toInt(),
            0xFFF97316.toInt(),
            0xFFFACC15.toInt(),
            0xFF4ADE80.toInt(),
            0xFF38BDF8.toInt(),
            0xFFA855F7.toInt()
        )
        val catX = w / 2 + 4
        val baseY = h / 2 - 3
        rainbow.forEachIndexed { idx, col ->
            for (x in 0 until catX) {
                val wave = sin(x * 0.35f - t * 6f).roundToInt()
                plot(x, baseY + idx + wave, '=', col, 2f)
            }
        }
        plotText(catX, baseY,     "+---------+", 0xFFF472B6.toInt(), 4f)
        plotText(catX, baseY + 1, "| *  .  * | /\\_/\\", 0xFFFBCFE8.toInt(), 4f)
        plotText(catX, baseY + 2, "| . NYAN *|( ^.^ )", 0xFF94A3B8.toInt(), 4f)
        plotText(catX, baseY + 3, "+---------+ > ^ <", 0xFFF472B6.toInt(), 4f)
    }
}
