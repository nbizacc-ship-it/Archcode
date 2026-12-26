package com.example.agent.intelligence

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Isolated local Room database dedicated solely to ArchCode's Intelligence System:
 * trainer drill history, error guards, growing reasoning & pattern-matching graph,
 * growth trend snapshots, and parallel sub-agent execution logs.
 *
 * Kept separate from `archcode_database.db` (chats/providers/keys) so it can grow,
 * export, prune, or reset independently without affecting user data.
 */
@Database(
    entities = [
        GraphNodeEntity::class,
        GraphEdgeEntity::class,
        TrainerDrillEntity::class,
        GrowthSnapshotEntity::class,
        SubAgentRunEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AgentIntelligenceDatabase : RoomDatabase() {
    abstract fun intelligenceDao(): IntelligenceDao

    companion object {
        const val DB_NAME = "agent_intelligence.db"

        @Volatile
        private var INSTANCE: AgentIntelligenceDatabase? = null

        fun getInstance(context: Context): AgentIntelligenceDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AgentIntelligenceDatabase::class.java,
                    DB_NAME
                ).build().also { INSTANCE = it }
            }
    }
}
