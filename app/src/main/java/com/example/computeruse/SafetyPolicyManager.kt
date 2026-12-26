package com.example.computeruse

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.proxy.ProxyRuntimeManager
import com.example.proxy.ProxyStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PendingToolApproval(
    val id: String,
    val canonicalToolName: String,
    val category: String,
    val reason: String,
    val argsSummary: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class SafetyActionRecord(
    val id: String,
    val time: String,
    val toolName: String,
    val status: String,
    val summary: String,
    val isError: Boolean = false
)

data class SafetyDashboardState(
    val accessibilityEnabled: Boolean = false,
    val accessibilityBound: Boolean = false,
    val activeWindowPackage: String = "",
    val screenCaptureActive: Boolean = false,
    val notificationsGranted: Boolean = true,
    val proxyRunning: Boolean = false,
    val grantedSafFolders: List<GrantedSafRoot> = emptyList(),
    val runningProcesses: List<TerminalProcessInfo> = emptyList(),
    val pendingApproval: PendingToolApproval? = null,
    val requireConfirmationForConsequential: Boolean = true,
    val isTaskRunning: Boolean = false,
    val activeTaskId: String? = null,
    val activeTaskGoal: String = "",
    val activeTaskReasoning: String = "",
    val activeTaskCurrentAction: String = "",
    val emergencyStopTriggered: Boolean = false,
    val recentActions: List<SafetyActionRecord> = emptyList()
)

object SafetyPolicyManager {
    private val _state = MutableStateFlow(SafetyDashboardState())
    val state: StateFlow<SafetyDashboardState> = _state.asStateFlow()

    private val pendingDeferreds = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val activeTaskJobs = ConcurrentHashMap<String, Job>()
    private val timeFmt: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss", Locale.US)
    }

    @Volatile
    private var terminalEngineRef: TerminalExecutionEngine? = null

    fun attachTerminalEngine(engine: TerminalExecutionEngine) {
        terminalEngineRef = engine
    }

    suspend fun refreshDashboard(context: Context, safController: SafFileController? = null) {
        val acc = AccessibilityController.refreshSystemPermissionState(context)
        val screen = ScreenCaptureManager.state.value
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val safRoots = safController?.getGrantedRootsOnce() ?: _state.value.grantedSafFolders
        val proxyOn = ProxyRuntimeManager.state.value.status == ProxyStatus.RUNNING
        val procs = TerminalExecutionEngine.processesFlow.value

        _state.update {
            it.copy(
                accessibilityEnabled = acc.isEnabledInSettings,
                accessibilityBound = acc.isServiceBound,
                activeWindowPackage = acc.activePackage,
                screenCaptureActive = screen.isCaptureActive,
                notificationsGranted = notifOk,
                proxyRunning = proxyOn,
                grantedSafFolders = safRoots,
                runningProcesses = procs
            )
        }
    }

    fun setConfirmationPolicy(requireConfirmation: Boolean) {
        _state.update { it.copy(requireConfirmationForConsequential = requireConfirmation) }
    }

    fun registerTaskJob(taskId: String, goal: String, job: Job) {
        activeTaskJobs[taskId] = job
        _state.update {
            it.copy(
                isTaskRunning = true,
                activeTaskId = taskId,
                activeTaskGoal = goal,
                activeTaskReasoning = "Planning initial observation...",
                activeTaskCurrentAction = "Starting task",
                emergencyStopTriggered = false
            )
        }
    }

    fun updateTaskProgress(reasoningSummary: String, currentAction: String) {
        _state.update {
            it.copy(
                activeTaskReasoning = reasoningSummary.ifBlank { it.activeTaskReasoning },
                activeTaskCurrentAction = currentAction
            )
        }
    }

    fun clearTaskJob(taskId: String) {
        activeTaskJobs.remove(taskId)
        _state.update { cur ->
            if (cur.activeTaskId == taskId) {
                cur.copy(
                    isTaskRunning = false,
                    activeTaskCurrentAction = if (cur.emergencyStopTriggered) "Stopped by user" else "Idle"
                )
            } else {
                cur
            }
        }
    }

    fun resetEmergencyFlag() {
        _state.update { it.copy(emergencyStopTriggered = false) }
    }

    fun isStopRequested(): Boolean = _state.value.emergencyStopTriggered

    fun emergencyStop(context: Context): Int {
        _state.update {
            it.copy(
                emergencyStopTriggered = true,
                isTaskRunning = false,
                activeTaskCurrentAction = "STOPPED BY USER",
                pendingApproval = null
            )
        }
        pendingDeferreds.values.forEach { it.complete(false) }
        pendingDeferreds.clear()

        var canceled = 0
        activeTaskJobs.values.forEach { job ->
            if (job.isActive) {
                job.cancel()
                canceled++
            }
        }
        activeTaskJobs.clear()

        val stoppedProcs = terminalEngineRef?.stopAllProcesses() ?: 0
        recordAction("system.stop", "stopped", "Emergency STOP: canceled $canceled task(s), killed $stoppedProcs process(es).")
        return canceled + stoppedProcs
    }

    fun recordAction(toolName: String, status: String, summary: String, isError: Boolean = false) {
        val formattedTime = timeFmt.get()?.format(Date()) ?: SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = SafetyActionRecord(
            id = UUID.randomUUID().toString().take(8),
            time = formattedTime,
            toolName = toolName,
            status = status,
            summary = summary.take(160).replace('\n', ' '),
            isError = isError
        )
        _state.update { cur ->
            cur.copy(recentActions = (listOf(entry) + cur.recentActions).take(40))
        }
    }

    fun shouldPromptUser(spec: RegisteredToolSpec, args: JSONObject): String? {
        if (!_state.value.requireConfirmationForConsequential) return null
        return when (spec.canonicalName) {
            "terminal.execute" -> "Run shell command: ${args.optString("command").take(120)}"
            "files.delete" -> "Delete file: ${args.optString("path")}"
            "files.move" -> "Move '${args.optString("source_path")}' -> '${args.optString("dest_path")}'"
            "files.rename" -> "Rename '${args.optString("path")}' -> '${args.optString("new_name")}'"
            "device.compose_draft" -> "Open ${args.optString("channel", "share")} draft to '${args.optString("recipient").ifBlank { "chooser" }}'"
            else -> if (spec.requiresConfirmation) "Execute consequential action ${spec.canonicalName}" else null
        }
    }

    suspend fun requestUserApproval(
        spec: RegisteredToolSpec,
        reason: String,
        args: JSONObject,
        timeoutMs: Long = 90_000L
    ): Boolean {
        if (_state.value.emergencyStopTriggered) return false
        val approvalId = "apr_${UUID.randomUUID().toString().take(8)}"
        val deferred = CompletableDeferred<Boolean>()
        pendingDeferreds[approvalId] = deferred
        if (_state.value.emergencyStopTriggered) {
            pendingDeferreds.remove(approvalId)
            return false
        }

        val argsSummary = args.toString().take(240)
        _state.update {
            it.copy(
                pendingApproval = PendingToolApproval(
                    id = approvalId,
                    canonicalToolName = spec.canonicalName,
                    category = spec.category,
                    reason = reason,
                    argsSummary = argsSummary
                )
            )
        }
        recordAction(spec.canonicalName, "awaiting_approval", reason)

        val decision = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        } ?: false

        pendingDeferreds.remove(approvalId)
        _state.update { cur ->
            if (cur.pendingApproval?.id == approvalId) cur.copy(pendingApproval = null) else cur
        }
        recordAction(
            spec.canonicalName,
            if (decision) "approved" else "denied",
            if (decision) "User approved: $reason" else "Denied or timed out: $reason",
            isError = !decision
        )
        return decision
    }

    fun resolveApproval(approvalId: String, approved: Boolean): Boolean {
        val targetId = approvalId.ifBlank { _state.value.pendingApproval?.id.orEmpty() }
        val deferred = pendingDeferreds.remove(targetId)
        _state.update { cur ->
            if (cur.pendingApproval?.id == targetId) cur.copy(pendingApproval = null) else cur
        }
        return if (deferred != null) {
            deferred.complete(approved)
            true
        } else {
            false
        }
    }
}
