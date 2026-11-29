package com.harkenizer.app.mcp

import org.json.JSONArray
import org.json.JSONObject

data class GeminiMcpToolBinding(
    val geminiFunctionName: String,
    val serverId: String,
    val serverName: String,
    val originalToolName: String,
    val declaration: JSONObject
)

/**
 * Converts cached MCP tool definitions (JSON Schema) into Gemini Live-compatible
 * OpenAPI functionDeclarations (UPPERCASE types, stripped unsupported keywords)
 * and maps Gemini function calls back to the originating MCP server & tool name.
 */
object McpGeminiBridge {

    fun buildBindings(servers: List<McpServerConfig>): List<GeminiMcpToolBinding> {
        val bindings = mutableListOf<GeminiMcpToolBinding>()
        val usedNames = mutableSetOf<String>()

        servers.filter { it.enabled && it.isAuthenticated() && it.cachedTools.isNotEmpty() }
            .forEach { server ->
                for (tool in server.cachedTools) {
                    val baseName = sanitizeFunctionName(tool.name)
                    var uniqueName = baseName
                    var suffix = 2
                    while (!usedNames.add(uniqueName)) {
                        uniqueName = "${baseName.take(58)}_$suffix"
                        suffix++
                    }

                    val decl = JSONObject().apply {
                        put("name", uniqueName)
                        put(
                            "description",
                            "[${server.name}] ${tool.description.ifBlank { tool.name }}".take(500)
                        )
                        val sanitizedParams = sanitizeSchemaObject(tool.inputSchemaJson)
                        if (sanitizedParams != null) {
                            put("parameters", sanitizedParams)
                        }
                    }

                    bindings.add(
                        GeminiMcpToolBinding(
                            geminiFunctionName = uniqueName,
                            serverId = server.id,
                            serverName = server.name,
                            originalToolName = tool.name,
                            declaration = decl
                        )
                    )
                }
            }
        return bindings
    }

    private fun sanitizeFunctionName(raw: String): String {
        val replaced = raw.replace(Regex("[^A-Za-z0-9_.]"), "_")
        val prefixed = if (replaced.isEmpty() || (!replaced[0].isLetter() && replaced[0] != '_')) {
            "mcp_$replaced"
        } else {
            replaced
        }
        return prefixed.take(64)
    }

    private fun sanitizeSchemaObject(rawJson: String): JSONObject? {
        return try {
            val src = JSONObject(rawJson)
            val propsObj = src.optJSONObject("properties")
            if (propsObj == null || propsObj.length() == 0) {
                // Gemini rejects OBJECT schemas with empty properties — omit parameters for zero-arg tools
                return null
            }
            sanitizeNode(src)
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeNode(node: JSONObject): JSONObject {
        val out = JSONObject()
        val rawType = resolveType(node)
        out.put("type", rawType)

        node.optString("description").takeIf { it.isNotBlank() }?.let {
            out.put("description", it.take(300))
        }

        node.optJSONArray("enum")?.let { enumArr ->
            if (enumArr.length() > 0 && rawType == "STRING") {
                val cleanEnum = JSONArray()
                for (i in 0 until enumArr.length()) {
                    cleanEnum.put(enumArr.optString(i))
                }
                out.put("enum", cleanEnum)
            }
        }

        when (rawType) {
            "OBJECT" -> {
                val props = node.optJSONObject("properties")
                if (props != null && props.length() > 0) {
                    val cleanProps = JSONObject()
                    val keys = props.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val propNode = props.optJSONObject(k)
                        if (propNode != null) {
                            cleanProps.put(k, sanitizeNode(propNode))
                        }
                    }
                    if (cleanProps.length() > 0) {
                        out.put("properties", cleanProps)
                    }
                }
                val req = node.optJSONArray("required")
                if (req != null && req.length() > 0) {
                    val propsOut = out.optJSONObject("properties")
                    val cleanReq = JSONArray()
                    for (i in 0 until req.length()) {
                        val field = req.optString(i)
                        if (propsOut != null && propsOut.has(field)) {
                            cleanReq.put(field)
                        }
                    }
                    if (cleanReq.length() > 0) {
                        out.put("required", cleanReq)
                    }
                }
            }
            "ARRAY" -> {
                val items = node.optJSONObject("items")
                out.put("items", if (items != null) sanitizeNode(items) else JSONObject().put("type", "STRING"))
            }
        }
        return out
    }

    private fun resolveType(node: JSONObject): String {
        val direct = node.opt("type")
        val chosen = when (direct) {
            is String -> direct
            is JSONArray -> {
                // Handle nullable types like ["string", "null"]
                (0 until direct.length())
                    .map { direct.optString(it) }
                    .firstOrNull { !it.equals("null", ignoreCase = true) && it.isNotBlank() }
                    ?: "string"
            }
            else -> {
                // Handle anyOf / oneOf schemas
                val union = node.optJSONArray("anyOf") ?: node.optJSONArray("oneOf")
                if (union != null && union.length() > 0) {
                    var found = "string"
                    for (i in 0 until union.length()) {
                        val branch = union.optJSONObject(i) ?: continue
                        val t = branch.optString("type")
                        if (t.isNotBlank() && !t.equals("null", ignoreCase = true)) {
                            found = t
                            break
                        }
                    }
                    found
                } else if (node.has("properties")) {
                    "object"
                } else {
                    "string"
                }
            }
        }

        return when (chosen.lowercase()) {
            "object" -> "OBJECT"
            "array" -> "ARRAY"
            "integer" -> "INTEGER"
            "number" -> "NUMBER"
            "boolean" -> "BOOLEAN"
            else -> "STRING"
        }
    }
}
