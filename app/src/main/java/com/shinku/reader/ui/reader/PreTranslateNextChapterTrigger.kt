package com.shinku.reader.ui.reader

import kotlin.math.floor

internal object PreTranslateNextChapterTrigger {
    fun scrollProgress(index: Int, count: Int, top: Int, height: Int, viewport: Int): Float? {
        if (index !in 0 until count || height <= 0 || viewport <= 0) return null
        val fraction = if (count == 1 && height > viewport) {
            -top.toFloat() / (height - viewport)
        } else {
            (viewport - top).toFloat() / height
        }
        return (index + fraction.coerceIn(0f, 1f)) / count
    }

    fun <Page> canLoadPages(
        isLocal: Boolean,
        isDownloaded: Boolean,
        pages: List<Page>?,
        cached: (Page) -> Boolean,
    ): Boolean = isLocal || isDownloaded || (!pages.isNullOrEmpty() && pages.all(cached))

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
        if (pageIndex == 0 || thresholdPercent >= 100) return false

        val remainingPages = totalPages - 1 - pageIndex
        val endDistance = floor(totalPages * (1f - threshold)).toInt().coerceAtLeast(1)
        return remainingPages <= endDistance
    }
}
