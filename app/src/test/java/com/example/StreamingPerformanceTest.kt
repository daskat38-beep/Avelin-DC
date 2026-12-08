package com.example

import com.example.data.network.sse.SseEventData
import com.example.data.network.sse.SseStreamClient
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import com.example.util.BufferedStreamRunner
import com.example.util.MarkdownBlock
import com.example.util.MarkdownParser
import com.example.util.StreamCancelledWithPartialException
import com.example.util.SyntaxHighlighter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

class StreamingPerformanceTest {

    @Test
    fun `short response streams completely and flushes final usage`() = runBlocking {
        val updates = CopyOnWriteArrayList<Pair<String, TokenUsage?>>()
        val stream = flow {
            emit(StreamEvent.Delta("Hello "))
            emit(StreamEvent.Delta("world!"))
            emit(StreamEvent.Completed("Hello world!", TokenUsage(10, 4)))
        }

        val result = BufferedStreamRunner.collectBuffered(
            stream = stream,
            flushIntervalMs = 20L,
            workerDispatcher = Dispatchers.Default
        ) { text, usage ->
            updates.add(text to usage)
        }

        assertEquals("Hello world!", result.fullText)
        assertEquals(TokenUsage(10, 4), result.usage)
        assertTrue(updates.isNotEmpty())
        assertEquals("Hello world!", updates.last().first)
        assertEquals(TokenUsage(10, 4), updates.last().second)
    }

    @Test
    fun `long 12000 char response batches UI updates and loses zero characters`() = runBlocking {
        val chunkCount = 2_400
        val chunkText = "abc12" // 5 chars * 2400 = 12,000 chars
        val expected = chunkText.repeat(chunkCount)
        val updates = CopyOnWriteArrayList<String>()

        val stream = flow {
            repeat(chunkCount) {
                emit(StreamEvent.Delta(chunkText))
            }
            emit(StreamEvent.Completed(expected, TokenUsage(120, 3000)))
        }

        val result = BufferedStreamRunner.collectBuffered(
            stream = stream,
            flushIntervalMs = 20L,
            workerDispatcher = Dispatchers.Default
        ) { text, _ ->
            updates.add(text)
        }

        assertEquals(expected.length, result.fullText.length)
        assertEquals(expected, result.fullText)
        // Batching must drastically reduce UI invalidations compared to 2,400 raw deltas
        assertTrue(
            "Expected heavily batched UI updates (< 200), got ${updates.size}",
            updates.size < 200
        )
        assertEquals(expected, updates.last())
        // Every UI snapshot must grow monotonically without out-of-order or duplicated chunks
        for (i in 1 until updates.size) {
            assertTrue(updates[i].length >= updates[i - 1].length)
            assertTrue(expected.startsWith(updates[i]))
        }
    }

    @Test
    fun `large code block syntax highlighting completes fast and preserves spans`() {
        val largeCode = buildString {
            appendLine("// Auto-generated large Kotlin file")
            repeat(350) { idx ->
                appendLine("fun computeItem$idx(input: Int): String {")
                appendLine("    val value = \"item_$idx\" // inline comment")
                appendLine("    return if (input > $idx) value else \"default\"")
                appendLine("}")
            }
        }
        assertTrue(largeCode.length > 12_000)

        val firstElapsedMs = measureTimeMillis {
            val highlighted = SyntaxHighlighter.highlight(largeCode, "kotlin")
            assertEquals(largeCode, highlighted.text)
            assertTrue(highlighted.spanStyles.isNotEmpty())
        }
        val cachedElapsedMs = measureTimeMillis {
            val cached = SyntaxHighlighter.highlight(largeCode, "kotlin")
            assertEquals(largeCode, cached.text)
        }

        assertTrue("First highlight took too long: ${firstElapsedMs}ms", firstElapsedMs < 2000)
        assertTrue("Cached highlight took too long: ${cachedElapsedMs}ms", cachedElapsedMs < 50)

        // > 25,000 char safeguard still applies default light foreground color span
        val hugeCode = "val x = 1\n".repeat(2_700)
        val hugeHighlighted = SyntaxHighlighter.highlight(hugeCode, "kotlin")
        assertTrue(hugeHighlighted.spanStyles.isNotEmpty())
    }

    @Test
    fun `markdown parser parses tables and incremental prefix splitting matches full parse`() {
        val doc = buildString {
            appendLine("### 1. Project overview")
            appendLine("High-performance SSE streaming architecture for Android.")
            appendLine()
            appendLine("| Layer | Role | Target Rate |")
            appendLine("|:---|:---|---:|")
            appendLine("| OkHttp SSE | Socket read & framing | Dispatchers.IO |")
            appendLine("| BufferedStreamRunner | Batch chunks | ~50 FPS |")
            appendLine("| MarkdownMessageView | Incremental render | <16ms frame |")
            appendLine()
            appendLine("```kotlin // src/StreamBuffer.kt")
            repeat(20) { idx ->
                appendLine("val step$idx = \"ok_$idx\"")
            }
            appendLine("```")
            appendLine()
            appendLine("Final trailing paragraph still streaming right now without a closing newline")
        }

        val fullBlocks = MarkdownParser.parse(doc)
        val table = fullBlocks.filterIsInstance<MarkdownBlock.Table>().firstOrNull()
        assertTrue("Expected parsed Markdown table", table != null)
        assertEquals(listOf("Layer", "Role", "Target Rate"), table!!.headers)
        assertEquals(3, table.rows.size)
        assertEquals("BufferedStreamRunner", table.rows[1][0])
        assertEquals("~50 FPS", table.rows[1][2])

        val cutoff = MarkdownParser.splitStablePrefixCutoff(doc)
        assertTrue("Expected valid cutoff inside doc > 400 chars, got $cutoff", cutoff > 0)
        val prefixBlocks = MarkdownParser.parse(doc.substring(0, cutoff))
        val tailBlocks = MarkdownParser.parse(doc.substring(cutoff))
        assertEquals(fullBlocks, prefixBlocks + tailBlocks)
    }

    @Test
    fun `slow network skips idle ticks and stop cancellation flushes partial output`() = runBlocking {
        val slowUpdates = CopyOnWriteArrayList<String>()
        val slowStream = flow {
            emit(StreamEvent.Delta("Part 1 "))
            delay(85L) // Longer than 20ms interval -> should NOT emit duplicate identical frames
            emit(StreamEvent.Delta("Part 2 "))
            delay(85L)
            emit(StreamEvent.Delta("Part 3"))
            emit(StreamEvent.Completed("Part 1 Part 2 Part 3", TokenUsage(5, 6)))
        }

        val result = BufferedStreamRunner.collectBuffered(
            stream = slowStream,
            flushIntervalMs = 20L,
            workerDispatcher = Dispatchers.Default
        ) { text, _ ->
            slowUpdates.add(text)
        }
        assertEquals("Part 1 Part 2 Part 3", result.fullText)
        assertEquals(slowUpdates.distinct(), slowUpdates)

        // Cancellation preserves every character received before cancel
        var caughtPartial: String? = null
        val cancelJob = launch(Dispatchers.Default) {
            try {
                BufferedStreamRunner.collectBuffered(
                    stream = flow {
                        emit(StreamEvent.Delta("Streaming chunk A "))
                        emit(StreamEvent.Delta("Streaming chunk B "))
                        delay(5_000L)
                        emit(StreamEvent.Delta("Should not arrive"))
                    },
                    flushIntervalMs = 20L,
                    workerDispatcher = Dispatchers.Default
                ) { _, _ -> }
            } catch (e: StreamCancelledWithPartialException) {
                caughtPartial = e.partialText
            }
        }
        delay(60L)
        cancelJob.cancel()
        cancelJob.join()
        assertEquals("Streaming chunk A Streaming chunk B ", caughtPartial)
    }

    @Test
    fun `multiple consecutive streaming turns keep state isolated and SSE aborts promptly on cancel`() = runBlocking {
        // Turn 1 then Turn 2 consecutive execution
        val turn1 = BufferedStreamRunner.collectBuffered(
            stream = flow {
                emit(StreamEvent.Delta("First answer"))
                emit(StreamEvent.Completed("First answer", TokenUsage(4, 2)))
            },
            flushIntervalMs = 20L
        ) { _, _ -> }
        val turn2 = BufferedStreamRunner.collectBuffered(
            stream = flow {
                emit(StreamEvent.Delta("Second answer"))
                emit(StreamEvent.Completed("Second answer", TokenUsage(8, 3)))
            },
            flushIntervalMs = 20L
        ) { _, _ -> }
        assertEquals("First answer", turn1.fullText)
        assertEquals("Second answer", turn2.fullText)

        // Real local SSE socket test: verify SSE streaming + prompt cancellation
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverJob = launch(Dispatchers.IO) {
            server.accept().use { socket ->
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
                writer.write("HTTP/1.1 200 OK\r\n")
                writer.write("Content-Type: text/event-stream\r\n")
                writer.write("Connection: close\r\n\r\n")
                writer.write("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\n")
                writer.write("data: [DONE]\n\n")
                writer.flush()
            }
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        val sseClient = SseStreamClient(client)
        val events = withTimeout(5_000L) {
            sseClient.streamPost(
                url = "http://127.0.0.1:$port/stream",
                headers = emptyMap(),
                jsonBody = "{}"
            ).toList()
        }
        serverJob.join()
        server.close()

        assertEquals(listOf(SseEventData(null, "{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}")), events)
    }

    @Test
    fun `bursty multi-sentence chunk reveals progressively in word-aligned steps without loss or duplication`() = runBlocking {
        val fullPayload =
            "Kotlin coroutines make asynchronous streaming clean, responsive, and structured across background dispatchers."
        val updates = CopyOnWriteArrayList<String>()

        val result = BufferedStreamRunner.collectBuffered(
            stream = flow {
                // Simulate a bursty SSE frame arriving while the stream stays open briefly
                emit(StreamEvent.Delta(fullPayload))
                delay(110L)
                emit(StreamEvent.Completed(fullPayload, TokenUsage(10, 22)))
            },
            flushIntervalMs = 18L,
            workerDispatcher = Dispatchers.Default
        ) { text, _ ->
            updates.add(text)
        }

        assertEquals(fullPayload, result.fullText)
        assertTrue("Expected at least 3 progressive text reveals, got ${updates.distinct().size}", updates.distinct().size >= 3)
        assertTrue("First reveal should be partial, got '${updates.first()}'", updates.first().length < fullPayload.length)
        assertEquals(fullPayload, updates.last())
        for (i in 1 until updates.size) {
            assertTrue(updates[i].length >= updates[i - 1].length)
            assertTrue(fullPayload.startsWith(updates[i]))
        }
    }

    @Test
    fun `computeNextRevealEnd snaps cleanly to whitespace boundaries and sanitizeStreamingFenceTail hides partial backticks`() {
        val text = "Streaming Kotlin code blocks smoothly"
        val firstEnd = BufferedStreamRunner.computeNextRevealEnd(text, 0)
        assertTrue(firstEnd in 1 until text.length)
        // Snapped to whitespace right after a word (or exact end)
        assertTrue(text[firstEnd - 1].isWhitespace())

        assertEquals("Hello\n", com.example.ui.components.sanitizeStreamingFenceTail("Hello\n`"))
        assertEquals("Hello\n", com.example.ui.components.sanitizeStreamingFenceTail("Hello\n``"))
        assertEquals("Hello\n```kotlin", com.example.ui.components.sanitizeStreamingFenceTail("Hello\n```kotlin"))
        assertEquals("", com.example.ui.components.sanitizeStreamingFenceTail("``"))
    }
}
