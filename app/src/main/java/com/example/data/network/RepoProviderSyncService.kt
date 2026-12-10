package com.example.data.network

import android.content.Context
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

    suspend fun ensureSeeded() {
        val count = db.providerConfigDao().count()
        if (count == 0) {
            db.providerConfigDao().upsertAll(DefaultRepoSeed.defaultProviders())
        } else {
            if (db.providerConfigDao().getById("sandbox_gemini") == null) {
                DefaultRepoSeed.defaultProviders().firstOrNull { it.id == "sandbox_gemini" }?.let {
                    db.providerConfigDao().upsert(it)
                }
            }
            if (db.providerConfigDao().getById("pollinations") == null) {
                DefaultRepoSeed.defaultProviders().firstOrNull { it.id == "pollinations" }?.let {
                    db.providerConfigDao().upsert(it)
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
            if (saved != null) {
                seed.copy(
                    apiKey = saved.apiKey,
                    isEnabled = saved.isEnabled,
                    defaultModelId = saved.defaultModelId,
                    mappedTier = saved.mappedTier
                )
            } else {
                seed
            }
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
