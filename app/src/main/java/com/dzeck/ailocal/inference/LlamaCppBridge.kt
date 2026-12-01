package com.dzeck.ailocal.inference

/**
 * JNI surface of the native bridge (app/src/main/cpp/dzeck_llama.c).
 *
 * The library load is wrapped in try/catch: when the shared library is
 * missing or built from the skeleton, [isLibraryLoaded] stays false and the
 * engine reports EngineState.INTEGRATION_PENDING instead of crashing.
 * Never call the external functions without checking [isLibraryLoaded].
 */
object LlamaCppBridge {

    val isLibraryLoaded: Boolean = try {
        System.loadLibrary("dzeck_llama")
        true
    } catch (unsatisfiedLinkError: UnsatisfiedLinkError) {
        false
    } catch (exception: Exception) {
        false
    }

    /** Diagnostic string reported by the native layer, e.g. for the test UI. */
    fun engineVersion(): String? =
        if (isLibraryLoaded) runCatching { nativeEngineVersion() }.getOrNull() else null

    external fun nativeEngineVersion(): String

    /** Allocates a native context; returns 0 when unavailable. */
    external fun nativeCreate(): Long

    external fun nativeLoadModel(
        handle: Long,
        modelPath: String,
        contextLength: Int,
        threads: Int,
        gpuLayers: Int
    ): Boolean

    /**
     * Starts a completion. requestJson shape is documented in
     * dzeck_llama.c: { "messages": [...], "tools": [...], "options": {...} }.
     */
    external fun nativeStartCompletion(handle: Long, requestJson: String): Boolean

    /** Next streamed fragment, or null when generation finished. */
    external fun nativeNextToken(handle: Long): String?

    /** "stop" | "tool_calls" | "length" | "error". */
    external fun nativeFinishReason(handle: Long): String

    /**
     * Structured tool calls as a JSON array
     * [{"id":"...","name":"...","arguments":{...}}], or "[]".
     */
    external fun nativeToolCallsJson(handle: Long): String

    external fun nativeStopCompletion(handle: Long)

    /**
     * Last native error message for diagnostics (honest failure text), or
     * null when the last operation did not fail.
     */
    external fun nativeLastError(handle: Long): String?

    external fun nativeFree(handle: Long)
}
