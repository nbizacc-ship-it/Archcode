package com.example.ui.widgets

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ProviderConfigEntity
import com.example.data.preferences.RiceWidgetId
import com.example.proxy.ProxyRuntimeState
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.delay

data class WidgetTelemetry(
    val proxyState: ProxyRuntimeState = ProxyRuntimeState(),
    val isStreaming: Boolean = false,
    val activeModel: String = "gemini-4-hydrogen",
    val totalTokens: Int = 0,
    val providers: List<ProviderConfigEntity> = emptyList()
)

@Composable
fun RiceAnimatedWidget(
    widgetId: RiceWidgetId,
    telemetry: WidgetTelemetry,
    modifier: Modifier = Modifier,
    compactPreview: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val isPortrait = widgetId.category == "Portraits"
    val isMythic = widgetId.category == "Mythic ASCII"
    val isScenic = widgetId == RiceWidgetId.LAKESIDE_ASCII
    val fullBleed = isPortrait || isMythic || isScenic
    val heightDp = when {
        isPortrait && compactPreview -> 206.dp
        isPortrait -> 320.dp
        widgetId == RiceWidgetId.MYTHIC_WAVES && compactPreview -> 184.dp
        widgetId == RiceWidgetId.MYTHIC_WAVES -> 304.dp
        isMythic && compactPreview -> 168.dp
        isMythic -> 284.dp
        isScenic && compactPreview -> 146.dp
        isScenic -> 248.dp
        compactPreview -> 84.dp
        else -> 98.dp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clip(shape)
            .background(tokens.surface)
            .then(
                if (tokens.borderWidth > 0.dp) {
                    Modifier.border(tokens.borderWidth, tokens.border, shape)
                } else {
                    Modifier
                }
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(
                if (fullBleed) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
    ) {
        when (widgetId) {
            RiceWidgetId.PORTRAIT_REZE_DAISY -> PortraitRezeDaisyWidget(telemetry)
            RiceWidgetId.PORTRAIT_REZE_BUN -> PortraitRezeBunWidget(telemetry)
            RiceWidgetId.PORTRAIT_ELLEN_RED -> PortraitEllenRedWidget(telemetry)
            RiceWidgetId.MYTHIC_SATURN -> MythicSaturnWidget(telemetry)
            RiceWidgetId.MYTHIC_WAVES -> MythicWavesWidget(telemetry)
            RiceWidgetId.MYTHIC_KOI -> MythicKoiWidget(telemetry)
            RiceWidgetId.MYTHIC_TORII_MOON -> MythicToriiMoonWidget(telemetry)
            RiceWidgetId.MYTHIC_PHOENIX_ASH -> MythicPhoenixAshWidget(telemetry)
            RiceWidgetId.MYTHIC_DRAGON_COIL -> MythicDragonCoilWidget(telemetry)
            RiceWidgetId.MYTHIC_KATANA_SLASH -> MythicKatanaSlashWidget(telemetry)
            RiceWidgetId.MYTHIC_JELLYFISH -> MythicJellyfishWidget(telemetry)
            RiceWidgetId.MYTHIC_SWORD_SHRINE -> MythicSwordShrineWidget(telemetry)
            RiceWidgetId.LAKESIDE_ASCII -> LakesideAsciiWidget(telemetry, compactPreview = compactPreview)
            RiceWidgetId.LIVE_CODE -> LiveCodeStreamWidget(telemetry)
            RiceWidgetId.ARCH_FETCH -> ArchFetchWidget(telemetry)
            RiceWidgetId.POMODORO_RING -> PomodoroRingWidget(telemetry)
            RiceWidgetId.HEX_CLOCK -> HexClockWidget(telemetry)
        }
    }
}

@Composable
fun LiveCodeStreamWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val snippet = remember {
        """
        fun routeProxy(req: MessageReq): Flow<SseDelta> = flow {
          val provider = router.pickFreeTier(req.model)
          emit(provider.streamCompletions(req.messages))
        }
        """.trimIndent()
    }
    var charCount by remember { mutableIntStateOf(24) }
    var cursorVisible by remember { mutableStateOf(true) }

    LaunchedEffect(telemetry.isStreaming) {
        while (true) {
            delay(if (telemetry.isStreaming) 35L else 70L)
            charCount = if (charCount >= snippet.length) 12 else charCount + 1
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(450L)
            cursorVisible = !cursorVisible
        }
    }

    val visible = snippet.take(charCount)
    val lines = visible.lines().takeLast(3)

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "router.kt · live buffer",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.accent
            )
            Text(
                text = "${charCount}/${snippet.length} ch",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.textMuted
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEachIndexed { idx, line ->
                val isLast = idx == lines.lastIndex
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = tokens.textMuted)) { append("${idx + 1} │ ") }
                        withStyle(SpanStyle(color = tokens.textPrimary)) { append(line) }
                        if (isLast && cursorVisible) {
                            withStyle(SpanStyle(color = tokens.secondaryAccent)) { append("█") }
                        }
                    },
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
fun ArchFetchWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Canvas(modifier = Modifier.size(56.dp)) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.5f, h * 0.08f)
                lineTo(w * 0.90f, h * 0.90f)
                lineTo(w * 0.65f, h * 0.78f)
                lineTo(w * 0.50f, h * 0.45f)
                lineTo(w * 0.35f, h * 0.78f)
                lineTo(w * 0.10f, h * 0.90f)
                close()
            }
            drawPath(path, color = tokens.accent, style = Stroke(width = 2.5.dp.toPx()))
            drawCircle(color = tokens.secondaryAccent, radius = 3.dp.toPx(), center = Offset(w * 0.5f, h * 0.72f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "arch@phone-node",
                fontFamily = tokens.codeFont,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            Text(
                text = "host   ${telemetry.proxyState.localUrl}",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "route  ${telemetry.activeModel.substringAfter("/")}",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.secondaryAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "ping   ${telemetry.proxyState.lastLatencyMs?.let { "${it}ms" } ?: "ready"} · ${telemetry.providers.count { it.isEnabled }} providers",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.textMuted
            )
        }
    }
}
