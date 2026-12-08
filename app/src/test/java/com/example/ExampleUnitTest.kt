package com.example

import com.example.data.ai.CodingPromptBuilder
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.ModelCatalog
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.WebSearchResult
import com.example.util.MarkdownBlock
import com.example.util.MarkdownParser
import com.example.util.SyntaxHighlighter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `markdown parser extracts headings lists quotes and fenced code blocks`() {
        val sample = """
            ### 1. Project overview
            A microservice in Python.
            - FastAPI
            1. Install deps
            > Note: production ready
            ```python // src/main.py
            def hello():
                return "world"
            ```
        """.trimIndent()

        val blocks = MarkdownParser.parse(sample)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 3 })
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem })
        assertTrue(blocks.any { it is MarkdownBlock.NumberedItem })
        assertTrue(blocks.any { it is MarkdownBlock.BlockQuote })
        val codeBlock = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().first()
        assertEquals("python", codeBlock.language)
        assertEquals("src/main.py", codeBlock.filePath)
        assertTrue(codeBlock.code.contains("def hello()"))
    }

    @Test
    fun `coding prompt builder injects coding sections project files and web search`() {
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
        assertTrue(prompt.contains("8. Testing and troubleshooting"))
        assertTrue(prompt.contains("FastAPI Service"))
        assertTrue(prompt.contains("src/app.py"))
        assertTrue(prompt.contains("https://fastapi.tiangolo.com"))
        assertTrue(prompt.contains("BUILT-IN ON-DEVICE MP4 STICKMAN & VIDEO RENDERER"))
        assertTrue(prompt.contains("AnimationProjectSpec"))

        val nonCodingPrompt = builder.buildSystemPrompt(
            isCodingMode = false,
            language = AppLanguage.INDONESIAN,
            projectContext = null,
            webSearchResults = emptyList()
        )
        assertTrue(nonCodingPrompt.contains("BUILT-IN ON-DEVICE MP4 STICKMAN & VIDEO RENDERER"))
        assertTrue(nonCodingPrompt.contains("Render MP4"))
    }

    @Test
    fun `model catalog resolves every provider and preserves custom model ids`() {
        AiProviderType.entries.forEach { provider ->
            val models = ModelCatalog.modelsForProvider(provider)
            assertTrue("Expected models for $provider", models.isNotEmpty())
        }
        assertTrue(ModelCatalog.customRouterPresets.any { it.name.startsWith("9Router") })
        val custom = ModelCatalog.findModel(AiProviderType.CUSTOM_OPENAI, "my-custom-coder-70b")
        assertEquals("my-custom-coder-70b", custom.id)
    }

    @Test
    fun `syntax highlighter styles keywords and strings`() {
        val annotated = SyntaxHighlighter.highlight("""fun greet() = "Codex"""", "kotlin")
        assertTrue(annotated.spanStyles.isNotEmpty())
    }

    @Test
    fun `configuredModels returns empty list when no api key or custom router is configured`() {
        val configured = ModelCatalog.configuredModels(
            preferences = com.example.domain.model.UserPreferences(),
            keyStatus = com.example.domain.model.ProviderKeyStatus()
        )
        assertTrue(configured.isEmpty())
    }

    @Test
    fun `configuredModels returns only user entered custom router models and combo names`() {
        val configured = ModelCatalog.configuredModels(
            preferences = com.example.domain.model.UserPreferences(
                customOpenAiBaseUrl = "http://localhost:20128/v1",
                customOpenAiModelId = "aragon, combo-gratis"
            ),
            keyStatus = com.example.domain.model.ProviderKeyStatus(customOpenAiConfigured = false)
        )
        assertEquals(listOf("aragon", "combo-gratis"), configured.map { it.id })
        assertEquals(listOf("aragon", "combo-gratis"), configured.map { it.displayName })
        assertTrue(configured.none { it.id == "gpt-4o" })
        assertTrue(configured.none { it.provider == AiProviderType.GEMINI_BUILTIN })
    }

    @Test
    fun `configuredModels returns only providers whose api keys or proxy are configured`() {
        val configured = ModelCatalog.configuredModels(
            preferences = com.example.domain.model.UserPreferences(),
            keyStatus = com.example.domain.model.ProviderKeyStatus(openAiConfigured = true)
        )
        assertTrue(configured.isNotEmpty())
        assertTrue(configured.all { it.provider == AiProviderType.OPENAI })
    }

    @Test
    fun `configuredModels automatically includes Gemini models when gemini key is configured`() {
        val configured = ModelCatalog.configuredModels(
            preferences = com.example.domain.model.UserPreferences(),
            keyStatus = com.example.domain.model.ProviderKeyStatus(geminiConfigured = true)
        )
        assertTrue(configured.any { it.provider == AiProviderType.GEMINI_BUILTIN && it.id == "gemini-2.5-flash" })
        assertTrue(configured.all { it.provider == AiProviderType.GEMINI_BUILTIN })

        val discovered = ModelCatalog.configuredModels(
            preferences = com.example.domain.model.UserPreferences(
                geminiDiscoveredModels = "gemini-2.5-flash, gemini-3-pro-preview"
            ),
            keyStatus = com.example.domain.model.ProviderKeyStatus(geminiConfigured = true)
        )
        assertEquals(listOf("gemini-2.5-flash", "gemini-3-pro-preview"), discovered.map { it.id })
    }
}
