package com.example.agent.subagent

enum class SubAgentRole(val wire: String, val displayName: String, val focusPrompt: String) {
    RESEARCHER(
        "researcher",
        "Researcher",
        "Gather accurate web, Wikipedia, and GitHub facts using read-only search/fetch tools. Return concise cited bullet findings."
    ),
    INSPECTOR(
        "inspector",
        "Screen Inspector",
        "Inspect current Android device info, screen lock state, installed apps, audio state, and UI hierarchy without performing any taps or typing."
    ),
    ANALYST(
        "analyst",
        "File Analyst",
        "List and read workspace files to analyze structure, code, JSON validity, or draft a plan without modifying or deleting any files."
    ),
    VERIFIER(
        "verifier",
        "Verifier",
        "Cross-check assumptions against read-only device state, files, or web docs to flag risks, missing steps, or errors before the main agent acts."
    );

    companion object {
        fun fromWire(raw: String): SubAgentRole =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) } ?: RESEARCHER
    }
}

data class SubAgentTaskSpec(
    val id: String,
    val role: SubAgentRole,
    val goal: String,
    val requestedTools: List<String> = emptyList()
)

data class SubAgentWorkerResult(
    val id: String,
    val role: String,
    val goal: String,
    val status: String, // COMPLETED | FAILED | CANCELLED | TIMED_OUT
    val stepCount: Int,
    val durationMs: Long,
    val summary: String,
    val toolsUsed: List<String> = emptyList(),
    val error: String = ""
)

data class ActiveWorkerState(
    val id: String,
    val role: String,
    val goal: String,
    val status: String,
    val step: Int,
    val startedAtMs: Long
)

object SubAgentPolicy {
    const val MAX_PARALLEL_WORKERS = 3
    const val MAX_NESTING_DEPTH = 1
    const val MAX_STEPS_PER_WORKER = 4
    const val WORKER_TIMEOUT_MS = 28_000L

    /**
     * Strict read-only / non-conflicting allowlist for parallel sub-agents.
     * UI taps, typing, shell commands, writes, deletes, app launches, and nested spawning
     * are exclusively reserved for the main orchestrator agent.
     */
    val SAFE_READ_TOOLS: Set<String> = setOf(
        "device.get_info",
        "device.get_screen_state",
        "device.get_audio_state",
        "device.list_apps",
        "ui.get_hierarchy",
        "ui.find_element",
        "files.list",
        "files.read",
        "web.search",
        "browser.get_page_content",
        "github.search_repos",
        "github.read_repo",
        "device.clipboard_read"
    )

    fun filterAllowedTools(requested: List<String>, role: SubAgentRole): List<String> {
        val roleDefaults = when (role) {
            SubAgentRole.RESEARCHER -> listOf("web.search", "browser.get_page_content", "github.search_repos")
            SubAgentRole.INSPECTOR -> listOf("device.get_info", "device.get_screen_state", "device.list_apps", "ui.get_hierarchy", "ui.find_element")
            SubAgentRole.ANALYST -> listOf("files.list", "files.read")
            SubAgentRole.VERIFIER -> listOf("device.get_screen_state", "ui.get_hierarchy", "files.list", "files.read", "web.search")
        }
        val base = if (requested.isEmpty()) roleDefaults else requested
        return base
            .map { it.trim().lowercase() }
            .filter { it in SAFE_READ_TOOLS }
            .distinct()
            .ifEmpty { roleDefaults.filter { it in SAFE_READ_TOOLS } }
    }

    fun isToolSafeForWorker(canonicalName: String): Boolean =
        canonicalName.trim().lowercase() in SAFE_READ_TOOLS
}
