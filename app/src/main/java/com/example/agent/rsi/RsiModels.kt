package com.example.agent.rsi

enum class RsiRuleKind(val prefix: String, val heading: String) {
    HEURISTIC("H", "Verified Heuristics (Do This)"),
    ANTI_PATTERN("A", "Anti-Patterns & Guardrails (Avoid This)")
}

enum class RsiRuleSource(val wireValue: String) {
    AUTO("auto"),
    MANUAL("manual")
}

enum class RsiSnapshotSource(val label: String) {
    BOOTSTRAP("bootstrap"),
    REFLECTION("reflection"),
    MANUAL_EDIT("manual_edit"),
    RULE_UPDATE("rule_update"),
    ROLLBACK("rollback"),
    RESET("reset")
}

enum class RsiSyncTarget(val label: String) {
    SHARED_AND_SAF("Shared + SAF"),
    SHARED_FOLDER("Shared Folder"),
    SAF_MIRROR("SAF Mirror"),
    INTERNAL_FALLBACK("Internal Fallback")
}

data class RsiRule(
    val id: String,
    val kind: RsiRuleKind,
    val scope: String = "global",
    val text: String,
    val confidence: Double = 0.72,
    val wins: Int = 1,
    val fails: Int = 0,
    val uses: Int = 1,
    val pinned: Boolean = false,
    val lastUsedAtMs: Long = System.currentTimeMillis(),
    val source: RsiRuleSource = RsiRuleSource.AUTO
)

data class RsiDocument(
    val version: Int = 1,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val updatedIso: String = "",
    val tokenCap: Int = 600,
    val rules: List<RsiRule> = emptyList(),
    val recentNote: String = "Initialized starter playbook.",
    val tokenEstimate: Int = 0
)

sealed interface RsiDeltaOp {
    data class Add(
        val kind: RsiRuleKind,
        val scope: String,
        val rule: String,
        val outcomeSuccess: Boolean = true
    ) : RsiDeltaOp

    data class Reinforce(
        val id: String,
        val outcomeSuccess: Boolean
    ) : RsiDeltaOp

    data class Update(
        val id: String,
        val rule: String,
        val scope: String? = null
    ) : RsiDeltaOp

    data class Prune(
        val id: String,
        val reason: String = ""
    ) : RsiDeltaOp
}

data class RsiDeltaResult(
    val document: RsiDocument,
    val added: Int = 0,
    val reinforced: Int = 0,
    val updated: Int = 0,
    val pruned: Int = 0,
    val rejected: Int = 0,
    val autoPruned: Int = 0,
    val changed: Boolean = false,
    val summary: String = "No changes"
) {
    val compactDeltaBadge: String
        get() = buildList {
            if (added > 0) add("+$added")
            if (reinforced > 0) add("^$reinforced")
            if (updated > 0) add("~$updated")
            val totalRemoved = pruned + autoPruned
            if (totalRemoved > 0) add("-$totalRemoved")
        }.joinToString(" / ").ifBlank { "no delta" }
}

data class RsiSnapshot(
    val version: Int,
    val timestampMs: Long,
    val triggerTaskGoal: String,
    val deltaSummary: String,
    val markdownContent: String,
    val tokenEstimate: Int,
    val source: String = RsiSnapshotSource.REFLECTION.label
)

data class RsiExecutionTrace(
    val goal: String,
    val outcomeStatus: String,
    val toolsSummary: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val retries: Int = 0,
    val foregroundPackages: List<String> = emptyList(),
    val finalSummary: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

data class RsiState(
    val version: Int = 1,
    val markdownContent: String = "",
    val rules: List<RsiRule> = emptyList(),
    val tokenEstimate: Int = 0,
    val tokenCap: Int = 600,
    val syncTarget: RsiSyncTarget = RsiSyncTarget.INTERNAL_FALLBACK,
    val syncPathLabel: String = "Documents/ArchCode/RSI.md",
    val lastStatus: String = "Ready",
    val lastDeltaBadge: String = "",
    val isReflecting: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val snapshots: List<RsiSnapshot> = emptyList(),
    val hasLastTrace: Boolean = false,
    val lastError: String? = null
)
