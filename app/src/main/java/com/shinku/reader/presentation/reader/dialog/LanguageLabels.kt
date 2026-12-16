package com.shinku.reader.presentation.reader.dialog

import androidx.compose.runtime.Composable
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.i18n.stringResource

@Composable
internal fun localizedLanguageLabel(language: String): String = when (language) {
    "Auto-Detect" -> stringResource(MR.strings.lang_auto_detect)
    "English" -> stringResource(MR.strings.lang_english)
    "Japanese" -> stringResource(MR.strings.lang_japanese)
    "Chinese" -> stringResource(MR.strings.lang_chinese)
    "Chinese (Simplified)" -> stringResource(MR.strings.lang_chinese_simplified)
    "Chinese (Traditional)" -> stringResource(MR.strings.lang_chinese_traditional)
    "Korean" -> stringResource(MR.strings.lang_korean)
    "Spanish" -> stringResource(MR.strings.lang_spanish)
    "French" -> stringResource(MR.strings.lang_french)
    "German" -> stringResource(MR.strings.lang_german)
    "Portuguese" -> stringResource(MR.strings.lang_portuguese)
    "Italian" -> stringResource(MR.strings.lang_italian)
    "Russian" -> stringResource(MR.strings.lang_russian)
    "Indonesian" -> stringResource(MR.strings.lang_indonesian)
    "Vietnamese" -> stringResource(MR.strings.lang_vietnamese)
    "Thai" -> stringResource(MR.strings.lang_thai)
    "Tagalog" -> stringResource(MR.strings.lang_tagalog)
    "Arabic" -> stringResource(MR.strings.lang_arabic)
    else -> language
}
