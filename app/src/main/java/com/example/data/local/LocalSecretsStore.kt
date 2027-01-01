package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "ai_movie_maker_local")

class LocalSecretsStore(private val context: Context) {
    private val keyBackendUrl = stringPreferencesKey("backend_base_url")
    private val keyBackendToken = stringPreferencesKey("backend_api_token")

    val backendUrlFlow: Flow<String> = context.studioDataStore.data.map { prefs ->
        prefs[keyBackendUrl].orEmpty()
    }

    val backendTokenFlow: Flow<String> = context.studioDataStore.data.map { prefs ->
        prefs[keyBackendToken].orEmpty()
    }

    suspend fun getBackendUrl(): String = backendUrlFlow.first()

    suspend fun getBackendToken(): String = backendTokenFlow.first()

    suspend fun saveBackendConfig(url: String, token: String) {
        context.studioDataStore.edit { prefs ->
            prefs[keyBackendUrl] = url.trim().trimEnd('/')
            prefs[keyBackendToken] = token.trim()
        }
    }

    suspend fun clearBackendToken() {
        context.studioDataStore.edit { prefs ->
            prefs.remove(keyBackendToken)
        }
    }
}
