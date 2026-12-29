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
    fun splitLogoIsNotPartOfTheShortReplyOrItsDrawingBounds() {
        val reply = "뭐, 뭐..?"
        for (logo in listOf("T O O N 뉴 엑 스 툰", "ＴＯＯＮ 뉴Ｘ툰", "TOON뉴엑스툰", "뉴 엑\n스 툰", "뉴엑스 툰", "新 Ｘ 漫 畫")) {
            assertEquals(reply, OcrWatermarkFilter.cleanText("$logo $reply"))
        }
        assertEquals("만족스럽다..!", OcrWatermarkFilter.cleanText("TOON\n뉴엑스툰\n만족스럽다..!"))
        assertEquals("IT WASN'T THAT", OcrWatermarkFilter.cleanText("IT WASN'T THAT T00M1CS ． C O M"))
        assertEquals(8..12, OcrWatermarkFilter.dialogueRange("TOON 뉴 엑 스 툰 우리 둘이야", "우리 둘이야"))
        assertEquals(0..3, OcrWatermarkFilter.dialogueRange("STOP TOOMICS . COM", "STOP"))
        assertEquals("Took a cartoon to school", OcrWatermarkFilter.cleanText("Took a cartoon to school"))
    }

    @Test
    fun logoFragmentsAcrossLinesDoNotSwallowGluedDialogue() {
        assertEquals("만족스럽다..!", OcrWatermarkFilter.cleanText("TOON\n뉴 엑\n스 툰만족스럽다..!"))
        assertEquals("뭐, 뭐..?", OcrWatermarkFilter.cleanText("NEW X\nTOON\n뭐, 뭐..?"))
        assertEquals("IT WASN'T THAT HARD", OcrWatermarkFilter.cleanText("IT WASN'T THATTOOMICS.COM\nHARD"))
        assertEquals("HELLO", OcrWatermarkFilter.cleanText("TOOMICS\n． C O M\nHELLO"))
        assertEquals("快走！", OcrWatermarkFilter.cleanText("T00M1C5。COM快走！"))
        assertEquals("很好", OcrWatermarkFilter.cleanText("www.site.org很好"))
        assertEquals("「什么？」", OcrWatermarkFilter.cleanText("www.site.org「什么？」"))
        assertEquals("“뭐, 뭐..?”", OcrWatermarkFilter.cleanText("https://example.org/page“뭐, 뭐..?”"))
        assertEquals("Let's go!", OcrWatermarkFilter.cleanText("[https://example.org/page] Let's go!"))
        assertEquals("TOOMICS.COMEDY", OcrWatermarkFilter.cleanText("TOOMICS.COMEDY"))
        assertEquals("만족스럽다..!", OcrWatermarkFilter.cleanText("[뉴엑스툰] | 만족스럽다..!"))
        assertEquals("뭐, 뭐..?", OcrWatermarkFilter.cleanText("TOON 뉴엑스툰 | 뭐, 뭐..?"))
        assertEquals(listOf("", "", "뭐, 뭐..?"), OcrWatermarkFilter.cleanLines("NEW X\r\nTOON\n뭐, 뭐..?"))
        assertEquals("什么？", OcrWatermarkFilter.cleanText("新Ｘ漫畫什么？"))
        assertEquals("What a cartoon!", OcrWatermarkFilter.cleanText("What a cartoon!"))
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
