package com.shinku.reader.domain.source.interactor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object ShortReplyBubbles {
    private const val MAX_EDGE = 512
    private const val MAX_CROPS = 6

    fun uncovered(bitmap: Bitmap, recognized: List<Rect>): List<Rect> {
        if (bitmap.width < 64 || bitmap.height < 48) return emptyList()
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt()
        val height = (bitmap.height * scale).roundToInt()
        if (width < 16 || height < 16) return emptyList()
        val pixels = IntArray(width * height)
        val sample = Bitmap.createScaledBitmap(bitmap, width, height, true)
        try {
            sample.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            if (sample !== bitmap) sample.recycle()
        }
        val bright = BooleanArray(pixels.size) { index ->
            val color = pixels[index]
            Color.alpha(color) >= 220 && minOf(Color.red(color), Color.green(color), Color.blue(color)) >= 210
        }
        val queue = IntArray(pixels.size)
        val candidates = mutableListOf<Rect>()
        val scaleX = bitmap.width.toFloat() / width
        val scaleY = bitmap.height.toFloat() / height
        var tail = 0
        fun enqueue(index: Int) {
            if (!bright[index]) return
            bright[index] = false
            queue[tail++] = index
        }
        for (start in bright.indices) {
            if (!bright[start]) continue
            var head = 0
            tail = 0
            enqueue(start)
            var left = width
            var right = 0
            var top = height
            var bottom = 0
            while (head < tail) {
                val index = queue[head++]
                val column = index % width
                val row = index / width
                left = minOf(left, column)
                right = maxOf(right, column + 1)
                top = minOf(top, row)
                bottom = maxOf(bottom, row + 1)
                if (column > 0) enqueue(index - 1)
                if (column + 1 < width) enqueue(index + 1)
                if (row > 0) enqueue(index - width)
                if (row + 1 < height) enqueue(index + width)
            }
            if (left == 0 || top == 0 || right == width || bottom == height) continue
            val span = right - left
            val rise = bottom - top
            if (span !in maxOf(12, width / 12)..width * 2 / 3 || rise !in 10..height * 2 / 3) continue
            if (span * 2 < rise || span > rise * 5 || tail * 2 < span * rise) continue
            val ink = textBounds(pixels, width, Rect(left, top, right, bottom)) ?: continue
            val region = Rect(
                (ink.left * scaleX).toInt(),
                (ink.top * scaleY).toInt(),
                ceil(ink.right * scaleX).toInt().coerceAtMost(bitmap.width),
                ceil(ink.bottom * scaleY).toInt().coerceAtMost(bitmap.height),
            )
            if (recognized.any { Rect.intersects(it, region) }) continue
            if (candidates.any { Rect.intersects(it, region) }) continue
            candidates.add(region)
            if (candidates.size == MAX_CROPS) break
        }
        return candidates
    }

    private fun textBounds(pixels: IntArray, stride: Int, bubble: Rect): Rect? {
        val width = bubble.width()
        val height = bubble.height()
        val center = Rect(bubble).apply { inset(width / 6, height * 3 / 10) }
        val ink = Rect()
        var count = 0
        for (row in center.top until center.bottom) {
            for (column in center.left until center.right) {
                val color = pixels[row * stride + column]
                if (Color.alpha(color) < 200 || Color.red(color) + Color.green(color) + Color.blue(color) > 480) continue
                ink.union(column, row, column + 1, row + 1)
                count++
            }
        }
        if (count < 6 || count * 5 > width * height || ink.width() < width / 6 || ink.height() < 3) return null
        if (ink.height() * 2 > height || ink.width() > ink.height() * 9) return null
        ink.inset(-maxOf(1, width / 12), -maxOf(1, height / 24))
        return ink
    }
}
