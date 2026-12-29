package com.shinku.reader.ui.reader

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PreTranslateNextChapterTriggerTest {

    @Test
    fun `continuous webtoon waits for actual scroll progress even on a single page`() {
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 0,
                totalPages = 1,
                readingProgress = 0.79f,
                thresholdPercent = 80,
                continuousScroll = true,
            ),
        )
        assertTrue(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 0,
                totalPages = 1,
                readingProgress = 0.8f,
                thresholdPercent = 80,
                continuousScroll = true,
            ),
        )
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 0,
                totalPages = 1,
                readingProgress = null,
                thresholdPercent = 80,
                continuousScroll = true,
            ),
        )
    }

    @Test
    fun `single strip reaches the configured progress at the bottom of the viewport`() {
        assertTrue(PreTranslateNextChapterTrigger.scrollProgress(0, 1, 0, 4000, 1000) == 0f)
        assertTrue(PreTranslateNextChapterTrigger.scrollProgress(0, 1, -2400, 4000, 1000) == 0.8f)
        assertTrue(PreTranslateNextChapterTrigger.scrollProgress(0, 1, -3000, 4000, 1000) == 1f)
        assertTrue(PreTranslateNextChapterTrigger.scrollProgress(1, 2, 600, 400, 1000) == 1f)
        assertTrue(PreTranslateNextChapterTrigger.scrollProgress(0, 1, 0, 0, 1000) == null)
        assertFalse(PreTranslateNextChapterTrigger.shouldTrigger(0, 2, null, 95, false))
    }

    @Test
    fun `pager triggers early enough near the end of small chapters`() {
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 0,
                totalPages = 3,
                readingProgress = 1f / 3f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
        assertTrue(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 1,
                totalPages = 3,
                readingProgress = 2f / 3f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
    }

    @Test
    fun `pager uses threshold and end-distance rules on long chapters`() {
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 78,
                totalPages = 100,
                readingProgress = 0.79f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
        assertTrue(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 79,
                totalPages = 100,
                readingProgress = 0.8f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
    }

    @Test
    fun `metered connections skip uncached online chapters but allow local downloaded or cached pages`() {
        fun allowed(pages: List<Boolean>? = null, local: Boolean = false, downloaded: Boolean = false) =
            PreTranslateNextChapterTrigger.canLoadPages(local, downloaded, pages) { it }

        assertFalse(allowed())
        assertFalse(allowed(emptyList()))
        assertFalse(allowed(listOf(true, false)))
        assertTrue(allowed(local = true))
        assertTrue(allowed(downloaded = true))
        assertTrue(allowed(listOf(true, true)))
    }

    @Test
    fun `invalid page range never triggers`() {
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = -1,
                totalPages = 3,
                readingProgress = 1f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
        assertFalse(
            PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = 3,
                totalPages = 3,
                readingProgress = 1f,
                thresholdPercent = 80,
                continuousScroll = false,
            ),
        )
    }
}
