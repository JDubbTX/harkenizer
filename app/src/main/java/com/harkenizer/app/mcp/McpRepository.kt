package com.harkenizer.app.mcp

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.mcpDataStore: DataStore<Preferences> by preferencesDataStore(name = "harkenizer_mcp")

/**
 * Persists configured remote MCP servers, their OAuth 2.1 tokens, and cached tool definitions.
 */
class McpRepository(private val context: Context) {

    private object Keys {
        val SERVERS_JSON = stringPreferencesKey("servers_json")
    }

    val serversFlow: Flow<List<McpServerConfig>> = context.mcpDataStore.data.map { prefs ->
        parseServers(prefs[Keys.SERVERS_JSON])
    }

    suspend fun getServers(): List<McpServerConfig> = serversFlow.first()

    suspend fun getServerById(id: String): McpServerConfig? = getServers().firstOrNull { it.id == id }

    suspend fun upsertServer(server: McpServerConfig) {
        context.mcpDataStore.edit { prefs ->
            val current = parseServers(prefs[Keys.SERVERS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == server.id }
            if (idx >= 0) current[idx] = server else current.add(server)
            prefs[Keys.SERVERS_JSON] = serializeServers(current)
        }
    }

    suspend fun updateServer(id: String, transform: (McpServerConfig) -> McpServerConfig) {
        context.mcpDataStore.edit { prefs ->
            val current = parseServers(prefs[Keys.SERVERS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0) {
                current[idx] = transform(current[idx])
                prefs[Keys.SERVERS_JSON] = serializeServers(current)
            }
        }
    }

    suspend fun deleteServer(id: String) {
        context.mcpDataStore.edit { prefs ->
            val updated = parseServers(prefs[Keys.SERVERS_JSON]).filterNot { it.id == id }
            prefs[Keys.SERVERS_JSON] = serializeServers(updated)
        }
    }

    private fun parseServers(raw: String?): List<McpServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> McpServerConfig.fromJson(arr.getJSONObject(i)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeServers(servers: List<McpServerConfig>): String {
        return JSONArray().apply { servers.forEach { put(it.toJson()) } }.toString()
    }
}
