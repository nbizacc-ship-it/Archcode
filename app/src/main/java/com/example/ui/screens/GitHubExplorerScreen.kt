package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.RepoBookmarkEntity
import com.example.data.network.GitHubTreeItem
import com.example.ui.GitHubUiState
import com.example.ui.theme.LocalRiceTokens

@Composable
fun GitHubExplorerScreen(
    state: GitHubUiState,
    bookmarks: List<RepoBookmarkEntity>,
    githubToken: String,
    onOpenRepoInput: (String) -> Unit,
    onSelectBookmark: (String, String) -> Unit,
    onSelectBranch: (String) -> Unit,
    onOpenItem: (GitHubTreeItem) -> Unit,
    onNavigatePath: (String) -> Unit,
    onNavigateUp: () -> Boolean,
    onAttachFileToChat: () -> Unit,
    onSaveGitHubToken: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    var repoQuery by remember { mutableStateOf("${state.owner}/${state.repo}") }
    var branchMenuExpanded by remember { mutableStateOf(false) }
    var showTokenDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = state.openedFile != null || state.path.isNotEmpty()) {
        onNavigateUp()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Search / Open Repo Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = repoQuery,
                onValueChange = { repoQuery = it },
                placeholder = { Text("owner/repo or GitHub URL", fontFamily = tokens.codeFont, fontSize = 12.sp) },
                singleLine = true,
                shape = shape,
                modifier = Modifier
                    .weight(1f)
                    .testTag("github_repo_input")
            )
            IconButton(
                onClick = { onOpenRepoInput(repoQuery) },
                modifier = Modifier
                    .size(48.dp)
                    .clip(shape)
                    .background(tokens.accent)
                    .testTag("github_open_button")
            ) {
                Icon(Icons.Default.Search, contentDescription = "Load repository", tint = tokens.background)
            }
            IconButton(
                onClick = { showTokenDialog = true },
                modifier = Modifier
                    .size(48.dp)
                    .clip(shape)
                    .background(tokens.surface)
                    .border(1.dp, if (githubToken.isNotBlank()) tokens.statusGreen else tokens.border, shape)
            ) {
                Icon(
                    Icons.Default.Key,
                    contentDescription = "GitHub token",
                    tint = if (githubToken.isNotBlank()) tokens.statusGreen else tokens.textMuted
                )
            }
        }

        // Quick Bookmarks Strip
        if (bookmarks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                bookmarks.forEach { b ->
                    val active = b.owner.equals(state.owner, true) && b.repo.equals(state.repo, true)
                    Text(
                        text = "${b.owner}/${b.repo}",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = if (active) tokens.accent else tokens.textMuted,
                        modifier = Modifier
                            .clip(shape)
                            .background(if (active) tokens.accent.copy(alpha = 0.14f) else tokens.surface)
                            .border(1.dp, if (active) tokens.accent else tokens.border, shape)
                            .clickable {
                                repoQuery = "${b.owner}/${b.repo}"
                                onSelectBookmark(b.owner, b.repo)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Repo Header + Branch + Breadcrumbs
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.surface)
                .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.openedFile != null || state.path.isNotEmpty()) {
                        IconButton(onClick = { onNavigateUp() }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back up", tint = tokens.accent, modifier = Modifier.size(18.dp))
                        }
                    }
                    Column {
                        Text(
                            text = "${state.owner}/${state.repo}",
                            fontFamily = tokens.uiFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        state.meta?.let { m ->
                            Text(
                                text = "★ ${m.stars} · ${m.language}",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.secondaryAccent
                            )
                        }
                    }
                }

                Box {
                    Text(
                        text = "⎇ ${state.branch} ▾",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.accent,
                        modifier = Modifier
                            .clip(shape)
                            .background(tokens.surfaceAlt)
                            .border(1.dp, tokens.border, shape)
                            .clickable { branchMenuExpanded = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    DropdownMenu(
                        expanded = branchMenuExpanded,
                        onDismissRequest = { branchMenuExpanded = false }
                    ) {
                        state.branches.forEach { br ->
                            DropdownMenuItem(
                                text = { Text(br, fontFamily = tokens.codeFont, fontSize = 12.sp) },
                                onClick = {
                                    branchMenuExpanded = false
                                    onSelectBranch(br)
                                }
                            )
                        }
                    }
                }
            }

            // Breadcrumbs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "root",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.sp,
                    color = tokens.accent,
                    modifier = Modifier.clickable { onNavigatePath("") }
                )
                val parts = state.path.split("/").filter { it.isNotEmpty() }
                var acc = ""
                parts.forEach { seg ->
                    acc = if (acc.isEmpty()) seg else "$acc/$seg"
                    val target = acc
                    Text("/", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                    Text(
                        text = seg,
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.accent,
                        modifier = Modifier.clickable { onNavigatePath(target) }
                    )
                }
                state.openedFile?.let { file ->
                    Text("/", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.textMuted)
                    Text(file.name, fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.secondaryAccent)
                }
            }
        }

        if (state.error != null) {
            Text(
                text = state.error,
                fontFamily = tokens.codeFont,
                fontSize = 11.5.sp,
                color = tokens.statusRed
            )
        }

        if (state.isLoading) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = tokens.accent)
            }
        } else if (state.openedFile != null) {
            // Code File Viewer + Attach to Chat Button
            val file = state.openedFile
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surface)
                    .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(tokens.surfaceAlt)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${file.path} (${file.sizeBytes} B)",
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        color = tokens.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!file.isBinary) {
                        Button(
                            onClick = onAttachFileToChat,
                            shape = shape,
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.background),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("attach_file_button")
                        ) {
                            Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Attach to Chat", fontFamily = tokens.codeFont, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                val lines = remember(file.text) { file.text.lines() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Column {
                        lines.forEachIndexed { idx, line ->
                            Row {
                                Text(
                                    text = "${(idx + 1).toString().padStart(4, ' ')} │ ",
                                    fontFamily = tokens.codeFont,
                                    fontSize = (11.5f * tokens.fontScale).sp,
                                    color = tokens.textMuted
                                )
                                Text(
                                    text = line,
                                    fontFamily = tokens.codeFont,
                                    fontSize = (11.5f * tokens.fontScale).sp,
                                    color = tokens.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Directory Tree List
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.items.distinctBy { it.path }, key = { it.path }) { item ->
                    val isDir = item.type == "dir"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(tokens.surface)
                            .then(if (tokens.borderWidth > 0.dp) Modifier.border(tokens.borderWidth, tokens.border, shape) else Modifier)
                            .clickable { onOpenItem(item) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isDir) Icons.Default.Folder else Icons.Default.Description,
                                contentDescription = if (isDir) "Folder" else "File",
                                tint = if (isDir) tokens.accent else tokens.secondaryAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = item.name,
                                fontFamily = tokens.codeFont,
                                fontSize = 12.5.sp,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isDir) {
                            Text(
                                text = "${(item.size / 1024f).let { if (it < 1f) "${item.size}B" else "${String.format(java.util.Locale.US, "%.1f", it)}KB" }}",
                                fontFamily = tokens.codeFont,
                                fontSize = 10.5.sp,
                                color = tokens.textMuted
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTokenDialog) {
        var patDraft by remember { mutableStateOf(githubToken) }
        AlertDialog(
            onDismissRequest = { showTokenDialog = false },
            containerColor = tokens.surface,
            title = { Text("GitHub Personal Access Token", fontFamily = tokens.uiFont, color = tokens.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Optional: raises API rate limit from 60/hr to 5000/hr and enables private repo browsing.",
                        fontFamily = tokens.uiFont,
                        fontSize = 12.sp,
                        color = tokens.textMuted
                    )
                    OutlinedTextField(
                        value = patDraft,
                        onValueChange = { patDraft = it },
                        label = { Text("ghp_...", fontFamily = tokens.codeFont, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSaveGitHubToken(patDraft.trim())
                    showTokenDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showTokenDialog = false }) { Text("Cancel") }
            }
        )
    }
}
