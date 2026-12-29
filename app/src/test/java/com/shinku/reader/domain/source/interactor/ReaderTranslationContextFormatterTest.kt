package com.shinku.reader.domain.source.interactor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTranslationContextFormatterTest {

    @Test
    fun `source OCR is authoritative and translation hints stay secondary`() {
        val context = ReaderTranslationContextFormatter.build(
            previousPage = ReaderTranslationContextFormatter.SourcePage(5, "nearest page source"),
            nextPage = ReaderTranslationContextFormatter.SourcePage(7, "next page source"),
            terminologyHints = listOf(
                "Hero" to "英雄",
                "Hero" to "勇者",
                "Hello" to "你好",
            ),
        )

        assertFalse(context.contains("Previous chapter"))
        assertTrue(context.contains("#5: nearest page source"))
        assertTrue(context.contains("#7: next page source"))
        assertTrue(context.contains("Translation hints (secondary terminology reference only"))
        assertTrue(context.indexOf("next page source") < context.indexOf("Hero => 英雄"))
        assertTrue(context.contains("Hero => 英雄"))
        assertFalse(context.contains("Hero => 勇者"))
    }

    @Test
    fun `long source pages are capped and total context respects the limit`() {
        val longPage = "source dialogue ".repeat(100)
        val context = ReaderTranslationContextFormatter.build(
            previousPage = ReaderTranslationContextFormatter.SourcePage(3, "too early $longPage last words"),
            nextPage = ReaderTranslationContextFormatter.SourcePage(5, "first words $longPage too late"),
            terminologyHints = listOf("Term" to "术语"),
        )

        assertTrue(context.length <= 1500)
        assertTrue("last words" in context && "first words" in context)
        assertFalse("too early" in context || "too late" in context)
        assertTrue(context.indexOf("#3:") < context.indexOf("#5:"))
    }

    @Test
    fun `empty context produces no prompt text`() {
        assertEquals("", ReaderTranslationContextFormatter.build())
    }
}
