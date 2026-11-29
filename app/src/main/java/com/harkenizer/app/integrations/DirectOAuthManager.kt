package com.harkenizer.app.integrations

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Handles loopback OAuth 2.0 + PKCE (S256) sign-in and transparent token refresh
 * for built-in Microsoft 365 (Graph) and Google (Gmail/Calendar/Tasks) connectors.
 */
class DirectOAuthManager(private val repository: DirectIntegrationsRepository) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val tokenMutex = Mutex()

    @Volatile
    private var m365LoopbackSocket: ServerSocket? = null

    @Volatile
    private var googleLoopbackSocket: ServerSocket? = null

    suspend fun beginM365SignIn(onComplete: (Result<String>) -> Unit): Result<String> =
        withContext(Dispatchers.IO) {
            closeSocketQuietly(m365LoopbackSocket)
            m365LoopbackSocket = null
            try {
                val cfg = repository.getState().m365
                if (cfg.clientId.isBlank()) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Paste your Microsoft Entra Client ID first.")
                    )
                }

                val socket = openLoopbackSocket(PREFERRED_M365_PORT)
                m365LoopbackSocket = socket
                val redirectUri = "http://localhost:${socket.localPort}/callback"

                val verifier = randomBase64Url(32)
                val challenge = sha256Base64Url(verifier)
                val state = randomBase64Url(16)

                listenLoopbackAsync(socket, state) { codeRes ->
                    scope.launch {
                        val finalRes = codeRes.mapCatching { code ->
                            val tok = exchangeM365Code(cfg.clientId, code, redirectUri, verifier)
                            val email = fetchM365Email(tok.accessToken)
                            repository.saveM365Tokens(
                                accessToken = tok.accessToken,
                                refreshToken = tok.refreshToken,
                                expiresAtMs = tok.expiresAtMs,
                                accountEmail = email
                            )
                            if (email.isNotBlank()) "Signed in to M365 as $email" else "Signed in to Microsoft 365"
                        }.onFailure { err ->
                            repository.setM365Error(err.message ?: "Microsoft 365 sign-in failed")
                        }
                        onComplete(finalRes)
                    }
                }

                val authUri = Uri.parse(M365_AUTH_ENDPOINT).buildUpon()
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("client_id", cfg.clientId)
                    .appendQueryParameter("redirect_uri", redirectUri)
                    .appendQueryParameter("scope", M365_SCOPES)
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("prompt", "select_account")
                    .build()

                Result.success(authUri.toString())
            } catch (e: Exception) {
                Log.e(TAG, "beginM365SignIn failed", e)
                repository.setM365Error(e.message)
                Result.failure(e)
            }
        }

    suspend fun beginGoogleSignIn(onComplete: (Result<String>) -> Unit): Result<String> =
        withContext(Dispatchers.IO) {
            closeSocketQuietly(googleLoopbackSocket)
            googleLoopbackSocket = null
            try {
                val cfg = repository.getState().google
                if (cfg.clientId.isBlank()) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Paste your Google Desktop OAuth Client ID first.")
                    )
                }

                val socket = openLoopbackSocket(0)
                googleLoopbackSocket = socket
                val redirectUri = "http://127.0.0.1:${socket.localPort}/callback"

                val verifier = randomBase64Url(32)
                val challenge = sha256Base64Url(verifier)
                val state = randomBase64Url(16)

                listenLoopbackAsync(socket, state) { codeRes ->
                    scope.launch {
                        val finalRes = codeRes.mapCatching { code ->
                            val tok = exchangeGoogleCode(
                                clientId = cfg.clientId,
                                clientSecret = cfg.clientSecret,
                                code = code,
                                redirectUri = redirectUri,
                                codeVerifier = verifier
                            )
                            val email = fetchGoogleEmail(tok.accessToken)
                            repository.saveGoogleTokens(
                                accessToken = tok.accessToken,
                                refreshToken = tok.refreshToken,
                                expiresAtMs = tok.expiresAtMs,
                                accountEmail = email
                            )
                            if (email.isNotBlank()) "Signed in to Google as $email" else "Signed in to Google"
                        }.onFailure { err ->
                            repository.setGoogleError(err.message ?: "Google sign-in failed")
                        }
                        onComplete(finalRes)
                    }
                }

                val authUri = Uri.parse(GOOGLE_AUTH_ENDPOINT).buildUpon()
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("client_id", cfg.clientId)
                    .appendQueryParameter("redirect_uri", redirectUri)
                    .appendQueryParameter("scope", GOOGLE_SCOPES)
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .appendQueryParameter("access_type", "offline")
                    .appendQueryParameter("prompt", "consent")
                    .appendQueryParameter("state", state)
                    .build()

                Result.success(authUri.toString())
            } catch (e: Exception) {
                Log.e(TAG, "beginGoogleSignIn failed", e)
                repository.setGoogleError(e.message)
                Result.failure(e)
            }
        }

    suspend fun getValidM365AccessToken(): Result<String> = tokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val cfg = repository.getState().m365
            if (!cfg.isSignedIn) {
                return@withContext Result.failure(IllegalStateException("Microsoft 365 is not signed in"))
            }
            val now = System.currentTimeMillis()
            if (cfg.accessToken.isNotBlank() && now < cfg.tokenExpiresAtMs - 60_000L) {
                return@withContext Result.success(cfg.accessToken)
            }
            if (cfg.refreshToken.isBlank() || cfg.clientId.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Microsoft 365 session expired — sign in again in Settings")
                )
            }
            try {
                val refreshed = refreshM365Token(cfg.clientId, cfg.refreshToken)
                repository.saveM365Tokens(
                    accessToken = refreshed.accessToken,
                    refreshToken = refreshed.refreshToken.ifBlank { cfg.refreshToken },
                    expiresAtMs = refreshed.expiresAtMs,
                    accountEmail = cfg.accountEmail
                )
                Result.success(refreshed.accessToken)
            } catch (e: Exception) {
                repository.setM365Error(e.message)
                Result.failure(e)
            }
        }
    }

    suspend fun getValidGoogleAccessToken(): Result<String> = tokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val cfg = repository.getState().google
            if (!cfg.isSignedIn) {
                return@withContext Result.failure(IllegalStateException("Google is not signed in"))
            }
            val now = System.currentTimeMillis()
            if (cfg.accessToken.isNotBlank() && now < cfg.tokenExpiresAtMs - 60_000L) {
                return@withContext Result.success(cfg.accessToken)
            }
            if (cfg.refreshToken.isBlank() || cfg.clientId.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Google session expired — sign in again in Settings")
                )
            }
            try {
                val refreshed = refreshGoogleToken(cfg.clientId, cfg.clientSecret, cfg.refreshToken)
                repository.saveGoogleTokens(
                    accessToken = refreshed.accessToken,
                    refreshToken = refreshed.refreshToken.ifBlank { cfg.refreshToken },
                    expiresAtMs = refreshed.expiresAtMs,
                    accountEmail = cfg.accountEmail
                )
                Result.success(refreshed.accessToken)
            } catch (e: Exception) {
                repository.setGoogleError(e.message)
                Result.failure(e)
            }
        }
    }

    private data class TokenBundle(
        val accessToken: String,
        val refreshToken: String,
        val expiresAtMs: Long
    )

    private fun exchangeM365Code(
        clientId: String,
        code: String,
        redirectUri: String,
        codeVerifier: String
    ): TokenBundle {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", codeVerifier)
            .add("scope", M365_SCOPES)
            .build()
        return executeTokenRequest(M365_TOKEN_ENDPOINT, form)
    }

    private fun refreshM365Token(clientId: String, refreshToken: String): TokenBundle {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("scope", M365_SCOPES)
            .build()
        return executeTokenRequest(M365_TOKEN_ENDPOINT, form)
    }

    private fun exchangeGoogleCode(
        clientId: String,
        clientSecret: String,
        code: String,
        redirectUri: String,
        codeVerifier: String
    ): TokenBundle {
        val builder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", codeVerifier)
        if (clientSecret.isNotBlank()) {
            builder.add("client_secret", clientSecret)
        }
        return executeTokenRequest(GOOGLE_TOKEN_ENDPOINT, builder.build())
    }

    private fun refreshGoogleToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String
    ): TokenBundle {
        val builder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
        if (clientSecret.isNotBlank()) {
            builder.add("client_secret", clientSecret)
        }
        return executeTokenRequest(GOOGLE_TOKEN_ENDPOINT, builder.build())
    }

    private fun executeTokenRequest(endpoint: String, form: FormBody): TokenBundle {
        val req = Request.Builder().url(endpoint).post(form).build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                val errMsg = json?.optString("error_description")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${resp.code}"
                throw IllegalStateException("Token exchange failed: $errMsg")
            }
            val access = json.optString("access_token")
            if (access.isBlank()) {
                throw IllegalStateException("OAuth response did not include access_token")
            }
            val refresh = json.optString("refresh_token")
            val expiresInSec = json.optLong("expires_in", 3600L).coerceAtLeast(60L)
            return TokenBundle(
                accessToken = access,
                refreshToken = refresh,
                expiresAtMs = System.currentTimeMillis() + expiresInSec * 1000L
            )
        }
    }

    private fun fetchM365Email(accessToken: String): String {
        val req = Request.Builder()
            .url("https://graph.microsoft.com/v1.0/me?\$select=mail,userPrincipalName")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                val obj = JSONObject(resp.body?.string().orEmpty())
                obj.optString("mail").takeIf { it.isNotBlank() }
                    ?: obj.optString("userPrincipalName").orEmpty()
            }
        }.getOrDefault("")
    }

    private fun fetchGoogleEmail(accessToken: String): String {
        val req = Request.Builder()
            .url("https://www.googleapis.com/oauth2/v2/userinfo")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                JSONObject(resp.body?.string().orEmpty()).optString("email").orEmpty()
            }
        }.getOrDefault("")
    }

    private fun openLoopbackSocket(preferredPort: Int): ServerSocket {
        if (preferredPort > 0) {
            runCatching {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("127.0.0.1", preferredPort))
                    soTimeout = 180_000
                }
            }
        }
        return ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("127.0.0.1", 0))
            soTimeout = 180_000
        }
    }

    private fun listenLoopbackAsync(
        socket: ServerSocket,
        expectedState: String,
        onCode: (Result<String>) -> Unit
    ) {
        scope.launch {
            try {
                socket.accept().use { clientConn ->
                    val reader = BufferedReader(InputStreamReader(clientConn.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    val path = requestLine.split(" ").getOrNull(1).orEmpty()
                    val uri = Uri.parse("http://localhost$path")
                    val err = uri.getQueryParameter("error")
                    val errDesc = uri.getQueryParameter("error_description")
                    val code = uri.getQueryParameter("code")
                    val state = uri.getQueryParameter("state")

                    val ok = err == null && !code.isNullOrBlank() && state == expectedState
                    val html = if (ok) {
                        "<html><body style='font-family:sans-serif;text-align:center;padding:48px'><h2>Harkenizer Connected!</h2><p>You can close this browser tab and return to Harkenizer.</p></body></html>"
                    } else {
                        "<html><body style='font-family:sans-serif;text-align:center;padding:48px'><h2>Sign-in could not complete</h2><p>${errDesc ?: err ?: "Invalid OAuth state"}</p></body></html>"
                    }
                    val respBytes = (
                        "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\n" +
                            "Content-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html"
                        ).toByteArray(StandardCharsets.UTF_8)
                    clientConn.getOutputStream().write(respBytes)
                    clientConn.getOutputStream().flush()

                    if (ok) {
                        onCode(Result.success(code!!))
                    } else {
                        onCode(Result.failure(IllegalStateException(errDesc ?: err ?: "OAuth sign-in failed")))
                    }
                }
            } catch (e: Exception) {
                onCode(Result.failure(e))
            } finally {
                closeSocketQuietly(socket)
            }
        }
    }

    private fun closeSocketQuietly(socket: ServerSocket?) {
        runCatching { socket?.close() }
    }

    companion object {
        private const val TAG = "DirectOAuthManager"
        private const val PREFERRED_M365_PORT = 3000

        private const val M365_AUTH_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
        private const val M365_TOKEN_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/token"
        private const val M365_SCOPES =
            "openid profile email offline_access User.Read Mail.Read Mail.ReadWrite Calendars.ReadWrite Tasks.ReadWrite"

        private const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        private const val GOOGLE_SCOPES =
            "openid email https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/gmail.compose https://www.googleapis.com/auth/calendar https://www.googleapis.com/auth/tasks"

        fun randomBase64Url(numBytes: Int): String {
            val bytes = ByteArray(numBytes)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun sha256Base64Url(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }
    }
}
