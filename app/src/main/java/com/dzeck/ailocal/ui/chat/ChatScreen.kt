@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalLayoutApi::class
)

package com.dzeck.ailocal.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dzeck.ailocal.R
import com.dzeck.ailocal.agent.AgentPhase
import com.dzeck.ailocal.agent.AppMode
import com.dzeck.ailocal.data.db.ConversationEntity
import com.dzeck.ailocal.data.prefs.ThemePref
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.inference.EngineNotIntegratedException
import com.dzeck.ailocal.search.SearchCitation
import com.dzeck.ailocal.ui.components.ConfirmDialog
import com.dzeck.ailocal.ui.components.ToolPanel
import com.dzeck.ailocal.ui.components.ToolVisuals
import com.dzeck.ailocal.util.MarkdownText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Composer presets shown on the welcome pane. */
private val SUGGESTIONS = listOf(
    "Apa saja yang bisa kamu lakukan?",
    "Cari berita AI terbaru minggu ini",
    "Hitung 18% dari 2.350.000",
    "Simpan ke memori: saya suka kopi tanpa gula"
)

/**
 * Main chat screen. Everything rendered here is driven exclusively by
 * [ChatUiState]: tool chips, phase labels and citations only appear from
 * real orchestrator events - the UI never fabricates progress.
 */
@Composable
fun ChatScreen(
    container: AppContainer,
    onOpenSettings: () -> Unit,
    onOpenModelStore: () -> Unit
) {
    val viewModel: ChatViewModel = viewModel(factory = ChatViewModel.provideFactory(container))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val themePref by container.settingsRepository.theme
        .collectAsStateWithLifecycle(initialValue = ThemePref.SYSTEM)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()
    var conversationPendingDelete by remember { mutableStateOf<ConversationEntity?>(null) }

    // "Dzeck Computer" panel state. A tool chip tap opens the panel on the
    // tapped event; prev/next then moves within the tool events of that
    // message. `null` in [panelTools] means the panel is closed.
    var panelTools by remember { mutableStateOf<List<UiToolEvent>?>(null) }
    var panelIndex by remember { mutableIntStateOf(0) }
    var panelSourceMessageId by remember { mutableStateOf<Long?>(null) }
    // Snapshot of the last shown events so the exit animation still has
    // content to slide out after [panelTools] is set to null.
    var panelRenderEvents by remember { mutableStateOf<List<UiToolEvent>>(emptyList()) }

    val openUrl: (String) -> Unit = { url ->
        runCatching {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, Uri.parse(url))
        }
    }

    // SAF picker for the composer attach button.
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.registerDocument(uri)
    }

    // Auto-scroll: jump when a message appears, otherwise follow the
    // streaming output only while the user is already near the bottom.
    val messages = state.messages
    val lastMessage = messages.lastOrNull()
    var previousCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(
        messages.size,
        lastMessage?.content?.length,
        lastMessage?.toolEvents?.size,
        lastMessage?.citations?.size
    ) {
        if (messages.isEmpty()) {
            previousCount = -1
            return@LaunchedEffect
        }
        val countChanged = previousCount != messages.size
        previousCount = messages.size
        if (!countChanged) {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (lastVisible < info.totalItemsCount - 2) return@LaunchedEffect
        }
        // The trailing spacer item is always the very last index.
        listState.animateScrollToItem(messages.size)
    }

    // Keep an open panel in sync with live updates of its source message
    // (e.g. a running tool finishing) and close it once that message is no
    // longer part of the conversation.
    LaunchedEffect(messages, panelSourceMessageId) {
        val sourceId = panelSourceMessageId ?: return@LaunchedEffect
        val source = messages.lastOrNull { it.id == sourceId }
        if (source == null) {
            panelTools = null
            return@LaunchedEffect
        }
        if (source.toolEvents.isNotEmpty() && source.toolEvents != panelTools) {
            panelTools = source.toolEvents
            panelRenderEvents = source.toolEvents
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AppDrawer(
                conversations = conversations,
                currentConversationId = state.conversationId,
                mode = state.mode,
                theme = themePref,
                activeModelName = state.activeModelName,
                engineStatus = state.engineStatus,
                onNewChat = {
                    viewModel.newChat()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversationRequest = { conversation ->
                    conversationPendingDelete = conversation
                },
                onModeSelected = { mode -> viewModel.setMode(mode) },
                onThemeSelected = { theme ->
                    scope.launch { container.settingsRepository.setTheme(theme) }
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
                },
                onOpenModelStore = {
                    scope.launch { drawerState.close() }
                    onOpenModelStore()
                }
            )
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = state.conversationTitle.ifBlank { "Dzeck AI Local" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Buka menu samping")
                        }
                    },
                    actions = {
                        ModeSegmentedBar(mode = state.mode, onSelect = { viewModel.setMode(it) })
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (state.enginePending) {
                        EnginePendingBanner(onOpenModelStore = onOpenModelStore)
                    }

                    if (state.showWelcome) {
                        WelcomePane(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            onSuggestion = { text -> viewModel.setDraft(text) }
                        )
                    } else {
                        MessageListPane(
                            messages = messages,
                            listState = listState,
                            onOpenUrl = openUrl,
                            onOpenModelStore = onOpenModelStore,
                            onOpenToolPanel = { message, index ->
                                panelSourceMessageId = message.id
                                panelTools = message.toolEvents
                                panelRenderEvents = message.toolEvents
                                panelIndex = index
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }

                    AgentPhaseBar(
                        visible = state.agentRunning && state.agentPhase != AgentPhase.IDLE,
                        phase = state.agentPhase,
                        iteration = state.iteration,
                        maxIterations = state.maxIterations
                    )

                    state.attachedDocumentName?.let { name ->
                        AttachedDocumentChip(
                            name = name,
                            onRemove = { viewModel.clearAttachedDocument() }
                        )
                    }

                    Composer(
                        draft = state.draft,
                        onDraftChange = { viewModel.setDraft(it) },
                        agentRunning = state.agentRunning,
                        onSend = { viewModel.sendMessage(state.draft) },
                        onStop = { viewModel.stop() },
                        onAttach = {
                            documentPicker.launch(
                                arrayOf(
                                    "text/*",
                                    "application/json",
                                    "application/xml",
                                    "application/octet-stream"
                                )
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                    )
                }

                // Manus-style "Dzeck Computer" side sheet, overlaid on the
                // end edge of the chat area.
                AnimatedVisibility(
                    visible = panelTools != null,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                    modifier = Modifier.align(Alignment.CenterEnd)
                ) {
                    ToolPanel(
                        events = panelRenderEvents,
                        index = panelIndex,
                        onNavigate = { newIndex ->
                            panelIndex = newIndex.coerceIn(
                                0,
                                panelRenderEvents.lastIndex.coerceAtLeast(0)
                            )
                        },
                        onClose = {
                            panelTools = null
                            panelSourceMessageId = null
                        },
                        modifier = Modifier
                            .fillMaxHeight()
                            .navigationBarsPadding()
                            .fillMaxWidth(0.88f)
                            .widthIn(max = 380.dp)
                            .padding(10.dp)
                    )
                }
            }
        }
    }

    conversationPendingDelete?.let { target ->
        ConfirmDialog(
            title = "Hapus percakapan?",
            message = "Percakapan \"${target.title}\" beserta seluruh pesannya " +
                "akan dihapus permanen dari perangkat ini.",
            onConfirm = {
                viewModel.deleteConversation(target.id)
                conversationPendingDelete = null
            },
            onDismiss = { conversationPendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// Drawer
// ---------------------------------------------------------------------------

@Composable
private fun AppDrawer(
    conversations: List<ConversationEntity>,
    currentConversationId: Long?,
    mode: AppMode,
    theme: ThemePref,
    activeModelName: String?,
    engineStatus: String,
    onNewChat: () -> Unit,
    onSelectConversation: (Long) -> Unit,
    onDeleteConversationRequest: (ConversationEntity) -> Unit,
    onModeSelected: (AppMode) -> Unit,
    onThemeSelected: (ThemePref) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModelStore: () -> Unit
) {
    ModalDrawerSheet(modifier = Modifier.width(320.dp)) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp)
        ) {
            BrandHeader()
            Spacer(Modifier.height(8.dp))

            DrawerActionRow(
                icon = Icons.Rounded.Add,
                label = "Percakapan baru",
                onClick = onNewChat
            )

            DrawerSectionLabel("Mode")
            AppMode.entries.forEach { entry ->
                ModeRow(
                    mode = entry,
                    selected = entry == mode,
                    onClick = { onModeSelected(entry) }
                )
            }

            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            DrawerSectionLabel("Percakapan")
            if (conversations.isEmpty()) {
                Text(
                    text = "Belum ada percakapan tersimpan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
                )
            } else {
                conversations.forEach { conversation ->
                    ConversationRow(
                        conversation = conversation,
                        selected = conversation.id == currentConversationId,
                        onClick = { onSelectConversation(conversation.id) },
                        onDeleteRequest = { onDeleteConversationRequest(conversation) }
                    )
                }
            }

            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            DrawerActionRow(
                icon = Icons.Rounded.Settings,
                label = "Pengaturan",
                onClick = onOpenSettings
            )
            DrawerActionRow(
                icon = Icons.Rounded.Memory,
                label = "Model Store",
                onClick = onOpenModelStore
            )

            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            ThemeQuickSelector(theme = theme, onSelect = onThemeSelected)

            Spacer(Modifier.height(12.dp))
            ModelStatusFooter(
                activeModelName = activeModelName,
                engineStatus = engineStatus
            )
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.dzeck_logo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "Dzeck AI Local",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "AI lokal-first di perangkatmu",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
    )
}

@Composable
private fun DrawerActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

private fun modeIcon(mode: AppMode): ImageVector = when (mode) {
    AppMode.CHAT -> Icons.AutoMirrored.Rounded.Chat
    AppMode.SEARCH -> Icons.Rounded.TravelExplore
    AppMode.AGENT -> Icons.Rounded.SmartToy
}

@Composable
private fun ModeRow(
    mode: AppMode,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = modeIcon(mode),
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = mode.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
                Text(
                    text = mode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: ConversationEntity,
    selected: Boolean,
    onClick: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    Color.Transparent
                }
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onDeleteRequest
            )
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = conversation.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (hovered) {
            Icon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = "Hapus percakapan",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onDeleteRequest)
                    .padding(8.dp)
                    .size(16.dp)
            )
        }
    }
}

@Composable
private fun ThemeQuickSelector(
    theme: ThemePref,
    onSelect: (ThemePref) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Tema",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f)
        )
        listOf(
            ThemePref.SYSTEM to Icons.Rounded.BrightnessAuto,
            ThemePref.LIGHT to Icons.Rounded.LightMode,
            ThemePref.DARK to Icons.Rounded.DarkMode
        ).forEach { (pref, icon) ->
            val selected = pref == theme
            Surface(
                onClick = { onSelect(pref) },
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    Color.Transparent
                }
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = when (pref) {
                        ThemePref.SYSTEM -> "Tema sistem"
                        ThemePref.LIGHT -> "Tema terang"
                        ThemePref.DARK -> "Tema gelap"
                    },
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(8.dp)
                        .size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ModelStatusFooter(
    activeModelName: String?,
    engineStatus: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
    ) {
        Text(
            text = "Model aktif: ${activeModelName ?: "belum ada"}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (engineStatus.isNotBlank()) {
            Text(
                text = engineStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else if (activeModelName != null) {
            // Engine quiet + a model is active: the app is ready to chat.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Model siap dipakai",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Top app bar mode selector
// ---------------------------------------------------------------------------

@Composable
private fun ModeSegmentedBar(
    mode: AppMode,
    onSelect: (AppMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.padding(end = 12.dp)
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppMode.entries.forEach { entry ->
                val selected = entry == mode
                Surface(
                    onClick = { onSelect(entry) },
                    shape = RoundedCornerShape(50),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    }
                ) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Welcome pane
// ---------------------------------------------------------------------------

@Composable
private fun WelcomePane(
    modifier: Modifier = Modifier,
    onSuggestion: (String) -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(76.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.dzeck_logo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(44.dp)
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Dzeck AI Local",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "AI lokal-first. Agen, pencarian web, dan memori - semuanya di perangkatmu.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
        Spacer(Modifier.height(28.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            SUGGESTIONS.forEach { suggestion ->
                Surface(
                    onClick = { onSuggestion(suggestion) },
                    shape = RoundedCornerShape(50),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = suggestion,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Message list
// ---------------------------------------------------------------------------

@Composable
private fun MessageListPane(
    messages: List<UiMessage>,
    listState: LazyListState,
    onOpenUrl: (String) -> Unit,
    onOpenModelStore: () -> Unit,
    onOpenToolPanel: (UiMessage, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(messages, key = { message -> message.id }) { message ->
            MessageItem(
                message = message,
                onOpenUrl = onOpenUrl,
                onOpenModelStore = onOpenModelStore,
                onOpenToolPanel = onOpenToolPanel
            )
        }
        // Trailing spacer: scrolling to the last index always reveals the
        // true bottom of the conversation.
        item(key = "bottom-spacer") { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun MessageItem(
    message: UiMessage,
    onOpenUrl: (String) -> Unit,
    onOpenModelStore: () -> Unit,
    onOpenToolPanel: (UiMessage, Int) -> Unit
) {
    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            // Content-sized bubble, capped at 78% of the available width and
            // aligned to the end edge. One de-emphasized corner, no tail,
            // no shadow - the Manus user-message language.
            Box(
                modifier = Modifier.fillMaxWidth(0.78f),
                contentAlignment = Alignment.CenterEnd
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(
                        topStart = 12.dp,
                        topEnd = 12.dp,
                        bottomStart = 12.dp,
                        bottomEnd = 3.dp
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            AssistantHeader()
            Spacer(Modifier.height(6.dp))

            if (message.toolEvents.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    message.toolEvents.forEachIndexed { index, toolEvent ->
                        ToolActivityChip(
                            event = toolEvent,
                            onClick = { onOpenToolPanel(message, index) }
                        )
                    }
                }
                if (message.content.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                }
            }

            if (message.isStreaming && message.content.isBlank() && message.toolEvents.isEmpty()) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            if (message.content.isNotBlank()) {
                MarkdownText(text = message.content)
            }

            if (message.citations.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                CitationsRow(citations = message.citations, onOpenUrl = onOpenUrl)
            }

            message.note?.let { note ->
                Spacer(Modifier.height(10.dp))
                NoteCard(note = note, onOpenModelStore = onOpenModelStore)
            }
        }
    }
}

/** Compact "Dzeck" header shown above every assistant message. */
@Composable
private fun AssistantHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(R.drawable.dzeck_logo),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = "Dzeck",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// ---------------------------------------------------------------------------
// Tool activity chips (Manus-style: quiet pills that open the tool panel)
// ---------------------------------------------------------------------------

/**
 * Renders one tool execution as an inline pill: small icon, honest title and
 * a status marker. Tapping opens the "Dzeck Computer" panel on this event
 * instead of expanding details inline.
 */
@Composable
private fun ToolActivityChip(
    event: UiToolEvent,
    onClick: () -> Unit
) {
    val failed = !event.running &&
        (event.status == "ERROR" || event.status == "DENIED" || event.status == "CANCELLED")

    val title = event.title.ifBlank { ToolVisuals.labelFor(event.toolName) }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = ToolVisuals.iconFor(event.toolName),
                contentDescription = null,
                tint = if (failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                // Honest title that mirrors the real execution state.
                text = if (failed) "$title — gagal" else title,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(8.dp))
            when {
                event.running -> RunningStatusDot()

                failed -> Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Gagal",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp)
                )

                else -> Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selesai",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/** Quiet pulsing dot that marks a tool as still running. */
@Composable
private fun RunningStatusDot() {
    val transition = rememberInfiniteTransition(label = "toolPulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )
    val scale by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotScale"
    )
    Box(
        modifier = Modifier
            .size(6.dp)
            .scale(scale)
            .alpha(alpha)
            .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)
    )
}

// ---------------------------------------------------------------------------
// Citations
// ---------------------------------------------------------------------------

@Composable
private fun CitationsRow(
    citations: List<SearchCitation>,
    onOpenUrl: (String) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        citations.forEachIndexed { index, citation ->
            Surface(
                onClick = { onOpenUrl(citation.url) },
                shape = RoundedCornerShape(50),
                color = Color.Transparent,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = citation.domain,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp)
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Notes and engine banner
// ---------------------------------------------------------------------------

@Composable
private fun NoteCard(
    note: String,
    onOpenModelStore: () -> Unit
) {
    // The orchestrator persists exactly this message (optionally prefixed
    // with load-failure context) whenever the engine is not integrated.
    val integrationPending = note.contains(EngineNotIntegratedException.DEFAULT_MESSAGE)
    val mentionsModelStore = note.contains("Model Store")

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (integrationPending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Build,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "llama.cpp belum diintegrasikan",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Aplikasi, agen, dan seluruh tool sudah berjalan, tetapi mesin " +
                        "generasi teks lokal belum ditautkan ke build ini sehingga model " +
                        "belum bisa menjawab. Ikuti langkah \"Integrasi llama.cpp\" di " +
                        "README.md proyek (vendoring ke app/src/main/cpp/), bangun ulang " +
                        "aplikasi, lalu muat model GGUF dari Model Store.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TrailingTextButton(
                    label = "Buka Model Store",
                    onClick = onOpenModelStore
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (mentionsModelStore) {
                    TrailingTextButton(
                        label = "Buka Model Store",
                        onClick = onOpenModelStore
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailingTextButton(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.End
    ) {
        TextButton(onClick = onClick) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun EnginePendingBanner(onOpenModelStore: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Build,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Mesin lokal belum terintegrasi - lihat README.md.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenModelStore) {
                Text(
                    text = "Model Store",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Agent phase bar
// ---------------------------------------------------------------------------

@Composable
private fun AgentPhaseBar(
    visible: Boolean,
    phase: AgentPhase,
    iteration: Int,
    maxIterations: Int
) {
    // Manus-style elapsed counter: "Bekerja selama 12 dtk". The timer
    // restarts each time a new agent turn becomes visible.
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(visible) {
        elapsedSeconds = 0
        while (visible) {
            delay(1_000)
            elapsedSeconds++
        }
    }

    AnimatedVisibility(visible = visible) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.5.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
            Spacer(Modifier.width(8.dp))
            val label = when (phase) {
                AgentPhase.MODEL_THINKING -> "Berpikir"
                AgentPhase.TOOL_EXECUTING -> "Menjalankan tool"
                AgentPhase.IDLE -> "Menyiapkan"
            }
            val iterationLabel =
                if (iteration > 0) "  ·  iterasi $iteration/$maxIterations" else ""
            val elapsedLabel =
                if (elapsedSeconds > 0) "Bekerja selama $elapsedSeconds dtk  ·  " else ""
            Text(
                text = "$elapsedLabel$label...$iterationLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Composer
// ---------------------------------------------------------------------------

@Composable
private fun AttachedDocumentChip(
    name: String,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = ToolVisuals.attachIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Lepas dokumen",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onRemove)
                        .padding(6.dp)
                        .size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    agentRunning: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    modifier: Modifier = Modifier
) {
    val outline = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = outline
    ) {
        Row(
            modifier = Modifier.padding(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            // Attach: quiet outlined circle, always available.
            Surface(
                onClick = onAttach,
                shape = CircleShape,
                color = Color.Transparent,
                border = outline,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = ToolVisuals.attachIcon,
                        contentDescription = "Lampirkan dokumen",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        text = "Beri Dzeck tugas untuk dikerjakan...",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                maxLines = 7,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent
                )
            )
            if (agentRunning) {
                // Manus stop style: primary circle with a small rounded
                // square - no red anymore.
                Surface(
                    onClick = onStop,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(34.dp)
                        .semantics { contentDescription = "Hentikan jawaban" }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.onPrimary)
                        )
                    }
                }
            } else {
                val canSend = draft.isNotBlank()
                Surface(
                    onClick = onSend,
                    enabled = canSend,
                    shape = CircleShape,
                    color = if (canSend) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "Kirim pesan",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .size(18.dp)
                                .alpha(if (canSend) 1f else 0.4f)
                        )
                    }
                }
            }
        }
    }
}
