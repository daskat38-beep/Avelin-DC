package com.example.data.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.domain.model.DeviceResourceSnapshot
import com.example.domain.model.RenderPreset
import com.example.domain.model.RuntimeCapabilityStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ResourceMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun captureSnapshot(): DeviceResourceSnapshot {
        val storageDir: File = context.filesDir
        val statFs = StatFs(storageDir.absolutePath)
        val availMb = (statFs.availableBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val totalMb = (statFs.totalBytes / (1024L * 1024L)).coerceAtLeast(1L)

        val rt = Runtime.getRuntime()
        val usedHeapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(0L)
        val maxHeapMb = (rt.maxMemory() / (1024L * 1024L)).coerceAtLeast(1L)

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)
        val deviceAvailRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)

        return DeviceResourceSnapshot(
            availableStorageMb = availMb,
            totalStorageMb = totalMb,
            usedRamMb = usedHeapMb,
            maxHeapMb = maxHeapMb,
            deviceAvailableRamMb = deviceAvailRamMb,
            cpuCores = rt.availableProcessors().coerceAtLeast(1),
            supportedAbis = Build.SUPPORTED_ABIS.toList().ifEmpty { listOf("arm64-v8a") },
            isLowMemory = memInfo.lowMemory || availMb < 120L
        )
    }

    fun recommendSafePreset(requested: RenderPreset): RenderPreset {
        val snapshot = captureSnapshot()
        return when {
            snapshot.availableStorageMb < 120L || snapshot.isLowMemory -> RenderPreset.PREVIEW_360P
            snapshot.maxHeapMb < 192L && requested == RenderPreset.FULL_HD_1080P -> RenderPreset.STANDARD_720P
            else -> requested
        }
    }

    fun inspectRuntimeCapabilities(
        isQuickJsAvailable: Boolean,
        isFfmpegNativeAvailable: Boolean
    ): List<RuntimeCapabilityStatus> {
        val abis = Build.SUPPORTED_ABIS.toList().ifEmpty { listOf("arm64-v8a") }
        return listOf(
            RuntimeCapabilityStatus(
                id = "nodejs_quickjs",
                name = "Node/JS Sandbox Runtime",
                backend = "QuickJS ES2023 (quickjs-kt-android) + Sandboxed Node Polyfills",
                available = isQuickJsAvailable,
                supportedAbis = abis,
                licenseNote = "MIT",
                details = "Executes approved JS animation/workspace scripts with confined workspace fs, path, console, and scene helpers."
            ),
            RuntimeCapabilityStatus(
                id = "ffmpeg_native",
                name = "FFmpeg Native Media Engine",
                backend = "FFmpegKit 6.1 LTS (16KB page aligned)",
                available = isFfmpegNativeAvailable,
                supportedAbis = abis,
                licenseNote = "LGPL 3.0",
                details = "Locally muxes PNG/JPEG sequences and synthesized WAV audio into MP4 with MediaCodec H.264 fallback."
            ),
            RuntimeCapabilityStatus(
                id = "html5_canvas",
                name = "HTML5 Canvas & WebView Engine",
                backend = "Android System WebView + Canvas 2D",
                available = true,
                supportedAbis = abis,
                licenseNote = "Android Platform",
                details = "Renders interactive HTML5 Canvas 2D scenes and captures deterministic offscreen bitmaps."
            ),
            RuntimeCapabilityStatus(
                id = "svg_engine",
                name = "Vector SVG Rendering Engine",
                backend = "AndroidSVG 1.4 + Skia Canvas",
                available = true,
                supportedAbis = abis,
                licenseNote = "Apache 2.0",
                details = "Parses inline and asset SVG paths/transforms directly onto high-DPI video frames."
            ),
            RuntimeCapabilityStatus(
                id = "python_optional",
                name = "Optional Python Runtime",
                backend = "Not bundled in base APK",
                available = false,
                supportedAbis = abis,
                licenseNote = "Optional",
                details = "Omitted from base APK to respect APK size limits; use QuickJS or Kotlin execution tools."
            )
        )
    }
}
