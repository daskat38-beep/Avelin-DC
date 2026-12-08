package com.example.data.runtime

import android.media.MediaMetadataRetriever
import com.example.domain.model.Mp4VerificationResult
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Verifies generated MP4 containers at both binary ISO BMFF atom level (`ftyp`, `moov`, `mdat`)
 * and via Android [MediaMetadataRetriever] when running on device.
 */
@Singleton
class Mp4Verifier @Inject constructor() {

    fun verify(mp4File: File): Mp4VerificationResult {
        if (!mp4File.exists() || mp4File.length() < 128L) {
            return Mp4VerificationResult(
                valid = false,
                filePath = mp4File.absolutePath,
                sizeBytes = mp4File.length(),
                hasFtypBox = false,
                hasMoovBox = false,
                hasMdatBox = false,
                durationMs = 0L,
                width = 0,
                height = 0,
                hasVideoTrack = false,
                hasAudioTrack = false,
                summary = "MP4 missing or empty (${mp4File.length()} bytes)"
            )
        }

        val (hasFtyp, hasMoov, hasMdat) = inspectIsoBmffBoxes(mp4File)

        var durationMs = 0L
        var width = 0
        var height = 0
        var hasVideo = false
        var hasAudio = false

        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(mp4File.absolutePath)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                    .equals("yes", ignoreCase = true) || (width > 0 && height > 0)
                hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                    .equals("yes", ignoreCase = true)
            } finally {
                retriever.release()
            }
        }

        val valid = hasFtyp && hasMoov && hasMdat && mp4File.length() > 1024L
        val summary = buildString {
            append(if (valid) "Verified MP4" else "Invalid MP4")
            append(" (${mp4File.length() / 1024} KB)")
            if (width > 0 && height > 0) append(" • ${width}x${height}")
            if (durationMs > 0) append(" • ${durationMs / 1000.0}s")
            if (hasAudio) append(" • Audio OK")
        }

        return Mp4VerificationResult(
            valid = valid,
            filePath = mp4File.absolutePath,
            sizeBytes = mp4File.length(),
            hasFtypBox = hasFtyp,
            hasMoovBox = hasMoov,
            hasMdatBox = hasMdat,
            durationMs = durationMs,
            width = width,
            height = height,
            hasVideoTrack = hasVideo,
            hasAudioTrack = hasAudio,
            summary = summary
        )
    }

    private fun inspectIsoBmffBoxes(file: File): Triple<Boolean, Boolean, Boolean> {
        var hasFtyp = false
        var hasMoov = false
        var hasMdat = false

        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                var pos = 0L
                val header = ByteArray(8)
                var guard = 0
                while (pos + 8L <= fileLen && guard++ < 128) {
                    raf.seek(pos)
                    val read = raf.read(header)
                    if (read < 8) break
                    val boxSize = ((header[0].toLong() and 0xFF) shl 24) or
                        ((header[1].toLong() and 0xFF) shl 16) or
                        ((header[2].toLong() and 0xFF) shl 8) or
                        (header[3].toLong() and 0xFF)
                    val boxType = String(header, 4, 4, Charsets.US_ASCII)
                    when (boxType) {
                        "ftyp" -> hasFtyp = true
                        "moov" -> hasMoov = true
                        "mdat" -> hasMdat = true
                    }
                    if (boxSize < 8L) break
                    pos += boxSize
                }
            }
        }
        return Triple(hasFtyp, hasMoov, hasMdat)
    }
}
