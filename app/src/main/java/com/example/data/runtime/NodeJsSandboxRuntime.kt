package com.example.data.runtime

import android.content.Context
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.quickJs
import com.example.domain.model.SandboxExecutionResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sandboxed embedded JavaScript + Node.js-compatible runtime powered by QuickJS Android.
 *
 * Security boundaries:
 * - No unrestricted shell (`child_process`, `exec`, `spawn`) is ever exposed.
 * - Workspace filesystem helpers (`fs`) enforce canonical path confinement inside `sandboxRoot`.
 * - Script execution is bounded by a strict timeout and isolated per job.
 */
@Singleton
class NodeJsSandboxRuntime @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val SCRIPT_TIMEOUT_MS = 12_000L
        private val FORBIDDEN_PATTERNS = listOf(
            Regex("\\bchild_process\\b"),
            Regex("\\bexecSync\\s*\\("),
            Regex("\\bspawnSync\\s*\\("),
            Regex("\\bRuntime\\.getRuntime\\b"),
            Regex("\\bProcessBuilder\\b"),
            Regex("\\bdlopen\\b")
        )
    }

    fun isNativeRuntimeAvailable(): Boolean = runCatching {
        System.loadLibrary("quickjs")
        true
    }.getOrDefault(false)

    suspend fun executeApprovedScript(
        script: String,
        workspaceDir: File,
        inputJson: String = "{}",
        timeoutMs: Long = SCRIPT_TIMEOUT_MS
    ): SandboxExecutionResult = withContext(Dispatchers.Default) {
        val startTime = System.currentTimeMillis()
        val logs = mutableListOf<String>()

        // Static guard rejecting attempts to invoke native process execution APIs
        val violation = FORBIDDEN_PATTERNS.firstOrNull { it.containsMatchIn(script) }
        if (violation != null) {
            return@withContext SandboxExecutionResult(
                success = false,
                engineUsed = "SecurityPolicyGuard",
                returnValue = "",
                stdoutLogs = listOf("[SECURITY] Blocked forbidden API pattern: ${violation.pattern}"),
                durationMs = System.currentTimeMillis() - startTime,
                errorMessage = "Unrestricted shell/process execution is prohibited in Avelin Code sandbox."
            )
        }

        workspaceDir.mkdirs()
        val canonicalRoot = workspaceDir.canonicalFile

        fun resolveConfinedFile(relPath: String): File {
            val cleaned = relPath.trim().removePrefix("/")
            val target = File(canonicalRoot, cleaned).canonicalFile
            val rootPath = canonicalRoot.path
            val targetPath = target.path
            if (targetPath != rootPath && !targetPath.startsWith(rootPath + File.separator)) {
                throw SecurityException("Path traversal blocked outside workspace: $relPath")
            }
            return target
        }

        return@withContext try {
            val resultStr = withTimeout(timeoutMs) {
                quickJs(Dispatchers.Default) {
                    define("console") {
                        function("log") { args ->
                            logs.add("[LOG] " + args.joinToString(" ") { it?.toString() ?: "undefined" })
                        }
                        function("warn") { args ->
                            logs.add("[WARN] " + args.joinToString(" ") { it?.toString() ?: "undefined" })
                        }
                        function("error") { args ->
                            logs.add("[ERR] " + args.joinToString(" ") { it?.toString() ?: "undefined" })
                        }
                    }
                    define("__hostFs") {
                        function<String>("readFile") { args ->
                            val relPath = args.firstOrNull()?.toString().orEmpty()
                            val file = resolveConfinedFile(relPath)
                            if (!file.exists()) throw IllegalArgumentException("File not found: $relPath")
                            file.readText(Charsets.UTF_8)
                        }
                        function<Unit>("writeFile") { args ->
                            val relPath = args.getOrNull(0)?.toString().orEmpty()
                            val content = args.getOrNull(1)?.toString().orEmpty()
                            if (content.length > 2_000_000) {
                                throw IllegalArgumentException("Workspace write exceeds 2MB limit")
                            }
                            val file = resolveConfinedFile(relPath)
                            file.parentFile?.mkdirs()
                            file.writeText(content, Charsets.UTF_8)
                        }
                        function<Boolean>("exists") { args ->
                            val relPath = args.firstOrNull()?.toString().orEmpty()
                            resolveConfinedFile(relPath).exists()
                        }
                        function<String>("listFiles") { _ ->
                            canonicalRoot.listFiles()
                                ?.joinToString("\n") { it.name }
                                .orEmpty()
                        }
                    }

                    val bootstrap = """
                        const process = {
                          platform: 'android',
                          arch: '${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"}',
                          version: 'v20-quickjs-compat',
                          cwd: () => '/workspace',
                          env: { NODE_ENV: 'production', AVELIN_SANDBOX: '1' }
                        };
                        const path = {
                          sep: '/',
                          join: (...parts) => parts.filter(Boolean).join('/').replace(/\/+/g, '/'),
                          basename: (p) => String(p).split('/').filter(Boolean).pop() || '',
                          dirname: (p) => {
                            const s = String(p).split('/');
                            s.pop();
                            return s.join('/') || '.';
                          }
                        };
                        const fs = {
                          readFileSync: (p) => __hostFs.readFile(String(p)),
                          writeFileSync: (p, data) => __hostFs.writeFile(String(p), String(data)),
                          existsSync: (p) => __hostFs.exists(String(p)),
                          readdirSync: () => __hostFs.listFiles().split('\n').filter(Boolean)
                        };
                        const Buffer = {
                          from: (str) => ({ toString: () => String(str), length: String(str).length }),
                          byteLength: (str) => String(str).length
                        };
                        function require(mod) {
                          if (mod === 'fs') return fs;
                          if (mod === 'path') return path;
                          throw new Error('Module "' + mod + '" is not enabled in the Android sandbox');
                        }
                        const __INPUT__ = ${inputJson.trim().ifBlank { "{}" }};
                    """.trimIndent()

                    val combined = """
                        $bootstrap
                        const __result__ = (() => {
                        $script
                        })();
                        typeof __result__ === 'string' ? __result__ : JSON.stringify(__result__ ?? { status: 'ok' });
                    """.trimIndent()

                    evaluate<String>(combined)
                }
            }

            SandboxExecutionResult(
                success = true,
                engineUsed = "QuickJS-Android (Node-Compat Sandbox)",
                returnValue = resultStr,
                stdoutLogs = logs,
                durationMs = System.currentTimeMillis() - startTime
            )
        } catch (e: UnsatisfiedLinkError) {
            SandboxExecutionResult(
                success = false,
                engineUsed = "QuickJS-Android (JNI unavailable on host)",
                returnValue = "",
                stdoutLogs = logs + "[RUNTIME] Native libquickjs.so is built for Android ABIs (not host JVM): ${e.message}",
                durationMs = System.currentTimeMillis() - startTime,
                errorMessage = "QuickJS native binary unavailable on this host CPU: ${e.message}"
            )
        } catch (t: Throwable) {
            SandboxExecutionResult(
                success = false,
                engineUsed = "QuickJS-Android (Node-Compat Sandbox)",
                returnValue = "",
                stdoutLogs = logs + "[ERROR] ${t.message}",
                durationMs = System.currentTimeMillis() - startTime,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        }
    }
}
