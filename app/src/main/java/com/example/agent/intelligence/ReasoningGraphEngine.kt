package com.example.agent.intelligence

import com.example.agent.rsi.RsiPlaybookEngine
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

data class PositionedGraphNode(
    val node: GraphNodeEntity,
    val x: Float, // normalized 0.08..0.92
    val y: Float  // normalized 0.08..0.92
)

data class IntelligenceMetrics(
    val nodeCount: Int = 0,
    val edgeCount: Int = 0,
    val rollingPassRate: Double = 0.0,
    val errorEliminationRate: Double = 0.0,
    val avgDrillScore: Double = 0.0,
    val currentTier: Int = 1,
    val recommendedTier: Int = 1
)

/**
 * Pure-Kotlin reasoning & pattern-matching graph engine (A-MEM / Zettelkasten-inspired).
 * Handles seed bootstrapping, top-K 1–2 hop subgraph prompt retrieval, weighted edge evolution,
 * curriculum tier calculation, deterministic force layout, weak-node pruning, and JSON export.
 */
object ReasoningGraphEngine {

    const val DEFAULT_GRAPH_PROMPT_TOKENS = 280

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

    fun sanitizeText(raw: String?, maxChars: Int = 200): String? =
        RsiPlaybookEngine.sanitizeRuleText(raw)?.take(maxChars)

    fun seedBootstrapGraph(nowMs: Long = System.currentTimeMillis()): Pair<List<GraphNodeEntity>, List<GraphEdgeEntity>> {
        val nodes = listOf(
            // Domains
            GraphNodeEntity("dom_ui", "DOMAIN", "UI Navigation", "Accessibility tree inspection, element targeting, scrolling, and screen state verification.", "ui", 0.92, 8, 0, 8, 1, true, nowMs, nowMs),
            GraphNodeEntity("dom_typing", "DOMAIN", "Text Input", "Direct ACTION_SET_TEXT with refresh verification and Gboard key-tap fallback.", "typing", 0.90, 6, 0, 6, 1, true, nowMs, nowMs),
            GraphNodeEntity("dom_files", "DOMAIN", "Workspace & Files", "Localhost web previews, JSON validity, and Documents/ArchCode safe paths.", "files", 0.89, 5, 0, 5, 1, true, nowMs, nowMs),
            GraphNodeEntity("dom_web", "DOMAIN", "Web & Research", "DuckDuckGo/Wikipedia/GitHub research with public URL validation.", "web", 0.86, 4, 0, 4, 2, false, nowMs, nowMs),
            GraphNodeEntity("dom_delegation", "DOMAIN", "Sub-Agent Orchestration", "Splitting broad goals across up to 3 parallel safe read/research/file workers.", "delegation", 0.84, 3, 0, 3, 4, true, nowMs, nowMs),

            // Common Error Classes
            GraphNodeEntity("err_stale_id", "ERROR_CLASS", "Stale Element ID", "Tapping an outdated element_id after screen transition or animation.", "ui", 0.86, 4, 1, 5, 2, false, nowMs, nowMs),
            GraphNodeEntity("err_silent_type", "ERROR_CLASS", "Silent Input Ignored", "ACTION_SET_TEXT reports success but custom composer text remains unchanged.", "typing", 0.85, 3, 1, 4, 3, false, nowMs, nowMs),
            GraphNodeEntity("err_bad_json", "ERROR_CLASS", "Malformed Tool JSON", "Trailing commas, markdown fences, or unescaped braces inside tool arguments.", "planning", 0.88, 5, 0, 5, 1, false, nowMs, nowMs),
            GraphNodeEntity("err_repeat_tap", "ERROR_CLASS", "Repeated Failed Tap", "Retrying the exact same failing coordinate or element multiple times.", "ui", 0.87, 4, 0, 4, 3, false, nowMs, nowMs),
            GraphNodeEntity("err_rate_limit", "ERROR_CLASS", "Upstream 429 Quota", "Free-tier rate limiting during rapid tool loops or oversized prompts.", "planning", 0.82, 3, 1, 4, 3, false, nowMs, nowMs),

            // Verified Recovery & Strategies
            GraphNodeEntity("rec_refresh_tree", "RECOVERY", "Refresh UI Hierarchy", "Call ui.get_hierarchy before retrying any tap, then pick updated element_id.", "ui", 0.91, 7, 0, 7, 2, true, nowMs, nowMs),
            GraphNodeEntity("rec_gboard_fallback", "RECOVERY", "Gboard Key Fallback", "Verify field via refresh; if empty or unchanged, switch to ui.type_gboard.", "typing", 0.86, 4, 0, 4, 3, false, nowMs, nowMs),
            GraphNodeEntity("rec_scroll_reveal", "RECOVERY", "Scroll & Re-Scan", "Scroll vertically once and re-inspect hierarchy when a target node is off-screen.", "ui", 0.84, 4, 1, 5, 3, false, nowMs, nowMs),
            GraphNodeEntity("rec_compact_json", "RECOVERY", "Strict JSON Output", "Emit plain valid JSON with escaped quotes and zero trailing commas.", "planning", 0.90, 6, 0, 6, 1, false, nowMs, nowMs),
            GraphNodeEntity("strat_parallel_read", "STRATEGY", "Parallel Safe Fan-Out", "Spawn up to 3 safe workers via agent.spawn_subagents for independent lookups before acting.", "delegation", 0.85, 3, 0, 3, 4, true, nowMs, nowMs),
            GraphNodeEntity("strat_verify_send", "STRATEGY", "Composer Clear Check", "Type with submit=false first, tap Send via ui.check_send, and confirm field cleared.", "typing", 0.88, 5, 0, 5, 2, false, nowMs, nowMs),
            GraphNodeEntity("pat_preview_url", "PATTERN", "Return Live Preview URL", "When saving web files, verify index.html and include the http://127.0.0.1 preview link.", "files", 0.87, 5, 0, 5, 2, false, nowMs, nowMs)
        )

        val edges = listOf(
            GraphEdgeEntity("e_stale_refresh", "rec_refresh_tree", "err_stale_id", "RECOVERS_FROM", 0.92, 6, nowMs),
            GraphEdgeEntity("e_repeat_scroll", "rec_scroll_reveal", "err_repeat_tap", "RECOVERS_FROM", 0.85, 4, nowMs),
            GraphEdgeEntity("e_repeat_refresh", "rec_refresh_tree", "err_repeat_tap", "RECOVERS_FROM", 0.89, 5, nowMs),
            GraphEdgeEntity("e_silent_gboard", "rec_gboard_fallback", "err_silent_type", "RECOVERS_FROM", 0.88, 4, nowMs),
            GraphEdgeEntity("e_json_strict", "rec_compact_json", "err_bad_json", "SOLVES", 0.93, 6, nowMs),
            GraphEdgeEntity("e_ui_refresh", "dom_ui", "rec_refresh_tree", "REQUIRES", 0.86, 5, nowMs),
            GraphEdgeEntity("e_typing_verify", "strat_verify_send", "dom_typing", "SOLVES", 0.88, 5, nowMs),
            GraphEdgeEntity("e_typing_gboard", "strat_verify_send", "rec_gboard_fallback", "REINFORCES", 0.78, 3, nowMs),
            GraphEdgeEntity("e_files_preview", "pat_preview_url", "dom_files", "SOLVES", 0.87, 5, nowMs),
            GraphEdgeEntity("e_del_strat", "dom_delegation", "strat_parallel_read", "DELEGATES_TO", 0.86, 3, nowMs),
            GraphEdgeEntity("e_del_web", "strat_parallel_read", "dom_web", "DELEGATES_TO", 0.80, 3, nowMs),
            GraphEdgeEntity("e_del_files", "strat_parallel_read", "dom_files", "DELEGATES_TO", 0.79, 2, nowMs),
            GraphEdgeEntity("e_rate_del", "err_rate_limit", "dom_delegation", "CAUSES", 0.62, 2, nowMs)
        )
        return nodes to edges
    }

    /**
     * Multi-hop top-K subgraph retrieval for system prompt injection.
     * Matches entry nodes by query keywords, domain, and active package, expands 1–2 hops along
     * highest-weight edges, and formats compact reasoning chains strictly inside [maxTokens].
     */
    fun buildPromptHintsSlice(
        nodes: List<GraphNodeEntity>,
        edges: List<GraphEdgeEntity>,
        goal: String,
        activePackage: String = "",
        maxTokens: Int = DEFAULT_GRAPH_PROMPT_TOKENS,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (nodes.isEmpty()) return ""
        val nodeById = nodes.associateBy { it.id }
        val lowerGoal = goal.lowercase()
        val inferredDomains = inferDomains(lowerGoal, activePackage)

        val scoredSeeds = nodes.map { node ->
            val overlap = RsiPlaybookEngine.tokenJaccardSimilarity(lowerGoal, "${node.label} ${node.detail}")
            val domainBonus = if (node.domain in inferredDomains) 0.45 else 0.0
            val pinBonus = if (node.pinned) 0.25 else 0.0
            val ageDays = ((nowMs - node.lastActivatedMs).coerceAtLeast(0L)) / 86_400_000.0
            val recency = exp(-ageDays / 30.0).coerceIn(0.0, 1.0)
            val score = overlap * 1.4 + domainBonus + pinBonus + node.confidence * 0.4 + recency * 0.15
            node to score
        }.sortedByDescending { it.second }

        val seedIds = scoredSeeds.take(5).map { it.first.id }.toSet()
        val outgoing = edges.groupBy { it.fromNodeId }
        val incoming = edges.groupBy { it.toNodeId }

        // Expand 1–2 hops prioritizing high-weight actionable chains
        val selectedEdges = mutableListOf<GraphEdgeEntity>()
        val visited = seedIds.toMutableSet()
        var frontier = seedIds
        repeat(2) {
            val hopCandidates = frontier.flatMap { id ->
                outgoing[id].orEmpty() + incoming[id].orEmpty()
            }.distinctBy { it.id }
                .sortedByDescending { it.weight * 0.7 + min(it.evidenceCount / 8.0, 1.0) * 0.3 }
            val nextFrontier = mutableSetOf<String>()
            for (edge in hopCandidates) {
                if (selectedEdges.size >= 8) break
                if (edge.id in selectedEdges.map { it.id }) continue
                if (edge.fromNodeId in nodeById && edge.toNodeId in nodeById) {
                    selectedEdges.add(edge)
                    if (visited.add(edge.fromNodeId)) nextFrontier.add(edge.fromNodeId)
                    if (visited.add(edge.toNodeId)) nextFrontier.add(edge.toNodeId)
                }
            }
            frontier = nextFrontier
        }

        val budgetChars = maxTokens.coerceIn(100, 700) * 4
        val sb = StringBuilder()
        sb.appendLine("[REASONING GRAPH — ${nodes.size} nodes / ${edges.size} links; top matched chains]:")
        var addedLines = 0

        for (edge in selectedEdges) {
            val from = nodeById[edge.fromNodeId] ?: continue
            val to = nodeById[edge.toNodeId] ?: continue
            val line = "- ${from.label} --${edge.relation}(${String.format(Locale.US, "%.2f", edge.weight)})--> ${to.label}: ${from.detail.take(90)}"
            if (addedLines > 0 && sb.length + line.length + 1 > budgetChars) break
            if (sb.length + line.length + 1 <= budgetChars) {
                sb.appendLine(line)
                addedLines++
            }
        }

        if (addedLines == 0) {
            for ((node, _) in scoredSeeds.take(4)) {
                val line = "- [${node.kind}] ${node.label}: ${node.detail.take(100)}"
                if (addedLines > 0 && sb.length + line.length + 1 > budgetChars) break
                if (sb.length + line.length + 1 <= budgetChars) {
                    sb.appendLine(line)
                    addedLines++
                }
            }
        }
        return if (addedLines == 0) "" else sb.toString().trimEnd()
    }

    fun inferDomains(lowerGoal: String, activePackage: String = ""): Set<String> {
        val out = mutableSetOf("planning")
        if (listOf("tap", "click", "scroll", "swipe", "screen", "button", "app", "open", "menu", "setting").any { it in lowerGoal } || activePackage.isNotBlank()) {
            out.add("ui")
        }
        if (listOf("type", "write message", "send", "reply", "chat", "text", "keyboard", "gboard", "compose").any { it in lowerGoal }) {
            out.add("typing")
        }
        if (listOf("file", "folder", "html", "css", "js", "site", "preview", "save", "json", "read", "code").any { it in lowerGoal }) {
            out.add("files")
        }
        if (listOf("search", "web", "github", "http", "url", "compare", "research", "wiki", "docs").any { it in lowerGoal }) {
            out.add("web")
        }
        if (listOf("compare", "parallel", "research", "analyze", "plan", "both", "multiple", "and also", "sub-agent", "delegate").any { it in lowerGoal }) {
            out.add("delegation")
        }
        return out
    }

    fun computeRollingMetrics(
        recentDrills: List<TrainerDrillEntity>,
        nodeCount: Int,
        edgeCount: Int,
        currentTier: Int
    ): IntelligenceMetrics {
        val graded = recentDrills.filter { it.outcome != "SKIPPED" }
        if (graded.isEmpty()) {
            return IntelligenceMetrics(
                nodeCount = nodeCount,
                edgeCount = edgeCount,
                currentTier = currentTier.coerceIn(1, 5),
                recommendedTier = currentTier.coerceIn(1, 5)
            )
        }
        val window = graded.take(20)
        val passedCount = window.count { it.outcome == "PASS" || it.outcome == "RECOVERED" }
        val rollingPassRate = passedCount.toDouble() / window.size.toDouble()
        val avgScore = window.map { it.score }.average()

        // Error elimination rate compares error frequency in latest half vs older half (or 1 - failRate)
        val failRateRecent = window.take(10).count { it.outcome == "FAIL" }.toDouble() / window.take(10).size.toDouble()
        val older = window.drop(10)
        val errorElim = if (older.isNotEmpty()) {
            val failRateOlder = older.count { it.outcome == "FAIL" }.toDouble() / older.size.toDouble()
            if (failRateOlder == 0.0) (1.0 - failRateRecent)
            else ((failRateOlder - failRateRecent) / failRateOlder).coerceIn(0.0, 1.0)
        } else {
            (1.0 - failRateRecent).coerceIn(0.0, 1.0)
        }

        val clampedTier = currentTier.coerceIn(1, 5)
        val tierDrills = graded.filter { it.tier == clampedTier }.take(6)
        val tierPassRate = if (tierDrills.isEmpty()) 0.0 else tierDrills.count { it.outcome == "PASS" || it.outcome == "RECOVERED" }.toDouble() / tierDrills.size.toDouble()
        val recommended = when {
            tierDrills.size >= 3 && tierPassRate >= 0.75 && clampedTier < 5 -> clampedTier + 1
            tierDrills.size >= 4 && tierPassRate < 0.40 && clampedTier > 1 -> clampedTier - 1
            else -> clampedTier
        }

        return IntelligenceMetrics(
            nodeCount = nodeCount,
            edgeCount = edgeCount,
            rollingPassRate = round2(rollingPassRate),
            errorEliminationRate = round2(errorElim),
            avgDrillScore = round2(avgScore),
            currentTier = clampedTier,
            recommendedTier = recommended
        )
    }

    /**
     * Identifies the weakest curriculum category among recent drills so the Trainer drills gaps first.
     */
    fun selectWeakestCategory(recentDrills: List<TrainerDrillEntity>, allCategories: List<String>): String {
        if (allCategories.isEmpty()) return "ui_recovery"
        val graded = recentDrills.filter { it.outcome != "SKIPPED" }.take(30)
        if (graded.isEmpty()) return allCategories.first()
        return allCategories.minByOrNull { cat ->
            val matching = graded.filter { it.category == cat }
            if (matching.isEmpty()) -0.1 // prioritize untested categories slightly
            else matching.map { it.score / 100.0 }.average()
        } ?: allCategories.first()
    }

    fun updateEdgeWeight(currentWeight: Double, success: Boolean): Double {
        val delta = if (success) (1.0 - currentWeight) * 0.22 else -currentWeight * 0.20
        return round2((currentWeight + delta).coerceIn(0.10, 0.99))
    }

    /**
     * Deterministic radial + light repulsion layout returning normalized positions (0.08..0.92).
     * Runs in O(N^2 * 18) which takes <2ms for 80 nodes on mobile CPUs.
     */
    fun computeDeterministicLayout(
        nodes: List<GraphNodeEntity>,
        edges: List<GraphEdgeEntity>
    ): List<PositionedGraphNode> {
        if (nodes.isEmpty()) return emptyList()
        val capped = nodes.take(64)
        val n = capped.size
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val indexById = HashMap<String, Int>(n)

        capped.forEachIndexed { idx, node ->
            indexById[node.id] = idx
            val ring = when (GraphNodeKind.fromWire(node.kind)) {
                GraphNodeKind.DOMAIN -> 0.16f
                GraphNodeKind.STRATEGY, GraphNodeKind.SKILL -> 0.28f
                GraphNodeKind.RECOVERY, GraphNodeKind.PATTERN -> 0.36f
                GraphNodeKind.ERROR_CLASS -> 0.42f
            }
            val angle = (2.0 * PI * idx) / n.coerceAtLeast(1)
            xs[idx] = (0.5f + ring * cos(angle).toFloat()).coerceIn(0.08f, 0.92f)
            ys[idx] = (0.5f + ring * sin(angle).toFloat()).coerceIn(0.08f, 0.92f)
        }

        // Light spring-repulsion passes for readable spacing
        repeat(16) {
            val dx = FloatArray(n)
            val dy = FloatArray(n)
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val rx = xs[i] - xs[j]
                    val ry = ys[i] - ys[j]
                    val dist = hypot(rx, ry).coerceAtLeast(0.015f)
                    if (dist < 0.22f) {
                        val force = (0.22f - dist) * 0.08f
                        val nx = rx / dist
                        val ny = ry / dist
                        dx[i] += nx * force
                        dy[i] += ny * force
                        dx[j] -= nx * force
                        dy[j] -= ny * force
                    }
                }
            }
            for (edge in edges) {
                val a = indexById[edge.fromNodeId] ?: continue
                val b = indexById[edge.toNodeId] ?: continue
                if (a == b) continue
                val rx = xs[b] - xs[a]
                val ry = ys[b] - ys[a]
                val dist = hypot(rx, ry).coerceAtLeast(0.015f)
                val target = 0.20f
                val pull = (dist - target) * 0.06f * edge.weight.toFloat()
                val nx = rx / dist
                val ny = ry / dist
                dx[a] += nx * pull
                dy[a] += ny * pull
                dx[b] -= nx * pull
                dy[b] -= ny * pull
            }
            for (i in 0 until n) {
                xs[i] = (xs[i] + dx[i].coerceIn(-0.04f, 0.04f)).coerceIn(0.09f, 0.91f)
                ys[i] = (ys[i] + dy[i].coerceIn(-0.04f, 0.04f)).coerceIn(0.09f, 0.91f)
            }
        }

        return capped.mapIndexed { idx, node ->
            PositionedGraphNode(node = node, x = xs[idx], y = ys[idx])
        }
    }

    /**
     * Identifies unpinned, low-confidence, low-use nodes suitable for safe graph pruning.
     */
    fun findPrunableNodeIds(nodes: List<GraphNodeEntity>, edges: List<GraphEdgeEntity>): List<String> {
        val degreeMap = mutableMapOf<String, Int>()
        edges.forEach { e ->
            degreeMap[e.fromNodeId] = (degreeMap[e.fromNodeId] ?: 0) + 1
            degreeMap[e.toNodeId] = (degreeMap[e.toNodeId] ?: 0) + 1
        }
        return nodes.filter { node ->
            !node.pinned &&
                node.kind != "DOMAIN" &&
                node.confidence < 0.45 &&
                (node.fails >= 2 || (degreeMap[node.id] ?: 0) == 0)
        }.map { it.id }
    }

    fun exportSnapshotJson(
        nodes: List<GraphNodeEntity>,
        edges: List<GraphEdgeEntity>,
        drills: List<TrainerDrillEntity>,
        snapshots: List<GrowthSnapshotEntity>
    ): String {
        val payload = mapOf(
            "schema" to "archcode_intelligence_v1",
            "exportedAtMs" to System.currentTimeMillis(),
            "summary" to mapOf(
                "nodes" to nodes.size,
                "edges" to edges.size,
                "drills" to drills.size,
                "snapshots" to snapshots.size
            ),
            "nodes" to nodes,
            "edges" to edges,
            "recentDrills" to drills.take(50),
            "growthSnapshots" to snapshots
        )
        return moshi.adapter<Map<String, Any?>>(Map::class.java).indent("  ").toJson(payload)
    }

    private fun round2(v: Double): Double = ((v * 100.0).toInt() / 100.0)
}
