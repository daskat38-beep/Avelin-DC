package com.example.ui.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.ChatMessage
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.MessageRole
import com.example.domain.model.ModelCatalog
import com.example.domain.model.RenderProgressSnapshot
import com.example.domain.model.SkillMetadata
import com.example.ui.components.MarkdownMessageView
import com.example.ui.components.MessageComposer
import com.example.ui.components.ModelSelectorSheet
import com.example.ui.components.SidebarDrawerContent
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@Composable
fun ChatScreen(
    initialConversationId: String? = null,
    initialProjectId: String? = null,
    onOpenWorkspaces: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSkills: () -> Unit = {},
    onOpenRenderStudio: (prompt: String?, json: String?) -> Unit = { _, _ -> },
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val inlineRenderState by viewModel.inlineRenderState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showModelSheet by remember { mutableStateOf(false) }
    val configuredModels = remember(state.preferences, state.keyStatus) {
        ModelCatalog.configuredModels(state.preferences, state.keyStatus)
    }

    // Apply deep-linked conversation/project IDs when navigating from Workspaces
    LaunchedEffect(initialConversationId, initialProjectId) {
        if (initialConversationId != null) {
            viewModel.selectConversation(initialConversationId)
        } else if (initialProjectId != null) {
            viewModel.startNewChat(projectId = initialProjectId)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ChatUiEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.text)
                is ChatUiEffect.LaunchShareIntent -> {
                    context.startActivity(Intent.createChooser(effect.intent, "Share File"))
                }
            }
        }
    }

    // Photo Picker (Zero permission per Google Play policy)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.attachImage(uri)
    }

    // SAF Multi-document picker (Code files, ZIP, PDF)
    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.attachDocuments(uris)
    }

    // SAF Single file export
    var pendingSaveFileContent by remember { mutableStateOf<String?>(null) }
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val content = pendingSaveFileContent
        pendingSaveFileContent = null
        if (uri != null && content != null) {
            viewModel.exportCodeFileToUri(uri, content)
        }
    }

    // SAF Project ZIP export
    var pendingZipPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    val saveZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val payload = pendingZipPayload
        pendingZipPayload = null
        if (uri != null && payload != null) {
            viewModel.exportMarkdownProjectZipToUri(uri, payload.first, payload.second)
        }
    }

    // SAF MP4 export
    var pendingSaveMp4Path by remember { mutableStateOf<String?>(null) }
    val saveMp4Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        val path = pendingSaveMp4Path
        pendingSaveMp4Path = null
        if (uri != null && path != null) {
            viewModel.saveMessageVideoToUri(uri, path)
        }
    }

    // Voice-to-Text Launcher + Runtime Permission
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        val transcript = matches?.firstOrNull()
        if (!transcript.isNullOrBlank()) {
            viewModel.appendVoiceTranscript(transcript)
        }
    }

    fun launchVoiceRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            val localeTag = if (state.preferences.language == AppLanguage.INDONESIAN) "id-ID" else Locale.getDefault().toLanguageTag()
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your coding prompt…")
        }
        runCatching { speechLauncher.launch(intent) }.onFailure {
            scope.launch { snackbarHostState.showSnackbar("Voice recognition service unavailable on this device.") }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchVoiceRecognizer()
        } else {
            scope.launch { snackbarHostState.showSnackbar("Microphone permission is needed for voice input.") }
        }
    }

    fun triggerVoiceInput() {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) launchVoiceRecognizer() else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    val sidebarContent: @Composable () -> Unit = {
        SidebarDrawerContent(
            conversations = state.conversations,
            activeConversationId = state.activeConversationId,
            searchQuery = state.searchQuery,
            includeArchived = state.includeArchived,
            onSearchQueryChange = viewModel::updateSearchQuery,
            onToggleIncludeArchived = viewModel::toggleIncludeArchived,
            onNewChat = {
                viewModel.startNewChat()
                scope.launch { drawerState.close() }
            },
            onSelectConversation = { id ->
                viewModel.selectConversation(id)
                scope.launch { drawerState.close() }
            },
            onRenameConversation = viewModel::renameConversation,
            onTogglePin = viewModel::togglePin,
            onToggleArchive = viewModel::toggleArchive,
            onDeleteConversation = viewModel::deleteConversation,
            onOpenWorkspaces = {
                scope.launch { drawerState.close() }
                onOpenWorkspaces()
            },
            onOpenSettings = {
                scope.launch { drawerState.close() }
                onOpenSettings()
            },
            onOpenSkills = {
                scope.launch { drawerState.close() }
                onOpenSkills()
            },
            onOpenRenderStudio = {
                scope.launch { drawerState.close() }
                onOpenRenderStudio(null, null)
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedScreen = maxWidth >= 840.dp

        val mainChatScaffold: @Composable () -> Unit = {
            ChatWorkspaceBody(
                state = state,
                inlineRenderState = inlineRenderState,
                configuredModels = configuredModels,
                streamingStateFlow = viewModel.streamingState,
                showMenuButton = !isExpandedScreen,
                snackbarHostState = snackbarHostState,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenModelSelector = { showModelSheet = true },
                onNewChat = { viewModel.startNewChat() },
                onClearActiveProject = { viewModel.setActiveProject(null) },
                onComposerTextChange = viewModel::updateComposerText,
                onToggleCodingMode = viewModel::toggleCodingMode,
                onToggleWebSearch = viewModel::toggleWebSearch,
                onPickImage = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onPickDocuments = {
                    docPicker.launch(arrayOf("*/*"))
                },
                onVoiceInput = ::triggerVoiceInput,
                onRemoveAttachment = viewModel::removePendingAttachment,
                onCancelEdit = viewModel::cancelEditing,
                onSend = { viewModel.sendMessage() },
                onStop = viewModel::stopGeneration,
                onSelectSlashSkill = viewModel::selectAutocompleteSkill,
                onRemoveActiveSkill = viewModel::removeActiveSkill,
                onEditPrompt = viewModel::startEditingMessage,
                onRegenerate = viewModel::regenerateLastResponse,
                onSaveCodeFile = { language, filePath, code ->
                    pendingSaveFileContent = code
                    saveFileLauncher.launch(viewModel.suggestedFileName(language, filePath))
                },
                onExportZip = { title, markdown ->
                    pendingZipPayload = title to markdown
                    val slug = title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "codex_project" }
                    saveZipLauncher.launch("$slug.zip")
                },
                onShareZip = viewModel::shareProjectZip,
                onRenderMessageVideo = { id, content -> viewModel.renderMessageVideo(id, content) },
                onCancelVideoRender = viewModel::cancelMessageVideoRender,
                onSaveMessageMp4 = { mp4Path ->
                    pendingSaveMp4Path = mp4Path
                    saveMp4Launcher.launch("avelin_stickman_${System.currentTimeMillis() % 10000}.mp4")
                },
                onShareMessageMp4 = viewModel::shareMessageVideo
            )
        }

        if (isExpandedScreen) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet { sidebarContent() }
                },
                content = mainChatScaffold
            )
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet { sidebarContent() }
                },
                content = mainChatScaffold
            )
        }
    }

    if (showModelSheet) {
        ModelSelectorSheet(
            configuredModels = configuredModels,
            currentProvider = state.selectedProvider,
            currentModelId = state.selectedModelId,
            onSelectModel = viewModel::selectProviderAndModel,
            onDismiss = { showModelSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatWorkspaceBody(
    state: ChatUiState,
    inlineRenderState: InlineVideoRenderState,
    configuredModels: List<com.example.domain.model.AiModelSpec>,
    streamingStateFlow: StateFlow<StreamingUiState>,
    showMenuButton: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onOpenModelSelector: () -> Unit,
    onNewChat: () -> Unit,
    onClearActiveProject: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onToggleCodingMode: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onPickImage: () -> Unit,
    onPickDocuments: () -> Unit,
    onVoiceInput: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onCancelEdit: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onSelectSlashSkill: (SkillMetadata) -> Unit,
    onRemoveActiveSkill: (String) -> Unit,
    onEditPrompt: (ChatMessage) -> Unit,
    onRegenerate: (ChatMessage) -> Unit,
    onSaveCodeFile: (String, String?, String) -> Unit,
    onExportZip: (String, String) -> Unit,
    onShareZip: (String, String) -> Unit,
    onRenderMessageVideo: (String, String) -> Unit,
    onCancelVideoRender: () -> Unit,
    onSaveMessageMp4: (String) -> Unit,
    onShareMessageMp4: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val activeModelDisplayName = remember(configuredModels, state.selectedProvider, state.selectedModelId) {
        configuredModels.firstOrNull {
            it.provider == state.selectedProvider && it.id == state.selectedModelId
        }?.displayName
            ?: if (state.selectedProvider != AiProviderType.GEMINI_BUILTIN && state.selectedModelId.isNotBlank()) {
                ModelCatalog.findModel(state.selectedProvider, state.selectedModelId).displayName
            } else {
                configuredModels.firstOrNull()?.displayName ?: "Select Model"
            }
    }

    var autoFollowEnabled by remember { mutableStateOf(true) }

    val showScrollToBottom by remember {
        derivedStateOf {
            listState.layoutInfo.totalItemsCount > 0 && listState.canScrollForward
        }
    }

    // Pause auto-follow if the user scrolls up manually; resume once back at the bottom
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (inProgress, canForward) ->
                if (inProgress && canForward) {
                    autoFollowEnabled = false
                } else if (!canForward) {
                    autoFollowEnabled = true
                }
            }
    }

    // Re-enable auto-follow when new message or streaming session starts
    LaunchedEffect(state.activeConversationId, state.messages.size, state.streamingMessageId) {
        val total = state.messages.size + if (state.streamingMessageId != null) 1 else 0
        if (total > 0) {
            autoFollowEnabled = true
            val lastIdx = total - 1
            val layout = listState.layoutInfo
            val lastItem = layout.visibleItemsInfo.lastOrNull { it.index == lastIdx }
            if (lastItem != null) {
                val overshoot = (lastItem.offset + lastItem.size) - layout.viewportEndOffset
                if (overshoot > 0) {
                    listState.scrollBy(overshoot.toFloat())
                }
            } else {
                listState.scrollToItem(lastIdx)
            }
        }
    }

    StreamingAutoScrollObserver(
        listState = listState,
        autoFollowEnabled = autoFollowEnabled,
        isStreaming = state.streamingMessageId != null
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    if (showMenuButton) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("drawer_menu_button")
                        ) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Open menu")
                        }
                    }
                },
                title = {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = onOpenModelSelector)
                            .testTag("model_selector_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = activeModelDisplayName,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Change model",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onNewChat,
                        modifier = Modifier.testTag("topbar_new_chat_button")
                    ) {
                        Icon(Icons.Rounded.AddComment, contentDescription = stringResource(R.string.new_chat))
                    }
                }
            )
        },
        bottomBar = {
            MessageComposer(
                text = state.composerText,
                attachments = state.pendingAttachments,
                isCodingMode = state.isCodingMode,
                isWebSearchEnabled = state.isWebSearchEnabled,
                isGenerating = state.isGenerating,
                isEditing = state.editingMessageId != null,
                onTextChange = onComposerTextChange,
                onToggleCodingMode = onToggleCodingMode,
                onToggleWebSearch = onToggleWebSearch,
                onPickImage = onPickImage,
                onPickDocuments = onPickDocuments,
                onVoiceInput = onVoiceInput,
                onRemoveAttachment = onRemoveAttachment,
                onCancelEdit = onCancelEdit,
                onSend = onSend,
                onStop = onStop,
                slashSuggestions = state.slashAutocompleteMatches,
                activeSkills = state.activeSkills,
                onSelectSlashSkill = onSelectSlashSkill,
                onRemoveActiveSkill = onRemoveActiveSkill
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
                    .align(Alignment.TopCenter)
            ) {
                // Active Project Workspace Banner
                AnimatedVisibility(visible = state.activeProject != null) {
                    state.activeProject?.let { proj ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FolderSpecial,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "${proj.name} • ${proj.primaryLanguage} (${proj.files.size} files)",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = onClearActiveProject, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Detach project", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                if (state.isSearchingWeb) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                if (state.messages.isEmpty() && state.streamingMessageId == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("empty_chat_area")
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        items(
                            items = state.messages,
                            key = { it.id },
                            contentType = { it.role }
                        ) { msg ->
                            if (msg.role == MessageRole.USER) {
                                UserMessageBubble(
                                    message = msg,
                                    onEdit = { onEditPrompt(msg) }
                                )
                            } else {
                                AssistantMessageBlock(
                                    message = msg,
                                    conversationTitle = state.activeConversation?.title ?: "Codex Project",
                                    isStreaming = false,
                                    showTokenUsage = state.preferences.showTokenUsage,
                                    inlineRenderState = inlineRenderState,
                                    onRegenerate = { onRegenerate(msg) },
                                    onSaveCodeFile = onSaveCodeFile,
                                    onExportZip = onExportZip,
                                    onShareZip = onShareZip,
                                    onRenderVideo = { onRenderMessageVideo(msg.id, msg.content) },
                                    onCancelVideoRender = onCancelVideoRender,
                                    onSaveMp4 = onSaveMessageMp4,
                                    onShareMp4 = onShareMessageMp4
                                )
                            }
                        }

                        if (state.streamingMessageId != null) {
                            item(key = "streaming_bubble", contentType = "STREAMING_ASSISTANT") {
                                StreamingAssistantBubble(
                                    streamingMessageId = state.streamingMessageId,
                                    activeConversationId = state.activeConversationId.orEmpty(),
                                    conversationTitle = state.activeConversation?.title ?: "Codex Project",
                                    selectedProvider = state.selectedProvider,
                                    selectedModelId = state.selectedModelId,
                                    isCodingMode = state.isCodingMode,
                                    showTokenUsage = state.preferences.showTokenUsage,
                                    streamingStateFlow = streamingStateFlow,
                                    onSaveCodeFile = onSaveCodeFile,
                                    onExportZip = onExportZip,
                                    onShareZip = onShareZip
                                )
                            }
                        }
                    }
                }
            }

            if (showScrollToBottom) {
                SmallFloatingActionButton(
                    onClick = {
                        autoFollowEnabled = true
                        scope.launch {
                            val total = listState.layoutInfo.totalItemsCount
                            if (total > 0) {
                                val lastIdx = total - 1
                                listState.animateScrollToItem(lastIdx)
                                val layout = listState.layoutInfo
                                val lastItem = layout.visibleItemsInfo.lastOrNull { it.index == lastIdx }
                                if (lastItem != null) {
                                    val overshoot = (lastItem.offset + lastItem.size) - layout.viewportEndOffset
                                    if (overshoot > 0) {
                                        listState.scrollBy(overshoot.toFloat())
                                    }
                                }
                            }
                        }
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Scroll to latest")
                }
            }
        }
    }
}

@Composable
private fun UserMessageBubble(
    message: ChatMessage,
    onEdit: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.widthIn(max = 560.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (message.attachments.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        message.attachments.forEach { att ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                            ) {
                                Text(
                                    text = "${att.kind.name}: ${att.fileName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        TextButton(
            onClick = onEdit,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
        ) {
            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.edit_prompt), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun StreamingAutoScrollObserver(
    listState: LazyListState,
    autoFollowEnabled: Boolean,
    isStreaming: Boolean
) {
    LaunchedEffect(listState, autoFollowEnabled, isStreaming) {
        if (!autoFollowEnabled || !isStreaming) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val total = layout.totalItemsCount
            val lastIdx = total - 1
            val lastItem = layout.visibleItemsInfo.lastOrNull { it.index == lastIdx }
            val contentEnd = layout.viewportEndOffset - layout.afterContentPadding
            Triple(total, lastItem?.let { it.offset + it.size }, contentEnd)
        }.collect { (total, lastEnd, contentEnd) ->
            if (total <= 0 || listState.isScrollInProgress) return@collect
            if (lastEnd != null) {
                val overshoot = lastEnd - contentEnd
                if (overshoot > 0 && listState.canScrollForward) {
                    listState.scrollBy(overshoot.toFloat())
                }
            } else {
                listState.scrollToItem(total - 1)
            }
        }
    }
}

@Composable
private fun StreamingAssistantBubble(
    streamingMessageId: String,
    activeConversationId: String,
    conversationTitle: String,
    selectedProvider: AiProviderType,
    selectedModelId: String,
    isCodingMode: Boolean,
    showTokenUsage: Boolean,
    streamingStateFlow: StateFlow<StreamingUiState>,
    onSaveCodeFile: (String, String?, String) -> Unit,
    onExportZip: (String, String) -> Unit,
    onShareZip: (String, String) -> Unit
) {
    val streaming by streamingStateFlow.collectAsStateWithLifecycle()
    val streamingMsg = remember(
        streamingMessageId,
        activeConversationId,
        streaming.text,
        streaming.usage,
        selectedProvider,
        selectedModelId,
        isCodingMode
    ) {
        ChatMessage(
            id = streamingMessageId,
            conversationId = activeConversationId,
            role = MessageRole.ASSISTANT,
            content = streaming.text,
            providerUsed = selectedProvider,
            modelUsed = selectedModelId,
            tokenUsage = streaming.usage,
            isCodingMode = isCodingMode
        )
    }
    AssistantMessageBlock(
        message = streamingMsg,
        conversationTitle = conversationTitle,
        isStreaming = true,
        showTokenUsage = showTokenUsage,
        inlineRenderState = InlineVideoRenderState(),
        onRegenerate = {},
        onSaveCodeFile = onSaveCodeFile,
        onExportZip = onExportZip,
        onShareZip = onShareZip,
        onRenderVideo = {},
        onCancelVideoRender = {},
        onSaveMp4 = {},
        onShareMp4 = {}
    )
}

@Composable
private fun AssistantMessageBlock(
    message: ChatMessage,
    conversationTitle: String,
    isStreaming: Boolean,
    showTokenUsage: Boolean,
    inlineRenderState: InlineVideoRenderState,
    onRegenerate: () -> Unit,
    onSaveCodeFile: (String, String?, String) -> Unit,
    onExportZip: (String, String) -> Unit,
    onShareZip: (String, String) -> Unit,
    onRenderVideo: () -> Unit,
    onCancelVideoRender: () -> Unit,
    onSaveMp4: (String) -> Unit,
    onShareMp4: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val hasCodeBlocks = remember(message.content, isStreaming) {
        !isStreaming && message.content.lineSequence().any { it.trimStart().startsWith("```") }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp)
    ) {
        // Provider header badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (message.isError) MaterialTheme.colorScheme.errorContainer
                else MaterialTheme.colorScheme.secondaryContainer
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (message.isError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .padding(5.dp)
                        .size(14.dp)
                )
            }
            Text(
                text = message.modelUsed ?: "Avelin Code",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (message.isCodingMode) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "CODING",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Web sources pills
        if (message.webSources.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Sources: ${message.webSources.joinToString { it.source }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Rendered markdown or animated thinking indicator prior to first token
        if (message.isError) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else if (isStreaming && message.content.isEmpty()) {
            ThinkingDotsIndicator()
        } else {
            MarkdownMessageView(
                markdown = message.content,
                isStreaming = isStreaming,
                onSaveCodeFile = onSaveCodeFile
            )
        }

        val hasSceneSpec = remember(message.content, isStreaming) {
            !isStreaming && message.content.contains("\"scenes\"")
        }
        val activeRenderStates = setOf(
            ExecutionJobState.VALIDATING,
            ExecutionJobState.SCRIPTING,
            ExecutionJobState.RENDERING_FRAMES,
            ExecutionJobState.SYNTHESIZING_AUDIO,
            ExecutionJobState.ENCODING_MP4
        )
        val isRenderingThis = !isStreaming &&
            inlineRenderState.activeMessageId == message.id &&
            inlineRenderState.progress.state in activeRenderStates
        val renderError = if (
            !isStreaming &&
            inlineRenderState.activeMessageId == message.id &&
            inlineRenderState.progress.state == ExecutionJobState.FAILED
        ) {
            inlineRenderState.progress.errorMessage ?: "Video rendering failed."
        } else {
            null
        }
        val renderedVideo = if (!isStreaming) {
            inlineRenderState.renderedByMessageId[message.id]?.takeIf { File(it.path).exists() }
        } else {
            null
        }

        if (!isStreaming) {
            if (isRenderingThis) {
                Spacer(Modifier.height(10.dp))
                InlineRenderProgressCard(
                    progress = inlineRenderState.progress,
                    onCancel = onCancelVideoRender
                )
            } else if (renderedVideo != null) {
                Spacer(Modifier.height(10.dp))
                InlineChatMp4Card(
                    video = renderedVideo,
                    onSaveMp4 = { onSaveMp4(renderedVideo.path) },
                    onShareMp4 = { onShareMp4(renderedVideo.path) },
                    onReRender = onRenderVideo
                )
            } else if (renderError != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = renderError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        FilledTonalButton(
                            onClick = onRenderVideo,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry Render MP4")
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            if (hasSceneSpec && !isRenderingThis && renderedVideo == null) {
                FilledTonalButton(
                    onClick = onRenderVideo,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .testTag("chat_render_mp4_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MovieCreation,
                        contentDescription = stringResource(R.string.render_video),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.render_video), style = MaterialTheme.typography.labelLarge)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(message.content)) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.copy_response),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(
                        onClick = onRegenerate,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.regenerate),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    if (hasCodeBlocks) {
                        IconButton(
                            onClick = { onExportZip(conversationTitle, message.content) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderZip,
                                contentDescription = stringResource(R.string.export_zip),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onShareZip(conversationTitle, message.content) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share ZIP",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    if (!hasSceneSpec && !isRenderingThis && renderedVideo == null) {
                        IconButton(
                            onClick = onRenderVideo,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("chat_inline_movie_icon")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MovieCreation,
                                contentDescription = stringResource(R.string.render_video),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (showTokenUsage && message.tokenUsage != null) {
                    Text(
                        text = "${message.tokenUsage.promptTokens} in · ${message.tokenUsage.completionTokens} out",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineRenderProgressCard(
    progress: RenderProgressSnapshot,
    onCancel: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_inline_render_progress")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Rendering MP4 • ${progress.state.name.replace('_', ' ')}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cancel", style = MaterialTheme.typography.labelMedium)
                }
            }
            LinearProgressIndicator(
                progress = { progress.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = "Frame ${progress.currentFrame}/${progress.totalFrames} • ${progress.fps} fps • ${progress.resolutionLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun InlineChatMp4Card(
    video: RenderedChatVideo,
    onSaveMp4: () -> Unit,
    onShareMp4: () -> Unit,
    onReRender: () -> Unit
) {
    val context = LocalContext.current
    val mp4File = remember(video.path) { File(video.path) }
    val player = remember(video.path) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(mp4File)))
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_inline_mp4_player")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MovieCreation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "MP4 Video Ready",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${video.resolutionLabel} • ${video.sizeBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    IconButton(onClick = onReRender, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Re-render MP4",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                    }
                },
                update = { it.player = player },
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onSaveMp4,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.save_mp4))
                }
                OutlinedButton(
                    onClick = onShareMp4,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.share_mp4))
                }
            }
        }
    }
}

@Composable
internal fun ThinkingDotsIndicator() {
    val transition = rememberInfiniteTransition(label = "thinking_dots")
    val dot0 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, delayMillis = 0),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot0"
    )
    val dot1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, delayMillis = 150),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot1"
    )
    val dot2 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, delayMillis = 300),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot2"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .padding(vertical = 6.dp)
            .testTag("thinking_indicator")
    ) {
        listOf(dot0, dot1, dot2).forEach { dotAlpha ->
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(dotAlpha)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
        Spacer(Modifier.width(2.dp))
        Text(
            text = "Thinking",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
