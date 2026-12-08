package com.example.ui.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.RenderPreset
import com.example.ui.theme.CodexMonoFont
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RenderStudioScreen(
    initialPrompt: String? = null,
    initialJson: String? = null,
    onBack: () -> Unit,
    viewModel: RenderStudioViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(initialPrompt, initialJson) {
        viewModel.applyInitialContext(initialPrompt, initialJson)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { eff ->
            when (eff) {
                is StudioUiEffect.ShowMessage -> snackbarHostState.showSnackbar(eff.message)
                is StudioUiEffect.LaunchShareIntent -> {
                    context.startActivity(Intent.createChooser(eff.intent, "Share Rendered MP4"))
                }
            }
        }
    }

    val saveMp4Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        if (uri != null) viewModel.saveRenderedMp4(uri)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.startLocalRender()
    }

    fun triggerRenderWithNotifCheck() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startLocalRender()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("studio_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text(
                        text = stringResource(R.string.render_studio),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(onClick = viewModel::refreshSystemDiagnostics) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh device telemetry")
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
            ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Video Studio") },
                    modifier = Modifier.testTag("studio_tab_video")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("JS & Canvas") },
                    modifier = Modifier.testTag("studio_tab_js")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Skills & Runtime") },
                    modifier = Modifier.testTag("studio_tab_skills")
                )
            }

            when (selectedTab) {
                0 -> VideoStudioTab(
                    state = state,
                    onPromptChange = viewModel::updatePrompt,
                    onSelectPreset = viewModel::selectPreset,
                    onLoadStickmanDefault = viewModel::loadDefault10SecondStickman,
                    onGenerateAiScene = viewModel::generateSceneWithAi,
                    onUpdateJson = viewModel::updateSceneJson,
                    onStartRender = ::triggerRenderWithNotifCheck,
                    onCancelRender = viewModel::cancelRender,
                    onSaveMp4 = { saveMp4Launcher.launch("avelin_stickman_10s.mp4") },
                    onShareMp4 = viewModel::shareRenderedMp4
                )
                1 -> JsAndCanvasTab(
                    state = state,
                    onSelectWorkspace = viewModel::selectWorkspace,
                    onScriptChange = viewModel::updateJsScript,
                    onRunScript = viewModel::runJsScript,
                    onSwitchMode = viewModel::switchMarkupMode,
                    onMarkupChange = viewModel::updateMarkupInput,
                    onRenderPreview = viewModel::renderMarkupPreview
                )
                else -> SkillsAndRuntimeTab(
                    state = state,
                    onInvokeTool = viewModel::invokeSkillTool
                )
            }
            }
        }
    }
}

@Composable
private fun VideoStudioTab(
    state: RenderStudioUiState,
    onPromptChange: (String) -> Unit,
    onSelectPreset: (RenderPreset) -> Unit,
    onLoadStickmanDefault: () -> Unit,
    onGenerateAiScene: () -> Unit,
    onUpdateJson: (String) -> Unit,
    onStartRender: () -> Unit,
    onCancelRender: () -> Unit,
    onSaveMp4: () -> Unit,
    onShareMp4: () -> Unit
) {
    val progress = state.renderProgress
    val isRunning = progress.state in listOf(
        ExecutionJobState.VALIDATING,
        ExecutionJobState.SCRIPTING,
        ExecutionJobState.RENDERING_FRAMES,
        ExecutionJobState.SYNTHESIZING_AUDIO,
        ExecutionJobState.ENCODING_MP4
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("video_studio_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Prompt & Scene Generation Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "10-Second Local Video Production",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    OutlinedTextField(
                        value = state.promptText,
                        onValueChange = onPromptChange,
                        label = { Text("Animation Prompt") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("studio_prompt_input")
                    )

                    Text("Resolution & Frame Rate", style = MaterialTheme.typography.labelMedium)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        RenderPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = state.selectedPreset == preset,
                                onClick = { onSelectPreset(preset) },
                                label = { Text(preset.label) }
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onLoadStickmanDefault,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Load 10s Stickman", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onGenerateAiScene,
                            enabled = !state.isGeneratingSceneAi && !isRunning,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (state.isGeneratingSceneAi) "Generating…" else "AI Scene JSON",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // 2. Render Action & Live Progress Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onStartRender,
                            enabled = !isRunning,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("render_mp4_button")
                        ) {
                            Icon(Icons.Rounded.MovieCreation, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.render_video))
                        }

                        if (isRunning) {
                            Button(
                                onClick = onCancelRender,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("cancel_render_button")
                            ) {
                                Icon(Icons.Rounded.Cancel, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.cancel_job))
                            }
                        }
                    }

                    if (progress.state != ExecutionJobState.IDLE) {
                        LinearProgressIndicator(
                            progress = { progress.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Stage: ${progress.state.name}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Frame ${progress.currentFrame}/${progress.totalFrames} • ${progress.fps}fps",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        if (progress.currentSceneName.isNotBlank()) {
                            Text(
                                text = "Current Scene: ${progress.currentSceneName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        progress.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        // 3. Verified MP4 Video Preview & Save/Share Card
        if (progress.state == ExecutionJobState.COMPLETED && !progress.outputMp4Path.isNullOrBlank()) {
            item {
                Mp4PreviewCard(
                    mp4File = File(progress.outputMp4Path),
                    sizeBytes = progress.outputMp4SizeBytes,
                    resolutionLabel = progress.resolutionLabel,
                    onSaveMp4 = onSaveMp4,
                    onShareMp4 = onShareMp4
                )
            }
        }

        // 4. Scene JSON Editor
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Scene Specification JSON",
                        style = MaterialTheme.typography.titleSmall
                    )
                    state.sceneValidationMessage?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.startsWith("Validation error")) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.secondary
                            }
                        )
                    }
                    OutlinedTextField(
                        value = state.sceneJsonText,
                        onValueChange = onUpdateJson,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont),
                        minLines = 6,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 5. Execution & FFmpeg Log Console
        if (state.logs.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Local Execution & FFmpeg Logs", style = MaterialTheme.typography.labelLarge)
                        state.logs.takeLast(18).forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Mp4PreviewCard(
    mp4File: File,
    sizeBytes: Long,
    resolutionLabel: String,
    onSaveMp4: () -> Unit,
    onShareMp4: () -> Unit
) {
    val context = LocalContext.current
    val player = remember(mp4File.absolutePath) {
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
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mp4_preview_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Verified MP4 Output",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "$resolutionLabel • ${sizeBytes / 1024} KB",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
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

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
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
private fun JsAndCanvasTab(
    state: RenderStudioUiState,
    onSelectWorkspace: (String?) -> Unit,
    onScriptChange: (String) -> Unit,
    onRunScript: () -> Unit,
    onSwitchMode: (String) -> Unit,
    onMarkupChange: (String) -> Unit,
    onRenderPreview: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("js_canvas_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("QuickJS Node-Compat Sandbox", style = MaterialTheme.typography.titleMedium)
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        FilterChip(
                            selected = state.selectedWorkspaceId == null,
                            onClick = { onSelectWorkspace(null) },
                            label = { Text("Scratch Sandbox") }
                        )
                        state.workspaces.forEach { ws ->
                            FilterChip(
                                selected = state.selectedWorkspaceId == ws.id,
                                onClick = { onSelectWorkspace(ws.id) },
                                label = { Text(ws.name) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = state.jsScriptInput,
                        onValueChange = onScriptChange,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont),
                        minLines = 6,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = onRunScript,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("run_js_sandbox_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Execute in Confined Sandbox")
                    }

                    state.jsResult?.let { res ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${res.engineUsed} • ${if (res.success) "OK" else "Failed"} (${res.durationMs}ms)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (res.success) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                )
                                res.stdoutLogs.forEach { log ->
                                    Text(log, style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont))
                                }
                                Text(
                                    text = "Return: ${res.returnValue.ifBlank { res.errorMessage ?: "void" }}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("SVG & HTML5 WebView Canvas Renderer", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.previewMode == "svg",
                            onClick = { onSwitchMode("svg") },
                            label = { Text("SVG Engine") }
                        )
                        FilterChip(
                            selected = state.previewMode == "html",
                            onClick = { onSwitchMode("html") },
                            label = { Text("HTML5 Canvas WebView") }
                        )
                    }

                    OutlinedTextField(
                        value = state.markupInput,
                        onValueChange = onMarkupChange,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = CodexMonoFont),
                        minLines = 5,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedButton(
                        onClick = onRenderPreview,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Render Local Snapshot")
                    }

                    state.renderedPreviewBitmap?.let { bmp ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Rendered local SVG or Canvas preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillsAndRuntimeTab(
    state: RenderStudioUiState,
    onInvokeTool: (skillId: String, toolName: String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("skills_runtime_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Device Resource Telemetry
        state.resources?.let { res ->
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Device Resource Monitor", style = MaterialTheme.typography.titleMedium)
                        }
                        Text("Storage Free: ${res.availableStorageMb} MB / ${res.totalStorageMb} MB", style = MaterialTheme.typography.bodySmall)
                        Text("App Heap: ${res.usedRamMb} MB / ${res.maxHeapMb} MB (Device Free RAM: ${res.deviceAvailableRamMb} MB)", style = MaterialTheme.typography.bodySmall)
                        Text("CPU Cores: ${res.cpuCores} • ABIs: ${res.supportedAbis.joinToString()}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Bundled Runtimes Verification
        item {
            Text("Embedded Runtimes", style = MaterialTheme.typography.titleSmall)
        }
        items(state.capabilities, key = { it.id }) { cap ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (cap.available) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = if (cap.available) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${cap.name} (${cap.licenseNote})", style = MaterialTheme.typography.labelLarge)
                        Text(cap.backend, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Text(cap.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Installed Skill Packages
        item {
            Text("Installed Skill Packages (${state.skills.size})", style = MaterialTheme.typography.titleSmall)
        }
        if (state.skills.isEmpty()) {
            item {
                Text(
                    text = "No user skills installed yet. Open Skills & Plugins to upload a skill package.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(state.skills, key = { it.id }) { skill ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (skill.version.isNotBlank()) "${skill.name} v${skill.version}" else skill.name,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = skill.description.ifBlank { "No description provided." },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Packages: SKILL.md • scripts(${skill.scriptFiles.size}) • assets(${skill.assetFiles.size}) • examples(${skill.exampleFiles.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        skill.approvedTools.forEach { tool ->
                            OutlinedButton(
                                onClick = { onInvokeTool(skill.id, tool) },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(tool, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
