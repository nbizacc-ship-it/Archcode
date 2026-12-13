package com.example.computeruse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.agent.AgentRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class GrantedSafRoot(
    val id: String,
    val label: String,
    val treeUriString: String,
    val grantedAtMs: Long = System.currentTimeMillis()
)

private val Context.safRootsDataStore: DataStore<Preferences> by preferencesDataStore(name = "archcode_saf_roots")

class SafFileController(
    private val context: Context,
    private val port: Int = 8082
) {
    private val appContext = context.applicationContext
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val listType = Types.newParameterizedType(List::class.java, GrantedSafRoot::class.java)
    private val adapter = moshi.adapter<List<GrantedSafRoot>>(listType)

    val workspaceDir: File
        get() = File(appContext.filesDir, "agent_workspace").apply { mkdirs() }

    val grantedRootsFlow: Flow<List<GrantedSafRoot>> = appContext.safRootsDataStore.data.map { prefs ->
        val raw = prefs[KEY_SAF_ROOTS].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { adapter.fromJson(raw) }.getOrNull() ?: emptyList()
    }

    suspend fun getGrantedRootsOnce(): List<GrantedSafRoot> = grantedRootsFlow.first()

    suspend fun registerGrantedTreeUri(treeUri: Uri): GrantedSafRoot {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault(treeUri.lastPathSegment ?: "folder")
        val label = docId.substringAfter(':').ifBlank { docId }
        val baseId = label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "folder" }
        val root = GrantedSafRoot(
            id = baseId,
            label = label,
            treeUriString = treeUri.toString()
        )
        appContext.safRootsDataStore.edit { prefs ->
            val current = prefs[KEY_SAF_ROOTS]?.let { runCatching { adapter.fromJson(it) }.getOrNull() }.orEmpty()
            val updated = current.filterNot { it.treeUriString == root.treeUriString } + root
            prefs[KEY_SAF_ROOTS] = adapter.toJson(updated)
        }
        return root
    }

    suspend fun removeGrantedRoot(id: String) {
        appContext.safRootsDataStore.edit { prefs ->
            val current = prefs[KEY_SAF_ROOTS]?.let { runCatching { adapter.fromJson(it) }.getOrNull() }.orEmpty()
            val updated = current.filterNot { it.id == id }
            prefs[KEY_SAF_ROOTS] = adapter.toJson(updated)
        }
    }

    private fun resolveWorkspaceFile(rawPath: String): File? {
        val cleaned = rawPath.trim().trimStart('/')
        val rootCanonical = workspaceDir.canonicalFile
        if (cleaned.isBlank()) return rootCanonical
        val target = File(rootCanonical, cleaned).canonicalFile
        if (!target.path.startsWith(rootCanonical.path + File.separator) && target != rootCanonical) {
            return null
        }
        return target
    }

    private suspend fun resolveSafTarget(rawPath: String): Pair<GrantedSafRoot, String>? {
        if (!rawPath.startsWith("saf://")) return null
        val rest = rawPath.removePrefix("saf://").trimStart('/')
        val rootId = rest.substringBefore('/')
        val subPath = if ('/' in rest) rest.substringAfter('/').trim('/') else ""
        val root = getGrantedRootsOnce().firstOrNull {
            it.id.equals(rootId, ignoreCase = true) || it.label.equals(rootId, ignoreCase = true)
        } ?: return null
        return root to subPath
    }

    suspend fun listFiles(rawPath: String = ""): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim()
        if (path.startsWith("saf://")) {
            val resolved = resolveSafTarget(path)
                ?: return@withContext missingSafRootError(path)
            val (root, subPath) = resolved
            val treeUri = Uri.parse(root.treeUriString)
            val parentDocUri = findSafDocumentUri(treeUri, subPath)
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF path not found: $path").toString(2)
            val docId = DocumentsContract.getDocumentId(parentDocUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val arr = JSONArray()
            appContext.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    val size = c.getLong(3)
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    arr.put(JSONObject().apply {
                        put("name", name)
                        put("path", if (subPath.isBlank()) "saf://${root.id}/$name" else "saf://${root.id}/$subPath/$name")
                        put("is_directory", isDir)
                        put("size_bytes", size)
                        put("mime_type", mime)
                    })
                }
            }
            return@withContext JSONObject().apply {
                put("ok", true)
                put("root", "saf://${root.id}")
                put("count", arr.length())
                put("entries", arr)
            }.toString(2)
        }

        val targetDir = resolveWorkspaceFile(path)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid workspace path '$path'").toString(2)
        val safRoots = getGrantedRootsOnce()
        val entries = JSONArray()

        if (targetDir == workspaceDir.canonicalFile) {
            workspaceDir.canonicalFile.walkTopDown()
                .filter { it != workspaceDir.canonicalFile }
                .take(80)
                .forEach { file ->
                    val rel = file.canonicalPath.removePrefix(workspaceDir.canonicalFile.path)
                        .trimStart(File.separatorChar).replace(File.separatorChar, '/')
                    entries.put(JSONObject().apply {
                        put("name", file.name)
                        put("path", rel)
                        put("is_directory", file.isDirectory)
                        put("size_bytes", if (file.isFile) file.length() else 0L)
                        if (file.isFile) put("preview_url", "http://127.0.0.1:$port/preview/$rel")
                    })
                }
        } else if (targetDir.exists() && targetDir.isDirectory) {
            targetDir.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { child ->
                val rel = child.canonicalPath.removePrefix(workspaceDir.canonicalFile.path)
                    .trimStart(File.separatorChar).replace(File.separatorChar, '/')
                entries.put(JSONObject().apply {
                    put("name", child.name)
                    put("path", rel)
                    put("is_directory", child.isDirectory)
                    put("size_bytes", if (child.isFile) child.length() else 0L)
                    if (child.isFile) put("preview_url", "http://127.0.0.1:$port/preview/$rel")
                })
            }
        } else {
            return@withContext JSONObject().put("ok", false).put("error", "Directory not found: $path").toString(2)
        }

        val safArr = JSONArray().apply {
            safRoots.forEach { put("saf://${it.id}/ (${it.label})") }
        }
        JSONObject().apply {
            put("ok", true)
            put("workspace_root", workspaceDir.absolutePath)
            put("granted_saf_folders", safArr)
            put("count", entries.length())
            put("entries", entries)
        }.toString(2)
    }

    suspend fun readFile(rawPath: String): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim()
        if (path.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'path' is required.").toString(2)
        }
        if (path.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(path) ?: return@withContext missingSafRootError(path)
            val treeUri = Uri.parse(root.treeUriString)
            val docUri = findSafDocumentUri(treeUri, subPath)
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF file not found: $path").toString(2)
            val text = runCatching {
                appContext.contentResolver.openInputStream(docUri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull() ?: return@withContext JSONObject().put("ok", false).put("error", "Unable to read SAF file: $path").toString(2)
            return@withContext JSONObject().apply {
                put("ok", true)
                put("path", path)
                put("size_bytes", text.toByteArray().size)
                put("content", text.take(12_000))
            }.toString(2)
        }

        val file = resolveWorkspaceFile(path)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid workspace path '$path'").toString(2)
        if (!file.exists() || !file.isFile) {
            return@withContext JSONObject().put("ok", false).put("error", "File '$path' does not exist.").toString(2)
        }
        val text = file.readText()
        JSONObject().apply {
            put("ok", true)
            put("path", path)
            put("size_bytes", file.length())
            put("content", text.take(12_000))
        }.toString(2)
    }

    suspend fun writeFile(rawPath: String, content: String): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim().ifBlank { "index.html" }
        if (path.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(path) ?: return@withContext missingSafRootError(path)
            if (subPath.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "Specify a filename after saf://${root.id}/").toString(2)
            }
            val treeUri = Uri.parse(root.treeUriString)
            val parentRel = if ('/' in subPath) subPath.substringBeforeLast('/') else ""
            val fileName = subPath.substringAfterLast('/')
            val parentUri = ensureSafDirectory(treeUri, parentRel)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Could not access parent SAF directory.").toString(2)
            val existing = findChildInSafDir(treeUri, parentUri, fileName)
            val targetDocUri = existing ?: DocumentsContract.createDocument(
                appContext.contentResolver,
                parentUri,
                guessMimeType(fileName),
                fileName
            ) ?: return@withContext JSONObject().put("ok", false).put("error", "Failed to create SAF file '$fileName'.").toString(2)

            appContext.contentResolver.openOutputStream(targetDocUri, "wt")?.use { out ->
                out.write(content.toByteArray())
            }
            return@withContext JSONObject().apply {
                put("ok", true)
                put("path", path)
                put("size_bytes", content.toByteArray().size)
            }.toString(2)
        }

        val cleaned = path.trimStart('/').ifBlank { "index.html" }
        val file = resolveWorkspaceFile(cleaned)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$cleaned'").toString(2)
        file.parentFile?.mkdirs()
        file.writeText(content)
        AgentRepository.bumpWorkspaceVersion()

        val previewUrl = "http://127.0.0.1:$port/preview/$cleaned"
        JSONObject().apply {
            put("ok", true)
            put("path", cleaned)
            put("size_bytes", file.length())
            put("preview_url", previewUrl)
        }.toString(2)
    }

    suspend fun createDirectory(rawPath: String): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim()
        if (path.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'path' is required.").toString(2)
        }
        if (path.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(path) ?: return@withContext missingSafRootError(path)
            val treeUri = Uri.parse(root.treeUriString)
            val dirUri = ensureSafDirectory(treeUri, subPath)
            return@withContext if (dirUri != null) {
                JSONObject().put("ok", true).put("created", path).toString(2)
            } else {
                JSONObject().put("ok", false).put("error", "Failed to create SAF directory '$path'.").toString(2)
            }
        }
        val dir = resolveWorkspaceFile(path)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid workspace path '$path'").toString(2)
        val ok = dir.exists() || dir.mkdirs()
        AgentRepository.bumpWorkspaceVersion()
        JSONObject().put("ok", ok).put("created", path).toString(2)
    }

    suspend fun copyFile(sourcePath: String, destPath: String): String = withContext(Dispatchers.IO) {
        val srcBytes = readBytes(sourcePath)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Source file not found or unreadable: $sourcePath").toString(2)
        writeBytes(destPath, srcBytes)
    }

    suspend fun moveFile(sourcePath: String, destPath: String): String = withContext(Dispatchers.IO) {
        val srcBytes = readBytes(sourcePath)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Source file not found or unreadable: $sourcePath").toString(2)
        val writeRes = JSONObject(writeBytes(destPath, srcBytes))
        if (!writeRes.optBoolean("ok", false)) return@withContext writeRes.toString(2)
        val delRes = JSONObject(deleteFile(sourcePath))
        JSONObject().apply {
            put("ok", delRes.optBoolean("ok", false))
            put("moved_from", sourcePath)
            put("moved_to", destPath)
        }.toString(2)
    }

    suspend fun renameFile(rawPath: String, newName: String): String = withContext(Dispatchers.IO) {
        val cleanName = newName.trim().replace("/", "")
        if (cleanName.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'new_name' must be a valid filename.").toString(2)
        }
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return@withContext missingSafRootError(rawPath)
            val treeUri = Uri.parse(root.treeUriString)
            val docUri = findSafDocumentUri(treeUri, subPath)
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF file not found: $rawPath").toString(2)
            val renamed = runCatching { DocumentsContract.renameDocument(appContext.contentResolver, docUri, cleanName) }.getOrNull()
            return@withContext JSONObject().apply {
                put("ok", renamed != null)
                put("path", rawPath)
                put("new_name", cleanName)
            }.toString(2)
        }
        val file = resolveWorkspaceFile(rawPath)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$rawPath'").toString(2)
        if (!file.exists()) return@withContext JSONObject().put("ok", false).put("error", "Not found: $rawPath").toString(2)
        val target = File(file.parentFile, cleanName)
        val ok = file.renameTo(target)
        if (ok) AgentRepository.bumpWorkspaceVersion()
        JSONObject().put("ok", ok).put("new_name", cleanName).toString(2)
    }

    suspend fun deleteFile(rawPath: String): String = withContext(Dispatchers.IO) {
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return@withContext missingSafRootError(rawPath)
            val treeUri = Uri.parse(root.treeUriString)
            val docUri = findSafDocumentUri(treeUri, subPath)
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF path not found: $rawPath").toString(2)
            val ok = runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, docUri) }.getOrDefault(false)
            return@withContext JSONObject().put("ok", ok).put("deleted", rawPath).toString(2)
        }
        val file = resolveWorkspaceFile(rawPath)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$rawPath'").toString(2)
        val ok = file.exists() && file.deleteRecursively()
        if (ok) AgentRepository.bumpWorkspaceVersion()
        JSONObject().put("ok", ok).put("deleted", rawPath).toString(2)
    }

    private suspend fun readBytes(rawPath: String): ByteArray? {
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return null
            val treeUri = Uri.parse(root.treeUriString)
            val docUri = findSafDocumentUri(treeUri, subPath) ?: return null
            return runCatching { appContext.contentResolver.openInputStream(docUri)?.use { it.readBytes() } }.getOrNull()
        }
        val file = resolveWorkspaceFile(rawPath) ?: return null
        return if (file.exists() && file.isFile) runCatching { file.readBytes() }.getOrNull() else null
    }

    private suspend fun writeBytes(rawPath: String, bytes: ByteArray): String {
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return missingSafRootError(rawPath)
            val treeUri = Uri.parse(root.treeUriString)
            val parentRel = if ('/' in subPath) subPath.substringBeforeLast('/') else ""
            val fileName = subPath.substringAfterLast('/')
            val parentUri = ensureSafDirectory(treeUri, parentRel)
                ?: return JSONObject().put("ok", false).put("error", "Could not access destination SAF directory.").toString(2)
            val targetDocUri = findChildInSafDir(treeUri, parentUri, fileName)
                ?: DocumentsContract.createDocument(appContext.contentResolver, parentUri, guessMimeType(fileName), fileName)
                ?: return JSONObject().put("ok", false).put("error", "Failed to create SAF file '$fileName'.").toString(2)
            appContext.contentResolver.openOutputStream(targetDocUri, "wt")?.use { it.write(bytes) }
            return JSONObject().put("ok", true).put("path", rawPath).put("size_bytes", bytes.size).toString(2)
        }
        val cleaned = rawPath.trimStart('/')
        val file = resolveWorkspaceFile(cleaned)
            ?: return JSONObject().put("ok", false).put("error", "Invalid destination path '$rawPath'").toString(2)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        AgentRepository.bumpWorkspaceVersion()
        return JSONObject().apply {
            put("ok", true)
            put("path", cleaned)
            put("size_bytes", bytes.size)
            put("preview_url", "http://127.0.0.1:$port/preview/$cleaned")
        }.toString(2)
    }

    private fun findSafDocumentUri(treeUri: Uri, subPath: String): Uri? {
        var curUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        for (seg in segments) {
            curUri = findChildInSafDir(treeUri, curUri, seg) ?: return null
        }
        return curUri
    }

    private fun ensureSafDirectory(treeUri: Uri, subPath: String): Uri? {
        var curUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        for (seg in segments) {
            val next = findChildInSafDir(treeUri, curUri, seg)
                ?: DocumentsContract.createDocument(
                    appContext.contentResolver,
                    curUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    seg
                )
            curUri = next ?: return null
        }
        return curUri
    }

    private fun findChildInSafDir(treeUri: Uri, dirUri: Uri, name: String): Uri? {
        val dirDocId = DocumentsContract.getDocumentId(dirUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
        appContext.contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val displayName = c.getString(1) ?: continue
                if (displayName.equals(name, ignoreCase = true)) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
        return null
    }

    private fun guessMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "json" -> "application/json"
        "md", "txt" -> "text/plain"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "application/octet-stream"
    }

    private suspend fun missingSafRootError(path: String): String {
        val roots = getGrantedRootsOnce().map { "saf://${it.id}/" }
        return JSONObject().apply {
            put("ok", false)
            put(
                "error",
                "No user-granted SAF folder matches '$path'. Granted folders: ${if (roots.isEmpty()) "none" else roots.joinToString()}. Ask the user to tap 'Grant Folder (SAF)' in the Control Hub."
            )
            put("requires_permission", "STORAGE_SAF")
        }.toString(2)
    }

    companion object {
        private val KEY_SAF_ROOTS = stringPreferencesKey("saf_roots_json")
    }
}
