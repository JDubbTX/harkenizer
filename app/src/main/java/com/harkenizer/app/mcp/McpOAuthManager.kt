package com.harkenizer.app.mcp

import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class PendingOAuthSession(
    val serverId: String,
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
    val clientId: String,
    val tokenEndpoint: String,
    val resourceUrl: String
)

/**
 * Implements MCP OAuth 2.1 Discovery (RFC 9728 + RFC 8414),
 * Dynamic Client Registration (RFC 7591), PKCE (S256), and Refresh Tokens.
 *
 * Uses a local loopback HTTP listener (`http://localhost:3000/callback`, falling back to
 * an ephemeral port or `harkenizer://oauth/callback`) so Azure Entra ID Web app registrations
 * and standard MCP OAuth 2.1 servers can whitelist a single predictable redirect URI.
 */
class McpOAuthManager(private val repository: McpRepository) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pendingSession: PendingOAuthSession? = null
    @Volatile
    private var loopbackSocket: ServerSocket? = null

    /**
     * Discovers OAuth metadata, performs Dynamic Client Registration, and returns the
     * browser authorization URL to open for user sign-in.
     */
    suspend fun beginOAuthFlow(
        server: McpServerConfig,
        onLoopbackComplete: ((Result<String>) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        stopLoopbackServer()
        try {
            val baseOrigin = server.baseOriginUrl()

            // 1. Discover Protected Resource metadata (RFC 9728)
            val prMeta = fetchJsonOrNull("$baseOrigin/.well-known/oauth-protected-resource")
                ?: fetchJsonOrNull("$baseOrigin/.well-known/oauth-protected-resource/mcp")
            val resourceUrl = prMeta?.optString("resource")?.takeIf { it.isNotBlank() }
                ?: server.effectiveMcpEndpoint()
            val authServerBase = prMeta?.optJSONArray("authorization_servers")
                ?.optString(0)
                ?.trimEnd('/')
                ?.takeIf { it.isNotBlank() }
                ?: baseOrigin

            // 2. Discover Authorization Server metadata (RFC 8414)
            val asMeta = fetchJsonOrNull("$authServerBase/.well-known/oauth-authorization-server")
                ?: fetchJsonOrNull("$authServerBase/.well-known/openid-configuration")
                ?: throw IllegalStateException("MCP server did not expose OAuth discovery metadata at $authServerBase")

            val authEndpoint = asMeta.optString("authorization_endpoint").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Missing authorization_endpoint in OAuth metadata")
            val tokenEndpoint = asMeta.optString("token_endpoint").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Missing token_endpoint in OAuth metadata")
            val registrationEndpoint = asMeta.optString("registration_endpoint").takeIf { it.isNotBlank() }

            val supportedScopes = asMeta.optJSONArray("scopes_supported")
                ?: prMeta?.optJSONArray("scopes_supported")
            val scopeStr = buildScopeString(supportedScopes)

            // 3. Dynamic Client Registration using a predictable loopback redirect URI
            //    (http://localhost:3000/callback) so Azure Entra Web / consumers app registrations
            //    can whitelist a single fixed redirect URI reliably.
            val socket = openLoopbackSocket(PREFERRED_LOOPBACK_PORT)
            val port = socket.localPort
            val loopbackUri = "http://localhost:$port/callback"

            var redirectUri = loopbackUri
            var clientId = server.clientId

            if (registrationEndpoint != null) {
                val loopReg = registerClient(registrationEndpoint, loopbackUri)
                if (loopReg != null) {
                    clientId = loopReg
                    redirectUri = loopbackUri
                    loopbackSocket = socket
                    listenOnLoopback(socket, onLoopbackComplete)
                } else {
                    socket.close()
                    val customReg = registerClient(registrationEndpoint, CUSTOM_REDIRECT_URI)
                    if (customReg != null) {
                        clientId = customReg
                        redirectUri = CUSTOM_REDIRECT_URI
                    } else {
                        throw IllegalStateException("Dynamic client registration failed at $registrationEndpoint")
                    }
                }
            } else {
                loopbackSocket = socket
                listenOnLoopback(socket, onLoopbackComplete)
            }

            if (clientId.isBlank()) {
                throw IllegalStateException("Server has no dynamic registration endpoint and no client_id")
            }

            // 4. Generate PKCE S256 verifier + challenge + state
            val codeVerifier = randomBase64Url(32)
            val codeChallenge = sha256Base64Url(codeVerifier)
            val state = randomBase64Url(16)

            pendingSession = PendingOAuthSession(
                serverId = server.id,
                state = state,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
                clientId = clientId,
                tokenEndpoint = tokenEndpoint,
                resourceUrl = resourceUrl
            )

            repository.updateServer(server.id) {
                it.copy(
                    resourceUrl = resourceUrl,
                    clientId = clientId,
                    tokenEndpoint = tokenEndpoint,
                    lastStatus = "Waiting for sign-in...",
                    lastError = null
                )
            }

            val authUri = Uri.parse(authEndpoint).buildUpon()
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("resource", resourceUrl)
                .apply {
                    if (scopeStr.isNotBlank()) appendQueryParameter("scope", scopeStr)
                }
                .build()
                .toString()

            Log.i(TAG, "Built OAuth URL for '${server.name}' (redirect=$redirectUri)")
            Result.success(authUri)
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting MCP OAuth flow", e)
            stopLoopbackServer()
            repository.updateServer(server.id) {
                it.copy(lastStatus = "OAuth setup error", lastError = e.message)
            }
            Result.failure(e)
        }
    }

    /**
     * Completes the OAuth flow when Android redirects back to `harkenizer://oauth/callback?code=...&state=...`
     * or when our local loopback listener captures the callback. Returns the authenticated serverId.
     */
    suspend fun handleCallbackUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val session = pendingSession
            ?: return@withContext Result.failure(IllegalStateException("No active MCP sign-in session"))

        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val desc = uri.getQueryParameter("error_description") ?: error
            pendingSession = null
            stopLoopbackServer()
            repository.updateServer(session.serverId) {
                it.copy(lastStatus = "Sign-in cancelled", lastError = desc)
            }
            return@withContext Result.failure(IllegalStateException(desc))
        }

        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        if (code.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Missing authorization code in callback"))
        }
        if (state != session.state) {
            return@withContext Result.failure(IllegalStateException("OAuth state mismatch"))
        }

        pendingSession = null
        stopLoopbackServer()

        try {
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", session.redirectUri)
                .add("client_id", session.clientId)
                .add("code_verifier", session.codeVerifier)
                .add("resource", session.resourceUrl)
                .build()

            val request = Request.Builder()
                .url(session.tokenEndpoint)
                .header("Accept", "application/json")
                .post(form)
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("Token exchange failed (HTTP ${response.code}): ${body.take(200)}")
                }
                val tokenJson = JSONObject(body)
                val accessToken = tokenJson.optString("access_token")
                if (accessToken.isBlank()) {
                    throw IllegalStateException("Token response did not contain access_token")
                }
                val refreshToken = tokenJson.optString("refresh_token")
                val expiresInSec = tokenJson.optLong("expires_in", 3600L)
                val expiresAtMs = System.currentTimeMillis() + expiresInSec * 1000L

                repository.updateServer(session.serverId) {
                    it.copy(
                        accessToken = accessToken,
                        refreshToken = refreshToken.ifBlank { it.refreshToken },
                        tokenExpiresAtMs = expiresAtMs,
                        lastStatus = "Signed in — loading tools...",
                        lastError = null
                    )
                }
                Log.i(TAG, "OAuth token exchange succeeded for server ${session.serverId}")
                Result.success(session.serverId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "OAuth token exchange failed", e)
            repository.updateServer(session.serverId) {
                it.copy(lastStatus = "Sign-in failed", lastError = e.message)
            }
            Result.failure(e)
        }
    }

    suspend fun refreshAccessToken(server: McpServerConfig): Result<McpServerConfig> = withContext(Dispatchers.IO) {
        if (server.tokenEndpoint.isBlank() || server.refreshToken.isBlank() || server.clientId.isBlank()) {
            return@withContext Result.failure(McpUnauthorizedException("Missing refresh credentials"))
        }
        try {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", server.refreshToken)
                .add("client_id", server.clientId)
                .apply {
                    if (server.resourceUrl.isNotBlank()) add("resource", server.resourceUrl)
                }
                .build()

            val req = Request.Builder()
                .url(server.tokenEndpoint)
                .header("Accept", "application/json")
                .post(form)
                .build()

            client.newCall(req).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw McpUnauthorizedException("Token refresh failed (HTTP ${response.code})")
                }
                val json = JSONObject(body)
                val newAccess = json.optString("access_token")
                if (newAccess.isBlank()) {
                    throw McpUnauthorizedException("Refresh response missing access_token")
                }
                val newRefresh = json.optString("refresh_token").ifBlank { server.refreshToken }
                val expiresIn = json.optLong("expires_in", 3600L)
                val updated = server.copy(
                    accessToken = newAccess,
                    refreshToken = newRefresh,
                    tokenExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
                    lastError = null
                )
                repository.upsertServer(updated)
                Result.success(updated)
            }
        } catch (e: Exception) {
            Log.w(TAG, "OAuth refresh failed for ${server.name}: ${e.message}")
            Result.failure(e)
        }
    }

    private fun listenOnLoopback(socket: ServerSocket, onComplete: ((Result<String>) -> Unit)?) {
        scope.launch {
            try {
                socket.soTimeout = 180_000
                // Loop in case Chrome requests /favicon.ico before or alongside /callback
                while (!socket.isClosed) {
                    val conn = socket.accept()
                    var handledCallback = false
                    conn.use { c ->
                        c.soTimeout = 10_000
                        val reader = BufferedReader(InputStreamReader(c.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val pathPart = requestLine.split(" ").getOrNull(1).orEmpty()

                        if (pathPart.startsWith("/callback")) {
                            handledCallback = true
                            val fullUri = Uri.parse("http://localhost$pathPart")
                            val html = """
                                <!doctype html><html><head>
                                <meta charset="utf-8">
                                <meta name="viewport" content="width=device-width,initial-scale=1">
                                <meta http-equiv="refresh" content="0;url=harkenizer://oauth/done">
                                </head><body style="font-family:sans-serif;text-align:center;padding:48px 24px;background:#0b0f17;color:#f1f5f9;">
                                <h2>Connected to Harkenizer!</h2>
                                <p style="color:#94a3b8;">Returning to Harkenizer automatically...</p>
                                <p style="margin-top:24px;"><a href="harkenizer://oauth/done" style="background:#67e8f9;color:#042f38;padding:12px 24px;border-radius:12px;text-decoration:none;font-weight:bold;">Return to Harkenizer</a></p>
                                </body></html>
                            """.trimIndent()
                            val bodyBytes = html.toByteArray(Charsets.UTF_8)
                            val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                            c.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                            c.getOutputStream().write(bodyBytes)
                            c.getOutputStream().flush()

                            val result = handleCallbackUri(fullUri)
                            onComplete?.invoke(result)
                        } else {
                            val resp = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            c.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                            c.getOutputStream().flush()
                        }
                    }
                    if (handledCallback) break
                }
            } catch (e: Exception) {
                Log.d(TAG, "Loopback listener ended: ${e.message}")
            } finally {
                stopLoopbackServer()
            }
        }
    }

    private fun openLoopbackSocket(preferredPort: Int): ServerSocket {
        return try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(preferredPort))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Preferred loopback port $preferredPort busy (${e.message}), falling back to ephemeral port")
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }
    }

    private fun stopLoopbackServer() {
        try {
            loopbackSocket?.close()
        } catch (_: Exception) {
        }
        loopbackSocket = null
    }

    private fun registerClient(registrationEndpoint: String, redirectUri: String): String? {
        return try {
            val payload = JSONObject().apply {
                put("client_name", "Harkenizer Android")
                put("redirect_uris", JSONArray().put(redirectUri))
                put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
                put("response_types", JSONArray().put("code"))
                put("token_endpoint_auth_method", "none")
            }
            val req = Request.Builder()
                .url(registrationEndpoint)
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "DCR with redirect $redirectUri rejected (HTTP ${resp.code}): ${body.take(180)}")
                    null
                } else {
                    JSONObject(body).optString("client_id").takeIf { it.isNotBlank() }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DCR error for $redirectUri: ${e.message}")
            null
        }
    }

    private fun fetchJsonOrNull(url: String): JSONObject? {
        return try {
            val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else JSONObject(resp.body?.string().orEmpty())
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildScopeString(scopesArr: JSONArray?): String {
        if (scopesArr == null || scopesArr.length() == 0) return ""
        return List(scopesArr.length()) { i -> scopesArr.optString(i).trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }

    private fun randomBase64Url(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    companion object {
        private const val TAG = "McpOAuthManager"
        const val PREFERRED_LOOPBACK_PORT = 3000
        const val CUSTOM_REDIRECT_URI = "harkenizer://oauth/callback"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
