package com.dzeck.ailocal.tools.file

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.documentsDataStore by preferencesDataStore(name = "dzeck_documents")

/** A user-attached document registered through the SAF picker. */
@Serializable
data class StoredDocument(
    val id: String,
    val name: String,
    val uri: String,
    val sizeBytes: Long = 0L,
    val mimeType: String = "",
    val addedAt: Long = 0L
)

/**
 * Registry of user documents picked via ACTION_OPEN_DOCUMENT with persisted
 * read grants. No broad storage permission is ever requested; the app can
 * only read URIs the user explicitly selected.
 */
class SafDocumentStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val documents: Flow<List<StoredDocument>> = context.documentsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { preferences ->
            decode(preferences[KEY_DOCUMENTS]).sortedByDescending { it.addedAt }
        }

    /** Registers a picked document (already holding a persistable grant). */
    suspend fun add(uri: Uri): StoredDocument {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (securityException: SecurityException) {
            // Provider did not offer a persistable grant; keep it for this run.
        }
        val document = StoredDocument(
            id = "doc-" + java.util.UUID.randomUUID().toString().take(8),
            name = queryName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "dokumen",
            uri = uri.toString(),
            sizeBytes = querySize(uri),
            mimeType = context.contentResolver.getType(uri) ?: "",
            addedAt = System.currentTimeMillis()
        )
        context.documentsDataStore.edit { preferences ->
            preferences[KEY_DOCUMENTS] = json.encodeToString(decode(preferences[KEY_DOCUMENTS]) + document)
        }
        return document
    }

    suspend fun remove(documentId: String) {
        val current = documents.first()
        val target = current.firstOrNull { it.id == documentId } ?: return
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(target.uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        context.documentsDataStore.edit { preferences ->
            preferences[KEY_DOCUMENTS] =
                json.encodeToString(decode(preferences[KEY_DOCUMENTS]).filterNot { it.id == documentId })
        }
    }

    /** Looks a document up by exact id or by (case-insensitive) name. */
    suspend fun find(idOrName: String): StoredDocument? {
        val list = documents.first()
        return list.firstOrNull { it.id == idOrName }
            ?: list.firstOrNull { it.name.equals(idOrName.trim(), ignoreCase = true) }
    }

    fun open(document: StoredDocument): java.io.InputStream? = try {
        context.contentResolver.openInputStream(Uri.parse(document.uri))
    } catch (exception: Exception) {
        null
    }

    private fun decode(raw: String?): List<StoredDocument> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<StoredDocument>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
            } else 0L
        }
    }.getOrNull() ?: 0L

    companion object {
        private val KEY_DOCUMENTS = stringPreferencesKey("documents_json")
    }
}
