package com.example.data.animation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.example.data.runtime.SvgAndCanvasRenderer
import com.example.domain.model.AnimatedTextSpec
import com.example.domain.model.AnimationProjectSpec
import com.example.domain.model.AnimationSceneSpec
import com.example.domain.model.StickmanActorSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Singleton
class StickmanRenderer @Inject constructor(
    private val svgAndCanvasRenderer: SvgAndCanvasRenderer
) {
    private val limbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private val subtitleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 12, 14, 18)
        style = Paint.Style.FILL
    }

    fun renderFrame(
        bitmap: Bitmap,
        spec: AnimationProjectSpec,
        timeSec: Float
    ): String {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val canvas = Canvas(bitmap)

        val scene = spec.scenes.firstOrNull { timeSec >= it.startSec && timeSec <= it.endSec }
            ?: spec.scenes.last()
        val sceneSpan = (scene.endSec - scene.startSec).coerceAtLeast(0.05f)
        val sceneProgress = ((timeSec - scene.startSec) / sceneSpan).coerceIn(0f, 1f)

        // Transition transform (first 0.35s of each scene)
        val transProgress = ((timeSec - scene.startSec) / 0.35f).coerceIn(0f, 1f)
        canvas.save()
        applySceneTransition(canvas, scene.transition, transProgress, w, h)

        // Background gradient + horizon ground
        svgAndCanvasRenderer.drawGradientBackground(
            canvas = canvas,
            width = w,
            height = h,
            topColorHex = scene.backgroundTopColor,
            bottomColorHex = scene.backgroundBottomColor
        )

        // Apply camera pan & zoom for world layer
        canvas.save()
        val cam = scene.camera
        val zoom = lerp(cam.startZoom, cam.endZoom, sceneProgress).coerceIn(0.6f, 2.2f)
        val panX = lerp(cam.startPanX, cam.endPanX, sceneProgress) * w
        val panY = lerp(cam.startPanY, cam.endPanY, sceneProgress) * h
        canvas.translate(w / 2f + panX, h / 2f + panY)
        canvas.scale(zoom, zoom)
        canvas.translate(-w / 2f, -h / 2f)

        // Stage ground line & subtle reflection
        val groundY = h * 0.78f
        fillPaint.color = Color.argb(60, 255, 255, 255)
        canvas.drawRect(0f, groundY, w, h, fillPaint)
        limbPaint.color = Color.argb(120, 255, 255, 255)
        limbPaint.strokeWidth = (h * 0.004f).coerceAtLeast(2f)
        canvas.drawLine(0f, groundY, w, groundY, limbPaint)

        // Background canvas shapes
        scene.canvasShapes.forEach { shape ->
            svgAndCanvasRenderer.drawCanvasShape(canvas, shape, w, h, sceneProgress)
        }

        // SVG vector overlays
        scene.svgOverlays.forEach { svgSpec ->
            svgAndCanvasRenderer.renderSvgOverlay(canvas, svgSpec, w, h, sceneProgress)
        }

        // Articulated stickman actors
        scene.stickmen.forEach { actor ->
            drawStickmanActor(canvas, actor, w, h, timeSec, sceneProgress)
        }

        canvas.restore() // end camera transform

        // Kinetic text overlays (screen space)
        scene.texts.forEach { textSpec ->
            drawAnimatedText(canvas, textSpec, w, h, sceneProgress, timeSec)
        }

        // Subtitles synced across timestamps
        val activeSub = scene.subtitles.firstOrNull { timeSec >= it.startSec && timeSec <= it.endSec }
            ?: spec.scenes.flatMap { it.subtitles }.firstOrNull { timeSec >= it.startSec && timeSec <= it.endSec }
        if (activeSub != null && activeSub.text.isNotBlank()) {
            drawSubtitleBar(canvas, activeSub.text, w, h)
        }

        // Transition fade veil
        if (scene.transition.equals("fade", ignoreCase = true) && transProgress < 1f) {
            fillPaint.color = Color.argb(((1f - transProgress) * 160).toInt(), 12, 14, 18)
            canvas.drawRect(0f, 0f, w, h, fillPaint)
        }

        canvas.restore()
        return scene.name
    }

    private fun applySceneTransition(
        canvas: Canvas,
        transition: String,
        progress: Float,
        w: Float,
        h: Float
    ) {
        val eased = 1f - (1f - progress) * (1f - progress)
        when (transition.lowercase()) {
            "slide_left" -> canvas.translate((1f - eased) * w * 0.25f, 0f)
            "zoom" -> {
                val s = lerp(0.88f, 1.0f, eased)
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(s, s)
                canvas.translate(-w / 2f, -h / 2f)
            }
        }
    }

    private fun drawStickmanActor(
        canvas: Canvas,
        actor: StickmanActorSpec,
        frameW: Float,
        frameH: Float,
        timeSec: Float,
        sceneProgress: Float
    ) {
        val color = svgAndCanvasRenderer.parseColorSafe(actor.colorHex, Color.parseColor("#E4845F"))
        val unit = min(frameW, frameH) * 0.18f * actor.scale
        val x = frameW * lerp(actor.startX, actor.endX, sceneProgress)
        val baseY = frameH * actor.y
        val cycle = timeSec * actor.cyclesPerSecond * (2f * PI.toFloat())

        val poseKey = if (sceneProgress < 0.55f) actor.poseStart else actor.poseEnd
        val poseMix = ((sceneProgress - 0.35f) / 0.35f).coerceIn(0f, 1f)

        val poseA = computePoseAngles(actor.poseStart, cycle, unit)
        val poseB = computePoseAngles(actor.poseEnd, cycle, unit)
        val pose = lerpPose(poseA, poseB, if (actor.poseStart == actor.poseEnd) 0f else poseMix)

        val hipX = x
        val hipY = baseY + pose.hipOffsetY
        val leanRad = Math.toRadians(pose.torsoLeanDeg.toDouble()).toFloat()
        val torsoLen = unit * 0.85f
        val shoulderX = hipX + sin(leanRad) * torsoLen
        val shoulderY = hipY - cos(leanRad) * torsoLen
        val headRadius = unit * 0.26f
        val headX = shoulderX + sin(leanRad) * (headRadius * 1.35f)
        val headY = shoulderY - cos(leanRad) * (headRadius * 1.35f)

        // Ground shadow
        fillPaint.color = Color.argb(95, 0, 0, 0)
        val shadowScale = (1f - abs(pose.hipOffsetY) / (unit * 1.5f)).coerceIn(0.45f, 1f)
        canvas.drawOval(
            RectF(
                x - unit * 0.45f * shadowScale,
                baseY + unit * 0.78f,
                x + unit * 0.45f * shadowScale,
                baseY + unit * 0.92f
            ),
            fillPaint
        )

        val strokeW = (unit * 0.11f).coerceAtLeast(3f)
        limbPaint.color = color
        limbPaint.strokeWidth = strokeW

        // Torso
        canvas.drawLine(hipX, hipY, shoulderX, shoulderY, limbPaint)

        // Head
        fillPaint.color = Color.parseColor("#14161B")
        canvas.drawCircle(headX, headY, headRadius, fillPaint)
        canvas.drawCircle(headX, headY, headRadius, limbPaint)

        // Arms (Left & Right, upper + forearm)
        drawJointedLimb(canvas, shoulderX, shoulderY, unit * 0.45f, unit * 0.42f, pose.leftUpperArmDeg, pose.leftForeArmDeg)
        drawJointedLimb(canvas, shoulderX, shoulderY, unit * 0.45f, unit * 0.42f, pose.rightUpperArmDeg, pose.rightForeArmDeg)

        // Legs (Left & Right, thigh + shin)
        drawJointedLimb(canvas, hipX, hipY, unit * 0.48f, unit * 0.48f, pose.leftThighDeg, pose.leftShinDeg)
        drawJointedLimb(canvas, hipX, hipY, unit * 0.48f, unit * 0.48f, pose.rightThighDeg, pose.rightShinDeg)

        // Laptop graphic when typing
        if (poseKey.equals("type", ignoreCase = true)) {
            limbPaint.color = Color.parseColor("#6DB7C9")
            limbPaint.strokeWidth = (strokeW * 0.75f).coerceAtLeast(2f)
            val lx = hipX + unit * 0.45f
            val ly = hipY - unit * 0.15f
            canvas.drawLine(lx, ly, lx + unit * 0.35f, ly, limbPaint)
            canvas.drawLine(lx + unit * 0.35f, ly, lx + unit * 0.48f, ly - unit * 0.28f, limbPaint)
        }

        // Optional actor name badge
        if (actor.label.isNotBlank()) {
            textPaint.color = color
            textPaint.textSize = (unit * 0.26f).coerceIn(14f, 34f)
            canvas.drawText(actor.label, headX, headY - headRadius - (unit * 0.16f), textPaint)
        }
    }

    private fun drawJointedLimb(
        canvas: Canvas,
        startX: Float,
        startY: Float,
        upperLen: Float,
        lowerLen: Float,
        upperDegFromDown: Float,
        lowerDegFromDown: Float
    ) {
        val r1 = Math.toRadians(upperDegFromDown.toDouble()).toFloat()
        val midX = startX + sin(r1) * upperLen
        val midY = startY + cos(r1) * upperLen

        val r2 = Math.toRadians(lowerDegFromDown.toDouble()).toFloat()
        val endX = midX + sin(r2) * lowerLen
        val endY = midY + cos(r2) * lowerLen

        canvas.drawLine(startX, startY, midX, midY, limbPaint)
        canvas.drawLine(midX, midY, endX, endY, limbPaint)
    }

    private data class PoseAngles(
        val torsoLeanDeg: Float,
        val hipOffsetY: Float,
        val leftUpperArmDeg: Float,
        val leftForeArmDeg: Float,
        val rightUpperArmDeg: Float,
        val rightForeArmDeg: Float,
        val leftThighDeg: Float,
        val leftShinDeg: Float,
        val rightThighDeg: Float,
        val rightShinDeg: Float
    )

    private fun computePoseAngles(pose: String, cycle: Float, unit: Float): PoseAngles {
        val s = sin(cycle)
        val c = cos(cycle)
        return when (pose.lowercase()) {
            "walk" -> PoseAngles(
                torsoLeanDeg = 6f,
                hipOffsetY = -abs(s) * unit * 0.08f,
                leftUpperArmDeg = 28f * s,
                leftForeArmDeg = 28f * s + 16f,
                rightUpperArmDeg = -28f * s,
                rightForeArmDeg = -28f * s + 16f,
                leftThighDeg = -30f * s,
                leftShinDeg = -30f * s - if (s > 0) 22f * s else 4f,
                rightThighDeg = 30f * s,
                rightShinDeg = 30f * s - if (s < 0) -22f * s else 4f
            )
            "run" -> PoseAngles(
                torsoLeanDeg = 20f,
                hipOffsetY = -abs(s) * unit * 0.16f,
                leftUpperArmDeg = 55f * s,
                leftForeArmDeg = 55f * s + 75f,
                rightUpperArmDeg = -55f * s,
                rightForeArmDeg = -55f * s + 75f,
                leftThighDeg = -52f * s + 12f,
                leftShinDeg = -52f * s - 40f * abs(c),
                rightThighDeg = 52f * s + 12f,
                rightShinDeg = 52f * s - 40f * abs(s)
            )
            "jump" -> {
                val airtime = ((sin(cycle * 0.6f) + 1f) * 0.5f)
                PoseAngles(
                    torsoLeanDeg = 8f,
                    hipOffsetY = -airtime * unit * 0.85f,
                    leftUpperArmDeg = -135f,
                    leftForeArmDeg = -155f,
                    rightUpperArmDeg = 135f,
                    rightForeArmDeg = 155f,
                    leftThighDeg = 38f * airtime + 12f,
                    leftShinDeg = -45f * airtime,
                    rightThighDeg = -38f * airtime - 12f,
                    rightShinDeg = -55f * airtime
                )
            }
            "wave" -> PoseAngles(
                torsoLeanDeg = -3f,
                hipOffsetY = sin(cycle * 0.5f) * unit * 0.03f,
                leftUpperArmDeg = -24f,
                leftForeArmDeg = -12f,
                rightUpperArmDeg = 128f,
                rightForeArmDeg = 148f + 32f * s,
                leftThighDeg = -14f,
                leftShinDeg = -14f,
                rightThighDeg = 14f,
                rightShinDeg = 14f
            )
            "point" -> PoseAngles(
                torsoLeanDeg = 10f,
                hipOffsetY = 0f,
                leftUpperArmDeg = -22f,
                leftForeArmDeg = -15f,
                rightUpperArmDeg = 92f,
                rightForeArmDeg = 92f,
                leftThighDeg = -18f,
                leftShinDeg = -16f,
                rightThighDeg = 20f,
                rightShinDeg = 14f
            )
            "dance" -> PoseAngles(
                torsoLeanDeg = 10f * s,
                hipOffsetY = -abs(c) * unit * 0.14f,
                leftUpperArmDeg = -110f + 30f * s,
                leftForeArmDeg = -140f + 40f * c,
                rightUpperArmDeg = 110f + 30f * s,
                rightForeArmDeg = 140f - 40f * c,
                leftThighDeg = -20f + 16f * s,
                leftShinDeg = -8f,
                rightThighDeg = 20f + 16f * s,
                rightShinDeg = 8f
            )
            "type" -> PoseAngles(
                torsoLeanDeg = 18f,
                hipOffsetY = unit * 0.18f,
                leftUpperArmDeg = 38f,
                leftForeArmDeg = 78f + 18f * s,
                rightUpperArmDeg = 42f,
                rightForeArmDeg = 82f - 18f * s,
                leftThighDeg = 48f,
                leftShinDeg = -8f,
                rightThighDeg = 35f,
                rightShinDeg = -12f
            )
            "kick" -> {
                val snap = ((sin(cycle * 1.4f) + 1f) * 0.5f)
                PoseAngles(
                    torsoLeanDeg = -18f * snap,
                    hipOffsetY = -snap * unit * 0.12f,
                    leftUpperArmDeg = -45f,
                    leftForeArmDeg = -85f,
                    rightUpperArmDeg = 60f,
                    rightForeArmDeg = 105f,
                    leftThighDeg = -10f,
                    leftShinDeg = -8f,
                    rightThighDeg = 20f + 95f * snap,
                    rightShinDeg = 20f + 95f * snap
                )
            }
            "punch", "fight", "attack" -> {
                val jab = ((sin(cycle * 2.0f) + 1f) * 0.5f)
                PoseAngles(
                    torsoLeanDeg = 16f,
                    hipOffsetY = -abs(s) * unit * 0.08f,
                    leftUpperArmDeg = -35f,
                    leftForeArmDeg = -110f,
                    rightUpperArmDeg = 75f + 20f * jab,
                    rightForeArmDeg = 92f + 10f * jab,
                    leftThighDeg = -32f,
                    leftShinDeg = -20f,
                    rightThighDeg = 34f,
                    rightShinDeg = 12f
                )
            }
            "sit" -> PoseAngles(
                torsoLeanDeg = 4f,
                hipOffsetY = unit * 0.34f,
                leftUpperArmDeg = 18f,
                leftForeArmDeg = 65f + 8f * s,
                rightUpperArmDeg = 22f,
                rightForeArmDeg = 70f - 8f * s,
                leftThighDeg = 82f,
                leftShinDeg = 8f,
                rightThighDeg = 76f,
                rightShinDeg = 12f
            )
            "cheer", "clap", "celebrate" -> PoseAngles(
                torsoLeanDeg = 4f * s,
                hipOffsetY = -abs(s) * unit * 0.25f,
                leftUpperArmDeg = -135f + 22f * abs(s),
                leftForeArmDeg = -155f + 35f * abs(c),
                rightUpperArmDeg = 135f - 22f * abs(s),
                rightForeArmDeg = 155f - 35f * abs(c),
                leftThighDeg = -22f,
                leftShinDeg = -18f,
                rightThighDeg = 22f,
                rightShinDeg = 18f
            )
            "think" -> PoseAngles(
                torsoLeanDeg = -4f,
                hipOffsetY = 0f,
                leftUpperArmDeg = -20f,
                leftForeArmDeg = 55f,
                rightUpperArmDeg = 45f,
                rightForeArmDeg = 155f + 6f * s,
                leftThighDeg = -12f,
                leftShinDeg = -10f,
                rightThighDeg = 14f,
                rightShinDeg = 10f
            )
            "talk", "speak", "present" -> PoseAngles(
                torsoLeanDeg = 5f,
                hipOffsetY = sin(cycle * 0.6f) * unit * 0.03f,
                leftUpperArmDeg = -32f + 16f * s,
                leftForeArmDeg = -75f + 22f * c,
                rightUpperArmDeg = 45f + 28f * c,
                rightForeArmDeg = 95f + 25f * s,
                leftThighDeg = -14f,
                leftShinDeg = -12f,
                rightThighDeg = 16f,
                rightShinDeg = 12f
            )
            "fly", "superhero" -> PoseAngles(
                torsoLeanDeg = 68f,
                hipOffsetY = -unit * 0.65f + sin(cycle) * unit * 0.08f,
                leftUpperArmDeg = -45f,
                leftForeArmDeg = -35f,
                rightUpperArmDeg = 120f,
                rightForeArmDeg = 115f,
                leftThighDeg = -55f,
                leftShinDeg = -60f,
                rightThighDeg = -45f,
                rightShinDeg = -70f
            )
            "fall" -> PoseAngles(
                torsoLeanDeg = -52f,
                hipOffsetY = unit * 0.25f,
                leftUpperArmDeg = -135f + 20f * s,
                leftForeArmDeg = -145f,
                rightUpperArmDeg = 125f - 20f * s,
                rightForeArmDeg = 140f,
                leftThighDeg = 25f,
                leftShinDeg = -15f,
                rightThighDeg = 45f,
                rightShinDeg = 10f
            )
            "sleep", "lie" -> PoseAngles(
                torsoLeanDeg = 84f,
                hipOffsetY = unit * 0.62f,
                leftUpperArmDeg = 75f,
                leftForeArmDeg = 95f,
                rightUpperArmDeg = 85f,
                rightForeArmDeg = 125f,
                leftThighDeg = 84f,
                leftShinDeg = 78f,
                rightThighDeg = 80f,
                rightShinDeg = 72f
            )
            "bow" -> PoseAngles(
                torsoLeanDeg = 48f,
                hipOffsetY = unit * 0.06f,
                leftUpperArmDeg = -12f,
                leftForeArmDeg = 15f,
                rightUpperArmDeg = 12f,
                rightForeArmDeg = -15f,
                leftThighDeg = -10f,
                leftShinDeg = -10f,
                rightThighDeg = 10f,
                rightShinDeg = 10f
            )
            "climb" -> PoseAngles(
                torsoLeanDeg = 12f,
                hipOffsetY = -abs(s) * unit * 0.25f,
                leftUpperArmDeg = -140f + 35f * s,
                leftForeArmDeg = -165f + 20f * s,
                rightUpperArmDeg = 140f + 35f * s,
                rightForeArmDeg = 165f + 20f * s,
                leftThighDeg = -45f * s,
                leftShinDeg = -15f,
                rightThighDeg = 45f * s,
                rightShinDeg = 15f
            )
            "hug" -> PoseAngles(
                torsoLeanDeg = 10f,
                hipOffsetY = 0f,
                leftUpperArmDeg = 65f,
                leftForeArmDeg = 115f,
                rightUpperArmDeg = 60f,
                rightForeArmDeg = 110f,
                leftThighDeg = -14f,
                leftShinDeg = -12f,
                rightThighDeg = 14f,
                rightShinDeg = 12f
            )
            else -> PoseAngles( // idle
                torsoLeanDeg = 2f * s,
                hipOffsetY = sin(cycle * 0.5f) * unit * 0.03f,
                leftUpperArmDeg = -18f + 4f * s,
                leftForeArmDeg = -10f,
                rightUpperArmDeg = 18f - 4f * s,
                rightForeArmDeg = 10f,
                leftThighDeg = -12f,
                leftShinDeg = -12f,
                rightThighDeg = 12f,
                rightShinDeg = 12f
            )
        }
    }

    private fun lerpPose(a: PoseAngles, b: PoseAngles, t: Float): PoseAngles = PoseAngles(
        torsoLeanDeg = lerp(a.torsoLeanDeg, b.torsoLeanDeg, t),
        hipOffsetY = lerp(a.hipOffsetY, b.hipOffsetY, t),
        leftUpperArmDeg = lerp(a.leftUpperArmDeg, b.leftUpperArmDeg, t),
        leftForeArmDeg = lerp(a.leftForeArmDeg, b.leftForeArmDeg, t),
        rightUpperArmDeg = lerp(a.rightUpperArmDeg, b.rightUpperArmDeg, t),
        rightForeArmDeg = lerp(a.rightForeArmDeg, b.rightForeArmDeg, t),
        leftThighDeg = lerp(a.leftThighDeg, b.leftThighDeg, t),
        leftShinDeg = lerp(a.leftShinDeg, b.leftShinDeg, t),
        rightThighDeg = lerp(a.rightThighDeg, b.rightThighDeg, t),
        rightShinDeg = lerp(a.rightShinDeg, b.rightShinDeg, t)
    )

    private fun drawAnimatedText(
        canvas: Canvas,
        spec: AnimatedTextSpec,
        frameW: Float,
        frameH: Float,
        sceneProgress: Float,
        timeSec: Float
    ) {
        if (spec.text.isBlank()) return
        val scaleFactor = (frameH / 360f).coerceIn(0.8f, 3f)
        textPaint.color = svgAndCanvasRenderer.parseColorSafe(spec.colorHex, Color.WHITE)
        textPaint.textSize = spec.fontSizeSp * scaleFactor

        var display = spec.text
        var yOffset = 0f
        var alpha = 255
        var pulseScale = 1f

        when (spec.animation.lowercase()) {
            "typewriter" -> {
                val count = ((spec.text.length) * (sceneProgress / 0.55f).coerceIn(0.08f, 1f)).toInt()
                    .coerceIn(1, spec.text.length)
                display = spec.text.substring(0, count)
            }
            "fade_in" -> {
                alpha = ((sceneProgress / 0.35f).coerceIn(0f, 1f) * 255).toInt()
            }
            "slide_up" -> {
                val t = (sceneProgress / 0.35f).coerceIn(0f, 1f)
                alpha = (t * 255).toInt()
                yOffset = (1f - t) * (frameH * 0.06f)
            }
            "pulse" -> {
                pulseScale = 1f + 0.06f * sin(timeSec * 5f)
            }
        }

        textPaint.alpha = alpha
        val cx = frameW * spec.xNorm
        val cy = frameH * spec.yNorm + yOffset
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(pulseScale, pulseScale)
        canvas.drawText(display, 0f, 0f, textPaint)
        canvas.restore()
        textPaint.alpha = 255
    }

    private fun drawSubtitleBar(canvas: Canvas, text: String, frameW: Float, frameH: Float) {
        val textSize = (frameH * 0.044f).coerceIn(14f, 44f)
        textPaint.color = Color.WHITE
        textPaint.textSize = textSize
        val textWidth = textPaint.measureText(text).coerceAtMost(frameW * 0.88f)
        val padH = textSize * 0.9f
        val padV = textSize * 0.45f
        val centerY = frameH * 0.91f
        val rect = RectF(
            (frameW - textWidth) / 2f - padH,
            centerY - textSize - padV * 0.4f,
            (frameW + textWidth) / 2f + padH,
            centerY + padV
        )
        canvas.drawRoundRect(rect, 18f, 18f, subtitleBgPaint)
        canvas.drawText(text, frameW / 2f, centerY, textPaint)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
