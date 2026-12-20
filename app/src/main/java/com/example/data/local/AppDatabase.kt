package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProviderConfigEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        RepoBookmarkEntity::class,
        AgentTaskEntity::class,
        ToolExecutionLogEntity::class,
        TaskCheckpointEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun providerConfigDao(): ProviderConfigDao
    abstract fun chatDao(): ChatDao
    abstract fun repoBookmarkDao(): RepoBookmarkDao
    abstract fun taskDao(): TaskDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_tasks` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `goal` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `currentStep` INTEGER NOT NULL,
                        `maxSteps` INTEGER NOT NULL,
                        `reasoningSummary` TEXT NOT NULL,
                        `lastAction` TEXT NOT NULL,
                        `finalReport` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_execution_logs` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `taskId` TEXT,
                        `stepIndex` INTEGER NOT NULL,
                        `toolName` TEXT NOT NULL,
                        `argsSummary` TEXT NOT NULL,
                        `resultSummary` TEXT NOT NULL,
                        `isError` INTEGER NOT NULL,
                        `requiredApproval` INTEGER NOT NULL,
                        `approved` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `timestampMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_execution_logs_taskId` ON `tool_execution_logs` (`taskId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_execution_logs_timestampMs` ON `tool_execution_logs` (`timestampMs`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_checkpoints` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `taskId` TEXT NOT NULL,
                        `stepIndex` INTEGER NOT NULL,
                        `screenPackage` TEXT NOT NULL,
                        `stateSummary` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        FOREIGN KEY(`taskId`) REFERENCES `agent_tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_checkpoints_taskId` ON `task_checkpoints` (`taskId`)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "archcode_database.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
        }
    }
}

object DefaultRepoSeed {
    fun defaultProviders(): List<ProviderConfigEntity> = listOf(
        ProviderConfigEntity(
            id = "sandbox_gemini",
            name = "Built-in Gemini (Zero-Key)",
            shortTag = "GEM0",
            baseUrl = "firebase://ai_logic",
            apiKey = "zero-key",
            apiFormat = "FIREBASE_AI",
            defaultModelId = "gemini-4-hydrogen",
            availableModelsCsv = "gemini-4-hydrogen,gemini-3.8-flash,gemini-3.6-flash,gemini-3.5-flash-lite,gemini-3.1-flash-lite",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Built-in zero-key Gemini (included in AI Studio APK builds)",
            sortOrder = -2
        ),
        ProviderConfigEntity(
            id = "pollinations",
            name = "Pollinations AI (Zero-Key)",
            shortTag = "FREE",
            baseUrl = "https://text.pollinations.ai/openai",
            apiKey = "zero-key",
            apiFormat = "OPENAI_DIRECT",
            defaultModelId = "openai-fast",
            availableModelsCsv = "openai-fast,openai,openai-reasoning,openai/gpt-5.4-nano,openai/gpt-5-nano,openai/gpt-6-luna,gpt-oss-20b",
            mappedTier = "haiku",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "No API key required; tap Sync to pull live Pollinations free models",
            sortOrder = -1
        ),
        ProviderConfigEntity(
            id = "opencode_zen",
            name = "OpenCode Zen (Console)",
            shortTag = "ZEN",
            baseUrl = "https://opencode.ai/zen/v1",
            apiFormat = "OPENAI",
            defaultModelId = "big-pickle",
            availableModelsCsv = "big-pickle,deepseek-v4.1-flash-free,mimo-v2.5-free,nemotron-3-ultra-free,nemotron-3.5-lightning-free,minimax-m2.5-free,glm-4.7-free,glm-5.3-flash,minimax-m3.1-flash,grok-code",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "OpenCode Zen key (oc_sk_...) via AI Studio Secrets panel (OPENCODE_API_KEY) or opencode.ai/auth",
            sortOrder = 0
        ),
        ProviderConfigEntity(
            id = "openrouter",
            name = "OpenRouter (:free)",
            shortTag = "OR",
            baseUrl = "https://openrouter.ai/api/v1",
            apiFormat = "OPENAI",
            defaultModelId = "openrouter/free",
            availableModelsCsv = "openrouter/free,nvidia/nemotron-3-ultra-550b-a55b:free,nvidia/nemotron-3.5-super-vl:free,nvidia/nemotron-3.5-lightning:free,nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free,google/gemma-4-31b-it:free,google/gemma-4-26b-a4b-it:free,qwen/qwen3.6-plus:free,qwen/qwen3-coder:free,deepseek/deepseek-chat-v3-0324:free,meta-llama/llama-3.3-70b-instruct:free,google/gemma-3-27b-it:free,mistralai/mistral-small-3.1-24b-instruct:free",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free :free models & openrouter/free auto-router at openrouter.ai/keys",
            sortOrder = 0
        ),
        ProviderConfigEntity(
            id = "nvidia_nim",
            name = "NVIDIA NIM",
            shortTag = "NIM",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            apiFormat = "OPENAI",
            defaultModelId = "deepseek-ai/deepseek-v4.1-flash",
            availableModelsCsv = "deepseek-ai/deepseek-v4.1-flash,nvidia/nemotron-3.5-super,nvidia/nemotron-3.5-lightning,nvidia/nemotron-3-ultra-550b-a55b,moonshotai/kimi-k2-instruct,deepseek-ai/deepseek-r1,qwen/qwen2.5-coder-32b-instruct,meta/llama-3.3-70b-instruct",
            mappedTier = "opus",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free serverless prototyping endpoints at build.nvidia.com",
            sortOrder = 1
        ),
        ProviderConfigEntity(
            id = "groq",
            name = "Groq LPU",
            shortTag = "GROQ",
            baseUrl = "https://api.groq.com/openai/v1",
            apiFormat = "OPENAI",
            defaultModelId = "openai/gpt-oss-120b",
            availableModelsCsv = "openai/gpt-oss-120b,openai/gpt-oss-20b,qwen/qwen3.8-27b,qwen/qwen3-32b,llama-3.3-70b-versatile,llama-3.1-8b-instant",
            mappedTier = "haiku",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free LPU inference tier at console.groq.com",
            sortOrder = 2
        ),
        ProviderConfigEntity(
            id = "cerebras",
            name = "Cerebras",
            shortTag = "CBR",
            baseUrl = "https://api.cerebras.ai/v1",
            apiFormat = "OPENAI",
            defaultModelId = "gpt-oss-120b",
            availableModelsCsv = "gpt-oss-120b,qwen-3.8-27b,inkling-2-small,qwen-3-32b,llama-3.3-70b,llama3.1-8b",
            mappedTier = "haiku",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free trial/shared inference tier at cloud.cerebras.ai",
            sortOrder = 3
        ),
        ProviderConfigEntity(
            id = "google_aistudio",
            name = "Google AI Studio",
            shortTag = "GEM",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiFormat = "OPENAI",
            defaultModelId = "gemini-3.8-flash",
            availableModelsCsv = "gemini-3.8-flash,gemini-4-hydrogen,gemini-3.6-flash,gemini-3.5-flash-lite,gemini-3.1-flash-lite,gemma-4-31b-it,gemma-4-26b-a4b-it-maas,gemini-2.5-flash,gemma-3-27b-it",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free tier key at aistudio.google.com/apikey",
            sortOrder = 4
        ),
        ProviderConfigEntity(
            id = "deepseek",
            name = "DeepSeek",
            shortTag = "DS",
            baseUrl = "https://api.deepseek.com/v1",
            apiFormat = "OPENAI",
            defaultModelId = "deepseek-chat",
            availableModelsCsv = "deepseek-chat,deepseek-reasoner",
            mappedTier = "opus",
            isEnabled = true,
            isFreeTier = false,
            signupHint = "Paid API key from platform.deepseek.com",
            sortOrder = 5
        ),
        ProviderConfigEntity(
            id = "mistral",
            name = "Mistral La Plateforme",
            shortTag = "MST",
            baseUrl = "https://api.mistral.ai/v1",
            apiFormat = "OPENAI",
            defaultModelId = "codestral-latest",
            availableModelsCsv = "codestral-latest,codestral-2508,mistral-small-latest,devstral-small-2505",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = false,
            signupHint = "Pay-as-you-go API at console.mistral.ai (free Mistral variants rotate on OpenRouter :free)",
            sortOrder = 6
        ),
        ProviderConfigEntity(
            id = "ollama",
            name = "Ollama Local",
            shortTag = "OLM",
            baseUrl = "http://127.0.0.1:11434/v1",
            apiKey = "ollama",
            apiFormat = "OPENAI",
            defaultModelId = "qwen3.5:9b",
            availableModelsCsv = "qwen3.5:9b,qwen3.8:27b,qwen3-coder:30b,devstral-small-2:24b,gemma4:12b,gemma4:31b,qwen2.5-coder:7b,deepseek-coder-v2:16b,llama3.2:3b",
            mappedTier = "haiku",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Local Termux or LAN Ollama instance (zero key)",
            sortOrder = 7
        )
    )

    fun defaultRepoBookmark(): RepoBookmarkEntity = RepoBookmarkEntity(
        id = "alishahryar1/free-claude-code",
        owner = "alishahryar1",
        repo = "free-claude-code",
        defaultBranch = "main",
        description = "Use Claude Code & coding harnesses with free/local AI providers via local proxy routing"
    )
}
