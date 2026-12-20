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
            availableModelsCsv = "openai-fast,openai,openai-reasoning,openai/gpt-6.2-sol,openai/gpt-6-luna,openai/gpt-5.4-nano,openai/gpt-5-nano,gpt-oss-20b",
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
            defaultModelId = "deepseek-v4.1-flash-free",
            availableModelsCsv = "deepseek-v4.1-flash-free,big-pickle,hy4-flash-free,mimo-v2.6-flash-free,nemotron-3.5-lightning-free,flint-v1.1-free,subq-savant-1.4-free,tidepool-alpha-free,iceman-free,glm-5.3-flash,minimax-m3.1-flash",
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
            availableModelsCsv = "openrouter/free,nvidia/nemotron-3-ultra-550b-a55b:free,nvidia/nemotron-3.5-super-vl:free,nvidia/nemotron-3.5-lightning:free,nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free,google/gemma-4-31b-it:free,google/gemma-4-26b-a4b-it:free,z-ai/glm-5.3:free,z-ai/glm-latest:free,meta/muse-ember-1.1:free,recursive/flint-v1.1:free,recursive/flint-latest:free,qwen/qwen3.6-plus:free,qwen/qwen3-coder:free,liquid/lfm-3-1.7b:free",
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
            availableModelsCsv = "deepseek-ai/deepseek-v4.1-flash,nvidia/nemotron-3.5-super-vl-120b-a12b,nvidia/nemotron-3.5-lightning-30b-a3b,nvidia/nemotron-3-ultra-550b-a55b,deepseek-ai/deepseek-v4-flash,deepseek-ai/deepseek-v4-pro,qwen/qwen4-35b-a3b,meta/llama-3.1-70b-instruct,meta/llama-3.1-8b-instruct,meta/llama-3.2-3b-instruct",
            mappedTier = "opus",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free serverless endpoints at build.nvidia.com (tap Sync to load exact IDs enabled for your key)",
            sortOrder = 1
        ),
        ProviderConfigEntity(
            id = "groq",
            name = "Groq LPU",
            shortTag = "GROQ",
            baseUrl = "https://api.groq.com/openai/v1",
            apiFormat = "OPENAI",
            defaultModelId = "openai/gpt-oss-120b",
            availableModelsCsv = "openai/gpt-oss-120b,openai/gpt-oss-20b,qwen/qwen3.8-27b,llama-3.3-70b-versatile,llama-3.1-8b-instant",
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
            availableModelsCsv = "gpt-oss-120b,qwen-3.8-27b,inkling-2-small",
            mappedTier = "haiku",
            isEnabled = true,
            isFreeTier = true,
            signupHint = "Free shared inference tier at cloud.cerebras.ai (3 active models)",
            sortOrder = 3
        ),
        ProviderConfigEntity(
            id = "google_aistudio",
            name = "Google AI Studio",
            shortTag = "GEM",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiFormat = "OPENAI",
            defaultModelId = "gemini-3.8-flash",
            availableModelsCsv = "gemini-3.8-flash,gemini-4-carbon,gemini-4-neon,gemini-4-hydrogen,gemini-3.6-flash,gemini-3.5-flash-lite,gemini-3.1-flash-lite,gemma-4-31b-it,gemma-4-26b-a4b-it-maas",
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
            defaultModelId = "deepseek-flash",
            availableModelsCsv = "deepseek-flash,deepseek-v4-pro",
            mappedTier = "opus",
            isEnabled = true,
            isFreeTier = false,
            signupHint = "Paid API key from platform.deepseek.com (DeepSeek V4.1 Flash & V4 Pro)",
            sortOrder = 5
        ),
        ProviderConfigEntity(
            id = "mistral",
            name = "Mistral La Plateforme",
            shortTag = "MST",
            baseUrl = "https://api.mistral.ai/v1",
            apiFormat = "OPENAI",
            defaultModelId = "mistral-large-4",
            availableModelsCsv = "mistral-large-4,mistral-small-latest,mistral-small-2603",
            mappedTier = "sonnet",
            isEnabled = true,
            isFreeTier = false,
            signupHint = "Pay-as-you-go API at console.mistral.ai (Mistral Large 4 & Small 4)",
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
            availableModelsCsv = "qwen3.5:9b,qwen3.8:27b,qwen3-coder:30b,devstral-small-2:24b,gemma4:12b,gemma4:31b",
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
