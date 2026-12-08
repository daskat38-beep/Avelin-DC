package com.example.ui.chat

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.runtime.LocalExecutionManager
import com.example.data.skills.SkillsManager
import com.example.domain.model.AiProviderType
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ChatMessage
import com.example.domain.model.Conversation
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.MessageRole
import com.example.domain.model.ModelCatalog
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.RenderPreset
import com.example.domain.model.RenderProgressSnapshot
import com.example.domain.model.SkillMetadata
import com.example.domain.model.TokenUsage
import com.example.domain.model.UserPreferences
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.AiEngineRepository
import com.example.domain.repository.ChatRepository
import com.example.domain.repository.ProjectRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.WebSearchRepository
import com.example.util.BufferedStreamRunner
import com.example.util.FileAttachmentProcessor
import com.example.util.ProjectZipExporter
import com.example.util.StreamCancelledWithPartialException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class StreamingUiState(
    val messageId: String? = null,
    val text: String = "",
    val usage: TokenUsage? = null,
    val isStreaming: Boolean = false
)

data class RenderedChatVideo(
    val path: String,
    val sizeBytes: Long,
    val resolutionLabel: String
)

data class InlineVideoRenderState(
    val activeMessageId: String? = null,
    val progress: RenderProgressSnapshot = RenderProgressSnapshot(),
    val renderedByMessageId: Map<String, RenderedChatVideo> = emptyMap()
)

data class ChatUiState(
    val activeConversationId: String? = null,
    val activeConversation: Conversation? = null,
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val searchQuery: String = "",
    val includeArchived: Boolean = false,
    val composerText: String = "",
    val pendingAttachments: List<AttachmentItem> = emptyList(),
    val activeProject: ProjectWorkspace? = null,
    val isCodingMode: Boolean = true,
    val isWebSearchEnabled: Boolean = false,
    val isGenerating: Boolean = false,
    val isSearchingWeb: Boolean = false,
    val streamingMessageId: String? = null,
    val editingMessageId: String? = null,
    val selectedProvider: AiProviderType = AiProviderType.GEMINI_BUILTIN,
    val selectedModelId: String = "gemini-2.5-flash",
    val preferences: UserPreferences = UserPreferences(),
    val keyStatus: ProviderKeyStatus = ProviderKeyStatus(),
    val installedEnabledSkills: List<SkillMetadata> = emptyList(),
    val slashAutocompleteMatches: List<SkillMetadata> = emptyList(),
    val activeSkills: List<SkillMetadata> = emptyList()
)

sealed interface ChatUiEffect {
    data class ShowMessage(val text: String) : ChatUiEffect
    data class LaunchShareIntent(val intent: Intent) : ChatUiEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val projectRepository: ProjectRepository,
    private val settingsRepository: SettingsRepository,
    private val aiEngineRepository: AiEngineRepository,
    private val webSearchRepository: WebSearchRepository,
    private val skillsManager: SkillsManager,
    private val localExecutionManager: LocalExecutionManager,
    private val fileProcessor: FileAttachmentProcessor,
    private val zipExporter: ProjectZipExporter
) : ViewModel() {

    companion object {
        private const val TAG = "ChatViewModel"
    }

    private val initialConversationId = UUID.randomUUID().toString()
    private val _searchQuery = MutableStateFlow("")
    private val _includeArchived = MutableStateFlow(false)
    private val _activeConversationId = MutableStateFlow<String?>(initialConversationId)
    private val _activeProjectId = MutableStateFlow<String?>(null)
    private val _localState = MutableStateFlow(LocalComposerState())
    private val _streamingState = MutableStateFlow(StreamingUiState())
    val streamingState: StateFlow<StreamingUiState> = _streamingState.asStateFlow()

    private val _inlineRenderState = MutableStateFlow(InlineVideoRenderState())
    val inlineRenderState: StateFlow<InlineVideoRenderState> = _inlineRenderState.asStateFlow()

    private val _effects = MutableSharedFlow<ChatUiEffect>()
    val effects = _effects.asSharedFlow()

    private val sessionToken = AtomicLong(0L)
    private var pendingActionJob: Job? = null
    private var generationJob: Job? = null
    private val messageSkillIds = mutableMapOf<String, List<String>>()

    init {
        viewModelScope.launch {
            localExecutionManager.renderProgress.collect { snap ->
                _inlineRenderState.update { current ->
                    val targetId = current.activeMessageId
                    val updatedMap = if (
                        targetId != null &&
                        snap.state == ExecutionJobState.COMPLETED &&
                        !snap.outputMp4Path.isNullOrBlank()
                    ) {
                        current.renderedByMessageId + (
                            targetId to RenderedChatVideo(
                                path = snap.outputMp4Path,
                                sizeBytes = snap.outputMp4SizeBytes,
                                resolutionLabel = snap.resolutionLabel
                            )
                        )
                    } else {
                        current.renderedByMessageId
                    }
                    current.copy(
                        progress = snap,
                        renderedByMessageId = updatedMap
                    )
                }
            }
        }
    }

    private data class LocalComposerState(
        val composerText: String = "",
        val pendingAttachments: List<AttachmentItem> = emptyList(),
        val selectedSkillIds: List<String> = emptyList(),
        val codingModeOverride: Boolean? = null,
        val webSearchOverride: Boolean? = null,
        val isGenerating: Boolean = false,
        val isSearchingWeb: Boolean = false,
        val streamingMessageId: String? = null,
        val editingMessageId: String? = null
    )

    private val conversationsFlow = combine(_searchQuery, _includeArchived) { q, arch ->
        q to arch
    }.flatMapLatest { (q, arch) ->
        chatRepository.observeConversations(q, arch)
    }

    private val activeConversationFlow = _activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(null) else chatRepository.observeConversation(id)
    }

    private val messagesFlow = _activeConversationId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else chatRepository.observeMessages(id)
    }

    private val activeProjectFlow = combine(_activeProjectId, activeConversationFlow) { manualPid, conv ->
        manualPid ?: conv?.projectId
    }.flatMapLatest { pid ->
        if (pid == null) flowOf(null) else projectRepository.observeProject(pid)
    }

    val uiState: StateFlow<ChatUiState> = combine(
        combine(
            conversationsFlow,
            activeConversationFlow,
            messagesFlow,
            activeProjectFlow
        ) { convs, activeConv, msgs, proj ->
            Quad(convs, activeConv, msgs, proj)
        },
        combine(
            settingsRepository.preferences,
            settingsRepository.keyStatus,
            _searchQuery,
            _includeArchived,
            _localState
        ) { prefs, keys, query, arch, local ->
            Quint(prefs, keys, query, arch, local)
        },
        skillsManager.installedSkills
    ) { (convs, activeConv, msgs, proj), (prefs, keys, query, arch, local), installedSkills ->
        val provider = activeConv?.provider ?: prefs.selectedProvider
        val modelId = activeConv?.modelId ?: prefs.selectedModelId
        val activeStreamingId = local.streamingMessageId?.takeUnless { sid ->
            msgs.any { it.id == sid }
        }
        val enabledSkills = installedSkills.filter { it.enabled }
        val activeSelected = local.selectedSkillIds.mapNotNull { id ->
            enabledSkills.firstOrNull { it.id == id }
        }
        val slashMatches = computeSlashMatches(
            composerText = local.composerText,
            enabledSkills = enabledSkills,
            selectedIds = local.selectedSkillIds
        )
        ChatUiState(
            activeConversationId = activeConv?.id ?: _activeConversationId.value,
            activeConversation = activeConv,
            messages = msgs,
            conversations = convs,
            searchQuery = query,
            includeArchived = arch,
            composerText = local.composerText,
            pendingAttachments = local.pendingAttachments,
            activeProject = proj,
            isCodingMode = local.codingModeOverride ?: activeConv?.isCodingMode ?: prefs.codingModeDefault,
            isWebSearchEnabled = local.webSearchOverride ?: prefs.webSearchDefault,
            isGenerating = local.isGenerating,
            isSearchingWeb = local.isSearchingWeb,
            streamingMessageId = activeStreamingId,
            editingMessageId = local.editingMessageId,
            selectedProvider = provider,
            selectedModelId = modelId,
            preferences = prefs,
            keyStatus = keys,
            installedEnabledSkills = enabledSkills,
            slashAutocompleteMatches = slashMatches,
            activeSkills = activeSelected
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ChatUiState(activeConversationId = initialConversationId)
    )

    fun startNewChat(projectId: String? = null) {
        sessionToken.incrementAndGet()
        cancelActiveJobs()
        _activeConversationId.value = UUID.randomUUID().toString()
        _activeProjectId.value = projectId
        _streamingState.value = StreamingUiState()
        _localState.update {
            it.copy(
                composerText = "",
                pendingAttachments = emptyList(),
                selectedSkillIds = emptyList(),
                editingMessageId = null,
                codingModeOverride = null,
                webSearchOverride = null,
                isGenerating = false,
                isSearchingWeb = false,
                streamingMessageId = null
            )
        }
    }

    fun selectConversation(conversationId: String) {
        if (_activeConversationId.value == conversationId) return
        sessionToken.incrementAndGet()
        cancelActiveJobs()
        _activeConversationId.value = conversationId
        _activeProjectId.value = null
        _streamingState.value = StreamingUiState()
        _localState.update {
            it.copy(
                editingMessageId = null,
                codingModeOverride = null,
                isGenerating = false,
                isSearchingWeb = false,
                streamingMessageId = null
            )
        }
    }

    fun setActiveProject(projectId: String?) {
        _activeProjectId.value = projectId
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleIncludeArchived() {
        _includeArchived.value = !_includeArchived.value
    }

    fun updateComposerText(text: String) {
        _localState.update { it.copy(composerText = text) }
    }

    fun selectAutocompleteSkill(skill: SkillMetadata) {
        _localState.update { state ->
            val cleanedText = state.composerText
                .replace(Regex("(?:^|\\s)/[a-zA-Z0-9_-]*$")) { match ->
                    if (match.value.startsWith(" ")) " " else ""
                }
            val updatedIds = (state.selectedSkillIds + skill.id).distinct()
            state.copy(
                composerText = cleanedText,
                selectedSkillIds = updatedIds
            )
        }
    }

    fun removeActiveSkill(skillId: String) {
        _localState.update { state ->
            state.copy(selectedSkillIds = state.selectedSkillIds.filterNot { it == skillId })
        }
    }

    fun appendVoiceTranscript(transcript: String) {
        val clean = transcript.trim()
        if (clean.isEmpty()) return
        _localState.update { state ->
            val separator = if (state.composerText.isBlank() || state.composerText.endsWith(" ")) "" else " "
            state.copy(composerText = state.composerText + separator + clean)
        }
    }

    fun toggleCodingMode() {
        val next = !uiState.value.isCodingMode
        _localState.update { it.copy(codingModeOverride = next) }
        val convId = _activeConversationId.value
        if (convId != null) {
            viewModelScope.launch {
                chatRepository.updateConversationCodingMode(convId, next)
            }
        }
    }

    fun toggleWebSearch() {
        val next = !uiState.value.isWebSearchEnabled
        _localState.update { it.copy(webSearchOverride = next) }
    }

    fun selectProviderAndModel(provider: AiProviderType, modelId: String) {
        val validated = ModelCatalog.findModel(provider, modelId)
        viewModelScope.launch {
            settingsRepository.setProviderAndModel(validated.provider, validated.id)
            _activeConversationId.value?.let { convId ->
                chatRepository.updateConversationModel(convId, validated.provider, validated.id)
            }
        }
    }

    fun attachImage(uri: Uri) {
        viewModelScope.launch {
            fileProcessor.processImageUri(uri)
                .onSuccess { item ->
                    _localState.update { it.copy(pendingAttachments = it.pendingAttachments + item) }
                }
                .onFailure { e ->
                    _effects.emit(ChatUiEffect.ShowMessage(e.localizedMessage ?: "Failed to attach image."))
                }
        }
    }

    fun attachDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            uris.forEach { uri ->
                fileProcessor.processDocumentUri(uri)
                    .onSuccess { item ->
                        _localState.update { it.copy(pendingAttachments = it.pendingAttachments + item) }
                    }
                    .onFailure { e ->
                        _effects.emit(ChatUiEffect.ShowMessage(e.localizedMessage ?: "Failed to attach file."))
                    }
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _localState.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == id })
        }
    }

    fun startEditingMessage(message: ChatMessage) {
        if (message.role != MessageRole.USER) return
        _localState.update {
            it.copy(
                composerText = message.content,
                pendingAttachments = message.attachments,
                editingMessageId = message.id
            )
        }
    }

    fun cancelEditing() {
        _localState.update {
            it.copy(composerText = "", pendingAttachments = emptyList(), editingMessageId = null)
        }
    }

    fun sendMessage(overridePrompt: String? = null) {
        val local = _localState.value
        val state = uiState.value
        val prompt = (overridePrompt ?: local.composerText).trim()
        val attachments = if (overridePrompt != null) emptyList() else local.pendingAttachments
        if (prompt.isBlank() && attachments.isEmpty()) return
        if (local.isGenerating) return

        val resolvedSkills = resolveSkillsForPrompt(
            prompt = prompt,
            selectedIds = local.selectedSkillIds,
            enabledSkills = state.installedEnabledSkills
        )
        val editingId = local.editingMessageId
        val launchToken = sessionToken.get()
        val targetConvId = _activeConversationId.value ?: state.activeConversationId

        pendingActionJob?.cancel()
        pendingActionJob = viewModelScope.launch {
            val conv = state.activeConversation?.takeIf { it.id == targetConvId }
                ?: chatRepository.createConversation(
                    title = buildConversationTitle(prompt, attachments),
                    projectId = state.activeProject?.id,
                    provider = state.selectedProvider,
                    modelId = state.selectedModelId,
                    isCodingMode = state.isCodingMode,
                    id = targetConvId
                ).also { created ->
                    if (sessionToken.get() != launchToken) return@launch
                    _activeConversationId.value = created.id
                }

            if (sessionToken.get() != launchToken) return@launch

            if (editingId != null) {
                val targetMsg = state.messages.firstOrNull { it.id == editingId }
                if (targetMsg != null) {
                    val updated = targetMsg.copy(content = prompt, attachments = attachments)
                    chatRepository.updateMessage(updated)
                    chatRepository.deleteMessagesAfter(conv.id, targetMsg.createdAt)
                    if (sessionToken.get() != launchToken) return@launch
                    val trimmedHistory = state.messages.filter { it.createdAt < targetMsg.createdAt }
                    _localState.update {
                        it.copy(
                            composerText = "",
                            pendingAttachments = emptyList(),
                            selectedSkillIds = emptyList(),
                            editingMessageId = null
                        )
                    }
                    launchGeneration(
                        runToken = launchToken,
                        conversation = conv,
                        history = trimmedHistory,
                        prompt = prompt,
                        attachments = attachments,
                        project = state.activeProject,
                        isCodingMode = state.isCodingMode,
                        isWebSearch = state.isWebSearchEnabled,
                        prefs = state.preferences,
                        activeSkills = resolvedSkills
                    )
                    return@launch
                }
            }

            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = conv.id,
                role = MessageRole.USER,
                content = prompt,
                attachments = attachments,
                isCodingMode = state.isCodingMode,
                createdAt = System.currentTimeMillis()
            )
            chatRepository.saveMessage(userMsg)
            if (state.messages.isEmpty() && conv.title == "New Conversation") {
                chatRepository.updateConversationTitle(conv.id, buildConversationTitle(prompt, attachments))
            }
            if (sessionToken.get() != launchToken) return@launch

            _localState.update {
                it.copy(
                    composerText = "",
                    pendingAttachments = emptyList(),
                    selectedSkillIds = emptyList(),
                    editingMessageId = null
                )
            }

            launchGeneration(
                runToken = launchToken,
                conversation = conv,
                history = state.messages,
                prompt = prompt,
                attachments = attachments,
                project = state.activeProject,
                isCodingMode = state.isCodingMode,
                isWebSearch = state.isWebSearchEnabled,
                prefs = state.preferences,
                activeSkills = resolvedSkills
            )
        }
    }

    fun regenerateLastResponse(targetAssistantMessage: ChatMessage) {
        val state = uiState.value
        val conv = state.activeConversation ?: return
        if (state.isGenerating) return

        val msgs = state.messages
        val assistantIdx = msgs.indexOfFirst { it.id == targetAssistantMessage.id }
        if (assistantIdx <= 0) return

        val precedingUserMsg = msgs.subList(0, assistantIdx).lastOrNull { it.role == MessageRole.USER } ?: return
        val priorHistory = msgs.subList(0, msgs.indexOf(precedingUserMsg))
        val launchToken = sessionToken.get()

        pendingActionJob?.cancel()
        pendingActionJob = viewModelScope.launch {
            chatRepository.deleteMessagesAfter(conv.id, precedingUserMsg.createdAt)
            if (sessionToken.get() != launchToken) return@launch
            val resolvedSkills = resolveSkillsForPrompt(
                prompt = precedingUserMsg.content,
                selectedIds = _localState.value.selectedSkillIds,
                enabledSkills = state.installedEnabledSkills
            )
            launchGeneration(
                runToken = launchToken,
                conversation = conv,
                history = priorHistory,
                prompt = precedingUserMsg.content,
                attachments = precedingUserMsg.attachments,
                project = state.activeProject,
                isCodingMode = state.isCodingMode,
                isWebSearch = state.isWebSearchEnabled,
                prefs = state.preferences,
                activeSkills = resolvedSkills
            )
        }
    }

    private fun launchGeneration(
        runToken: Long,
        conversation: Conversation,
        history: List<ChatMessage>,
        prompt: String,
        attachments: List<AttachmentItem>,
        project: ProjectWorkspace?,
        isCodingMode: Boolean,
        isWebSearch: Boolean,
        prefs: UserPreferences,
        activeSkills: List<SkillMetadata> = emptyList()
    ) {
        generationJob?.cancel()
        val assistantId = UUID.randomUUID().toString()

        generationJob = viewModelScope.launch {
            if (sessionToken.get() != runToken) return@launch

            var webResults: List<WebSearchResult> = emptyList()
            if (isWebSearch && prompt.isNotBlank()) {
                _localState.update { it.copy(isGenerating = true, isSearchingWeb = true) }
                webResults = webSearchRepository.search(prompt, maxResults = 5)
                if (sessionToken.get() != runToken) return@launch
            }

            _streamingState.value = StreamingUiState(
                messageId = assistantId,
                text = "",
                usage = null,
                isStreaming = true
            )
            _localState.update {
                it.copy(
                    isGenerating = true,
                    isSearchingWeb = false,
                    streamingMessageId = assistantId
                )
            }

            var accumulatedText = ""
            var latestUsage: TokenUsage? = null
            var placeholderNotice = false
            var errorMessage: String? = null

            try {
                val streamResult = BufferedStreamRunner.collectBuffered(
                    stream = aiEngineRepository.streamCompletion(
                        provider = conversation.provider,
                        modelId = conversation.modelId,
                        history = history,
                        userPrompt = prompt,
                        attachments = attachments,
                        projectContext = project,
                        webSearchResults = webResults,
                        isCodingMode = isCodingMode,
                        language = prefs.language,
                        temperature = prefs.temperature,
                        activeSkills = activeSkills
                    ),
                    onUiUpdate = { bufferedText, usageSnapshot ->
                        if (sessionToken.get() == runToken) {
                            _streamingState.value = StreamingUiState(
                                messageId = assistantId,
                                text = bufferedText,
                                usage = usageSnapshot,
                                isStreaming = true
                            )
                        }
                    }
                )
                accumulatedText = streamResult.fullText
                latestUsage = streamResult.usage
                placeholderNotice = streamResult.isPlaceholderNotice
                errorMessage = streamResult.errorMessage
            } catch (e: StreamCancelledWithPartialException) {
                withContext(NonCancellable) {
                    if (e.partialText.isNotBlank()) {
                        val partialMsg = ChatMessage(
                            id = assistantId,
                            conversationId = conversation.id,
                            role = MessageRole.ASSISTANT,
                            content = e.partialText + "\n\n*[Generation stopped]*",
                            providerUsed = conversation.provider,
                            modelUsed = conversation.modelId,
                            tokenUsage = e.usage,
                            webSources = webResults,
                            isCodingMode = isCodingMode,
                            isPlaceholderNotice = e.isPlaceholderNotice,
                            createdAt = System.currentTimeMillis()
                        )
                        chatRepository.saveMessage(partialMsg)
                    }
                    if (sessionToken.get() == runToken) {
                        _streamingState.value = StreamingUiState()
                        _localState.update {
                            it.copy(
                                isGenerating = false,
                                isSearchingWeb = false,
                                streamingMessageId = null
                            )
                        }
                    }
                }
                throw e
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (sessionToken.get() == runToken) {
                        _streamingState.value = StreamingUiState()
                        _localState.update {
                            it.copy(
                                isGenerating = false,
                                isSearchingWeb = false,
                                streamingMessageId = null
                            )
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Stream collection failed: ${e.javaClass.simpleName}")
                errorMessage = e.localizedMessage ?: "Failed to connect to AI provider."
            }

            if (sessionToken.get() != runToken) return@launch

            val finalContent = when {
                errorMessage != null && accumulatedText.isBlank() -> errorMessage
                errorMessage != null -> "$accumulatedText\n\n**Error:** $errorMessage"
                else -> accumulatedText
            }

            val savedAssistant = ChatMessage(
                id = assistantId,
                conversationId = conversation.id,
                role = MessageRole.ASSISTANT,
                content = finalContent,
                providerUsed = conversation.provider,
                modelUsed = conversation.modelId,
                tokenUsage = latestUsage,
                webSources = webResults,
                isCodingMode = isCodingMode,
                isPlaceholderNotice = placeholderNotice,
                isError = errorMessage != null && accumulatedText.isBlank(),
                createdAt = System.currentTimeMillis()
            )
            chatRepository.saveMessage(savedAssistant)

            if (errorMessage == null && latestUsage != null) {
                settingsRepository.recordUsage(
                    conversation.provider,
                    latestUsage.promptTokens,
                    latestUsage.completionTokens
                )
            }

            if (activeSkills.isNotEmpty()) {
                messageSkillIds[assistantId] = activeSkills.map { it.id }
            }

            if (errorMessage == null && finalContent.contains("\"scenes\"") &&
                localExecutionManager.parseSceneJson(finalContent).isSuccess
            ) {
                renderMessageVideo(assistantId, finalContent, activeSkills)
            }

            if (sessionToken.get() == runToken) {
                _streamingState.value = StreamingUiState()
                _localState.update {
                    it.copy(
                        isGenerating = false,
                        isSearchingWeb = false,
                        streamingMessageId = null
                    )
                }
            }
        }
    }

    fun stopGeneration() {
        sessionToken.incrementAndGet()
        cancelActiveJobs()
        _streamingState.value = StreamingUiState()
        _localState.update {
            it.copy(
                isGenerating = false,
                isSearchingWeb = false,
                streamingMessageId = null
            )
        }
    }

    private fun cancelActiveJobs() {
        pendingActionJob?.cancel()
        pendingActionJob = null
        generationJob?.cancel()
        generationJob = null
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            chatRepository.updateConversationTitle(conversationId, newTitle)
        }
    }

    fun togglePin(conversation: Conversation) {
        viewModelScope.launch {
            chatRepository.togglePin(conversation.id, !conversation.isPinned)
        }
    }

    fun toggleArchive(conversation: Conversation) {
        viewModelScope.launch {
            chatRepository.toggleArchive(conversation.id, !conversation.isArchived)
            if (_activeConversationId.value == conversation.id && !conversation.isArchived) {
                startNewChat()
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            chatRepository.deleteConversation(conversationId)
            if (_activeConversationId.value == conversationId) {
                startNewChat()
            }
        }
    }

    fun exportCodeFileToUri(uri: Uri, content: String) {
        viewModelScope.launch {
            zipExporter.writeSingleFileToUri(uri, content)
                .onSuccess { _effects.emit(ChatUiEffect.ShowMessage("Source file saved successfully.")) }
                .onFailure { _effects.emit(ChatUiEffect.ShowMessage(it.localizedMessage ?: "Failed to save file.")) }
        }
    }

    fun exportMarkdownProjectZipToUri(uri: Uri, title: String, markdown: String) {
        viewModelScope.launch {
            zipExporter.writeMarkdownProjectZipToUri(uri, title, markdown)
                .onSuccess { count ->
                    _effects.emit(ChatUiEffect.ShowMessage("Exported $count files to ZIP project."))
                }
                .onFailure {
                    _effects.emit(ChatUiEffect.ShowMessage(it.localizedMessage ?: "ZIP export failed."))
                }
        }
    }

    fun shareProjectZip(title: String, markdown: String) {
        viewModelScope.launch {
            zipExporter.shareProjectZip(title, markdown)
                .onSuccess { intent -> _effects.emit(ChatUiEffect.LaunchShareIntent(intent)) }
                .onFailure { _effects.emit(ChatUiEffect.ShowMessage(it.localizedMessage ?: "Share failed.")) }
        }
    }

    fun suggestedFileName(language: String, filePath: String?): String =
        zipExporter.suggestedFileName(language, filePath)

    fun renderMessageVideo(
        messageId: String,
        rawContent: String,
        explicitSkills: List<SkillMetadata> = emptyList()
    ) {
        val state = uiState.value
        val candidateSkills = resolveSkillsForMessage(messageId, rawContent, explicitSkills, state)
        val candidateSkillIds = candidateSkills.map { it.id }

        val parsedSpec = localExecutionManager.parseSceneJson(rawContent).getOrNull()
        val hasValidScenes = parsedSpec != null

        val baseSpec = parsedSpec ?: localExecutionManager.buildDefaultStickmanSpec(
            prompt = deriveFallbackTitleForMessage(messageId, rawContent, candidateSkills, state),
            preset = RenderPreset.PREVIEW_360P
        )

        val resolvedSpec = if (candidateSkillIds.isNotEmpty()) {
            baseSpec.copy(
                scenes = baseSpec.scenes.map { scene ->
                    scene.copy(
                        svgOverlays = scene.svgOverlays.mapNotNull { overlay ->
                            val rawMarkup = overlay.svgMarkup.trim()
                            if (rawMarkup.contains("<svg", ignoreCase = true)) {
                                overlay
                            } else {
                                val resolvedSvg = skillsManager.resolveSkillAssetMarkup(candidateSkillIds, rawMarkup)
                                    ?: skillsManager.resolveSkillAssetMarkup(candidateSkillIds, overlay.id)
                                resolvedSvg?.let { overlay.copy(svgMarkup = it) }
                            }
                        }
                    )
                }
            )
        } else {
            baseSpec
        }

        // Only run an installed skill's JS scene script if the message did not already provide parsed scenes
        // (prevents a static template script from overwriting the AI's custom prompt/skill scenes).
        val optionalJsScript = if (!hasValidScenes) {
            candidateSkills.firstOrNull { it.scriptExecutionGranted && it.scriptFiles.any { f -> f.endsWith(".js", true) || f.endsWith(".mjs", true) } }
                ?.let { skill ->
                    val jsName = skill.scriptFiles.first { it.endsWith(".js", true) || it.endsWith(".mjs", true) }
                    skillsManager.readSkillText(skill.id, "scripts/$jsName")
                }
        } else {
            null
        }

        _inlineRenderState.update {
            it.copy(
                activeMessageId = messageId,
                progress = RenderProgressSnapshot(
                    state = ExecutionJobState.VALIDATING,
                    progressFraction = 0.02f
                )
            )
        }
        localExecutionManager.startAnimationRender(
            spec = resolvedSpec,
            preset = RenderPreset.PREVIEW_360P,
            optionalJsScript = optionalJsScript,
            useForegroundService = false
        )
    }

    private fun resolveSkillsForMessage(
        messageId: String,
        rawContent: String,
        explicitSkills: List<SkillMetadata>,
        state: ChatUiState
    ): List<SkillMetadata> {
        if (explicitSkills.isNotEmpty()) return explicitSkills
        val savedIds = messageSkillIds[messageId].orEmpty()
        val enabled = state.installedEnabledSkills
        if (savedIds.isNotEmpty()) {
            val matched = savedIds.mapNotNull { id -> enabled.firstOrNull { it.id == id } }
            if (matched.isNotEmpty()) return matched
        }
        val msgIdx = state.messages.indexOfFirst { it.id == messageId }
        val userPrompt = if (msgIdx > 0) {
            state.messages.subList(0, msgIdx).lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()
        } else {
            ""
        }
        val combinedText = "$userPrompt\n$rawContent"
        val matchedFromText = enabled.filter { skill ->
            val cmd = skill.slashCommand.trim()
            (cmd.isNotBlank() && combinedText.contains(cmd, ignoreCase = true)) ||
                (skill.name.isNotBlank() && combinedText.contains(skill.name, ignoreCase = true))
        }
        return if (matchedFromText.isNotEmpty()) matchedFromText else state.activeSkills
    }

    private fun deriveFallbackTitleForMessage(
        messageId: String,
        rawContent: String,
        candidateSkills: List<SkillMetadata>,
        state: ChatUiState
    ): String {
        val msgIdx = state.messages.indexOfFirst { it.id == messageId }
        val userPrompt = if (msgIdx > 0) {
            state.messages.subList(0, msgIdx).lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()
        } else {
            ""
        }
        return userPrompt.takeIf { it.isNotBlank() }
            ?: candidateSkills.firstOrNull()?.name
            ?: rawContent.lineSequence().firstOrNull { it.isNotBlank() }?.take(48)
            ?: "Stickman Animation"
    }

    fun cancelMessageVideoRender() {
        localExecutionManager.cancelCurrentJob()
    }

    fun saveMessageVideoToUri(uri: Uri, mp4Path: String) {
        viewModelScope.launch {
            localExecutionManager.saveMp4ToDocumentUri(java.io.File(mp4Path), uri)
                .onSuccess { bytes ->
                    _effects.emit(ChatUiEffect.ShowMessage("Saved MP4 (${bytes / 1024} KB)."))
                }
                .onFailure {
                    _effects.emit(ChatUiEffect.ShowMessage(it.localizedMessage ?: "Failed to save MP4."))
                }
        }
    }

    fun shareMessageVideo(mp4Path: String) {
        viewModelScope.launch {
            localExecutionManager.createShareMp4Intent(java.io.File(mp4Path))
                .onSuccess { intent -> _effects.emit(ChatUiEffect.LaunchShareIntent(intent)) }
                .onFailure { _effects.emit(ChatUiEffect.ShowMessage(it.localizedMessage ?: "Failed to share MP4.")) }
        }
    }

    private fun buildConversationTitle(prompt: String, attachments: List<AttachmentItem>): String {
        val raw = prompt.ifBlank { attachments.firstOrNull()?.fileName ?: "New Conversation" }
        return raw.replace('\n', ' ').trim().take(48)
    }

    private fun computeSlashMatches(
        composerText: String,
        enabledSkills: List<SkillMetadata>,
        selectedIds: List<String>
    ): List<SkillMetadata> {
        if (enabledSkills.isEmpty()) return emptyList()
        val match = Regex("(?:^|\\s)/([a-zA-Z0-9_-]*)$").find(composerText) ?: return emptyList()
        val query = match.groupValues[1]
        return enabledSkills.filter { skill ->
            !selectedIds.contains(skill.id) && (
                query.isBlank() ||
                    skill.slashCommand.removePrefix("/").startsWith(query, ignoreCase = true) ||
                    skill.name.contains(query, ignoreCase = true) ||
                    skill.description.contains(query, ignoreCase = true)
                )
        }
    }

    private fun resolveSkillsForPrompt(
        prompt: String,
        selectedIds: List<String>,
        enabledSkills: List<SkillMetadata>
    ): List<SkillMetadata> {
        if (enabledSkills.isEmpty()) return emptyList()
        val matchedById = selectedIds.mapNotNull { id -> enabledSkills.firstOrNull { it.id == id } }
        val matchedBySlash = enabledSkills.filter { skill ->
            val cmd = skill.slashCommand.trim()
            cmd.isNotBlank() && Regex("(^|\\s)${Regex.escape(cmd)}(\\b|$)", RegexOption.IGNORE_CASE)
                .containsMatchIn(prompt)
        }
        return (matchedById + matchedBySlash).distinctBy { it.id }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
    private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
