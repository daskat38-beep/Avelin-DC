package com.example.ui.workspace

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.model.Conversation
import com.example.domain.model.ProjectWorkspace
import com.example.domain.repository.ChatRepository
import com.example.domain.repository.ProjectRepository
import com.example.util.FileAttachmentProcessor
import com.example.util.ProjectZipExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WorkspaceUiState(
    val projects: List<ProjectWorkspace> = emptyList(),
    val selectedProject: ProjectWorkspace? = null,
    val projectConversations: List<Conversation> = emptyList(),
    val isImportingFiles: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorkspaceViewModel @Inject constructor(
    private val projectRepository: ProjectRepository,
    private val chatRepository: ChatRepository,
    private val fileProcessor: FileAttachmentProcessor,
    private val zipExporter: ProjectZipExporter
) : ViewModel() {

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    private val _isImporting = MutableStateFlow(false)

    private val _messages = MutableSharedFlow<String>()
    val messages = _messages.asSharedFlow()

    private val selectedProjectFlow = _selectedProjectId.flatMapLatest { id ->
        if (id == null) flowOf(null) else projectRepository.observeProject(id)
    }

    private val projectConversationsFlow = _selectedProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else chatRepository.observeProjectConversations(id)
    }

    val uiState: StateFlow<WorkspaceUiState> = combine(
        projectRepository.observeProjects(),
        selectedProjectFlow,
        projectConversationsFlow,
        _isImporting
    ) { projects, selected, convs, importing ->
        WorkspaceUiState(
            projects = projects,
            selectedProject = selected,
            projectConversations = convs,
            isImportingFiles = importing
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WorkspaceUiState())

    fun selectProject(projectId: String?) {
        _selectedProjectId.value = projectId
    }

    fun createProject(
        name: String,
        description: String,
        primaryLanguage: String,
        instructions: String
    ) {
        viewModelScope.launch {
            val created = projectRepository.createProject(name, description, primaryLanguage, instructions)
            _selectedProjectId.value = created.id
            _messages.emit("Workspace '${created.name}' created.")
        }
    }

    fun updateProject(project: ProjectWorkspace) {
        viewModelScope.launch {
            projectRepository.updateProject(project)
            _messages.emit("Workspace updated.")
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectRepository.deleteProject(projectId)
            if (_selectedProjectId.value == projectId) {
                _selectedProjectId.value = null
            }
            _messages.emit("Workspace deleted.")
        }
    }

    fun importFilesToProject(projectId: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isImporting.value = true
            var addedCount = 0
            uris.forEach { uri ->
                fileProcessor.extractProjectFilesFromUri(projectId, uri)
                    .onSuccess { files ->
                        projectRepository.addFilesToProject(projectId, files)
                        addedCount += files.size
                    }
                    .onFailure { e ->
                        _messages.emit(e.localizedMessage ?: "Failed to import file.")
                    }
            }
            _isImporting.value = false
            if (addedCount > 0) {
                _messages.emit("Added $addedCount file(s) to project context.")
            }
        }
    }

    fun removeFile(fileId: String) {
        viewModelScope.launch {
            projectRepository.removeFileFromProject(fileId)
        }
    }

    fun exportWorkspaceZip(uri: Uri, workspace: ProjectWorkspace) {
        viewModelScope.launch {
            zipExporter.writeWorkspaceZipToUri(uri, workspace)
                .onSuccess { count -> _messages.emit("Exported $count files to ZIP.") }
                .onFailure { _messages.emit(it.localizedMessage ?: "ZIP export failed.") }
        }
    }
}
