package com.shinku.reader.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TranslationProjectionTest {
    @Test
    fun `selections crossing a spread or a webtoon seam are not assigned to either page`() {
        val spread = TranslationProjection.spread(500, 1000, 500, 1000, 0, true)
        val crossing = OverlayBox(0.42f, 0.2f, 0.58f, 0.8f)
        assertTrue(spread.none { it.destination.contains(crossing) })
        assertTrue(spread.first().destination.contains(OverlayBox(0.1f, 0.1f, 0.5f, 1f)))
        val halves = TranslationProjection.stacked(rightFirst = false)
        assertTrue(halves.none { it.destination.contains(crossing) })
        assertEquals(1, halves.count { it.projectText(crossing) != null })
        assertNull(halves.first().projectText(crossing))
        assertTrue(halves.first().project(crossing) != null)
    }

    @Test
    fun `replacing one line cannot erase the rest of a multi line bubble`() {
        val firstLine = OverlayBox(0f, 0f, 1f, 0.3f)
        assertTrue(!OverlayBox.FULL.replacedBy(firstLine, sameDialogue = false))
        assertTrue(OverlayBox.FULL.replacedBy(firstLine, sameDialogue = true))
        assertTrue(firstLine.replacedBy(OverlayBox.FULL, sameDialogue = false))
    }

    @Test
    fun `two different sized pages share a spread with a gap in both reading directions`() {
        for (leftToRight in listOf(true, false)) {
            val spread = TranslationProjection.spread(400, 800, 580, 1000, 20, leftToRight)
            val first = checkNotNull(spread.first().project(OverlayBox.FULL))
            val second = checkNotNull(spread.last().project(OverlayBox.FULL))
            assertEquals(if (leftToRight) 0f else 0.6f, first.left, 0.001f)
            assertEquals(if (leftToRight) 0.42f else 0f, second.left, 0.001f)
            assertEquals(0.1f, first.top, 0.001f)
            assertEquals(0.9f, first.bottom, 0.001f)
            assertNull(first.intersect(second))
        }
    }

    @Test
    fun `webtoon and panels only draw text belonging to the visible source`() {
        val bubble = OverlayBox(0.625f, 0.25f, 0.875f, 0.5f)
        val stacked = TranslationProjection.stacked(rightFirst = true)
        assertEquals(OverlayBox(0.25f, 0.125f, 0.75f, 0.25f), stacked.first().project(bubble))
        assertNull(stacked.last().project(bubble))
        val panel = OverlayBox.panel(500f, 0f, 1000f, 1000f, 1000, 1000)
        assertEquals(0.496f, panel.left, 0.0001f)
        assertEquals(1f, panel.right)
        assertNull(TranslationProjection(source = panel).project(OverlayBox(0f, 0f, 0.4f, 1f)))
        for (projection in stacked.take(1) + listOf(TranslationProjection(turn = 1), TranslationProjection(turn = -1))) {
            assertEquals(bubble, projection.original(checkNotNull(projection.project(bubble))))
        }
    }

    @Test
    fun `nested and touching masks retain separate drawable rectangles`() {
        val boxes = listOf(OverlayBox.FULL, OverlayBox(0.01f, 0.65f, 0.12f, 0.79f), OverlayBox(0.02f, 0.7f, 0.1f, 0.75f))
        val masks = fitTranslationMasks(boxes, boxes)
        masks.forEachIndexed { index, mask ->
            assertTrue(boxes[index].contains(mask))
            masks.drop(index + 1).forEach { assertNull(mask.intersect(it)) }
        }
    }

    @Test
    fun oversizedLegacyBackgroundsCannotHideArtworkOrClipAnAdjacentLine() {
        val words = listOf(OverlayBox(0.04f, 0.2f, 0.5f, 0.35f), OverlayBox(0.501f, 0.21f, 0.55f, 0.34f))
        val fitted = fitTranslationMasks(words, listOf(OverlayBox.FULL, OverlayBox.FULL))
        assertNull(fitted.first().intersect(fitted.last()))
        for ((index, mask) in fitted.withIndex()) {
            assertTrue(mask.contains(words[index]))
            assertTrue(mask.width <= words[index].width * 1.37f)
            assertTrue(mask.height <= words[index].height * 1.31f)
        }
        val caption = OverlayBox(0.29f, 0.57f, 0.68f, 0.60f)
        val single = fitTranslationMasks(listOf(caption), listOf(OverlayBox.FULL)).single()
        assertTrue(single.contains(caption))
        assertTrue(single.top > 0.56f && single.bottom < 0.61f)
        assertEquals(caption, fitTranslationMasks(listOf(caption), listOf(caption)).single())
    }

    @Test
    fun `inflated bubble masks never suppress a neighbouring short reply`() {
        val words = listOf(OverlayBox(0.1f, 0.2f, 0.4f, 0.5f), OverlayBox(0.7f, 0.3f, 0.8f, 0.4f))
        val masks = fitTranslationMasks(words, listOf(OverlayBox.FULL, OverlayBox.FULL))
        assertNull(masks.first().intersect(masks.last()))
        for (index in words.indices) assertTrue(masks[index].overlap(words[index]) > 0.99f)
        assertTrue(words.first().overlap(OverlayBox(0.39f, 0.25f, 0.5f, 0.45f)) < 0.5f)
    }
}
