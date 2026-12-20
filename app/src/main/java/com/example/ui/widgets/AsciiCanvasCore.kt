package com.example.ui.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import kotlin.math.floor
import kotlin.math.roundToInt

// 70-character Paul Bourke luminance ramp for ultra-dense shaded ASCII art
internal const val ULTRA_RAMP = " .'`^\",:;Il!i><~+_-?][}{1)(|/tfjrxnuvczXYUJCLQ0OZmwqpdbkhao*#MW&8%B@$"

internal fun rampChar(v: Float): Char {
    val clamped = v.coerceIn(0f, 1f)
    val idx = (clamped * (ULTRA_RAMP.length - 1)).roundToInt().coerceIn(0, ULTRA_RAMP.length - 1)
    return ULTRA_RAMP[idx]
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

// Quantize RGB slightly so adjacent glyphs share SpanStyles (60fps smooth on mobile)
internal fun quantizeRgb(argb: Int): Int {
    val r = ((argb shr 16) and 0xFF) and 0xF0
    val g = ((argb shr 8) and 0xFF) and 0xF0
    val b = (argb and 0xFF) and 0xF0
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

internal fun qBlend(c1: Int, c2: Int, t: Float): Int = quantizeRgb(blendRgb(c1, c2, t))

internal fun gradientRgb(t: Float, vararg stops: Int): Int {
    if (stops.isEmpty()) return 0xFFFFFFFF.toInt()
    if (stops.size == 1) return quantizeRgb(stops[0])
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceIn(0, stops.size - 2)
    val f = x - i
    return qBlend(stops[i], stops[i + 1], f)
}

internal fun hash2d(x: Int, y: Int): Float {
    var n = x * 374761393 + y * 668265263
    n = (n xor (n shr 13)) * 1274126177
    n = n xor (n shr 16)
    return ((n and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat())
}

internal fun valueNoise(x: Float, y: Float): Float {
    val xi = floor(x).toInt()
    val yi = floor(y).toInt()
    val xf = x - xi
    val yf = y - yi
    val u = xf * xf * (3f - 2f * xf)
    val v = yf * yf * (3f - 2f * yf)
    val a = hash2d(xi, yi)
    val b = hash2d(xi + 1, yi)
    val c = hash2d(xi, yi + 1)
    val d = hash2d(xi + 1, yi + 1)
    return (a + (b - a) * u) + ((c + (d - c) * u) - (a + (b - a) * u)) * v
}

internal fun fbm(x: Float, y: Float): Float {
    var sum = 0f
    var amp = 0.5f
    var freq = 1f
    for (o in 0 until 4) {
        sum += valueNoise(x * freq, y * freq) * amp
        freq *= 2.02f
        amp *= 0.5f
    }
    return sum
}

@Composable
internal fun rememberAsciiAnimationTimeState(speedMultiplier: Float = 1f): androidx.compose.runtime.FloatState {
    val timeState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(speedMultiplier) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    timeState.floatValue += dt * speedMultiplier
                }
                lastNs = ns
            }
        }
    }
    return timeState
}

@Composable
internal fun rememberAsciiAnimationTime(speedMultiplier: Float = 1f): Float {
    return rememberAsciiAnimationTimeState(speedMultiplier).floatValue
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
internal fun UltraAsciiCanvas(
    title: String,
    badge: String,
    accentColor: Color,
    bgHex: Long = 0xFF05070C,
    cols: Int = 112,
    rows: Int = 42,
    draw: AsciiCanvasBuffer.(w: Int, h: Int) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val buffer = AsciiCanvasBuffer(cols, rows).apply { draw(cols, rows) }
    val annotated = buffer.toAnnotatedString()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(bgHex))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontFamily = tokens.codeFont,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = badge,
                fontFamily = tokens.codeFont,
                fontSize = 8.5.sp,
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
            val fontByWidth = (maxWidth.value / (cols * 0.62f)).coerceIn(2.6f, 5.8f)
            val fontByHeight = (maxHeight.value / (rows * 1.09f)).coerceIn(2.6f, 5.8f)
            val fs = minOf(fontByWidth, fontByHeight)
            Text(
                text = annotated,
                fontFamily = tokens.codeFont,
                fontSize = fs.sp,
                lineHeight = (fs * 1.06f).sp,
                softWrap = false,
                maxLines = rows
            )
        }
    }
}
