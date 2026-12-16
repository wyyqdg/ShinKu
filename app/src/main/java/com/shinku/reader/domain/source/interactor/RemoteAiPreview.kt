package com.shinku.reader.domain.source.interactor

import android.app.Application
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.i18n.MR
import dev.icerock.moko.resources.StringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun localizedPreviewString(resource: StringResource, fallback: String, vararg args: Any): String {
    val context = runCatching { Injekt.get<Application>() }.getOrNull()
    if (context != null) {
        runCatching { context.stringResource(resource, *args) }.getOrNull()?.let { return it }
    }
    return if (args.isEmpty()) fallback else runCatching { String.format(fallback, *args) }.getOrDefault(fallback)
}

internal fun localizedPreviewLanguage(language: String): String {
    val resource = when (language) {
        "Auto-Detect" -> MR.strings.lang_auto_detect
        "English" -> MR.strings.lang_english
        "Japanese" -> MR.strings.lang_japanese
        "Chinese" -> MR.strings.lang_chinese
        "Chinese (Simplified)" -> MR.strings.lang_chinese_simplified
        "Chinese (Traditional)" -> MR.strings.lang_chinese_traditional
        "Korean" -> MR.strings.lang_korean
        "Spanish" -> MR.strings.lang_spanish
        "French" -> MR.strings.lang_french
        "German" -> MR.strings.lang_german
        "Portuguese" -> MR.strings.lang_portuguese
        "Italian" -> MR.strings.lang_italian
        "Russian" -> MR.strings.lang_russian
        "Indonesian" -> MR.strings.lang_indonesian
        "Vietnamese" -> MR.strings.lang_vietnamese
        "Thai" -> MR.strings.lang_thai
        "Tagalog" -> MR.strings.lang_tagalog
        "Arabic" -> MR.strings.lang_arabic
        else -> return language
    }
    return localizedPreviewString(resource, language)
}
