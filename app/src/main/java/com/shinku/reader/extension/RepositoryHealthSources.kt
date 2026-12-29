package com.shinku.reader.extension

import com.shinku.reader.extension.model.Extension

internal fun List<Extension.Available>.sourcesForHealth(
    enabledLanguages: Set<String>,
    installedIds: Set<Long>,
    showNsfw: Boolean,
): List<Extension.Available.Source> = asSequence()
    .filter { showNsfw || !it.isNsfw }
    .flatMap { it.sources.asSequence() }
    .filter { it.baseUrl.isNotBlank() && (it.id in installedIds || it.lang in enabledLanguages) }
    .toList()
