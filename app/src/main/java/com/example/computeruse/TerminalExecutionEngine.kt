package com.example.computeruse

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TerminalProcessInfo(
    val processId: String,
    val command: String,
    val status: String, // running | completed | timed_out | stopped | failed
    val exitCode: Int?,
    val startedAtMs: Long,
    val finishedAtMs: Long?,
    val outputPreview: String
)

class TerminalExecutionEngine(private val context: Context) {
    private val appContext = context.applicationContext

    private val workDir: File
        get() = File(appContext.filesDir, "agent_workspace").apply { mkdirs() }

    private val runningProcesses = ConcurrentHashMap<String, ManagedProc>()

    private data class ManagedProc(
        val id: String,
        val command: String,
        val startedAtMs: Long,
        @Volatile var process: Process? = null,
        @Volatile var status: String = "running",
        @Volatile var exitCode: Int? = null,
        @Volatile var finishedAtMs: Long? = null,
        val stdout: StringBuilder = StringBuilder(),
        val stderr: StringBuilder = StringBuilder()
    ) {
        fun snapshot(): TerminalProcessInfo = TerminalProcessInfo(
            processId = id,
            command = command,
            status = status,
            exitCode = exitCode,
            startedAtMs = startedAtMs,
            finishedAtMs = finishedAtMs,
            outputPreview = (stdout.toString() + if (stderr.isNotEmpty()) "\n[stderr]\n$stderr" else "").take(800)
        )
    }

    fun probeCapabilities(): JSONObject {
        val pm = appContext.packageManager
        val termuxInstalled = runCatching {
            pm.getPackageInfo("com.termux", 0)
            true
        }.getOrDefault(false)

        val candidates = listOf("sh", "toybox", "ls", "cat", "grep", "find", "mkdir", "cp", "mv", "rm", "uname", "df", "ps", "getprop", "python3", "node", "git")
        val pathDirs = (System.getenv("PATH") ?: "/system/bin:/system/xbin").split(':')
        val availableBins = JSONArray()
        candidates.forEach { bin ->
            val found = pathDirs.any { dir -> File(dir, bin).canExecute() }
            if (found) availableBins.put(bin)
        }
        return JSONObject().apply {
            put("working_directory", workDir.absolutePath)
            put("shell", "/system/bin/sh")
            put("termux_installed", termuxInstalled)
            put("available_binaries", availableBins)
        }
    }

    suspend fun execute(command: String, timeoutSec: Int = 20): String = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        if (trimmed.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'command' is required.").toString(2)
        }
        val violation = checkSafetyBlocklist(trimmed)
        if (violation != null) {
            return@withContext JSONObject().apply {
                put("ok", false)
                put("error", "Command rejected by safety policy: $violation")
            }.toString(2)
        }

        val procId = "proc_${UUID.randomUUID().toString().take(8)}"
        val managed = ManagedProc(
            id = procId,
            command = trimmed,
            startedAtMs = System.currentTimeMillis()
        )
        runningProcesses[procId] = managed
        publishActiveProcesses()

        val clampedMs = (timeoutSec.coerceIn(2, 90) * 1000L)
        val completedWithinTimeout = withTimeoutOrNull(clampedMs) {
            val pb = ProcessBuilder("/system/bin/sh", "-c", trimmed).apply {
                directory(workDir)
                environment()["HOME"] = workDir.absolutePath
                environment()["PWD"] = workDir.absolutePath
            }
            val proc = pb.start()
            managed.process = proc

            val outThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { r ->
                        var line: String?
                        while (r.readLine().also { line = it } != null && managed.stdout.length < 16_000) {
                            managed.stdout.appendLine(line)
                        }
                    }
                }
            }.apply { start() }

            val errThread = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().use { r ->
                        var line: String?
                        while (r.readLine().also { line = it } != null && managed.stderr.length < 8_000) {
                            managed.stderr.appendLine(line)
                        }
                    }
                }
            }.apply { start() }

            val code = proc.waitFor()
            outThread.join(1000)
            errThread.join(1000)
            managed.exitCode = code
            managed.status = if (code == 0) "completed" else "failed"
            managed.finishedAtMs = System.currentTimeMillis()
            true
        }

        if (completedWithinTimeout == null) {
            runCatching { managed.process?.destroyForcibly() }
            managed.status = "timed_out"
            managed.finishedAtMs = System.currentTimeMillis()
        }
        publishActiveProcesses()

        JSONObject().apply {
            put("ok", managed.status == "completed")
            put("process_id", procId)
            put("status", managed.status)
            put("exit_code", managed.exitCode ?: -1)
            put("working_directory", workDir.absolutePath)
            put("stdout", managed.stdout.toString().trimEnd().take(8000))
            if (managed.stderr.isNotEmpty()) {
                put("stderr", managed.stderr.toString().trimEnd().take(4000))
            }
        }.toString(2)
    }

    fun getProcess(processId: String = ""): String {
        if (processId.isNotBlank()) {
            val p = runningProcesses[processId]
                ?: return JSONObject().put("ok", false).put("error", "Process '$processId' not found.").toString(2)
            return JSONObject().apply {
                put("ok", true)
                put("process_id", p.id)
                put("command", p.command)
                put("status", p.status)
                put("exit_code", p.exitCode)
                put("stdout", p.stdout.toString().take(4000))
                put("stderr", p.stderr.toString().take(2000))
            }.toString(2)
        }
        val arr = JSONArray()
        runningProcesses.values.sortedByDescending { it.startedAtMs }.take(20).forEach { p ->
            arr.put(JSONObject().apply {
                put("process_id", p.id)
                put("command", p.command)
                put("status", p.status)
                put("exit_code", p.exitCode)
            })
        }
        return JSONObject().apply {
            put("ok", true)
            put("environment", probeCapabilities())
            put("processes", arr)
        }.toString(2)
    }

    fun stopProcess(processId: String): String {
        if (processId.equals("all", ignoreCase = true)) {
            val count = stopAllProcesses()
            return JSONObject().put("ok", true).put("stopped_count", count).toString(2)
        }
        val p = runningProcesses[processId]
            ?: return JSONObject().put("ok", false).put("error", "Process '$processId' not found.").toString(2)
        runCatching { p.process?.destroyForcibly() }
        p.status = "stopped"
        p.finishedAtMs = System.currentTimeMillis()
        publishActiveProcesses()
        return JSONObject().put("ok", true).put("process_id", processId).put("status", "stopped").toString(2)
    }

    fun stopAllProcesses(): Int {
        var count = 0
        runningProcesses.values.forEach { p ->
            if (p.status == "running") {
                runCatching { p.process?.destroyForcibly() }
                p.status = "stopped"
                p.finishedAtMs = System.currentTimeMillis()
                count++
            }
        }
        publishActiveProcesses()
        return count
    }

    private fun publishActiveProcesses() {
        _processesFlow.value = runningProcesses.values
            .sortedByDescending { it.startedAtMs }
            .take(12)
            .map { it.snapshot() }
    }

    companion object {
        private val _processesFlow = MutableStateFlow<List<TerminalProcessInfo>>(emptyList())
        val processesFlow: StateFlow<List<TerminalProcessInfo>> = _processesFlow.asStateFlow()

        private val BLOCKED_PATTERNS = listOf(
            Regex("""\brm\s+-[a-z]*r[a-z]*f[a-z]*\s+/"""),
            Regex("""\brm\s+-[a-z]*f[a-z]*r[a-z]*\s+/"""),
            Regex("""(/system/(x)?bin/)?\bsu\b"""),
            Regex("""\bmkfs\b"""),
            Regex("""\bdd\s+.*of=/dev/"""),
            Regex(""">(\s*)/dev/block"""),
            Regex("""\breboot\b|\bshutdown\b"""),
            Regex("""\b(curl|wget)\b[^|]*\|\s*(sh|bash)\b"""),
            Regex("""\bpm\s+uninstall\b"""),
            Regex("""\bsetprop\b"""),
            Regex("""\bchmod\s+777\s+/"""),
            Regex(""":\(\)\s*\{""")
        )

        fun checkSafetyBlocklist(cmd: String): String? {
            // Strip simple shell quote/backslash obfuscation (e.g. r\m, r""m) before matching
            val normalized = cmd
                .replace("\\", "")
                .replace("\"", "")
                .replace("'", "")
                .lowercase()
            return BLOCKED_PATTERNS.firstOrNull { it.containsMatchIn(normalized) }?.let {
                "Blocked privileged or destructive shell pattern"
            }
        }
    }
}
