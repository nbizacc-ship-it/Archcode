package com.example.ui.widgets

import androidx.compose.runtime.Composable
import com.example.ui.theme.LocalRiceTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun RadarSweepWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1f)
    val w = 36
    val h = 7
    val cx = w / 2f
    val cy = h / 2f
    val beamAngle = (t * 2.4f) % (2f * PI.toFloat())
    val grid = Array(h) { y ->
        CharArray(w) { x ->
            val dx = (x - cx) * 0.45f
            val dy = y - cy
            val r = hypot(dx, dy)
            val ang = (atan2(dy, dx) + 2f * PI.toFloat()) % (2f * PI.toFloat())
            val diff = abs(ang - beamAngle)
            when {
                abs(r - 3.0f) < 0.35f -> ':'
                r < 3.0f && (diff < 0.25f || diff > 2f * PI - 0.25f) -> '/'
                r < 3.0f && ((x * 7 + y * 13) % 29 == 0) -> '*'
                else -> ' '
            }
        }
    }
    AsciiTerminalFrame("RADAR // SONAR", "360°", grid.map { String(it) }, tokens.statusGreen, tokens.statusGreen, 9.2f)
}

@Composable
fun RocketLaunchWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1f)
    val tick = (t * 5).toInt() % 10
    val flame = if (tick % 2 == 0) " /\\\\/\\\\ " else " \\\\//\\\\ "
    val exhaust = if (tick % 2 == 0) ".*.*.*." else "*.*.*.*"
    val stars = if (tick % 2 == 0) " .  *     +     .   " else "   +    .    *    . "
    val lines = listOf(
        "$stars     /\\      ",
        "   *       .       /  \\     ",
        "      +           | :: |    ",
        "  .        *     /| /\\ |\\   ",
        "                /_|/__\\|_\\  ",
        "                  $flame  ",
        "                 $exhaust   "
    )
    AsciiTerminalFrame("APOLLO // IGNITION", "T+${tick}s", lines, tokens.secondaryAccent, tokens.accent, 9.0f)
}

@Composable
fun OceanWavesWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val w = 38
    val h = 7
    val lines = (0 until h).map { y ->
        CharArray(w) { x ->
            val wave = sin(x * 0.35f + t * 2.5f + y * 0.8f)
            when {
                y < 2 -> if ((x + (t * 2).toInt()) % 13 == 0) '*' else ' '
                wave > 0.55f -> '~'
                wave > 0.0f -> '-'
                else -> '_'
            }
        }.concatToString()
    }
    AsciiTerminalFrame("TIDAL // PACIFIC", "swell", lines, tokens.accent, tokens.accent, 9.5f)
}

@Composable
fun CampfireNightWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val flick = (t * 7).toInt() % 3
    val stars = if (flick == 0) ".  *    .   *   ." else "*   .   *   .   +"
    val fireTop = when (flick) {
        0 -> "       (  )        "
        1 -> "      ) ( )        "
        else -> "       ( ( )       "
    }
    val lines = listOf(
        "  $stars      ",
        "         /\\          /\\      ",
        "        /  \\        /  \\     ",
        "   $fireTop       ",
        "      (@@@@)       ||  ||    ",
        "    ==[====]==   =========   "
    )
    AsciiTerminalFrame("CAMPFIRE // WOODS", "night", lines, tokens.secondaryAccent, tokens.secondaryAccent, 9.2f)
}

@Composable
fun SnowGlobeWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val tick = (t * 6).toInt()
    val w = 36
    val grid = Array(7) { CharArray(w) { ' ' } }
    for (i in 0..16) {
        val sx = (i * 7 + tick) % w
        val sy = (i * 3 + tick / 2) % 6
        grid[sy][sx] = if (i % 2 == 0) '*' else '.'
    }
    val roof = "      /\\        /\\      "
    roof.forEachIndexed { idx, c -> if (idx + 6 < w && c != ' ') grid[4][idx + 6] = c }
    val ground = "____/____\\____/____\\____"
    ground.forEachIndexed { idx, c -> if (idx + 6 < w) grid[5][idx + 6] = c }
    val base = "  [=== WINTER GLOBE ===]  "
    base.forEachIndexed { idx, c -> if (idx + 5 < w) grid[6][idx + 5] = c }
    AsciiTerminalFrame("SNOWFALL // ALPINE", "-4°C", grid.map { String(it) }, tokens.accent, tokens.textPrimary, 9.2f)
}

@Composable
fun LightningStormWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 1f)
    val flash = ((t * 4f).toInt() % 7) == 0
    val bolt = if (flash) "⚡⚡" else ".."
    val lines = listOf(
        "    .--.      .--.      .--.  ",
        " .-(    ). .-(    ). .-(    ).",
        "(________)(________)(________)",
        if (flash) "      \\       //         /    " else "   /     /      /    /     /  ",
        if (flash) "       \\     //         /     " else " /    /      /     /    /     ",
        if (flash) "        \\   //  $bolt            " else "   /     /     /     /    /   "
    )
    AsciiTerminalFrame("STORM // NIMBUS", if (flash) "BOLT!" else "rain", lines, if (flash) tokens.secondaryAccent else tokens.accent, tokens.accent, 9.2f)
}

@Composable
fun VuSpectrumWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 2.2f else 1.1f)
    val cols = 28
    val rows = 6
    val lines = (0 until rows).map { row ->
        val threshold = rows - 1 - row
        CharArray(cols) { col ->
            val level = ((sin(t * 5f + col * 0.55f) * 0.5f + 0.5f) * rows).roundToInt()
            if (level > threshold) '█' else '░'
        }.concatToString()
    }
    AsciiTerminalFrame("CAVA // SPECTRUM", "28 bands", lines, tokens.accent, tokens.secondaryAccent, 9.5f)
}

@Composable
fun HeartbeatEcgWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.8f else 1f)
    val w = 36
    val h = 7
    val grid = Array(h) { CharArray(w) { ' ' } }
    val scan = ((t * 16f).toInt()) % w
    for (x in 0 until w) {
        val phase = ((x - scan + w) % 14)
        val y = when (phase) {
            3 -> 2
            4 -> 0
            5 -> 6
            6 -> 1
            7 -> 3
            else -> 4
        }
        grid[y][x] = if (x == scan) 'O' else '─'
    }
    AsciiTerminalFrame("ECG // PULSE", if (telemetry.isStreaming) "118 bpm" else "72 bpm", grid.map { String(it) }, tokens.statusRed, tokens.statusGreen, 9.2f)
}

@Composable
fun DigitalSakuraWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime()
    val tick = (t * 5).toInt()
    val w = 38
    val grid = Array(7) { CharArray(w) { ' ' } }
    val petals = charArrayOf('*', '✿', '❀', '·', '˚')
    for (p in 0..17) {
        val px = (p * 5 + tick + (p % 3)) % w
        val py = (p * 2 + tick / 2) % 7
        grid[py][px] = petals[p % petals.size]
    }
    AsciiTerminalFrame("SAKURA // KYOTO", "spring", grid.map { String(it) }, tokens.secondaryAccent, tokens.secondaryAccent, 9.4f)
}

@Composable
fun BlackHoleWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.6f else 1f)
    val w = 38
    val h = 7
    val cx = w / 2f
    val cy = h / 2f
    val grid = Array(h) { y ->
        CharArray(w) { x ->
            val dx = (x - cx) * 0.42f
            val dy = (y - cy)
            val r = hypot(dx, dy)
            val ang = atan2(dy, dx) + t * 2.5f - r * 1.4f
            when {
                r < 1.15f -> ' '
                abs(dy) < 0.7f && r < 6.5f -> '='
                r < 3.6f && sin(ang * 2f) > -0.2f -> '@'
                r < 5.5f && sin(ang * 3f) > 0.2f -> '.'
                else -> ' '
            }
        }
    }
    AsciiTerminalFrame("GARGANTUA // SINGULARITY", "horizon", grid.map { String(it) }, tokens.secondaryAccent, tokens.accent, 9.2f)
}

@Composable
fun NyanPulseWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.8f else 1f)
    val bounce = (t * 4).toInt() % 2
    val waveA = if (bounce == 0) "~-~-~-~-" else "-~-~-~-~"
    val catTop = "  +------+  /\\_/\\ "
    val catMid = "  |::..::|=( ^.^ )"
    val catBot = "  +------+  u   u "
    val lines = listOf(
        "  $waveA$catTop",
        "  $waveA$catMid",
        "  $waveA$catBot",
        if (bounce == 0) "  *    +       .      *   " else "    +      *     .      + "
    )
    AsciiTerminalFrame("NYAN // RAINBOW.TTY", "nya~", lines, tokens.secondaryAccent, tokens.accent, 9.5f)
}
