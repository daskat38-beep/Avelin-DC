package com.example.ui.skills

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.SkillExecutionLogEntry
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StagedSkillPackage
import com.example.ui.theme.CodexMonoFont

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsStudioScreen(
    onBack: () -> Unit,
    viewModel: SkillsStudioViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showUploadFormatDialog by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.stageFileUri(uri)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) viewModel.stageFolderUri(treeUri)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { eff ->
            when (eff) {
                is SkillsUiEffect.ShowMessage -> snackbarHostState.showSnackbar(eff.text)
            }
        }
    }

    val filteredSkills = remember(state.skills, state.searchQuery) {
        if (state.searchQuery.isBlank()) state.skills
        else state.skills.filter {
            it.name.contains(state.searchQuery, ignoreCase = true) ||
                it.description.contains(state.searchQuery, ignoreCase = true) ||
                it.slashCommand.contains(state.searchQuery, ignoreCase = true) ||
                it.author.contains(state.searchQuery, ignoreCase = true)
        }
    }

    if (showUploadFormatDialog) {
        UploadSkillFormatDialog(
            onDismiss = { showUploadFormatDialog = false },
            onPickZip = {
                showUploadFormatDialog = false
                filePicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
            },
            onPickMarkdown = {
                showUploadFormatDialog = false
                filePicker.launch(arrayOf("text/markdown", "text/plain", "*/*"))
            },
            onPickFolder = {
                showUploadFormatDialog = false
                folderPicker.launch(null)
            }
        )
    }

    state.pendingStage?.let { staged ->
        SkillInstallConfirmationDialog(
            staged = staged,
            onConfirm = { grantScripts -> viewModel.confirmPendingInstall(grantScripts) },
            onCancel = { viewModel.cancelPendingInstall() }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("skills_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text(
                        text = "Skills & Plugins",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    Button(
                        onClick = { showUploadFormatDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("topbar_upload_skill_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Upload Skill")
                    }
                }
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
                    .widthIn(max = 900.dp)
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.isImporting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (state.skills.isEmpty()) {
                    EmptySkillsState(
                        onUploadClick = { showUploadFormatDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = viewModel::updateSearchQuery,
                        singleLine = true,
                        placeholder = { Text("Search installed skills or commands...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("skills_search_input")
                    )

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(filteredSkills, key = { it.id }) { skill ->
                            InstalledSkillCard(
                                skill = skill,
                                isSelected = state.selectedSkill?.id == skill.id,
                                onSelect = {
                                    viewModel.selectSkill(if (state.selectedSkill?.id == skill.id) null else skill)
                                },
                                onToggleEnabled = { enabled -> viewModel.toggleSkillEnabled(skill.id, enabled) },
                                onUninstall = { viewModel.uninstallSkill(skill.id) }
                            )
                        }

                        state.selectedSkill?.let { selected ->
                            item(key = "skill_inspector_${selected.id}") {
                                InstalledSkillInspector(
                                    skill = selected,
                                    logs = state.executionLogs.filter { it.skillId == selected.id },
                                    toolResult = state.toolResultOutput,
                                    onToggleScriptPermission = { granted ->
                                        viewModel.toggleScriptPermission(selected.id, granted)
                                    },
                                    onRunScript = { scriptName -> viewModel.runScript(selected.id, scriptName) },
                                    onInvokeTool = { toolName -> viewModel.invokeTool(selected.id, toolName) },
                                    onClose = { viewModel.selectSkill(null) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySkillsState(
    onUploadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.testTag("empty_skills_state"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderZip,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(14.dp)
                            .size(32.dp)
                    )
                }

                Text(
                    text = "No Skills Installed",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Upload a skill package to extend CODEX AI capabilities.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(4.dp))

                Button(
                    onClick = onUploadClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("empty_upload_skill_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Upload Skill")
                }

                Text(
                    text = "Supports .zip skill packages, SKILL.md files, and skill folders.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun UploadSkillFormatDialog(
    onDismiss: () -> Unit,
    onPickZip: () -> Unit,
    onPickMarkdown: () -> Unit,
    onPickFolder: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Upload Skill Package") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Choose how you want to import your skill from Android storage:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onPickZip,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_zip_skill_button")
                ) {
                    Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ZIP Skill Package (.zip)", modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = onPickMarkdown,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_markdown_skill_button")
                ) {
                    Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("SKILL.md File (.md)", modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = onPickFolder,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_folder_skill_button")
                ) {
                    Icon(Icons.Rounded.FolderSpecial, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Skill Folder", modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun SkillInstallConfirmationDialog(
    staged: StagedSkillPackage,
    onConfirm: (grantScriptPermission: Boolean) -> Unit,
    onCancel: () -> Unit
) {
    val skill = staged.detectedSkill
    var grantScripts by remember(staged.stagingId) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Confirm Skill Installation") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = skill.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = skill.slashCommand,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = CodexMonoFont),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = buildString {
                            append(if (skill.version.isNotBlank()) "v${skill.version}" else "Version not specified")
                            if (skill.author.isNotBlank()) append(" • by ${skill.author}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = skill.description.ifBlank { "No description provided in package." },
                    style = MaterialTheme.typography.bodySmall
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Detected Structure (${staged.detectedFiles.size} file(s)):", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "SKILL.md • scripts (${skill.scriptFiles.size}) • assets (${skill.assetFiles.size}) • references (${skill.referenceFiles.size}) • examples (${skill.exampleFiles.size}) • engine (${skill.engineFiles.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (skill.dependencies.isNotEmpty()) {
                            Text(
                                text = "Declared dependencies: ${skill.dependencies.joinToString()}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (skill.isCompatible) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (skill.isCompatible) "Compatibility: Compatible" else "Compatibility Warning: Missing Dependencies",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (skill.isCompatible) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                        )
                        skill.compatibilityNotes.forEach { note ->
                            Text("• $note", style = MaterialTheme.typography.labelSmall)
                        }
                        skill.missingDependencies.forEach { missing ->
                            Text(
                                text = "• Missing: $missing",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (skill.scriptFiles.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = grantScripts,
                            onCheckedChange = { grantScripts = it }
                        )
                        Text(
                            text = "Grant sandboxed JavaScript execution permission (${skill.scriptFiles.size} script file(s))",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(grantScripts) },
                modifier = Modifier.testTag("confirm_install_skill_button")
            ) {
                Text("Confirm & Install")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_install_skill_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun InstalledSkillCard(
    skill: SkillMetadata,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUninstall: () -> Unit
) {
    var showUninstallDialog by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        onClick = onSelect,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("skill_card_${skill.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = skill.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = skill.slashCommand,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = CodexMonoFont),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = skill.description.ifBlank { "No description provided." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(4.dp))
                val metaParts = buildList {
                    add(if (skill.version.isNotBlank()) "v${skill.version}" else "No version")
                    if (skill.author.isNotBlank()) add(skill.author)
                    add(if (skill.enabled) "Installed • Enabled" else "Installed • Disabled")
                }
                Text(
                    text = metaParts.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (skill.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!skill.isCompatible) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "${skill.missingDependencies.size} missing dependency item(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Switch(
                checked = skill.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("skill_enable_switch_${skill.id}")
            )

            IconButton(
                onClick = { showUninstallDialog = true },
                modifier = Modifier
                    .size(40.dp)
                    .testTag("skill_uninstall_button_${skill.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Uninstall ${skill.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (showUninstallDialog) {
        AlertDialog(
            onDismissRequest = { showUninstallDialog = false },
            title = { Text("Uninstall Skill") },
            text = { Text("Uninstall '${skill.name}'? Its files and ${skill.slashCommand} command will be permanently removed.") },
            confirmButton = {
                Button(
                    onClick = {
                        showUninstallDialog = false
                        onUninstall()
                    },
                    modifier = Modifier.testTag("confirm_uninstall_${skill.id}")
                ) {
                    Text("Uninstall")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showUninstallDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun InstalledSkillInspector(
    skill: SkillMetadata,
    logs: List<SkillExecutionLogEntry>,
    toolResult: String?,
    onToggleScriptPermission: (Boolean) -> Unit,
    onRunScript: (String) -> Unit,
    onInvokeTool: (String) -> Unit,
    onClose: () -> Unit
) {
    var activeTab by remember(skill.id) { mutableIntStateOf(0) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("skill_inspector_${skill.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${skill.name} (${skill.slashCommand})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close inspector")
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                FilterChip(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    label = { Text("SKILL.md") }
                )
                FilterChip(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    label = { Text("Dependencies") }
                )
                FilterChip(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    label = { Text("Permissions & Run") }
                )
            }

            when (activeTab) {
                0 -> {
                    Text(
                        text = "Format: ${skill.sourceFormat} • Original: ${skill.originalPackageName.ifBlank { "N/A" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (skill.author.isNotBlank()) {
                        Text("Author: ${skill.author}", style = MaterialTheme.typography.labelSmall)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = skill.instructionMarkdown,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont)
                            )
                        }
                    }
                }
                1 -> {
                    Text(
                        text = "Required Runtimes: ${skill.requiredRuntimes.ifEmpty { listOf("None declared") }.joinToString()}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Declared Dependencies: ${skill.dependencies.ifEmpty { listOf("None declared") }.joinToString()}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Files: scripts(${skill.scriptFiles.size}), references(${skill.referenceFiles.size}), assets(${skill.assetFiles.size}), examples(${skill.exampleFiles.size}), engine(${skill.engineFiles.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (skill.compatibilityNotes.isNotEmpty()) {
                        Text("Compatibility:", style = MaterialTheme.typography.labelMedium)
                        skill.compatibilityNotes.forEach { note ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                                Text(note, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (skill.missingDependencies.isNotEmpty()) {
                        Text("Missing Dependencies:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                        skill.missingDependencies.forEach { missing ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                                Text(missing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = if (skill.scriptExecutionGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text("Script Execution Permission", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        text = if (skill.scriptExecutionGranted) "Granted (QuickJS sandbox only)" else "Denied (Safe default)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = skill.scriptExecutionGranted,
                                onCheckedChange = onToggleScriptPermission
                            )
                        }
                    }

                    Text(
                        text = "Declared Permissions: ${skill.permissions.ifEmpty { listOf("None declared") }.joinToString()}",
                        style = MaterialTheme.typography.bodySmall
                    )

                    if (skill.scriptFiles.isNotEmpty()) {
                        Text("Scripts (${skill.scriptFiles.size})", style = MaterialTheme.typography.labelMedium)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            skill.scriptFiles.forEach { script ->
                                OutlinedButton(
                                    onClick = { onRunScript(script) },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(script, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    if (skill.approvedTools.isNotEmpty()) {
                        Text("Declared Tools", style = MaterialTheme.typography.labelMedium)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            skill.approvedTools.forEach { tool ->
                                OutlinedButton(
                                    onClick = { onInvokeTool(tool) },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tool, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    toolResult?.let { res ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Output:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(res, style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont))
                            }
                        }
                    }

                    if (logs.isNotEmpty()) {
                        Text("Recent Logs", style = MaterialTheme.typography.labelMedium)
                        logs.take(5).forEach { log ->
                            Text(
                                text = "[${log.action}] ${log.details}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = CodexMonoFont),
                                color = if (log.success) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}
