package com.example.ui.widgets

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.proxy.ProxyStatus
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun GitHeatmapWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var wave by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(320L)
            wave = (wave + 1) % 16
        }
    }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("GIT // commit matrix", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.accent)
            Text("main · active", fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.statusGreen)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(42.dp)) {
            val cols = 16
            val rows = 4
            val cellW = (size.width / cols)
            val cellH = (size.height / rows)
            val box = minOf(cellW, cellH) - 3.dp.toPx()
            for (c in 0 until cols) {
                for (r in 0 until rows) {
                    val intensity = ((c + r + wave) % 5) / 4f
                    drawRoundRect(
                        color = if (c == wave) tokens.secondaryAccent else tokens.accent.copy(alpha = 0.15f + intensity * 0.75f),
                        topLeft = Offset(c * cellW, r * cellH),
                        size = Size(box.coerceAtLeast(4f), box.coerceAtLeast(4f)),
                        cornerRadius = CornerRadius(2.dp.toPx())
                    )
                }
            }
        }
    }
}

@Composable
fun CrtOscilloscopeWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val transition = rememberInfiniteTransition(label = "crt")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(if (telemetry.isStreaming) 900 else 2200, easing = LinearEasing)),
        label = "crt_phase"
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        // Subtle CRT grid lines
        for (i in 1..3) {
            val y = size.height * (i / 4f)
            drawLine(tokens.border.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f)
        }
        val pathA = Path()
        val pathB = Path()
        val steps = 60
        for (i in 0..steps) {
            val x = (i / steps.toFloat()) * size.width
            val rad = (i / steps.toFloat()) * 4f * PI.toFloat() + phase
            val yA = size.height * 0.5f + sin(rad) * size.height * 0.32f
            val yB = size.height * 0.5f + cos(rad * 1.4f) * size.height * 0.22f
            if (i == 0) {
                pathA.moveTo(x, yA)
                pathB.moveTo(x, yB)
            } else {
                pathA.lineTo(x, yA)
                pathB.lineTo(x, yB)
            }
        }
        drawPath(pathA, tokens.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(pathB, tokens.secondaryAccent.copy(alpha = 0.8f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun ProviderMatrixWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var scanIdx by remember { mutableIntStateOf(0) }
    val items = telemetry.providers.take(8)
    LaunchedEffect(items.size) {
        while (true) {
            delay(500L)
            if (items.isNotEmpty()) scanIdx = (scanIdx + 1) % items.size
        }
    }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("REPO PROVIDERS // LED", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.accent)
            Text(
                "${items.count { it.apiKey.isNotBlank() || it.id == "ollama" }}/${items.size} armed",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.secondaryAccent
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { idx, p ->
                val ready = p.apiKey.isNotBlank() || p.id == "ollama"
                val scanning = idx == scanIdx
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (scanning) tokens.surfaceAlt else tokens.background)
                        .border(1.dp, if (scanning) tokens.accent else tokens.border, RoundedCornerShape(4.dp))
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (ready) tokens.statusGreen else tokens.statusAmber.copy(alpha = 0.6f))
                    )
                    Text(p.shortTag, fontFamily = tokens.codeFont, fontSize = 8.5.sp, color = tokens.textPrimary)
                }
            }
        }
    }
}

@Composable
fun PomodoroRingWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var remainingSec by remember { mutableIntStateOf(25 * 60) }
    var running by remember { mutableStateOf(false) }

    LaunchedEffect(running) {
        while (running && remainingSec > 0) {
            delay(1000L)
            remainingSec--
        }
        if (remainingSec == 0) running = false
    }

    val mins = remainingSec / 60
    val secs = remainingSec % 60
    val progress = remainingSec / (25f * 60f)

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(modifier = Modifier.size(48.dp)) {
                drawArc(
                    color = tokens.border,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(4.dp.toPx())
                )
                drawArc(
                    color = tokens.accent,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Column {
                Text(
                    text = String.format(Locale.US, "%02d:%02d", mins, secs),
                    fontFamily = tokens.codeFont,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = if (running) "coding sprint active" else "tap to focus",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.sp,
                    color = tokens.textMuted
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (running) "PAUSE" else "START",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.background,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(tokens.accent)
                    .clickable { running = !running }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Text(
                text = "RST",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                color = tokens.textPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, tokens.border, RoundedCornerShape(6.dp))
                    .clickable {
                        running = false
                        remainingSec = 25 * 60
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun HexClockWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("EEE yyyy-MM-dd", Locale.US) }
    val uptimeSec = telemetry.proxyState.startedAtMs?.let { (nowMs - it) / 1000L } ?: 0L

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = fmt.format(Date(nowMs)),
                fontFamily = tokens.codeFont,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            Text(
                text = dateFmt.format(Date(nowMs)),
                fontFamily = tokens.codeFont,
                fontSize = 10.5.sp,
                color = tokens.textMuted
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "0x${(nowMs / 1000L).toString(16).uppercase()}",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                color = tokens.secondaryAccent
            )
            Text(
                text = if (telemetry.proxyState.status == ProxyStatus.RUNNING) "up ${uptimeSec}s" else "proxy idle",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.statusGreen
            )
        }
    }
}

@Composable
fun AsciiBannerWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var showCursor by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500L)
            showCursor = !showCursor
        }
    }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Text(
            text = "┌──(archcode㉿localhost)-[~/free-claude-code]",
            fontFamily = tokens.codeFont,
            fontSize = 10.5.sp,
            color = tokens.accent
        )
        Text(
            text = "└─❯ ${if (telemetry.proxyState.status == ProxyStatus.RUNNING) "serving ${telemetry.proxyState.localUrl}" else "press START to launch"}${if (showCursor) "_" else " "}",
            fontFamily = tokens.codeFont,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.secondaryAccent
        )
    }
}
