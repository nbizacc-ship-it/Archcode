package com.example.opencode

object OpenCodePinnedRelease {
    const val UPSTREAM_REPO = "anomalyco/opencode"
    const val UPSTREAM_SOURCE_TAG = "v2.3.2"
    const val OPENCODE_VERSION = "2.3.2"
    const val PINNED_NPM_CLI_PACKAGE = "@opencode/cli@2.3.2"
    const val PINNED_SDK_PACKAGE = "@opencode/client"
    const val TERMUX_BIONIC_REPO = "Hope2333/opencode-termux"
    const val TERMUX_BIONIC_BATCH_TAG = "Push261128"
    const val PINNED_TERMUX_V2_VERSION = "2.3.2"
    const val TERMUX_PACKAGE_FILENAME = "opencode_2.3.2_aarch64.deb"
    const val TERMUX_PACKAGE_ARCH = "aarch64"
    const val TERMUX_PACKAGE_SHA256 = "0f90b68ae3492ea7f1318e34f9d29a516a90c8d6a60a95c321e32b4fd226cedf"
    const val DEFAULT_HOST = "127.0.0.1"
    const val DEFAULT_PORT = 4096
    const val DEFAULT_LOCAL_BASE_URL = "http://$DEFAULT_HOST:$DEFAULT_PORT"
    const val DEFAULT_SERVER_USERNAME = "opencode"
}

enum class RuntimeMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    LEGACY_ARCHCODE(
        id = "legacy_archcode",
        label = "Legacy ArchCode Engine",
        subtitle = "Active primary engine (ComputerUseEngine + Local Proxy)"
    ),
    OPENCODE_LOCAL(
        id = "opencode_local",
        label = "OpenCode Local (127.0.0.1:4096)",
        subtitle = "On-device OpenCode V2 server via Termux (unverified until phone tests pass)"
    ),
    OPENCODE_REMOTE(
        id = "opencode_remote",
        label = "OpenCode Remote (Optional)",
        subtitle = "User-configured external OpenCode V2 server URL"
    );

    companion object {
        fun fromId(id: String): RuntimeMode = entries.firstOrNull { it.id == id } ?: LEGACY_ARCHCODE
    }
}

enum class OpenCodeConnectionStatus(val label: String) {
    DISCONNECTED("Disconnected"),
    LAUNCHING_TERMUX("Launching Termux"),
    CONNECTING("Connecting"),
    HEALTHY("Healthy"),
    DEGRADED("Degraded"),
    STOPPED("Stopped"),
    ERROR("Error")
}

enum class OpenCodeApiFlavor(val label: String) {
    UNKNOWN("Unprobed"),
    V2_API_PREFIX("V2 (/api/*)"),
    V1_COMPAT_PREFIX("V1-Compat (/*)")
}

enum class OpenCodePermissionReply(val wireValue: String) {
    ONCE("once"),
    ALWAYS("always"),
    REJECT("reject")
}

data class OpenCodeHttpReceipt(
    val route: String,
    val httpStatus: Int,
    val sanitizedBody: String,
    val elapsedMs: Long = 0L
)

data class OpenCodeHealth(
    val healthy: Boolean = false,
    val version: String = "",
    val hostname: String = "",
    val endpointUsed: String = "",
    val receipt: OpenCodeHttpReceipt? = null
)

data class OpenCodeInterruptResult(
    val interrupted: Boolean,
    val wasIdle: Boolean,
    val httpStatus: Int,
    val routeUsed: String,
    val sanitizedBody: String
)

data class OpenCodeContractReport(
    val flavor: OpenCodeApiFlavor = OpenCodeApiFlavor.UNKNOWN,
    val reportedServerVersion: String = "unverified (not yet probed on device)",
    val openApiSpecVersion: String? = null,
    val dataWrappedResponses: Boolean = false,
    val supportsApiInfo: Boolean = false,
    val supportsGlobalHealth: Boolean = false,
    val supportsApiSession: Boolean = false,
    val supportsInterrupt: Boolean = false,
    val supportsExperimentalSessionLog: Boolean = false,
    val supportsApiPermission: Boolean = false,
    val supportsProviderDiscovery: Boolean = false,
    val supportsModelDiscovery: Boolean = false,
    val supportsAgentDiscovery: Boolean = false,
    val discoveredPaths: List<String> = emptyList(),
    val authReceipt: OpenCodeHttpReceipt? = null
)

data class OpenCodeSession(
    val id: String = "",
    val title: String = "",
    val directory: String = "",
    val parentID: String? = null
)

data class OpenCodeSessionLocation(
    val directory: String
)

data class OpenCodeCreateSessionRequest(
    val title: String? = null,
    val location: OpenCodeSessionLocation? = null
)

data class OpenCodeModelRef(
    val providerID: String,
    val modelID: String
)

data class OpenCodePromptPart(
    val type: String = "text",
    val text: String
)

data class OpenCodePromptRequest(
    val parts: List<OpenCodePromptPart>,
    val agent: String? = null,
    val model: OpenCodeModelRef? = null
)

data class OpenCodePermissionReplyRequest(
    val reply: String,
    val response: String = reply,
    val message: String? = null
)

data class OpenCodePermissionRequest(
    val requestId: String,
    val sessionId: String,
    val permission: String,
    val patterns: List<String> = emptyList(),
    val summary: String = ""
)

data class OpenCodeMessageSummary(
    val id: String,
    val role: String,
    val text: String,
    val toolCalls: List<String> = emptyList(),
    val completed: Boolean = true
)

data class OpenCodeSessionLogEntry(
    val seq: Long,
    val eventType: String,
    val sessionId: String? = null,
    val summary: String,
    val textDelta: String? = null,
    val toolName: String? = null,
    val toolStatus: String? = null,
    val permissionRequest: OpenCodePermissionRequest? = null,
    val errorMessage: String? = null,
    val rawSanitized: String = ""
)

data class OpenCodeSessionLogResult(
    val supported: Boolean,
    val routeUsed: String,
    val httpStatus: Int,
    val entries: List<OpenCodeSessionLogEntry> = emptyList(),
    val lastSeq: Long = 0L,
    val sanitizedBody: String = ""
)

data class OpenCodeProviderInfo(
    val id: String,
    val name: String,
    val pricingTier: String,
    val authRequired: Boolean,
    val freeTierEligible: Boolean,
    val toolCallSupported: Boolean,
    val available: Boolean,
    val modelIds: List<String> = emptyList()
)

data class OpenCodeModelInfo(
    val id: String,
    val providerId: String,
    val name: String,
    val contextWindow: Int = 0,
    val isZeroPrice: Boolean = false,
    val authRequired: Boolean = true,
    val freeTierEligible: Boolean = false,
    val toolCallSupported: Boolean = true,
    val available: Boolean = false
)

data class OpenCodeAgentInfo(
    val id: String,
    val name: String,
    val description: String = "",
    val mode: String = "primary"
)

data class OpenCodeEvent(
    val eventType: String,
    val eventId: String? = null,
    val seq: Long? = null,
    val sessionId: String? = null,
    val textDelta: String? = null,
    val toolName: String? = null,
    val toolStatus: String? = null,
    val isSessionIdle: Boolean = false,
    val permissionRequest: OpenCodePermissionRequest? = null,
    val errorMessage: String? = null,
    val rawData: String = ""
)

data class OpenCodeEventLogEntry(
    val timestamp: String,
    val eventType: String,
    val summary: String,
    val seq: Long? = null,
    val isError: Boolean = false
)

data class TermuxEnvironmentCheck(
    val termuxInstalled: Boolean = false,
    val runCommandPermissionDeclared: Boolean = true,
    val runCommandPermissionGranted: Boolean = false,
    val sharedWorkspacePath: String = "/storage/emulated/0/Documents/ArchCode",
    val workspaceNote: String = "App-private files are isolated by Android SELinux; use a shared folder (e.g. ~/storage/shared/Documents/ArchCode in Termux) and grant SAF access in ArchCode so both processes can read/write files."
)

data class DeviceChecklistItem(
    val id: String,
    val title: String,
    val verifiedOnDevice: Boolean = false,
    val evidence: String = "Not yet verified on Android device"
)

enum class DeviceVerificationStatus(val label: String) {
    NOT_RUN("NOT RUN"),
    RUNNING("RUNNING"),
    PASS("PASS"),
    FAIL("FAIL"),
    UNSUPPORTED("UNSUPPORTED")
}

data class DeviceVerificationTestResult(
    val id: String,
    val title: String,
    val description: String,
    val status: DeviceVerificationStatus = DeviceVerificationStatus.NOT_RUN,
    val runtimeVersion: String = "unverified",
    val apiRoute: String = "—",
    val httpStatus: Int? = null,
    val sanitizedResponse: String = "",
    val sessionId: String? = null,
    val relevantEvents: List<String> = emptyList(),
    val fileOperationResult: String? = null,
    val errorDetail: String? = null,
    val executedAt: String? = null,
    val durationMs: Long = 0L
)

data class OpenCodeProviderMigrationItem(
    val id: String,
    val name: String,
    val category: String,
    val authRequired: Boolean,
    val zeroKeyPreserved: Boolean,
    val openCodeConfigCompatible: Boolean,
    val mappedOpenCodeId: String,
    val baseUrl: String,
    val defaultModelId: String,
    val hasConfiguredSecretInArchCode: Boolean,
    val statusNote: String
)

data class OpenCodeRuntimeState(
    val runtimeMode: RuntimeMode = RuntimeMode.LEGACY_ARCHCODE,
    val status: OpenCodeConnectionStatus = OpenCodeConnectionStatus.DISCONNECTED,
    val baseUrl: String = OpenCodePinnedRelease.DEFAULT_LOCAL_BASE_URL,
    val serverVersion: String? = null,
    val contractReport: OpenCodeContractReport = OpenCodeContractReport(),
    val activeSessionId: String? = null,
    val isStreamingEvents: Boolean = false,
    val reconnectAttempt: Int = 0,
    val supportsExperimentalLog: Boolean? = null,
    val lastLogSequence: Long = 0L,
    val hasServerPassword: Boolean = false,
    val lastError: String? = null,
    val lastAssistantPreview: String = "",
    val pendingPermission: OpenCodePermissionRequest? = null,
    val discoveredProviders: List<OpenCodeProviderInfo> = emptyList(),
    val discoveredModels: List<OpenCodeModelInfo> = emptyList(),
    val discoveredAgents: List<OpenCodeAgentInfo> = emptyList(),
    val recentEvents: List<OpenCodeEventLogEntry> = emptyList(),
    val termuxCheck: TermuxEnvironmentCheck = TermuxEnvironmentCheck(),
    val sharedWorkspaceAccessible: Boolean? = null,
    val sharedWorkspaceDetail: String = "Not yet checked on device",
    val deviceTests: List<DeviceVerificationTestResult> = defaultDeviceTests(),
    val isRunningVerificationSuite: Boolean = false,
    val providerMigrationMatrix: List<OpenCodeProviderMigrationItem> = emptyList(),
    val sanitizedOpenCodeConfigJson: String = "",
    val workspaceSyncDetail: String? = null,
    val deviceChecklist: List<DeviceChecklistItem> = defaultDeviceChecklist()
) {
    companion object {
        fun defaultDeviceTests(): List<DeviceVerificationTestResult> = listOf(
            DeviceVerificationTestResult(
                id = "t1_runtime_auth",
                title = "T1. Runtime Identity & Auth (/doc + /api/info)",
                description = "Verify server reports pinned v2.3.2, OpenAPI /doc inspection, and Basic Auth enforcement."
            ),
            DeviceVerificationTestResult(
                id = "t2_workspace_session",
                title = "T2. Session Create & Shared Workspace Access",
                description = "Verify shared Documents/ArchCode directory is accessible and create a bound session."
            ),
            DeviceVerificationTestResult(
                id = "t3_prompt_lifecycle",
                title = "T3. Separate Admission, Completion & Retrieval",
                description = "Verify POST /api/session/{id}/prompt admission, completion wait, and GET /message separately."
            ),
            DeviceVerificationTestResult(
                id = "t4_e2e_file_tool",
                title = "T4. End-to-End Agent File Create & Readback",
                description = "Ask OpenCode agent tools to create and read a real nonce file inside shared workspace."
            ),
            DeviceVerificationTestResult(
                id = "t5_event_recovery",
                title = "T5. Durable Session Log & Sequence Resync",
                description = "Probe GET /api/experimental/session/{id}/log in v2.3.2 and verify sequence resync fallback."
            ),
            DeviceVerificationTestResult(
                id = "t6_interrupt_guard",
                title = "T6. V2 /interrupt (Idle + Active) & Cancel Guard",
                description = "Verify POST /api/session/{id}/interrupt idle response and block late post-cancel permissions."
            ),
            DeviceVerificationTestResult(
                id = "t7_restart_idempotency",
                title = "T7. Restart Reattach (No Duplicate Sessions/Tasks)",
                description = "Verify reconnect/reattach after restart creates 0 duplicate sessions or prompt retries."
            ),
            DeviceVerificationTestResult(
                id = "t8_providers_matrix",
                title = "T8. Zero-Key & Provider Preservation Matrix",
                description = "Verify Pollinations/Gemini zero-key and BYOK configs remain intact alongside /api/provider."
            )
        )

        fun defaultDeviceChecklist(): List<DeviceChecklistItem> = listOf(
            DeviceChecklistItem("server_version", "1. Runtime server version matches pinned ${OpenCodePinnedRelease.OPENCODE_VERSION}"),
            DeviceChecklistItem("server_health", "2. Server health verified via GET /api/info (or /global/health)"),
            DeviceChecklistItem("auth_connectivity", "3. Authenticated connectivity verified with OPENCODE_SERVER_PASSWORD"),
            DeviceChecklistItem("session_create", "4. Session created cleanly via POST /api/session"),
            DeviceChecklistItem("model_response", "5. Separate admission, completion & GET /message retrieval verified"),
            DeviceChecklistItem("workspace_file", "6. Real file created by OpenCode tools and read back from shared workspace"),
            DeviceChecklistItem("tool_event", "7. Real tool execution event observed in stream / session log"),
            DeviceChecklistItem("event_stream", "8. Sequence-based resync & GET /api/experimental/session/{id}/log checked"),
            DeviceChecklistItem("interrupt_turn", "9. POST /api/session/{id}/interrupt (idle + active) & cancel guard verified"),
            DeviceChecklistItem("restart_reconnect", "10. Server restart reattach verified with zero duplicate sessions/tasks")
        )
    }
}
