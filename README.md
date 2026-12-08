# Codex AI — Advanced AI Coding Assistant for Android

Codex AI is a Clean Architecture + MVVM Jetpack Compose Android application designed for full-stack software engineering, architecture design, multi-file project analysis, and streaming AI code synthesis.

## Features
- **Claude-inspired Editorial Interface**: Warm Parchment light theme and Obsidian Terminal dark theme, Newsreader + Plus Jakarta Sans + JetBrains Mono typography, responsive sidebar / permanent tablet drawer, and rounded auto-resizing composer.
- **Multi-Provider SSE Streaming Engine**:
  - **Anthropic Claude API** (`claude-sonnet-4`, `claude-3.7-sonnet`, `claude-3.5-haiku`)
  - **OpenAI API** (`gpt-4.1`, `gpt-4o`, `o3-mini`)
  - **OpenRouter API** (`anthropic/claude-sonnet-4`, `deepseek/deepseek-r1`, `qwen/qwen-2.5-coder-32b-instruct`)
  - **Codex Backend Proxy** (`/backend`) for server-side credential protection
  - **Google Gemini (Built-in)**: Displays clearly labeled sample previews unless Firebase AI Logic is enabled in the project.
- **Coding Mode**: Enforces structured 8-section engineering blueprints, syntax-highlighted code cards with line numbers, one-tap copy, single-file download, and complete **ZIP Project Export**.
- **Project Workspaces**: Persistent project containers with primary language, custom instructions, attached source files/ZIP archives, and project-scoped chat history.
- **Integrated AI Tools**:
  - Live Web Search grounding (DuckDuckGo, GitHub Repositories, Wikipedia)
  - Image/Screenshot upload via Android Photo Picker
  - PDF text & page preview analysis + ZIP codebase inspection
  - Voice-to-Text input (`SpeechRecognizer`)
  - Full English and Bahasa Indonesia localization

## Architecture
- `domain/` — Pure Kotlin models & repository interfaces
- `data/` — Room Database, DataStore Preferences, Android Keystore AES-256-GCM `EncryptedKeyVault`, OkHttp SSE client, Retrofit search APIs, AI provider routers
- `util/` — `FileAttachmentProcessor`, `ProjectZipExporter`, `MarkdownParser`, `SyntaxHighlighter`
- `ui/` — Jetpack Compose screens (`ChatScreen`, `WorkspaceScreen`, `SettingsScreen`) + ViewModels + Hilt DI
- `backend/` — Node.js Express SSE backend proxy server

## Security Model
- **Zero hardcoded API keys** in APK or source code.
- User-entered API keys & proxy bearer tokens are encrypted on-device using **Android Keystore AES-256-GCM**.
- Production deployments should route traffic through `/backend` so provider keys remain server-side.
- `HttpLoggingInterceptor` is restricted to `BASIC` level so `Authorization` and `x-api-key` headers are never logged.

## Backend Proxy Setup
```bash
cd backend
cp .env.example .env
# Edit .env with your PROXY_AUTH_TOKEN and provider API keys
npm install
npm start
```
Then open **Settings -> Codex Backend Proxy** in the Android app, enter your proxy HTTPS URL and Bearer token, and select **Codex Backend Proxy** in the model picker.

## Building the Android APK

### Debug APK
```bash
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk
```

### Release APK
Configure signing credentials (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD` environment variables) and run:
```bash
./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk
```

## Running Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```
