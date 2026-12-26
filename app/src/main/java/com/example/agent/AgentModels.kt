package com.example.agent

data class AgentSkill(
    val id: String,
    val name: String,
    val source: String,
    val description: String,
    val instructions: String,
    val isEnabled: Boolean = true
)

data class McpServerConfig(
    val id: String,
    val name: String,
    val sourceRepo: String,
    val url: String,
    val authHeader: String = "",
    val description: String,
    val isBuiltIn: Boolean = false,
    val isEnabled: Boolean = true,
    val discoveredTools: List<String> = emptyList(),
    val lastStatus: String = "Ready"
)

data class AgentToolSpec(
    val name: String,
    val category: String,
    val description: String,
    val schemaHint: String
)

data class AgentWorkspaceFile(
    val path: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val previewUrl: String
)

data class AgentToolLog(
    val id: String,
    val time: String,
    val toolName: String,
    val summary: String,
    val isError: Boolean = false
)

data class AgentToolCall(
    val name: String,
    val argsJson: String,
    val callId: String = ""
)

data class AgentConfig(
    val agentModeEnabled: Boolean = true,
    val allowPhoneTools: Boolean = true,
    val allowWebTools: Boolean = true,
    val allowComputerUse: Boolean = true,
    val requireApprovalForConsequential: Boolean = true,
    val maxToolSteps: Int = 8,
    val systemInstructions: String = AgentSkillsCatalog.DEFAULT_SYSTEM_INSTRUCTIONS,
    val skills: List<AgentSkill> = AgentSkillsCatalog.defaultSkills(),
    val mcpServers: List<McpServerConfig> = AgentSkillsCatalog.defaultMcpServers(),
    val rsiEnabled: Boolean = true,
    val rsiTokenCap: Int = 600,
    val rsiAutoReflect: Boolean = true,
    val rsiShowStatusBadges: Boolean = true,
    val subAgentsEnabled: Boolean = true,
    val trainerEnabled: Boolean = true,
    val trainerIntervalMinutes: Int = 10,
    val trainerMaxDailyDrills: Int = 48,
    val graphInjectionEnabled: Boolean = true
)
