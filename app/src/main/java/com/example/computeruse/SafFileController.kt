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
import java.io.Reader
import java.net.URLEncoder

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
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            return@withContext runCatching {
                val parentDocUri = findSafDocumentUri(treeUri, subPath)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "SAF path not found: $path").toString(2)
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
                JSONObject().apply {
                    put("ok", true)
                    put("root", "saf://${root.id}")
                    put("count", arr.length())
                    put("entries", arr)
                }.toString(2)
            }.getOrElse { ex ->
                JSONObject().put("ok", false).put("error", "SAF list failed (${ex.javaClass.simpleName}): ${ex.message ?: "permission revoked or inaccessible"}").toString(2)
            }
        }

        val targetDir = resolveWorkspaceFile(path)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid workspace path '$path'").toString(2)
        val safRoots = getGrantedRootsOnce()
        val entries = JSONArray()

        val rootCanonical = workspaceDir.canonicalFile
        if (targetDir == rootCanonical) {
            rootCanonical.walkTopDown()
                .filter { it != rootCanonical }
                .take(80)
                .forEach { file ->
                    val rel = relativeWorkspacePath(rootCanonical, file)
                    entries.put(JSONObject().apply {
                        put("name", file.name)
                        put("path", rel)
                        put("is_directory", file.isDirectory)
                        put("size_bytes", if (file.isFile) file.length() else 0L)
                        if (file.isFile) put("preview_url", "http://127.0.0.1:$port/preview/${encodePreviewPath(rel)}")
                    })
                }
        } else if (targetDir.exists() && targetDir.isDirectory) {
            targetDir.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { child ->
                val rel = relativeWorkspacePath(rootCanonical, child)
                entries.put(JSONObject().apply {
                    put("name", child.name)
                    put("path", rel)
                    put("is_directory", child.isDirectory)
                    put("size_bytes", if (child.isFile) child.length() else 0L)
                    if (child.isFile) put("preview_url", "http://127.0.0.1:$port/preview/${encodePreviewPath(rel)}")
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
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            return@withContext runCatching {
                val docUri = findSafDocumentUri(treeUri, subPath)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "SAF file not found: $path").toString(2)
                val readPair = appContext.contentResolver.openInputStream(docUri)?.bufferedReader()?.use { reader ->
                    readBoundedText(reader, MAX_READ_CHARS)
                } ?: return@runCatching JSONObject().put("ok", false).put("error", "Unable to read SAF file: $path").toString(2)
                val (text, truncated) = readPair
                JSONObject().apply {
                    put("ok", true)
                    put("path", path)
                    put("size_bytes", text.toByteArray().size)
                    put("truncated", truncated)
                    put("content", text)
                }.toString(2)
            }.getOrElse { ex ->
                JSONObject().put("ok", false).put("error", "Unable to read SAF file (${ex.javaClass.simpleName}): ${ex.message ?: path}").toString(2)
            }
        }

        val file = resolveWorkspaceFile(path)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid workspace path '$path'").toString(2)
        if (!file.exists() || !file.isFile) {
            return@withContext JSONObject().put("ok", false).put("error", "File '$path' does not exist.").toString(2)
        }
        runCatching {
            val (text, truncated) = file.bufferedReader().use { readBoundedText(it, MAX_READ_CHARS) }
            JSONObject().apply {
                put("ok", true)
                put("path", path)
                put("size_bytes", file.length())
                put("truncated", truncated)
                put("content", text)
            }.toString(2)
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Unable to read '$path' (${ex.javaClass.simpleName}): ${ex.message ?: "I/O error"}").toString(2)
        }
    }

    suspend fun writeFile(rawPath: String, content: String): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim().ifBlank { "index.html" }
        if (path.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(path) ?: return@withContext missingSafRootError(path)
            if (subPath.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "Specify a filename after saf://${root.id}/").toString(2)
            }
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            return@withContext runCatching {
                val parentRel = if ('/' in subPath) subPath.substringBeforeLast('/') else ""
                val fileName = subPath.substringAfterLast('/')
                val parentUri = ensureSafDirectory(treeUri, parentRel)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "Could not access parent SAF directory.").toString(2)
                val existing = findChildInSafDir(treeUri, parentUri, fileName)
                val targetDocUri = existing ?: DocumentsContract.createDocument(
                    appContext.contentResolver,
                    parentUri,
                    guessMimeType(fileName),
                    fileName
                ) ?: return@runCatching JSONObject().put("ok", false).put("error", "Failed to create SAF file '$fileName'.").toString(2)

                val outStream = appContext.contentResolver.openOutputStream(targetDocUri, "wt")
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "Failed to open SAF output stream for '$fileName'.").toString(2)
                val bytes = content.toByteArray()
                outStream.use { out -> out.write(bytes) }
                JSONObject().apply {
                    put("ok", true)
                    put("path", path)
                    put("size_bytes", bytes.size)
                }.toString(2)
            }.getOrElse { ex ->
                JSONObject().put("ok", false).put("error", "SAF write failed (${ex.javaClass.simpleName}): ${ex.message ?: "permission revoked or storage full"}").toString(2)
            }
        }

        val cleaned = path.trimStart('/').ifBlank { "index.html" }
        val file = resolveWorkspaceFile(cleaned)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$cleaned'").toString(2)
        if (file == workspaceDir.canonicalFile) {
            return@withContext JSONObject().put("ok", false).put("error", "Cannot overwrite workspace root directory.").toString(2)
        }
        return@withContext runCatching {
            file.parentFile?.mkdirs()
            file.writeText(content)
            AgentRepository.bumpWorkspaceVersion()
            val previewUrl = "http://127.0.0.1:$port/preview/${encodePreviewPath(cleaned)}"
            JSONObject().apply {
                put("ok", true)
                put("path", cleaned)
                put("size_bytes", file.length())
                put("preview_url", previewUrl)
            }.toString(2)
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Write failed (${ex.javaClass.simpleName}): ${ex.message ?: "I/O error"}").toString(2)
        }
    }

    suspend fun createDirectory(rawPath: String): String = withContext(Dispatchers.IO) {
        val path = rawPath.trim()
        if (path.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "'path' is required.").toString(2)
        }
        if (path.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(path) ?: return@withContext missingSafRootError(path)
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            val dirUri = runCatching { ensureSafDirectory(treeUri, subPath) }.getOrNull()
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
        if (areSameTarget(sourcePath, destPath)) {
            return@withContext JSONObject().apply {
                put("ok", true)
                put("moved_from", sourcePath)
                put("moved_to", destPath)
                put("noop", true)
            }.toString(2)
        }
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
        val cleanName = newName.trim()
        if (!isValidSingleFileName(cleanName)) {
            return@withContext JSONObject().put("ok", false).put("error", "'new_name' must be a valid single filename without path separators.").toString(2)
        }
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return@withContext missingSafRootError(rawPath)
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            val docUri = runCatching { findSafDocumentUri(treeUri, subPath) }.getOrNull()
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF file not found: $rawPath").toString(2)
            val renamed = runCatching { DocumentsContract.renameDocument(appContext.contentResolver, docUri, cleanName) }.getOrNull()
            return@withContext JSONObject().apply {
                put("ok", renamed != null)
                put("path", rawPath)
                put("new_name", cleanName)
            }.toString(2)
        }
        if (isWorkspaceRootPath(rawPath)) {
            return@withContext JSONObject().put("ok", false).put("error", "Cannot rename workspace root.").toString(2)
        }
        val file = resolveWorkspaceFile(rawPath)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$rawPath'").toString(2)
        val rootCanonical = workspaceDir.canonicalFile
        if (file == rootCanonical) {
            return@withContext JSONObject().put("ok", false).put("error", "Cannot rename workspace root.").toString(2)
        }
        if (!file.exists()) return@withContext JSONObject().put("ok", false).put("error", "Not found: $rawPath").toString(2)
        val parentDir = file.parentFile ?: return@withContext JSONObject().put("ok", false).put("error", "Missing parent directory.").toString(2)
        val target = File(parentDir, cleanName).canonicalFile
        if (!target.path.startsWith(rootCanonical.path + File.separator)) {
            return@withContext JSONObject().put("ok", false).put("error", "Target filename escapes workspace.").toString(2)
        }
        if (target == file.canonicalFile) {
            return@withContext JSONObject().put("ok", true).put("new_name", cleanName).put("noop", true).toString(2)
        }
        if (target.exists()) {
            return@withContext JSONObject().put("ok", false).put("error", "A file or folder named '$cleanName' already exists.").toString(2)
        }
        val ok = runCatching { file.renameTo(target) }.getOrDefault(false)
        if (ok) AgentRepository.bumpWorkspaceVersion()
        JSONObject().put("ok", ok).put("new_name", cleanName).toString(2)
    }

    suspend fun deleteFile(rawPath: String): String = withContext(Dispatchers.IO) {
        val trimmed = rawPath.trim()
        if (trimmed.isBlank() || isWorkspaceRootPath(trimmed)) {
            return@withContext JSONObject().put("ok", false).put("error", "Cannot delete workspace root or empty path.").toString(2)
        }
        if (trimmed.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(trimmed) ?: return@withContext missingSafRootError(trimmed)
            if (subPath.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "Cannot delete granted SAF root folder.").toString(2)
            }
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            val docUri = runCatching { findSafDocumentUri(treeUri, subPath) }.getOrNull()
                ?: return@withContext JSONObject().put("ok", false).put("error", "SAF path not found: $trimmed").toString(2)
            val ok = runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, docUri) }.getOrDefault(false)
            return@withContext JSONObject().put("ok", ok).put("deleted", trimmed).toString(2)
        }
        val file = resolveWorkspaceFile(trimmed)
            ?: return@withContext JSONObject().put("ok", false).put("error", "Invalid path '$trimmed'").toString(2)
        if (file == workspaceDir.canonicalFile) {
            return@withContext JSONObject().put("ok", false).put("error", "Cannot delete workspace root directory.").toString(2)
        }
        val ok = runCatching { file.exists() && file.deleteRecursively() }.getOrDefault(false)
        if (ok) AgentRepository.bumpWorkspaceVersion()
        JSONObject().put("ok", ok).put("deleted", trimmed).toString(2)
    }

    private suspend fun areSameTarget(sourcePath: String, destPath: String): Boolean {
        val src = sourcePath.trim()
        val dst = destPath.trim()
        if (src.isBlank() || dst.isBlank()) return false
        if (src.startsWith("saf://") && dst.startsWith("saf://")) {
            val s = resolveSafTarget(src) ?: return false
            val d = resolveSafTarget(dst) ?: return false
            return s.first.treeUriString == d.first.treeUriString && s.second.equals(d.second, ignoreCase = false)
        }
        if (src.startsWith("saf://") || dst.startsWith("saf://")) return false
        val srcFile = resolveWorkspaceFile(src) ?: return false
        val dstFile = resolveWorkspaceFile(dst) ?: return false
        return srcFile == dstFile
    }

    private suspend fun readBytes(rawPath: String): ByteArray? {
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return null
            val treeUri = parseSafUriOrNull(root.treeUriString) ?: return null
            val docUri = runCatching { findSafDocumentUri(treeUri, subPath) }.getOrNull() ?: return null
            return runCatching { appContext.contentResolver.openInputStream(docUri)?.use { it.readBytes() } }.getOrNull()
        }
        val file = resolveWorkspaceFile(rawPath) ?: return null
        return if (file.exists() && file.isFile) runCatching { file.readBytes() }.getOrNull() else null
    }

    private suspend fun writeBytes(rawPath: String, bytes: ByteArray): String {
        if (rawPath.startsWith("saf://")) {
            val (root, subPath) = resolveSafTarget(rawPath) ?: return missingSafRootError(rawPath)
            if (subPath.isBlank()) {
                return JSONObject().put("ok", false).put("error", "Specify a filename after saf://${root.id}/").toString(2)
            }
            val treeUri = parseSafUriOrNull(root.treeUriString)
                ?: return JSONObject().put("ok", false).put("error", "Invalid SAF tree URI for '${root.id}'.").toString(2)
            return runCatching {
                val parentRel = if ('/' in subPath) subPath.substringBeforeLast('/') else ""
                val fileName = subPath.substringAfterLast('/')
                val parentUri = ensureSafDirectory(treeUri, parentRel)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "Could not access destination SAF directory.").toString(2)
                val targetDocUri = findChildInSafDir(treeUri, parentUri, fileName)
                    ?: DocumentsContract.createDocument(appContext.contentResolver, parentUri, guessMimeType(fileName), fileName)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "Failed to create SAF file '$fileName'.").toString(2)
                val outStream = appContext.contentResolver.openOutputStream(targetDocUri, "wt")
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "Failed to open SAF output stream for '$fileName'.").toString(2)
                outStream.use { it.write(bytes) }
                JSONObject().put("ok", true).put("path", rawPath).put("size_bytes", bytes.size).toString(2)
            }.getOrElse { ex ->
                JSONObject().put("ok", false).put("error", "SAF write failed (${ex.javaClass.simpleName}): ${ex.message ?: "permission revoked or storage full"}").toString(2)
            }
        }
        val cleaned = rawPath.trimStart('/')
        if (cleaned.isBlank() || isWorkspaceRootPath(cleaned)) {
            return JSONObject().put("ok", false).put("error", "Invalid destination path '$rawPath'").toString(2)
        }
        val file = resolveWorkspaceFile(cleaned)
            ?: return JSONObject().put("ok", false).put("error", "Invalid destination path '$rawPath'").toString(2)
        if (file == workspaceDir.canonicalFile) {
            return JSONObject().put("ok", false).put("error", "Invalid destination path '$rawPath'").toString(2)
        }
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            AgentRepository.bumpWorkspaceVersion()
            JSONObject().apply {
                put("ok", true)
                put("path", cleaned)
                put("size_bytes", bytes.size)
                put("preview_url", "http://127.0.0.1:$port/preview/${encodePreviewPath(cleaned)}")
            }.toString(2)
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Write failed (${ex.javaClass.simpleName}): ${ex.message ?: "I/O error"}").toString(2)
        }
    }

    private fun parseSafUriOrNull(uriString: String): Uri? = runCatching {
        val parsed = Uri.parse(uriString)
        if (parsed.scheme.isNullOrBlank()) null else parsed
    }.getOrNull()

    private fun relativeWorkspacePath(rootCanonical: File, target: File): String {
        val prefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separator
        val raw = if (target.canonicalPath.startsWith(prefix)) {
            target.canonicalPath.removePrefix(prefix)
        } else {
            target.canonicalPath.removePrefix(rootCanonical.path).trimStart(File.separatorChar)
        }
        return raw.replace(File.separatorChar, '/')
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
        internal const val MAX_READ_CHARS = 12_000

        internal fun isWorkspaceRootPath(rawPath: String): Boolean {
            val normalized = rawPath.trim().replace('\\', '/').trim('/')
            return normalized.isEmpty() || normalized == "."
        }

        internal fun isValidSingleFileName(name: String): Boolean {
            val trimmed = name.trim()
            if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return false
            if ('/' in trimmed || '\\' in trimmed || '\u0000' in trimmed) return false
            return true
        }

        internal fun encodePreviewPath(relativePath: String): String {
            return relativePath.trimStart('/').split('/')
                .filter { it.isNotEmpty() }
                .joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
        }

        internal fun readBoundedText(reader: Reader, maxChars: Int = MAX_READ_CHARS): Pair<String, Boolean> {
            val limit = maxChars.coerceAtLeast(1)
            val sb = StringBuilder(limit.coerceAtMost(4096))
            val buf = CharArray(2048)
            var remaining = limit + 1
            while (remaining > 0) {
                val toRead = buf.size.coerceAtMost(remaining)
                val n = reader.read(buf, 0, toRead)
                if (n <= 0) break
                sb.append(buf, 0, n)
                remaining -= n
            }
            val truncated = sb.length > limit
            val text = if (truncated) sb.substring(0, limit) else sb.toString()
            return text to truncated
        }
    }
}
