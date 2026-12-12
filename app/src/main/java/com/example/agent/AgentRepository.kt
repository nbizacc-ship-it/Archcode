package com.example.agent

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val Context.agentDataStore: DataStore<Preferences> by preferencesDataStore(name = "archcode_agent")

class AgentRepository(context: Context) {
    private val appContext = context.applicationContext
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(AgentConfig::class.java)

    val configFlow: Flow<AgentConfig> = appContext.agentDataStore.data.map { prefs ->
        val raw = prefs[KEY_AGENT_CONFIG]
        if (raw.isNullOrBlank()) {
            AgentConfig()
        } else {
            runCatching { adapter.fromJson(raw) }.getOrNull() ?: AgentConfig()
        }
    }

    suspend fun getConfigOnce(): AgentConfig = configFlow.first()

    suspend fun updateConfig(transform: (AgentConfig) -> AgentConfig) {
        appContext.agentDataStore.edit { prefs ->
            val current = prefs[KEY_AGENT_CONFIG]?.let {
                runCatching { adapter.fromJson(it) }.getOrNull()
            } ?: AgentConfig()
            val updated = transform(current)
            prefs[KEY_AGENT_CONFIG] = adapter.toJson(updated)
        }
    }

    companion object {
        private val KEY_AGENT_CONFIG = stringPreferencesKey("agent_config_json")
        private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        private val _toolLogs = MutableStateFlow<List<AgentToolLog>>(emptyList())
        val toolLogs: StateFlow<List<AgentToolLog>> = _toolLogs.asStateFlow()

        private val _workspaceVersion = MutableStateFlow(0)
        val workspaceVersion: StateFlow<Int> = _workspaceVersion.asStateFlow()

        fun recordToolLog(toolName: String, summary: String, isError: Boolean = false) {
            val entry = AgentToolLog(
                id = UUID.randomUUID().toString().take(8),
                time = timeFmt.format(Date()),
                toolName = toolName,
                summary = summary,
                isError = isError
            )
            _toolLogs.update { list -> (listOf(entry) + list).take(50) }
        }

        fun bumpWorkspaceVersion() {
            _workspaceVersion.update { it + 1 }
        }
    }
}
