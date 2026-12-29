package com.shinku.reader.ui.reader.viewer

internal data class OverlayBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2

    fun contains(other: OverlayBox): Boolean = other.width > 0f && other.height > 0f &&
        other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom

    fun intersect(other: OverlayBox): OverlayBox? = OverlayBox(
        maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom),
    ).takeIf { it.width > 0 && it.height > 0 }

    fun overlap(other: OverlayBox): Float {
        val common = intersect(other) ?: return 0f
        return common.width * common.height / minOf(width * height, other.width * other.height)
    }

    fun replacedBy(area: OverlayBox, sameDialogue: Boolean): Boolean {
        val common = intersect(area) ?: return false
        return if (sameDialogue) overlap(area) >= 0.5f else common.width * common.height >= width * height * 0.6f
    }

    fun relativeTo(parent: OverlayBox) = OverlayBox(
        (left - parent.left) / parent.width,
        (top - parent.top) / parent.height,
        (right - parent.left) / parent.width,
        (bottom - parent.top) / parent.height,
    )

    fun within(parent: OverlayBox) = OverlayBox(
        parent.left + left * parent.width,
        parent.top + top * parent.height,
        parent.left + right * parent.width,
        parent.top + bottom * parent.height,
    )

    fun rotate(turn: Int) = when (turn) {
        1 -> OverlayBox(1 - bottom, left, 1 - top, right)
        -1 -> OverlayBox(top, 1 - right, bottom, 1 - left)
        else -> this
    }

    companion object {
        val FULL = OverlayBox(0f, 0f, 1f, 1f)
        fun half(right: Boolean) = if (right) OverlayBox(0.5f, 0f, 1f, 1f) else OverlayBox(0f, 0f, 0.5f, 1f)

        fun panel(left: Float, top: Float, right: Float, bottom: Float, width: Int, height: Int): OverlayBox {
            val padX = minOf((right - left) * 0.008f, 6f)
            val padY = minOf((bottom - top) * 0.008f, 6f)
            return OverlayBox(
                (left - padX).toInt().coerceAtLeast(0).toFloat() / width,
                (top - padY).toInt().coerceAtLeast(0).toFloat() / height,
                (right + padX).toInt().coerceAtMost(width).toFloat() / width,
                (bottom + padY).toInt().coerceAtMost(height).toFloat() / height,
            )
        }
    }
}

internal data class TranslationProjection(
    val source: OverlayBox = OverlayBox.FULL,
    val destination: OverlayBox = OverlayBox.FULL,
    val turn: Int = 0,
) {
    fun project(box: OverlayBox): OverlayBox? = box.intersect(source)?.relativeTo(source)?.rotate(turn)?.within(destination)

    fun projectText(box: OverlayBox): OverlayBox? {
        if (box.centerX < source.left || box.centerX >= source.right || box.centerY < source.top || box.centerY >= source.bottom) return null
        return project(box)
    }

    fun original(box: OverlayBox): OverlayBox? = box.intersect(destination)?.relativeTo(destination)?.rotate(-turn)?.within(source)

    companion object {
        fun stacked(rightFirst: Boolean): List<TranslationProjection> = listOf(
            TranslationProjection(OverlayBox.half(rightFirst), OverlayBox(0f, 0f, 1f, 0.5f)),
            TranslationProjection(OverlayBox.half(!rightFirst), OverlayBox(0f, 0.5f, 1f, 1f)),
        )

        fun spread(firstWidth: Int, firstHeight: Int, secondWidth: Int, secondHeight: Int, gap: Int, leftToRight: Boolean): List<TranslationProjection> {
            val width = (firstWidth + secondWidth + gap).toFloat()
            val height = maxOf(firstHeight, secondHeight)
            fun projectPage(pageWidth: Int, pageHeight: Int, left: Boolean): TranslationProjection {
                val offset = if (left) 0f else width - pageWidth
                val top = ((height - pageHeight) / 2).toFloat()
                return TranslationProjection(destination = OverlayBox(offset / width, top / height, (offset + pageWidth) / width, (top + pageHeight) / height))
            }
            return listOf(projectPage(firstWidth, firstHeight, leftToRight), projectPage(secondWidth, secondHeight, !leftToRight))
        }
    }
}

internal data class TranslationProjectionPage(
    val page: com.shinku.reader.ui.reader.model.ReaderPage,
    val projection: TranslationProjection = TranslationProjection(),
)

internal const val HORIZONTAL_MASK_PADDING = 0.18f
internal const val VERTICAL_MASK_PADDING = 0.15f

internal fun fitTranslationMasks(text: List<OverlayBox>, bubbles: List<OverlayBox>): List<OverlayBox> {
    fun boundary(start: Float, end: Float, otherStart: Float, otherEnd: Float, textEnd: Float, nextTextStart: Float): Float {
        val overlapStart = maxOf(start, otherStart)
        val overlapEnd = minOf(end, otherEnd)
        val ideal = (textEnd + nextTextStart) / 2
        if (textEnd <= nextTextStart && textEnd > start && nextTextStart < otherEnd) {
            return ideal.coerceIn(overlapStart, overlapEnd)
        }
        val inset = (overlapEnd - overlapStart) * 0.2f
        return ideal.coerceIn(overlapStart + inset, overlapEnd - inset)
    }

    val masks = bubbles.mapIndexed { index, bubble ->
        val words = text[index]
        val horizontal = words.width * HORIZONTAL_MASK_PADDING
        val vertical = words.height * VERTICAL_MASK_PADDING
        val limit = OverlayBox(words.left - horizontal, words.top - vertical, words.right + horizontal, words.bottom + vertical)
        if (bubble.contains(words)) bubble.intersect(limit) ?: words else words
    }.toMutableList()
    for (first in masks.indices) {
        for (second in first + 1 until masks.size) {
            if (masks[first].intersect(masks[second]) == null) continue
            val one = text[first]
            val two = text[second]
            val horizontal = kotlin.math.abs(one.centerX - two.centerX) / (one.width + two.width) >
                kotlin.math.abs(one.centerY - two.centerY) / (one.height + two.height)
            val swap = if (horizontal) one.centerX > two.centerX else one.centerY > two.centerY
            val before = if (swap) second else first
            val after = if (swap) first else second
            val leading = masks[before]
            val trailing = masks[after]
            if (horizontal) {
                val edge = boundary(leading.left, leading.right, trailing.left, trailing.right, text[before].right, text[after].left)
                masks[before] = leading.copy(right = edge)
                masks[after] = trailing.copy(left = edge)
            } else {
                val edge = boundary(leading.top, leading.bottom, trailing.top, trailing.bottom, text[before].bottom, text[after].top)
                masks[before] = leading.copy(bottom = edge)
                masks[after] = trailing.copy(top = edge)
            }
        }
    }
    return masks
}
