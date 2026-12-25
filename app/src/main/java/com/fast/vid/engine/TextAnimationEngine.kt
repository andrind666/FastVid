package com.fast.vid.engine

import com.fast.vid.model.TextAnimationType
import com.fast.vid.model.TextOverlayItem
import kotlin.math.pow

/**
 * Pure animation evaluator shared by Preview and Media3 Transformer Export so timing and
 * motion match identically frame-for-frame.
 */
object TextAnimationEngine {

    data class AnimationTransform(
        val alpha: Float = 1f,
        val translationYFraction: Float = 0f,
        val scale: Float = 1f,
    )

    fun evaluate(item: TextOverlayItem, timelinePositionMs: Long): AnimationTransform {
        if (timelinePositionMs < item.startMs || timelinePositionMs > item.endMs) {
            return AnimationTransform(alpha = 0f)
        }
        val duration = item.durationMs.coerceAtLeast(1L)
        val animDuration = item.animationDurationMs.coerceIn(100L, minOf(duration, 2_000L))
        val elapsed = (timelinePositionMs - item.startMs).coerceAtLeast(0L)
        val remaining = (item.endMs - timelinePositionMs).coerceAtLeast(0L)
        val baseAlpha = item.opacity.coerceIn(0f, 1f)

        return when (item.animationType) {
            TextAnimationType.NONE -> AnimationTransform(alpha = baseAlpha)

            TextAnimationType.FADE_IN -> {
                val t = easeOutCubic((elapsed.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                AnimationTransform(alpha = baseAlpha * t)
            }

            TextAnimationType.FADE_OUT -> {
                val t = if (remaining < animDuration) {
                    easeOutCubic((remaining.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                } else {
                    1f
                }
                AnimationTransform(alpha = baseAlpha * t)
            }

            TextAnimationType.SLIDE_UP -> {
                val t = easeOutCubic((elapsed.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                AnimationTransform(
                    alpha = baseAlpha * t,
                    translationYFraction = (1f - t) * 0.08f,
                )
            }

            TextAnimationType.SLIDE_DOWN -> {
                val t = easeOutCubic((elapsed.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                AnimationTransform(
                    alpha = baseAlpha * t,
                    translationYFraction = -(1f - t) * 0.08f,
                )
            }

            TextAnimationType.ZOOM_IN -> {
                val t = easeOutCubic((elapsed.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                AnimationTransform(
                    alpha = baseAlpha * t,
                    scale = 0.65f + 0.35f * t,
                )
            }

            TextAnimationType.ZOOM_OUT -> {
                val t = easeOutCubic((elapsed.toFloat() / animDuration.toFloat()).coerceIn(0f, 1f))
                AnimationTransform(
                    alpha = baseAlpha * t,
                    scale = 1.35f - 0.35f * t,
                )
            }
        }
    }

    private fun easeOutCubic(x: Float): Float {
        val inv = 1f - x.coerceIn(0f, 1f)
        return 1f - inv.pow(3)
    }
}
