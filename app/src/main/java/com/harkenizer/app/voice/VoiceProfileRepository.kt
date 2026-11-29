package com.harkenizer.app.voice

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
import java.io.File

private val Context.voiceProfileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "voice_profiles_prefs"
)

/**
 * Persists enrolled Voice Profiles in DataStore and manages their local reference .wav clips.
 */
class VoiceProfileRepository(private val context: Context) {

    private val profilesKey = stringPreferencesKey("voice_profiles_json")

    val profilesDir: File = File(context.filesDir, "voice_profiles").apply { mkdirs() }

    val profilesFlow: Flow<List<VoiceProfile>> = context.voiceProfileDataStore.data.map { prefs ->
        parseProfiles(prefs[profilesKey])
    }

    suspend fun getProfiles(): List<VoiceProfile> {
        return profilesFlow.first()
    }

    suspend fun getProfileById(id: String): VoiceProfile? {
        return getProfiles().firstOrNull { it.id == id }
    }

    fun newSampleFileForProfile(profileId: String): File {
        profilesDir.mkdirs()
        return File(profilesDir, "voice_${profileId}_${System.currentTimeMillis()}.wav")
    }

    suspend fun upsertProfile(profile: VoiceProfile) {
        context.voiceProfileDataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesKey]).toMutableList()
            val idx = current.indexOfFirst { it.id == profile.id }
            if (idx >= 0) {
                val oldPath = current[idx].audioFilePath
                if (oldPath != profile.audioFilePath) {
                    runCatching { File(oldPath).delete() }
                }
                current[idx] = profile.copy(updatedAtMs = System.currentTimeMillis())
            } else {
                current.add(profile)
            }
            prefs[profilesKey] = serializeProfiles(current)
        }
    }

    suspend fun renameProfile(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        context.voiceProfileDataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesKey]).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0) {
                current[idx] = current[idx].copy(name = clean, updatedAtMs = System.currentTimeMillis())
                prefs[profilesKey] = serializeProfiles(current)
            }
        }
    }

    suspend fun deleteProfile(id: String) {
        context.voiceProfileDataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesKey]).toMutableList()
            val target = current.firstOrNull { it.id == id }
            if (target != null) {
                runCatching { File(target.audioFilePath).delete() }
                current.removeAll { it.id == id }
                prefs[profilesKey] = serializeProfiles(current)
            }
        }
    }

    private fun parseProfiles(raw: String?): List<VoiceProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { VoiceProfile.fromJson(it) }
            }.filter { File(it.audioFilePath).exists() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeProfiles(profiles: List<VoiceProfile>): String {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }
}
