package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "provider_configs")
data class ProviderConfigEntity(
    @PrimaryKey val id: String,
    val name: String,
    val shortTag: String,
    val baseUrl: String,
    val apiKey: String = "",
    val apiFormat: String = "OPENAI", // OPENAI | ANTHROPIC | GEMINI
    val defaultModelId: String,
    val availableModelsCsv: String,
    val mappedTier: String = "sonnet", // opus | sonnet | haiku | default
    val isEnabled: Boolean = true,
    val isFreeTier: Boolean = true,
    val signupHint: String = "",
    val sortOrder: Int = 0
)

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val modelId: String,
    val providerId: String,
    val systemPrompt: String = "You are a concise, expert software engineer.",
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String, // user | assistant
    val content: String,
    val thinkingText: String = "",
    val attachedFilesJson: String = "[]",
    val modelUsed: String = "",
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "repo_bookmarks")
data class RepoBookmarkEntity(
    @PrimaryKey val id: String, // "owner/repo"
    val owner: String,
    val repo: String,
    val defaultBranch: String = "main",
    val description: String = "",
    val lastVisitedAt: Long = System.currentTimeMillis()
)
