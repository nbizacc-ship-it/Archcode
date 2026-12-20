package com.example.ui.widgets

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

// ── 4. Blood Moon Torii — Japanese shrine gate silhouetted against a glowing crimson moon
@Composable
fun MythicToriiMoonWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "TORII // BLOOD MOON",
        badge = "MYTHIC",
        accentColor = Color(0xFFFB7185),
        cols = 88,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.72f,
        speed = if (telemetry.isStreaming) 1.25f else 1f
    ) { w, h, t ->
        val moonCx = w * 0.50f
        val moonCy = h * 0.37f
        val moonR = 11.4f
        val horizonY = (h * 0.68f).toInt()

        // Glowing crimson moon & calm misty halo
        for (y in 0 until horizonY) {
            val dy = (y - moonCy) * 1.62f
            for (x in 0 until w) {
                val dx = x - moonCx
                val d = hypot(dx, dy)
                if (d < moonR * 1.65f) {
                    val cloud = fbm(x * 0.09f + t * 0.12f, y * 0.16f)
                    if (d <= moonR) {
                        val b = (1f - (d / moonR) * 0.25f) * (0.74f + 0.32f * cloud)
                        val col = exactGradient(b, rgb(135, 18, 38), rgb(225, 48, 62), rgb(255, 156, 130), rgb(255, 232, 210))
                        val ch = when {
                            b > 0.85f -> '@'
                            b > 0.68f -> '#'
                            b > 0.52f -> '%'
                            else -> '0'
                        }
                        plot(x, y, ch, col, z = 0f, bloom = if (b > 0.68f) 0.62f else 0f)
                    } else {
                        val halo = exp(-(d - moonR) * 0.28f) * (0.45f + 0.55f * cloud)
                        if (halo > 0.16f) {
                            plot(x, y, if (halo > 0.42f) ':' else '.', scaleRgb(rgb(185, 36, 56), halo), z = -1f, bloom = 0f)
                        }
                    }
                }
            }
        }

        // Sacred Torii gate silhouette in dark obsidian with ember rim lighting
        val gateCol = rgb(14, 6, 10)
        val rimCol = rgb(255, 92, 92)
        val gx = w / 2
        for (x in (gx - 22)..(gx + 22)) {
            val lift = ((x - gx) * (x - gx)) / 220f
            val ty = (h * 0.32f - lift).toInt()
            plot(x, ty, '#', rimCol, z = 5f, bloom = 0.52f)
            plot(x, ty + 1, '@', gateCol, z = 5f)
            plot(x, ty + 2, '=', gateCol, z = 5f)
        }
        for (x in (gx - 18)..(gx + 18)) {
            val ny = (h * 0.41f).toInt()
            plot(x, ny, '#', if (abs(x - gx) in 16..18) rimCol else gateCol, z = 5f)
            plot(x, ny + 1, '#', gateCol, z = 5f)
        }
        for (y in (h * 0.34f).toInt() until horizonY) {
            for (side in listOf(-12, 12)) {
                val px = gx + side
                plot(px - 1, y, '#', rimCol, z = 5f, bloom = 0f)
                plot(px, y, '@', gateCol, z = 5f)
                plot(px + 1, y, '#', gateCol, z = 5f)
            }
        }
        for (y in (h * 0.35f).toInt()..(h * 0.40f).toInt()) {
            plot(gx, y, 'H', rimCol, z = 6f, bloom = 0.42f)
        }

        // Calm rippling blood-moon lake reflection
        for (y in horizonY until h) {
            val yn = (y - horizonY).toFloat() / (h - horizonY)
            for (x in 0 until w) {
                val wave = sin(y * 1.4f - t * 2.8f + sin(x * 0.22f + t * 0.6f) * 1.4f) * 2.6f
                val distX = abs((x - moonCx) + wave)
                val spread = 9f + yn * 14f
                val m = exp(-(distX * distX) / (spread * spread))
                val shimmer = 0.5f + 0.5f * sin(y * 2.1f - t * 3.4f + x * 0.30f)
                val v = m * shimmer
                if (v > 0.13f) {
                    val col = exactGradient(v, rgb(92, 12, 26), rgb(220, 42, 62), rgb(255, 168, 138))
                    plot(x, y, if (v > 0.58f) '=' else if (v > 0.32f) '~' else '.', col, z = 1f, bloom = if (v > 0.64f) 0.55f else 0f)
                }
            }
        }

        // Gently drifting crimson sakura petals
        for (i in 0 until 24) {
            val px = ((hash2d(i, 17) * w + t * (4.5f + hash2d(i, 29) * 4.5f)) % w).toInt()
            val py = ((hash2d(i, 43) * h + t * (2.2f + hash2d(i, 61) * 1.8f) + sin(t * 2.0f + i) * 1.6f) % h).toInt()
            plot(px, py, if (i % 2 == 0) '*' else '.', rgb(255, 165, 185), z = 10f, bloom = 0.50f)
        }
    }
}

// ── 5. Phoenix Ash — Sweeping golden-crimson phosphor wings & rising embers
@Composable
fun MythicPhoenixAshWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "PHOENIX // SOLAR ASH",
        badge = "MYTHIC",
        accentColor = Color(0xFFFBBF24),
        cols = 88,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.72f,
        speed = if (telemetry.isStreaming) 1.3f else 1f
    ) { w, h, t ->
        val cx = w * 0.50f + sin(t * 0.7f) * 1.4f
        val cy = h * 0.49f + sin(t * 2.2f - 0.6f) * 2.0f
        val flap = sin(t * 2.2f) * 0.48f

        // Graceful symmetric wings
        for (side in listOf(-1f, 1f)) {
            for (u in 1..38) {
                val frac = u / 38f
                val arch = sin(frac * PI.toFloat()) * (9.5f + flap * 9.5f) - frac * (3.6f - flap * 3.8f)
                val spanX = cx + side * (1.8f + frac * (34f - abs(flap) * 3.8f))
                val baseY = cy - arch * 0.62f

                for (fLayer in 0..8) {
                    val lf = fLayer / 8f
                    val featherWave = sin(frac * 16f - t * 4.2f + lf * 1.8f) * 1.0f
                    val py = (baseY + lf * (3.5f + frac * 8.2f) + featherWave).toInt()
                    val px = spanX.toInt()
                    val heat = (1f - lf * 0.72f) * (1f - frac * 0.24f)
                    if (heat < 0.14f) continue
                    val col = exactGradient(
                        heat,
                        rgb(120, 14, 24),
                        rgb(225, 58, 22),
                        rgb(252, 165, 36),
                        rgb(255, 232, 145),
                        rgb(255, 255, 240)
                    )
                    val ch = when {
                        heat > 0.84f -> '@'
                        heat > 0.68f -> '#'
                        heat > 0.52f -> '%'
                        heat > 0.36f -> 'x'
                        else -> ':'
                    }
                    plot(px, py, ch, col, z = 2f + heat, bloom = if (heat > 0.66f) heat * 0.72f else 0f)
                }
            }
        }

        // Core body and crest
        for (y in -7..12) {
            val widthAtY = if (y < 0) (3.2f + y * 0.35f) else (3.5f * (1f - y / 14f))
            for (x in -3..3) {
                if (abs(x) <= widthAtY) {
                    val core = 1f - (abs(x) / (widthAtY + 0.2f))
                    val col = exactGradient(core, rgb(245, 95, 25), rgb(255, 220, 110), rgb(255, 255, 245))
                    plot((cx + x).toInt(), (cy + y).toInt(), if (core > 0.5f) '@' else '#', col, z = 5f, bloom = 0.70f)
                }
            }
        }
        // Tail streamers
        for (ti in -1..1) {
            for (s in 1..15) {
                val tx = cx + ti * (2f + s * 0.35f) + sin(t * 2.8f - s * 0.42f + ti) * 1.8f
                val ty = cy + 6f + s * 0.95f
                val fade = 1f - s / 16f
                plot(tx.toInt(), ty.toInt(), if (fade > 0.55f) '8' else ':', exactGradient(fade, rgb(180, 28, 30), rgb(255, 185, 55), rgb(255, 250, 210)), bloom = if (fade > 0.6f) 0.55f else 0f)
            }
        }

        // Rising golden embers
        for (i in 0 until 24) {
            val ex = ((hash2d(i, 19) * w + sin(t * 1.4f + i) * 2.0f) % w).toInt().coerceIn(0, w - 1)
            val ey = ((h - ((hash2d(i, 37) * h + t * (6f + hash2d(i, 59) * 7f)) % h))).toInt().coerceIn(0, h - 1)
            val glowV = 1f - ey.toFloat() / h
            plot(ex, ey, if (i % 3 == 0) '*' else '+', exactGradient(glowV, rgb(255, 238, 165), rgb(251, 146, 60), rgb(185, 28, 28)), z = 8f, bloom = 0.50f)
        }
    }
}

// ── 6. Celestial Dragon Coil — Undulating jade-gold dragon weaving through night mist
@Composable
fun MythicDragonCoilWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "RYU // CELESTIAL COIL",
        badge = "MYTHIC",
        accentColor = Color(0xFF34D399),
        cols = 88,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.68f,
        speed = if (telemetry.isStreaming) 1.3f else 1f
    ) { w, h, t ->
        // Soft jade cloud wisps
        for (y in 0 until h step 2) {
            for (x in 0 until w step 2) {
                val n = fbm(x * 0.08f - t * 0.16f, y * 0.14f)
                if (n > 0.66f) {
                    plot(x, y, '.', scaleRgb(rgb(45, 110, 120), (n - 0.64f) * 1.8f), z = -2f)
                }
            }
        }

        val segs = 120
        for (i in 0..segs) {
            val s = i.toFloat() / segs
            val phase = t * 1.45f - s * 5.6f
            val sx = w * 0.50f + sin(phase) * w * 0.36f
            val sy = h * 0.50f + sin(phase * 2.0f + 0.4f) * h * 0.28f
            val depth = cos(phase) * 0.5f + 0.5f

            val rad = if (s < 0.08f) {
                2.8f + s * 16f
            } else {
                (3.8f * (1f - s * 0.78f)).coerceAtLeast(0.9f)
            }

            val ri = rad.toInt().coerceAtLeast(1)
            for (dy in -ri..ri) {
                for (dx in -ri..ri) {
                    if (dx * dx + dy * dy * 1.8f > rad * rad) continue
                    val px = (sx + dx).toInt()
                    val py = (sy + dy).toInt()
                    val scaleLit = (0.45f + 0.55f * depth) * (1f - abs(dy) / (rad + 0.5f) * 0.45f)
                    val col = if (dy < 0 && s in 0.06f..0.75f && i % 3 == 0) {
                        exactGradient(scaleLit, rgb(180, 115, 25), rgb(253, 224, 71), rgb(255, 255, 225))
                    } else if (s < 0.06f) {
                        exactGradient(scaleLit, rgb(16, 185, 129), rgb(167, 243, 208), rgb(255, 255, 255))
                    } else {
                        exactGradient(scaleLit, rgb(6, 78, 59), rgb(16, 185, 129), rgb(110, 231, 183), rgb(240, 255, 245))
                    }
                    val ch = when {
                        s < 0.05f -> '@'
                        scaleLit > 0.78f -> '8'
                        scaleLit > 0.56f -> '%'
                        else -> 'x'
                    }
                    plot(px, py, ch, col, z = depth * 10f - s * 0.1f, bloom = if (scaleLit > 0.72f) 0.65f else 0f)
                }
            }

            if (i == 2) {
                plot(sx.toInt(), sy.toInt(), '*', rgb(255, 68, 92), z = 20f, bloom = 0.85f)
            }
        }
    }
}

// ── 7. Katana Crescent Slash — Electric cyan/white iaijutsu arc cutting slanted rain
@Composable
fun MythicKatanaSlashWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "KATANA // CRESCENT CUT",
        badge = "MYTHIC",
        accentColor = Color(0xFF7DD3FC),
        cols = 88,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.78f,
        speed = if (telemetry.isStreaming) 1.35f else 1f
    ) { w, h, t ->
        // Slanted midnight rain
        for (i in 0 until 42) {
            val phase = (hash2d(i, 11) * 1.4f + t * 1.35f) % 1.2f
            val rx = (hash2d(i, 23) * w - phase * 16f + w * 2).toInt() % w
            val ry = (phase * h).toInt()
            plot(rx, ry, '/', rgb(42, 74, 108), z = -1f)
        }

        val slashIndex = (t * 0.78f).toInt()
        val cycle = (t * 0.78f) % 1.0f
        val progress = (cycle / 0.36f).coerceIn(0f, 1f)
        val fade = if (cycle < 0.36f) 1f else (1f - (cycle - 0.36f) / 0.64f).coerceIn(0f, 1f)
        val flip = if (slashIndex % 2 == 0) 1f else -1f

        val steps = 110
        val maxStep = (steps * progress).toInt()
        for (i in 0..maxStep) {
            val s = i.toFloat() / steps
            val angle = -0.82f + s * 2.25f
            val sx = w * 0.50f + flip * (cos(angle) * w * 0.38f - s * 13f)
            val sy = h * 0.54f + sin(angle) * h * 0.34f - 6f
            val arcThickness = sin(s * PI.toFloat()) * 4.2f * (0.4f + 0.6f * fade)

            val span = arcThickness.toInt().coerceAtLeast(1)
            for (k in -span..span) {
                val frac = 1f - abs(k).toFloat() / (span + 0.6f)
                val b = (frac * fade).coerceIn(0f, 1f)
                if (b < 0.1f) continue
                val col = exactGradient(b, rgb(14, 116, 144), rgb(56, 189, 248), rgb(224, 242, 254), rgb(255, 255, 255))
                val ch = if (b > 0.78f) '@' else if (b > 0.54f) '#' else if (b > 0.32f) '+' else '.'
                plot(sx.toInt(), (sy + k).toInt(), ch, col, z = 4f + b, bloom = if (b > 0.55f) b * 0.85f else 0f)
            }
        }

        // Flying impact sparks matched to exact flipped blade trail
        for (i in 0 until 22) {
            val s = hash2d(i, 73)
            val ang = -0.82f + s * 2.25f
            val ox = w * 0.50f + flip * (cos(ang) * w * 0.38f - s * 13f)
            val oy = h * 0.54f + sin(ang) * h * 0.34f - 6f
            val spread = (cycle * 11f) * (0.5f + hash2d(i, 83))
            val dir = hash2d(i, 97) * 6.28f
            val px = (ox + cos(dir) * spread).toInt()
            val py = (oy + sin(dir) * spread * 0.6f).toInt()
            if (fade > 0.18f) {
                plot(px, py, if (i % 2 == 0) '*' else '+', exactGradient(fade, rgb(244, 114, 182), rgb(125, 211, 252), rgb(255, 255, 255)), z = 9f, bloom = fade * 0.65f)
            }
        }
    }
}

// ── 8. Bioluminescent Jellyfish — Translucent cyan/magenta bell & trailing ribbons
@Composable
fun MythicJellyfishWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "MEDUSA // ABYSSAL GLOW",
        badge = "MYTHIC",
        accentColor = Color(0xFFE879F9),
        cols = 86,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.72f,
        speed = if (telemetry.isStreaming) 1.25f else 1f
    ) { w, h, t ->
        val cx = w * 0.50f + sin(t * 0.60f) * 6.5f
        val pulse = sin(t * 2.1f)
        val cy = h * 0.34f + sin(t * 2.1f - 0.8f) * 3.0f
        val rx = 14.2f + pulse * 2.8f
        val ry = 8.4f - pulse * 1.4f

        for (y in 0 until h) {
            val dy = (y - cy) / ry
            if (dy < -1.05f || dy > 0.25f) continue
            for (x in 0 until w) {
                val dx = (x - cx) / rx
                val r2 = dx * dx + dy * dy
                if (r2 <= 1.0f) {
                    val shell = sqrt((1f - r2).coerceAtLeast(0f))
                    val rim = 1f - shell
                    val rib = sin(dx * 12f) * 0.5f + 0.5f
                    val glowV = (0.35f + 0.65f * rim + rib * 0.22f).coerceIn(0f, 1f)
                    val col = exactGradient(
                        (dy + 1f) * 0.6f + rib * 0.2f,
                        rgb(56, 189, 248),
                        rgb(167, 139, 250),
                        rgb(244, 114, 182),
                        rgb(255, 240, 252)
                    )
                    val ch = when {
                        rim > 0.72f -> '@'
                        glowV > 0.7f -> '%'
                        glowV > 0.45f -> 'o'
                        else -> ':'
                    }
                    plot(x, y, ch, col, z = shell + 3f, bloom = if (rim > 0.65f) 0.68f else 0f)
                }
            }
        }

        for (ti in 0 until 9) {
            val offsetX = (ti - 4) * 2.7f
            val length = 21 + (ti % 3) * 4
            for (s in 1..length) {
                val frac = s.toFloat() / length
                val sway = sin(t * 1.9f - frac * 4.8f + ti * 0.9f) * (1.0f + frac * 4.6f)
                val tx = (cx + offsetX + sway).toInt()
                val ty = (cy + ry * 0.22f + s * 1.0f).toInt()
                val col = exactGradient(
                    frac,
                    rgb(244, 114, 182),
                    rgb(167, 139, 250),
                    rgb(34, 211, 238),
                    rgb(16, 48, 88)
                )
                val ch = if (frac < 0.35f) '|' else if (s % 2 == 0) ':' else '.'
                plot(tx, ty, ch, col, z = 1f - frac, bloom = if (frac < 0.3f) 0.45f else 0f)
            }
        }

        for (i in 0 until 22) {
            val px = ((hash2d(i, 41) * w + sin(t * 0.65f + i) * 1.5f) % w).toInt().coerceIn(0, w - 1)
            val py = ((hash2d(i, 53) * h - t * 1.4f + h * 10) % h).toInt()
            val tw = 0.4f + 0.6f * (0.5f + 0.5f * sin(t * 2.1f + i))
            if (tw > 0.58f) {
                plot(px, py, '.', scaleRgb(rgb(94, 234, 212), tw), z = -2f, bloom = 0f)
            }
        }
    }
}

// ── 9. Sword Shrine Bonfire — Greatsword planted in glowing embers with swirling ash
@Composable
fun MythicSwordShrineWidget(telemetry: WidgetTelemetry) {
    MythicGlyphCanvas(
        title = "SHRINE // COILED BLADE",
        badge = "MYTHIC",
        accentColor = Color(0xFFFB923C),
        cols = 88,
        rows = 44,
        cellAspect = 0.62f,
        bloomStrength = 0.74f,
        speed = if (telemetry.isStreaming) 1.3f else 1f
    ) { w, h, t ->
        val cx = w * 0.50f
        val baseY = (h * 0.80f).toInt()

        // Lively bonfire flames around the planted blade
        for (y in (h * 0.26f).toInt()..baseY) {
            val ht = 1f - (y - h * 0.26f) / (baseY - h * 0.26f)
            val halfW = (1f - ht * 0.76f) * 11.5f
            for (x in (cx - halfW - 3).toInt()..(cx + halfW + 3).toInt()) {
                val dx = abs(x - cx) / (halfW + 0.5f)
                val n = fbm(x * 0.22f + sin(t * 1.6f) * 0.5f, y * 0.28f + t * 3.8f)
                val heat = ((1f - dx) * (0.50f + 0.85f * n) * (1.06f - ht * 0.62f)).coerceIn(0f, 1f)
                if (heat > 0.28f) {
                    val col = exactGradient(heat, rgb(92, 18, 12), rgb(220, 62, 18), rgb(251, 146, 60), rgb(254, 240, 138), rgb(255, 255, 245))
                    val ch = when {
                        heat > 0.82f -> '@'
                        heat > 0.64f -> '#'
                        heat > 0.48f -> 'x'
                        else -> ':'
                    }
                    plot(x, y, ch, col, z = 1f + heat, bloom = if (heat > 0.66f) 0.70f else 0f)
                }
            }
        }

        // Planted greatsword silhouette catching warm fire rim light
        val bladeCol = rgb(248, 250, 252)
        val steelCol = rgb(148, 163, 184)
        for (s in 0..24) {
            val sx = (cx - 2.5f + s * 0.28f).toInt()
            val sy = (baseY - s * 1.15f).toInt()
            if (s < 18) {
                plot(sx, sy, '/', steelCol, z = 8f, bloom = 0f)
                plot(sx + 1, sy, '#', bladeCol, z = 8f, bloom = 0.42f)
            } else if (s == 18) {
                for (g in -5..5) {
                    plot(sx + g, sy, '=', rgb(253, 224, 71), z = 9f, bloom = 0.62f)
                }
            } else {
                plot(sx, sy, '|', rgb(251, 146, 60), z = 9f, bloom = 0f)
                if (s == 24) plot(sx, sy, 'O', rgb(255, 248, 210), z = 9f, bloom = 0.75f)
            }
        }

        // Ash mound base
        for (x in (cx - 19).toInt()..(cx + 19).toInt()) {
            val dx = abs(x - cx) / 19f
            val hgt = ((1f - dx * dx) * 4.5f).toInt()
            for (y in (baseY - hgt)..(baseY + 2)) {
                val ember = hash2d(x, y)
                val col = if (ember > 0.78f) rgb(251, 146, 60) else scaleRgb(rgb(95, 70, 58), 0.45f + (1f - dx) * 0.4f)
                plot(x, y, if (ember > 0.78f) '*' else '#', col, z = 6f, bloom = 0f)
            }
        }

        // Gently swirling rising embers
        for (i in 0 until 22) {
            val ang = t * 1.25f + i * 0.8f
            val prog = (hash2d(i, 13) + t * 0.18f) % 1f
            val ex = (cx + cos(ang) * (4f + prog * 16f)).toInt()
            val ey = (baseY - prog * h * 0.74f).toInt()
            plot(ex, ey, if (i % 2 == 0) '*' else '.', exactGradient(prog, rgb(255, 248, 210), rgb(251, 146, 60), rgb(185, 28, 28)), z = 11f, bloom = 0.50f)
        }
    }
}
