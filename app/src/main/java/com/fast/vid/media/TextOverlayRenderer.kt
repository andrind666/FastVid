package com.fast.vid.media

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.fast.vid.engine.TextAnimationEngine
import com.fast.vid.model.TextAlignMode
import com.fast.vid.model.TextOverlayItem
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Single shared Canvas rendering engine used by BOTH live VideoPreview AND Media3 Transformer
 * BitmapOverlay export. Guarantees pixel-identical typography, colors, backgrounds, outlines,
 * shadows, glows, alignment, rotation, and animations across preview and exported MP4.
 */
class TextOverlayRenderer(private val fontManager: FontManager) {

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val bgRect = RectF()

    /**
     * Renders all text layers visible at [timelinePositionMs] onto [canvas].
     * Set [selectedId] only during interactive preview (pass null during export).
     */
    fun drawOverlays(
        canvas: Canvas,
        width: Int,
        height: Int,
        overlays: List<TextOverlayItem>,
        timelinePositionMs: Long,
        selectedId: String? = null,
    ) {
        if (width <= 0 || height <= 0 || overlays.isEmpty()) return

        // Reference scale proportional to frame short edge so 24sp looks identical on
        // 360dp phone preview and 1080x1920 / 1920x1080 exported MP4s.
        val refScale = min(width, height).toFloat() / 360f
        val sorted = overlays.sortedBy { it.layerOrder }

        for (item in sorted) {
            if (item.text.isBlank()) continue
            val anim = TextAnimationEngine.evaluate(item, timelinePositionMs)
            if (anim.alpha <= 0.005f) continue

            drawSingleOverlay(
                canvas = canvas,
                frameWidth = width,
                frameHeight = height,
                refScale = refScale,
                item = item,
                anim = anim,
                isSelected = item.id == selectedId,
            )
        }
    }

    private fun drawSingleOverlay(
        canvas: Canvas,
        frameWidth: Int,
        frameHeight: Int,
        refScale: Float,
        item: TextOverlayItem,
        anim: TextAnimationEngine.AnimationTransform,
        isSelected: Boolean,
    ) {
        val typeface = fontManager.resolveTypeface(
            fontKey = item.fontKey,
            isBold = item.isBold,
            isItalic = item.isItalic,
            fontWeight = item.fontWeight,
        )

        val textSizePx = (item.fontSizeSp * refScale).coerceAtLeast(8f)
        val maxTextWidth = (frameWidth * 0.86f).roundToInt().coerceAtLeast(64)

        textPaint.reset()
        textPaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        textPaint.typeface = typeface
        textPaint.textSize = textSizePx
        textPaint.isUnderlineText = item.isUnderline
        textPaint.letterSpacing = item.letterSpacing
        textPaint.color = applyAlpha(item.textColorArgb.toInt(), anim.alpha)
        textPaint.style = Paint.Style.FILL

        val alignment = when (item.alignment) {
            TextAlignMode.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignMode.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignMode.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }

        val layout = StaticLayout.Builder
            .obtain(item.text, 0, item.text.length, textPaint, maxTextWidth)
            .setAlignment(alignment)
            .setLineSpacing(0f, item.lineSpacingMultiplier.coerceIn(0.8f, 2.2f))
            .setIncludePad(false)
            .build()

        // Measure tight text bounds so background hugs the actual words rather than full frame width.
        var maxLineW = 0f
        for (i in 0 until layout.lineCount) {
            maxLineW = max(maxLineW, layout.getLineWidth(i))
        }
        val contentWidth = maxLineW.coerceAtLeast(textSizePx * 0.5f)
        val contentHeight = layout.height.toFloat().coerceAtLeast(textSizePx * 0.6f)
        val padPx = if (item.backgroundEnabled) item.paddingDp * refScale else 0f

        val centerX = item.positionX.coerceIn(0f, 1f) * frameWidth
        val centerY = item.positionY.coerceIn(0f, 1f) * frameHeight + anim.translationYFraction * frameHeight

        canvas.save()
        canvas.translate(centerX, centerY)
        canvas.rotate(item.rotationDegrees)
        canvas.scale(anim.scale, anim.scale)

        // Draw optional background pill/box
        val halfW = contentWidth / 2f + padPx
        val halfH = contentHeight / 2f + padPx * 0.65f
        bgRect.set(-halfW, -halfH, halfW, halfH)
        if (item.backgroundEnabled) {
            bgPaint.reset()
            bgPaint.isAntiAlias = true
            bgPaint.style = Paint.Style.FILL
            bgPaint.color = applyAlpha(
                item.backgroundColorArgb.toInt(),
                (item.backgroundOpacity.coerceIn(0f, 1f) * anim.alpha),
            )
            val cornerRadius = if (item.backgroundRounded) 10f * refScale else 0f
            canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint)
        }

        // Translate canvas so StaticLayout is centered horizontally and vertically around (0, 0)
        canvas.save()
        canvas.translate(-maxTextWidth / 2f, -contentHeight / 2f)

        // Optional outer glow pass
        if (item.glowEnabled) {
            val glowRadius = (item.glowRadiusDp * refScale).coerceAtLeast(1f)
            textPaint.style = Paint.Style.FILL
            textPaint.color = applyAlpha(item.glowColorArgb.toInt(), anim.alpha * 0.85f)
            textPaint.maskFilter = BlurMaskFilter(glowRadius, BlurMaskFilter.Blur.OUTER)
            layout.draw(canvas)
            textPaint.maskFilter = null
        }

        // Optional drop shadow on stroke or fill pass
        val shadowRadiusPx = if (item.shadowEnabled) (item.shadowRadiusDp * refScale).coerceAtLeast(0.5f) else 0f
        val shadowOffsetPx = if (item.shadowEnabled) 1.5f * refScale else 0f
        val shadowColor = applyAlpha(item.shadowColorArgb.toInt(), anim.alpha)

        // Optional stroke / outline pass
        if (item.strokeEnabled && item.strokeWidthDp > 0f) {
            textPaint.style = Paint.Style.STROKE
            textPaint.strokeJoin = Paint.Join.ROUND
            textPaint.strokeCap = Paint.Cap.ROUND
            textPaint.strokeWidth = item.strokeWidthDp * refScale * 2f
            textPaint.color = applyAlpha(item.strokeColorArgb.toInt(), anim.alpha)
            if (item.shadowEnabled) {
                textPaint.setShadowLayer(shadowRadiusPx, 0f, shadowOffsetPx, shadowColor)
            } else {
                textPaint.clearShadowLayer()
            }
            layout.draw(canvas)
            textPaint.clearShadowLayer()
        }

        // Primary text fill pass
        textPaint.style = Paint.Style.FILL
        textPaint.color = applyAlpha(item.textColorArgb.toInt(), anim.alpha)
        if (item.shadowEnabled && !item.strokeEnabled) {
            textPaint.setShadowLayer(shadowRadiusPx, 0f, shadowOffsetPx, shadowColor)
        } else {
            textPaint.clearShadowLayer()
        }
        layout.draw(canvas)
        textPaint.clearShadowLayer()

        canvas.restore()

        // Selection dashed outline (Preview only; never rendered during Export!)
        if (isSelected) {
            val selectPad = 6f * refScale
            bgRect.inset(-selectPad, -selectPad)
            selectionPaint.strokeWidth = (1.6f * refScale).coerceAtLeast(2f)
            canvas.drawRoundRect(bgRect, 6f * refScale, 6f * refScale, selectionPaint)
        }

        canvas.restore()
    }

    private fun applyAlpha(argb: Int, multiplier: Float): Int {
        val baseA = Color.alpha(argb)
        val outA = (baseA * multiplier.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return Color.argb(outA, Color.red(argb), Color.green(argb), Color.blue(argb))
    }
}
