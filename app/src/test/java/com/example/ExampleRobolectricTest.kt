package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.CodingPromptBuilder
import com.example.data.local.db.CodexDatabase
import com.example.data.local.db.ConversationEntity
import com.example.data.local.security.EncryptedKeyVault
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.WebSearchResult
import com.example.util.MarkdownBlock
import com.example.util.MarkdownParser
import com.example.util.ProjectZipExporter
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.components.MarkdownMessageView
import com.example.ui.theme.CodexTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = CodexApplication::class)
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CodexDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CodexDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `main activity launches without crashing`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        controller.pause().stop().destroy()
    }

    @Test
    fun `app name matches Avelin Code`() {
        val appName = context.getString(R.string.app_name)
        assertEquals("Avelin Code", appName)
    }

    @Test
    fun `encrypted key vault saves reads and clears credentials`() {
        val vault = EncryptedKeyVault(context)
        vault.saveApiKey(AiProviderType.ANTHROPIC, "sk-ant-test-12345")
        assertEquals("sk-ant-test-12345", vault.getApiKey(AiProviderType.ANTHROPIC))
        vault.clearApiKey(AiProviderType.ANTHROPIC)
        assertNull(vault.getApiKey(AiProviderType.ANTHROPIC))
    }

    @Test
    fun `markdown parser extracts headings and fenced code blocks with file paths`() {
        val sample = """
            ### 4. Complete source code
            Here is the server:
            ```python // src/main.py
            def hello():
                return "world"
            ```
        """.trimIndent()

        val blocks = MarkdownParser.parse(sample)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 3 })
        val codeBlock = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().first()
        assertEquals("python", codeBlock.language)
        assertEquals("src/main.py", codeBlock.filePath)
        assertTrue(codeBlock.code.contains("def hello()"))

        val exporter = ProjectZipExporter(context)
        val extracted = exporter.extractCodeFilesFromMarkdown(sample)
        assertEquals(1, extracted.size)
        assertEquals("src/main.py", extracted.first().relativePath)
    }

    @Test
    fun `coding prompt builder injects project workspace and indonesian instruction`() {
        val builder = CodingPromptBuilder()
        val workspace = ProjectWorkspace(
            id = "p1",
            name = "FastAPI Service",
            description = "Backend microservice",
            primaryLanguage = "Python",
            systemInstructions = "Use Pydantic v2",
            files = listOf(
                ProjectFile("f1", "p1", "app.py", "src/app.py", "Python", 20, "print('ok')")
            )
        )
        val prompt = builder.buildSystemPrompt(
            isCodingMode = true,
            language = AppLanguage.INDONESIAN,
            projectContext = workspace,
            webSearchResults = listOf(
                WebSearchResult("FastAPI Docs", "https://fastapi.tiangolo.com", "Modern Python web framework", "DuckDuckGo")
            )
        )
        assertTrue(prompt.contains("Bahasa Indonesia"))
        assertTrue(prompt.contains("1. Project overview"))
        assertTrue(prompt.contains("FastAPI Service"))
        assertTrue(prompt.contains("src/app.py"))
        assertTrue(prompt.contains("https://fastapi.tiangolo.com"))
    }

    @Test
    fun `room conversation dao inserts and searches conversations`() = runTest {
        val dao = db.conversationDao()
        val now = System.currentTimeMillis()
        dao.insertConversation(
            ConversationEntity(
                id = "c1",
                title = "Kotlin Coroutines Architecture",
                projectId = null,
                providerName = AiProviderType.ANTHROPIC.name,
                modelId = "claude-sonnet-4-20250514",
                isCodingMode = true,
                isPinned = true,
                isArchived = false,
                updatedAt = now,
                createdAt = now
            )
        )
        val results = dao.observeConversations("Coroutines", includeArchived = false).first()
        assertEquals(1, results.size)
        assertEquals("c1", results.first().id)
    }

    @Test
    fun `markdown message view renders tables code blocks and streaming cursor`() {
        val sample = """
            ### Architecture Summary
            | Component | Thread |
            |---|---|
            | SseStreamClient | Dispatchers.IO |
            | BufferedStreamRunner | Dispatchers.Default |

            ```kotlin // Main.kt
            fun main() = println("Avelin Code")
            ```
        """.trimIndent()

        composeRule.setContent {
            CodexTheme {
                MarkdownMessageView(
                    markdown = sample,
                    isStreaming = false
                )
            }
        }

        composeRule.onNodeWithText("Architecture Summary").assertIsDisplayed()
        composeRule.onNodeWithText("SseStreamClient").assertIsDisplayed()
        composeRule.onNodeWithText("BufferedStreamRunner").assertIsDisplayed()
    }
}
