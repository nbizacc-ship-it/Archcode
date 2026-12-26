package com.example.agent.intelligence

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class GraphNodeKind(val wire: String, val displayLabel: String) {
    STRATEGY("STRATEGY", "Strategy"),
    PATTERN("PATTERN", "Pattern"),
    ERROR_CLASS("ERROR_CLASS", "Error Guard"),
    RECOVERY("RECOVERY", "Recovery"),
    DOMAIN("DOMAIN", "Domain"),
    SKILL("SKILL", "Skill");

    companion object {
        fun fromWire(raw: String): GraphNodeKind =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: PATTERN
    }
}

enum class GraphRelation(val wire: String) {
    SOLVES("SOLVES"),
    RECOVERS_FROM("RECOVERS_FROM"),
    CAUSES("CAUSES"),
    REQUIRES("REQUIRES"),
    DELEGATES_TO("DELEGATES_TO"),
    REINFORCES("REINFORCES");

    companion object {
        fun fromWire(raw: String): GraphRelation =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: REINFORCES
    }
}

@Entity(
    tableName = "graph_nodes",
    indices = [
        Index(value = ["kind"]),
        Index(value = ["domain"]),
        Index(value = ["confidence"])
    ]
)
data class GraphNodeEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val label: String,
    val detail: String,
    val domain: String,
    val confidence: Double = 0.72,
    val wins: Int = 1,
    val fails: Int = 0,
    val uses: Int = 1,
    val tier: Int = 1,
    val pinned: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastActivatedMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "graph_edges",
    foreignKeys = [
        ForeignKey(
            entity = GraphNodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["fromNodeId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GraphNodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["toNodeId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["fromNodeId"]),
        Index(value = ["toNodeId"]),
        Index(value = ["fromNodeId", "toNodeId", "relation"], unique = true)
    ]
)
data class GraphEdgeEntity(
    @PrimaryKey val id: String,
    val fromNodeId: String,
    val toNodeId: String,
    val relation: String,
    val weight: Double = 0.65,
    val evidenceCount: Int = 1,
    val lastUpdatedMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "trainer_drills",
    indices = [
        Index(value = ["tier"]),
        Index(value = ["category"]),
        Index(value = ["createdAtMs"])
    ]
)
data class TrainerDrillEntity(
    @PrimaryKey val id: String,
    val tier: Int,
    val category: String,
    val scenarioTitle: String,
    val scenarioPayloadJson: String,
    val expectedInvariantsJson: String,
    val agentTraceJson: String,
    val outcome: String, // PASS | RECOVERED | FAIL | SKIPPED
    val score: Int,      // 0..100
    val errorClass: String,
    val feedbackNote: String,
    val durationMs: Long,
    val graphUpdatesCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "growth_snapshots",
    indices = [Index(value = ["timestampMs"])]
)
data class GrowthSnapshotEntity(
    @PrimaryKey val id: String,
    val timestampMs: Long,
    val nodeCount: Int,
    val edgeCount: Int,
    val rollingPassRate: Double,
    val errorEliminationRate: Double,
    val avgDrillScore: Double,
    val currentTier: Int
)

@Entity(
    tableName = "sub_agent_runs",
    indices = [
        Index(value = ["parentTaskId"]),
        Index(value = ["createdAtMs"])
    ]
)
data class SubAgentRunEntity(
    @PrimaryKey val id: String,
    val parentTaskId: String,
    val role: String,
    val goal: String,
    val allowedToolsCsv: String,
    val status: String, // RUNNING | COMPLETED | FAILED | CANCELLED | TIMED_OUT
    val stepCount: Int = 0,
    val durationMs: Long = 0L,
    val resultSummary: String = "",
    val errorMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)
