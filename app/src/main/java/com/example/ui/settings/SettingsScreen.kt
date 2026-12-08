package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.ModelCatalog
import com.example.ui.theme.StatusSuccess

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showClearConfirm by remember { mutableStateOf(false) }

    var proxyUrlInput by remember(state.preferences.backendProxyUrl) {
        mutableStateOf(state.preferences.backendProxyUrl)
    }
    var customBaseUrlInput by remember(state.preferences.customOpenAiBaseUrl) {
        mutableStateOf(state.preferences.customOpenAiBaseUrl)
    }
    var customModelIdInput by remember(state.preferences.customOpenAiModelId) {
        mutableStateOf(state.preferences.customOpenAiModelId)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Text("Settings", style = MaterialTheme.typography.headlineSmall)
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .widthIn(max = 820.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. AI Provider & Model
            item {
                SettingsSectionCard(title = "Active AI Provider & Model") {
                    Text(
                        text = "Enter your API key below (no Base URL needed for Gemini, Anthropic, OpenAI, or OpenRouter) and models will appear automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProviderType.entries.take(3).forEach { p ->
                            FilterChip(
                                selected = state.preferences.selectedProvider == p,
                                onClick = { viewModel.selectProvider(p) },
                                label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProviderType.entries.drop(3).forEach { p ->
                            FilterChip(
                                selected = state.preferences.selectedProvider == p,
                                onClick = { viewModel.selectProvider(p) },
                                label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Model", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(4.dp))
                    when (state.preferences.selectedProvider) {
                        AiProviderType.CUSTOM_OPENAI -> {
                            val customModels = remember(state.preferences.customOpenAiModelId) {
                                state.preferences.customOpenAiModelId
                                    .split(',', '\n')
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                                    .distinct()
                            }
                            if (customModels.isEmpty()) {
                                Text(
                                    text = "No custom model or combo names saved yet. Add them in Custom LLM / Router below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    customModels.forEach { customName ->
                                        FilterChip(
                                            selected = state.preferences.selectedModelId == customName,
                                            onClick = { viewModel.selectModel(AiProviderType.CUSTOM_OPENAI, customName) },
                                            label = { Text(customName) }
                                        )
                                    }
                                }
                            }
                        }
                        AiProviderType.GEMINI_BUILTIN -> {
                            if (!state.keyStatus.geminiConfigured) {
                                Text(
                                    text = "Add your Google Gemini API key below and Gemini models will load automatically.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                val geminiModels = remember(state.preferences.geminiDiscoveredModels) {
                                    ModelCatalog.geminiModelsForPreferences(state.preferences)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    geminiModels.forEach { m ->
                                        FilterChip(
                                            selected = state.preferences.selectedModelId == m.id,
                                            onClick = { viewModel.selectModel(m.provider, m.id) },
                                            label = { Text(m.displayName) }
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            val models = ModelCatalog.modelsForProvider(state.preferences.selectedProvider)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                models.forEach { m ->
                                    FilterChip(
                                        selected = state.preferences.selectedModelId == m.id,
                                        onClick = { viewModel.selectModel(m.provider, m.id) },
                                        label = { Text("${m.displayName} (${m.contextWindow})") }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Encrypted API Key Vault
            item {
                SettingsSectionCard(title = "Encrypted API Vault (AES-256-GCM)") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = StatusSuccess,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Keys are encrypted with Android Keystore and stored locally on-device. Never logged or bundled in APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(12.dp))

                    ApiKeyEntryRow(
                        label = "Google Gemini API Key",
                        placeholder = "AIza...",
                        isConfigured = state.keyStatus.geminiConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.GEMINI_BUILTIN, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.GEMINI_BUILTIN) }
                    )
                    Spacer(Modifier.height(10.dp))

                    ApiKeyEntryRow(
                        label = "Anthropic Claude API Key",
                        placeholder = "sk-ant-...",
                        isConfigured = state.keyStatus.anthropicConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.ANTHROPIC, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.ANTHROPIC) }
                    )
                    Spacer(Modifier.height(10.dp))

                    ApiKeyEntryRow(
                        label = "OpenAI API Key",
                        placeholder = "sk-...",
                        isConfigured = state.keyStatus.openAiConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.OPENAI, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.OPENAI) }
                    )
                    Spacer(Modifier.height(10.dp))

                    ApiKeyEntryRow(
                        label = "OpenRouter API Key",
                        placeholder = "sk-or-...",
                        isConfigured = state.keyStatus.openRouterConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.OPENROUTER, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.OPENROUTER) }
                    )
                }
            }

            // 2b. Custom LLM / Router (9Router, Groq, DeepSeek, LiteLLM, etc.)
            item {
                SettingsSectionCard(title = "Custom LLM / Router (9Router, Groq, etc.)") {
                    Text(
                        text = "Connect any OpenAI-compatible router or LLM gateway. Enter your Base URL, one or more model or router combo names (separated by commas), and your API key.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ModelCatalog.customRouterPresets.forEach { preset ->
                            FilterChip(
                                selected = customBaseUrlInput == preset.baseUrl,
                                onClick = {
                                    customBaseUrlInput = preset.baseUrl
                                },
                                label = { Text(preset.name, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customBaseUrlInput,
                        onValueChange = { customBaseUrlInput = it },
                        label = { Text("Base URL (Local or Cloud OpenAI-compatible)") },
                        placeholder = { Text("http://127.0.0.1:20128/v1 or http://192.168.x.x:20128/v1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customModelIdInput,
                        onValueChange = { customModelIdInput = it },
                        label = { Text("Model / Combo Name(s) (comma-separated)") },
                        placeholder = { Text("e.g. aragon, combo-gratis") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { viewModel.saveCustomOpenAiConfig(customBaseUrlInput, customModelIdInput) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save & Activate Custom Router")
                    }
                    Spacer(Modifier.height(12.dp))
                    ApiKeyEntryRow(
                        label = "Custom Router API Key (optional for localhost)",
                        placeholder = "sk-... or leave blank for local",
                        isConfigured = state.keyStatus.customOpenAiConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.CUSTOM_OPENAI, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.CUSTOM_OPENAI) }
                    )
                }
            }

            // 3. Backend Proxy Configuration
            item {
                SettingsSectionCard(title = "Codex Backend Proxy") {
                    Text(
                        text = "Recommended for production: route requests through your self-hosted Codex proxy server (/backend) so provider keys remain server-side.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = proxyUrlInput,
                        onValueChange = { proxyUrlInput = it },
                        label = { Text("Proxy Base URL") },
                        placeholder = { Text("https://codex-proxy.yourdomain.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { viewModel.saveBackendProxyUrl(proxyUrlInput) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save Proxy URL")
                    }
                    Spacer(Modifier.height(12.dp))
                    ApiKeyEntryRow(
                        label = "Proxy Bearer Auth Token",
                        placeholder = "codex-proxy-token...",
                        isConfigured = state.keyStatus.backendAuthConfigured,
                        onSave = { viewModel.saveApiKey(AiProviderType.BACKEND_PROXY, it) },
                        onClear = { viewModel.clearApiKey(AiProviderType.BACKEND_PROXY) }
                    )
                }
            }

            // 4. Appearance & Language
            item {
                SettingsSectionCard(title = "Theme & Language") {
                    Text("Theme", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.preferences.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("Language / Bahasa", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = state.preferences.language == lang,
                                onClick = { viewModel.setLanguage(lang) },
                                label = { Text(lang.displayName) }
                            )
                        }
                    }
                }
            }

            // 5. Chat & Coding Preferences
            item {
                SettingsSectionCard(title = "Chat & Coding Preferences") {
                    PreferenceSwitchRow(
                        title = "Enable Coding Mode by default",
                        subtitle = "Structure full project responses into 8 engineering sections",
                        checked = state.preferences.codingModeDefault,
                        onCheckedChange = viewModel::setCodingModeDefault
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    PreferenceSwitchRow(
                        title = "Enable Web Search by default",
                        subtitle = "Ground responses with live DuckDuckGo, GitHub & Wikipedia results",
                        checked = state.preferences.webSearchDefault,
                        onCheckedChange = viewModel::setWebSearchDefault
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    PreferenceSwitchRow(
                        title = "Show token usage badges",
                        subtitle = "Display input and output token counts below responses",
                        checked = state.preferences.showTokenUsage,
                        onCheckedChange = viewModel::setShowTokenUsage
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    Text(
                        text = "Temperature: ${"%.2f".format(state.preferences.temperature)}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = state.preferences.temperature,
                        onValueChange = viewModel::setTemperature,
                        valueRange = 0f..1f
                    )
                }
            }

            // 6. Usage Statistics & History Management
            item {
                SettingsSectionCard(title = "Usage Statistics & Storage") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatMetric("Requests", state.usageStats.totalRequests.toString())
                        StatMetric("Prompt Tok", state.usageStats.totalPromptTokens.toString())
                        StatMetric("Output Tok", state.usageStats.totalCompletionTokens.toString())
                        StatMetric("Chats", state.usageStats.totalConversations.toString())
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = viewModel::resetUsageStats,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Reset Stats")
                        }
                        Button(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("clear_history_button")
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clear History")
                        }
                    }
                }
            }

            // 7. About Avelin Code
            item {
                SettingsSectionCard(title = "About Avelin Code") {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Avelin Code v1.0.0",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = "Built with Jetpack Compose, Clean Architecture + MVVM, Room, DataStore, Hilt, Retrofit/OkHttp SSE, and Android Keystore AES-256-GCM encryption.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear All Conversations?") },
            text = { Text("This permanently deletes all saved chat history from local storage. Project workspaces will be kept.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearConversationHistory()
                        showClearConfirm = false
                    }
                ) { Text("Delete All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ApiKeyEntryRow(
    label: String,
    placeholder: String,
    isConfigured: Boolean,
    onSave: (String) -> Unit,
    onClear: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isConfigured) Icons.Rounded.CheckCircle else Icons.Rounded.Key,
                    contentDescription = null,
                    tint = if (isConfigured) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (isConfigured) "Encrypted & Saved" else "Not set",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isConfigured) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(if (isConfigured) "•••••••••••• (enter new to replace)" else placeholder) },
                singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle visibility"
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            )
            Button(
                enabled = input.isNotBlank(),
                onClick = {
                    onSave(input)
                    input = ""
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Save")
            }
            if (isConfigured) {
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun PreferenceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
