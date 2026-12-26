package com.example.ui.screens

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.intelligence.GraphEdgeEntity
import com.example.agent.intelligence.GraphNodeEntity
import com.example.agent.intelligence.GraphNodeKind
import com.example.agent.intelligence.GrowthSnapshotEntity
import com.example.agent.intelligence.PositionedGraphNode
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.ui.theme.LocalRiceTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot

@Composable
fun ReasoningGraphCanvas(
    nodes: List<GraphNodeEntity>,
    edges: List<GraphEdgeEntity>,
    selectedNodeId: String?,
    onSelectNode: (GraphNodeEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val violet = Color(0xFFCBA6F7)

    val positioned by produceState<List<PositionedGraphNode>>(
        initialValue = emptyList(),
        key1 = nodes,
        key2 = edges
    ) {
        value = withContext(Dispatchers.Default) {
            ReasoningGraphEngine.computeDeterministicLayout(nodes, edges)
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    fun colorForKind(kind: String): Color = when (GraphNodeKind.fromWire(kind)) {
        GraphNodeKind.DOMAIN -> tokens.statusAmber
        GraphNodeKind.STRATEGY -> tokens.accent
        GraphNodeKind.PATTERN -> tokens.statusGreen
        GraphNodeKind.ERROR_CLASS -> tokens.statusRed
        GraphNodeKind.RECOVERY -> violet
        GraphNodeKind.SKILL -> tokens.secondaryAccent
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(270.dp)
                .clip(shape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(tokens.surfaceAlt, tokens.background)
                    )
                )
                .border(1.dp, tokens.border, shape)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(0.65f, 2.6f)
                        panOffset = Offset(
                            x = (panOffset.x + pan.x).coerceIn(-360f, 360f),
                            y = (panOffset.y + pan.y).coerceIn(-300f, 300f)
                        )
                    }
                }
                .pointerInput(positioned, scale, panOffset) {
                    detectTapGestures { tap ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val center = Offset(w / 2f, h / 2f)
                        var hit: GraphNodeEntity? = null
                        var bestDist = 44f
                        positioned.forEach { p ->
                            val raw = Offset(p.x * w, p.y * h)
                            val transformed = center + (raw - center) * scale + panOffset
                            val d = hypot(tap.x - transformed.x, tap.y - transformed.y)
                            if (d < bestDist) {
                                bestDist = d
                                hit = p.node
                            }
                        }
                        hit?.let(onSelectNode)
                    }
                }
        ) {
            if (positioned.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Graph initializing — run a drill or task to expand nodes.",
                        fontFamily = tokens.uiFont,
                        fontSize = 12.sp,
                        color = tokens.textMuted
                    )
                }
            } else {
                val posMap = remember(positioned) { positioned.associateBy { it.node.id } }
                val labelColor = tokens.textPrimary.toArgb()
                val textPaint = remember(labelColor) {
                    Paint().apply {
                        isAntiAlias = true
                        textSize = 22f
                        color = labelColor
                        textAlign = Paint.Align.CENTER
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val center = Offset(w / 2f, h / 2f)

                    fun project(p: PositionedGraphNode): Offset {
                        val raw = Offset(p.x * w, p.y * h)
                        return center + (raw - center) * scale + panOffset
                    }

                    // Draw subtle concentric rings for orientation
                    drawCircle(
                        color = tokens.border.copy(alpha = 0.25f),
                        radius = minOf(w, h) * 0.20f * scale,
                        center = center + panOffset,
                        style = Stroke(width = 1f)
                    )
                    drawCircle(
                        color = tokens.border.copy(alpha = 0.18f),
                        radius = minOf(w, h) * 0.36f * scale,
                        center = center + panOffset,
                        style = Stroke(width = 1f)
                    )

                    // Edges scaled by weight
                    edges.forEach { edge ->
                        val from = posMap[edge.fromNodeId] ?: return@forEach
                        val to = posMap[edge.toNodeId] ?: return@forEach
                        val p1 = project(from)
                        val p2 = project(to)
                        val isHighlighted = selectedNodeId != null &&
                            (edge.fromNodeId == selectedNodeId || edge.toNodeId == selectedNodeId)
                        val edgeColor = when (edge.relation) {
                            "RECOVERS_FROM" -> violet
                            "SOLVES", "REINFORCES" -> tokens.statusGreen
                            "DELEGATES_TO" -> tokens.statusAmber
                            "CAUSES" -> tokens.statusRed
                            else -> tokens.accent
                        }.copy(alpha = if (isHighlighted) 0.9f else (0.20f + edge.weight.toFloat() * 0.42f).coerceAtMost(0.75f))
                        val strokeW = (if (isHighlighted) 4f else 1.5f + edge.weight.toFloat() * 3f) * scale.coerceAtMost(1.4f)
                        drawLine(edgeColor, p1, p2, strokeWidth = strokeW, cap = StrokeCap.Round)
                    }

                    // Nodes with soft halo for high-confidence / pinned hubs
                    positioned.forEach { p ->
                        val pt = project(p)
                        val nodeColor = colorForKind(p.node.kind)
                        val isSel = p.node.id == selectedNodeId
                        val baseR = (10f + (p.node.confidence.toFloat() * 9f) + if (p.node.kind == "DOMAIN") 5f else 0f) * scale.coerceIn(0.8f, 1.35f)
                        if (p.node.pinned || p.node.confidence >= 0.85 || isSel) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(nodeColor.copy(alpha = if (isSel) 0.55f else 0.28f), Color.Transparent),
                                    center = pt,
                                    radius = baseR * 2.1f
                                ),
                                radius = baseR * 2.1f,
                                center = pt
                            )
                        }
                        drawCircle(color = nodeColor, radius = baseR, center = pt)
                        drawCircle(
                            color = if (isSel) tokens.textPrimary else tokens.background,
                            radius = baseR,
                            center = pt,
                            style = Stroke(width = if (isSel) 3.5f else 1.8f)
                        )
                        val shortLabel = p.node.label.take(16)
                        textPaint.textSize = (19f * scale.coerceIn(0.85f, 1.25f))
                        drawContext.canvas.nativeCanvas.drawText(
                            shortLabel,
                            pt.x,
                            pt.y + baseR + 20f * scale.coerceIn(0.85f, 1.15f),
                            textPaint
                        )
                    }
                }
            }
        }

        // Compact legend row
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendDot("Domain", tokens.statusAmber)
            LegendDot("Strategy", tokens.accent)
            LegendDot("Pattern", tokens.statusGreen)
            LegendDot("Recovery", violet)
            LegendDot("Error", tokens.statusRed)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    val tokens = LocalRiceTokens.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text = label, fontFamily = tokens.codeFont, fontSize = 9.5.sp, color = tokens.textMuted)
    }
}

@Composable
fun GrowthTrendChart(
    snapshots: List<GrowthSnapshotEntity>,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    if (snapshots.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(shape)
                .background(tokens.surfaceAlt)
                .border(1.dp, tokens.border, shape)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Run 2+ Trainer drills to plot your pass-rate and graph growth curve.",
                fontFamily = tokens.uiFont,
                fontSize = 11.5.sp,
                color = tokens.textMuted
            )
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(shape)
                .background(tokens.surfaceAlt)
                .border(1.dp, tokens.border, shape)
                .padding(10.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val pts = snapshots.takeLast(24)
                val stepX = if (pts.size <= 1) w else w / (pts.size - 1).toFloat()
                val maxNodes = pts.maxOf { it.nodeCount }.coerceAtLeast(10).toFloat()

                // Horizontal reference guides
                drawLine(tokens.border.copy(alpha = 0.5f), Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)
                drawLine(tokens.border.copy(alpha = 0.35f), Offset(0f, h * 0.25f), Offset(w, h * 0.25f), strokeWidth = 1f)

                // Node growth path (normalized)
                val nodePath = Path()
                pts.forEachIndexed { idx, s ->
                    val x = idx * stepX
                    val y = h - ((s.nodeCount / maxNodes).coerceIn(0f, 1f) * (h - 10f)) - 5f
                    if (idx == 0) nodePath.moveTo(x, y) else nodePath.lineTo(x, y)
                }
                drawPath(nodePath, color = tokens.accent, style = Stroke(width = 3.5f, cap = StrokeCap.Round))

                // Rolling pass rate path (0..1)
                val passPath = Path()
                pts.forEachIndexed { idx, s ->
                    val x = idx * stepX
                    val y = h - (s.rollingPassRate.toFloat().coerceIn(0f, 1f) * (h - 10f)) - 5f
                    if (idx == 0) passPath.moveTo(x, y) else passPath.lineTo(x, y)
                    drawCircle(tokens.statusGreen, radius = 4f, center = Offset(x, y))
                }
                drawPath(passPath, color = tokens.statusGreen, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendDot("Pass Rate (%)", tokens.statusGreen)
            LegendDot("Graph Nodes", tokens.accent)
        }
    }
}
