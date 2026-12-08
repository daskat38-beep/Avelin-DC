package com.example.data.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class HtmlCanvasRenderOutput(
    val success: Boolean,
    val bitmap: Bitmap?,
    val consoleLogs: List<String>,
    val errorMessage: String? = null
)

/**
 * Sandboxed offscreen Android WebView HTML5 Canvas renderer.
 * Disables file/content access and network loading from arbitrary external origins
 * while allowing purely local HTML5 Canvas 2D rendering.
 */
@Singleton
class WebViewCanvasRenderer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun renderHtmlToBitmap(
        htmlContent: String,
        width: Int,
        height: Int
    ): HtmlCanvasRenderOutput = withContext(Dispatchers.Main) {
        val logs = mutableListOf<String>()
        var webView: WebView? = null
        try {
            withTimeout(8_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    val wv = WebView(context)
                    webView = wv
                    wv.settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        domStorageEnabled = false
                        blockNetworkLoads = true
                    }
                    wv.layout(0, 0, width, height)
                    wv.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                    )
                    wv.layout(0, 0, width, height)

                    wv.webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            consoleMessage?.let {
                                logs.add("[WebView:${it.messageLevel()}] ${it.message()}")
                            }
                            return true
                        }
                    }
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    wv.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
                }
            }

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            webView?.draw(canvas)

            HtmlCanvasRenderOutput(
                success = true,
                bitmap = bitmap,
                consoleLogs = logs
            )
        } catch (t: Throwable) {
            HtmlCanvasRenderOutput(
                success = false,
                bitmap = null,
                consoleLogs = logs,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        } finally {
            runCatching { webView?.destroy() }
        }
    }
}
