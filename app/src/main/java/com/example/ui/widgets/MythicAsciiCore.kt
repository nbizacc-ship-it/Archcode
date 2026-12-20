package com.example.ui.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Decoded true-color ASCII frame loaded from app/src/main/assets/ascii/<name>.aart.
 * Binary format:
 *   - 2 bytes big-endian unsigned short width
 *   - 2 bytes big-endian unsigned short height
 *   - width * height * 4 bytes row-major: (asciiByte, r, g, b)
 */
internal class AartFrame(
    val w: Int,
    val h: Int,
    val chars: CharArray,
    val colors: IntArray,
    val lum: FloatArray
)

internal object PortraitAsciiLoader {
    private val cache = ConcurrentHashMap<String, AartFrame>()

    fun decode(bytes: ByteArray): AartFrame {
        DataInputStream(bytes.inputStream()).use { dis ->
            val w = dis.readUnsignedShort()
            val h = dis.readUnsignedShort()
            val count = w * h
            val chars = CharArray(count)
            val colors = IntArray(count)
            val lum = FloatArray(count)
            for (i in 0 until count) {
                val ascii = dis.readUnsignedByte()
                val r = dis.readUnsignedByte()
                val g = dis.readUnsignedByte()
                val b = dis.readUnsignedByte()
                chars[i] = if (ascii in 32..126) ascii.toChar() else ' '
                if (ascii == 32 && r == 0 && g == 0 && b == 0) {
                    colors[i] = 0
                    lum[i] = 0f
                } else {
                    colors[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                }
            }
            return AartFrame(w, h, chars, colors, lum)
        }
    }

    suspend fun load(context: Context, fileName: String): AartFrame? {
        cache[fileName]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("ascii/$fileName").use { stream ->
                    decode(stream.readBytes())
                }
            }.getOrNull()?.also { frame ->
                cache[fileName] = frame
            }
        }
    }

    /**
     * Bakes an ultra-dense 27K-character ASCII portrait into a sharp ARGB_8888 Bitmap once
     * so GPU drawBitmapMesh can breathe, sway hair, tilt, and animate signature FX at 60fps.
     */
    fun bakeToBitmap(frame: AartFrame, cellW: Float = 6f, cellH: Float = 9.7f): Bitmap {
        val bw = (frame.w * cellW).roundToInt().coerceAtLeast(1)
        val bh = (frame.h * cellH).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(android.graphics.Color.TRANSPARENT)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            isSubpixelText = true
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
            textSize = cellH * 1.18f
        }
        val fm = glyphPaint.fontMetrics
        val baselineOffset = cellH * 0.5f - (fm.ascent + fm.descent) * 0.5f
        val chBuf = CharArray(1)

        // Subtle phosphor halo behind bright highlights (eyes, daisy, white shirt, crimson tips)
        val glowR = cellH * 1.25f
        for (y in 0 until frame.h step 2) {
            val rowOff = y * frame.w
            val cy = (y + 0.5f) * cellH
            for (x in 0 until frame.w step 2) {
                val idx = rowOff + x
                val l = frame.lum[idx]
                if (l > 0.58f) {
                    val c = frame.colors[idx]
                    if (c == 0) continue
                    glowPaint.color = withAlphaRgb(c, (l - 0.52f) * 0.22f)
                    canvas.drawCircle((x + 0.5f) * cellW, cy, glowR, glowPaint)
                }
            }
        }

        // Render every single ultra-dense colored ASCII glyph
        for (y in 0 until frame.h) {
            val by = y * cellH + baselineOffset
            val rowOff = y * frame.w
            for (x in 0 until frame.w) {
                val idx = rowOff + x
                val ch = frame.chars[idx]
                if (ch == ' ') continue
                val col = frame.colors[idx]
                if (col == 0) continue
                glyphPaint.color = col
                chBuf[0] = ch
                canvas.drawText(chBuf, 0, 1, (x + 0.5f) * cellW, by, glyphPaint)
            }
        }
        return bmp
    }
}

/**
 * Fast flat-array glyph buffer with depth testing and per-cell phosphor bloom strength.
 */
internal class FastGlyphBuffer(val w: Int, val h: Int) {
    val chars = CharArray(w * h) { ' ' }
    val colors = IntArray(w * h)
    val depth = FloatArray(w * h) { Float.NEGATIVE_INFINITY }
    val glow = FloatArray(w * h)

    fun clear() {
        chars.fill(' ')
        colors.fill(0)
        depth.fill(Float.NEGATIVE_INFINITY)
        glow.fill(0f)
    }

    fun plot(x: Int, y: Int, ch: Char, colorArgb: Int, z: Float = 0f, bloom: Float = 0f) {
        if (x !in 0 until w || y !in 0 until h) return
        val idx = y * w + x
        if (z >= depth[idx]) {
            depth[idx] = z
            chars[idx] = ch
            colors[idx] = colorArgb
            glow[idx] = bloom
        }
    }

    fun plotAdditive(x: Int, y: Int, ch: Char, colorArgb: Int, bloom: Float = 0f) {
        if (x !in 0 until w || y !in 0 until h) return
        val idx = y * w + x
        val existing = colors[idx]
        if (existing == 0 || chars[idx] == ' ') {
            chars[idx] = ch
            colors[idx] = colorArgb
            glow[idx] = bloom
        } else {
            val r = min(255, ((existing shr 16) and 0xFF) + ((colorArgb shr 16) and 0xFF))
            val g = min(255, ((existing shr 8) and 0xFF) + ((colorArgb shr 8) and 0xFF))
            val b = min(255, (existing and 0xFF) + (colorArgb and 0xFF))
            chars[idx] = ch
            colors[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            glow[idx] = maxOf(glow[idx], bloom)
        }
    }

    fun plotText(x: Int, y: Int, text: String, colorArgb: Int, z: Float = 1f, bloom: Float = 0f) {
        for (i in text.indices) {
            val ch = text[i]
            if (ch != ' ') plot(x + i, y, ch, colorArgb, z, bloom)
        }
    }
}

internal fun rgb(r: Int, g: Int, b: Int): Int =
    (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

internal fun scaleRgb(argb: Int, factor: Float): Int {
    val r = (((argb shr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
    val g = (((argb shr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
    val b = ((argb and 0xFF) * factor).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

internal fun withAlphaRgb(argb: Int, alpha01: Float): Int {
    val a = (alpha01.coerceIn(0f, 1f) * 255f).roundToInt()
    return (a shl 24) or (argb and 0x00FFFFFF)
}

internal fun exactGradient(t: Float, vararg stops: Int): Int {
    if (stops.isEmpty()) return 0xFFFFFFFF.toInt()
    if (stops.size == 1) return stops[0]
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceIn(0, stops.size - 2)
    return blendRgb(stops[i], stops[i + 1], x - i)
}

/**
 * Pure OLED-black high-speed phosphor ASCII canvas using nativeCanvas.drawText.
 * Renders glowing true-color RGB glyphs at smooth 60fps with zero per-glyph String allocations.
 */
@Composable
internal fun MythicGlyphCanvas(
    title: String,
    badge: String,
    accentColor: Color,
    cols: Int,
    rows: Int,
    cellAspect: Float = 0.62f,
    bgHex: Long = 0xFF000000,
    showHeader: Boolean = true,
    bloomStrength: Float = 1f,
    draw: FastGlyphBuffer.(w: Int, h: Int) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val buffer = remember(cols, rows) { FastGlyphBuffer(cols, rows) }
    val glyphPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            isSubpixelText = true
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
    }
    val glowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }
    val chBuf = remember { CharArray(1) }

    buffer.clear()
    buffer.draw(cols, rows)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(bgHex))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 4.dp,
                    end = 4.dp,
                    top = if (showHeader) 18.dp else 4.dp,
                    bottom = 4.dp
                )
        ) {
            if (size.width <= 1f || size.height <= 1f) return@Canvas
            val maxCellW = size.width / cols
            val maxCellH = size.height / rows
            val cellH = min(maxCellH, maxCellW / cellAspect)
            val cellW = cellH * cellAspect
            val originX = (size.width - cols * cellW) * 0.5f
            val originY = (size.height - rows * cellH) * 0.5f

            glyphPaint.textSize = cellH * 1.08f
            val fm = glyphPaint.fontMetrics
            val baselineOffset = cellH * 0.5f - (fm.ascent + fm.descent) * 0.5f

            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas

                // Pass 1: Soft phosphor bloom halos on bright glowing glyphs
                if (bloomStrength > 0.05f) {
                    val baseR = cellH * 1.08f
                    for (y in 0 until rows) {
                        val cy = originY + (y + 0.5f) * cellH
                        val rowOff = y * cols
                        for (x in 0 until cols) {
                            val idx = rowOff + x
                            val b = buffer.glow[idx] * bloomStrength
                            if (b <= 0.14f) continue
                            val color = buffer.colors[idx]
                            if (color == 0) continue
                            val cx = originX + (x + 0.5f) * cellW
                            glowPaint.color = withAlphaRgb(color, (b * 0.19f).coerceAtMost(0.32f))
                            nc.drawCircle(cx, cy, baseR * (0.78f + b * 0.62f), glowPaint)
                        }
                    }
                }

                // Pass 2: Crisp monospace glyphs
                for (y in 0 until rows) {
                    val by = originY + y * cellH + baselineOffset
                    val rowOff = y * cols
                    for (x in 0 until cols) {
                        val idx = rowOff + x
                        val ch = buffer.chars[idx]
                        if (ch == ' ') continue
                        val color = buffer.colors[idx]
                        if (color == 0) continue
                        glyphPaint.color = color
                        chBuf[0] = ch
                        nc.drawText(chBuf, 0, 1, originX + (x + 0.5f) * cellW, by, glyphPaint)
                    }
                }
            }
        }

        if (showHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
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
                    color = tokens.textMuted.copy(alpha = 0.85f),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Renders an ultra-high-res 27K-character ASCII portrait cached onto an ARGB_8888 Bitmap,
 * animated live at 60fps via GPU drawBitmapMesh (breathing, hair sway, subtle head tilt)
 * layered with signature scene underlay & foreground FX shaders!
 */
@Composable
internal fun PortraitAsciiWidget(
    assetName: String,
    title: String,
    badge: String,
    accentColor: Color,
    speed: Float = 1f,
    breathAmp: Float = 0.011f,
    hairSwayAmp: Float = 0.014f,
    tiltAmp: Float = 0.008f,
    underlayDraw: (DrawScope.(t: Float, ox: Float, oy: Float, dw: Float, dh: Float) -> Unit)? = null,
    overlayDraw: (DrawScope.(t: Float, ox: Float, oy: Float, dw: Float, dh: Float) -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = LocalRiceTokens.current
    val t = rememberAsciiAnimationTime(speed)

    val bakedState by produceState<Pair<AartFrame, Bitmap>?>(initialValue = null, key1 = assetName) {
        val loaded = PortraitAsciiLoader.load(context, assetName) ?: return@produceState
        val bmp = withContext(Dispatchers.Default) {
            PortraitAsciiLoader.bakeToBitmap(loaded, cellW = 6f, cellH = 9.7f)
        }
        value = loaded to bmp
    }

    DisposableEffect(bakedState?.second) {
        val bmpToRecycle = bakedState?.second
        onDispose {
            // Keep GC safe: do not recycle if still drawn in same frame
            if (bmpToRecycle != null && !bmpToRecycle.isRecycled) {
                bmpToRecycle.recycle()
            }
        }
    }

    val meshCols = 8
    val meshRows = 8
    val meshVerts = remember { FloatArray((meshCols + 1) * (meshRows + 1) * 2) }
    val bitmapPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val dstRect = remember { RectF() }

    val loaded = bakedState

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (loaded == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "BAKING 27K-CHAR ASCII...",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.sp,
                    color = accentColor
                )
            }
        } else {
            val frame = loaded.first
            val bmp = loaded.second
            val aspect = (frame.w * 0.62f) / frame.h

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 2.dp, end = 2.dp, top = 16.dp, bottom = 2.dp)
            ) {
                if (size.width <= 1f || size.height <= 1f || bmp.isRecycled) return@Canvas

                val drawH = min(size.height, size.width / aspect)
                val drawW = drawH * aspect
                val ox = (size.width - drawW) * 0.5f
                val oy = (size.height - drawH) * 0.5f
                dstRect.set(ox, oy, ox + drawW, oy + drawH)

                // Signature background aura / slash lines / rainy glass behind the character
                underlayDraw?.invoke(this, t, ox, oy, drawW, drawH)

                // Smooth organic vertex warp for breathing, hair wind-sway, and subtle head motion
                val breath = sin(t * 2.15f) * breathAmp
                val swayPrimary = sin(t * 1.45f) * hairSwayAmp
                val swaySecondary = sin(t * 2.9f + 1.1f) * (hairSwayAmp * 0.35f)
                val headTilt = sin(t * 0.95f) * tiltAmp

                var ptr = 0
                for (r in 0..meshRows) {
                    val v = r.toFloat() / meshRows
                    // Hair & head region sways more near outer edges; chest breathes subtly
                    val topWeight = (1f - v).coerceIn(0f, 1f)
                    val chestWeight = (sin(v * Math.PI.toFloat()) * (0.35f + v * 0.65f))
                    for (c in 0..meshCols) {
                        val u = c.toFloat() / meshCols
                        val edgeFactor = (u - 0.5f) * 2f // -1 left .. +1 right
                        val absEdge = kotlin.math.abs(edgeFactor)

                        // Hair wind sway stronger on lower/outer bangs & head tilt around neck pivot
                        val dxNorm = (swayPrimary * (0.35f + topWeight * 0.75f) * (0.3f + absEdge * 0.8f)) +
                            (swaySecondary * sin(v * 5.2f + u * 2.4f) * absEdge) +
                            (headTilt * (0.78f - v))
                        // Subtle breathing lift & expansion
                        val dyNorm = (-breath * chestWeight) +
                            (headTilt * edgeFactor * 0.45f) +
                            (sin(t * 2.15f + u * 1.6f) * breathAmp * 0.35f * topWeight)

                        meshVerts[ptr++] = ox + (u + dxNorm) * drawW
                        meshVerts[ptr++] = oy + (v + dyNorm) * drawH
                    }
                }

                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawBitmapMesh(
                        bmp,
                        meshCols,
                        meshRows,
                        meshVerts,
                        0,
                        null,
                        0,
                        bitmapPaint
                    )
                }

                // Signature scene foreground animation (eye glint flares, blink shimmer, petals, sparks, rain)
                overlayDraw?.invoke(this, t, ox, oy, drawW, drawH)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 3.dp),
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
                color = tokens.textMuted.copy(alpha = 0.85f),
                maxLines = 1
            )
        }
    }
}
