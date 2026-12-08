package com.example.data.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

data class VideoEncodeResult(
    val success: Boolean,
    val outputMp4: File,
    val encoderUsed: String,
    val logs: List<String>,
    val errorMessage: String? = null
)

@Singleton
class FfmpegVideoEncoder @Inject constructor() {

    @Volatile
    private var activeSessionId: Long? = null

    fun isFfmpegNativeAvailable(): Boolean = runCatching {
        FFmpegKitConfig.getVersion()
        true
    }.getOrDefault(false)

    fun cancelActiveEncode() {
        activeSessionId?.let { id ->
            runCatching { FFmpegKit.cancel(id) }
        }
        activeSessionId = null
    }

    suspend fun encodeFramesAndAudioToMp4(
        framesDir: File,
        fps: Int,
        width: Int,
        height: Int,
        audioWavFile: File?,
        outputMp4: File,
        onLog: (String) -> Unit
    ): VideoEncodeResult = withContext(Dispatchers.IO) {
        val collectedLogs = mutableListOf<String>()
        fun log(msg: String) {
            collectedLogs.add(msg)
            onLog(msg)
        }

        outputMp4.parentFile?.mkdirs()
        if (outputMp4.exists()) outputMp4.delete()

        val framePattern = File(framesDir, "frame_%05d.png").absolutePath

        // 1. Primary path: Embedded FFmpeg Android Native Binary (LGPL 16KB)
        val ffmpegAttempt = runCatching {
            val args = buildList {
                add("-y")
                add("-framerate"); add(fps.coerceIn(5, 60).toString())
                add("-i"); add(framePattern)
                if (audioWavFile != null && audioWavFile.exists() && audioWavFile.length() > 44L) {
                    add("-i"); add(audioWavFile.absolutePath)
                }
                add("-c:v"); add("mpeg4")
                add("-q:v"); add("4")
                add("-pix_fmt"); add("yuv420p")
                if (audioWavFile != null && audioWavFile.exists() && audioWavFile.length() > 44L) {
                    add("-c:a"); add("aac")
                    add("-b:a"); add("128k")
                    add("-shortest")
                }
                add("-movflags"); add("+faststart")
                add(outputMp4.absolutePath)
            }.toTypedArray()

            log("[FFmpeg] Executing: ffmpeg ${args.joinToString(" ")}")

            FFmpegKitConfig.enableLogCallback { ffmpegLog ->
                val line = ffmpegLog.message?.trim()
                if (!line.isNullOrEmpty() && (line.contains("frame=") || line.contains("error", true) || line.contains("Output"))) {
                    log("[FFmpeg] $line")
                }
            }

            val session = FFmpegKit.executeWithArguments(args)
            activeSessionId = session.sessionId
            val rc = session.returnCode
            activeSessionId = null

            when {
                ReturnCode.isSuccess(rc) && outputMp4.exists() && outputMp4.length() > 0L -> {
                    log("[FFmpeg] Encoding succeeded (${outputMp4.length() / 1024} KB)")
                    VideoEncodeResult(
                        success = true,
                        outputMp4 = outputMp4,
                        encoderUsed = "FFmpegKit LTS 6.1 (mpeg4/aac)",
                        logs = collectedLogs
                    )
                }
                ReturnCode.isCancel(rc) -> {
                    VideoEncodeResult(
                        success = false,
                        outputMp4 = outputMp4,
                        encoderUsed = "FFmpegKit LTS 6.1",
                        logs = collectedLogs,
                        errorMessage = "Encoding cancelled by user."
                    )
                }
                else -> {
                    val failTrace = session.failStackTrace ?: session.output?.takeLast(300) ?: "Unknown FFmpeg error"
                    log("[FFmpeg] Non-zero exit ($rc): $failTrace")
                    null
                }
            }
        }

        val ffmpegRes = ffmpegAttempt.getOrNull()
        if (ffmpegRes != null) return@withContext ffmpegRes

        ffmpegAttempt.exceptionOrNull()?.let { err ->
            log("[FFmpeg] Native FFmpeg unavailable (${err.javaClass.simpleName}: ${err.message}); falling back to Android MediaCodec H.264")
        }

        // 2. Fallback path: Hardware/Platform Android MediaCodec H.264 + MediaMuxer
        if (!currentCoroutineContext().isActive) {
            return@withContext VideoEncodeResult(
                success = false,
                outputMp4 = outputMp4,
                encoderUsed = "Cancelled",
                logs = collectedLogs,
                errorMessage = "Encoding cancelled before MediaCodec start."
            )
        }

        encodeWithAndroidMediaCodec(
            framesDir = framesDir,
            fps = fps,
            width = width,
            height = height,
            outputMp4 = outputMp4,
            collectedLogs = collectedLogs,
            onLog = ::log
        )
    }

    private suspend fun encodeWithAndroidMediaCodec(
        framesDir: File,
        fps: Int,
        width: Int,
        height: Int,
        outputMp4: File,
        collectedLogs: MutableList<String>,
        onLog: (String) -> Unit
    ): VideoEncodeResult {
        val frameFiles = framesDir.listFiles { f -> f.name.endsWith(".png") }
            ?.sortedBy { it.name }
            .orEmpty()

        if (frameFiles.isEmpty()) {
            return VideoEncodeResult(
                success = false,
                outputMp4 = outputMp4,
                encoderUsed = "MediaCodec H.264",
                logs = collectedLogs,
                errorMessage = "No rendered frames found to encode."
            )
        }

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        return try {
            val safeW = if (width % 2 == 0) width else width - 1
            val safeH = if (height % 2 == 0) height else height - 1
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, safeW, safeH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, (safeW * safeH * 4).coerceIn(800_000, 6_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()
            val frameDurationUs = 1_000_000L / fps.coerceAtLeast(1)

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) codec.signalEndOfInputStream()
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val encodedData: ByteBuffer = codec.getOutputBuffer(outIdx) ?: continue
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size > 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            for ((idx, frameFile) in frameFiles.withIndex()) {
                if (!currentCoroutineContext().isActive) {
                    return VideoEncodeResult(
                        success = false,
                        outputMp4 = outputMp4,
                        encoderUsed = "MediaCodec H.264",
                        logs = collectedLogs,
                        errorMessage = "Encoding cancelled by user."
                    )
                }
                val bmp = BitmapFactory.decodeFile(frameFile.absolutePath)
                if (bmp != null) {
                    val canvas: Canvas = surface.lockCanvas(null)
                    try {
                        val scaled = if (bmp.width != safeW || bmp.height != safeH) {
                            Bitmap.createScaledBitmap(bmp, safeW, safeH, true)
                        } else bmp
                        canvas.drawBitmap(scaled, 0f, 0f, null)
                        if (scaled !== bmp) scaled.recycle()
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                    bmp.recycle()
                }
                drainEncoder(endOfStream = false)
                if (idx % fps == 0) {
                    onLog("[MediaCodec] Encoded frame ${idx + 1}/${frameFiles.size}")
                }
            }
            drainEncoder(endOfStream = true)
            onLog("[MediaCodec] H.264 MP4 muxed (${outputMp4.length() / 1024} KB)")

            VideoEncodeResult(
                success = outputMp4.exists() && outputMp4.length() > 0L,
                outputMp4 = outputMp4,
                encoderUsed = "Android Hardware MediaCodec H.264 + MediaMuxer",
                logs = collectedLogs
            )
        } catch (t: Throwable) {
            onLog("[MediaCodec] Failed: ${t.javaClass.simpleName}: ${t.message}")
            VideoEncodeResult(
                success = false,
                outputMp4 = outputMp4,
                encoderUsed = "MediaCodec H.264",
                logs = collectedLogs,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }
}
