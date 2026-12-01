package com.dzeck.ailocal.inference

import kotlinx.serialization.Serializable

/**
 * A GGUF model registered in the Model Store. The file itself stays where
 * the SAF document picker found it; [uriString] holds the persisted
 * content URI with a long-lived read grant.
 */
@Serializable
data class ModelInfo(
    val id: Long,
    val displayName: String,
    val uriString: String,
    val sizeBytes: Long = 0L,
    val addedAt: Long = 0L,
    val capability: ModelCapability = ModelCapability()
) {
    val sizeLabel: String
        get() = when {
            sizeBytes <= 0 -> ""
            sizeBytes >= 1L shl 30 -> String.format("%.1f GB", sizeBytes / 1e9)
            else -> String.format("%.0f MB", sizeBytes / 1e6)
        }
}
