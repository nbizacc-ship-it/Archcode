package com.example.ui.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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

@Composable
internal fun AsciiTerminalFrame(
    header: String,
    badge: String,
    lines: List<String>,
    accentColor: Color,
    bodyColor: Color,
    fontSizeSp: Float = 9.5f
) {
    val tokens = LocalRiceTokens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = header,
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
                fontSize = 9.5.sp,
                color = tokens.textMuted,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = lines.joinToString("\n"),
                fontFamily = tokens.codeFont,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp + 2f).sp,
                color = bodyColor,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }
    }
}

@Composable
fun Donut3dWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1.0f)
    val w = 38
    val h = 10
    val zBuf = FloatArray(w * h)
    val out = CharArray(w * h) { ' ' }
    val chars = ".,-~:;=!*#$@"
    val a = t * 1.4f
    val b = t * 0.7f
    val cosA = cos(a); val sinA = sin(a)
    val cosB = cos(b); val sinB = sin(b)

    var theta = 0f
    while (theta < 2f * PI.toFloat()) {
        val cosT = cos(theta); val sinT = sin(theta)
        var phi = 0f
        while (phi < 2f * PI.toFloat()) {
            val cosP = cos(phi); val sinP = sin(phi)
            val circleX = cosT + 2f
            val circleY = sinT
            val x = circleX * (cosB * cosP + sinA * sinB * sinP) - circleY * cosA * sinB
            val y = circleX * (sinB * cosP - sinA * cosB * sinP) + circleY * cosA * cosB
            val z = 5f + cosA * circleX * sinP + circleY * sinA
            val ooz = 1f / z
            val xp = (w / 2f + 16f * ooz * x).toInt()
            val yp = (h / 2f - 7.5f * ooz * y).toInt()
            val lum = cosP * cosT * sinB - cosA * cosT * sinP - sinA * sinT + cosB * (cosA * sinT - cosT * sinA * sinP)
            if (xp in 0 until w && yp in 0 until h && lum > 0f) {
                val idx = xp + w * yp
                if (ooz > zBuf[idx]) {
                    zBuf[idx] = ooz
                    val lumIdx = (lum * 8f).toInt().coerceIn(0, chars.lastIndex)
                    out[idx] = chars[lumIdx]
                }
            }
            phi += 0.22f
        }
        theta += 0.28f
    }
    val lines = (0 until h).map { row -> String(out, row * w, w) }
    AsciiTerminalFrame("DONUT.C // 3D TORUS", "tty0", lines, tokens.accent, tokens.secondaryAccent, 8.2f)
}

@Composable
fun AsciiquariumWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 1f)
    val w = 40
    val grid = Array(7) { CharArray(w) { ' ' } }
    // Water surface ripples
    for (x in 0 until w) {
        grid[0][x] = if (((x + (t * 4).toInt()) % 4) < 2) '~' else '-'
    }
    // Seaweed floor
    val sway = if (sin(t * 2.2f) > 0f) '(' else ')'
    for (col in listOf(4, 5, 16, 29, 34)) {
        grid[5][col] = sway
        grid[6][col] = '|'
    }
    // Bubbles
    for ((bx, speed) in listOf(9 to 1.8f, 22 to 2.3f, 32 to 1.5f)) {
        val by = 5 - ((t * speed).toInt() % 5)
        grid[by][bx] = if (by % 2 == 0) 'o' else '.'
    }
    // Fish 1 swimming right
    val f1x = ((t * 6f).toInt()) % (w + 8) - 6
    val fish1 = "><(((º>"
    fish1.forEachIndexed { i, c ->
        val px = f1x + i
        if (px in 0 until w) grid[2][px] = c
    }
    // Fish 2 swimming left
    val f2x = w - 1 - (((t * 4.5f).toInt()) % (w + 6))
    val fish2 = "<><"
    fish2.forEachIndexed { i, c ->
        val px = f2x + i
        if (px in 0 until w) grid[4][px] = c
    }
    val lines = grid.map { String(it) }
    AsciiTerminalFrame("ASCIIQUARIUM // REEF", "v1.1", lines, tokens.accent, tokens.statusGreen, 9.5f)
}

@Composable
fun CozyFireplaceWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1f)
    val tick = (t * 8).toInt()
    val w = 36
    val grid = Array(7) { CharArray(w) { ' ' } }
    val sparks = charArrayOf('.', '*', '^', ')', '(', '~', '#')
    for (y in 0..4) {
        val halfSpan = 2 + y * 2
        val cx = w / 2 + (sin(t * 5f + y).roundToInt())
        for (x in (cx - halfSpan)..(cx + halfSpan)) {
            if (x in 0 until w) {
                val hVal = abs(x * 13 + y * 17 + tick * 7) % 10
                grid[y][x] = when {
                    y >= 3 && abs(x - cx) <= halfSpan / 2 -> '@'
                    hVal < 5 -> sparks[(x + y + tick) % sparks.size]
                    else -> '^'
                }
            }
        }
    }
    val logs = "     =======[====]=======     "
    logs.forEachIndexed { i, c -> if (i + 3 < w) grid[5][i + 3] = c }
    val hearth = "  \\______________________/  "
    hearth.forEachIndexed { i, c -> if (i + 4 < w) grid[6][i + 4] = c }
    AsciiTerminalFrame("HEARTH // AAFire", "warm", grid.map { String(it) }, tokens.secondaryAccent, tokens.secondaryAccent, 9.2f)
}

@Composable
fun BonsaiGrowWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val phase = ((t * 0.45f) % 4f).toInt()
    val breeze = if (sin(t * 2f) > 0f) "&" else "*"
    val canopy = when (phase) {
        0 -> listOf(
            "              ..              ",
            "             .##.             ",
            "              ||              ",
            "              ||              ",
            "           \\======/           ",
            "            \\____/            "
        )
        1 -> listOf(
            "           &&& &&  &          ",
            "         &&\\/#\\/&|/&&         ",
            "             \\||/             ",
            "              ||              ",
            "           \\======/           ",
            "            \\____/            "
        )
        else -> listOf(
            "       &&& &&  & && $breeze         ",
            "     &&\\/#\\/&|/&&/\\$breeze         ",
            "      &&\\/&\\/&\\||/&&          ",
            "          `--\\\\||             ",
            "           \\======/           ",
            "            \\____/            "
        )
    }
    AsciiTerminalFrame("CBONSAI // ZEN", "grow", canopy, tokens.statusGreen, tokens.statusGreen, 9.2f)
}

@Composable
fun NeonPipesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1f)
    val tick = (t * 6).toInt()
    val w = 38
    val h = 7
    val grid = Array(h) { CharArray(w) { ' ' } }
    val boxChars = charArrayOf('─', '│', '┌', '┐', '└', '┘', '┼', '═', '║')
    for (p in 0..3) {
        var px = (p * 9 + tick) % w
        var py = (p * 2) % h
        for (step in 0..14) {
            val dir = (tick / 3 + p * 5 + step) % 4
            grid[py][px] = boxChars[(dir + step + p) % boxChars.size]
            when (dir) {
                0 -> px = (px + 1) % w
                1 -> py = (py + 1) % h
                2 -> px = (px - 1 + w) % w
                else -> py = (py - 1 + h) % h
            }
        }
    }
    AsciiTerminalFrame("PIPES.SH // MATRIX", "4 pipes", grid.map { String(it) }, tokens.accent, tokens.accent, 9.2f)
}

@Composable
fun CyberRainWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1f)
    val tick = (t * 10).toInt()
    val glyphs = "ｱｲｳｴｵｶｷｸｹｺ01λ⚡#"
    val w = 38
    val h = 7
    val lines = (0 until h).map { y ->
        CharArray(w) { x ->
            val colSpeed = 1 + (x % 3)
            val dropPos = (tick * colSpeed + x * 5) % 14
            val dist = (dropPos - y + 14) % 14
            if (dist <= 3) glyphs[(x * 3 + y + tick) % glyphs.length] else ' '
        }.concatToString()
    }
    AsciiTerminalFrame("CMATRIX // TTY1", "live", lines, tokens.statusGreen, tokens.statusGreen, 9.2f)
}

@Composable
fun StarfieldWarpWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 2.2f else 1.2f)
    val w = 38
    val h = 7
    val grid = Array(h) { CharArray(w) { ' ' } }
    val cx = w / 2f
    val cy = h / 2f
    for (s in 0..26) {
        val angle = s * 2.399f
        val dist = ((t * (1.2f + (s % 4) * 0.4f) + s * 0.31f) % 1f)
        val px = (cx + cos(angle) * dist * cx).toInt()
        val py = (cy + sin(angle) * dist * cy).toInt()
        if (px in 0 until w && py in 0 until h) {
            grid[py][px] = when {
                dist < 0.35f -> '.'
                dist < 0.7f -> '+'
                else -> '*'
            }
        }
    }
    AsciiTerminalFrame("WARP // STARFIELD", "c = 1.0", grid.map { String(it) }, tokens.accent, tokens.textPrimary, 9.5f)
}

@Composable
fun SolarOrbitWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val w = 38
    val h = 7
    val grid = Array(h) { CharArray(w) { ' ' } }
    val cx = w / 2
    val cy = h / 2
    grid[cy][cx] = '☀'
    val planets = listOf(
        Triple(5f, 1.8f, 'o'),
        Triple(10f, 1.1f, '♁'),
        Triple(16f, 0.7f, '@')
    )
    planets.forEach { (r, speed, ch) ->
        val px = (cx + cos(t * speed) * r).roundToInt()
        val py = (cy + sin(t * speed) * (r * 0.18f)).roundToInt()
        if (px in 0 until w && py in 0 until h) grid[py][px] = ch
    }
    AsciiTerminalFrame("ORBIT // HELIOS", "3 bodies", grid.map { String(it) }, tokens.secondaryAccent, tokens.accent, 9.5f)
}

@Composable
fun CoffeeSteamWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val w = (sin(t * 3f) * 1.4f).roundToInt()
    val pad = if (w >= 0) " " else ""
    val lines = listOf(
        "         $pad(  )   (   )         ",
        "        $pad) (     )  (          ",
        "        (__________)___       ",
        "       |            |  \\      ",
        "       |   JAVA++   |__/      ",
        "        \\__________/          "
    )
    AsciiTerminalFrame("CAFFEINE // DAEMON", "hot", lines, tokens.secondaryAccent, tokens.textPrimary, 9.5f)
}

@Composable
fun CatNapWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val zStep = (t * 2.5f).toInt() % 3
    val zTrail = when (zStep) {
        0 -> "  z         "
        1 -> "  z Z       "
        else -> "  z Z z     "
    }
    val tail = if (sin(t * 2.2f) > 0f) "~" else "_"
    val eyes = if (telemetry.isStreaming) "oᴥo" else "-ᴥ-"
    val lines = listOf(
        "      /\\_/\\     $zTrail   ",
        "     ( $eyes )               ",
        "     (  u  )__$tail               ",
        "      |  | |  |               ",
        "     (___)___)                "
    )
    AsciiTerminalFrame(
        if (telemetry.isStreaming) "NEKO // ALERT" else "NEKO // SLEEPY",
        "purr",
        lines,
        tokens.secondaryAccent,
        tokens.secondaryAccent,
        9.8f
    )
}

@Composable
fun GalaxyDnaWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1f)
    val w = 38
    val h = 7
    val lines = (0 until h).map { y ->
        val row = CharArray(w) { ' ' }
        val phase = t * 3f + y * 0.65f
        val x1 = (w / 2f + sin(phase) * 11f).roundToInt().coerceIn(0, w - 1)
        val x2 = (w / 2f - sin(phase) * 11f).roundToInt().coerceIn(0, w - 1)
        val left = minOf(x1, x2)
        val right = maxOf(x1, x2)
        for (x in (left + 1) until right) row[x] = '='
        row[x1] = if (cos(phase) > 0) 'O' else 'o'
        row[x2] = if (cos(phase) > 0) 'x' else 'X'
        row.concatToString()
    }
    AsciiTerminalFrame("HELIX // DNA SEQUENCE", "ACGT", lines, tokens.accent, tokens.accent, 9.5f)
}
