package com.example.data.network

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class GitHubRepoMeta(
    val owner: String,
    val repo: String,
    val description: String,
    val defaultBranch: String,
    val stars: Int,
    val language: String,
    val avatarUrl: String
)

data class GitHubTreeItem(
    val name: String,
    val path: String,
    val type: String, // "dir" or "file"
    val size: Long,
    val downloadUrl: String?
)

data class GitHubFileContent(
    val name: String,
    val path: String,
    val text: String,
    val sizeBytes: Long,
    val isBinary: Boolean = false
)

class GitHubRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun requestBuilder(url: String, token: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("User-Agent", "ArchCode-Android")
        if (token.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer ${token.trim()}")
        }
        return builder
    }

    suspend fun fetchRepoMeta(owner: String, repo: String, token: String = ""): Result<GitHubRepoMeta> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = requestBuilder("https://api.github.com/repos/$owner/$repo", token).build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("GitHub HTTP ${resp.code}: ${extractGitHubError(body)}")
                    }
                    val json = JSONObject(body)
                    GitHubRepoMeta(
                        owner = json.optJSONObject("owner")?.optString("login") ?: owner,
                        repo = json.optString("name", repo),
                        description = json.optString("description", "No description"),
                        defaultBranch = json.optString("default_branch", "main"),
                        stars = json.optInt("stargazers_count", 0),
                        language = json.optString("language", "Code"),
                        avatarUrl = json.optJSONObject("owner")?.optString("avatar_url").orEmpty()
                    )
                }
            }
        }

    suspend fun fetchBranches(owner: String, repo: String, token: String = ""): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = requestBuilder("https://api.github.com/repos/$owner/$repo/branches?per_page=30", token).build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("GitHub HTTP ${resp.code}: ${extractGitHubError(body)}")
                    }
                    val arr = JSONArray(body)
                    buildList {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
            }
        }

    suspend fun fetchContents(
        owner: String,
        repo: String,
        path: String = "",
        branch: String = "main",
        token: String = ""
    ): Result<List<GitHubTreeItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPath = path.trim('/')
            val encOwner = encodeSegment(owner)
            val encRepo = encodeSegment(repo)
            val encBranch = encodeSegment(branch)
            val encPath = encodePath(cleanPath)
            val url = if (cleanPath.isEmpty()) {
                "https://api.github.com/repos/$encOwner/$encRepo/contents?ref=$encBranch"
            } else {
                "https://api.github.com/repos/$encOwner/$encRepo/contents/$encPath?ref=$encBranch"
            }
            val req = requestBuilder(url, token).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub HTTP ${resp.code}: ${extractGitHubError(body)}")
                }
                val trimmed = body.trim()
                val arr = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    trimmed.startsWith("{") -> JSONArray().put(JSONObject(trimmed))
                    else -> JSONArray()
                }
                val items = mutableListOf<GitHubTreeItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    items.add(
                        GitHubTreeItem(
                            name = obj.optString("name"),
                            path = obj.optString("path"),
                            type = obj.optString("type", "file"),
                            size = obj.optLong("size", 0L),
                            downloadUrl = obj.optString("download_url").takeIf { it.isNotBlank() && it != "null" }
                        )
                    )
                }
                items.sortedWith(compareBy<GitHubTreeItem> { it.type != "dir" }.thenBy { it.name.lowercase() })
            }
        }
    }

    suspend fun fetchFileContent(
        owner: String,
        repo: String,
        path: String,
        branch: String = "main",
        token: String = ""
    ): Result<GitHubFileContent> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPath = path.trim('/')
            val encOwner = encodeSegment(owner)
            val encRepo = encodeSegment(repo)
            val encBranch = encodeSegment(branch)
            val encPath = encodePath(cleanPath)
            val req = requestBuilder("https://api.github.com/repos/$encOwner/$encRepo/contents/$encPath?ref=$encBranch", token).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub HTTP ${resp.code}: ${extractGitHubError(body)}")
                }
                val obj = JSONObject(body)
                val name = obj.optString("name", cleanPath.substringAfterLast('/'))
                val size = obj.optLong("size", 0L)
                val encoding = obj.optString("encoding", "")
                val rawContent = obj.optString("content", "")
                if (size > 350_000L) {
                    return@use GitHubFileContent(
                        name = name,
                        path = cleanPath,
                        text = "// File is ${size / 1024} KB (too large for inline viewer).",
                        sizeBytes = size,
                        isBinary = true
                    )
                }
                val decodedText = if (encoding == "base64" && rawContent.isNotBlank()) {
                    val bytes = Base64.decode(rawContent.replace("\n", ""), Base64.DEFAULT)
                    val hasNullByte = bytes.take(512).any { it == 0.toByte() }
                    if (hasNullByte) {
                        return@use GitHubFileContent(name, cleanPath, "// Binary file ($size bytes)", size, isBinary = true)
                    }
                    String(bytes, StandardCharsets.UTF_8)
                } else {
                    val dlUrl = obj.optString("download_url")
                    if (dlUrl.startsWith("https://")) {
                        client.newCall(requestBuilder(dlUrl, token).build()).execute().use { dlResp ->
                            if (!dlResp.isSuccessful) {
                                throw IllegalStateException("Download HTTP ${dlResp.code}")
                            }
                            dlResp.body?.string().orEmpty().take(350_000)
                        }
                    } else {
                        ""
                    }
                }
                GitHubFileContent(name = name, path = cleanPath, text = decodedText, sizeBytes = size)
            }
        }
    }

    private fun encodeSegment(raw: String): String =
        URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

    private fun encodePath(cleanPath: String): String =
        cleanPath.split('/').filter { it.isNotBlank() }.joinToString("/") { encodeSegment(it) }

    private fun extractGitHubError(body: String): String {
        return runCatching { JSONObject(body).optString("message") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "Request failed"
    }
}
