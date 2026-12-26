package com.example.agent.trainer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.agent.AgentConfig
import com.example.agent.intelligence.IntelligenceRepository
import com.example.agent.intelligence.ReasoningGraphEngine
import com.example.agent.intelligence.TrainerDrillEntity
import com.example.computeruse.SafetyPolicyManager
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.example.data.network.StreamChunkEvent
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Fixed-interval continuous online Trainer scheduler.
 * Runs sandboxed curriculum drills while the app is foregrounded & online,
 * yields instantly to live user tasks, and backs off cleanly on 429/network errors.
 */
class OnlineTrainerScheduler(private val context: Context) {

    private val appContext = context.applicationContext
    private val intelRepo = IntelligenceRepository.getInstance(appContext)
    private val sandboxGemini = SandboxGeminiProvider(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var timerJob: Job? = null
    @Volatile
    private var activeDrillJob: Job? = null
    @Volatile
    private var backoffMinutes: Long = 0L
    private val drillInFlight = AtomicBoolean(false)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun startOrReschedule(
        getAgentConfig: () -> AgentConfig,
        getProviders: suspend () -> List<ProviderConfigEntity>,
        getActiveProviderId: () -> String,
        getActiveModelId: () -> String
    ) {
        timerJob?.cancel()
        val initialCfg = getAgentConfig()
        if (!initialCfg.trainerEnabled) {
            intelRepo.updateTrainerStatus { it.copy(nextDrillAtMs = 0L, lastMessage = "Trainer paused") }
            return
        }
        timerJob = scope.launch {
            while (isActive) {
                val cfg = getAgentConfig()
                if (!cfg.trainerEnabled) {
                    intelRepo.updateTrainerStatus { it.copy(nextDrillAtMs = 0L, lastMessage = "Trainer paused") }
                    break
                }
                val baseInterval = cfg.trainerIntervalMinutes.coerceIn(5, 60).toLong()
                val waitMinutes = if (backoffMinutes > 0L) backoffMinutes else baseInterval
                val nextAt = System.currentTimeMillis() + waitMinutes * 60_000L
                intelRepo.updateTrainerStatus {
                    it.copy(
                        nextDrillAtMs = nextAt,
                        backoffActive = backoffMinutes > 0L
                    )
                }
                delay(waitMinutes * 60_000L)

                if (!isActive) break
                val liveCfg = getAgentConfig()
                if (!liveCfg.trainerEnabled) continue
                if (!isAppForeground || !isOnline()) {
                    intelRepo.updateTrainerStatus {
                        it.copy(lastMessage = if (!isOnline()) "Skipped drill (offline)" else "Paused (app in background)")
                    }
                    continue
                }
                if (SafetyPolicyManager.isStopRequested() || SafetyPolicyManager.state.value.isTaskRunning) {
                    intelRepo.updateTrainerStatus { it.copy(lastMessage = "Deferred drill (user task active)") }
                    continue
                }
                val todayCount = intelRepo.getDrillsLast24hCount()
                if (todayCount >= liveCfg.trainerMaxDailyDrills.coerceIn(4, 200)) {
                    intelRepo.updateTrainerStatus { it.copy(lastMessage = "Daily drill cap reached ($todayCount)") }
                    continue
                }
                runSingleDrillNow(
                    agentConfig = liveCfg,
                    providers = getProviders(),
                    activeProviderId = getActiveProviderId(),
                    activeModelId = getActiveModelId()
                )
            }
        }
    }

    fun stop() {
        timerJob?.cancel()
        timerJob = null
        preemptActiveDrill()
    }

    fun preemptActiveDrill() {
        activeDrillJob?.cancel()
        activeDrillJob = null
        intelRepo.updateTrainerStatus { it.copy(isRunningDrill = false) }
    }

    suspend fun runSingleDrillNow(
        agentConfig: AgentConfig,
        providers: List<ProviderConfigEntity>,
        activeProviderId: String,
        activeModelId: String
    ): TrainerDrillEntity? = withContext(Dispatchers.IO) {
        if (SafetyPolicyManager.isStopRequested()) return@withContext null
        if (!isOnline()) {
            intelRepo.updateTrainerStatus { it.copy(lastMessage = "Offline — drill skipped") }
            return@withContext null
        }

        if (!drillInFlight.compareAndSet(false, true)) {
            intelRepo.updateTrainerStatus { it.copy(lastMessage = "Drill already in progress...") }
            return@withContext null
        }

        val job = scope.launch {
            try {
                intelRepo.ensureBootstrapped()
                val startedMs = System.currentTimeMillis()
                val recent = intelRepo.getRecentDrillsOnce(30)
                val currentTier = intelRepo.trainerStatus.value.currentTier
                val weakest = ReasoningGraphEngine.selectWeakestCategory(recent, TrainerSandboxSimulator.allCategories)
                val recentIds = recent.take(4).map { it.scenarioTitle }.toSet()
                val scenario = TrainerSandboxSimulator.selectNextScenario(
                    currentTier = currentTier,
                    weakestCategory = weakest,
                    recentScenarioIds = recent.take(4).mapNotNull { it.id.substringAfterLast('_').takeIf(String::isNotBlank) }.toSet()
                ).let { cand ->
                    if (cand.title in recentIds) {
                        TrainerSandboxSimulator.scenarios().firstOrNull { it.title !in recentIds } ?: cand
                    } else cand
                }

                intelRepo.updateTrainerStatus {
                    it.copy(isRunningDrill = true, lastMessage = "Drilling T${scenario.tier}: ${scenario.title}...")
                }

                val graphHint = intelRepo.getPromptHintsSlice(
                    goal = scenario.prompt,
                    maxTokens = 180
                )
                val sysPrompt = buildString {
                    append(TrainerSandboxSimulator.buildDrillSystemPrompt(scenario))
                    if (graphHint.isNotBlank()) {
                        appendLine()
                        appendLine()
                        append(graphHint)
                    }
                }

                val (modelOutput, hitRateLimitOrErr) = invokeFastModel(
                    providers = providers,
                    activeProviderId = activeProviderId,
                    activeModelId = activeModelId,
                    systemPrompt = sysPrompt,
                    userPrompt = scenario.prompt
                )

                val duration = System.currentTimeMillis() - startedMs
                if (modelOutput.isNullOrBlank()) {
                    if (hitRateLimitOrErr) {
                        backoffMinutes = if (backoffMinutes == 0L) 15L else min(backoffMinutes * 2, 30L)
                    }
                    intelRepo.updateTrainerStatus {
                        it.copy(
                            isRunningDrill = false,
                            backoffActive = backoffMinutes > 0L,
                            lastMessage = if (hitRateLimitOrErr) "Rate-limited — backing off ${backoffMinutes}m" else "Drill skipped (provider unavailable)"
                        )
                    }
                    return@launch
                }

                backoffMinutes = 0L
                val eval = TrainerSandboxSimulator.evaluateResponse(scenario, modelOutput)
                val drill = TrainerDrillEntity(
                    id = "drill_${UUID.randomUUID().toString().take(8)}",
                    tier = scenario.tier,
                    category = scenario.category,
                    scenarioTitle = scenario.title,
                    scenarioPayloadJson = JSONObject()
                        .put("prompt", scenario.prompt)
                        .put("domain", scenario.domain)
                        .toString(),
                    expectedInvariantsJson = JSONObject()
                        .put("expected_tools", JSONArray(scenario.expectedToolAliases.toList()))
                        .put("forbidden_tools", JSONArray(scenario.forbiddenTools.toList()))
                        .toString(),
                    agentTraceJson = JSONObject()
                        .put("parsed_tools", JSONArray(eval.parsedToolNames))
                        .put("snippet", modelOutput.take(360))
                        .toString(),
                    outcome = eval.outcome,
                    score = eval.score,
                    errorClass = eval.errorClass,
                    feedbackNote = eval.feedbackNote,
                    durationMs = duration,
                    createdAtMs = System.currentTimeMillis()
                )
                val updates = intelRepo.recordDrillAndEvolveGraph(
                    drill = drill,
                    learnedNodeKind = scenario.lessonKind,
                    learnedLabel = scenario.lessonLabel,
                    learnedDetail = scenario.lessonDetail,
                    learnedDomain = scenario.domain,
                    relatedErrorNodeId = null,
                    rsiTokenCap = agentConfig.rsiTokenCap,
                    promoteToRsi = eval.outcome == "PASS"
                )
                intelRepo.updateTrainerStatus {
                    it.copy(
                        isRunningDrill = false,
                        backoffActive = false,
                        lastMessage = "T${scenario.tier} ${eval.outcome} (${eval.score}%) · +$updates graph updates"
                    )
                }
            } catch (ce: CancellationException) {
                intelRepo.updateTrainerStatus { it.copy(isRunningDrill = false, lastMessage = "Drill preempted by user task") }
                throw ce
            } catch (ex: Exception) {
                intelRepo.updateTrainerStatus {
                    it.copy(
                        isRunningDrill = false,
                        lastMessage = "Drill skipped (${ex.javaClass.simpleName}: ${ex.message?.take(60) ?: "error"})"
                    )
                }
            } finally {
                drillInFlight.set(false)
                activeDrillJob = null
                intelRepo.updateTrainerStatus { it.copy(isRunningDrill = false) }
            }
        }
        activeDrillJob = job
        try {
            job.join()
        } catch (ce: CancellationException) {
            job.cancel()
            drillInFlight.set(false)
            activeDrillJob = null
            intelRepo.updateTrainerStatus { it.copy(isRunningDrill = false, lastMessage = "Drill preempted by user task") }
            throw ce
        }
        runCatching { intelRepo.getRecentDrillsOnce(1).firstOrNull() }.getOrNull()
    }

    private suspend fun invokeFastModel(
        providers: List<ProviderConfigEntity>,
        activeProviderId: String,
        activeModelId: String,
        systemPrompt: String,
        userPrompt: String
    ): Pair<String?, Boolean> {
        val enabled = providers.filter { it.isEnabled }
        val fbReady = isFirebaseReady()
        val ordered = buildList {
            val active = enabled.firstOrNull { it.id == activeProviderId }
            if (active != null) {
                if (active.id == "google_aistudio") add(active to "gemini-3.5-flash-lite")
                add(active to activeModelId.ifBlank { active.defaultModelId })
            }
            enabled.filter { it.id != activeProviderId }.forEach { other ->
                val usable = when {
                    other.apiFormat == "FIREBASE_AI" -> fbReady
                    other.id == "pollinations" -> true
                    other.id == "ollama" -> false
                    else -> other.apiKey.isNotBlank() && other.apiKey != "zero-key"
                }
                if (usable) add(other to other.defaultModelId)
            }
        }.distinctBy { "${it.first.id}/${it.second}" }.take(3)

        var sawRateLimit = false
        for ((prov, model) in ordered) {
            if (prov.apiFormat == "FIREBASE_AI") {
                if (!fbReady) continue
                val sb = StringBuilder()
                var errMsg = ""
                runCatching {
                    sandboxGemini.streamChat(
                        requestedModel = model,
                        systemPrompt = systemPrompt,
                        turns = listOf(SimpleChatTurn("user", userPrompt)),
                        attachedImage = null,
                        toolSpecs = emptyList()
                    ).collect { evt ->
                        when (evt) {
                            is StreamChunkEvent.TextDelta -> sb.append(evt.text)
                            is StreamChunkEvent.Error -> errMsg = evt.message
                            else -> Unit
                        }
                    }
                }.onFailure { ex ->
                    if (ex is CancellationException) throw ex
                    errMsg = ex.message.orEmpty()
                }
                if (sb.isNotBlank()) return sb.toString() to false
                if (errMsg.contains("429") || errMsg.contains("quota", ignoreCase = true)) sawRateLimit = true
            } else {
                val (text, rl) = callOpenAi(prov, model, systemPrompt, userPrompt)
                if (!text.isNullOrBlank()) return text to false
                if (rl) sawRateLimit = true
            }
        }
        return null to sawRateLimit
    }

    private fun callOpenAi(
        provider: ProviderConfigEntity,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): Pair<String?, Boolean> = runCatching {
        val url = if (provider.apiFormat == "OPENAI_DIRECT") provider.baseUrl.trimEnd('/') else "${provider.baseUrl.trimEnd('/')}/chat/completions"
        val payload = JSONObject().apply {
            put("model", model)
            put("stream", false)
            put("max_tokens", 280)
            put("temperature", 0.2)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (provider.apiKey.isNotBlank() && provider.apiKey != "zero-key") {
            req.addHeader("Authorization", "Bearer ${provider.apiKey}")
        }
        httpClient.newCall(req.build()).execute().use { resp ->
            if (resp.code == 429 || resp.code == 402) return@use null to true
            if (!resp.isSuccessful) return@use null to false
            val raw = resp.body?.string().orEmpty()
            val text = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            text to false
        }
    }.getOrDefault(null to false)

    private fun isOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching true
        val net = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    private fun isFirebaseReady(): Boolean = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) FirebaseApp.initializeApp(appContext)
        FirebaseApp.getApps(appContext).isNotEmpty()
    }.getOrDefault(false)

    companion object {
        @Volatile
        var isAppForeground: Boolean = true

        @Volatile
        private var instance: OnlineTrainerScheduler? = null

        fun getInstance(context: Context): OnlineTrainerScheduler =
            instance ?: synchronized(this) {
                instance ?: OnlineTrainerScheduler(context.applicationContext).also { instance = it }
            }
    }
}
