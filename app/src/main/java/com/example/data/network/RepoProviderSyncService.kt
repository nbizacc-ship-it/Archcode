package com.example.data.network

import android.content.Context
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.DefaultRepoSeed
import com.example.data.local.ProviderConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RepoSyncResult(
    val providersCount: Int,
    val modelsCount: Int,
    val summary: String,
    val syncedFromGitHub: Boolean
)

class RepoProviderSyncService(context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun applyBuildConfigSecrets(provider: ProviderConfigEntity): ProviderConfigEntity {
        val secretKey = when (provider.id) {
            "nvidia_nim" -> BuildConfig.NVIDIA_NIM_API_KEY.trim()
            "google_aistudio" -> BuildConfig.GOOGLE_AISTUDIO_API_KEY.trim()
            "opencode_zen" -> BuildConfig.OPENCODE_API_KEY.trim()
            else -> ""
        }
        return if (provider.apiKey.isBlank() && secretKey.isNotBlank() && !secretKey.startsWith("MY_")) {
            provider.copy(apiKey = secretKey, isEnabled = true)
        } else {
            provider
        }
    }

    suspend fun ensureSeeded() {
        val count = db.providerConfigDao().count()
        if (count == 0) {
            db.providerConfigDao().upsertAll(DefaultRepoSeed.defaultProviders().map(::applyBuildConfigSecrets))
        } else {
            DefaultRepoSeed.defaultProviders().forEach { seed ->
                val existing = db.providerConfigDao().getById(seed.id)
                if (existing == null) {
                    db.providerConfigDao().upsert(applyBuildConfigSecrets(seed))
                } else {
                    val updated = applyBuildConfigSecrets(existing)
                    if (updated.apiKey != existing.apiKey) {
                        db.providerConfigDao().upsert(updated)
                    }
                }
            }
        }
        if (db.repoBookmarkDao().count() == 0) {
            db.repoBookmarkDao().upsert(DefaultRepoSeed.defaultRepoBookmark())
        }
    }

    suspend fun syncFromRepo(): RepoSyncResult = withContext(Dispatchers.IO) {
        ensureSeeded()
        val existingMap = db.providerConfigDao().getAllOnce().associateBy { it.id }
        val baseProviders = DefaultRepoSeed.defaultProviders().map { seed ->
            val saved = existingMap[seed.id]
            val merged = if (saved != null) {
                seed.copy(
                    apiKey = saved.apiKey,
                    isEnabled = saved.isEnabled,
                    defaultModelId = saved.defaultModelId,
                    mappedTier = saved.mappedTier
                )
            } else {
                seed
            }
            applyBuildConfigSecrets(merged)
        }.toMutableList()

        var githubSynced = false
        var repoStars = 0

        // Fetch live metadata from alishahryar1/free-claude-code
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/alishahryar1/free-claude-code")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("User-Agent", "ArchCode-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    repoStars = json.optInt("stargazers_count", 0)
                    val branch = json.optString("default_branch", "main")
                    val desc = json.optString("description", "")
                    db.repoBookmarkDao().upsert(
                        DefaultRepoSeed.defaultRepoBookmark().copy(
                            defaultBranch = branch,
                            description = desc.ifBlank { DefaultRepoSeed.defaultRepoBookmark().description },
                            lastVisitedAt = System.currentTimeMillis()
                        )
                    )
                    githubSynced = true
                }
            }
        }

        // Refresh live :free models from OpenRouter public catalog when reachable
        runCatching {
            val req = Request.Builder()
                .url("https://openrouter.ai/api/v1/models")
                .addHeader("User-Agent", "ArchCode-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                    if (data != null) {
                        val freeIds = mutableListOf<String>()
                        for (i in 0 until data.length()) {
                            val id = data.optJSONObject(i)?.optString("id").orEmpty()
                            if (id.endsWith(":free") && freeIds.size < 12) {
                                freeIds.add(id)
                            }
                        }
                        if (freeIds.isNotEmpty()) {
                            val idx = baseProviders.indexOfFirst { it.id == "openrouter" }
                            if (idx >= 0) {
                                val current = baseProviders[idx]
                                baseProviders[idx] = current.copy(
                                    availableModelsCsv = freeIds.joinToString(","),
                                    defaultModelId = if (current.defaultModelId in freeIds) {
                                        current.defaultModelId
                                    } else {
                                        freeIds.first()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Refresh live models from OpenCode Zen public catalog (prioritizing free models)
        runCatching {
            val zenIdx = baseProviders.indexOfFirst { it.id == "opencode_zen" }
            if (zenIdx >= 0) {
                val current = baseProviders[zenIdx]
                val reqBuilder = Request.Builder()
                    .url("https://opencode.ai/zen/v1/models")
                    .addHeader("User-Agent", "ArchCode-Android")
                if (current.apiKey.isNotBlank() && current.apiKey != "zero-key") {
                    reqBuilder.addHeader("Authorization", "Bearer ${current.apiKey}")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                        if (data != null) {
                            val allIds = mutableListOf<String>()
                            for (i in 0 until data.length()) {
                                val id = data.optJSONObject(i)?.optString("id").orEmpty().trim()
                                if (id.isNotEmpty()) allIds.add(id)
                            }
                            val freeFirst = allIds.sortedByDescending { id ->
                                id.contains("free", ignoreCase = true) ||
                                    id == "big-pickle" ||
                                    id == "grok-code"
                            }.distinct().take(16)
                            if (freeFirst.isNotEmpty()) {
                                baseProviders[zenIdx] = current.copy(
                                    availableModelsCsv = freeFirst.joinToString(","),
                                    defaultModelId = if (current.defaultModelId in freeFirst) {
                                        current.defaultModelId
                                    } else {
                                        freeFirst.first()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Preserve any user-created custom providers
        val customExtras = existingMap.values.filter { existing ->
            baseProviders.none { it.id == existing.id }
        }
        val finalList: List<ProviderConfigEntity> = baseProviders + customExtras
        db.providerConfigDao().upsertAll(finalList)

        val totalModels = finalList.sumOf { p ->
            p.availableModelsCsv.split(",").count { it.isNotBlank() }
        }

        val summary = if (githubSynced) {
            "Synced alishahryar1/free-claude-code (${if (repoStars > 0) "$repoStars★ · " else ""}${finalList.size} providers, $totalModels models)"
        } else {
            "Loaded bundled free-claude-code presets (${finalList.size} providers, $totalModels models)"
        }

        RepoSyncResult(
            providersCount = finalList.size,
            modelsCount = totalModels,
            summary = summary,
            syncedFromGitHub = githubSynced
        )
    }
}
