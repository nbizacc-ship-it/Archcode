package com.example.ui.widgets

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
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
import com.example.proxy.ProxyStatus
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

data class WidgetTelemetry(
    val proxyState: ProxyRuntimeState = ProxyRuntimeState(),
    val isStreaming: Boolean = false,
    val activeModel: String = "qwen3-coder:free",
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
    val isScenic = widgetId == RiceWidgetId.LAKESIDE_ASCII
    val isUltraAscii = widgetId.category == "Ultra ASCII"
    val isAsciiArt = isUltraAscii || widgetId.category == "ASCII" || widgetId.category == "Scenic" || widgetId == RiceWidgetId.CAT_NAP || widgetId == RiceWidgetId.NYAN_PULSE
    val heightDp = when {
        isUltraAscii && compactPreview -> 156.dp
        isUltraAscii -> 268.dp
        isScenic && compactPreview -> 146.dp
        isScenic -> 248.dp
        isAsciiArt && compactPreview -> 142.dp
        isAsciiArt -> 238.dp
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
                if (isAsciiArt) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
    ) {
        when (widgetId) {
            RiceWidgetId.CRAB_MASCOT -> CrabMascotWidget(telemetry)
            RiceWidgetId.LAKESIDE_ASCII -> LakesideAsciiWidget(telemetry, compactPreview = compactPreview)
            RiceWidgetId.DONUT_3D -> Donut3dWidget(telemetry)
            RiceWidgetId.ASCIIQUARIUM -> AsciiquariumWidget(telemetry)
            RiceWidgetId.COZY_FIREPLACE -> CozyFireplaceWidget(telemetry)
            RiceWidgetId.BONSAI_GROW -> BonsaiGrowWidget(telemetry)
            RiceWidgetId.NEON_PIPES -> NeonPipesWidget(telemetry)
            RiceWidgetId.CYBER_RAIN -> CyberRainWidget(telemetry)
            RiceWidgetId.STARFIELD_WARP -> StarfieldWarpWidget(telemetry)
            RiceWidgetId.SOLAR_ORBIT -> SolarOrbitWidget(telemetry)
            RiceWidgetId.COFFEE_STEAM -> CoffeeSteamWidget(telemetry)
            RiceWidgetId.CAT_NAP -> CatNapWidget(telemetry)
            RiceWidgetId.GALAXY_DNA -> GalaxyDnaWidget(telemetry)
            RiceWidgetId.RADAR_SWEEP -> RadarSweepWidget(telemetry)
            RiceWidgetId.ROCKET_LAUNCH -> RocketLaunchWidget(telemetry)
            RiceWidgetId.OCEAN_WAVES -> OceanWavesWidget(telemetry)
            RiceWidgetId.CAMPFIRE_NIGHT -> CampfireNightWidget(telemetry)
            RiceWidgetId.SNOW_GLOBE -> SnowGlobeWidget(telemetry)
            RiceWidgetId.LIGHTNING_STORM -> LightningStormWidget(telemetry)
            RiceWidgetId.VU_SPECTRUM -> VuSpectrumWidget(telemetry)
            RiceWidgetId.HEARTBEAT_ECG -> HeartbeatEcgWidget(telemetry)
            RiceWidgetId.DIGITAL_SAKURA -> DigitalSakuraWidget(telemetry)
            RiceWidgetId.BLACK_HOLE -> BlackHoleWidget(telemetry)
            RiceWidgetId.NYAN_PULSE -> NyanPulseWidget(telemetry)
            RiceWidgetId.LIVE_CODE -> LiveCodeStreamWidget(telemetry)
            RiceWidgetId.ARCH_FETCH -> ArchFetchWidget(telemetry)
            RiceWidgetId.MATRIX_RAIN -> MatrixRainWidget(telemetry)
            RiceWidgetId.SSE_PULSE -> SsePulseWidget(telemetry)
            RiceWidgetId.TOKEN_SPARKLINE -> TokenSparklineWidget(telemetry)
            RiceWidgetId.GIT_HEATMAP -> GitHeatmapWidget(telemetry)
            RiceWidgetId.CRT_OSCILLOSCOPE -> CrtOscilloscopeWidget(telemetry)
            RiceWidgetId.PROVIDER_MATRIX -> ProviderMatrixWidget(telemetry)
            RiceWidgetId.POMODORO_RING -> PomodoroRingWidget(telemetry)
            RiceWidgetId.HEX_CLOCK -> HexClockWidget(telemetry)
            RiceWidgetId.ASCII_BANNER -> AsciiBannerWidget(telemetry)
            RiceWidgetId.MANDELBROT_ZOOM -> MandelbrotZoomWidget(telemetry)
            RiceWidgetId.JULIA_NEBULA -> JuliaNebulaWidget(telemetry)
            RiceWidgetId.METABALL_PLASMA -> MetaballPlasmaWidget(telemetry)
            RiceWidgetId.CYBER_TUNNEL -> CyberTunnelWidget(telemetry)
            RiceWidgetId.VORONOI_CRYSTAL -> VoronoiCrystalWidget(telemetry)
            RiceWidgetId.LORENZ_ATTRACTOR -> LorenzAttractorWidget(telemetry)
            RiceWidgetId.LISSAJOUS_KNOT -> LissajousKnotWidget(telemetry)
            RiceWidgetId.RAYMARCH_SPHERE -> RaymarchSphereWidget(telemetry)
            RiceWidgetId.FIRE_INFERNO -> FireInfernoWidget(telemetry)
            RiceWidgetId.QUANTUM_WAVE -> QuantumWaveWidget(telemetry)
            RiceWidgetId.SUPERNOVA_BURST -> SupernovaBurstWidget(telemetry)
            RiceWidgetId.CYBER_CITY_SKYLINE -> CyberCitySkylineWidget(telemetry)
        }
    }
}

@Composable
fun CrabMascotWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val transition = rememberInfiniteTransition(label = "crab_anim")
    val walkPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (telemetry.isStreaming) 1800 else 4400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "crab_walk"
    )
    val clawPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (telemetry.isStreaming) 260 else 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "crab_claws"
    )
    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2800)
            blink = true
            delay(140)
            blink = false
        }
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(0.45f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = when {
                    telemetry.isStreaming -> "CLAWD // streaming"
                    telemetry.proxyState.status == ProxyStatus.RUNNING -> "CLAWD // listening"
                    else -> "CLAWD // standby"
                },
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = telemetry.activeModel.substringAfter("/"),
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (telemetry.isStreaming) "❯ typing code..." else "❯ ${telemetry.proxyState.localUrl}",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = if (telemetry.proxyState.status == ProxyStatus.RUNNING) tokens.statusGreen else tokens.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Canvas(modifier = Modifier.weight(0.55f).fillMaxSize()) {
            val floorY = size.height - 8.dp.toPx()
            drawLine(
                color = tokens.border,
                start = Offset(4.dp.toPx(), floorY),
                end = Offset(size.width - 4.dp.toPx(), floorY),
                strokeWidth = 1.5.dp.toPx()
            )

            val crabW = 46.dp.toPx()
            val crabH = 26.dp.toPx()
            val minX = 12.dp.toPx()
            val maxX = (size.width - crabW - 12.dp.toPx()).coerceAtLeast(minX)
            val cx = minX + (maxX - minX) * walkPhase
            val bob = sin(walkPhase * 12f * PI.toFloat()) * 2.dp.toPx()
            val cy = floorY - crabH - 4.dp.toPx() + bob

            val crabColor = tokens.secondaryAccent
            val darkEye = tokens.background
            val clawLift = clawPhase * 5.dp.toPx()

            // Left & right raised claws
            drawRoundRect(
                color = crabColor,
                topLeft = Offset(cx - 7.dp.toPx(), cy - 6.dp.toPx() - clawLift),
                size = Size(8.dp.toPx(), 11.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx())
            )
            drawRoundRect(
                color = crabColor,
                topLeft = Offset(cx + crabW - 1.dp.toPx(), cy - 6.dp.toPx() - (5.dp.toPx() - clawLift)),
                size = Size(8.dp.toPx(), 11.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx())
            )
            // Body shell
            drawRoundRect(
                color = crabColor,
                topLeft = Offset(cx, cy),
                size = Size(crabW, crabH),
                cornerRadius = CornerRadius(5.dp.toPx())
            )
            // Pixel legs
            val legOffset = (clawPhase - 0.5f) * 3.dp.toPx()
            for (i in 0..3) {
                val lx = cx + 6.dp.toPx() + i * 10.dp.toPx()
                val dy = if (i % 2 == 0) legOffset else -legOffset
                drawLine(
                    color = crabColor,
                    start = Offset(lx, cy + crabH),
                    end = Offset(lx + dy, floorY - 1.dp.toPx()),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            // Eyes
            val eyeH = if (blink) 1.5.dp.toPx() else 5.dp.toPx()
            val eyeY = cy + 8.dp.toPx() + (if (blink) 2.dp.toPx() else 0f)
            drawRect(darkEye, Offset(cx + 12.dp.toPx(), eyeY), Size(4.dp.toPx(), eyeH))
            drawRect(darkEye, Offset(cx + crabW - 16.dp.toPx(), eyeY), Size(4.dp.toPx(), eyeH))

            // Streaming code sparks
            if (telemetry.isStreaming || telemetry.proxyState.status == ProxyStatus.RUNNING) {
                for (s in 0..2) {
                    val phase = (walkPhase * 3f + s * 0.33f) % 1f
                    drawCircle(
                        color = tokens.accent.copy(alpha = 1f - phase),
                        radius = 2.dp.toPx(),
                        center = Offset(cx + crabW / 2f + (s - 1) * 12.dp.toPx(), cy - 10.dp.toPx() - phase * 14.dp.toPx())
                    )
                }
            }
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
                text = "arch@free-claude-code",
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

@Composable
fun MatrixRainWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(telemetry.isStreaming) {
        while (true) {
            delay(if (telemetry.isStreaming) 85L else 150L)
            tick++
        }
    }
    val glyphs = "01AF7C9E<>/{}λ❯"
    val cols = 16
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (c in 0 until cols) {
            val offset = (tick + c * 3) % 6
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                for (r in 0..3) {
                    val idx = abs(c * 7 + r * 5 + tick) % glyphs.length
                    val isHead = r == offset % 4
                    Text(
                        text = glyphs[idx].toString(),
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        color = if (isHead) tokens.secondaryAccent else tokens.accent.copy(alpha = 0.35f + r * 0.15f)
                    )
                }
            }
        }
    }
}

@Composable
fun SsePulseWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val transition = rememberInfiniteTransition(label = "sse_pulse")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (telemetry.isStreaming) 700 else 1800, easing = LinearEasing)
        ),
        label = "pulse_phase"
    )
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "SSE // /v1/messages",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.accent
            )
            Text(
                text = "${telemetry.proxyState.requestCount} reqs",
                fontFamily = tokens.codeFont,
                fontSize = 10.sp,
                color = tokens.statusGreen
            )
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(38.dp)) {
            val barCount = 24
            val step = size.width / barCount
            for (i in 0 until barCount) {
                val wave = abs(sin((phase * 2f * PI + i * 0.45f).toFloat()))
                val barH = (6.dp.toPx() + wave * (size.height - 8.dp.toPx())) *
                    (if (telemetry.isStreaming) 1f else 0.55f)
                drawRoundRect(
                    color = if (i % 4 == 0) tokens.secondaryAccent else tokens.accent,
                    topLeft = Offset(i * step + 2.dp.toPx(), size.height - barH),
                    size = Size((step - 4.dp.toPx()).coerceAtLeast(2f), barH),
                    cornerRadius = CornerRadius(2.dp.toPx())
                )
            }
        }
    }
}

@Composable
fun TokenSparklineWidget(telemetry: WidgetTelemetry) {
    val tokens = LocalRiceTokens.current
    val transition = rememberInfiniteTransition(label = "spark")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "spark_shift"
    )
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "TOKENS // ${telemetry.totalTokens}",
                fontFamily = tokens.codeFont,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = telemetry.proxyState.lastLatencyMs?.let { "${it} ms" } ?: "-- ms",
                fontFamily = tokens.codeFont,
                fontSize = 10.5.sp,
                color = tokens.secondaryAccent
            )
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(40.dp)) {
            val pts = 28
            val path = Path()
            for (i in 0..pts) {
                val x = (i / pts.toFloat()) * size.width
                val yNorm = 0.5f + 0.38f * sin(i * 0.45f + shift)
                val y = size.height * (1f - yNorm)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = tokens.accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}
