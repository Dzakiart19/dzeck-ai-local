package com.dzeck.ailocal.inference

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.modelDataStore by preferencesDataStore(name = "dzeck_model_store")

/** URI scheme prefix for models that live in the app's own storage. */
private const val FILE_URI_PREFIX = "file://"

/**
 * Registers GGUF models and persists the list plus per-model capabilities
 * in DataStore. Entries come either from the Storage Access Framework
 * (persistable content URIs) or from [ModelDownloader] (plain file URIs
 * inside the app's own storage, which need no grant and are deleted
 * together with the registry entry).
 *
 * No broad storage permission is requested: every SAF URI comes from
 * ACTION_OPEN_DOCUMENT with a persistable read grant.
 */
class ModelStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val MODELS_JSON = stringPreferencesKey("models_json")
        val ACTIVE_MODEL_ID = longPreferencesKey("active_model_id")
    }

    val models: Flow<List<ModelInfo>> = context.modelDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { preferences ->
            decodeModels(preferences[Keys.MODELS_JSON]).sortedByDescending { it.addedAt }
        }

    val activeModelId: Flow<Long?> = context.modelDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { preferences -> preferences[Keys.ACTIVE_MODEL_ID] }

    val activeModel: Flow<ModelInfo?> =
        combine(models, activeModelId) { list, activeId ->
            list.firstOrNull { it.id == activeId }
        }

    /** Registers a picked GGUF document. Returns the created entry or null. */
    suspend fun addModel(uri: Uri): ModelInfo? {
        return try {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (securityException: SecurityException) {
                // Some providers do not offer persistable grants; the URI
                // may still be readable for this session.
            }
            val displayName = queryDisplayName(uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "model.gguf"
            val model = ModelInfo(
                id = System.currentTimeMillis(),
                displayName = displayName.removeSuffix(".gguf").ifBlank { displayName },
                uriString = uri.toString(),
                sizeBytes = querySize(uri),
                addedAt = System.currentTimeMillis(),
                capability = ModelCapability()
            )
            persist { current -> current + model }
            model
        } catch (exception: Exception) {
            null
        }
    }

    /**
     * Registers a GGUF file that already lives in app storage, e.g. one
     * that [ModelDownloader] fetched. The returned entry points at the
     * file through a plain file:// URI, which needs no persistable grant.
     */
    suspend fun addLocalModel(
        file: File,
        displayName: String,
        capability: ModelCapability
    ): ModelInfo? {
        return try {
            val model = ModelInfo(
                id = System.currentTimeMillis(),
                displayName = displayName,
                uriString = Uri.fromFile(file).toString(),
                sizeBytes = file.length(),
                addedAt = System.currentTimeMillis(),
                capability = capability
            )
            persist { current -> current + model }
            model
        } catch (exception: Exception) {
            null
        }
    }

    suspend fun removeModel(modelId: Long) {
        val model = models.first().firstOrNull { it.id == modelId } ?: return
        // Release the persisted permission if we held one.
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(model.uriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        // Models we downloaded ourselves live under filesDir; deleting the
        // registry entry must also remove the file, otherwise the multi-GB
        // download lingers as an orphan nothing can clean up.
        if (model.uriString.startsWith(FILE_URI_PREFIX)) {
            runCatching {
                val path = Uri.parse(model.uriString).path
                if (path != null) {
                    val file = File(path)
                    val filesRoot = context.filesDir.canonicalPath
                    if (file.canonicalPath.startsWith(filesRoot + File.separator)) {
                        file.delete()
                    }
                }
            }
        }
        context.modelDataStore.edit { preferences ->
            val current = decodeModels(preferences[Keys.MODELS_JSON])
            preferences[Keys.MODELS_JSON] =
                json.encodeToString(current.filterNot { it.id == modelId })
            if (preferences[Keys.ACTIVE_MODEL_ID] == modelId) {
                preferences.remove(Keys.ACTIVE_MODEL_ID)
            }
        }
    }

    suspend fun setActiveModel(modelId: Long?) {
        context.modelDataStore.edit { preferences ->
            if (modelId == null) {
                preferences.remove(Keys.ACTIVE_MODEL_ID)
            } else {
                preferences[Keys.ACTIVE_MODEL_ID] = modelId
            }
        }
    }

    suspend fun updateCapability(modelId: Long, capability: ModelCapability) {
        persist { current ->
            current.map { model ->
                if (model.id == modelId) model.copy(capability = capability) else model
            }
        }
    }

    /**
     * Persists a new version of the model list. [transform] receives the
     * current list inside the DataStore edit so the read-modify-write is
     * atomic; every list writer funnels through this helper.
     */
    private suspend fun persist(transform: (List<ModelInfo>) -> List<ModelInfo>) {
        context.modelDataStore.edit { preferences ->
            val current = decodeModels(preferences[Keys.MODELS_JSON])
            preferences[Keys.MODELS_JSON] = json.encodeToString(transform(current))
        }
    }

    private fun decodeModels(raw: String?): List<ModelInfo> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ModelInfo>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex) else null
            } else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else 0L
            } else 0L
        }
    }.getOrNull() ?: 0L
}
