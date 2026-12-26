package com.example.agent.intelligence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface IntelligenceDao {

    // --- Graph Nodes ---
    @Query("SELECT * FROM graph_nodes ORDER BY pinned DESC, confidence DESC, lastActivatedMs DESC")
    fun observeNodes(): Flow<List<GraphNodeEntity>>

    @Query("SELECT * FROM graph_nodes")
    suspend fun getAllNodesOnce(): List<GraphNodeEntity>

    @Query("SELECT * FROM graph_nodes WHERE id = :id LIMIT 1")
    suspend fun getNodeById(id: String): GraphNodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNode(node: GraphNodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNodes(nodes: List<GraphNodeEntity>)

    @Query("DELETE FROM graph_nodes WHERE id = :id")
    suspend fun deleteNodeById(id: String)

    @Query("SELECT COUNT(*) FROM graph_nodes")
    suspend fun countNodes(): Int

    // --- Graph Edges ---
    @Query("SELECT * FROM graph_edges ORDER BY weight DESC, evidenceCount DESC")
    fun observeEdges(): Flow<List<GraphEdgeEntity>>

    @Query("SELECT * FROM graph_edges")
    suspend fun getAllEdgesOnce(): List<GraphEdgeEntity>

    @Query("SELECT * FROM graph_edges WHERE fromNodeId = :fromId AND toNodeId = :toId AND relation = :relation LIMIT 1")
    suspend fun findEdge(fromId: String, toId: String, relation: String): GraphEdgeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdge(edge: GraphEdgeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdges(edges: List<GraphEdgeEntity>)

    @Query("DELETE FROM graph_edges WHERE fromNodeId = :nodeId OR toNodeId = :nodeId")
    suspend fun deleteEdgesForNode(nodeId: String)

    @Query("SELECT COUNT(*) FROM graph_edges")
    suspend fun countEdges(): Int

    // --- Trainer Drills ---
    @Query("SELECT * FROM trainer_drills ORDER BY createdAtMs DESC LIMIT 80")
    fun observeRecentDrills(): Flow<List<TrainerDrillEntity>>

    @Query("SELECT * FROM trainer_drills ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecentDrillsOnce(limit: Int = 50): List<TrainerDrillEntity>

    @Query("SELECT COUNT(*) FROM trainer_drills WHERE createdAtMs >= :sinceMs")
    suspend fun countDrillsSince(sinceMs: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDrill(drill: TrainerDrillEntity)

    // --- Growth Snapshots ---
    @Query("SELECT * FROM growth_snapshots ORDER BY timestampMs ASC LIMIT 120")
    fun observeGrowthSnapshots(): Flow<List<GrowthSnapshotEntity>>

    @Query("SELECT * FROM growth_snapshots ORDER BY timestampMs DESC LIMIT 1")
    suspend fun getLatestSnapshot(): GrowthSnapshotEntity?

    @Query("SELECT * FROM growth_snapshots ORDER BY timestampMs ASC LIMIT 120")
    suspend fun getAllSnapshotsOnce(): List<GrowthSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGrowthSnapshot(snapshot: GrowthSnapshotEntity)

    // --- Sub-Agent Runs ---
    @Query("SELECT * FROM sub_agent_runs ORDER BY createdAtMs DESC LIMIT 60")
    fun observeSubAgentRuns(): Flow<List<SubAgentRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubAgentRun(run: SubAgentRunEntity)

    // --- Reset / Maintenance ---
    @Query("DELETE FROM graph_edges")
    suspend fun clearEdges()

    @Query("DELETE FROM graph_nodes")
    suspend fun clearNodes()

    @Query("DELETE FROM trainer_drills")
    suspend fun clearDrills()

    @Query("DELETE FROM growth_snapshots")
    suspend fun clearSnapshots()

    @Query("DELETE FROM sub_agent_runs")
    suspend fun clearSubAgentRuns()
}
