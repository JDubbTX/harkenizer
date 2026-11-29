package com.harkenizer.app.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object McpAuthType {
    const val OAUTH = "OAUTH"
    const val BEARER = "BEARER"
    const val NONE = "NONE"
}

data class McpToolInfo(
    val name: String,
    val description: String,
    val inputSchemaJson: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description)
        put("inputSchemaJson", inputSchemaJson)
    }

    companion object {
        fun fromJson(obj: JSONObject): McpToolInfo = McpToolInfo(
            name = obj.optString("name"),
            description = obj.optString("description"),
            inputSchemaJson = obj.optString("inputSchemaJson", "{}")
        )
    }
}

data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val authType: String = McpAuthType.OAUTH,
    val staticBearerToken: String = "",
    val resourceUrl: String = "",
    val clientId: String = "",
    val tokenEndpoint: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val cachedTools: List<McpToolInfo> = emptyList(),
    val lastStatus: String = "Not connected",
    val lastError: String? = null
) {
    fun effectiveMcpEndpoint(): String {
        if (resourceUrl.isNotBlank()) return resourceUrl
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.endsWith("/mcp")) trimmed else "$trimmed/mcp"
    }

    fun baseOriginUrl(): String {
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.endsWith("/mcp")) trimmed.removeSuffix("/mcp") else trimmed
    }

    fun isAuthenticated(): Boolean = when (authType) {
        McpAuthType.NONE -> true
        McpAuthType.BEARER -> staticBearerToken.isNotBlank()
        else -> accessToken.isNotBlank()
    }

    fun activeBearerToken(): String? = when (authType) {
        McpAuthType.NONE -> null
        McpAuthType.BEARER -> staticBearerToken.takeIf { it.isNotBlank() }
        else -> accessToken.takeIf { it.isNotBlank() }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("url", url)
        put("enabled", enabled)
        put("authType", authType)
        put("staticBearerToken", staticBearerToken)
        put("resourceUrl", resourceUrl)
        put("clientId", clientId)
        put("tokenEndpoint", tokenEndpoint)
        put("accessToken", accessToken)
        put("refreshToken", refreshToken)
        put("tokenExpiresAtMs", tokenExpiresAtMs)
        put("lastStatus", lastStatus)
        if (lastError != null) put("lastError", lastError)
        put("cachedTools", JSONArray().apply { cachedTools.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(obj: JSONObject): McpServerConfig {
            val toolsArr = obj.optJSONArray("cachedTools")
            val tools = if (toolsArr != null) {
                List(toolsArr.length()) { i -> McpToolInfo.fromJson(toolsArr.getJSONObject(i)) }
            } else {
                emptyList()
            }
            return McpServerConfig(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = obj.optString("name", "MCP Server"),
                url = obj.optString("url"),
                enabled = obj.optBoolean("enabled", true),
                authType = obj.optString("authType", McpAuthType.OAUTH),
                staticBearerToken = obj.optString("staticBearerToken"),
                resourceUrl = obj.optString("resourceUrl"),
                clientId = obj.optString("clientId"),
                tokenEndpoint = obj.optString("tokenEndpoint"),
                accessToken = obj.optString("accessToken"),
                refreshToken = obj.optString("refreshToken"),
                tokenExpiresAtMs = obj.optLong("tokenExpiresAtMs", 0L),
                cachedTools = tools,
                lastStatus = obj.optString("lastStatus", "Not connected"),
                lastError = obj.optString("lastError").takeIf { it.isNotBlank() }
            )
        }
    }
}
