package com.shinku.reader.domain.source.interactor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OcrWatermarkFilterTest {
    @Test
    fun `strip the Korean logo without losing dialogue or punctuation`() {
        val dialogue = "만족스럽다..!"
        for (logo in listOf("TOON\n뉴엑스툰", "TOON 뉴엑스툰", "T00N 뉴 X 툰", "NEW X TOON", "XTOON", "뉴액스툰", "뉴엑스분)", "STOON 뉴엑스문", "TOON")) {
            assertEquals("", OcrWatermarkFilter.cleanText(logo))
            assertEquals(dialogue, OcrWatermarkFilter.cleanText("$logo $dialogue"))
        }
        assertEquals("真让人满意..!", OcrWatermarkFilter.cleanText("新X漫画 真让人满意..!"))
        assertEquals("真让人满意..!", OcrWatermarkFilter.cleanText("新Ｘ漫畫 真让人满意..!"))
    }

    @Test
    fun `remove mixed domains but do not erase short replies or ordinary words`() {
        assertEquals("IT WASN'T THAT HARD", OcrWatermarkFilter.cleanText("IT WASN'T THAT TOOMICS.COM HARD"))
        assertEquals("That works.", OcrWatermarkFilter.cleanText("TOOMICS . COM That works."))
        assertEquals("", OcrWatermarkFilter.cleanText("https://example.org/page"))
        for (text in listOf("Me?", "It!", "US", "TO", "IN", "I read a webtoon", "CARTOON", "만족스럽다..!", "这是漫画")) {
            assertEquals(text, OcrWatermarkFilter.cleanText(text))
        }
    }
}
