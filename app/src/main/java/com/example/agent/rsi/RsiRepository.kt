package com.example.agent.rsi

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.computeruse.SafFileController
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val Context.rsiDataStore: DataStore<Preferences> by preferencesDataStore(name = "archcode_rsi")

/**
 * Dual-persistence repository for `RSI.md`:
 * - Primary: `/storage/emulated/0/Documents/ArchCode/RSI.md` (direct POSIX write when permitted)
 * - Mirror:  Android 11+ SAF root granted for Documents/ArchCode (via [SafFileController])
 * - Fallback: App-private `filesDir/rsi/RSI.md` (always succeeds)
 * - Snapshots: Last 20 versions stored locally in DataStore (excluded from cloud backup)
 */
class RsiRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val safController = SafFileController(appContext)
    private val mutex = Mutex()
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val snapshotListType = Types.newParameterizedType(List::class.java, RsiSnapshot::class.java)
    private val snapshotAdapter = moshi.adapter<List<RsiSnapshot>>(snapshotListType)
    private val traceAdapter = moshi.adapter(RsiExecutionTrace::class.java)

    private val sharedFile = File(SHARED_DIR_PATH, RSI_FILE_NAME)
    private val internalFallbackFile = File(File(appContext.filesDir, "rsi"), RSI_FILE_NAME)

    private val _state = MutableStateFlow(RsiState())
    val state: StateFlow<RsiState> = _state.asStateFlow()

    @Volatile
    private var cachedDocument: RsiDocument? = null

    @Volatile
    private var cachedSnapshots: List<RsiSnapshot> = emptyList()

    @Volatile
    private var lastTrace: RsiExecutionTrace? = null

    suspend fun ensureInitialized(tokenCap: Int = RsiPlaybookEngine.DEFAULT_TOKEN_CAP): RsiState =
        mutex.withLock {
            loadOrBootstrapLocked(tokenCap)
        }

    suspend fun refreshFromDisk(tokenCap: Int = RsiPlaybookEngine.DEFAULT_TOKEN_CAP): RsiState =
        mutex.withLock {
            loadOrBootstrapLocked(tokenCap)
        }

    suspend fun getPromptSlice(
        goal: String,
        activePackage: String = "",
        maxTokens: Int = RsiPlaybookEngine.DEFAULT_TOKEN_CAP
    ): String = mutex.withLock {
        val doc = loadDocumentLocked(maxTokens)
        RsiPlaybookEngine.buildPromptSlice(
            doc = doc,
            goal = goal,
            activePackage = activePackage,
            maxTokens = maxTokens
        )
    }

    suspend fun recordLastTrace(trace: RsiExecutionTrace) = withContext(Dispatchers.IO) {
        lastTrace = trace
        runCatching {
            appContext.rsiDataStore.edit { prefs ->
                prefs[KEY_LAST_TRACE] = traceAdapter.toJson(trace)
            }
        }
        _state.update { it.copy(hasLastTrace = true) }
    }

    suspend fun getLastTrace(): RsiExecutionTrace? = withContext(Dispatchers.IO) {
        lastTrace?.let { return@withContext it }
        val raw = runCatching { appContext.rsiDataStore.data.first()[KEY_LAST_TRACE] }.getOrNull()
        val parsed = if (raw.isNullOrBlank()) null else runCatching { traceAdapter.fromJson(raw) }.getOrNull()
        lastTrace = parsed
        parsed
    }

    fun setReflecting(reflecting: Boolean, statusMessage: String? = null) {
        _state.update { cur ->
            cur.copy(
                isReflecting = reflecting,
                lastStatus = statusMessage ?: if (reflecting) "Reflecting on last task..." else cur.lastStatus,
                lastError = if (reflecting) null else cur.lastError
            )
        }
    }

    fun setReflectionNote(status: String, error: String? = null) {
        _state.update { it.copy(lastStatus = status, lastError = error, isReflecting = false) }
    }

    suspend fun getDocumentSnapshot(tokenCap: Int = RsiPlaybookEngine.DEFAULT_TOKEN_CAP): RsiDocument =
        mutex.withLock { loadDocumentLocked(tokenCap) }

    suspend fun applyReflectionDeltas(
        ops: List<RsiDeltaOp>,
        triggerNote: String,
        triggerTaskGoal: String,
        tokenCap: Int
    ): RsiDeltaResult = mutex.withLock {
        val current = loadDocumentLocked(tokenCap)
        val result = RsiPlaybookEngine.applyDeltas(
            current = current,
            ops = ops,
            triggerNote = triggerNote,
            tokenCap = tokenCap
        )
        if (result.changed) {
            commitDocumentLocked(
                doc = result.document,
                source = RsiSnapshotSource.REFLECTION,
                triggerTaskGoal = triggerTaskGoal.take(120),
                deltaSummary = result.compactDeltaBadge,
                statusMessage = "RSI v${result.document.version} · ${result.compactDeltaBadge}"
            )
        } else {
            _state.update {
                it.copy(
                    lastStatus = result.summary,
                    lastDeltaBadge = "",
                    isReflecting = false,
                    lastError = null
                )
            }
        }
        result
    }

    suspend fun saveManualMarkdown(rawMarkdown: String, tokenCap: Int): Result<RsiState> =
        mutex.withLock {
            runCatching {
                val (sanitized, removedUnsafe) = RsiPlaybookEngine.sanitizeRawMarkdown(rawMarkdown)
                if (sanitized.isBlank()) {
                    error("RSI.md cannot be empty.")
                }
                val current = loadDocumentLocked(tokenCap)
                val parsed = RsiPlaybookEngine.parseMarkdown(
                    markdown = sanitized,
                    fallbackVersion = current.version + 1,
                    defaultTokenCap = tokenCap
                )
                val now = System.currentTimeMillis()
                val nextDoc = parsed.copy(
                    version = current.version + 1,
                    updatedAtMs = now,
                    updatedIso = RsiPlaybookEngine.formatIso(now),
                    tokenCap = tokenCap.coerceIn(200, 1600),
                    recentNote = if (removedUnsafe > 0) {
                        "Manual edit saved ($removedUnsafe unsafe line(s) removed by sanitizer)."
                    } else {
                        "Manual edit saved via editor."
                    }
                )
                val deltaNote = if (removedUnsafe > 0) "manual (-$removedUnsafe unsafe)" else "manual edit"
                commitDocumentLocked(
                    doc = nextDoc,
                    source = RsiSnapshotSource.MANUAL_EDIT,
                    triggerTaskGoal = "Manual RSI.md edit",
                    deltaSummary = deltaNote,
                    statusMessage = "Saved RSI v${nextDoc.version}"
                )
            }
        }

    suspend fun toggleRulePin(ruleId: String, tokenCap: Int): RsiState = mutex.withLock {
        val current = loadDocumentLocked(tokenCap)
        val target = current.rules.firstOrNull { it.id.equals(ruleId, ignoreCase = true) }
            ?: return@withLock _state.value
        val nextPinned = !target.pinned
        val now = System.currentTimeMillis()
        val updatedRules = current.rules.map {
            if (it.id.equals(ruleId, ignoreCase = true)) it.copy(pinned = nextPinned) else it
        }
        val nextDoc = current.copy(
            version = current.version + 1,
            updatedAtMs = now,
            updatedIso = RsiPlaybookEngine.formatIso(now),
            rules = updatedRules,
            recentNote = "${if (nextPinned) "Pinned" else "Unpinned"} [${target.id}]."
        )
        commitDocumentLocked(
            doc = nextDoc,
            source = RsiSnapshotSource.RULE_UPDATE,
            triggerTaskGoal = "${if (nextPinned) "Pin" else "Unpin"} ${target.id}",
            deltaSummary = if (nextPinned) "pin ${target.id}" else "unpin ${target.id}",
            statusMessage = "${if (nextPinned) "Pinned" else "Unpinned"} ${target.id}"
        )
    }

    suspend fun deleteRule(ruleId: String, tokenCap: Int): RsiState = mutex.withLock {
        val current = loadDocumentLocked(tokenCap)
        val remaining = current.rules.filterNot { it.id.equals(ruleId, ignoreCase = true) }
        if (remaining.size == current.rules.size) return@withLock _state.value
        val now = System.currentTimeMillis()
        val nextDoc = current.copy(
            version = current.version + 1,
            updatedAtMs = now,
            updatedIso = RsiPlaybookEngine.formatIso(now),
            rules = remaining,
            recentNote = "Deleted rule [$ruleId]."
        )
        commitDocumentLocked(
            doc = nextDoc,
            source = RsiSnapshotSource.RULE_UPDATE,
            triggerTaskGoal = "Delete $ruleId",
            deltaSummary = "-1 ($ruleId)",
            statusMessage = "Deleted $ruleId"
        )
    }

    suspend fun restoreSnapshot(snapshotVersion: Int, tokenCap: Int): Result<RsiState> =
        mutex.withLock {
            runCatching {
                loadSnapshotsLocked()
                val targetSnap = cachedSnapshots.firstOrNull { it.version == snapshotVersion }
                    ?: error("Snapshot v$snapshotVersion not found.")
                val current = loadDocumentLocked(tokenCap)
                val now = System.currentTimeMillis()
                val parsed = RsiPlaybookEngine.parseMarkdown(
                    markdown = targetSnap.markdownContent,
                    fallbackVersion = current.version + 1,
                    defaultTokenCap = tokenCap,
                    nowMs = now
                )
                val nextDoc = parsed.copy(
                    version = current.version + 1,
                    updatedAtMs = now,
                    updatedIso = RsiPlaybookEngine.formatIso(now),
                    tokenCap = tokenCap.coerceIn(200, 1600),
                    recentNote = "Rolled back to snapshot v$snapshotVersion."
                )
                commitDocumentLocked(
                    doc = nextDoc,
                    source = RsiSnapshotSource.ROLLBACK,
                    triggerTaskGoal = "Rollback to v$snapshotVersion",
                    deltaSummary = "rollback -> v$snapshotVersion",
                    statusMessage = "Restored v$snapshotVersion as v${nextDoc.version}"
                )
            }
        }

    suspend fun resetToStarter(tokenCap: Int): RsiState = mutex.withLock {
        val current = loadDocumentLocked(tokenCap)
        val now = System.currentTimeMillis()
        val starter = RsiPlaybookEngine.starterDocument(tokenCap = tokenCap, nowMs = now).copy(
            version = current.version + 1,
            recentNote = "Reset to starter playbook (prior versions kept in history)."
        )
        commitDocumentLocked(
            doc = starter,
            source = RsiSnapshotSource.RESET,
            triggerTaskGoal = "Reset playbook",
            deltaSummary = "reset",
            statusMessage = "Reset playbook to v${starter.version}"
        )
    }

    private suspend fun loadOrBootstrapLocked(tokenCap: Int): RsiState = withContext(Dispatchers.IO) {
        loadSnapshotsLocked()
        val doc = loadDocumentLocked(tokenCap)
        val md = RsiPlaybookEngine.renderMarkdown(doc)
        val (target, pathLabel) = currentSyncInfo(doc)
        val lastTraceExists = getLastTrace() != null
        val state = RsiState(
            version = doc.version,
            markdownContent = md,
            rules = doc.rules,
            tokenEstimate = RsiPlaybookEngine.estimateTokens(md),
            tokenCap = doc.tokenCap,
            syncTarget = target,
            syncPathLabel = pathLabel,
            lastStatus = _state.value.lastStatus.ifBlank { "Ready" },
            lastDeltaBadge = _state.value.lastDeltaBadge,
            isReflecting = _state.value.isReflecting,
            lastUpdatedMs = doc.updatedAtMs,
            snapshots = cachedSnapshots,
            hasLastTrace = lastTraceExists,
            lastError = null
        )
        _state.value = state
        state
    }

    private suspend fun loadDocumentLocked(tokenCap: Int): RsiDocument = withContext(Dispatchers.IO) {
        val prefs = appContext.rsiDataStore.data.first()
        val storedHash = prefs[KEY_LAST_WRITTEN_HASH].orEmpty()

        // 1. Check shared POSIX file first to pick up external edits (Termux, file managers)
        val sharedText = readTextSafe(sharedFile)
        val safText = if (sharedText == null) readSafRsiText() else null
        val internalText = readTextSafe(internalFallbackFile)

        val externalCandidate = sharedText ?: safText
        if (!externalCandidate.isNullOrBlank()) {
            val externalHash = RsiPlaybookEngine.sha256Hex(externalCandidate)
            if (storedHash.isNotBlank() && externalHash != storedHash) {
                val (sanitized, _) = RsiPlaybookEngine.sanitizeRawMarkdown(externalCandidate)
                val parsed = RsiPlaybookEngine.parseMarkdown(
                    markdown = sanitized,
                    fallbackVersion = (cachedDocument?.version ?: 1) + 1,
                    defaultTokenCap = tokenCap
                )
                cachedDocument = parsed
                val rendered = RsiPlaybookEngine.renderMarkdown(parsed)
                persistHashAndSnapshotLocked(
                    doc = parsed,
                    rendered = rendered,
                    source = RsiSnapshotSource.MANUAL_EDIT,
                    triggerTaskGoal = "External edit to RSI.md",
                    deltaSummary = "external sync"
                )
                mirrorToInternal(rendered)
                return@withContext parsed.copy(tokenEstimate = RsiPlaybookEngine.estimateTokens(rendered))
            }
            cachedDocument?.let { return@withContext it }
            val parsed = RsiPlaybookEngine.parseMarkdown(externalCandidate, defaultTokenCap = tokenCap)
            cachedDocument = parsed
            return@withContext parsed
        }

        if (!internalText.isNullOrBlank()) {
            val parsed = RsiPlaybookEngine.parseMarkdown(internalText, defaultTokenCap = tokenCap)
            cachedDocument = parsed
            return@withContext parsed
        }

        // Bootstrap fresh starter RSI.md
        val starter = RsiPlaybookEngine.starterDocument(tokenCap = tokenCap)
        val rendered = RsiPlaybookEngine.renderMarkdown(starter)
        writeAcrossTargets(rendered)
        persistHashAndSnapshotLocked(
            doc = starter,
            rendered = rendered,
            source = RsiSnapshotSource.BOOTSTRAP,
            triggerTaskGoal = "Initial RSI.md bootstrap",
            deltaSummary = "+${starter.rules.size} starter"
        )
        cachedDocument = starter
        starter
    }

    private suspend fun commitDocumentLocked(
        doc: RsiDocument,
        source: RsiSnapshotSource,
        triggerTaskGoal: String,
        deltaSummary: String,
        statusMessage: String
    ): RsiState = withContext(Dispatchers.IO) {
        val rendered = RsiPlaybookEngine.renderMarkdown(doc)
        val tokenEst = RsiPlaybookEngine.estimateTokens(rendered)
        val finalDoc = doc.copy(tokenEstimate = tokenEst)
        val (target, pathLabel) = writeAcrossTargets(rendered)
        persistHashAndSnapshotLocked(
            doc = finalDoc,
            rendered = rendered,
            source = source,
            triggerTaskGoal = triggerTaskGoal,
            deltaSummary = deltaSummary
        )
        cachedDocument = finalDoc
        val updatedState = RsiState(
            version = finalDoc.version,
            markdownContent = rendered,
            rules = finalDoc.rules,
            tokenEstimate = tokenEst,
            tokenCap = finalDoc.tokenCap,
            syncTarget = target,
            syncPathLabel = pathLabel,
            lastStatus = statusMessage,
            lastDeltaBadge = deltaSummary,
            isReflecting = false,
            lastUpdatedMs = finalDoc.updatedAtMs,
            snapshots = cachedSnapshots,
            hasLastTrace = lastTrace != null,
            lastError = null
        )
        _state.value = updatedState
        updatedState
    }

    private suspend fun persistHashAndSnapshotLocked(
        doc: RsiDocument,
        rendered: String,
        source: RsiSnapshotSource,
        triggerTaskGoal: String,
        deltaSummary: String
    ) {
        loadSnapshotsLocked()
        val snap = RsiSnapshot(
            version = doc.version,
            timestampMs = doc.updatedAtMs,
            triggerTaskGoal = triggerTaskGoal.ifBlank { source.label },
            deltaSummary = deltaSummary,
            markdownContent = rendered,
            tokenEstimate = RsiPlaybookEngine.estimateTokens(rendered),
            source = source.label
        )
        val nextSnapshots = (listOf(snap) + cachedSnapshots.filterNot { it.version == snap.version })
            .take(MAX_SNAPSHOTS)
        cachedSnapshots = nextSnapshots
        val hash = RsiPlaybookEngine.sha256Hex(rendered)
        appContext.rsiDataStore.edit { prefs ->
            prefs[KEY_LAST_WRITTEN_HASH] = hash
            prefs[KEY_SNAPSHOTS_JSON] = snapshotAdapter.toJson(nextSnapshots)
        }
    }

    private suspend fun loadSnapshotsLocked() {
        if (cachedSnapshots.isNotEmpty()) return
        val raw = runCatching { appContext.rsiDataStore.data.first()[KEY_SNAPSHOTS_JSON] }.getOrNull()
        cachedSnapshots = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { snapshotAdapter.fromJson(raw) }.getOrNull().orEmpty()
        }
    }

    private suspend fun writeAcrossTargets(markdown: String): Pair<RsiSyncTarget, String> {
        // Always keep private mirror up to date so fallback never loses data
        mirrorToInternal(markdown)

        // 1. Direct shared POSIX folder
        val directOk = runCatching {
            val dir = sharedFile.parentFile ?: File(SHARED_DIR_PATH)
            if (!dir.exists()) dir.mkdirs()
            sharedFile.writeText(markdown)
            true
        }.getOrDefault(false)

        // 2. Android 11+ SAF root mirror
        var safOk = false
        var safLabel = ""
        val prefix = resolveSafPrefix()
        if (prefix != null) {
            val res = runCatching { safController.writeFile("$prefix/$RSI_FILE_NAME", markdown) }.getOrDefault("")
            if (res.contains("\"ok\": true")) {
                safOk = true
                safLabel = "$prefix/$RSI_FILE_NAME"
            }
        }

        return when {
            directOk && safOk -> RsiSyncTarget.SHARED_AND_SAF to "Documents/ArchCode/RSI.md (+ SAF)"
            directOk -> RsiSyncTarget.SHARED_FOLDER to "Documents/ArchCode/RSI.md"
            safOk -> RsiSyncTarget.SAF_MIRROR to safLabel
            else -> RsiSyncTarget.INTERNAL_FALLBACK to "Internal mirror (grant SAF for Documents/ArchCode)"
        }
    }

    private fun currentSyncInfo(doc: RsiDocument): Pair<RsiSyncTarget, String> {
        val current = _state.value
        if (current.markdownContent.isNotBlank() && doc.version == current.version) {
            return current.syncTarget to current.syncPathLabel
        }
        return if (sharedFile.exists() && sharedFile.canWrite()) {
            RsiSyncTarget.SHARED_FOLDER to "Documents/ArchCode/RSI.md"
        } else {
            RsiSyncTarget.INTERNAL_FALLBACK to "Internal mirror (grant SAF for Documents/ArchCode)"
        }
    }

    private suspend fun resolveSafPrefix(): String? {
        val roots = runCatching { safController.getGrantedRootsOnce() }.getOrDefault(emptyList())
        val target = roots.firstOrNull {
            it.label.contains("ArchCode", ignoreCase = true) || it.label.contains("Documents", ignoreCase = true)
        } ?: roots.firstOrNull() ?: return null
        return if (target.label.endsWith("ArchCode", ignoreCase = true)) {
            "saf://${target.id}"
        } else {
            "saf://${target.id}/ArchCode"
        }
    }

    private suspend fun readSafRsiText(): String? {
        val prefix = resolveSafPrefix() ?: return null
        val raw = runCatching { safController.readFile("$prefix/$RSI_FILE_NAME") }.getOrNull() ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return if (obj.optBoolean("ok", false)) obj.optString("content").takeIf { it.isNotBlank() } else null
    }

    private fun mirrorToInternal(markdown: String) {
        runCatching {
            internalFallbackFile.parentFile?.mkdirs()
            internalFallbackFile.writeText(markdown)
        }
    }

    private fun readTextSafe(file: File): String? = runCatching {
        if (file.exists() && file.isFile && file.canRead()) file.readText() else null
    }.getOrNull()

    companion object {
        const val SHARED_DIR_PATH = "/storage/emulated/0/Documents/ArchCode"
        const val RSI_FILE_NAME = "RSI.md"
        const val MAX_SNAPSHOTS = 20

        private val KEY_LAST_WRITTEN_HASH = stringPreferencesKey("rsi_last_written_hash")
        private val KEY_SNAPSHOTS_JSON = stringPreferencesKey("rsi_snapshots_json")
        private val KEY_LAST_TRACE = stringPreferencesKey("rsi_last_trace_json")

        @Volatile
        private var instance: RsiRepository? = null

        fun getInstance(context: Context): RsiRepository =
            instance ?: synchronized(this) {
                instance ?: RsiRepository(context.applicationContext).also { instance = it }
            }
    }
}
