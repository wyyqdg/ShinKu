package com.shinku.reader.domain.source.interactor

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.util.Collections
import kotlin.math.roundToInt

private const val MIN_OWN_ENGINE_QUALITY = 6

class TextRecognitionInteractor {

    private enum class OcrScript { LATIN, JAPANESE, CHINESE, KOREAN }

    private val latinRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val japaneseRecognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    private val chineseRecognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val koreanRecognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())

    private val recognitionCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<TextRecognitionResult>>(40, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TextRecognitionResult>>?): Boolean = size > 40
        },
    )

    suspend fun recognizeText(
        bitmap: Bitmap,
        sourceLanguage: String = "Auto-Detect",
        imageIdentity: String? = null,
    ): List<TextRecognitionResult> = coroutineScope {
        val normalizedLang = sourceLanguage.trim().lowercase()
        val cacheIdentity = imageIdentity?.takeIf { it.isNotBlank() } ?: bitmapFingerprint(bitmap)
        val cacheKey = "$cacheIdentity:$normalizedLang"
        recognitionCache[cacheKey]?.let { return@coroutineScope it }

        val results = if (shouldTile(bitmap)) {
            recognizeTiled(bitmap, normalizedLang)
        } else {
            val direct = recognizeBitmapContent(bitmap, normalizedLang)
            if (direct.isNotEmpty()) {
                direct
            } else {
                recognizeScaledFallback(bitmap, normalizedLang)
            }
        }
        val cleanedResults = results.mapNotNull { result ->
            val cleaned = OcrWatermarkFilter.cleanText(result.text)
            if (cleaned.isEmpty()) null else result.copy(text = cleaned)
        }

        if (cleanedResults.isNotEmpty()) {
            recognitionCache[cacheKey] = cleanedResults
        }
        cleanedResults
    }

    private suspend fun recognizeBitmapContent(
        bitmap: Bitmap,
        normalizedLang: String,
    ): List<TextRecognitionResult> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val requested = requestedScript(normalizedLang)
        if (requested != null) {
            val ownRaw = runRecognizer(image, recognizerFor(requested))
            val ownResults = mergeBlocks(ownRaw, bitmap)
            if (ownResults.qualityScore() >= MIN_OWN_ENGINE_QUALITY) {
                return ownResults
            }
            val allRaw = recognizeAllRaw(image).toMutableMap()
            allRaw[requested] = ownRaw
            val merged = allRaw.mapValues { mergeBlocks(it.value, bitmap) }.toMutableMap()
            merged[requested] = ownResults
            val selected = selectBestResults(merged)
            if (selected.isNotEmpty()) return selected
            return fallbackRawResults(allRaw)
        }

        val allRaw = recognizeAllRaw(image)
        val selected = selectBestResults(allRaw.mapValues { mergeBlocks(it.value, bitmap) })
        return selected.ifEmpty { fallbackRawResults(allRaw) }
    }

    private suspend fun recognizeAllRaw(
        image: InputImage,
    ): Map<OcrScript, List<Text.TextBlock>> = coroutineScope {
        val jobs = OcrScript.entries.map { script ->
            script to async { runRecognizer(image, recognizerFor(script)) }
        }
        jobs.associate { (script, job) ->
            script to job.await()
        }
    }

    private fun shouldTile(bitmap: Bitmap): Boolean =
        bitmap.height > 2600 && bitmap.height > bitmap.width * 1.35f

    private suspend fun recognizeTiled(
        bitmap: Bitmap,
        normalizedLang: String,
    ): List<TextRecognitionResult> {
        val tileHeight = 2000
        val overlap = 220
        val step = (tileHeight - overlap).coerceAtLeast(1)
        val results = mutableListOf<TextRecognitionResult>()
        var startY = 0
        while (startY < bitmap.height) {
            val height = minOf(tileHeight, bitmap.height - startY)
            if (height <= 0) break
            val tile = Bitmap.createBitmap(bitmap, 0, startY, bitmap.width, height)
            try {
                val tileResults = recognizeBitmapContent(tile, normalizedLang)
                tileResults.forEach { result ->
                    val shifted = result.boundingBox?.let { box ->
                        Rect(box).apply { offset(0, startY) }
                    }
                    results.add(TextRecognitionResult(result.text, shifted))
                }
            } finally {
                if (tile !== bitmap) tile.recycle()
            }
            if (startY + height >= bitmap.height) break
            startY += step
        }
        return dedupeOverlappingResults(results)
    }

    private suspend fun recognizeScaledFallback(
        bitmap: Bitmap,
        normalizedLang: String,
    ): List<TextRecognitionResult> {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return emptyList()
        val maxDim = maxOf(width, height)
        val minDim = minOf(width, height)
        val scale = when {
            maxDim > 3200 -> 2400f / maxDim
            maxDim < 1600 -> 2f
            minDim < 600 -> 1.5f
            else -> return emptyList()
        }
        if (scale <= 0f || scale in 0.99f..1.01f) return emptyList()
        val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
        try {
            val results = recognizeBitmapContent(scaled, normalizedLang)
            val scaleX = width.toFloat() / scaledWidth
            val scaleY = height.toFloat() / scaledHeight
            return results.map { result ->
                val box = result.boundingBox?.let { rect ->
                    Rect(
                        (rect.left * scaleX).roundToInt().coerceIn(0, width),
                        (rect.top * scaleY).roundToInt().coerceIn(0, height),
                        (rect.right * scaleX).roundToInt().coerceIn(0, width),
                        (rect.bottom * scaleY).roundToInt().coerceIn(0, height),
                    )
                }
                TextRecognitionResult(result.text, box)
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun fallbackRawResults(
        rawByScript: Map<OcrScript, List<Text.TextBlock>>,
    ): List<TextRecognitionResult> {
        val candidates = rawByScript.values.flatten().mapNotNull { block ->
            val text = block.text.ifBlank { block.lines.joinToString(" ") { it.text } }.trim()
            if (text.isBlank() || text.none { it.isLetterOrDigit() }) return@mapNotNull null
            val box = block.boundingBox?.let { Rect(it) } ?: blockLinesBox(block) ?: return@mapNotNull null
            if (box.width() <= 0 || box.height() <= 0) return@mapNotNull null
            val cleaned = OcrWatermarkFilter.cleanText(cleanOcrBlockText(text))
            if (cleaned.isEmpty()) return@mapNotNull null
            TextRecognitionResult(cleaned, box)
        }
        if (candidates.isEmpty()) return emptyList()
        return dedupeOverlappingResults(candidates).sortedWith(
            compareBy<TextRecognitionResult> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE },
        )
    }

    private fun blockLinesBox(block: Text.TextBlock): Rect? {
        val boxes = block.lines.mapNotNull { it.boundingBox }
        if (boxes.isEmpty()) return null
        var left = boxes.first().left
        var top = boxes.first().top
        var right = boxes.first().right
        var bottom = boxes.first().bottom
        for (box in boxes.drop(1)) {
            left = minOf(left, box.left)
            top = minOf(top, box.top)
            right = maxOf(right, box.right)
            bottom = maxOf(bottom, box.bottom)
        }
        return Rect(left, top, right, bottom)
    }

    private fun dedupeOverlappingResults(results: List<TextRecognitionResult>): List<TextRecognitionResult> {
        val sorted = results.sortedWith(
            compareByDescending<TextRecognitionResult> { textQualityScore(it.text) }
                .thenByDescending { it.boundingBox?.let { box -> box.width() * box.height() } ?: 0 },
        )
        val kept = mutableListOf<TextRecognitionResult>()
        for (candidate in sorted) {
            if (kept.none { overlapRatio(candidate.boundingBox, it.boundingBox) > 0.35f }) {
                kept.add(candidate)
            }
        }
        return kept
    }

    private suspend fun runRecognizer(image: InputImage, recognizer: TextRecognizer): List<Text.TextBlock> =
        runCatching { recognizer.process(image).await().textBlocks }.getOrDefault(emptyList())

    private fun requestedScript(normalizedLang: String): OcrScript? = when (normalizedLang) {
        "japanese", "ja" -> OcrScript.JAPANESE
        "korean", "ko" -> OcrScript.KOREAN
        "chinese", "zh", "chinese (simplified)", "chinese (traditional)" -> OcrScript.CHINESE
        "english", "en", "spanish", "es", "french", "fr", "german", "de", "italian", "it",
        "portuguese", "pt", "indonesian", "id", "tagalog", "tl",
        -> OcrScript.LATIN
        else -> null
    }

    private fun recognizerFor(script: OcrScript): TextRecognizer = when (script) {
        OcrScript.LATIN -> latinRecognizer
        OcrScript.JAPANESE -> japaneseRecognizer
        OcrScript.CHINESE -> chineseRecognizer
        OcrScript.KOREAN -> koreanRecognizer
    }

    private fun mergeBlocks(blocks: List<Text.TextBlock>, bitmap: Bitmap): List<TextRecognitionResult> {
        val filteredBlocks = blocks.filter { block ->
            val box = block.boundingBox ?: return@filter false
            isLikelyValidMangaText(block.text, box, bitmap.width, bitmap.height)
        }

        val uniqueBlocks = mutableListOf<Text.TextBlock>()
        for (block in filteredBlocks) {
            var isDuplicate = false
            var duplicateIndexToReplace = -1

            for (idx in uniqueBlocks.indices) {
                val existing = uniqueBlocks[idx]
                val overlap = overlapRatio(existing.boundingBox, block.boundingBox)
                if (overlap > 0.35f) {
                    isDuplicate = true
                    if (textQualityScore(block.text) > textQualityScore(existing.text)) {
                        duplicateIndexToReplace = idx
                    }
                    break
                } else if ((existing.boundingBox == null || block.boundingBox == null) && existing.text == block.text) {
                    isDuplicate = true
                    break
                }
            }

            if (duplicateIndexToReplace != -1) {
                uniqueBlocks[duplicateIndexToReplace] = block
            } else if (!isDuplicate) {
                uniqueBlocks.add(block)
            }
        }

        val mergedResults = mutableListOf<TextRecognitionResult>()
        val visited = BooleanArray(uniqueBlocks.size)

        for (i in uniqueBlocks.indices) {
            if (visited[i]) continue
            visited[i] = true
            val currentBox = uniqueBlocks[i].boundingBox?.let { Rect(it) } ?: Rect(0, 0, 0, 0)
            val cluster = mutableListOf(i)

            var expanded = true
            while (expanded) {
                expanded = false
                for (j in uniqueBlocks.indices) {
                    if (visited[j]) continue
                    val targetBox = uniqueBlocks[j].boundingBox ?: continue

                    val horizontalDist = maxOf(0, maxOf(currentBox.left - targetBox.right, targetBox.left - currentBox.right))
                    val verticalDist = maxOf(0, maxOf(currentBox.top - targetBox.bottom, targetBox.top - currentBox.bottom))

                    val isVerticalBubble = currentBox.height() > currentBox.width() * 1.15f ||
                        targetBox.height() > targetBox.width() * 1.15f

                    val charScale = if (isVerticalBubble) {
                        maxOf(currentBox.width(), targetBox.width()).coerceAtLeast(18)
                    } else {
                        maxOf(currentBox.height(), targetBox.height()).coerceAtLeast(18)
                    }

                    val maxHorizThreshold = if (isVerticalBubble) {
                        (charScale * 1.75f).toInt().coerceIn(24, 130)
                    } else {
                        (charScale * 1.15f).toInt().coerceIn(20, 90)
                    }
                    val maxVertThreshold = if (isVerticalBubble) {
                        (charScale * 1.0f).toInt().coerceIn(18, 80)
                    } else {
                        (charScale * 1.65f).toInt().coerceIn(24, 120)
                    }

                    if (horizontalDist <= maxHorizThreshold && verticalDist <= maxVertThreshold) {
                        visited[j] = true
                        cluster.add(j)
                        currentBox.set(
                            minOf(currentBox.left, targetBox.left),
                            minOf(currentBox.top, targetBox.top),
                            maxOf(currentBox.right, targetBox.right),
                            maxOf(currentBox.bottom, targetBox.bottom),
                        )
                        expanded = true
                    }
                }
            }

            val isVerticalLayout = currentBox.height() > currentBox.width() * 1.15f &&
                cluster.any { containsCjkCharacters(uniqueBlocks[it].text) }

            val sortedClusterIndices = cluster.sortedWith { idx1, idx2 ->
                val box1 = uniqueBlocks[idx1].boundingBox ?: Rect()
                val box2 = uniqueBlocks[idx2].boundingBox ?: Rect()
                if (isVerticalLayout) {
                    val xDiff = box2.centerX() - box1.centerX()
                    if (kotlin.math.abs(xDiff) > 12) xDiff.compareTo(0) else box1.top.compareTo(box2.top)
                } else {
                    val yDiff = box1.centerY() - box2.centerY()
                    if (kotlin.math.abs(yDiff) > 12) yDiff.compareTo(0) else box1.left.compareTo(box2.left)
                }
            }

            val mergedText = sortedClusterIndices
                .map { cleanOcrBlockText(uniqueBlocks[it].text) }
                .filter { it.isNotEmpty() }
                .joinToString(if (isVerticalLayout) "" else " ")
                .trim()
            val cleanedMergedText = OcrWatermarkFilter.cleanText(mergedText)

            if (
                cleanedMergedText.isNotEmpty() &&
                isLikelyValidMangaText(cleanedMergedText, currentBox, bitmap.width, bitmap.height)
            ) {
                mergedResults.add(TextRecognitionResult(text = cleanedMergedText, boundingBox = currentBox))
            }
        }
        return mergedResults
    }

    private fun selectBestResults(perEngine: Map<OcrScript, List<TextRecognitionResult>>): List<TextRecognitionResult> {
        val primary = perEngine.entries
            .filter { it.value.isNotEmpty() }
            .maxWithOrNull(
                compareBy<Map.Entry<OcrScript, List<TextRecognitionResult>>> { it.value.qualityScore() }
                    .thenBy { if (it.key == OcrScript.LATIN) 1 else 0 },
            ) ?: return emptyList()
        if (primary.value.qualityScore() <= 0) return emptyList()

        val merged = primary.value.toMutableList()
        for ((script, results) in perEngine) {
            if (script == primary.key) continue
            for (candidate in results) {
                if (!isExtraCandidate(candidate, script)) continue
                if (merged.any { overlapRatio(candidate.boundingBox, it.boundingBox) > 0.35f }) continue
                merged.add(candidate)
            }
        }
        return merged.sortedWith(
            compareBy<TextRecognitionResult> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE },
        )
    }

    private fun isExtraCandidate(result: TextRecognitionResult, script: OcrScript): Boolean = when (script) {
        OcrScript.LATIN -> countLatinLetters(result.text) >= 4 && countCjkCharacters(result.text) == 0
        OcrScript.JAPANESE -> result.text.count { isKana(it) || isHan(it) } >= 3
        OcrScript.CHINESE -> result.text.count { isHan(it) } >= 3
        OcrScript.KOREAN -> result.text.count { isHangul(it) } >= 3
    }

    private fun overlapRatio(first: Rect?, second: Rect?): Float {
        if (first == null || second == null) return 0f
        val left = maxOf(first.left, second.left)
        val top = maxOf(first.top, second.top)
        val right = minOf(first.right, second.right)
        val bottom = minOf(first.bottom, second.bottom)
        if (left >= right || top >= bottom) return 0f
        val intersectionArea = (right - left) * (bottom - top)
        val minArea = minOf(first.width() * first.height(), second.width() * second.height())
        return if (minArea > 0) intersectionArea.toFloat() / minArea.toFloat() else 0f
    }

    private fun List<TextRecognitionResult>.qualityScore(): Int = sumOf { textQualityScore(it.text) }

    private fun bitmapFingerprint(bitmap: Bitmap): String {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return "empty"
        var hash = 1125899906842597L
        hash = hash * 31 + width
        hash = hash * 31 + height
        val grid = 24
        val stepX = (width / grid).coerceAtLeast(1)
        val stepY = (height / grid).coerceAtLeast(1)
        for (gy in 0 until grid) {
            val y = (gy * stepY + stepY / 2).coerceIn(0, height - 1)
            for (gx in 0 until grid) {
                val x = (gx * stepX + stepX / 2).coerceIn(0, width - 1)
                hash = hash * 31 + bitmap.getPixel(x, y).toLong()
            }
        }
        return "${width}x$height:${java.lang.Long.toHexString(hash)}"
    }

    private fun cleanOcrBlockText(raw: String): String {
        return raw
            .replace("\r\n", " ")
            .replace("\n", " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private fun isHangul(ch: Char): Boolean {
        val code = ch.code
        return code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F
    }

    private fun isKana(ch: Char): Boolean = ch.code in 0x3040..0x30FF

    private fun isHan(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
    }

    private fun isCjkChar(ch: Char): Boolean = isHangul(ch) || isKana(ch) || isHan(ch)

    private fun countCjkCharacters(text: String): Int = text.count(::isCjkChar)

    private fun containsCjkCharacters(text: String): Boolean = countCjkCharacters(text) > 0

    private fun countLatinLetters(text: String): Int = text.count { it.isLetter() && !isCjkChar(it) }

    private fun textQualityScore(text: String): Int {
        var score = 0
        for (ch in text) {
            when {
                isCjkChar(ch) -> score += 3
                ch.isLetter() -> score += 2
                ch.isDigit() -> score += 1
            }
        }
        return score
    }

    private fun isLikelyValidMangaText(
        text: String,
        box: Rect,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (OcrWatermarkFilter.isLikelyWatermark(trimmed)) return false

        val w = box.width()
        val h = box.height()
        val minTextSize = (minOf(bitmapWidth, bitmapHeight) / 90).coerceIn(8, 14)
        if (w < minTextSize || h < minTextSize) return false

        if (bitmapWidth > 0 && bitmapHeight > 0) {
            if (w > bitmapWidth * 0.92f && h < 22) return false
            if (h > bitmapHeight * 0.92f && w < 22) return false
        }

        if (Regex("""^[|/\\1Il!.\-_~+=*:;,?'"`()\[\]{}\s0-9]+$""").matches(trimmed)) {
            return false
        }

        val cjkCount = countCjkCharacters(trimmed)
        if (cjkCount > 0) {
            return true
        }

        return countLatinLetters(trimmed) >= 2
    }

    data class TextRecognitionResult(
        val text: String,
        val boundingBox: Rect?,
    )
}
