package com.example.proxy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ProxyStatus {
    STOPPED,
    SYNCING_REPO,
    RUNNING,
    ERROR
}

data class ProxyLogEntry(
    val id: Long,
    val time: String,
    val method: String,
    val path: String,
    val detail: String,
    val isError: Boolean = false
)

data class ProxyRuntimeState(
    val status: ProxyStatus = ProxyStatus.STOPPED,
    val port: Int = 8082,
    val localUrl: String = "http://127.0.0.1:8082",
    val altLocalUrl: String = "http://localhost:8082",
    val syncedProvidersCount: Int = 0,
    val syncedModelsCount: Int = 0,
    val repoSyncSummary: String = "Ready to load alishahryar1/free-claude-code",
    val requestCount: Int = 0,
    val lastLatencyMs: Long? = null,
    val errorMessage: String? = null,
    val logs: List<ProxyLogEntry> = emptyList(),
    val startedAtMs: Long? = null
)

object ProxyRuntimeManager {
    private val _state = MutableStateFlow(ProxyRuntimeState())
    val state: StateFlow<ProxyRuntimeState> = _state.asStateFlow()

    private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US) }

    fun isPortListening(port: Int, timeoutMs: Int = 200): Boolean {
        if (port !in 1..65535) return false
        return runCatching {
            java.net.Socket().use { socket ->
                socket.connect(
                    java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port),
                    timeoutMs.coerceIn(50, 2000)
                )
            }
            true
        }.getOrDefault(false)
    }

    fun setStatus(
        status: ProxyStatus,
        port: Int = _state.value.port,
        errorMessage: String? = null,
        summary: String? = null
    ) {
        _state.update { current ->
            current.copy(
                status = status,
                port = port,
                localUrl = "http://127.0.0.1:$port",
                altLocalUrl = "http://localhost:$port",
                errorMessage = errorMessage,
                repoSyncSummary = summary ?: current.repoSyncSummary,
                startedAtMs = if (status == ProxyStatus.RUNNING && current.startedAtMs == null) {
                    System.currentTimeMillis()
                } else if (status == ProxyStatus.STOPPED) {
                    null
                } else {
                    current.startedAtMs
                }
            )
        }
    }

    fun updateSyncedCounts(providersCount: Int, modelsCount: Int, summary: String) {
        _state.update {
            it.copy(
                syncedProvidersCount = providersCount,
                syncedModelsCount = modelsCount,
                repoSyncSummary = summary
            )
        }
    }

    fun recordLatency(latencyMs: Long) {
        _state.update { it.copy(lastLatencyMs = latencyMs) }
    }

    fun appendLog(method: String, path: String, detail: String, isError: Boolean = false, incrementRequests: Boolean = true) {
        val entry = ProxyLogEntry(
            id = System.nanoTime(),
            time = timeFormat.get()?.format(Date()).orEmpty(),
            method = method,
            path = path,
            detail = detail,
            isError = isError
        )
        _state.update { current ->
            current.copy(
                requestCount = if (incrementRequests) current.requestCount + 1 else current.requestCount,
                logs = (listOf(entry) + current.logs).take(60)
            )
        }
    }
}
