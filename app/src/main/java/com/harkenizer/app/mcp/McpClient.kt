package com.harkenizer.app.mcp

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class McpUnauthorizedException(message: String) : IllegalStateException(message)

/**
 * Streamable HTTP MCP (Model Context Protocol) JSON-RPC 2.0 client.
 * Handles session initialization (Mcp-Session-Id), both application/json and text/event-stream (SSE)
 * responses, tool listing (tools/list), and live tool invocation (tools/call).
 */
class McpClient(
    private val repository: McpRepository,
    private val oauthManager: McpOAuthManager
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val rpcId = AtomicInteger(1)
    private val sessionIds = ConcurrentHashMap<String, String>()

    suspend fun refreshTools(serverId: String): Result<List<McpToolInfo>> = withContext(Dispatchers.IO) {
        val server = repository.getServerById(serverId)
            ?: return@withContext Result.failure(IllegalArgumentException("MCP server not found"))

        try {
            val freshServer = ensureValidToken(server)
            val endpoint = freshServer.effectiveMcpEndpoint()
            val token = freshServer.activeBearerToken()

            // Always establish a fresh MCP session when listing tools
            sessionIds.remove(serverId)
            initializeSession(serverId, endpoint, token)

            val response = sendJsonRpc(
                serverId = serverId,
                endpoint = endpoint,
                bearerToken = token,
                method = "tools/list",
                params = JSONObject()
            )

            val resultObj = response.optJSONObject("result")
                ?: throw IllegalStateException(parseRpcError(response) ?: "Empty tools/list response")

            val toolsArr = resultObj.optJSONArray("tools") ?: JSONArray()
            val tools = mutableListOf<McpToolInfo>()
            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.optJSONObject(i) ?: continue
                val name = t.optString("name").trim()
                if (name.isEmpty()) continue
                val desc = t.optString("description").trim()
                val schema = t.optJSONObject("inputSchema")?.toString() ?: "{}"
                tools.add(McpToolInfo(name = name, description = desc, inputSchemaJson = schema))
            }

            repository.updateServer(serverId) {
                it.copy(
                    cachedTools = tools,
                    lastStatus = "Connected • ${tools.size} tools",
                    lastError = null
                )
            }
            Log.i(TAG, "Loaded ${tools.size} MCP tools from '${freshServer.name}'")
            Result.success(tools)
        } catch (e: McpUnauthorizedException) {
            repository.updateServer(serverId) {
                it.copy(lastStatus = "Sign-in required", lastError = e.message)
            }
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed refreshing MCP tools for ${server.name}", e)
            repository.updateServer(serverId) {
                it.copy(lastStatus = "Connection error", lastError = e.message ?: "Failed to connect")
            }
            Result.failure(e)
        }
    }

    suspend fun callTool(
        serverId: String,
        toolName: String,
        arguments: JSONObject
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        val server = repository.getServerById(serverId)
            ?: return@withContext Result.failure(IllegalArgumentException("MCP server not found"))

        try {
            var current = ensureValidToken(server)
            var result = callToolOnce(current, toolName, arguments)

            // Retry once if session expired or 401 token needs refresh
            if (result.isFailure) {
                val err = result.exceptionOrNull()
                if (err is McpUnauthorizedException && current.refreshToken.isNotBlank()) {
                    val refreshed = oauthManager.refreshAccessToken(current)
                    if (refreshed.isSuccess) {
                        current = refreshed.getOrThrow()
                        sessionIds.remove(serverId)
                        result = callToolOnce(current, toolName, arguments)
                    }
                } else if (err?.message?.contains("session", ignoreCase = true) == true ||
                    err?.message?.contains("HTTP 404") == true
                ) {
                    sessionIds.remove(serverId)
                    result = callToolOnce(current, toolName, arguments)
                }
            }
            result
        } catch (e: Exception) {
            Log.e(TAG, "MCP callTool '$toolName' failed", e)
            Result.failure(e)
        }
    }

    private suspend fun callToolOnce(
        server: McpServerConfig,
        toolName: String,
        arguments: JSONObject
    ): Result<JSONObject> {
        val endpoint = server.effectiveMcpEndpoint()
        val token = server.activeBearerToken()

        if (!sessionIds.containsKey(server.id)) {
            initializeSession(server.id, endpoint, token)
        }

        val params = JSONObject().apply {
            put("name", toolName)
            put("arguments", arguments)
        }

        val response = sendJsonRpc(
            serverId = server.id,
            endpoint = endpoint,
            bearerToken = token,
            method = "tools/call",
            params = params
        )

        val errMsg = parseRpcError(response)
        if (errMsg != null) {
            return Result.failure(IllegalStateException(errMsg))
        }

        val resultObj = response.optJSONObject("result") ?: JSONObject()
        // Flatten standard MCP content[] text items into a clean readable payload for Gemini
        val contentArr = resultObj.optJSONArray("content")
        val textBlocks = mutableListOf<String>()
        if (contentArr != null) {
            for (i in 0 until contentArr.length()) {
                val item = contentArr.optJSONObject(i) ?: continue
                val text = item.optString("text")
                if (text.isNotBlank()) textBlocks.add(text)
            }
        }

        val localZone = ZoneId.systemDefault()
        val out = JSONObject().apply {
            if (textBlocks.isNotEmpty()) {
                val localizedBlocks = textBlocks.map { McpTimeZoneLocalizer.localizeText(it, localZone) }
                val joined = localizedBlocks.joinToString("\n")
                // Keep tool output crisp for low-latency Gemini Live voice
                put("result", if (joined.length > 12_000) joined.take(12_000) + "\n...(truncated)" else joined)
            } else {
                val localized = McpTimeZoneLocalizer.localizeText(resultObj.toString(), localZone)
                put("result", localized.take(12_000))
            }
            put("userLocalTimeZone", localZone.id)
            if (resultObj.optBoolean("isError", false)) {
                put("isError", true)
            }
        }
        return Result.success(out)
    }

    private suspend fun ensureValidToken(server: McpServerConfig): McpServerConfig {
        if (server.authType != McpAuthType.OAUTH) return server
        if (server.accessToken.isBlank()) {
            throw McpUnauthorizedException("Please sign in to ${server.name} in Settings.")
        }
        val now = System.currentTimeMillis()
        if (server.tokenExpiresAtMs > 0L && now >= server.tokenExpiresAtMs - 60_000L && server.refreshToken.isNotBlank()) {
            Log.i(TAG, "Refreshing expired OAuth token for ${server.name}...")
            val refreshed = oauthManager.refreshAccessToken(server)
            if (refreshed.isSuccess) return refreshed.getOrThrow()
        }
        return server
    }

    private fun initializeSession(serverId: String, endpoint: String, bearerToken: String?) {
        val initParams = JSONObject().apply {
            put("protocolVersion", "2025-03-26")
            put("capabilities", JSONObject())
            put(
                "clientInfo",
                JSONObject().apply {
                    put("name", "Harkenizer")
                    put("version", "1.0.0")
                }
            )
        }
        sendJsonRpc(
            serverId = serverId,
            endpoint = endpoint,
            bearerToken = bearerToken,
            method = "initialize",
            params = initParams
        )

        // Send notifications/initialized (best effort, server returns 202 Accepted)
        try {
            val notif = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("method", "notifications/initialized")
            }
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json, text/event-stream")
                .post(notif.toString().toRequestBody(JSON_MEDIA_TYPE))
            bearerToken?.let { reqBuilder.header("Authorization", "Bearer $it") }
            sessionIds[serverId]?.let { reqBuilder.header("Mcp-Session-Id", it) }
            client.newCall(reqBuilder.build()).execute().close()
        } catch (_: Exception) {
        }
    }

    private fun sendJsonRpc(
        serverId: String,
        endpoint: String,
        bearerToken: String?,
        method: String,
        params: JSONObject
    ): JSONObject {
        val id = rpcId.getAndIncrement()
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        bearerToken?.let { reqBuilder.header("Authorization", "Bearer $it") }
        sessionIds[serverId]?.let { reqBuilder.header("Mcp-Session-Id", it) }

        client.newCall(reqBuilder.build()).execute().use { response ->
            response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sid ->
                sessionIds[serverId] = sid
            }

            val bodyStr = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                throw McpUnauthorizedException("Authorization required (HTTP ${response.code}). Tap Sign In.")
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("MCP server returned HTTP ${response.code}: ${bodyStr.take(200)}")
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            return if (contentType.contains("text/event-stream") || bodyStr.trimStart().startsWith("event:") || bodyStr.trimStart().startsWith("data:")) {
                parseSseJsonRpc(bodyStr, id)
            } else {
                JSONObject(bodyStr.trim().ifBlank { "{}" })
            }
        }
    }

    private fun parseSseJsonRpc(sseBody: String, expectedId: Int): JSONObject {
        var lastJson: JSONObject? = null
        val dataBuffer = StringBuilder()

        fun flushEvent(): JSONObject? {
            val raw = dataBuffer.toString().trim()
            dataBuffer.clear()
            if (raw.isBlank() || raw == "[DONE]") return null
            return try {
                JSONObject(raw)
            } catch (_: Exception) {
                null
            }
        }

        for (line in sseBody.lines()) {
            when {
                line.startsWith("data:") -> {
                    if (dataBuffer.isNotEmpty()) dataBuffer.append("\n")
                    dataBuffer.append(line.removePrefix("data:").trim())
                }
                line.isBlank() -> {
                    flushEvent()?.let { obj ->
                        lastJson = obj
                        if (obj.optInt("id", -1) == expectedId) return obj
                    }
                }
            }
        }
        flushEvent()?.let { obj ->
            lastJson = obj
            if (obj.optInt("id", -1) == expectedId) return obj
        }

        return lastJson ?: throw IllegalStateException("No JSON-RPC payload found in MCP SSE stream")
    }

    private fun parseRpcError(response: JSONObject): String? {
        val err = response.optJSONObject("error") ?: return null
        val msg = err.optString("message").ifBlank { "JSON-RPC error ${err.optInt("code")}" }
        return msg
    }

    companion object {
        private const val TAG = "McpClient"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
