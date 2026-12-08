package com.example.util

import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BufferedStreamResult(
    val fullText: String,
    val usage: TokenUsage?,
    val isPlaceholderNotice: Boolean,
    val errorMessage: String?
)

class StreamCancelledWithPartialException(
    val partialText: String,
    val usage: TokenUsage?,
    val isPlaceholderNotice: Boolean,
    cause: Throwable
) : CancellationException("Stream cancelled by user") {
    init {
        initCause(cause)
    }
}

/**
 * Collects high-frequency [StreamEvent] chunks off the Main Thread into a sequential buffer
 * and reveals progressively at ~55 FPS ([DEFAULT_FLUSH_INTERVAL_MS]) in smooth word-aligned
 * small batches, guaranteeing exact chunk order, zero lost/duplicated characters, and immediate
 * full flush on completion or stop.
 */
object BufferedStreamRunner {
    const val DEFAULT_FLUSH_INTERVAL_MS = 18L // ~55 FPS (within 30-60 FPS target)

    suspend fun collectBuffered(
        stream: Flow<StreamEvent>,
        flushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS,
        workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
        onUiUpdate: (text: String, usage: TokenUsage?) -> Unit
    ): BufferedStreamResult {
        val lock = Any()
        val receivedBuffer = StringBuilder(1024)
        var revealedLength = 0
        var latestUsage: TokenUsage? = null
        var usageDirty = false
        var placeholderNotice = false
        var errorMessage: String? = null
        var hasRevealedFirstChunk = false

        fun nextVisibleSnapshot(): Pair<String, TokenUsage?>? = synchronized(lock) {
            val total = receivedBuffer.length
            if (revealedLength >= total && !usageDirty) return@synchronized null

            if (revealedLength < total) {
                revealedLength = computeNextRevealEnd(receivedBuffer, revealedLength)
            }
            usageDirty = false
            receivedBuffer.substring(0, revealedLength) to latestUsage
        }

        return try {
            coroutineScope {
                val tickerJob = launch(workerDispatcher) {
                    while (isActive) {
                        delay(flushIntervalMs)
                        val snap = nextVisibleSnapshot()
                        if (snap != null) {
                            onUiUpdate(snap.first, snap.second)
                        }
                    }
                }

                try {
                    stream.flowOn(workerDispatcher).collect { event ->
                        var immediateFirstSnap: Pair<String, TokenUsage?>? = null
                        synchronized(lock) {
                            when (event) {
                                is StreamEvent.Delta -> {
                                    receivedBuffer.append(event.text)
                                    if (!hasRevealedFirstChunk && receivedBuffer.isNotEmpty()) {
                                        hasRevealedFirstChunk = true
                                        revealedLength = computeNextRevealEnd(receivedBuffer, 0)
                                        usageDirty = false
                                        immediateFirstSnap =
                                            receivedBuffer.substring(0, revealedLength) to latestUsage
                                    }
                                }
                                is StreamEvent.Usage -> {
                                    latestUsage = event.usage
                                    usageDirty = true
                                }
                                is StreamEvent.Completed -> {
                                    placeholderNotice = event.isPlaceholderNotice
                                    latestUsage = event.usage
                                    if (receivedBuffer.isEmpty() && event.fullText.isNotEmpty()) {
                                        receivedBuffer.append(event.fullText)
                                    }
                                    usageDirty = true
                                }
                                is StreamEvent.Error -> {
                                    errorMessage = event.message
                                }
                            }
                        }
                        immediateFirstSnap?.let { snap ->
                            onUiUpdate(snap.first, snap.second)
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        tickerJob.cancelAndJoin()
                    }
                }
            }

            // Flush any remaining received characters immediately on completion
            val finalSnapshot = synchronized(lock) {
                val full = receivedBuffer.toString()
                revealedLength = full.length
                usageDirty = false
                full to latestUsage
            }
            if (finalSnapshot.first.isNotEmpty() || finalSnapshot.second != null) {
                onUiUpdate(finalSnapshot.first, finalSnapshot.second)
            }

            BufferedStreamResult(
                fullText = finalSnapshot.first,
                usage = finalSnapshot.second,
                isPlaceholderNotice = placeholderNotice,
                errorMessage = errorMessage
            )
        } catch (e: CancellationException) {
            val partial = synchronized(lock) {
                receivedBuffer.toString() to latestUsage
            }
            throw StreamCancelledWithPartialException(
                partialText = partial.first,
                usage = partial.second,
                isPlaceholderNotice = placeholderNotice,
                cause = e
            )
        }
    }

    internal fun computeNextRevealEnd(buffer: CharSequence, currentEnd: Int): Int {
        val total = buffer.length
        if (currentEnd >= total) return total
        val backlog = total - currentEnd
        if (backlog <= 6) return total

        val targetStep = if (backlog <= 48) {
            (backlog / 2).coerceAtLeast(5)
        } else {
            (backlog / 3).coerceIn(16, 96)
        }
        val candidate = (currentEnd + targetStep).coerceAtMost(total)
        if (candidate >= total) return total

        // Snap cleanly to a nearby whitespace boundary for natural word-by-word pacing
        val searchStart = (candidate - 3).coerceAtLeast(currentEnd + 1)
        val searchEnd = (candidate + 6).coerceAtMost(total - 1)
        for (idx in candidate..searchEnd) {
            if (buffer[idx].isWhitespace()) return (idx + 1).coerceAtMost(total)
        }
        for (idx in (candidate - 1) downTo searchStart) {
            if (buffer[idx].isWhitespace()) return (idx + 1).coerceAtMost(total)
        }
        return candidate
    }
}
