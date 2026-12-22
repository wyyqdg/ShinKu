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
