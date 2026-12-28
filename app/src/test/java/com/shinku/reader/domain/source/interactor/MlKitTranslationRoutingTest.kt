package com.shinku.reader.domain.source.interactor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MlKitTranslationRoutingTest {
    @Test
    fun `script detection keeps the selected language on a mixed page`() {
        val translator = MlKitTranslationInteractor()
        for ((text, language) in listOf("Привет!" to "ru", "مرحبا" to "ar", "สวัสดี" to "th", "뭐, 뭐..?" to "ko", "今日は" to "ja")) {
            assertEquals(language, translator.detectBlockLanguage(text, "en", language))
            assertEquals(language, translator.detectBlockLanguage(text, "en", null))
        }
        assertEquals("es", translator.detectBlockLanguage("Hola", "ja", "es"))
        assertEquals("es", translator.detectBlockLanguage("Hola", "es", null))
        assertEquals("fr", translator.detectBlockLanguage("Bonsoir", "es", "fr"))
        assertEquals("en", translator.detectBlockLanguage("Hello", "ko", "ko"))
        assertEquals("zh", translator.detectBlockLanguage("你好吗", "en", null))
    }
}
