package com.dzeck.ailocal.inference

import android.content.Context
import android.net.Uri
import com.dzeck.ailocal.agent.AgentToolCall
import com.dzeck.ailocal.agent.ToolDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * llama.cpp engine implementation.
 *
 * Design notes:
 *  - All JNI access goes through [LlamaCppBridge]; when the native library
 *    is missing the engine reports INTEGRATION_PENDING and every generate()
 *    call fails with [EngineNotIntegratedException]. The UI then shows the
 *    honest message instead of pretending to work.
 *  - Model files are resolved to plain filesystem paths before crossing JNI:
 *    downloaded models (file://) pass straight through, SAF documents
 *    (content://) are copied once into filesDir/models so the native loader
 *    can mmap them (and the copy survives URI-grant revocation).
 *  - The request payload (messages + tools + sampling options) is rendered
 *    to JSON here; chat-template application, tool-schema injection and
 *    tool-call extraction run inside the vendored llama.cpp layer
 *    (common_chat_session, see app/src/main/cpp/dzeck_llama.cpp).
 *  - Structured tool calls arrive as a JSON array from the native contract
 *    and are parsed by [toolCallParser]; the StreamFilter remains as a
 *    safety net for streamed markup tags.
 */
class LlamaCppEngine(
    private val appContext: Context,
    private val toolCallParser: com.dzeck.ailocal.agent.ToolCallParser
) : InferenceEngine {

    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(EngineState.NOT_LOADED)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _statusMessage = MutableStateFlow("")
    override val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val lock = Any()

    override var loadedModel: ModelInfo? = null
        private set

    private var nativeHandle: Long = 0L

    /** Handle of an in-flight model load, so cancel() can abort loading. */
    @Volatile
    private var loadingHandle: Long = 0L

    @Volatile
    private var cancelRequested: Boolean = false

    init {
        if (!LlamaCppBridge.isLibraryLoaded) {
            _state.value = EngineState.INTEGRATION_PENDING
            _statusMessage.value = EngineNotIntegratedException.DEFAULT_MESSAGE
        } else {
            _statusMessage.value = "Engine ditemukan. Belum ada model dimuat."
        }
    }

    override suspend fun loadModel(model: ModelInfo, params: InferenceParams): Result<Unit> =
        withContext(Dispatchers.Default) {
            if (!LlamaCppBridge.isLibraryLoaded) {
                _state.value = EngineState.INTEGRATION_PENDING
                _statusMessage.value = EngineNotIntegratedException.DEFAULT_MESSAGE
                return@withContext Result.failure(EngineNotIntegratedException())
            }

            // Resolve the file path (copies SAF documents) before taking the
            // engine lock - the copy is IO work, not a critical section.
            _state.value = EngineState.LOADING
            val modelPath = try {
                resolveModelPath(model)
            } catch (exception: Exception) {
                _state.value = EngineState.NOT_LOADED
                _statusMessage.value =
                    exception.message ?: "Gagal menyiapkan file model ${model.displayName}."
                return@withContext Result.failure(exception)
            }

            synchronized(lock) {
                unloadLocked()
                _state.value = EngineState.LOADING
                _statusMessage.value = "Memuat model ${model.displayName}..."
                val handle = LlamaCppBridge.nativeCreate()
                if (handle == 0L) {
                    _state.value = EngineState.NOT_LOADED
                    _statusMessage.value = "Engine native tidak tersedia."
                    return@synchronized Result.failure(InferenceException(_statusMessage.value))
                }
                loadingHandle = handle
                cancelRequested = false
                try {
                    val loaded = LlamaCppBridge.nativeLoadModel(
                        handle,
                        modelPath,
                        params.contextLength,
                        params.threads,
                        params.gpuLayers
                    )
                    if (!loaded) {
                        val nativeError = LlamaCppBridge.nativeLastError(handle)
                        LlamaCppBridge.nativeFree(handle)
                        _state.value = EngineState.NOT_LOADED
                        _statusMessage.value = nativeError?.takeIf { it.isNotBlank() }
                            ?: "Gagal memuat model ${model.displayName}."
                        return@synchronized Result.failure(InferenceException(_statusMessage.value))
                    }
                    nativeHandle = handle
                    loadedModel = model
                    _state.value = EngineState.READY
                    _statusMessage.value = "Model aktif: ${model.displayName}"
                    Result.success(Unit)
                } catch (exception: Exception) {
                    runCatching { LlamaCppBridge.nativeFree(handle) }
                    if (_state.value == EngineState.LOADING) {
                        _state.value = EngineState.NOT_LOADED
                        _statusMessage.value =
                            exception.message ?: "Gagal memuat model ${model.displayName}."
                    }
                    Result.failure(exception)
                } finally {
                    loadingHandle = 0L
                }
            }
        }

    /**
     * Resolves the model URI to a plain filesystem path for the native
     * loader. SAF documents are copied once into the app's private models
     * directory (filesDir/models/saf-<id>.gguf).
     */
    private suspend fun resolveModelPath(model: ModelInfo): String =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(model.uriString)
            when (uri.scheme?.lowercase()) {
                "file" -> uri.path
                    ?: throw InferenceException("Path model tidak valid: ${model.uriString}")

                else -> {
                    val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }
                    val target = File(modelsDir, "saf-${model.id}.gguf")
                    if (target.isFile && target.length() > 0L) {
                        return@withContext target.absolutePath
                    }
                    _statusMessage.value =
                        "Menyalin model ke penyimpanan aplikasi (${model.displayName})..."
                    val source = appContext.contentResolver.openInputStream(uri)
                        ?: throw InferenceException(
                            "Tidak dapat membuka file model. Izin akses mungkin telah dicabut - " +
                                "daftarkan ulang model dari Model Store."
                        )
                    val part = File(modelsDir, "saf-${model.id}.gguf.part")
                    try {
                        source.use { input ->
                            part.outputStream().use { output ->
                                input.copyTo(output, bufferSize = 64 * 1024)
                            }
                        }
                        if (!part.renameTo(target)) {
                            throw InferenceException("Gagal menyimpan salinan model.")
                        }
                    } catch (exception: Exception) {
                        part.delete()
                        throw exception
                    }
                    _statusMessage.value = "Memuat model ${model.displayName}..."
                    target.absolutePath
                }
            }
        }

    override suspend fun generate(
        messages: List<ModelMessage>,
        tools: List<ToolDefinition>,
        params: InferenceParams,
        onToken: suspend (String) -> Unit
    ): InferenceResult = withContext(Dispatchers.Default) {
        if (_state.value != EngineState.READY || nativeHandle == 0L) {
            throw ModelNotLoadedException(_statusMessage.value.ifBlank { "Model belum dimuat" })
        }
        val requestJson = buildRequestPayload(messages, tools, params)
        cancelRequested = false
        if (!LlamaCppBridge.nativeStartCompletion(nativeHandle, requestJson)) {
            val nativeError = LlamaCppBridge.nativeLastError(nativeHandle)
            throw InferenceException(
                nativeError?.takeIf { it.isNotBlank() } ?: "Native completion gagal dimulai"
            )
        }

        val streamFilter = toolCallParser.createStreamFilter()
        val visibleText = StringBuilder()
        try {
            while (isActive && !cancelRequested) {
                val fragment = LlamaCppBridge.nativeNextToken(nativeHandle) ?: break
                val visible = streamFilter.process(fragment) ?: continue
                if (visible.isNotEmpty()) {
                    visibleText.append(visible)
                    onToken(visible)
                }
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { LlamaCppBridge.nativeStopCompletion(nativeHandle) }
            }
        }
        streamFilter.drain()?.let { trailing ->
            if (trailing.isNotEmpty()) {
                visibleText.append(trailing)
                onToken(trailing)
            }
        }

        val finishReason = when (LlamaCppBridge.nativeFinishReason(nativeHandle)) {
            "stop" -> FinishReason.STOP
            "tool_calls" -> FinishReason.TOOL_CALLS
            "length" -> FinishReason.LENGTH
            "cancelled" -> FinishReason.CANCELLED
            else -> if (cancelRequested) FinishReason.CANCELLED else FinishReason.ERROR
        }

        val structuredCalls = toolCallParser.parseStructuredToolCalls(
            LlamaCppBridge.nativeToolCallsJson(nativeHandle)
        )
        val streamedCalls = streamFilter.extractedCalls()
        val toolCalls = (structuredCalls + streamedCalls).distinctBy { it.id }

        InferenceResult(
            text = visibleText.toString(),
            toolCalls = toolCalls,
            finishReason = if (toolCalls.isNotEmpty()) FinishReason.TOOL_CALLS else finishReason
        )
    }

    override fun cancel() {
        cancelRequested = true
        if (LlamaCppBridge.isLibraryLoaded) {
            if (nativeHandle != 0L) {
                runCatching { LlamaCppBridge.nativeStopCompletion(nativeHandle) }
            }
            // Abort an in-flight model load via the progress callback.
            val loading = loadingHandle
            if (loading != 0L && loading != nativeHandle) {
                runCatching { LlamaCppBridge.nativeStopCompletion(loading) }
            }
        }
    }

    override fun unload() {
        synchronized(lock) { unloadLocked() }
    }

    private fun unloadLocked() {
        if (nativeHandle != 0L) {
            runCatching { LlamaCppBridge.nativeFree(nativeHandle) }
            nativeHandle = 0L
        }
        loadedModel = null
        if (_state.value != EngineState.INTEGRATION_PENDING) {
            _state.value = EngineState.NOT_LOADED
            _statusMessage.value = "Belum ada model dimuat."
        }
    }

    private fun buildRequestPayload(
        messages: List<ModelMessage>,
        tools: List<ToolDefinition>,
        params: InferenceParams
    ): String {
        val messagesArray = buildJsonArray {
            for (message in messages) {
                add(
                    when (message) {
                        is ModelMessage.System -> buildJsonObject {
                            put("role", "system")
                            put("content", message.content)
                        }

                        is ModelMessage.User -> buildJsonObject {
                            put("role", "user")
                            put("content", message.content)
                        }

                        is ModelMessage.Assistant -> buildJsonObject {
                            put("role", "assistant")
                            put("content", message.content)
                        }

                        is ModelMessage.AssistantToolCalls -> buildJsonObject {
                            put("role", "assistant")
                            if (message.content.isNotBlank()) {
                                put("content", message.content)
                            }
                            put(
                                "tool_calls",
                                buildJsonArray {
                                    for (call in message.toolCalls) {
                                        add(buildJsonObject {
                                            put("id", call.id)
                                            put("type", "function")
                                            put(
                                                "function",
                                                buildJsonObject {
                                                    put("name", call.name)
                                                    put("arguments", parseArguments(call.argumentsJson))
                                                }
                                            )
                                        })
                                    }
                                }
                            )
                        }

                        is ModelMessage.ToolResult -> buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", message.toolCallId)
                            put("name", message.toolName)
                            put("content", message.content)
                        }
                    }
                )
            }
        }
        val toolsArray = buildJsonArray {
            for (tool in tools) {
                add(
                    buildJsonObject {
                        put("type", "function")
                        put(
                            "function",
                            buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", parseSchema(tool.parametersJsonSchema))
                            }
                        )
                    }
                )
            }
        }
        val options = buildJsonObject {
            put("temperature", params.temperature)
            put("top_p", params.topP)
            put("max_tokens", params.maxTokens)
        }
        return buildJsonObject {
            put("messages", messagesArray)
            put("tools", toolsArray)
            put("options", options)
        }.toString()
    }

    private fun parseArguments(argumentsJson: String): JsonObject = try {
        json.parseToJsonElement(argumentsJson).jsonObject
    } catch (exception: Exception) {
        JsonObject(emptyMap())
    }

    private fun parseSchema(schemaJson: String): JsonObject = try {
        json.parseToJsonElement(schemaJson).jsonObject
    } catch (exception: Exception) {
        JsonObject(emptyMap())
    }
}
