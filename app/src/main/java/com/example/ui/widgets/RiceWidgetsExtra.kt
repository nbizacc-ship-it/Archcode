package com.example.ui.widgets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
