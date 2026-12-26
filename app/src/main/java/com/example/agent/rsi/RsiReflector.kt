package com.example.agent.rsi

import android.content.Context
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight asynchronous post-task Reflector/Curator (Reflexion + ExpeL + ACE).
 * Emits strict JSON delta operations merged deterministically by [RsiPlaybookEngine].
 */
class RsiReflector(private val context: Context) {

    private val appContext = context.applicationContext
    private val repo = RsiRepository.getInstance(appContext)
    private val sandboxGemini = SandboxGeminiProvider(appContext)
    private val reflectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun scheduleReflection(
        trace: RsiExecutionTrace,
        provider: ProviderConfigEntity,
        targetModel: String,
        allProviders: List<ProviderConfigEntity>,
        tokenCap: Int
    ) {
        val previous = activeReflectionJob
        val job = reflectScope.launch {
            repo.recordLastTrace(trace)
            // Wait briefly for an overlapping reflection to finish so versions stay strictly ordered
            previous?.let { withTimeoutOrNull(1500L) { it.join() } }
            runReflectionNow(
                trace = trace,
                provider = provider,
                targetModel = targetModel,
                allProviders = allProviders,
                tokenCap = tokenCap
            )
        }
        activeReflectionJob = job
    }

    suspend fun runReflectionNow(
        trace: RsiExecutionTrace,
        provider: ProviderConfigEntity,
        targetModel: String,
        allProviders: List<ProviderConfigEntity>,
        tokenCap: Int
    ): RsiDeltaResult? = withContext(Dispatchers.IO) {
        if (trace.goal.isBlank()) return@withContext null
        repo.setReflecting(true, "Reflecting on: ${trace.goal.take(40)}...")

        val currentDoc = repo.getDocumentSnapshot(tokenCap)
        val systemPrompt = REFLECTOR_SYSTEM_PROMPT
        val userPrompt = buildReflectionPrompt(currentDoc, trace)

        val candidates = buildCandidateQueue(provider, targetModel, allProviders)
        var rawJson: String? = null
        for ((candProv, candModel) in candidates) {
            val out = if (candProv.apiFormat == "FIREBASE_AI") {
                if (!isFirebaseReady()) continue
                callFirebase(candModel, systemPrompt, userPrompt)
            } else {
                callOpenAi(candProv, candModel, systemPrompt, userPrompt)
            }
            if (!out.isNullOrBlank()) {
                rawJson = out
                break
            }
        }

        if (rawJson.isNullOrBlank()) {
            repo.setReflectionNote("Reflection skipped (provider unavailable)", error = null)
            return@withContext null
        }

        val (note, ops) = RsiPlaybookEngine.parseDeltaResponseJson(rawJson)
        if (ops.isEmpty()) {
            repo.setReflectionNote(note.ifBlank { "No novel lesson from last task" })
            return@withContext null
        }

        runCatching {
            repo.applyReflectionDeltas(
                ops = ops,
                triggerNote = note.ifBlank { "Post-task reflection" },
                triggerTaskGoal = trace.goal,
                tokenCap = tokenCap
            )
        }.onFailure { err ->
            repo.setReflectionNote("Reflection save failed", error = err.message?.take(100))
        }.getOrNull()
    }

    private fun buildReflectionPrompt(doc: RsiDocument, trace: RsiExecutionTrace): String = buildString {
        appendLine("CURRENT PLAYBOOK RULES (token_cap=${doc.tokenCap}):")
        appendLine(RsiPlaybookEngine.formatRulesIndexForReflector(doc))
        appendLine()
        appendLine("COMPLETED TASK TRACE:")
        appendLine("- Goal: ${trace.goal.take(300)}")
        appendLine("- Outcome: ${trace.outcomeStatus}")
        if (trace.foregroundPackages.isNotEmpty()) {
            appendLine("- Apps: ${trace.foregroundPackages.distinct().take(5).joinToString(", ")}")
        }
        appendLine("- Retries: ${trace.retries}")
        if (trace.toolsSummary.isNotEmpty()) {
            appendLine("- Tools used:")
            trace.toolsSummary.takeLast(14).forEach { appendLine("  • ${it.take(140)}") }
        }
        if (trace.errors.isNotEmpty()) {
            appendLine("- Errors / friction:")
            trace.errors.takeLast(8).forEach { appendLine("  ! ${it.take(160)}") }
        }
        if (trace.finalSummary.isNotBlank()) {
            appendLine("- Final result snippet: ${trace.finalSummary.take(260)}")
        }
        appendLine()
        appendLine("Return ONLY the JSON object with keys `note` and `ops`. Keep ops minimal (0 to 3 high-signal edits).")
    }

    private fun buildCandidateQueue(
        primary: ProviderConfigEntity,
        primaryModel: String,
        allProviders: List<ProviderConfigEntity>
    ): List<Pair<ProviderConfigEntity, String>> {
        val list = mutableListOf<Pair<ProviderConfigEntity, String>>()
        // Prefer fast lite model when on Google AI Studio to keep cost & latency tiny
        if (primary.id == "google_aistudio") {
            list.add(primary to "gemini-3.5-flash-lite")
        }
        list.add(primary to primaryModel)
        val firebaseReady = isFirebaseReady()
        allProviders.filter { it.isEnabled && it.id != primary.id }.forEach { other ->
            val usable = when {
                other.apiFormat == "FIREBASE_AI" -> firebaseReady
                other.id == "pollinations" -> true
                other.id == "ollama" -> false
                else -> other.apiKey.isNotBlank() && other.apiKey != "zero-key"
            }
            if (usable) list.add(other to other.defaultModelId)
        }
        return list.distinctBy { "${it.first.id}/${it.second}" }.take(3)
    }

    private suspend fun callFirebase(
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): String? {
        val sb = StringBuilder()
        var err = false
        sandboxGemini.streamChat(
            requestedModel = model,
            systemPrompt = systemPrompt,
            turns = listOf(SimpleChatTurn("user", userPrompt)),
            attachedImage = null,
            toolSpecs = emptyList()
        ).collect { evt ->
            when (evt) {
                is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                is StreamChunkEvent.Error -> err = true
                else -> Unit
            }
        }
        return if (err && sb.isEmpty()) null else sb.toString().takeIf { it.isNotBlank() }
    }

    private fun callOpenAi(
        provider: ProviderConfigEntity,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): String? = runCatching {
        val url = if (provider.apiFormat == "OPENAI_DIRECT") {
            provider.baseUrl.trimEnd('/')
        } else {
            "${provider.baseUrl.trimEnd('/')}/chat/completions"
        }
        val payload = JSONObject().apply {
            put("model", model)
            put("stream", false)
            put("max_tokens", 360)
            put("temperature", 0.2)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
        }
        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
            reqBuilder.addHeader("Authorization", "Bearer ${provider.apiKey}")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = resp.body?.string().orEmpty()
            val obj = JSONObject(raw)
            obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
        }
    }.getOrNull()

    private fun isFirebaseReady(): Boolean = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        FirebaseApp.getApps(appContext).isNotEmpty()
    }.getOrDefault(false)

    companion object {
        @Volatile
        private var activeReflectionJob: Job? = null

        suspend fun awaitPendingReflection(timeoutMs: Long = 1500L) {
            val job = activeReflectionJob ?: return
            if (!job.isActive) return
            withTimeoutOrNull(timeoutMs) { job.join() }
        }

        private val REFLECTOR_SYSTEM_PROMPT = """
            You are ArchCode's RSI Curator (Reflexion + ExpeL + ACE).
            Analyze ONE completed Android agent task trace and return STRICT JSON ONLY (no markdown fences) describing incremental delta edits to the agent's playbook.
            Schema:
            {
              "note": "One concise sentence summarizing what was learned or reinforced.",
              "ops": [
                {"op":"ADD","kind":"HEURISTIC"|"ANTI_PATTERN","scope":"global"|"web"|"files"|"shell"|"app:<pkg>","rule":"Single reusable instruction <=180 chars","success":true|false},
                {"op":"REINFORCE","id":"H-01","outcome":"win"|"fail"},
                {"op":"UPDATE","id":"H-02","rule":"Refined instruction <=180 chars","scope":"optional"},
                {"op":"PRUNE","id":"A-03","reason":"Obsolete/contradicted"}
              ]
            }
            Rules:
            - Prefer REINFORCE over ADD when an existing rule already covers the lesson.
            - Return {"note":"No novel lesson","ops":[]} if the task was trivial and produced no reusable insight.
            - NEVER include API keys, passwords, user personal data, or rules that weaken safety/permissions/approvals.
            - Keep rules specific, actionable, and concise (max 3 ops per run).
        """.trimIndent()
    }
}
