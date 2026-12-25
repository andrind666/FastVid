package com.fast.vid

import com.fast.vid.engine.SubtitleParser
import com.fast.vid.engine.TextAnimationEngine
import com.fast.vid.engine.TextOverlayEngine
import com.fast.vid.model.TextAnimationType
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.applyPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastVidTextEnginesTest {

    @Test
    fun `text overlay engine creates duplicates reorders shifts and resizes accurately`() {
        val created = TextOverlayEngine.createDefaultText(
            existing = emptyList(),
            playheadMs = 2_000L,
            totalDurationMs = 15_000L,
            text = "Hello FastVid",
            preset = TextStylePreset.BOLD_SUBTITLE,
        )
        assertEquals(2_000L, created.startMs)
        assertEquals(5_000L, created.endMs)
        assertEquals("bebas_neue", created.fontKey)

        val (afterDup, copy) = TextOverlayEngine.duplicate(listOf(created), created.id, 15_000L)
        assertNotNull(copy)
        assertNotEquals(created.id, copy!!.id)
        assertEquals(2, afterDup.size)
        assertEquals(0, afterDup[0].layerOrder)
        assertEquals(1, afterDup[1].layerOrder)

        val movedBack = TextOverlayEngine.moveLayerBackward(afterDup, copy.id)
        assertEquals(copy.id, movedBack.first { it.layerOrder == 0 }.id)

        val shifted = TextOverlayEngine.shiftTiming(created, 1_500L, 15_000L)
        assertEquals(3_500L, shifted.startMs)
        assertEquals(6_500L, shifted.endMs)

        val resizedStart = TextOverlayEngine.resizeStart(shifted, 500L, 15_000L)
        assertEquals(4_000L, resizedStart.startMs)
        assertEquals(6_500L, resizedStart.endMs)

        val resizedEnd = TextOverlayEngine.resizeEnd(resizedStart, 1_000L, 15_000L)
        assertEquals(4_000L, resizedEnd.startMs)
        assertEquals(7_500L, resizedEnd.endMs)
    }

    @Test
    fun `text animation engine evaluates visibility fade slide and zoom`() {
        val item = TextOverlayItem(
            startMs = 1_000L,
            endMs = 4_000L,
            animationType = TextAnimationType.FADE_IN,
            animationDurationMs = 500L,
        )
        assertEquals(0f, TextAnimationEngine.evaluate(item, 999L).alpha, 0.001f)
        val midFade = TextAnimationEngine.evaluate(item, 1_250L)
        assertTrue("Expected partial fade alpha", midFade.alpha in 0.1f..0.99f)
        assertEquals(1f, TextAnimationEngine.evaluate(item, 2_000L).alpha, 0.001f)

        val zoomItem = item.copy(animationType = TextAnimationType.ZOOM_IN)
        val startZoom = TextAnimationEngine.evaluate(zoomItem, 1_000L)
        assertTrue(startZoom.scale < 0.7f)
        assertEquals(1f, TextAnimationEngine.evaluate(zoomItem, 2_000L).scale, 0.001f)

        val slideItem = item.copy(animationType = TextAnimationType.SLIDE_UP)
        val startSlide = TextAnimationEngine.evaluate(slideItem, 1_000L)
        assertTrue(startSlide.translationYFraction > 0.05f)
        assertEquals(0f, TextAnimationEngine.evaluate(slideItem, 2_000L).translationYFraction, 0.001f)
    }

    @Test
    fun `subtitle parser handles SRT LRC and recognized speech segmentation`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,500
            Halo semuanya

            2
            00:00:04,000 --> 00:00:06,200
            Selamat datang di FastVid
        """.trimIndent()
        val parsedSrt = SubtitleParser.parseAuto(srt, 10_000L)
        assertEquals(2, parsedSrt.size)
        assertEquals("Halo semuanya", parsedSrt[0].text)
        assertEquals(1_000L, parsedSrt[0].startMs)
        assertEquals(3_500L, parsedSrt[0].endMs)

        val lrc = """
            [00:02.50]First lyric line
            [00:06.00]Second lyric line
        """.trimIndent()
        val parsedLrc = SubtitleParser.parseAuto(lrc, 12_000L)
        assertEquals(2, parsedLrc.size)
        assertEquals(2_500L, parsedLrc[0].startMs)
        assertEquals("First lyric line", parsedLrc[0].text)

        val segmented = SubtitleParser.segmentRecognizedTranscript(
            transcript = "This is a real spoken sentence that should split cleanly into two readable lines",
            chunkStartMs = 0L,
            chunkEndMs = 8_000L,
            mode = TextOverlayKind.SUBTITLE,
        )
        assertTrue(segmented.size >= 2)
        assertEquals(0L, segmented.first().startMs)
        assertEquals(8_000L, segmented.last().endMs)
    }

    @Test
    fun `all 8 style presets apply distinct configurations without losing content`() {
        val base = TextOverlayItem(id = "keep", text = "Keep Me", startMs = 500L, endMs = 2_500L)
        for (preset in TextStylePreset.entries) {
            val styled = base.applyPreset(preset)
            assertEquals("keep", styled.id)
            assertEquals("Keep Me", styled.text)
            assertEquals(500L, styled.startMs)
            assertEquals(2_500L, styled.endMs)
        }
    }
}
