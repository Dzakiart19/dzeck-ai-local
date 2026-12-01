@file:OptIn(ExperimentalMaterial3Api::class)

package com.dzeck.ailocal.ui.modelstore

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.inference.CatalogModel
import com.dzeck.ailocal.inference.EngineState
import com.dzeck.ailocal.inference.InferenceParams
import com.dzeck.ailocal.inference.ModelCapability
import com.dzeck.ailocal.inference.ModelCatalog
import com.dzeck.ailocal.inference.ModelDownloader
import com.dzeck.ailocal.inference.ModelInfo
import com.dzeck.ailocal.ui.components.ConfirmDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Tool-call format options: display label to persisted value. */
private val TOOL_FORMAT_OPTIONS = listOf(
    "none" to "NONE",
    "qwen" to "QWEN",
    "hermes" to "HERMES",
    "llama3-json" to "LLAMA31",
    "json-fallback" to "JSON"
)

/**
 * Per-preset download state. DONE strictly means "file downloaded and
 * registered" - it never claims the engine is running; "siap pakai" is
 * derived in the UI from the engine state plus [doneModelId].
 */
data class PresetDownloadState(
    val phase: Phase = Phase.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val error: String? = null,
    val doneModelId: Long? = null
) {
    enum class Phase { IDLE, DOWNLOADING, DONE, FAILED }
}

data class ModelStoreUiState(
    val models: List<ModelInfo> = emptyList(),
    val activeModelId: Long? = null,
    val engineState: EngineState = EngineState.NOT_LOADED,
    val engineStatus: String = "",
    val loadedModelId: Long? = null,
    /** Download state per catalog preset id. */
    val downloads: Map<String, PresetDownloadState> = emptyMap()
)

/**
 * ViewModel for the model store screen. Registers and edits GGUF models
 * through [com.dzeck.ailocal.inference.ModelStore]; loading goes through the
 * real inference engine and every failure is surfaced honestly via
 * [ModelStoreUiState.engineStatus].
 */
class ModelStoreViewModel(private val container: AppContainer) : ViewModel() {

    private val modelStore = container.modelStore
    private val engine = container.inferenceEngine
    private val downloader = ModelDownloader(container.appContext)

    /** One in-flight download job per catalog preset id (Main-confined). */
    private val downloadJobs = mutableMapOf<String, Job>()

    /** Monotonic generation per preset id; a superseded download may never
     * touch the UI state of the download that replaced it. */
    private val downloadGenerations = ConcurrentHashMap<String, Long>()

    private val _uiState = MutableStateFlow(ModelStoreUiState())
    val uiState: StateFlow<ModelStoreUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            modelStore.models.collect { models ->
                _uiState.update {
                    it.copy(
                        models = models,
                        downloads = it.downloads.withDerivedPresetStates(models)
                    )
                }
            }
        }
        viewModelScope.launch {
            modelStore.activeModelId.collect { activeId ->
                _uiState.update { it.copy(activeModelId = activeId) }
            }
        }
        viewModelScope.launch {
            engine.state.collect { value ->
                _uiState.update {
                    it.copy(
                        engineState = value,
                        engineStatus = engine.statusMessage.value,
                        loadedModelId = engine.loadedModel?.id
                    )
                }
            }
        }
        viewModelScope.launch {
            engine.statusMessage.collect { message ->
                _uiState.update {
                    it.copy(
                        engineStatus = message,
                        loadedModelId = engine.loadedModel?.id
                    )
                }
            }
        }
    }

    /** Registers a picked GGUF document; the first model becomes active. */
    fun addModel(uri: Uri) {
        viewModelScope.launch {
            val added = modelStore.addModel(uri) ?: return@launch
            if (modelStore.models.first().size == 1) {
                modelStore.setActiveModel(added.id)
            }
        }
    }

    fun removeModel(modelId: Long) {
        viewModelScope.launch {
            if (engine.loadedModel?.id == modelId) {
                engine.unload()
            }
            modelStore.removeModel(modelId)
        }
    }

    fun makeActive(modelId: Long) {
        viewModelScope.launch { modelStore.setActiveModel(modelId) }
    }

    fun updateCapability(modelId: Long, capability: ModelCapability) {
        viewModelScope.launch { modelStore.updateCapability(modelId, capability) }
    }

    /** Loads the model into the engine and marks it as the chat model. */
    fun loadModel(model: ModelInfo) {
        viewModelScope.launch {
            modelStore.setActiveModel(model.id)
            engine.loadModel(
                model = model,
                params = InferenceParams(
                    contextLength = model.capability.supportedContextLength
                        .coerceIn(512, 16_384),
                    threads = (Runtime.getRuntime().availableProcessors() / 2)
                        .coerceIn(2, 8),
                    temperature = 0.7f
                )
            )
        }
    }

    /**
     * Downloads a catalog preset end to end: fetch the GGUF, register it,
     * make it active and load it into the engine. Every step that fails
     * surfaces honestly on the preset card; retrying a preset whose file
     * is already on disk skips the network and goes straight to load.
     */
    fun downloadPreset(model: CatalogModel) {
        val active = _uiState.value.downloads[model.id]
        if (active?.phase == PresetDownloadState.Phase.DOWNLOADING) return
        downloadJobs.remove(model.id)?.cancel()
        // Generation token: state writes from a superseded job (a retry
        // that raced a still-running cancel) are always ignored.
        val generation = downloadGenerations.merge(model.id, 1L, Long::plus)
        val isCurrent: () -> Boolean = { downloadGenerations[model.id] == generation }

        val job = viewModelScope.launch {
            if (isCurrent()) {
                setDownloadState(
                    model.id,
                    PresetDownloadState(
                        phase = PresetDownloadState.Phase.DOWNLOADING,
                        totalBytes = model.approxSizeBytes
                    )
                )
            }
            try {
                val modelsDir = ModelDownloader.modelsDir(container.appContext)
                val targetFile = File(modelsDir, model.fileName)
                val file = if (targetFile.isFile && targetFile.length() > 0L) {
                    targetFile
                } else {
                    downloader.download(
                        url = model.url,
                        fileName = model.fileName,
                        contentLengthHint = model.approxSizeBytes
                    ) { progress ->
                        // Guarded twice: a cancel or a newer download that
                        // raced the IO thread must not be overwritten.
                        if (isCurrent()) {
                            _uiState.update { state ->
                                val current = state.downloads[model.id]
                                if (current?.phase == PresetDownloadState.Phase.DOWNLOADING) {
                                    state.copy(
                                        downloads = state.downloads + (
                                            model.id to current.copy(
                                                downloadedBytes = progress.downloadedBytes,
                                                totalBytes = progress.totalBytes,
                                                bytesPerSecond = progress.bytesPerSecond
                                            )
                                            )
                                    )
                                } else {
                                    state
                                }
                            }
                        }
                    }
                }

                val fileUri = Uri.fromFile(file).toString()
                val existing = modelStore.models.first()
                    .firstOrNull { it.uriString == fileUri }
                val registered = existing
                    ?: modelStore.addLocalModel(file, model.displayName, presetCapability(model))
                if (registered == null) {
                    if (isCurrent()) {
                        setDownloadState(
                            model.id,
                            PresetDownloadState(
                                phase = PresetDownloadState.Phase.FAILED,
                                error = "File terunduh, tetapi gagal didaftarkan ke daftar model."
                            )
                        )
                    }
                    return@launch
                }

                modelStore.setActiveModel(registered.id)
                // The file is on disk and registered: that is all DONE
                // claims. Loading continues below; "Siap dipakai" is
                // derived from the engine state in the UI.
                if (isCurrent()) {
                    setDownloadState(
                        model.id,
                        PresetDownloadState(
                            phase = PresetDownloadState.Phase.DONE,
                            downloadedBytes = file.length(),
                            totalBytes = file.length(),
                            doneModelId = registered.id
                        )
                    )
                }
                engine.loadModel(
                    model = registered,
                    params = InferenceParams(
                        contextLength = registered.capability.supportedContextLength
                            .coerceIn(512, 16_384),
                        threads = (Runtime.getRuntime().availableProcessors() / 2)
                            .coerceIn(2, 8),
                        temperature = 0.7f
                    )
                ).onFailure { failure ->
                    // The engine message (e.g. integration pending) must be
                    // shown as-is - never pretend the model is ready.
                    if (isCurrent()) {
                        setDownloadState(
                            model.id,
                            PresetDownloadState(
                                phase = PresetDownloadState.Phase.FAILED,
                                error = failure.message
                                    ?: "Model terunduh tetapi gagal dimuat ke engine.",
                                doneModelId = registered.id
                            )
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                // Cancelled by the user (or scope teardown): the downloader
                // has already deleted the partial file.
                if (isCurrent()) {
                    setDownloadState(
                        model.id,
                        PresetDownloadState(
                            phase = PresetDownloadState.Phase.FAILED,
                            error = "Dihentikan."
                        )
                    )
                }
            } catch (failure: Exception) {
                if (isCurrent()) {
                    setDownloadState(
                        model.id,
                        PresetDownloadState(
                            phase = PresetDownloadState.Phase.FAILED,
                            error = failure.message ?: "Unduhan gagal."
                        )
                    )
                }
            }
        }
        downloadJobs[model.id] = job
    }

    /**
     * Stops an in-flight download. The partial file is removed by the
     * downloader's own NonCancellable cleanup once the IO loop notices
     * the cancellation.
     */
    fun cancelDownload(id: String) {
        downloadJobs.remove(id)?.cancel()
        _uiState.update { state ->
            val current = state.downloads[id]
            if (current?.phase == PresetDownloadState.Phase.DOWNLOADING) {
                state.copy(
                    downloads = state.downloads + (
                        id to current.copy(
                            phase = PresetDownloadState.Phase.FAILED,
                            error = "Dihentikan."
                        )
                        )
                )
            } else {
                state
            }
        }
    }

    private fun setDownloadState(id: String, state: PresetDownloadState) {
        _uiState.update { current ->
            current.copy(downloads = current.downloads + (id to state))
        }
    }

    /** Capability recorded for a downloaded preset. Tool-format claims
     * come from the model card and stay UNTESTED until verified. */
    private fun presetCapability(preset: CatalogModel): ModelCapability =
        ModelCapability(
            supportsToolCalling = preset.supportsToolCalling,
            chatTemplate = "",
            toolFormat = TOOL_FORMAT_OPTIONS.firstOrNull { it.second == preset.toolFormat }
                ?.first ?: "none",
            supportedContextLength = preset.contextLength,
            supportsParallelToolCalls = false,
            testStatus = "UNTESTED"
        )

    /**
     * Derives preset states from the registry: a preset whose file is
     * already registered starts as DONE (app restart, reinstall), and a
     * DONE preset whose entry was deleted goes back to IDLE. Active and
     * failed downloads are never overwritten.
     */
    private fun Map<String, PresetDownloadState>.withDerivedPresetStates(
        models: List<ModelInfo>
    ): Map<String, PresetDownloadState> {
        val result = toMutableMap()
        val modelsDir = ModelDownloader.modelsDir(container.appContext)
        ModelCatalog.MODELS.forEach { preset ->
            val fileUri = Uri.fromFile(File(modelsDir, preset.fileName)).toString()
            val registered = models.firstOrNull { it.uriString == fileUri }
            val current = result[preset.id]
            result[preset.id] = when {
                (current == null || current.phase == PresetDownloadState.Phase.IDLE) &&
                    registered != null ->
                    PresetDownloadState(
                        phase = PresetDownloadState.Phase.DONE,
                        downloadedBytes = registered.sizeBytes,
                        totalBytes = registered.sizeBytes,
                        doneModelId = registered.id
                    )

                current?.phase == PresetDownloadState.Phase.DONE && registered == null ->
                    PresetDownloadState()

                else -> current ?: PresetDownloadState()
            }
        }
        return result
    }

    companion object {
        fun provideFactory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ModelStoreViewModel(container) }
            }
    }
}

/** Model store: manage installed GGUF models and their capabilities. */
@Composable
fun ModelStoreScreen(
    container: AppContainer,
    onBack: () -> Unit
) {
    val viewModel: ModelStoreViewModel =
        viewModel(factory = ModelStoreViewModel.provideFactory(container))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<ModelInfo?>(null) }

    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.addModel(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Model Store") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            AddModelCard(
                onAdd = { modelPicker.launch(arrayOf("application/octet-stream")) }
            )

            Spacer(Modifier.height(16.dp))
            DownloadableModelsSection(
                downloads = state.downloads,
                engineState = state.engineState,
                loadedModelId = state.loadedModelId,
                onDownload = viewModel::downloadPreset,
                onCancel = viewModel::cancelDownload
            )

            Spacer(Modifier.height(16.dp))
            EngineBanner(
                engineState = state.engineState,
                engineStatus = state.engineStatus
            )

            Spacer(Modifier.height(12.dp))
            if (state.models.isEmpty()) {
                EmptyModelsCard()
            } else {
                state.models.forEach { model ->
                    ModelCard(
                        model = model,
                        isActive = model.id == state.activeModelId,
                        isLoaded = model.id == state.loadedModelId,
                        engineState = state.engineState,
                        onMakeActive = { viewModel.makeActive(model.id) },
                        onLoad = { viewModel.loadModel(model) },
                        onDelete = { pendingDelete = model },
                        onSaveCapability = { capability ->
                            viewModel.updateCapability(model.id, capability)
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    pendingDelete?.let { model ->
        ConfirmDialog(
            title = "Hapus model?",
            message = if (model.uriString.startsWith("file://")) {
                // Downloaded model: the app owns the file and removes it too.
                "Model \"${model.displayName}\" akan dihapus dari daftar " +
                    "beserta file unduhannya dari penyimpanan aplikasi."
            } else {
                "Model \"${model.displayName}\" akan dilepas dari daftar. " +
                    "File GGUF asli di penyimpanan tidak dihapus."
            },
            confirmLabel = "Hapus",
            onConfirm = {
                viewModel.removeModel(model.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------------

@Composable
private fun AddModelCard(onAdd: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Model GGUF",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Pilih file GGUF di penyimpanan perangkat. File tidak disalin; " +
                    "aplikasi hanya menyimpan izin baca (URI) atas file yang Anda pilih.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onAdd) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Tambah model GGUF")
            }
        }
    }
}

@Composable
private fun EngineBanner(
    engineState: EngineState,
    engineStatus: String
) {
    if (engineState == EngineState.INTEGRATION_PENDING) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "llama.cpp belum diintegrasikan. Model tetap bisa " +
                        "didaftarkan dan diatur, tetapi tombol \"Muat model\" baru " +
                        "berfungsi setelah integrasi native (lihat README.md).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else if (engineStatus.isNotBlank()) {
        Text(
            text = engineStatus,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ---------------------------------------------------------------------------
// Downloadable presets
// ---------------------------------------------------------------------------

/**
 * Curated presets that download end to end with one tap. The download
 * button is the whole point of this section: tap it and the app fetches,
 * registers, activates and loads the model without leaving the screen.
 */
@Composable
private fun DownloadableModelsSection(
    downloads: Map<String, PresetDownloadState>,
    engineState: EngineState,
    loadedModelId: Long?,
    onDownload: (CatalogModel) -> Unit,
    onCancel: (String) -> Unit
) {
    Column {
        Text(
            text = "Unduh model",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Direkomendasikan untuk perangkat ini — unduh langsung dari Hugging Face.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        ModelCatalog.MODELS.forEachIndexed { index, preset ->
            if (index > 0) Spacer(Modifier.height(10.dp))
            PresetModelCard(
                preset = preset,
                state = downloads[preset.id] ?: PresetDownloadState(),
                engineState = engineState,
                loadedModelId = loadedModelId,
                onDownload = { onDownload(preset) },
                onCancel = { onCancel(preset.id) }
            )
        }
    }
}

@Composable
private fun PresetModelCard(
    preset: CatalogModel,
    state: PresetDownloadState,
    engineState: EngineState,
    loadedModelId: Long?,
    onDownload: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "≈ ${preset.sizeLabel} · ${quantizationLabel(preset)} · " +
                        "butuh RAM ${preset.minRamGb} GB",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = preset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            when (state.phase) {
                PresetDownloadState.Phase.IDLE ->
                    DownloadPresetButton(onDownload = onDownload)

                PresetDownloadState.Phase.DOWNLOADING ->
                    DownloadProgressIndicator(state = state, onCancel = onCancel)

                PresetDownloadState.Phase.DONE ->
                    DownloadDoneIndicator(
                        state = state,
                        engineState = engineState,
                        loadedModelId = loadedModelId
                    )

                PresetDownloadState.Phase.FAILED ->
                    DownloadFailedIndicator(state = state, onRetry = onDownload)
            }
        }
    }
}

/** The prominent circular download button the user taps to start a preset. */
@Composable
private fun DownloadPresetButton(onDownload: () -> Unit) {
    Surface(
        onClick = onDownload,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.size(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.FileDownload,
                contentDescription = "Unduh model",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun DownloadProgressIndicator(
    state: PresetDownloadState,
    onCancel: () -> Unit
) {
    val fraction = if (state.totalBytes > 0L) {
        (state.downloadedBytes.toFloat() / state.totalBytes.toFloat())
            .coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(horizontalAlignment = Alignment.End) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.width(120.dp),
            strokeCap = StrokeCap.Round
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (state.totalBytes > 0L) {
                "${(fraction * 100).toInt()}% · ${formatByteCount(state.downloadedBytes)} " +
                    "/ ${formatByteCount(state.totalBytes)}"
            } else {
                formatByteCount(state.downloadedBytes)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.bytesPerSecond > 0L) {
            Text(
                text = "${formatByteCount(state.bytesPerSecond)}/dtk",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onCancel,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Batalkan unduhan",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * DONE state. "Siap dipakai" is shown only when the engine really has
 * this model loaded and ready - never just because the file exists.
 */
@Composable
private fun DownloadDoneIndicator(
    state: PresetDownloadState,
    engineState: EngineState,
    loadedModelId: Long?
) {
    val ready = state.doneModelId != null &&
        loadedModelId == state.doneModelId &&
        engineState == EngineState.READY
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Tersimpan",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (ready) {
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary
            ) {
                Text(
                    text = "Siap dipakai",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun DownloadFailedIndicator(
    state: PresetDownloadState,
    onRetry: () -> Unit
) {
    Column(horizontalAlignment = Alignment.End) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.error ?: "Unduhan gagal.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.width(132.dp)
        )
        IconButton(
            onClick = onRetry,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "Coba lagi",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Quantization label derived from the preset's file name, e.g. "Q4_K_M". */
private fun quantizationLabel(preset: CatalogModel): String =
    preset.fileName.removeSuffix(".gguf").substringAfterLast('-').uppercase()

/** Short human-readable byte count, formatted like [ModelInfo.sizeLabel]. */
private fun formatByteCount(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1e9)
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / 1e6)
    else -> String.format("%.0f KB", bytes / 1e3)
}

@Composable
private fun EmptyModelsCard() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Belum ada model terpasang",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Cara menambahkan model:\n" +
                    "1. Unduh file model GGUF kuantisasi, misalnya " +
                    "Qwen2.5-3B-Instruct Q4_K_M atau Llama-3.2-3B-Instruct Q4_K_M " +
                    "dari Hugging Face.\n" +
                    "2. Simpan atau salin file tersebut ke penyimpanan perangkat, " +
                    "misalnya folder Download.\n" +
                    "3. Ketuk tombol \"Tambah model GGUF\" di atas lalu pilih file " +
                    "tersebut di pemilih file.\n\n" +
                    "Pilih model berukuran sesuai RAM perangkat; kuantisasi Q4 pada " +
                    "perangkat dengan RAM 6 GB adalah titik aman yang baik.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Model card
// ---------------------------------------------------------------------------

@Composable
private fun ModelCard(
    model: ModelInfo,
    isActive: Boolean,
    isLoaded: Boolean,
    engineState: EngineState,
    onMakeActive: () -> Unit,
    onLoad: () -> Unit,
    onDelete: () -> Unit,
    onSaveCapability: (ModelCapability) -> Unit
) {
    var expanded by remember(model.id) { mutableStateOf(false) }
    val capability = model.capability

    // Local editor state, reset whenever the stored capability changes.
    var supportsTools by remember(model.id, capability) {
        mutableStateOf(capability.supportsToolCalling)
    }
    var toolFormat by remember(model.id, capability) {
        mutableStateOf(capability.toolFormat)
    }
    var parallelToolCalls by remember(model.id, capability) {
        mutableStateOf(capability.supportsParallelToolCalls)
    }
    var contextLengthText by remember(model.id, capability) {
        mutableStateOf(capability.supportedContextLength.toString())
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(
                            model.sizeLabel.ifBlank { null },
                            "GGUF"
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isActive) {
                    StatusPill(text = "Aktif")
                    Spacer(Modifier.width(6.dp))
                }
                if (isLoaded) {
                    StatusPill(text = "Dimuat")
                    Spacer(Modifier.width(6.dp))
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) {
                            Icons.Rounded.ExpandLess
                        } else {
                            Icons.Rounded.ExpandMore
                        },
                        contentDescription = if (expanded) "Tutup detail" else "Buka detail"
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            CapabilityBadges(capability = capability)

            AnimatedVisibility(visible = expanded) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    SwitchRow(
                        label = "Mendukung tool calling",
                        checked = supportsTools,
                        onCheckedChange = { supportsTools = it }
                    )
                    SwitchRow(
                        label = "Panggilan tool paralel",
                        checked = parallelToolCalls,
                        onCheckedChange = { parallelToolCalls = it }
                    )
                    Spacer(Modifier.height(8.dp))
                    ToolFormatField(
                        selected = toolFormat,
                        onSelect = { toolFormat = it }
                    )
                    Spacer(Modifier.height(8.dp))
                    val contextInvalid = contextLengthText.toIntOrNull() == null
                    OutlinedTextField(
                        value = contextLengthText,
                        onValueChange = { value ->
                            contextLengthText = value.filter { it.isDigit() }.take(6)
                        },
                        label = { Text("Panjang konteks (token)") },
                        singleLine = true,
                        isError = contextInvalid,
                        supportingText = {
                            if (contextInvalid) {
                                Text("Masukkan angka antara 512 dan 65536")
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))

                    val parsedContext = contextLengthText.toIntOrNull()
                        ?.coerceIn(512, 65_536)
                        ?: capability.supportedContextLength
                    val loadEnabled = engineState != EngineState.INTEGRATION_PENDING &&
                        engineState != EngineState.LOADING

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Hapus model")
                        }
                        Spacer(Modifier.weight(1f))
                        if (!isActive) {
                            OutlinedButton(onClick = onMakeActive) {
                                Text("Jadikan aktif")
                            }
                        }
                        FilledTonalButton(
                            onClick = onLoad,
                            enabled = loadEnabled
                        ) {
                            if (engineState == EngineState.LOADING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Muat model")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            onSaveCapability(
                                ModelCapability(
                                    supportsToolCalling = supportsTools,
                                    chatTemplate = capability.chatTemplate,
                                    toolFormat = toolFormat,
                                    supportedContextLength = parsedContext,
                                    supportsParallelToolCalls = parallelToolCalls,
                                    testStatus = capability.testStatus
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Simpan kemampuan")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapabilityBadges(capability: ModelCapability) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        BadgeChip(
            text = "Tool calling: " + if (capability.supportsToolCalling) "Ya" else "Tidak"
        )
        BadgeChip(
            text = "Format: " + (
                TOOL_FORMAT_OPTIONS.firstOrNull { it.first == capability.toolFormat }
                    ?.second ?: capability.toolFormat
                )
        )
        BadgeChip(text = "Konteks: ${capability.supportedContextLength} token")
        BadgeChip(
            text = "Paralel: " + if (capability.supportsParallelToolCalls) "Ya" else "Tidak"
        )
    }
}

@Composable
private fun BadgeChip(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun StatusPill(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun ToolFormatField(
    selected: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = TOOL_FORMAT_OPTIONS.firstOrNull { it.first == selected }
        ?.second ?: selected.uppercase()

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text("Format tool call") },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            TOOL_FORMAT_OPTIONS.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    }
                )
            }
        }
    }
}
