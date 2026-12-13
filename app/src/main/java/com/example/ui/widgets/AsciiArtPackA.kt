package com.example.ui.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
internal fun rememberAsciiAnimationTime(speedMultiplier: Float = 1f): Float {
    var timeSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(speedMultiplier) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    timeSec += dt * speedMultiplier
                }
                lastNs = ns
            }
        }
    }
    return timeSec
}

internal class AsciiCanvasBuffer(val w: Int, val h: Int) {
    private val chars = CharArray(w * h) { ' ' }
    private val colors = IntArray(w * h) { 0xFFCBD5E1.toInt() }
    private val depth = FloatArray(w * h) { Float.NEGATIVE_INFINITY }

    fun plot(x: Int, y: Int, ch: Char, colorArgb: Int, z: Float = 0f) {
        if (x !in 0 until w || y !in 0 until h) return
        val idx = y * w + x
        if (z >= depth[idx]) {
            depth[idx] = z
            chars[idx] = ch
            colors[idx] = colorArgb
        }
    }

    fun plotText(x: Int, y: Int, text: String, colorArgb: Int, z: Float = 1f) {
        for (i in text.indices) {
            val ch = text[i]
            if (ch != ' ') plot(x + i, y, ch, colorArgb, z)
        }
    }

    fun toAnnotatedString(): AnnotatedString = buildAnnotatedString {
        for (y in 0 until h) {
            var runStart = 0
            while (runStart < w) {
                val baseColor = colors[y * w + runStart]
                var runEnd = runStart + 1
                while (runEnd < w && colors[y * w + runEnd] == baseColor) {
                    runEnd++
                }
                val slice = String(chars, y * w + runStart, runEnd - runStart)
                if (slice.all { it == ' ' }) {
                    append(slice)
                } else {
                    withStyle(SpanStyle(color = Color(baseColor))) {
                        append(slice)
                    }
                }
                runStart = runEnd
            }
            if (y < h - 1) append('\n')
        }
    }
}

@Composable
internal fun HighResAsciiCanvas(
    title: String,
    badge: String,
    accentColor: Color,
    bgHex: Long = 0xFF0A0D14,
    cols: Int = 74,
    rows: Int = 26,
    draw: AsciiCanvasBuffer.(w: Int, h: Int) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val rendered = remember(title, badge) {
        AsciiCanvasBuffer(cols, rows)
    }
    val buffer = AsciiCanvasBuffer(cols, rows).apply { draw(cols, rows) }
    val annotated = buffer.toAnnotatedString()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(bgHex))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = badge,
                fontFamily = tokens.codeFont,
                fontSize = 9.sp,
                color = tokens.textMuted,
                maxLines = 1
            )
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            val fontByWidth = (maxWidth.value / (cols * 0.62f)).coerceIn(4.8f, 9.2f)
            val fontByHeight = (maxHeight.value / (rows * 1.16f)).coerceIn(4.8f, 9.2f)
            val fs = minOf(fontByWidth, fontByHeight)
            Text(
                text = annotated,
                fontFamily = tokens.codeFont,
                fontSize = fs.sp,
                lineHeight = (fs * 1.12f).sp,
                softWrap = false,
                maxLines = rows
            )
        }
    }
}

internal fun blendRgb(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val r1 = (c1 shr 16) and 0xFF
    val g1 = (c1 shr 8) and 0xFF
    val b1 = c1 and 0xFF
    val r2 = (c2 shr 16) and 0xFF
    val g2 = (c2 shr 8) and 0xFF
    val b2 = c2 and 0xFF
    val r = (r1 + (r2 - r1) * f).roundToInt().coerceIn(0, 255)
    val g = (g1 + (g2 - g1) * f).roundToInt().coerceIn(0, 255)
    val b = (b1 + (b2 - b1) * f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

@Composable
fun Donut3dWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "DONUT.C // 3D TORUS PROJECTION",
        badge = "74x26 · z-buffered",
        accentColor = tokens.accent,
        bgHex = 0xFF090B12
    ) { w, h ->
        val a = t * 1.35f
        val b = t * 0.78f
        val cosA = cos(a); val sinA = sin(a)
        val cosB = cos(b); val sinB = sin(b)
        val ramp = ".,-~:;=!*#$@"
        var theta = 0f
        while (theta < 6.283f) {
            val cosT = cos(theta); val sinT = sin(theta)
            var phi = 0f
            while (phi < 6.283f) {
                val cosP = cos(phi); val sinP = sin(phi)
                val cx = 2.05f + 1.0f * cosT
                val cy = 1.0f * sinT
                val x = cx * (cosB * cosP + sinA * sinB * sinP) - cy * cosA * sinB
                val y = cx * (sinB * cosP - sinA * cosB * sinP) + cy * cosA * cosB
                val z = 5.0f + cosA * cx * sinP + cy * sinA
                val ooz = 1f / z
                val xp = (w / 2f + 42f * ooz * x).roundToInt()
                val yp = (h / 2f - 21f * ooz * y).roundToInt()
                val lum = cosP * cosT * sinB - cosA * cosT * sinP - sinA * sinT + cosB * (cosA * sinT - cosT * sinA * sinP)
                if (lum > -0.2f) {
                    val idx = ((lum + 0.2f) * 7.8f).roundToInt().coerceIn(0, ramp.lastIndex)
                    val col = blendRgb(0xFF475569.toInt(), 0xFF7DD3FC.toInt(), idx / 11f)
                    plot(xp, yp, ramp[idx], col, ooz)
                }
                phi += 0.048f
            }
            theta += 0.085f
        }
    }
}

@Composable
fun AsciiquariumWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.3f else 1.0f)

    HighResAsciiCanvas(
        title = "ASCIIQUARIUM // DEEP REEF",
        badge = "kelp · coral · reef",
        accentColor = tokens.statusGreen,
        bgHex = 0xFF040E17
    ) { w, h ->
        // Water depth gradient shimmer
        for (y in 0 until 3) {
            for (x in 0 until w) {
                val wave = sin(x * 0.24f + t * 2.2f + y)
                if (wave > 0.25f) plot(x, y, if (y == 0) '~' else '.', 0xFF38BDF8.toInt())
            }
        }
        // Sandy seabed & coral formations
        for (x in 0 until w) {
            plot(x, h - 1, if (x % 3 == 0) ':' else '.', 0xFFD97706.toInt())
            plot(x, h - 2, if ((x + 1) % 4 == 0) '~' else '_', 0xFFB45309.toInt())
        }
        // Swaying kelp stalks
        listOf(7, 13, 29, 49, 64, 68).forEachIndexed { idx, baseX ->
            val height = 7 + (idx % 4) * 3
            for (k in 2..height) {
                val sway = sin(t * 1.9f + k * 0.45f + idx).roundToInt()
                val ch = if (k % 2 == 0) '(' else ')'
                val col = if (k > height - 3) 0xFF4ADE80.toInt() else 0xFF16A34A.toInt()
                plot(baseX + sway, h - k, ch, col)
            }
        }
        // Bubbles rising
        for (b in 0 until 14) {
            val bx = (b * 17 + 5 + sin(t * 2.1f + b) * 2).roundToInt() % w
            val by = h - 3 - (((t * (3.2f + (b % 3)) + b * 2.3f) % (h - 5)).toInt())
            plot(bx, by, if (b % 2 == 0) 'o' else '.', 0xFFBAE6FD.toInt(), 2f)
        }
        // Multi-fish school & angelfish
        val fish1X = ((t * 11f) % (w + 14)).toInt() - 7
        plotText(fish1X, 7, "><((('>", 0xFFF97316.toInt(), 3f)
        plotText(fish1X - 4, 9, "><>", 0xFFFACC15.toInt(), 3f)
        val fish2X = w - (((t * 8.5f + 25) % (w + 14)).toInt() - 7)
        plotText(fish2X, 13, "<')))><", 0xFF38BDF8.toInt(), 3f)
        val sharkX = ((t * 5.2f + 12) % (w + 22)).toInt() - 12
        plotText(sharkX, 17, "____/\\____", 0xFF94A3B8.toInt(), 3f)
        plotText(sharkX, 18, "\\  o     /", 0xFFCBD5E1.toInt(), 3f)
    }
}

@Composable
fun CozyFireplaceWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 1.0f)

    HighResAsciiCanvas(
        title = "HEARTH // HEARTHFIRE SIM",
        badge = "embers · oak logs",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF140907
    ) { w, h ->
        val cx = w / 2
        // Brick chimney surround
        for (y in 2 until h) {
            plotText(6, y, "[##]", 0xFF7C2D12.toInt())
            plotText(w - 10, y, "[##]", 0xFF7C2D12.toInt())
        }
        plotText(6, 1, "=".repeat(w - 12), 0xFF9A3412.toInt())

        // Glowing Logs
        plotText(cx - 12, h - 3, "(\\======\\/======/)", 0xFF92400E.toInt(), 2f)
        plotText(cx - 14, h - 2, "(========================)", 0xFF78350F.toInt(), 2f)

        // Procedural multi-tongue flames
        val ramp = " .,:;+*#%@"
        for (x in (cx - 16)..(cx + 16)) {
            val nx = (x - cx) / 16f
            val tongue = (1f - nx * nx) * (12f + 4.5f * sin(t * 5.5f + x * 0.42f) + 2.5f * cos(t * 8.1f - x * 0.7f))
            val heightPx = tongue.roundToInt().coerceIn(0, h - 6)
            for (dy in 0 until heightPx) {
                val py = (h - 4) - dy
                val heat = 1f - (dy.toFloat() / max(1, heightPx))
                val idx = (heat * (ramp.length - 1)).roundToInt().coerceIn(0, ramp.lastIndex)
                val col = when {
                    heat > 0.72f -> 0xFFFEF08A.toInt()
                    heat > 0.42f -> 0xFFFB923C.toInt()
                    else -> 0xFFEF4444.toInt()
                }
                plot(x, py, ramp[idx], col, 1f)
            }
        }
        // Rising sparks
        for (s in 0 until 16) {
            val sx = cx + (sin(t * 2.4f + s * 1.7f) * 14f).roundToInt()
            val sy = h - 5 - (((t * (4f + (s % 3)) + s * 1.9f) % (h - 7)).toInt())
            plot(sx, sy, if (s % 2 == 0) '*' else '.', 0xFFFDE047.toInt(), 3f)
        }
    }
}

@Composable
fun BonsaiGrowWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "CBONSAI // LIVING TREE",
        badge = "bloom cycle",
        accentColor = tokens.statusGreen,
        bgHex = 0xFF0A100D
    ) { w, h ->
        val cx = w / 2
        // Ceramic Pot
        plotText(cx - 11, h - 4, "+--------------------+", 0xFF94A3B8.toInt(), 2f)
        plotText(cx - 10, h - 3, "\\~~~~~~~~~~~~~~~~~~/", 0xFF64748B.toInt(), 2f)
        plotText(cx - 8, h - 2, "\\________________/", 0xFF475569.toInt(), 2f)

        // Gnarled S-curve trunk
        for (i in 0..11) {
            val y = h - 5 - i
            val xOff = (sin(i * 0.48f) * 3.5f).roundToInt()
            plotText(cx - 1 + xOff, y, "|##|", 0xFF92400E.toInt(), 1.5f)
        }
        // Sweeping branches & lush foliage canopy
        val breeze = sin(t * 1.4f) * 0.8f
        val clusters = listOf(
            Triple(cx - 14, h - 14, 7),
            Triple(cx + 12, h - 13, 6),
            Triple(cx - 2, h - 19, 9),
            Triple(cx + 3, h - 15, 6),
            Triple(cx - 8, h - 17, 5)
        )
        clusters.forEachIndexed { idx, (bx, by, rad) ->
            for (dy in -(rad / 2)..(rad / 2)) {
                for (dx in -rad..rad) {
                    val d = hypot(dx.toFloat(), dy * 1.85f)
                    if (d <= rad) {
                        val px = bx + dx + breeze.roundToInt()
                        val py = by + dy
                        val isBlossom = ((px + py + idx) % 9 == 0)
                        val ch = when {
                            isBlossom -> '@'
                            d < rad * 0.55f -> '&'
                            else -> '%'
                        }
                        val col = when {
                            isBlossom -> 0xFFF472B6.toInt()
                            d < rad * 0.55f -> 0xFF22C55E.toInt()
                            else -> 0xFF4ADE80.toInt()
                        }
                        plot(px, py, ch, col, 2f)
                    }
                }
            }
        }
    }
}

@Composable
fun NeonPipesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "PIPES.SH // NEON CONDUITS",
        badge = "4 orthogonal streams",
        accentColor = tokens.accent,
        bgHex = 0xFF080911
    ) { w, h ->
        val pipeColors = listOf(0xFF38BDF8.toInt(), 0xFFF472B6.toInt(), 0xFFA3E635.toInt(), 0xFFFACC15.toInt())
        for (p in 0 until 4) {
            val col = pipeColors[p]
            var x = (p * 18 + 6) % w
            var y = (p * 6 + 3) % h
            var dir = p % 4
            val steps = 38 + ((t * 14f).toInt() % 32)
            for (s in 0 until steps) {
                val turn = ((s + p * 7 + (t * 2f).toInt()) % 9 == 0)
                val ch = if (turn) '+' else if (dir % 2 == 0) '-' else '|'
                plot(x, y, ch, col, p * 0.2f)
                if (turn) dir = (dir + 1) % 4
                when (dir) {
                    0 -> x = (x + 1) % w
                    1 -> y = (y + 1) % h
                    2 -> x = (x - 1 + w) % w
                    else -> y = (y - 1 + h) % h
                }
                if (s == steps - 1) plot(x, y, '@', 0xFFFFFFFF.toInt(), 4f)
            }
        }
    }
}

@Composable
fun CyberRainWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1.0f)

    HighResAsciiCanvas(
        title = "CYBERPUNK // NEON RAIN",
        badge = "skyline · puddles",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF070514
    ) { w, h ->
        // Skyline silhouettes with lit windows
        val heights = listOf(12, 17, 10, 20, 14, 18, 11, 16, 13, 19)
        heights.forEachIndexed { idx, bh ->
            val bx = idx * 7 + 2
            for (y in (h - bh) until (h - 2)) {
                for (dx in 0 until 6) {
                    val lit = ((dx == 1 || dx == 4) && y % 2 == 0 && (idx + y) % 3 != 0)
                    plot(bx + dx, y, if (lit) '#' else ':', if (lit) 0xFFFDE047.toInt() else 0xFF1E1B4B.toInt())
                }
            }
        }
        // Slanted neon cyan & magenta rain streaks
        for (r in 0 until 68) {
            val rx = ((r * 13 + (t * 14f).toInt()) % w)
            val ry = ((r * 7 + (t * 22f).toInt()) % (h - 2))
            val col = if (r % 3 == 0) 0xFFF472B6.toInt() else 0xFF38BDF8.toInt()
            plot(rx, ry, '/', col, 3f)
        }
        // Wet street puddle reflections
        for (x in 0 until w) {
            plot(x, h - 1, if ((x + (t * 6).toInt()) % 3 == 0) '~' else '=', 0xFF0284C7.toInt(), 2f)
        }
    }
}

@Composable
fun StarfieldWarpWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 2.2f else 1.0f)

    HighResAsciiCanvas(
        title = "WARP DRIVE // HYPERSPACE",
        badge = "c = 9.4x",
        accentColor = tokens.accent,
        bgHex = 0xFF03050C
    ) { w, h ->
        val cx = w / 2f
        val cy = h / 2f
        for (s in 0 until 75) {
            val angle = s * 2.399f
            val progress = ((t * (0.45f + (s % 5) * 0.14f) + s * 0.13f) % 1f)
            val dist = progress * progress * (w * 0.56f)
            val sx = (cx + cos(angle) * dist).roundToInt()
            val sy = (cy + sin(angle) * dist * 0.45f).roundToInt()
            val ch = when {
                progress > 0.75f -> '*'
                progress > 0.45f -> '+'
                else -> '.'
            }
            val col = blendRgb(0xFF64748B.toInt(), 0xFFE0F2FE.toInt(), progress)
            plot(sx, sy, ch, col, progress)
        }
        plotText(cx.toInt() - 2, cy.toInt(), "<*>", 0xFF7DD3FC.toInt(), 5f)
    }
}

@Composable
fun SolarOrbitWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "ORRERY // HELIOCENTRIC",
        badge = "4 bodies · Kepler",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF050711
    ) { w, h ->
        val cx = w / 2f
        val cy = h / 2f
        // Faint elliptical orbital tracks
        val radii = listOf(9f, 15f, 22f, 30f)
        radii.forEach { rx ->
            val ry = rx * 0.36f
            var ang = 0f
            while (ang < 6.28f) {
                plot((cx + cos(ang) * rx).roundToInt(), (cy + sin(ang) * ry).roundToInt(), '.', 0xFF334155.toInt(), 0f)
                ang += 0.12f
            }
        }
        // Sun core
        plotText(cx.toInt() - 1, cy.toInt() - 1, "(#)", 0xFFFACC15.toInt(), 3f)
        plotText(cx.toInt() - 1, cy.toInt(), "(@)", 0xFFF97316.toInt(), 3f)
        plotText(cx.toInt() - 1, cy.toInt() + 1, "(*)", 0xFFFDE047.toInt(), 3f)
        // Orbiting planets
        val speeds = listOf(1.9f, 1.25f, 0.8f, 0.52f)
        val pColors = listOf(0xFF94A3B8.toInt(), 0xFF38BDF8.toInt(), 0xFFEF4444.toInt(), 0xFFA78BFA.toInt())
        val glyphs = listOf("o", "(O)", "*", "<@>")
        radii.forEachIndexed { idx, rx ->
            val ang = t * speeds[idx] + idx * 1.4f
            val px = (cx + cos(ang) * rx).roundToInt()
            val py = (cy + sin(ang) * rx * 0.36f).roundToInt()
            plotText(px - 1, py, glyphs[idx], pColors[idx], 4f)
        }
    }
}

@Composable
fun CoffeeSteamWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "ESPRESSO // DAEMON BREW",
        badge = "92°C · arabica",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF120C08
    ) { w, h ->
        val cx = w / 2
        // Rising aromatic steam curls
        for (strand in -1..1) {
            for (y in 2..(h - 11)) {
                val sx = cx + strand * 5 + (sin(t * 3.1f + y * 0.55f + strand) * 2.2f).roundToInt()
                val col = blendRgb(0xFF475569.toInt(), 0xFFF1F5F9.toInt(), y.toFloat() / (h - 10))
                plot(sx, y, if ((y + (t * 4).toInt()) % 2 == 0) '(' else ')', col, 1f)
            }
        }
        // Mug body + handle + saucer
        plotText(cx - 10, h - 10, ".------------------.", 0xFFE2E8F0.toInt(), 2f)
        plotText(cx - 10, h - 9,  "|~~~~~~~~~~~~~~~~~~|--.", 0xFF92400E.toInt(), 2f)
        plotText(cx - 10, h - 8,  "|   ARCH  ESPRESSO |  |", 0xFFCBD5E1.toInt(), 2f)
        plotText(cx - 10, h - 7,  "|     roasted      |--'", 0xFFCBD5E1.toInt(), 2f)
        plotText(cx - 10, h - 6,  "\\                  /", 0xFF94A3B8.toInt(), 2f)
        plotText(cx - 9,  h - 5,  " \\________________/", 0xFF94A3B8.toInt(), 2f)
        plotText(cx - 14, h - 4,  "==========================", 0xFF64748B.toInt(), 2f)
    }
}

@Composable
fun CatNapWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()

    HighResAsciiCanvas(
        title = "NEKO // SLEEP DAEMON",
        badge = if (telemetry.isStreaming) "purring..." else "idle zZz",
        accentColor = tokens.secondaryAccent,
        bgHex = 0xFF100E18
    ) { w, h ->
        val cx = w / 2 - 8
        val breath = if (sin(t * 2.0f) > 0f) 0 else 1
        // Moon through window
        plotText(6, 2, "  _.._ ", 0xFFFDE047.toInt())
        plotText(6, 3, ".' .-' ", 0xFFFDE047.toInt())
        plotText(6, 4, ":  :   ", 0xFFFDE047.toInt())
        plotText(6, 5, " '._.' ", 0xFFFDE047.toInt())

        // Cozy curled sleeping cat
        val catY = h - 10
        plotText(cx, catY + breath, "    /\\_____/\\    ", 0xFFFAB387.toInt(), 2f)
        plotText(cx, catY + 1 + breath, "   /  u   u  \\   ", 0xFFFAB387.toInt(), 2f)
        plotText(cx, catY + 2 + breath, "  ( ==  ^  == )  ", 0xFFFAB387.toInt(), 2f)
        plotText(cx, catY + 3, "   )         (   ", 0xFFFAB387.toInt(), 2f)
        plotText(cx, catY + 4, "  (           )__", 0xFFF9E2AF.toInt(), 2f)
        plotText(cx, catY + 5, " ( (  )   (  ) __)", 0xFFF9E2AF.toInt(), 2f)
        // Floating Zzz
        val zy = (catY - 2 - ((t * 2f).toInt() % 5)).coerceAtLeast(1)
        plotText(cx + 18, zy, if ((t * 2).toInt() % 2 == 0) "z Z z" else "Z z Z", 0xFF89B4FA.toInt(), 3f)
    }
}

@Composable
fun GalaxyDnaWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)

    HighResAsciiCanvas(
        title = "HELIX // GENOME STRAND",
        badge = "dual-strand 3D",
        accentColor = tokens.accent,
        bgHex = 0xFF070A14
    ) { w, h ->
        val cx = w / 2f
        for (y in 1 until (h - 1)) {
            val phase = y * 0.42f - t * 2.8f
            val x1 = (cx + sin(phase) * 18f).roundToInt()
            val x2 = (cx + sin(phase + PI.toFloat()) * 18f).roundToInt()
            val z1 = cos(phase)
            val lo = minOf(x1, x2)
            val hi = maxOf(x1, x2)
            for (x in (lo + 1) until hi) {
                if (y % 2 == 0) plot(x, y, '-', 0xFF475569.toInt(), 0.5f)
            }
            plotText(x1 - 1, y, if (z1 > 0) "(@)" else "(o)", 0xFF38BDF8.toInt(), z1 + 2f)
            plotText(x2 - 1, y, if (z1 < 0) "(@)" else "(o)", 0xFFF472B6.toInt(), -z1 + 2f)
        }
    }
}
