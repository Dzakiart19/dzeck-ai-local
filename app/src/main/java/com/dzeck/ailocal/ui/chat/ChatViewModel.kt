package com.dzeck.ailocal.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dzeck.ailocal.agent.AgentEvent
import com.dzeck.ailocal.agent.AgentExecutionPolicy
import com.dzeck.ailocal.agent.AgentPhase
import com.dzeck.ailocal.agent.AppMode
import com.dzeck.ailocal.agent.ToolEventRecord
import com.dzeck.ailocal.agent.TurnResult
import com.dzeck.ailocal.agent.TurnStatus
import com.dzeck.ailocal.data.db.ConversationDao
import com.dzeck.ailocal.data.db.ConversationEntity
import com.dzeck.ailocal.data.db.DbJson
import com.dzeck.ailocal.data.db.MessageDao
import com.dzeck.ailocal.data.db.MessageEntity
import com.dzeck.ailocal.data.prefs.SettingsData
import com.dzeck.ailocal.data.prefs.SettingsRepository
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.inference.EngineNotIntegratedException
import com.dzeck.ailocal.inference.EngineState
import com.dzeck.ailocal.inference.InferenceEngine
import com.dzeck.ailocal.inference.InferenceParams
import com.dzeck.ailocal.inference.ModelInfo
import com.dzeck.ailocal.inference.ModelMessage
import com.dzeck.ailocal.inference.ModelStore
import com.dzeck.ailocal.search.SearchCitation
import com.dzeck.ailocal.tools.file.SafDocumentStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** UI model of one chat message. */
data class UiMessage(
    val id: Long,
    val role: String,
    val content: String,
    val isStreaming: Boolean = false,
    val toolEvents: List<UiToolEvent> = emptyList(),
    val citations: List<SearchCitation> = emptyList(),
    val note: String? = null,
    val timestamp: Long
) {
    val isUser: Boolean get() = role == "user"
}

/** UI model of one tool execution, driven only by real lifecycle events. */
data class UiToolEvent(
    val toolCallId: String,
    val toolName: String,
    val running: Boolean,
    val status: String,
    val title: String,
    val argumentsJson: String,
    val resultPreview: String? = null,
    val errorCode: String? = null,
    val durationMs: Long? = null
)

data class ChatUiState(
    val conversationId: Long? = null,
    val conversationTitle: String = "",
    val mode: AppMode = AppMode.CHAT,
    val messages: List<UiMessage> = emptyList(),
    val agentRunning: Boolean = false,
    val agentPhase: AgentPhase = AgentPhase.IDLE,
    val iteration: Int = 0,
    val maxIterations: Int = 8,
    val activeModelName: String? = null,
    val engineStatus: String = "",
    val enginePending: Boolean = false,
    val draft: String = "",
    val attachedDocumentName: String? = null
) {
    val showWelcome: Boolean get() = messages.isEmpty() && !agentRunning
}

class ChatViewModel(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val settingsRepository: SettingsRepository,
    private val modelStore: ModelStore,
    private val engine: InferenceEngine,
    private val orchestrator: com.dzeck.ailocal.agent.AgentOrchestrator,
    private val documentStore: SafDocumentStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    val conversations: StateFlow<List<ConversationEntity>> = conversationDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var turnJob: Job? = null
    private var messagesJob: Job? = null
    private var settingsCache: SettingsData = SettingsData()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                settingsCache = settings
                _uiState.update { it.copy(mode = settings.mode, maxIterations = settings.maxIterations) }
            }
        }
        viewModelScope.launch {
            modelStore.activeModel.collect { model ->
                _uiState.update {
                    it.copy(
                        activeModelName = model?.displayName,
                        engineStatus = engine.statusMessage.value
                    )
                }
            }
        }
        viewModelScope.launch {
            engine.state.collect { state ->
                _uiState.update {
                    it.copy(
                        enginePending = state == EngineState.INTEGRATION_PENDING,
                        engineStatus = engine.statusMessage.value
                    )
                }
            }
        }
        viewModelScope.launch {
            engine.statusMessage.collect { message ->
                _uiState.update { it.copy(engineStatus = message) }
            }
        }
    }

    fun setDraft(text: String) {
        _uiState.update { it.copy(draft = text) }
    }

    fun setMode(mode: AppMode) {
        _uiState.update { it.copy(mode = mode) }
        viewModelScope.launch {
            settingsRepository.setMode(mode)
            val conversationId = _uiState.value.conversationId
            if (conversationId != null) {
                conversationDao.updateMode(conversationId, mode.name, System.currentTimeMillis())
            }
        }
    }

    fun newChat() {
        turnJob?.cancel()
        messagesJob?.cancel()
        _uiState.update {
            ChatUiState(
                mode = it.mode,
                maxIterations = it.maxIterations,
                activeModelName = it.activeModelName,
                engineStatus = it.engineStatus,
                enginePending = it.enginePending
            )
        }
    }

    fun selectConversation(conversationId: Long) {
        turnJob?.cancel()
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            val conversation = conversationDao.getById(conversationId) ?: return@launch
            _uiState.update {
                it.copy(
                    conversationId = conversation.id,
                    conversationTitle = conversation.title,
                    mode = AppMode.fromName(conversation.mode)
                )
            }
            messageDao.observeForConversation(conversationId).collect { entities ->
                if (_uiState.value.conversationId != conversationId) return@collect
                _uiState.update { state ->
                    state.copy(
                        messages = entities.map { entity ->
                            UiMessage(
                                id = entity.id,
                                role = entity.role,
                                content = entity.content,
                                toolEvents = DbJson.decodeToolEvents(entity.toolEventsJson)
                                    .map { it.toUi() },
                                citations = DbJson.decodeCitations(entity.citationsJson),
                                note = entity.note,
                                timestamp = entity.createdAt
                            )
                        }
                    )
                }
            }
        }
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch {
            conversationDao.delete(conversationId)
            if (_uiState.value.conversationId == conversationId) {
                newChat()
            }
        }
    }

    /** Registers an attached document (SAF) for the file tools. */
    fun registerDocument(uri: Uri) {
        viewModelScope.launch {
            val document = documentStore.add(uri)
            _uiState.update { it.copy(attachedDocumentName = document.name) }
        }
    }

    fun clearAttachedDocument() {
        _uiState.update { it.copy(attachedDocumentName = null) }
    }

    fun stop() {
        engine.cancel()
        turnJob?.cancel()
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _uiState.value.agentRunning) return
        turnJob = viewModelScope.launch { runTurn(trimmed) }
    }

    private suspend fun runTurn(userText: String) {
        val mode = _uiState.value.mode
        val now = System.currentTimeMillis()

        // 1. Ensure a conversation exists.
        val conversationId = _uiState.value.conversationId ?: createConversation(userText, mode)

        // 2. Persist and display the user message.
        val userMessageId = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = "user",
                content = userText,
                createdAt = now
            )
        )
        _uiState.update { state ->
            state.copy(
                draft = "",
                messages = state.messages + UiMessage(
                    id = userMessageId,
                    role = "user",
                    content = userText,
                    timestamp = now
                )
            )
        }

        // 3. Engine preconditions - always honest, never fake.
        val activeModel = modelStore.activeModel.first()
        when {
            engine.state.value == EngineState.INTEGRATION_PENDING -> {
                persistAssistantNote(
                    conversationId,
                    EngineNotIntegratedException.DEFAULT_MESSAGE
                )
                return
            }

            activeModel == null -> {
                persistAssistantNote(
                    conversationId,
                    "Belum ada model aktif. Buka Model Store di menu samping untuk menambahkan file GGUF."
                )
                return
            }

            engine.state.value != EngineState.READY -> {
                _uiState.update { it.copy(agentRunning = true, agentPhase = AgentPhase.MODEL_THINKING) }
                val loadResult = engine.loadModel(
                    model = activeModel,
                    params = InferenceParams(
                        contextLength = activeModel.capability.supportedContextLength
                            .coerceIn(512, 16_384),
                        threads = (Runtime.getRuntime().availableProcessors() / 2)
                            .coerceIn(2, 8),
                        temperature = 0.7f
                    )
                )
                if (loadResult.isFailure) {
                    _uiState.update { it.copy(agentRunning = false, agentPhase = AgentPhase.IDLE) }
                    persistAssistantNote(
                        conversationId,
                        loadResult.exceptionOrNull()?.message
                            ?: "Gagal memuat model ${activeModel.displayName}."
                    )
                    return
                }
            }
        }

        executeAgentTurn(conversationId, mode, activeModel)
    }

    private suspend fun executeAgentTurn(conversationId: Long, mode: AppMode, model: ModelInfo) {
        val turnId = UUID.randomUUID().toString()
        val policy = AgentExecutionPolicy(
            maxIterations = settingsCache.maxIterations.coerceIn(2, 16)
        )
        val placeholderId = -System.currentTimeMillis()
        val liveRecords = mutableListOf<ToolEventRecord>()
        val now = System.currentTimeMillis()

        _uiState.update { state ->
            state.copy(
                agentRunning = true,
                agentPhase = AgentPhase.MODEL_THINKING,
                iteration = 0,
                messages = state.messages + UiMessage(
                    id = placeholderId,
                    role = "assistant",
                    content = "",
                    isStreaming = true,
                    timestamp = now
                )
            )
        }

        val history = buildModelHistory(conversationId)

        var outcome: TurnResult? = null
        var cancelledNote: String? = null
        try {
            outcome = orchestrator.runTurn(
                conversationId = conversationId,
                turnId = turnId,
                history = history,
                mode = mode,
                policy = policy,
                isToolEnabled = { name -> settingsCache.isToolEnabled(name) },
                onEvent = { event -> onAgentEvent(event, placeholderId, liveRecords) }
            )
        } catch (cancellation: CancellationException) {
            cancelledNote = "Dihentikan oleh pengguna."
            // Mark any still-running tool card as cancelled - honest UI state.
            updateLiveMessage(placeholderId) { message ->
                message.copy(
                    toolEvents = message.toolEvents.map { toolEvent ->
                        if (toolEvent.running) {
                            toolEvent.copy(running = false, status = "CANCELLED", title = toolEvent.title)
                        } else {
                            toolEvent
                        }
                    }
                )
            }
        }

        val finalState = _uiState.value.messages.lastOrNull { it.id == placeholderId }
        val content = finalState?.content.orEmpty()
        val citations = finalState?.citations.orEmpty()
        val note = cancelledNote ?: outcome?.note

        // Records to persist: finished ones plus synthesized CANCELLED
        // records for anything still marked running at termination time.
        val persistedRecords = liveRecords.toList() + finalState?.toolEvents.orEmpty()
            .filter { it.running || liveRecords.none { record -> record.toolCallId == it.toolCallId } }
            .map { toolEvent ->
                ToolEventRecord(
                    toolCallId = toolEvent.toolCallId,
                    toolName = toolEvent.toolName,
                    status = "CANCELLED",
                    title = toolEvent.title,
                    argumentsJson = toolEvent.argumentsJson,
                    resultPreview = toolEvent.resultPreview,
                    errorCode = toolEvent.errorCode,
                    durationMs = toolEvent.durationMs,
                    timestamp = 0L
                )
            }
        val hasContent = content.isNotBlank() || note != null || persistedRecords.isNotEmpty()

        withContext(NonCancellable) {
            if (hasContent) {
                val insertedId = messageDao.insert(
                    MessageEntity(
                        conversationId = conversationId,
                        role = "assistant",
                        content = content,
                        toolEventsJson = DbJson.encodeToolEvents(persistedRecords),
                        citationsJson = DbJson.encodeCitations(citations),
                        note = note,
                        createdAt = System.currentTimeMillis()
                    )
                )
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { message ->
                            if (message.id == placeholderId) {
                                message.copy(
                                    id = insertedId,
                                    isStreaming = false,
                                    note = note,
                                    citations = if (citations.isNotEmpty()) citations else message.citations
                                )
                            } else {
                                message
                            }
                        }
                    )
                }
            } else {
                _uiState.update { state ->
                    state.copy(messages = state.messages.filterNot { it.id == placeholderId })
                }
            }
            conversationDao.touch(conversationId, System.currentTimeMillis())
        }

        _uiState.update {
            it.copy(agentRunning = false, agentPhase = AgentPhase.IDLE, iteration = 0)
        }
    }

    /** Maps real orchestrator events onto the live assistant message. */
    private fun onAgentEvent(
        event: AgentEvent,
        placeholderId: Long,
        liveRecords: MutableList<ToolEventRecord>
    ) {
        when (event) {
            is AgentEvent.ModelRequestStarted -> _uiState.update {
                it.copy(agentPhase = AgentPhase.MODEL_THINKING, iteration = event.iteration)
            }

            is AgentEvent.TokenDelta -> updateLiveMessage(placeholderId) { message ->
                message.copy(content = message.content + event.text)
            }

            is AgentEvent.ToolExecutionStarted -> {
                _uiState.update { it.copy(agentPhase = AgentPhase.TOOL_EXECUTING) }
                updateLiveMessage(placeholderId) { message ->
                    message.copy(
                        toolEvents = message.toolEvents + UiToolEvent(
                            toolCallId = event.toolCallId,
                            toolName = event.toolName,
                            running = true,
                            status = "RUNNING",
                            title = event.title,
                            argumentsJson = ""
                        )
                    )
                }
            }

            is AgentEvent.ToolCallRejected -> {
                _uiState.update { it.copy(agentPhase = AgentPhase.TOOL_EXECUTING) }
                updateLiveMessage(placeholderId) { message ->
                    message.copy(
                        toolEvents = message.toolEvents + UiToolEvent(
                            toolCallId = event.toolCallId,
                            toolName = event.toolName,
                            running = false,
                            status = "ERROR",
                            title = "Ditolak: ${event.toolName}",
                            argumentsJson = "",
                            errorCode = event.errorCode,
                            resultPreview = event.message
                        )
                    )
                }
            }

            is AgentEvent.ToolExecutionFinished -> {
                liveRecords += event.record
                updateLiveMessage(placeholderId) { message ->
                    message.copy(
                        toolEvents = message.toolEvents.map { toolEvent ->
                            if (toolEvent.toolCallId == event.record.toolCallId) {
                                event.record.toUi()
                            } else {
                                toolEvent
                            }
                        }
                    )
                }
            }

            is AgentEvent.BudgetExhausted -> updateLiveMessage(placeholderId) { message ->
                message.copy(note = event.reason + " Jawaban berikut mungkin tidak lengkap.")
            }

            is AgentEvent.TurnCancelled -> Unit

            is AgentEvent.TurnStarted -> Unit

            is AgentEvent.ModelResponse -> Unit

            is AgentEvent.TurnCompleted -> Unit
        }
    }

    private fun updateLiveMessage(
        placeholderId: Long,
        transform: (UiMessage) -> UiMessage
    ) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { message ->
                    if (message.id == placeholderId) transform(message) else message
                }
            )
        }
    }

    private suspend fun createConversation(firstMessage: String, mode: AppMode): Long {
        val now = System.currentTimeMillis()
        val id = conversationDao.insert(
            ConversationEntity(
                title = firstMessage.take(48).ifBlank { "Obrolan baru" },
                mode = mode.name,
                createdAt = now,
                updatedAt = now
            )
        )
        _uiState.update {
            it.copy(
                conversationId = id,
                conversationTitle = firstMessage.take(48).ifBlank { "Obrolan baru" }
            )
        }
        return id
    }

    /** History from the DB: system prompt is added by the orchestrator. */
    private suspend fun buildModelHistory(conversationId: Long): List<ModelMessage> {
        val entities = messageDao.getForConversation(conversationId)
        return entities
            .takeLast(MAX_HISTORY_MESSAGES)
            .mapNotNull { entity ->
                when (entity.role) {
                    "user" -> ModelMessage.User(entity.content)
                    "assistant" -> if (entity.content.isNotBlank()) {
                        ModelMessage.Assistant(entity.content)
                    } else {
                        null
                    }

                    else -> null
                }
            }
    }

    /** Saves an honest assistant note without running the agent. */
    private suspend fun persistAssistantNote(conversationId: Long, note: String) {
        val now = System.currentTimeMillis()
        val id = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = "assistant",
                content = "",
                note = note,
                createdAt = now
            )
        )
        _uiState.update { state ->
            state.copy(
                messages = state.messages + UiMessage(
                    id = id,
                    role = "assistant",
                    content = "",
                    note = note,
                    timestamp = now
                )
            )
        }
        conversationDao.touch(conversationId, now)
    }

    private fun ToolEventRecord.toUi(): UiToolEvent = UiToolEvent(
        toolCallId = toolCallId,
        toolName = toolName,
        running = false,
        status = status,
        title = title,
        argumentsJson = argumentsJson,
        resultPreview = resultPreview,
        errorCode = errorCode,
        durationMs = durationMs
    )

    companion object {
        private const val MAX_HISTORY_MESSAGES = 24

        fun provideFactory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    ChatViewModel(
                        conversationDao = container.database.conversationDao(),
                        messageDao = container.database.messageDao(),
                        settingsRepository = container.settingsRepository,
                        modelStore = container.modelStore,
                        engine = container.inferenceEngine,
                        orchestrator = container.agentOrchestrator,
                        documentStore = container.safDocumentStore
                    )
                }
            }
    }
}
