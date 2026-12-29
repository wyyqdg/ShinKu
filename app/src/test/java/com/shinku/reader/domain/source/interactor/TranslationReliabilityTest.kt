package com.shinku.reader.domain.source.interactor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TranslationReliabilityTest {
    @Test
    fun watermarkCleanupPreservesEmphaticDialogue() {
        val dialogue = listOf("DO.IT!", "LET.ME.IN!", "STOP.IT!", "DO. IT!", "WAIT FOR ME")
        assertEquals(dialogue, dialogue.map(OcrWatermarkFilter::cleanText))
        assertEquals("", OcrWatermarkFilter.cleanText("TOOMICS.COM"))
        assertEquals("", OcrWatermarkFilter.cleanText("https://example.com/page"))
        assertEquals("HELLO", OcrWatermarkFilter.cleanText("HELLO TOOMICS.COM"))
        assertEquals("WHERE?", OcrWatermarkFilter.cleanText("www.site.org/page WHERE?"))
        assertEquals("STOP.IT!", OcrWatermarkFilter.cleanText("https://site.it/watch STOP.IT!"))
    }

    @Test
    fun conversionUsesTheRequestedScriptWithoutChangingOtherLanguages() {
        val simplified = "这里没有车。"
        val traditional = "這裏沒有車。"
        assertEquals(traditional, simplified.inTargetScript("Chinese (Traditional)"))
        assertEquals(simplified, traditional.inTargetScript("Chinese (Simplified)"))
        assertEquals(simplified, "這裡沒有車。".inTargetScript("zh-Hans"))
        assertEquals("東京駅", "東京駅".inTargetScript("Japanese"))
        assertEquals("Alice", "Alice".inTargetScript("Chinese (Traditional)"))
    }
}
