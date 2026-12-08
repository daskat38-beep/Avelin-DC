package com.example.data.runtime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.caverock.androidsvg.SVG
import com.example.domain.model.CanvasShapeSpec
import com.example.domain.model.SvgElementSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Singleton
class SvgAndCanvasRenderer @Inject constructor() {

    fun parseColorSafe(hex: String, fallback: Int = Color.WHITE): Int = runCatching {
        Color.parseColor(hex.trim())
    }.getOrDefault(fallback)

    fun renderSvgOverlay(
        canvas: Canvas,
        spec: SvgElementSpec,
        frameWidth: Float,
        frameHeight: Float,
        sceneProgress: Float
    ): Boolean {
        if (spec.svgMarkup.isBlank()) return false
        return runCatching {
            val svg = SVG.getFromString(spec.svgMarkup)
            val targetSize = min(frameWidth, frameHeight) * spec.sizeFraction.coerceIn(0.04f, 0.9f)
            svg.setDocumentWidth(targetSize)
            svg.setDocumentHeight(targetSize)

            val cx = frameWidth * spec.xNorm.coerceIn(0f, 1f)
            val cy = frameHeight * spec.yNorm.coerceIn(0f, 1f)
            val rot = spec.rotationDegStart + (spec.rotationDegEnd - spec.rotationDegStart) * sceneProgress

            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(rot)
            canvas.translate(-targetSize / 2f, -targetSize / 2f)
            svg.renderToCanvas(canvas)
            canvas.restore()
            true
        }.getOrDefault(false)
    }

    fun renderStandaloneSvgToBitmap(
        svgMarkup: String,
        width: Int,
        height: Int
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(64), height.coerceAtLeast(64), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#111215"))
        val svg = SVG.getFromString(svgMarkup)
        svg.setDocumentWidth(width.toFloat())
        svg.setDocumentHeight(height.toFloat())
        svg.renderToCanvas(canvas)
        return bitmap
    }

    fun drawGradientBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        topColorHex: String,
        bottomColorHex: String
    ) {
        val topColor = parseColorSafe(topColorHex, Color.parseColor("#141824"))
        val bottomColor = parseColorSafe(bottomColorHex, Color.parseColor("#1E222E"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, height, topColor, bottomColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    fun drawCanvasShape(
        canvas: Canvas,
        shape: CanvasShapeSpec,
        frameWidth: Float,
        frameHeight: Float,
        progress: Float
    ) {
        val x = frameWidth * (shape.xStart + (shape.xEnd - shape.xStart) * progress)
        val y = frameHeight * (shape.yStart + (shape.yEnd - shape.yStart) * progress)
        val radius = min(frameWidth, frameHeight) * shape.radiusNorm.coerceIn(0.005f, 0.45f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = parseColorSafe(shape.colorHex, Color.CYAN)
            alpha = (shape.alpha.coerceIn(0f, 1f) * 255).toInt()
        }

        when (shape.shape.lowercase()) {
            "circle" -> canvas.drawCircle(x, y, radius, paint)
            "rect" -> canvas.drawRoundRect(
                RectF(x - radius, y - radius * 0.7f, x + radius, y + radius * 0.7f),
                radius * 0.25f,
                radius * 0.25f,
                paint
            )
            "line" -> {
                paint.strokeWidth = (radius * 0.25f).coerceAtLeast(3f)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(
                    frameWidth * shape.xStart,
                    frameHeight * shape.yStart,
                    frameWidth * shape.xEnd,
                    frameHeight * shape.yEnd,
                    paint
                )
            }
            "grid" -> {
                paint.strokeWidth = 1.5f
                paint.style = Paint.Style.STROKE
                val step = (min(frameWidth, frameHeight) * 0.08f).coerceAtLeast(24f)
                var gx = 0f
                while (gx <= frameWidth) {
                    canvas.drawLine(gx, 0f, gx, frameHeight, paint)
                    gx += step
                }
                var gy = 0f
                while (gy <= frameHeight) {
                    canvas.drawLine(0f, gy, frameWidth, gy, paint)
                    gy += step
                }
            }
            "star" -> {
                val path = Path()
                for (i in 0 until 10) {
                    val angle = Math.toRadians((i * 36.0) - 90.0)
                    val r = if (i % 2 == 0) radius else radius * 0.45f
                    val px = x + (cos(angle) * r).toFloat()
                    val py = y + (sin(angle) * r).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }
}
