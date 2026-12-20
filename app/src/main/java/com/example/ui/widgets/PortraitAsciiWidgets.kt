package com.example.ui.widgets

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kotlin.math.sin

/**
 * 1. Reze — Daisy Rain (116×68 true-color portrait converted from IMG_a26ca157)
 */
@Composable
fun PortraitRezeDaisyWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.35f else 1f
    PortraitAsciiWidget(
        assetName = "reze_daisy.aart",
        title = "REZE // DAISY RAIN",
        badge = "116×68 RGB",
        accentColor = Color(0xFF6EE7B7),
        speed = speed,
        ambientTint = rgb(215, 255, 232)
    ) { t, w, h ->
        // Soft falling rain streaks around edges
        for (i in 0 until 26) {
            val rx = (hash2d(i, 7) * w).toInt()
            if (rx in (w * 0.24f).toInt()..(w * 0.76f).toInt()) continue
            val spd = 14f + hash2d(i, 19) * 18f
            val ry = ((hash2d(i, 31) * h + t * spd) % h).toInt()
            plot(rx, ry, '|', rgb(150, 220, 210), bloom = 0.25f)
            if (ry > 0) plot(rx, ry - 1, ':', rgb(90, 150, 150), bloom = 0.12f)
        }
        // Subtle floating emerald sparkles
        for (i in 0 until 10) {
            val px = (hash2d(i, 53) * w).toInt()
            val py = ((hash2d(i, 61) * h - t * 3.5f + h * 10) % h).toInt()
            val pulse = 0.5f + 0.5f * sin(t * 3.1f + i * 1.7f)
            if (pulse > 0.72f) {
                plot(px, py, if (pulse > 0.88f) '+' else '.', rgb(140, 255, 195), bloom = 0.55f)
            }
        }
    }
}

/**
 * 2. Reze — Bun & Choker (98×76 true-color portrait converted from IMG_358bbcf5, pure OLED black background)
 */
@Composable
fun PortraitRezeBunWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.35f else 1f
    PortraitAsciiWidget(
        assetName = "reze_bun.aart",
        title = "REZE // VIOLET NOCTURNE",
        badge = "98×76 RGB",
        accentColor = Color(0xFFC4B5FD),
        speed = speed,
        ambientTint = rgb(232, 225, 255)
    ) { t, w, h ->
        // Twinkling violet/emerald motes floating in the pure-black space around the silhouette
        for (i in 0 until 24) {
            val px = ((hash2d(i, 13) * w + sin(t * 0.7f + i) * 2.2f).toInt()).coerceIn(0, w - 1)
            val py = ((hash2d(i, 29) * h - t * (1.8f + hash2d(i, 41) * 2.2f) + h * 10) % h).toInt()
            // Keep center silhouette clear
            if (px in (w * 0.25f).toInt()..(w * 0.75f).toInt() && py in (h * 0.16f).toInt()..(h * 0.86f).toInt()) continue
            val pulse = 0.5f + 0.5f * sin(t * 2.4f + i * 2.1f)
            val col = if (i % 3 == 0) rgb(110, 240, 175) else rgb(196, 181, 253)
            val ch = when {
                pulse > 0.85f -> '*'
                pulse > 0.58f -> '+'
                else -> '.'
            }
            plot(px, py, ch, col, bloom = if (pulse > 0.65f) 0.55f else 0.25f)
        }
    }
}

/**
 * 3. Ellen — Crimson Edge (100×74 true-color portrait converted from IMG_9997aed8)
 */
@Composable
fun PortraitEllenRedWidget(telemetry: WidgetTelemetry) {
    val speed = if (telemetry.isStreaming) 1.4f else 1f
    PortraitAsciiWidget(
        assetName = "ellen_red.aart",
        title = "ELLEN // CRIMSON SHARK",
        badge = "100×74 RGB",
        accentColor = Color(0xFFFB7185),
        speed = speed,
        ambientTint = rgb(255, 220, 226)
    ) { t, w, h ->
        // Rising ruby embers on the margins
        for (i in 0 until 22) {
            val side = if (i % 2 == 0) hash2d(i, 5) * 0.2f else 0.8f + hash2d(i, 11) * 0.2f
            val px = ((side * w) + sin(t * 1.9f + i) * 1.6f).toInt().coerceIn(0, w - 1)
            val spd = 4f + hash2d(i, 23) * 8f
            val py = ((h - ((hash2d(i, 37) * h + t * spd) % h))).toInt().coerceIn(0, h - 1)
            val fade = 1f - py.toFloat() / h
            val col = exactGradient(fade, rgb(255, 210, 210), rgb(244, 63, 94), rgb(136, 19, 55))
            val ch = if (i % 3 == 0) '*' else if (i % 2 == 0) '+' else '.'
            plot(px, py, ch, col, bloom = 0.5f * (1f - fade * 0.5f))
        }
    }
}
