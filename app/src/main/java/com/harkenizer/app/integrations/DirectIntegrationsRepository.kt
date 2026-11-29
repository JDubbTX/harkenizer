package com.harkenizer.app.integrations

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.harkenizer.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.directIntegrationsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "harkenizer_direct_integrations"
)

data class M365ConnectorState(
    val enabled: Boolean = true,
    val clientId: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val accountEmail: String = "",
    val lastError: String? = null
) {
    val isSignedIn: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
}

data class GoogleConnectorState(
    val enabled: Boolean = true,
    val clientId: String = "",
    val clientSecret: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val accountEmail: String = "",
    val lastError: String? = null
) {
    val isSignedIn: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
}

data class DirectIntegrationsState(
    val m365: M365ConnectorState = M365ConnectorState(),
    val google: GoogleConnectorState = GoogleConnectorState()
)

/**
 * Persists credentials and OAuth tokens for direct Microsoft 365 (Graph) and Google (Gmail/Calendar/Tasks)
 * integrations without needing an external MCP server.
 */
class DirectIntegrationsRepository(private val context: Context) {

    private object Keys {
        val M365_ENABLED = booleanPreferencesKey("m365_enabled")
        val M365_CLIENT_ID = stringPreferencesKey("m365_client_id")
        val M365_ACCESS_TOKEN = stringPreferencesKey("m365_access_token")
        val M365_REFRESH_TOKEN = stringPreferencesKey("m365_refresh_token")
        val M365_EXPIRES_AT_MS = longPreferencesKey("m365_expires_at_ms")
        val M365_ACCOUNT_EMAIL = stringPreferencesKey("m365_account_email")
        val M365_LAST_ERROR = stringPreferencesKey("m365_last_error")

        val GOOGLE_ENABLED = booleanPreferencesKey("google_enabled")
        val GOOGLE_CLIENT_ID = stringPreferencesKey("google_client_id")
        val GOOGLE_CLIENT_SECRET = stringPreferencesKey("google_client_secret")
        val GOOGLE_ACCESS_TOKEN = stringPreferencesKey("google_access_token")
        val GOOGLE_REFRESH_TOKEN = stringPreferencesKey("google_refresh_token")
        val GOOGLE_EXPIRES_AT_MS = longPreferencesKey("google_expires_at_ms")
        val GOOGLE_ACCOUNT_EMAIL = stringPreferencesKey("google_account_email")
        val GOOGLE_LAST_ERROR = stringPreferencesKey("google_last_error")
    }

    val stateFlow: Flow<DirectIntegrationsState> = context.directIntegrationsDataStore.data.map { prefs ->
        val m365Id = (prefs[Keys.M365_CLIENT_ID] ?: "").ifBlank { BuildConfig.DEFAULT_M365_CLIENT_ID }
        val googleId = (prefs[Keys.GOOGLE_CLIENT_ID] ?: "").ifBlank { BuildConfig.DEFAULT_GOOGLE_CLIENT_ID }
        val googleSecret = (prefs[Keys.GOOGLE_CLIENT_SECRET] ?: "").ifBlank { BuildConfig.DEFAULT_GOOGLE_CLIENT_SECRET }
        DirectIntegrationsState(
            m365 = M365ConnectorState(
                enabled = prefs[Keys.M365_ENABLED] ?: true,
                clientId = m365Id,
                accessToken = prefs[Keys.M365_ACCESS_TOKEN] ?: "",
                refreshToken = prefs[Keys.M365_REFRESH_TOKEN] ?: "",
                tokenExpiresAtMs = prefs[Keys.M365_EXPIRES_AT_MS] ?: 0L,
                accountEmail = prefs[Keys.M365_ACCOUNT_EMAIL] ?: "",
                lastError = prefs[Keys.M365_LAST_ERROR]?.takeIf { it.isNotBlank() }
            ),
            google = GoogleConnectorState(
                enabled = prefs[Keys.GOOGLE_ENABLED] ?: true,
                clientId = googleId,
                clientSecret = googleSecret,
                accessToken = prefs[Keys.GOOGLE_ACCESS_TOKEN] ?: "",
                refreshToken = prefs[Keys.GOOGLE_REFRESH_TOKEN] ?: "",
                tokenExpiresAtMs = prefs[Keys.GOOGLE_EXPIRES_AT_MS] ?: 0L,
                accountEmail = prefs[Keys.GOOGLE_ACCOUNT_EMAIL] ?: "",
                lastError = prefs[Keys.GOOGLE_LAST_ERROR]?.takeIf { it.isNotBlank() }
            )
        )
    }

    suspend fun getState(): DirectIntegrationsState = stateFlow.first()

    suspend fun saveM365Config(clientId: String) {
        context.directIntegrationsDataStore.edit {
            it[Keys.M365_CLIENT_ID] = clientId.trim()
            it.remove(Keys.M365_LAST_ERROR)
        }
    }

    suspend fun setM365Enabled(enabled: Boolean) {
        context.directIntegrationsDataStore.edit { it[Keys.M365_ENABLED] = enabled }
    }

    suspend fun setM365Error(error: String?) {
        context.directIntegrationsDataStore.edit {
            if (error.isNullOrBlank()) it.remove(Keys.M365_LAST_ERROR)
            else it[Keys.M365_LAST_ERROR] = error
        }
    }

    suspend fun saveM365Tokens(
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        accountEmail: String
    ) {
        context.directIntegrationsDataStore.edit {
            it[Keys.M365_ENABLED] = true
            it[Keys.M365_ACCESS_TOKEN] = accessToken
            if (refreshToken.isNotBlank()) it[Keys.M365_REFRESH_TOKEN] = refreshToken
            it[Keys.M365_EXPIRES_AT_MS] = expiresAtMs
            if (accountEmail.isNotBlank()) it[Keys.M365_ACCOUNT_EMAIL] = accountEmail
            it.remove(Keys.M365_LAST_ERROR)
        }
    }

    suspend fun signOutM365() {
        context.directIntegrationsDataStore.edit {
            it.remove(Keys.M365_ACCESS_TOKEN)
            it.remove(Keys.M365_REFRESH_TOKEN)
            it.remove(Keys.M365_EXPIRES_AT_MS)
            it.remove(Keys.M365_ACCOUNT_EMAIL)
            it.remove(Keys.M365_LAST_ERROR)
        }
    }

    suspend fun saveGoogleConfig(clientId: String, clientSecret: String) {
        context.directIntegrationsDataStore.edit {
            it[Keys.GOOGLE_CLIENT_ID] = clientId.trim()
            it[Keys.GOOGLE_CLIENT_SECRET] = clientSecret.trim()
            it.remove(Keys.GOOGLE_LAST_ERROR)
        }
    }

    suspend fun setGoogleEnabled(enabled: Boolean) {
        context.directIntegrationsDataStore.edit { it[Keys.GOOGLE_ENABLED] = enabled }
    }

    suspend fun setGoogleError(error: String?) {
        context.directIntegrationsDataStore.edit {
            if (error.isNullOrBlank()) it.remove(Keys.GOOGLE_LAST_ERROR)
            else it[Keys.GOOGLE_LAST_ERROR] = error
        }
    }

    suspend fun saveGoogleTokens(
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        accountEmail: String
    ) {
        context.directIntegrationsDataStore.edit {
            it[Keys.GOOGLE_ENABLED] = true
            it[Keys.GOOGLE_ACCESS_TOKEN] = accessToken
            if (refreshToken.isNotBlank()) it[Keys.GOOGLE_REFRESH_TOKEN] = refreshToken
            it[Keys.GOOGLE_EXPIRES_AT_MS] = expiresAtMs
            if (accountEmail.isNotBlank()) it[Keys.GOOGLE_ACCOUNT_EMAIL] = accountEmail
            it.remove(Keys.GOOGLE_LAST_ERROR)
        }
    }

    suspend fun signOutGoogle() {
        context.directIntegrationsDataStore.edit {
            it.remove(Keys.GOOGLE_ACCESS_TOKEN)
            it.remove(Keys.GOOGLE_REFRESH_TOKEN)
            it.remove(Keys.GOOGLE_EXPIRES_AT_MS)
            it.remove(Keys.GOOGLE_ACCOUNT_EMAIL)
            it.remove(Keys.GOOGLE_LAST_ERROR)
        }
    }
}
