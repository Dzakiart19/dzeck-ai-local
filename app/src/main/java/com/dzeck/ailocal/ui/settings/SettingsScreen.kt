@file:OptIn(ExperimentalMaterial3Api::class)

package com.dzeck.ailocal.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.data.prefs.ThemePref
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.search.SearchProviderKind
import com.dzeck.ailocal.ui.components.ConfirmDialog
import com.dzeck.ailocal.ui.components.SectionHeader
import com.dzeck.ailocal.ui.components.ToolVisuals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Everything the settings screen renders. */
data class SettingsUiState(
    val searchProvider: String = "tavily",
    val tavilyKey: String = "",
    val braveKey: String = "",
    val maxIterations: Int = 8,
    val theme: ThemePref = ThemePref.SYSTEM,
    val toolToggles: Map<String, Boolean> = emptyMap(),
    val memoryCount: Int = 0,
    val traceCount: Int = 0,
    val secureStorageAvailable: Boolean = true
) {
    fun isToolEnabled(toolName: String): Boolean = toolToggles[toolName] ?: true
}

/**
 * Small ViewModel for the settings screen. Persists through
 * [com.dzeck.ailocal.data.prefs.SettingsRepository] (DataStore) while API keys
 * go to [com.dzeck.ailocal.data.prefs.SecureApiKeyStore] (encrypted).
 */
class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsRepository.settings.collect { settings ->
                _uiState.update {
                    it.copy(
                        searchProvider = settings.searchProvider,
                        maxIterations = settings.maxIterations,
                        theme = settings.theme,
                        toolToggles = settings.toolToggles
                    )
                }
            }
        }
        viewModelScope.launch {
            container.database.memoryDao().observeCount().collect { count ->
                _uiState.update { it.copy(memoryCount = count) }
            }
        }
        viewModelScope.launch {
            container.database.agentTraceDao().observeCount().collect { count ->
                _uiState.update { it.copy(traceCount = count) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Encrypted prefs access is blocking; read the initial keys once.
            val tavilyKey = container.secureApiKeyStore.tavilyKey
            val braveKey = container.secureApiKeyStore.braveKey
            val secureAvailable = container.secureApiKeyStore.isSecureStorageAvailable
            _uiState.update {
                it.copy(
                    tavilyKey = tavilyKey,
                    braveKey = braveKey,
                    secureStorageAvailable = secureAvailable
                )
            }
        }
    }

    fun setSearchProvider(providerId: String) {
        _uiState.update { it.copy(searchProvider = providerId) }
        viewModelScope.launch { container.settingsRepository.setSearchProvider(providerId) }
    }

    /** Updates the in-memory draft for the active provider and persists it. */
    fun onApiKeyChange(value: String) {
        val isBrave = _uiState.value.searchProvider == SearchProviderKind.BRAVE.id
        _uiState.update {
            if (isBrave) it.copy(braveKey = value) else it.copy(tavilyKey = value)
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (isBrave) {
                container.secureApiKeyStore.braveKey = value
            } else {
                container.secureApiKeyStore.tavilyKey = value
            }
        }
    }

    fun setMaxIterations(value: Int) {
        _uiState.update { it.copy(maxIterations = value) }
        viewModelScope.launch { container.settingsRepository.setMaxIterations(value) }
    }

    fun setToolEnabled(toolName: String, enabled: Boolean) {
        _uiState.update {
            it.copy(toolToggles = it.toolToggles + (toolName to enabled))
        }
        viewModelScope.launch { container.settingsRepository.setToolEnabled(toolName, enabled) }
    }

    fun setTheme(theme: ThemePref) {
        _uiState.update { it.copy(theme = theme) }
        viewModelScope.launch { container.settingsRepository.setTheme(theme) }
    }

    fun clearAllMemories() {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.memoryDao().deleteAll()
        }
    }

    fun clearAgentTraces() {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.agentTraceDao().deleteAll()
        }
    }

    companion object {
        fun provideFactory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { SettingsViewModel(container) }
            }
    }
}

/** Settings screen: search provider, agent limits, tools, theme, data wipes. */
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit
) {
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.provideFactory(container))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val toolsByCategory = remember {
        container.toolRegistry.allTools.groupBy { it.definition.category }
    }

    var pendingMemoryWipe by remember { mutableStateOf(false) }
    var pendingTraceWipe by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan") },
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
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            // -------------------------------------------------------------
            // Web search
            // -------------------------------------------------------------
            SectionHeader("Pencarian Web")
            ProviderSelector(
                current = state.searchProvider,
                onSelect = { viewModel.setSearchProvider(it) }
            )
            Spacer(Modifier.height(12.dp))
            ApiKeyField(
                providerId = state.searchProvider,
                value = if (state.searchProvider == SearchProviderKind.BRAVE.id) {
                    state.braveKey
                } else {
                    state.tavilyKey
                },
                onValueChange = { viewModel.onApiKeyChange(it) }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Kunci disimpan terenkripsi di perangkat. Tidak pernah dikirim ke server lain.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Buat API key sendiri di tavily.com (gratis) atau brave.com/search/api.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!state.secureStorageAvailable) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Penyimpanan terenkripsi tidak tersedia di perangkat ini; " +
                        "kunci hanya disimpan selama aplikasi terbuka.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // -------------------------------------------------------------
            // Agent
            // -------------------------------------------------------------
            SectionHeader("Agen")
            MaxIterationsSlider(
                value = state.maxIterations,
                onCommit = { viewModel.setMaxIterations(it) }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Jumlah maksimum putaran model + tool dalam satu giliran.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            val orderedCategories = listOf(
                ToolDefinition.CATEGORY_WEB to "Web",
                ToolDefinition.CATEGORY_UTILITY to "Utilitas",
                ToolDefinition.CATEGORY_MEMORY to "Memori",
                ToolDefinition.CATEGORY_FILE to "File"
            )
            orderedCategories.forEach { (category, label) ->
                val tools = toolsByCategory[category].orEmpty()
                if (tools.isNotEmpty()) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                    )
                    tools.forEach { tool ->
                        ToolToggleRow(
                            toolName = tool.definition.name,
                            enabled = state.isToolEnabled(tool.definition.name),
                            onCheckedChange = {
                                viewModel.setToolEnabled(tool.definition.name, it)
                            }
                        )
                    }
                }
            }

            // -------------------------------------------------------------
            // Appearance
            // -------------------------------------------------------------
            SectionHeader("Tampilan")
            ThemeSelector(
                selected = state.theme,
                onSelect = { viewModel.setTheme(it) }
            )

            // -------------------------------------------------------------
            // Memory and traces
            // -------------------------------------------------------------
            SectionHeader("Memori & Jejak")
            DataRow(
                title = "Memori agen",
                subtitle = "${state.memoryCount} item tersimpan",
                actionLabel = "Hapus semua memori",
                actionEnabled = state.memoryCount > 0,
                onAction = { pendingMemoryWipe = true }
            )
            DataRow(
                title = "Jejak agen",
                subtitle = "${state.traceCount} kejadian tercatat",
                actionLabel = "Hapus jejak agen",
                actionEnabled = state.traceCount > 0,
                onAction = { pendingTraceWipe = true }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Memori berisi catatan yang disimpan agen tentang Anda. " +
                    "Jejak adalah log kejadian agen untuk transparansi; keduanya " +
                    "tidak pernah meninggalkan perangkat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(32.dp))
        }
    }

    if (pendingMemoryWipe) {
        ConfirmDialog(
            title = "Hapus semua memori?",
            message = "Seluruh catatan yang disimpan agen (${state.memoryCount} item) " +
                "akan dihapus permanen dari perangkat ini.",
            confirmLabel = "Hapus",
            onConfirm = {
                viewModel.clearAllMemories()
                pendingMemoryWipe = false
            },
            onDismiss = { pendingMemoryWipe = false }
        )
    }
    if (pendingTraceWipe) {
        ConfirmDialog(
            title = "Hapus jejak agen?",
            message = "Log kejadian agen (${state.traceCount} entri) akan dihapus " +
                "permanen. Riwayat percakapan tidak terpengaruh.",
            confirmLabel = "Hapus",
            onConfirm = {
                viewModel.clearAgentTraces()
                pendingTraceWipe = false
            },
            onDismiss = { pendingTraceWipe = false }
        )
    }
}

// ---------------------------------------------------------------------------
// Web search section
// ---------------------------------------------------------------------------

@Composable
private fun ProviderSelector(
    current: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = SearchProviderKind.fromId(current)

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selected.displayName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Provider pencarian") },
            trailingIcon = {
                Icon(imageVector = Icons.Rounded.ArrowDropDown, contentDescription = null)
            },
            modifier = Modifier.fillMaxWidth()
        )
        // Transparent overlay makes the read-only field clickable.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            SearchProviderKind.entries.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(kind.displayName) },
                    onClick = {
                        onSelect(kind.id)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ApiKeyField(
    providerId: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    val isBrave = providerId == SearchProviderKind.BRAVE.id

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                if (isBrave) "API key Brave Search" else "API key Tavily"
            )
        },
        singleLine = true,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password
        ),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) {
                        Icons.Rounded.VisibilityOff
                    } else {
                        Icons.Rounded.Visibility
                    },
                    contentDescription = if (visible) "Sembunyikan kunci" else "Tampilkan kunci"
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

// ---------------------------------------------------------------------------
// Agent section
// ---------------------------------------------------------------------------

@Composable
private fun MaxIterationsSlider(
    value: Int,
    onCommit: (Int) -> Unit
) {
    var position by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Text(
        text = "Maks iterasi agen: ${position.roundToInt()}",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium
    )
    Slider(
        value = position,
        onValueChange = { position = it },
        onValueChangeFinished = { onCommit(position.roundToInt()) },
        valueRange = 2f..16f,
        steps = 13
    )
}

@Composable
private fun ToolToggleRow(
    toolName: String,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = ToolVisuals.iconFor(toolName),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = ToolVisuals.labelFor(toolName),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

// ---------------------------------------------------------------------------
// Appearance section
// ---------------------------------------------------------------------------

@Composable
private fun ThemeSelector(
    selected: ThemePref,
    onSelect: (ThemePref) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            listOf(
                ThemePref.SYSTEM to "Sistem",
                ThemePref.LIGHT to "Terang",
                ThemePref.DARK to "Gelap"
            ).forEach { (pref, label) ->
                val isSelected = pref == selected
                Surface(
                    onClick = { onSelect(pref) },
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = label,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Memory & trace section
// ---------------------------------------------------------------------------

@Composable
private fun DataRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(
            onClick = onAction,
            enabled = actionEnabled,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            )
        ) {
            Text(text = actionLabel)
        }
    }
}
