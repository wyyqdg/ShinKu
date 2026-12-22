package com.shinku.reader.domain.source.interactor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTranslationContextFormatterTest {

    @Test
    fun `source OCR is authoritative and translation hints stay secondary`() {
        val context = ReaderTranslationContextFormatter.build(
            metadata = listOf("Series: Test", "Current chapter: Chapter 2"),
            previousChapterPages = listOf(
                ReaderTranslationContextFormatter.SourcePage(18, "prev chapter ending raw source"),
            ),
            previousPages = listOf(
                ReaderTranslationContextFormatter.SourcePage(4, "page four source"),
                ReaderTranslationContextFormatter.SourcePage(5, "nearest page source"),
            ),
            nextPage = ReaderTranslationContextFormatter.SourcePage(7, "next page source"),
            terminologyHints = listOf(
                "Hero" to "英雄",
                "Hero" to "勇者",
                "Hello" to "你好",
            ),
        )

        assertTrue(context.contains("Previous chapter ending (source OCR, authoritative"))
        assertTrue(context.contains("Page 18: prev chapter ending raw source"))
        assertTrue(context.contains("Previous pages in current chapter (source OCR, authoritative"))
        assertTrue(context.contains("Page 4: page four source"))
        assertTrue(context.contains("Page 5: nearest page source"))
        assertTrue(context.contains("Next page in current chapter"))
        assertTrue(context.contains("Translation hints (secondary terminology reference only"))
        assertTrue(context.indexOf("prev chapter ending raw source") < context.indexOf("Hero => 英雄"))
        assertTrue(context.contains("Hero => 英雄"))
        assertFalse(context.contains("Hero => 勇者"))
    }

    @Test
    fun `long source pages are capped and total context respects the limit`() {
        val longPage = "source dialogue ".repeat(100)
        val context = ReaderTranslationContextFormatter.build(
            metadata = listOf("Series: Test"),
            previousChapterPages = listOf(
                ReaderTranslationContextFormatter.SourcePage(10, longPage),
                ReaderTranslationContextFormatter.SourcePage(11, longPage),
            ),
            previousPages = listOf(
                ReaderTranslationContextFormatter.SourcePage(2, longPage),
                ReaderTranslationContextFormatter.SourcePage(3, longPage),
            ),
            terminologyHints = listOf("Term" to "术语"),
            maxChars = 2000,
        )

        assertTrue(context.length <= 2000)
        assertTrue(context.contains("Previous chapter ending"))
        assertTrue(context.contains("Page 3:"))
        assertTrue(context.indexOf("Previous chapter ending") < context.indexOf("Previous pages in current chapter"))
    }

    @Test
    fun `empty context produces no prompt text`() {
        assertEquals(
            "",
            ReaderTranslationContextFormatter.build(
                metadata = emptyList(),
                previousPages = emptyList(),
                previousChapterPages = emptyList(),
                nextPage = null,
                terminologyHints = emptyList(),
            ),
        )
    }
}
