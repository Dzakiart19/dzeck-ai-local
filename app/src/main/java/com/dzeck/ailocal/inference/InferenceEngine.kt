package com.dzeck.ailocal.inference

import com.dzeck.ailocal.agent.AgentToolCall
import com.dzeck.ailocal.agent.ToolDefinition
import kotlinx.coroutines.flow.StateFlow

/** Lifecycle of the local inference engine. */
enum class EngineState {
    /** No model loaded yet. */
    NOT_LOADED,

    /** A model is being loaded into memory. */
    LOADING,

    /** A model is loaded and generation is possible. */
    READY,

    /** The llama.cpp JNI bridge is not wired up yet (skeleton build). */
    INTEGRATION_PENDING,

    /** The last load or generation failed. */
    ERROR
}

enum class FinishReason { STOP, TOOL_CALLS, LENGTH, CANCELLED, ERROR }

/**
 * Raised when the llama.cpp native library is missing or the vendored
 * engine is not wired up. The message is intentionally user-facing.
 */
class EngineNotIntegratedException(
    message: String = DEFAULT_MESSAGE
) : Exception(message) {
    companion object {
        const val DEFAULT_MESSAGE = "llama.cpp engine belum diintegrasikan - lihat README"
    }
}

class ModelNotLoadedException(message: String = "Model belum dimuat") : Exception(message)

class InferenceException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class InferenceParams(
    val contextLength: Int = 4096,
    val threads: Int = 4,
    val gpuLayers: Int = 0,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val maxTokens: Int = 1024
)

/**
 * Provider-independent conversation representation handed to the engine.
 * AssistantToolCalls and ToolResult preserve the correlation IDs needed to
 * replay the round trip inside the model's chat template.
 */
sealed class ModelMessage {
    abstract val role: String

    data class System(val content: String) : ModelMessage() {
        override val role: String get() = "system"
    }

    data class User(val content: String) : ModelMessage() {
        override val role: String get() = "user"
    }

    data class Assistant(val content: String) : ModelMessage() {
        override val role: String get() = "assistant"
    }

    data class AssistantToolCalls(
        val content: String,
        val toolCalls: List<AgentToolCall>
    ) : ModelMessage() {
        override val role: String get() = "assistant"
    }

    data class ToolResult(
        val toolCallId: String,
        val toolName: String,
        val content: String
    ) : ModelMessage() {
        override val role: String get() = "tool"
    }
}

data class InferenceResult(
    val text: String,
    val toolCalls: List<AgentToolCall> = emptyList(),
    val finishReason: FinishReason = FinishReason.STOP
)

/**
 * Local inference engine abstraction. The only implementation is
 * [LlamaCppEngine]; the interface exists so the agent loop never depends on
 * llama.cpp specifics.
 */
interface InferenceEngine {

    val state: StateFlow<EngineState>

    /** Short human-readable status for UI display. */
    val statusMessage: StateFlow<String>

    /** The model currently resident in memory, if any. */
    val loadedModel: ModelInfo?

    suspend fun loadModel(model: ModelInfo, params: InferenceParams): Result<Unit>

    /**
     * Runs one generation round over [messages]. When [tools] is non-empty
     * the engine renders tool schemas using the model's verified format and
     * parses structured tool-call output into typed [AgentToolCall]s.
     * [onToken] receives visible streamed text (tool-call markup is filtered).
     */
    suspend fun generate(
        messages: List<ModelMessage>,
        tools: List<ToolDefinition> = emptyList(),
        params: InferenceParams = InferenceParams(),
        onToken: suspend (String) -> Unit = {}
    ): InferenceResult

    /** Asks the current generation to stop as soon as possible. */
    fun cancel()

    fun unload()
}
