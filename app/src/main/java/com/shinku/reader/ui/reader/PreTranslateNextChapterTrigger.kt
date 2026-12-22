package com.shinku.reader.ui.reader

import kotlin.math.floor

internal object PreTranslateNextChapterTrigger {
    fun shouldTrigger(
        pageIndex: Int,
        totalPages: Int,
        readingProgress: Float?,
        thresholdPercent: Int,
        continuousScroll: Boolean,
    ): Boolean {
        if (totalPages <= 0 || pageIndex !in 0 until totalPages) return false
        val threshold = thresholdPercent.coerceIn(1, 100) / 100f
        if (continuousScroll) {
            val progress = readingProgress?.coerceIn(0f, 1f) ?: return false
            return progress >= threshold
        }

        val pageProgress = readingProgress?.coerceIn(0f, 1f)
            ?: ((pageIndex + 1).toFloat() / totalPages).coerceIn(0f, 1f)
        if (pageProgress >= threshold) return true

        val remainingPages = totalPages - 1 - pageIndex
        val endDistance = floor(totalPages * (1f - threshold)).toInt().coerceAtLeast(1)
        return remainingPages <= endDistance
    }
}
