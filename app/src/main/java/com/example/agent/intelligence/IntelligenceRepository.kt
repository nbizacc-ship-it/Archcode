package com.example.agent.intelligence

import android.content.Context
import com.example.agent.rsi.RsiDeltaOp
import com.example.agent.rsi.RsiPlaybookEngine
import com.example.agent.rsi.RsiRepository
import com.example.agent.rsi.RsiRuleKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class TrainerRuntimeStatus(
    val isRunningDrill: Boolean = false,
    val lastMessage: String = "Trainer idle",
    val nextDrillAtMs: Long = 0L,
    val backoffActive: Boolean = false,
    val currentTier: Int = 1,
    val drillsToday: Int = 0
)

class IntelligenceRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = AgentIntelligenceDatabase.getInstance(appContext)
    private val dao = db.intelligenceDao()
    private val rsiRepo = RsiRepository.getInstance(appContext)
    private val initMutex = Mutex()
    private var bootstrapped = false

    val nodesFlow: Flow<List<GraphNodeEntity>> = dao.observeNodes()
    val edgesFlow: Flow<List<GraphEdgeEntity>> = dao.observeEdges()
    val drillsFlow: Flow<List<TrainerDrillEntity>> = dao.observeRecentDrills()
    val growthSnapshotsFlow: Flow<List<GrowthSnapshotEntity>> = dao.observeGrowthSnapshots()
    val subAgentRunsFlow: Flow<List<SubAgentRunEntity>> = dao.observeSubAgentRuns()

    private val _trainerStatus = MutableStateFlow(TrainerRuntimeStatus())
    val trainerStatus: StateFlow<TrainerRuntimeStatus> = _trainerStatus.asStateFlow()

    fun updateTrainerStatus(transform: (TrainerRuntimeStatus) -> TrainerRuntimeStatus) {
        _trainerStatus.update(transform)
    }

    suspend fun ensureBootstrapped() = initMutex.withLock {
        if (bootstrapped) return@withLock
        withContext(Dispatchers.IO) {
            if (dao.countNodes() == 0) {
                val (seedNodes, seedEdges) = ReasoningGraphEngine.seedBootstrapGraph()
                dao.upsertNodes(seedNodes)
                dao.upsertEdges(seedEdges)
                dao.insertGrowthSnapshot(
                    GrowthSnapshotEntity(
                        id = "gs_seed_${UUID.randomUUID().toString().take(6)}",
                        timestampMs = System.currentTimeMillis(),
                        nodeCount = seedNodes.size,
                        edgeCount = seedEdges.size,
                        rollingPassRate = 0.0,
                        errorEliminationRate = 0.0,
                        avgDrillScore = 0.0,
                        currentTier = 1
                    )
                )
            }
            val latest = dao.getLatestSnapshot()
            val sinceMidnight = System.currentTimeMillis() - 86_400_000L
            val drillsToday = dao.countDrillsSince(sinceMidnight)
            _trainerStatus.update {
                it.copy(
                    currentTier = (latest?.currentTier ?: 1).coerceIn(1, 5),
                    drillsToday = drillsToday
                )
            }
            bootstrapped = true
        }
    }

    suspend fun getPromptHintsSlice(
        goal: String,
        activePackage: String = "",
        maxTokens: Int = ReasoningGraphEngine.DEFAULT_GRAPH_PROMPT_TOKENS
    ): String = withContext(Dispatchers.IO) {
        ensureBootstrapped()
        val nodes = dao.getAllNodesOnce()
        val edges = dao.getAllEdgesOnce()
        ReasoningGraphEngine.buildPromptHintsSlice(
            nodes = nodes,
            edges = edges,
            goal = goal,
            activePackage = activePackage,
            maxTokens = maxTokens
        )
    }

    suspend fun getRecentDrillsOnce(limit: Int = 30): List<TrainerDrillEntity> =
        withContext(Dispatchers.IO) {
            ensureBootstrapped()
            dao.getRecentDrillsOnce(limit)
        }

    suspend fun getAllNodesOnce(): List<GraphNodeEntity> = withContext(Dispatchers.IO) {
        ensureBootstrapped()
        dao.getAllNodesOnce()
    }

    suspend fun getDrillsLast24hCount(): Int = withContext(Dispatchers.IO) {
        dao.countDrillsSince(System.currentTimeMillis() - 86_400_000L)
    }

    /**
     * Records a sandboxed trainer drill result, evolves nodes & weighted edges (A-MEM style),
     * records a growth snapshot, and optionally cross-promotes strong universal discoveries
     * into `RSI.md`.
     */
    suspend fun recordDrillAndEvolveGraph(
        drill: TrainerDrillEntity,
        learnedNodeKind: GraphNodeKind?,
        learnedLabel: String?,
        learnedDetail: String?,
        learnedDomain: String,
        relatedErrorNodeId: String?,
        rsiTokenCap: Int,
        promoteToRsi: Boolean = true
    ): Int = withContext(Dispatchers.IO) {
        ensureBootstrapped()
        val now = System.currentTimeMillis()
        val success = drill.outcome == "PASS" || drill.outcome == "RECOVERED"
        var graphUpdates = 0

        // 1. Update domain node stats
        val domainNodeId = "dom_${learnedDomain.lowercase().replace(Regex("[^a-z0-9]"), "")}"
        val existingDomain = dao.getNodeById(domainNodeId)
            ?: dao.getAllNodesOnce().firstOrNull { it.kind == "DOMAIN" && it.domain.equals(learnedDomain, ignoreCase = true) }
        if (existingDomain != null) {
            val nw = existingDomain.wins + if (success) 1 else 0
            val nf = existingDomain.fails + if (success) 0 else 1
            dao.upsertNode(
                existingDomain.copy(
                    wins = nw,
                    fails = nf,
                    uses = existingDomain.uses + 1,
                    confidence = RsiPlaybookEngine.computeConfidence(nw, nf),
                    lastActivatedMs = now
                )
            )
            graphUpdates++
        }

        // 2. Update or create error-class node when drill tested/hit an error
        val resolvedErrorId = if (!drill.errorClass.isBlank() && drill.errorClass != "none") {
            val errId = relatedErrorNodeId ?: "err_${drill.errorClass.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(24)}"
            val existingErr = dao.getNodeById(errId)
            if (existingErr != null) {
                val nw = existingErr.wins + if (success) 1 else 0
                val nf = existingErr.fails + if (success) 0 else 1
                dao.upsertNode(
                    existingErr.copy(
                        wins = nw,
                        fails = nf,
                        uses = existingErr.uses + 1,
                        confidence = RsiPlaybookEngine.computeConfidence(nw, nf),
                        lastActivatedMs = now
                    )
                )
                errId
            } else {
                val label = drill.errorClass.replace('_', ' ').replaceFirstChar { it.uppercase() }.take(40)
                val detail = ReasoningGraphEngine.sanitizeText(drill.feedbackNote) ?: "Observed during Tier ${drill.tier} drill."
                dao.upsertNode(
                    GraphNodeEntity(
                        id = errId,
                        kind = GraphNodeKind.ERROR_CLASS.wire,
                        label = label,
                        detail = detail,
                        domain = learnedDomain,
                        confidence = RsiPlaybookEngine.computeConfidence(if (success) 1 else 0, if (success) 0 else 1),
                        wins = if (success) 1 else 0,
                        fails = if (success) 0 else 1,
                        uses = 1,
                        tier = drill.tier,
                        createdAtMs = now,
                        lastActivatedMs = now
                    )
                )
                graphUpdates++
                errId
            }
        } else {
            relatedErrorNodeId
        }

        // 3. Upsert / deduplicate learned strategy, pattern, or recovery node
        val cleanLabel = learnedLabel?.let { ReasoningGraphEngine.sanitizeText(it, 48) }
        val cleanDetail = learnedDetail?.let { ReasoningGraphEngine.sanitizeText(it, 200) }
        var primaryLearnedNode: GraphNodeEntity? = null

        if (learnedNodeKind != null && !cleanLabel.isNullOrBlank() && !cleanDetail.isNullOrBlank()) {
            val allNodes = dao.getAllNodesOnce()
            val match = allNodes.firstOrNull { existing ->
                existing.kind == learnedNodeKind.wire &&
                    (existing.label.equals(cleanLabel, ignoreCase = true) ||
                        RsiPlaybookEngine.tokenJaccardSimilarity(existing.detail, cleanDetail) >= 0.62)
            }
            if (match != null) {
                val nw = match.wins + if (success) 1 else 0
                val nf = match.fails + if (success) 0 else 1
                val updated = match.copy(
                    wins = nw,
                    fails = nf,
                    uses = match.uses + 1,
                    confidence = RsiPlaybookEngine.computeConfidence(nw, nf),
                    lastActivatedMs = now
                )
                dao.upsertNode(updated)
                primaryLearnedNode = updated
                graphUpdates++
            } else {
                val newNode = GraphNodeEntity(
                    id = "${learnedNodeKind.wire.lowercase().take(3)}_${UUID.randomUUID().toString().take(8)}",
                    kind = learnedNodeKind.wire,
                    label = cleanLabel,
                    detail = cleanDetail,
                    domain = learnedDomain,
                    confidence = RsiPlaybookEngine.computeConfidence(if (success) 1 else 0, if (success) 0 else 1),
                    wins = if (success) 1 else 0,
                    fails = if (success) 0 else 1,
                    uses = 1,
                    tier = drill.tier,
                    createdAtMs = now,
                    lastActivatedMs = now
                )
                dao.upsertNode(newNode)
                primaryLearnedNode = newNode
                graphUpdates++
            }
        }

        // 4. Create or reinforce weighted A-MEM edges
        if (primaryLearnedNode != null) {
            if (existingDomain != null) {
                val rel = if (primaryLearnedNode.kind == "STRATEGY" && learnedDomain == "delegation") "DELEGATES_TO" else "SOLVES"
                upsertWeightedEdge(primaryLearnedNode.id, existingDomain.id, rel, success, now)
                graphUpdates++
            }
            if (!resolvedErrorId.isNullOrBlank() && resolvedErrorId != primaryLearnedNode.id) {
                val rel = if (primaryLearnedNode.kind == "RECOVERY") "RECOVERS_FROM" else "SOLVES"
                upsertWeightedEdge(primaryLearnedNode.id, resolvedErrorId, rel, success, now)
                graphUpdates++
            }
        }

        // 5. Persist drill record with graph update count
        dao.insertDrill(drill.copy(graphUpdatesCount = graphUpdates))

        // 6. Roll up growth metrics and recommend next curriculum tier
        val recentDrills = dao.getRecentDrillsOnce(40)
        val nodeCount = dao.countNodes()
        val edgeCount = dao.countEdges()
        val currentTier = _trainerStatus.value.currentTier
        val metrics = ReasoningGraphEngine.computeRollingMetrics(recentDrills, nodeCount, edgeCount, currentTier)
        dao.insertGrowthSnapshot(
            GrowthSnapshotEntity(
                id = "gs_${UUID.randomUUID().toString().take(8)}",
                timestampMs = now,
                nodeCount = nodeCount,
                edgeCount = edgeCount,
                rollingPassRate = metrics.rollingPassRate,
                errorEliminationRate = metrics.errorEliminationRate,
                avgDrillScore = metrics.avgDrillScore,
                currentTier = metrics.recommendedTier
            )
        )
        val todayCount = dao.countDrillsSince(now - 86_400_000L)
        _trainerStatus.update {
            it.copy(
                currentTier = metrics.recommendedTier,
                drillsToday = todayCount
            )
        }

        // 7. Cross-promote strong verified universal discoveries into RSI.md
        if (promoteToRsi && success && primaryLearnedNode != null &&
            primaryLearnedNode.confidence >= 0.80 && primaryLearnedNode.wins >= 2
        ) {
            val scope = when (learnedDomain.lowercase()) {
                "web" -> "web"
                "files" -> "files"
                "shell" -> "shell"
                else -> "global"
            }
            val kind = if (primaryLearnedNode.kind == "ERROR_CLASS") RsiRuleKind.ANTI_PATTERN else RsiRuleKind.HEURISTIC
            runCatching {
                rsiRepo.applyReflectionDeltas(
                    ops = listOf(RsiDeltaOp.Add(kind = kind, scope = scope, rule = primaryLearnedNode.detail, outcomeSuccess = true)),
                    triggerNote = "Promoted from Trainer drill (Tier ${drill.tier}, ${primaryLearnedNode.label})",
                    triggerTaskGoal = drill.scenarioTitle,
                    tokenCap = rsiTokenCap
                )
            }
        }
        graphUpdates
    }

    /**
     * Lightweight feedback hook from real user tasks into the reasoning graph.
     */
    suspend fun recordLiveTaskOutcome(
        goal: String,
        succeeded: Boolean,
        domains: Set<String>,
        hadErrors: Boolean,
        usedDelegation: Boolean
    ) = withContext(Dispatchers.IO) {
        ensureBootstrapped()
        val now = System.currentTimeMillis()
        val allNodes = dao.getAllNodesOnce()
        val targets = allNodes.filter { it.kind == "DOMAIN" && it.domain in domains }
        targets.forEach { dom ->
            val nw = dom.wins + if (succeeded) 1 else 0
            val nf = dom.fails + if (succeeded) 0 else 1
            dao.upsertNode(
                dom.copy(
                    wins = nw,
                    fails = nf,
                    uses = dom.uses + 1,
                    confidence = RsiPlaybookEngine.computeConfidence(nw, nf),
                    lastActivatedMs = now
                )
            )
        }
        if (usedDelegation) {
            allNodes.firstOrNull { it.id == "strat_parallel_read" }?.let { strat ->
                val nw = strat.wins + if (succeeded) 1 else 0
                val nf = strat.fails + if (succeeded) 0 else 1
                dao.upsertNode(
                    strat.copy(
                        wins = nw,
                        fails = nf,
                        uses = strat.uses + 1,
                        confidence = RsiPlaybookEngine.computeConfidence(nw, nf),
                        lastActivatedMs = now
                    )
                )
            }
        }
        if (hadErrors && succeeded) {
            allNodes.firstOrNull { it.id == "rec_refresh_tree" }?.let { rec ->
                if (allNodes.any { it.id == "err_repeat_tap" }) {
                    upsertWeightedEdge(rec.id, "err_repeat_tap", "RECOVERS_FROM", true, now)
                }
            }
        }
        // Keep growth chart responsive to real tasks when substantial nodes exist
        val labelHint = goal.take(60)
        if (labelHint.isNotBlank() && dao.countNodes() > 0 && dao.getLatestSnapshot() == null) {
            dao.insertGrowthSnapshot(
                GrowthSnapshotEntity(
                    id = "gs_${UUID.randomUUID().toString().take(8)}",
                    timestampMs = now,
                    nodeCount = dao.countNodes(),
                    edgeCount = dao.countEdges(),
                    rollingPassRate = if (succeeded) 1.0 else 0.0,
                    errorEliminationRate = if (succeeded && !hadErrors) 1.0 else 0.5,
                    avgDrillScore = if (succeeded) 90.0 else 40.0,
                    currentTier = _trainerStatus.value.currentTier
                )
            )
        }
    }

    suspend fun upsertSubAgentRun(run: SubAgentRunEntity) = withContext(Dispatchers.IO) {
        ensureBootstrapped()
        dao.upsertSubAgentRun(run)
    }

    suspend fun togglePinNode(nodeId: String) = withContext(Dispatchers.IO) {
        val node = dao.getNodeById(nodeId) ?: return@withContext
        dao.upsertNode(node.copy(pinned = !node.pinned))
    }

    suspend fun deleteNode(nodeId: String) = withContext(Dispatchers.IO) {
        dao.deleteEdgesForNode(nodeId)
        dao.deleteNodeById(nodeId)
    }

    suspend fun pruneWeakNodes(): Int = withContext(Dispatchers.IO) {
        val nodes = dao.getAllNodesOnce()
        val edges = dao.getAllEdgesOnce()
        val prunable = ReasoningGraphEngine.findPrunableNodeIds(nodes, edges)
        prunable.forEach { id ->
            dao.deleteEdgesForNode(id)
            dao.deleteNodeById(id)
        }
        prunable.size
    }

    suspend fun exportToSharedFolder(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensureBootstrapped()
            val json = ReasoningGraphEngine.exportSnapshotJson(
                nodes = dao.getAllNodesOnce(),
                edges = dao.getAllEdgesOnce(),
                drills = dao.getRecentDrillsOnce(80),
                snapshots = dao.getAllSnapshotsOnce()
            )
            val sharedDir = File(RsiRepository.SHARED_DIR_PATH)
            val target = if (runCatching { sharedDir.exists() || sharedDir.mkdirs() }.getOrDefault(false) && sharedDir.canWrite()) {
                File(sharedDir, "intelligence_graph.json")
            } else {
                File(File(appContext.filesDir, "intelligence").apply { mkdirs() }, "intelligence_graph.json")
            }
            target.writeText(json)
            target.absolutePath
        }
    }

    suspend fun resetIntelligenceDatabase() = withContext(Dispatchers.IO) {
        dao.clearEdges()
        dao.clearNodes()
        dao.clearDrills()
        dao.clearSnapshots()
        dao.clearSubAgentRuns()
        bootstrapped = false
        ensureBootstrapped()
    }

    private suspend fun upsertWeightedEdge(
        fromId: String,
        toId: String,
        relation: String,
        success: Boolean,
        nowMs: Long
    ) {
        val existing = dao.findEdge(fromId, toId, relation)
        if (existing != null) {
            dao.upsertEdge(
                existing.copy(
                    weight = ReasoningGraphEngine.updateEdgeWeight(existing.weight, success),
                    evidenceCount = existing.evidenceCount + 1,
                    lastUpdatedMs = nowMs
                )
            )
        } else {
            dao.upsertEdge(
                GraphEdgeEntity(
                    id = "e_${UUID.randomUUID().toString().take(8)}",
                    fromNodeId = fromId,
                    toNodeId = toId,
                    relation = relation,
                    weight = if (success) 0.72 else 0.35,
                    evidenceCount = 1,
                    lastUpdatedMs = nowMs
                )
            )
        }
    }

    companion object {
        @Volatile
        private var instance: IntelligenceRepository? = null

        fun getInstance(context: Context): IntelligenceRepository =
            instance ?: synchronized(this) {
                instance ?: IntelligenceRepository(context.applicationContext).also { instance = it }
            }
    }
}
