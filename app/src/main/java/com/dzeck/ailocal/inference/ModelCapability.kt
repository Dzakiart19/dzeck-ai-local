package com.dzeck.ailocal.inference

import kotlinx.serialization.Serializable

/**
 * Verified capability metadata for an installed GGUF model.
 *
 * Everything defaults to unsupported/unknown: a model is only marked
 * tool-calling capable after the "Uji tool calling" check (or a manual
 * verification by the user) passes against the real model.
 */
@Serializable
data class ModelCapability(
    val supportsToolCalling: Boolean = false,
    /** Chat template id, e.g. "chatml", "llama3", "gemma". Empty = auto. */
    val chatTemplate: String = "",
    /** Verified tool-call format: none | qwen | hermes | llama3-json | json-fallback. */
    val toolFormat: String = "none",
    val supportedContextLength: Int = 4096,
    val supportsParallelToolCalls: Boolean = false,
    /** UNTESTED | PASSED | FAILED | INTEGRATION_PENDING. */
    val testStatus: String = "UNTESTED"
) {
    fun testStatusEnum(): CapabilityTestStatus = runCatching {
        CapabilityTestStatus.valueOf(testStatus)
    }.getOrDefault(CapabilityTestStatus.UNTESTED)

    companion object {
        val TOOL_FORMATS = listOf("none", "qwen", "hermes", "llama3-json", "json-fallback")
    }
}

enum class CapabilityTestStatus { UNTESTED, PASSED, FAILED, INTEGRATION_PENDING }
