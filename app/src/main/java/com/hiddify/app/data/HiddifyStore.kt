package com.hiddify.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hiddify.app.model.AppSettings
import com.hiddify.app.model.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.hiddifyDataStore: DataStore<Preferences> by preferencesDataStore(name = "hiddify_prefs")

data class PersistedState(
    val profiles: List<Profile>,
    val activeProfileId: String?,
    val selectedProxyTag: String?,
    val settings: AppSettings,
)

class HiddifyStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val PROFILES = stringPreferencesKey("profiles_json")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val SELECTED_PROXY_TAG = stringPreferencesKey("selected_proxy_tag")
        val SETTINGS = stringPreferencesKey("settings_json")
    }

    val stateFlow: Flow<PersistedState> = context.hiddifyDataStore.data.map { prefs ->
        val profiles = prefs[Keys.PROFILES]?.let { raw ->
            runCatching { json.decodeFromString<List<Profile>>(raw) }.getOrNull()
        } ?: emptyList()

        val settings = prefs[Keys.SETTINGS]?.let { raw ->
            runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull()
        } ?: AppSettings()

        PersistedState(
            profiles = profiles,
            activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID],
            selectedProxyTag = prefs[Keys.SELECTED_PROXY_TAG],
            settings = settings,
        )
    }

    suspend fun saveProfiles(profiles: List<Profile>, activeProfileId: String?) {
        context.hiddifyDataStore.edit { prefs ->
            prefs[Keys.PROFILES] = json.encodeToString(profiles)
            if (activeProfileId != null) {
                prefs[Keys.ACTIVE_PROFILE_ID] = activeProfileId
            } else {
                prefs.remove(Keys.ACTIVE_PROFILE_ID)
            }
        }
    }

    suspend fun saveSelectedProxy(tag: String?) {
        context.hiddifyDataStore.edit { prefs ->
            if (tag != null) prefs[Keys.SELECTED_PROXY_TAG] = tag
            else prefs.remove(Keys.SELECTED_PROXY_TAG)
        }
    }

    suspend fun saveSettings(settings: AppSettings) {
        context.hiddifyDataStore.edit { prefs ->
            prefs[Keys.SETTINGS] = json.encodeToString(settings)
        }
    }

    fun exportSettingsJson(settings: AppSettings): String = json.encodeToString(settings)

    fun importSettingsJson(raw: String): Result<AppSettings> = runCatching {
        json.decodeFromString<AppSettings>(raw)
    }
}
