package com.example.ui.skills

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.skills.SkillsManager
import com.example.domain.model.SkillExecutionLogEntry
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StagedSkillPackage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SkillsStudioUiState(
    val skills: List<SkillMetadata> = emptyList(),
    val executionLogs: List<SkillExecutionLogEntry> = emptyList(),
    val searchQuery: String = "",
    val selectedSkillId: String? = null,
    val pendingStage: StagedSkillPackage? = null,
    val isImporting: Boolean = false,
    val toolResultOutput: String? = null
) {
    val selectedSkill: SkillMetadata?
        get() = skills.firstOrNull { it.id == selectedSkillId }
}

sealed interface SkillsUiEffect {
    data class ShowMessage(val text: String) : SkillsUiEffect
}

@HiltViewModel
class SkillsStudioViewModel @Inject constructor(
    private val skillsManager: SkillsManager
) : ViewModel() {

    private val _local = MutableStateFlow(LocalState())
    private val _effects = MutableSharedFlow<SkillsUiEffect>()
    val effects: SharedFlow<SkillsUiEffect> = _effects.asSharedFlow()

    private data class LocalState(
        val searchQuery: String = "",
        val selectedSkillId: String? = null,
        val pendingStage: StagedSkillPackage? = null,
        val isImporting: Boolean = false,
        val toolResultOutput: String? = null
    )

    val uiState: StateFlow<SkillsStudioUiState> = combine(
        skillsManager.installedSkills,
        skillsManager.executionLogs,
        _local
    ) { skills, logs, local ->
        val validSelected = local.selectedSkillId?.takeIf { id -> skills.any { it.id == id } }
        SkillsStudioUiState(
            skills = skills,
            executionLogs = logs,
            searchQuery = local.searchQuery,
            selectedSkillId = validSelected,
            pendingStage = local.pendingStage,
            isImporting = local.isImporting,
            toolResultOutput = local.toolResultOutput
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SkillsStudioUiState(
            skills = skillsManager.installedSkills.value,
            executionLogs = skillsManager.executionLogs.value
        )
    )

    fun refreshSkills() {
        viewModelScope.launch {
            skillsManager.loadAvailableSkills()
        }
    }

    fun updateSearchQuery(query: String) {
        _local.update { it.copy(searchQuery = query) }
    }

    fun selectSkill(skill: SkillMetadata?) {
        _local.update { it.copy(selectedSkillId = skill?.id, toolResultOutput = null) }
    }

    fun stageFileUri(uri: Uri) {
        viewModelScope.launch {
            _local.update { it.copy(isImporting = true) }
            skillsManager.stageSkillFromUri(uri)
                .onSuccess { staged ->
                    _local.update { it.copy(isImporting = false, pendingStage = staged) }
                }
                .onFailure { err ->
                    _local.update { it.copy(isImporting = false) }
                    _effects.emit(SkillsUiEffect.ShowMessage(err.localizedMessage ?: "Failed to read skill package."))
                }
        }
    }

    fun stageFolderUri(treeUri: Uri) {
        viewModelScope.launch {
            _local.update { it.copy(isImporting = true) }
            skillsManager.stageSkillFolderUri(treeUri)
                .onSuccess { staged ->
                    _local.update { it.copy(isImporting = false, pendingStage = staged) }
                }
                .onFailure { err ->
                    _local.update { it.copy(isImporting = false) }
                    _effects.emit(SkillsUiEffect.ShowMessage(err.localizedMessage ?: "Failed to inspect skill folder."))
                }
        }
    }

    fun confirmPendingInstall(grantScriptPermission: Boolean) {
        val staged = _local.value.pendingStage ?: return
        viewModelScope.launch {
            skillsManager.confirmInstallStagedSkill(staged.stagingId, grantScriptPermission)
                .onSuccess { installed ->
                    _local.update { it.copy(pendingStage = null, selectedSkillId = installed.id) }
                    _effects.emit(SkillsUiEffect.ShowMessage("Installed '${installed.name}' (${installed.slashCommand})"))
                }
                .onFailure { err ->
                    _effects.emit(SkillsUiEffect.ShowMessage(err.localizedMessage ?: "Skill installation failed."))
                }
        }
    }

    fun cancelPendingInstall() {
        val staged = _local.value.pendingStage ?: return
        viewModelScope.launch {
            skillsManager.discardStagedSkill(staged.stagingId)
            _local.update { it.copy(pendingStage = null) }
            _effects.emit(SkillsUiEffect.ShowMessage("Skill installation cancelled."))
        }
    }

    fun toggleSkillEnabled(skillId: String, enabled: Boolean) {
        viewModelScope.launch {
            skillsManager.setSkillEnabled(skillId, enabled)
            _effects.emit(SkillsUiEffect.ShowMessage(if (enabled) "Skill enabled" else "Skill disabled"))
        }
    }

    fun toggleScriptPermission(skillId: String, granted: Boolean) {
        viewModelScope.launch {
            skillsManager.setScriptPermissionGranted(skillId, granted)
            _effects.emit(
                SkillsUiEffect.ShowMessage(
                    if (granted) "Script execution permission granted" else "Script execution permission revoked"
                )
            )
        }
    }

    fun uninstallSkill(skillId: String) {
        viewModelScope.launch {
            skillsManager.uninstallSkill(skillId)
                .onSuccess {
                    _local.update {
                        if (it.selectedSkillId == skillId) it.copy(selectedSkillId = null, toolResultOutput = null) else it
                    }
                    _effects.emit(SkillsUiEffect.ShowMessage("Skill uninstalled"))
                }
                .onFailure { err ->
                    _effects.emit(SkillsUiEffect.ShowMessage(err.localizedMessage ?: "Failed to uninstall skill"))
                }
        }
    }

    fun runScript(skillId: String, scriptName: String) {
        viewModelScope.launch {
            skillsManager.runSkillScript(skillId, scriptName)
                .onSuccess { res ->
                    val output = buildString {
                        if (res.stdoutLogs.isNotEmpty()) appendLine(res.stdoutLogs.joinToString("\n"))
                        append(res.returnValue.ifBlank { "Script completed in ${res.durationMs}ms" })
                    }.trim()
                    _local.update { it.copy(toolResultOutput = output) }
                    _effects.emit(SkillsUiEffect.ShowMessage("Executed '$scriptName'"))
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Script execution failed"
                    _local.update { it.copy(toolResultOutput = "Blocked / Error: $msg") }
                    _effects.emit(SkillsUiEffect.ShowMessage(msg))
                }
        }
    }

    fun invokeTool(skillId: String, toolName: String, prompt: String = "") {
        viewModelScope.launch {
            skillsManager.invokeApprovedTool(skillId, toolName, prompt)
                .onSuccess { res ->
                    _local.update { it.copy(toolResultOutput = res) }
                    _effects.emit(SkillsUiEffect.ShowMessage("Executed '$toolName'"))
                }
                .onFailure { err ->
                    val msg = err.localizedMessage ?: "Tool execution failed"
                    _local.update { it.copy(toolResultOutput = "Error: $msg") }
                    _effects.emit(SkillsUiEffect.ShowMessage(msg))
                }
        }
    }
}
