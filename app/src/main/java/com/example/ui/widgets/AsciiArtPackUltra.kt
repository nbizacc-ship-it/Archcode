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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// 70-character Paul Bourke luminance ramp for ultra-dense shaded ASCII art
private const val ULTRA_RAMP = " .'`^\",:;Il!i><~+_-?][}{1)(|/tfjrxnuvczXYUJCLQ0OZmwqpdbkhao*#MW&8%B@$"

private fun rampChar(v: Float): Char {
    val clamped = v.coerceIn(0f, 1f)
    val idx = (clamped * (ULTRA_RAMP.length - 1)).roundToInt().coerceIn(0, ULTRA_RAMP.length - 1)
    return ULTRA_RAMP[idx]
}

// Quantize RGB slightly so adjacent glyphs share SpanStyles (60fps smooth on mobile)
private fun quantizeRgb(argb: Int): Int {
    val r = ((argb shr 16) and 0xFF) and 0xF0
    val g = ((argb shr 8) and 0xFF) and 0xF0
    val b = (argb and 0xFF) and 0xF0
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun qBlend(c1: Int, c2: Int, t: Float): Int = quantizeRgb(blendRgb(c1, c2, t))

private fun gradientRgb(t: Float, vararg stops: Int): Int {
    if (stops.isEmpty()) return 0xFFFFFFFF.toInt()
    if (stops.size == 1) return quantizeRgb(stops[0])
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceIn(0, stops.size - 2)
    val f = x - i
    return qBlend(stops[i], stops[i + 1], f)
}

private fun hash2d(x: Int, y: Int): Float {
    var n = x * 374761393 + y * 668265263
    n = (n xor (n shr 13)) * 1274126177
    n = n xor (n shr 16)
    return ((n and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat())
}

private fun valueNoise(x: Float, y: Float): Float {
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

private fun fbm(x: Float, y: Float): Float {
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

// 1. Mandelbrot Deep Zoom (Seahorse Valley)
@Composable
fun MandelbrotZoomWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.35f else 0.85f)
    val zoomCycle = 0.5f + 0.5f * sin(t * 0.28f)
    val scale = 2.6 * exp(-zoomCycle * 4.4)
    val cx = -0.743643887037151
    val cy = 0.131825904205330
    val maxIter = 46

    UltraAsciiCanvas(
        title = "MANDELBROT // SEAHORSE VALLEY",
        badge = "112×42 · ${(1.0 / scale).roundToInt()}×",
        accentColor = Color(0xFF38BDF8),
        bgHex = 0xFF04060B
    ) { w, h ->
        for (y in 0 until h) {
            val dy = (y - h * 0.5) / (h * 0.48) * scale
            val ci = cy + dy
            for (x in 0 until w) {
                val dx = (x - w * 0.5) / (w * 0.48) * scale * 1.95
                val cr = cx + dx
                var zr = 0.0
                var zi = 0.0
                var iter = 0
                var mag2 = 0.0
                while (iter < maxIter && mag2 <= 4.0) {
                    val nr = zr * zr - zi * zi + cr
                    zi = 2.0 * zr * zi + ci
                    zr = nr
                    mag2 = zr * zr + zi * zi
                    iter++
                }
                if (iter == maxIter) {
                    plot(x, y, ' ', 0xFF04060B.toInt())
                } else {
                    val smooth = iter + 1.0 - ln(ln(sqrt(mag2)).coerceAtLeast(1.0001)) / ln(2.0)
                    val norm = ((smooth * 0.055 + t * 0.08) % 1.0).toFloat().let { if (it < 0f) it + 1f else it }
                    val lum = (smooth / maxIter).toFloat().coerceIn(0.18f, 1f)
                    val col = gradientRgb(
                        norm,
                        0xFF0C1445.toInt(),
                        0xFF2563EB.toInt(),
                        0xFF22D3EE.toInt(),
                        0xFFFACC15.toInt(),
                        0xFFF43F5E.toInt(),
                        0xFF7C3AED.toInt(),
                        0xFF0C1445.toInt()
                    )
                    plot(x, y, rampChar(lum), col)
                }
            }
        }
    }
}

// 2. Julia Set Filigree Nebula
@Composable
fun JuliaNebulaWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.3f else 0.75f)
    val cRe = -0.78 + 0.14 * cos(t * 0.42)
    val cIm = 0.16 + 0.14 * sin(t * 0.56)
    val maxIter = 34

    UltraAsciiCanvas(
        title = "JULIA // FILIGREE NEBULA",
        badge = "112×42 · 4.7k glyph",
        accentColor = Color(0xFFC084FC),
        bgHex = 0xFF06040D
    ) { w, h ->
        for (y in 0 until h) {
            val zi0 = (y - h * 0.5) / (h * 0.42) * 1.15
            for (x in 0 until w) {
                val zr0 = (x - w * 0.5) / (w * 0.42) * 2.05
                var zr = zr0
                var zi = zi0
                var iter = 0
                var mag2 = zr * zr + zi * zi
                while (iter < maxIter && mag2 < 9.0) {
                    val nr = zr * zr - zi * zi + cRe
                    zi = 2.0 * zr * zi + cIm
                    zr = nr
                    mag2 = zr * zr + zi * zi
                    iter++
                }
                if (iter < maxIter) {
                    val frac = (iter.toFloat() / maxIter).pow(0.65f)
                    val col = gradientRgb(
                        (frac + t * 0.05f) % 1f,
                        0xFF1E1B4B.toInt(),
                        0xFF7E22CE.toInt(),
                        0xFFE879F9.toInt(),
                        0xFFFDA4AF.toInt(),
                        0xFF67E8F9.toInt()
                    )
                    plot(x, y, rampChar(frac), col)
                } else {
                    val inner = (1f - (sqrt(mag2).toFloat() / 3f)).coerceIn(0f, 1f) * 0.25f
                    if (inner > 0.08f) plot(x, y, rampChar(inner), 0xFF2E1065.toInt())
                }
            }
        }
    }
}

// 3. Liquid Metaball Plasma
@Composable
fun MetaballPlasmaWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 0.9f)

    UltraAsciiCanvas(
        title = "METABALLS // LIQUID CHROME",
        badge = "112×42 · implicit",
        accentColor = Color(0xFF2DD4BF),
        bgHex = 0xFF04090C
    ) { w, h ->
        val bx = FloatArray(6) { i ->
            w * (0.5f + 0.30f * sin(t * (0.6f + i * 0.13f) + i * 1.15f))
        }
        val by = FloatArray(6) { i ->
            h * (0.5f + 0.29f * cos(t * (0.55f + i * 0.17f) + i * 1.72f))
        }
        val br = floatArrayOf(11f, 9f, 12f, 8.5f, 10.5f, 7.5f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var field = 0f
                var nx = 0f
                var ny = 0f
                for (i in 0 until 6) {
                    val dx = (x - bx[i]) * 0.62f
                    val dy = (y - by[i]) * 1.18f
                    val d2 = dx * dx + dy * dy + 6f
                    val contrib = (br[i] * br[i]) / d2
                    field += contrib
                    nx += contrib * dx / d2
                    ny += contrib * dy / d2
                }
                if (field > 0.42f) {
                    val lum = ((field - 0.42f) * 0.58f).coerceIn(0f, 1f)
                    val spec = max(0f, (-nx * 0.6f - ny * 0.8f) * 8f).coerceIn(0f, 1f)
                    val col = if (spec > 0.45f) {
                        gradientRgb(spec, 0xFF2DD4BF.toInt(), 0xFFFFFFFF.toInt())
                    } else {
                        gradientRgb(
                            (lum + 0.2f * sin(t + x * 0.04f)).coerceIn(0f, 1f),
                            0xFF0F172A.toInt(),
                            0xFF0284C7.toInt(),
                            0xFF2DD4BF.toInt(),
                            0xFFA3E635.toInt(),
                            0xFFFEF08A.toInt()
                        )
                    }
                    plot(x, y, rampChar((lum * 0.82f + spec * 0.4f).coerceIn(0f, 1f)), col)
                }
            }
        }
    }
}

// 4. 3D Neon Hyper-Tunnel
@Composable
fun CyberTunnelWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.7f else 1.05f)

    UltraAsciiCanvas(
        title = "HYPERTUNNEL // WARP CORRIDOR",
        badge = "112×42 · 60fps",
        accentColor = Color(0xFFEC4899),
        bgHex = 0xFF07040B
    ) { w, h ->
        val ox = w * 0.5f + sin(t * 0.7f) * 8f
        val oy = h * 0.5f + cos(t * 0.55f) * 3.5f
        for (y in 0 until h) {
            val dy = (y - oy) * 1.95f
            for (x in 0 until w) {
                val dx = (x - ox)
                val dist = hypot(dx, dy).coerceAtLeast(1.2f)
                val depth = 180f / dist
                val angle = atan2(dy, dx) / PI.toFloat() + 1f
                val u = depth * 0.28f + t * 2.2f
                val v = angle * 6f + t * 0.35f + sin(depth * 0.06f + t) * 0.25f

                val rib = abs(sin(u * PI.toFloat())).pow(8f)
                val spoke = abs(sin(v * PI.toFloat())).pow(10f)
                val checker = if ((floor(u * 2f).toInt() + floor(v * 2f).toInt()) % 2 == 0) 0.16f else 0.04f
                val fog = (1f - exp(-dist * 0.032f)).coerceIn(0f, 1f)
                val energy = (rib * 0.75f + spoke * 0.65f + checker) * fog
                if (energy > 0.05f) {
                    val col = gradientRgb(
                        (u * 0.12f + v * 0.06f) % 1f,
                        0xFF0EA5E9.toInt(),
                        0xFF8B5CF6.toInt(),
                        0xFFEC4899.toInt(),
                        0xFFF59E0B.toInt(),
                        0xFF22D3EE.toInt()
                    )
                    plot(x, y, rampChar(energy.coerceIn(0f, 1f)), col)
                } else if (dist < 4.5f) {
                    plot(x, y, '@', 0xFFFFFFFF.toInt())
                }
            }
        }
    }
}

// 5. Voronoi Crystal Caustics
@Composable
fun VoronoiCrystalWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.3f else 0.8f)

    UltraAsciiCanvas(
        title = "VORONOI // PRISM CAUSTICS",
        badge = "112×42 · cellular",
        accentColor = Color(0xFF67E8F9),
        bgHex = 0xFF030812
    ) { w, h ->
        val pts = 11
        val px = FloatArray(pts) { i ->
            w * (0.5f + 0.44f * sin(t * (0.28f + i * 0.07f) + i * 2.13f))
        }
        val py = FloatArray(pts) { i ->
            h * (0.5f + 0.42f * cos(t * (0.31f + i * 0.06f) + i * 1.47f))
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var f1 = 1e9f
                var f2 = 1e9f
                var cid = 0
                for (i in 0 until pts) {
                    val dx = (x - px[i]) * 0.54f
                    val dy = (y - py[i]) * 1.05f
                    val d = sqrt(dx * dx + dy * dy)
                    if (d < f1) {
                        f2 = f1
                        f1 = d
                        cid = i
                    } else if (d < f2) {
                        f2 = d
                    }
                }
                val edge = (1f - ((f2 - f1) / 3.4f)).coerceIn(0f, 1f)
                val body = (1f - f1 / 20f).coerceIn(0f, 1f) * 0.35f
                val lum = max(edge.pow(1.6f), body)
                val hue = ((cid.toFloat() / pts) + t * 0.05f) % 1f
                val col = if (edge > 0.72f) {
                    qBlend(0xFF38BDF8.toInt(), 0xFFFFFFFF.toInt(), (edge - 0.72f) / 0.28f)
                } else {
                    gradientRgb(
                        hue,
                        0xFF0C4A6E.toInt(),
                        0xFF06B6D4.toInt(),
                        0xFF34D399.toInt(),
                        0xFF818CF8.toInt(),
                        0xFFC084FC.toInt()
                    )
                }
                plot(x, y, rampChar(lum), col)
            }
        }
    }
}

// 6. 3D Lorenz Chaotic Attractor
@Composable
fun LorenzAttractorWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.2f else 0.75f)

    UltraAsciiCanvas(
        title = "LORENZ // CHAOS ATTRACTOR",
        badge = "112×42 · 3D z-buf",
        accentColor = Color(0xFFF59E0B),
        bgHex = 0xFF060508
    ) { w, h ->
        // Subtle background star/grid dust
        for (y in 0 until h step 4) {
            for (x in 0 until w step 8) {
                plot(x, y, '.', 0xFF1F2937.toInt(), z = -100f)
            }
        }
        val yaw = t * 0.48f
        val pitch = 0.28f * sin(t * 0.23f)
        val cyaw = cos(yaw)
        val syaw = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

        var lx = 0.1f
        var ly = 0f
        var lz = 0f
        val dt = 0.0085f
        val steps = 2200
        val head = ((t * 190f).toInt()) % steps
        for (i in 0 until steps) {
            val dx = 10f * (ly - lx)
            val dy = lx * (28f - lz) - ly
            val dz = lx * ly - (8f / 3f) * lz
            lx += dx * dt
            ly += dy * dt
            lz += dz * dt

            val x0 = lx
            val y0 = lz - 24f
            val z0 = ly

            val rx = x0 * cyaw - z0 * syaw
            val rz1 = x0 * syaw + z0 * cyaw
            val ry = y0 * cp - rz1 * sp
            val rz = y0 * sp + rz1 * cp + 52f
            if (rz <= 2f) continue

            val sx = (w * 0.5f + rx * 92f / rz).roundToInt()
            val sy = (h * 0.5f - ry * 46f / rz).roundToInt()
            val frac = i.toFloat() / steps
            val distFromHead = ((head - i + steps) % steps).toFloat()
            val isComet = distFromHead < 95f
            val col = if (isComet) {
                qBlend(0xFFFDE047.toInt(), 0xFFFFFFFF.toInt(), 1f - distFromHead / 95f)
            } else {
                gradientRgb(
                    frac,
                    0xFF3B82F6.toInt(),
                    0xFF8B5CF6.toInt(),
                    0xFFEC4899.toInt(),
                    0xFFF97316.toInt(),
                    0xFFFACC15.toInt()
                )
            }
            val ch = when {
                isComet && distFromHead < 22f -> '@'
                isComet -> '*'
                else -> rampChar(((1f - rz / 95f) * 0.85f + 0.15f).coerceIn(0f, 1f))
            }
            plot(sx, sy, ch, col, z = -rz)
        }
    }
}

// 7. 3D Interlocking Torus Knot
@Composable
fun LissajousKnotWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 0.9f)

    UltraAsciiCanvas(
        title = "TORUS KNOT // (p=3, q=5)",
        badge = "112×42 · tubular",
        accentColor = Color(0xFFA78BFA),
        bgHex = 0xFF05060C
    ) { w, h ->
        val rotY = t * 0.72f
        val rotX = t * 0.41f
        val cy = cos(rotY); val sy = sin(rotY)
        val cx = cos(rotX); val sx = sin(rotX)

        val segs = 420
        for (i in 0 until segs) {
            val u = (i.toFloat() / segs) * 2f * PI.toFloat()
            val r = 2.0f + cos(5f * u) * 0.72f
            val px = r * cos(3f * u)
            val py = r * sin(3f * u)
            val pz = sin(5f * u) * 1.15f

            // Rotate Y then X
            val rx1 = px * cy - pz * sy
            val rz1 = px * sy + pz * cy
            val ry2 = py * cx - rz1 * sx
            val rz2 = py * sx + rz1 * cx + 5.8f
            val depth = rz2.coerceAtLeast(1f)

            val centerX = (w * 0.5f + rx1 * 76f / depth).roundToInt()
            val centerY = (h * 0.5f - ry2 * 36f / depth).roundToInt()
            val hue = ((i.toFloat() / segs) + t * 0.14f) % 1f
            val baseCol = gradientRgb(
                hue,
                0xFF22D3EE.toInt(),
                0xFF6366F1.toInt(),
                0xFFD946EF.toInt(),
                0xFFFB7185.toInt(),
                0xFFFBBF24.toInt(),
                0xFF22D3EE.toInt()
            )
            // Draw tubular cross-section for lush density
            for (oy in -1..1) {
                for (ox in -2..2) {
                    val d = hypot(ox * 0.55f, oy.toFloat())
                    if (d <= 1.28f) {
                        val shade = ((1f - d * 0.52f) * (1.2f - depth / 11f)).coerceIn(0.1f, 1f)
                        val col = if (shade > 0.78f) qBlend(baseCol, 0xFFFFFFFF.toInt(), 0.45f) else baseCol
                        plot(centerX + ox, centerY + oy, rampChar(shade), col, z = -depth - d * 0.08f)
                    }
                }
            }
        }
    }
}

// 8. Raymarched Ringed Planet
@Composable
fun RaymarchSphereWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.25f else 0.75f)

    UltraAsciiCanvas(
        title = "CHRONOS // RINGED EXOPLANET",
        badge = "112×42 · raymarch",
        accentColor = Color(0xFF34D399),
        bgHex = 0xFF03050A
    ) { w, h ->
        val lx = -0.58f; val ly = -0.35f; val lz = 0.73f
        val radius = 14.0f
        for (y in 0 until h) {
            for (x in 0 until w) {
                // Starfield backdrop
                val starHash = hash2d(x + (t * 0.4f).toInt(), y)
                if (starHash > 0.992f) {
                    val tw = 0.5f + 0.5f * sin(t * 2.5f + x * 0.7f + y)
                    plot(x, y, if (tw > 0.75f) '*' else '.', if (tw > 0.75f) 0xFFE2E8F0.toInt() else 0xFF64748B.toInt(), z = -50f)
                }

                val px = (x - w * 0.5f) * 0.54f
                val py = (y - h * 0.5f) * 1.12f

                // Tilted Saturn-like ring ellipse
                val ringX = px * 0.95f + py * 0.30f
                val ringY = (-px * 0.30f + py * 0.95f) * 3.15f
                val ringDist = hypot(ringX, ringY)
                if (ringDist in 17.5f..28.5f) {
                    val band = 0.5f + 0.5f * sin(ringDist * 1.65f + sin(ringX * 0.15f) * 0.4f)
                    val gap = if (ringDist in 22.8f..24.1f) 0.08f else 1f
                    val ringZ = if (ringY > 0f) 5f else -5f
                    if (ringZ > 0f || hypot(px, py) > radius) {
                        val lit = (0.35f + 0.65f * band) * gap
                        val col = gradientRgb(
                            (ringDist - 17.5f) / 11f,
                            0xFFFDE68A.toInt(),
                            0xFF67E8F9.toInt(),
                            0xFF818CF8.toInt()
                        )
                        plot(x, y, rampChar(lit * 0.88f), col, z = ringZ)
                    }
                }

                // Planet sphere
                val r2 = px * px + py * py
                if (r2 <= radius * radius) {
                    val pz = sqrt(radius * radius - r2)
                    val nx = px / radius
                    val ny = py / radius
                    val nz = pz / radius
                    val lon = atan2(nx, nz) + t * 0.45f
                    val lat = ny * 3.8f
                    val bands = fbm(lon * 1.4f, lat * 1.3f)
                    val diff = max(0f, nx * lx + ny * ly + nz * lz)
                    val rim = (1f - nz).pow(3.0f) * 0.85f
                    val shade = (diff * 0.88f + 0.12f + rim * 0.55f).coerceIn(0f, 1f)
                    val col = if (rim > 0.55f && diff > 0.1f) {
                        0xFF67E8F9.toInt()
                    } else if (bands > 0.56f) {
                        gradientRgb(shade, 0xFF064E3B.toInt(), 0xFF10B981.toInt(), 0xFFA7F3D0.toInt())
                    } else {
                        gradientRgb(shade, 0xFF0C4A6E.toInt(), 0xFF0284C7.toInt(), 0xFFBAE6FD.toInt())
                    }
                    plot(x, y, rampChar(shade), col, z = nz * 2f)
                }
            }
        }
    }
}

// 9. Turbulent Plasma Inferno
@Composable
fun FireInfernoWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.55f else 1.0f)

    UltraAsciiCanvas(
        title = "INFERNO // TURBULENT PLASMA",
        badge = "112×42 · fbm-4",
        accentColor = Color(0xFFF97316),
        bgHex = 0xFF080303
    ) { w, h ->
        for (y in 0 until h) {
            val yn = 1f - (y.toFloat() / (h - 1)) // 1 at bottom, 0 at top
            for (x in 0 until w) {
                val xn = (x.toFloat() / w) * 2f - 1f
                val n = fbm(xn * 3.8f + sin(yn * 5f + t * 2f) * 0.35f, yn * 4.5f - t * 3.1f)
                val n2 = fbm(xn * 7.2f - t * 0.9f, yn * 7.8f - t * 4.7f)
                val heat = (yn * 1.18f - abs(xn) * 0.34f + (n * 0.55f + n2 * 0.45f) * 0.92f - 0.52f)
                    .coerceIn(0f, 1.3f)
                if (heat > 0.08f) {
                    val v = (heat / 1.25f).coerceIn(0f, 1f)
                    val col = gradientRgb(
                        v,
                        0xFF1F0A0A.toInt(),
                        0xFF7F1D1D.toInt(),
                        0xFFDC2626.toInt(),
                        0xFFF97316.toInt(),
                        0xFFFACC15.toInt(),
                        0xFFFFFFFF.toInt()
                    )
                    plot(x, y, rampChar(v), col)
                } else if (hash2d(x, y + (t * 24f).toInt()) > 0.996f && yn < 0.78f) {
                    plot(x, y, '.', 0xFFFDBA74.toInt())
                }
            }
        }
    }
}

// 10. Quantum Wave Interference Hologram
@Composable
fun QuantumWaveWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 0.95f)

    UltraAsciiCanvas(
        title = "QUANTUM // WAVE INTERFERENCE",
        badge = "112×42 · 3-source",
        accentColor = Color(0xFF818CF8),
        bgHex = 0xFF040610
    ) { w, h ->
        val s1x = w * (0.28f + 0.12f * sin(t * 0.65f)); val s1y = h * (0.45f + 0.2f * cos(t * 0.5f))
        val s2x = w * (0.72f + 0.12f * cos(t * 0.58f)); val s2y = h * (0.45f + 0.2f * sin(t * 0.62f))
        val s3x = w * 0.5f; val s3y = h * (0.72f + 0.14f * sin(t * 0.75f))

        for (y in 0 until h) {
            for (x in 0 until w) {
                val d1 = hypot((x - s1x) * 0.52f, y - s1y)
                val d2 = hypot((x - s2x) * 0.52f, y - s2y)
                val d3 = hypot((x - s3x) * 0.52f, y - s3y)
                val wave = (sin(d1 * 0.85f - t * 4.2f) +
                    sin(d2 * 0.85f - t * 4.2f) +
                    sin(d3 * 0.85f - t * 3.8f)) / 3f
                val amp = (wave * 0.5f + 0.5f).pow(1.25f)
                val col = gradientRgb(
                    amp,
                    0xFF0F172A.toInt(),
                    0xFF312E81.toInt(),
                    0xFF6366F1.toInt(),
                    0xFF38BDF8.toInt(),
                    0xFFF0FDF4.toInt()
                )
                plot(x, y, rampChar(amp), col)
            }
        }
    }
}

// 11. Supernova Shockwave Burst
@Composable
fun SupernovaBurstWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.5f else 0.9f)

    UltraAsciiCanvas(
        title = "SUPERNOVA // SHOCKWAVE CORE",
        badge = "112×42 · nebula",
        accentColor = Color(0xFFF472B6),
        bgHex = 0xFF05040B
    ) { w, h ->
        val cx = w * 0.5f
        val cy = h * 0.5f
        val pulse = (t * 0.42f) % 1f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx) * 0.52f
                val dy = (y - cy) * 1.04f
                val r = hypot(dx, dy)
                val ang = atan2(dy, dx)

                val core = exp(-r * r * 0.09f) * 1.35f
                val ring1R = 4f + pulse * 26f
                val ring1 = exp(-((r - ring1R) * (r - ring1R)) * 0.24f) * (1f - pulse * 0.65f)
                val ring2R = 4f + ((pulse + 0.5f) % 1f) * 26f
                val ring2 = exp(-((r - ring2R) * (r - ring2R)) * 0.28f) * 0.72f
                val jets = (abs(sin(ang * 5f + r * 0.25f - t * 2.2f)).pow(5f)) * exp(-r * 0.075f) * 0.95f
                val stars = if (hash2d(x, y) > 0.994f) 0.4f else 0f

                val energy = (core + ring1 + ring2 + jets + stars).coerceIn(0f, 1.3f)
                if (energy > 0.06f) {
                    val v = (energy / 1.15f).coerceIn(0f, 1f)
                    val col = if (core > 0.55f) {
                        qBlend(0xFFFDE047.toInt(), 0xFFFFFFFF.toInt(), (core - 0.55f).coerceIn(0f, 1f))
                    } else {
                        gradientRgb(
                            (r / 28f + t * 0.1f) % 1f,
                            0xFFFEF08A.toInt(),
                            0xFFFB7185.toInt(),
                            0xFFC026D3.toInt(),
                            0xFF4F46E5.toInt(),
                            0xFF06B6D4.toInt()
                        )
                    }
                    plot(x, y, rampChar(v), col)
                }
            }
        }
    }
}

// 12. Cyberpunk Mega-City Skyline & Rain
@Composable
fun CyberCitySkylineWidget(telemetry: WidgetTelemetry) {
    val t = rememberAsciiAnimationTime(if (telemetry.isStreaming) 1.4f else 0.95f)

    UltraAsciiCanvas(
        title = "NEO-TOKYO // CYBER SKYLINE",
        badge = "112×42 · rain+refl",
        accentColor = Color(0xFF06B6D4),
        bgHex = 0xFF050712
    ) { w, h ->
        val horizon = (h * 0.72f).toInt()
        // Twilight sky + moon halo
        val mx = w * 0.76f
        val my = h * 0.22f
        for (y in 0 until horizon) {
            val skyT = y.toFloat() / horizon
            for (x in 0 until w) {
                val md = hypot((x - mx) * 0.5f, y - my)
                if (md < 4.5f) {
                    plot(x, y, rampChar(1f - md / 5.5f), 0xFFFDE68A.toInt())
                } else if (md < 10f) {
                    val glow = ((1f - md / 10f) * 0.35f)
                    plot(x, y, rampChar(glow), 0xFF38BDF8.toInt())
                } else if (hash2d(x, y) > 0.988f && y < horizon - 8) {
                    plot(x, y, '.', 0xFF94A3B8.toInt())
                } else if (skyT > 0.65f) {
                    val haze = (skyT - 0.65f) * 0.8f
                    plot(x, y, rampChar(haze * 0.35f), gradientRgb(skyT, 0xFF0F172A.toInt(), 0xFF312E81.toInt(), 0xFF831843.toInt()))
                }
            }
        }

        // Volumetric searchlight beams
        for (b in 0..1) {
            val bx = if (b == 0) w * 0.24f else w * 0.66f
            val angle = sin(t * (0.45f + b * 0.15f) + b * 1.9f) * 0.35f
            for (y in 0 until horizon) {
                val dy = horizon - y
                val cx = bx + dy * angle * 2.1f
                for (ox in -2..2) {
                    val ix = (cx + ox).roundToInt()
                    if (ix in 0 until w) {
                        val fade = (1f - abs(ox) / 3f) * (1f - dy.toFloat() / horizon) * 0.45f
                        plot(ix, y, rampChar(fade), 0xFF67E8F9.toInt(), z = -1f)
                    }
                }
            }
        }

        // Procedural skyline buildings + glowing windows
        var bx = 0
        var idx = 0
        while (bx < w) {
            val bw = 5 + (hash2d(idx, 17) * 8).toInt()
            val bh = 8 + (hash2d(idx, 43) * (horizon - 9)).toInt()
            val top = horizon - bh
            val neonEdge = if (idx % 3 == 0) 0xFFEC4899.toInt() else if (idx % 3 == 1) 0xFF22D3EE.toInt() else 0xFFA855F7.toInt()
            for (y in top until horizon) {
                for (x in bx until min(w, bx + bw)) {
                    val isEdge = x == bx || x == bx + bw - 1 || y == top
                    if (isEdge) {
                        plot(x, y, if (y == top) '=' else '|', neonEdge, z = 2f)
                    } else {
                        val win = (x - bx) % 2 == 1 && (y - top) % 2 == 1
                        val lit = win && hash2d(x * 3, y * 5 + ((t * 0.3f).toInt() and 1)) > 0.42f
                        if (lit) {
                            val wc = if (hash2d(x, y) > 0.65f) 0xFFFDE047.toInt() else 0xFF67E8F9.toInt()
                            plot(x, y, '#', wc, z = 2f)
                        } else {
                            plot(x, y, '.', 0xFF0F172A.toInt(), z = 1.5f)
                        }
                    }
                }
            }
            // Water reflection below horizon
            for (y in horizon until h) {
                val ry = y - horizon
                val ripple = (sin(y * 0.9f + t * 5f + idx) * 1.4f).roundToInt()
                for (x in bx until min(w, bx + bw)) {
                    val rx = (x + ripple).coerceIn(0, w - 1)
                    val mirror = hash2d(rx, (ry * 2) % 13)
                    if (mirror > 0.55f) {
                        val fade = (1f - ry.toFloat() / (h - horizon)).coerceIn(0.15f, 1f)
                        val rc = qBlend(0xFF090D16.toInt(), neonEdge, fade * 0.72f)
                        plot(x, y, rampChar(fade * 0.65f), rc, z = 1f)
                    }
                }
            }
            bx += bw + (if (idx % 4 == 0) 2 else 0)
            idx++
        }

        // Diagonal cyberpunk rain streaks
        for (i in 0 until 75) {
            val rx = ((hash2d(i, 91) * w + t * 28f * (0.6f + hash2d(i, 7))) % w).toInt()
            val ry = ((hash2d(i, 33) * h + t * 42f * (0.7f + hash2d(i, 19))) % h).toInt()
            plot(rx, ry, '/', 0xFF93C5FD.toInt(), z = 5f)
        }
    }
}
