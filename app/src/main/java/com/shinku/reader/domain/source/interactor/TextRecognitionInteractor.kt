package com.shinku.reader.domain.source.interactor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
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

    internal data class RecognizedPage(val blocks: List<TextRecognitionResult>, val complete: Boolean)

    private class RecognitionPass(private val process: suspend (TextRecognizer, InputImage) -> List<Text.TextBlock>) {
        @Volatile
        var complete = true
            private set

        suspend fun runRecognizer(image: InputImage, recognizer: TextRecognizer): List<Text.TextBlock> = try {
            process(recognizer, image)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            complete = false
            emptyList()
        }
    }

    suspend fun recognizeText(
        bitmap: Bitmap,
        sourceLanguage: String = "Auto-Detect",
        imageIdentity: String? = null,
    ): List<TextRecognitionResult> = recognizePage(bitmap, sourceLanguage, imageIdentity).blocks

    internal suspend fun recognizePage(
        bitmap: Bitmap,
        sourceLanguage: String,
        imageIdentity: String?,
        process: suspend (TextRecognizer, InputImage) -> List<Text.TextBlock> = { recognizer, image -> recognizer.process(image).await().textBlocks },
    ): RecognizedPage {
        val normalizedLang = sourceLanguage.trim().lowercase()
        val cacheIdentity = imageIdentity?.takeIf { it.isNotBlank() } ?: bitmapFingerprint(bitmap)
        val cacheKey = "$cacheIdentity:$normalizedLang"
        recognitionCache[cacheKey]?.let { return RecognizedPage(it, complete = true) }
        val pass = RecognitionPass(process)
        val results = if (shouldTile(bitmap)) {
            pass.recognizeTiled(bitmap, normalizedLang)
        } else {
            pass.recognizeRegion(bitmap, normalizedLang)
        }
        val cleanedResults = results.mapNotNull { result ->
            val cleaned = OcrWatermarkFilter.cleanText(result.text)
            if (cleaned.isEmpty()) null else result.copy(text = cleaned)
        }

        if (pass.complete && cleanedResults.isNotEmpty()) {
            recognitionCache[cacheKey] = cleanedResults
        }
        return RecognizedPage(cleanedResults, pass.complete)
    }

    private suspend fun RecognitionPass.recognizeRegion(bitmap: Bitmap, normalizedLang: String): List<TextRecognitionResult> {
        val direct = recognizeBitmapContent(bitmap, normalizedLang)
        if (direct.size > 2 || (direct.isNotEmpty() && bitmap.width >= 1400)) return direct
        val script = requestedScript(normalizedLang) ?: direct.joinToString { it.text }.let { text ->
            when {
                text.any(::isHangul) -> OcrScript.KOREAN
                text.any(::isKana) -> OcrScript.JAPANESE
                text.any(::isHan) -> OcrScript.CHINESE
                else -> null
            }
        }
        val scaled = recognizeScaledFallback(bitmap, normalizedLang, script)
        if (direct.isEmpty()) return scaled
        val additional = scaled.filter { extra ->
            direct.none { overlapRatio(extra.boundingBox, it.boundingBox) > 0.35f }
        }
        return (direct + additional).sortedBy { it.boundingBox?.top }
    }

    private suspend fun RecognitionPass.recognizeBitmapContent(
        bitmap: Bitmap,
        normalizedLang: String,
    ): List<TextRecognitionResult> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val requested = requestedScript(normalizedLang)
        if (requested != null) {
            val ownRaw = runRecognizer(image, recognizerFor(requested))
            val ownResults = mergeBlocks(ownRaw, bitmap, requested)
            if (ownResults.qualityScore() >= MIN_OWN_ENGINE_QUALITY) {
                return ownResults
            }
            val allRaw = recognizeAllRaw(image, requested, ownRaw)
            val merged = allRaw.mapValues { (script, blocks) ->
                if (script == requested) ownResults else mergeBlocks(blocks, bitmap, script)
            }
            val selected = selectBestResults(merged)
            if (selected.isNotEmpty()) return selected
            return fallbackRawResults(allRaw)
        }

        val allRaw = recognizeAllRaw(image)
        val selected = selectBestResults(allRaw.mapValues { (script, blocks) -> mergeBlocks(blocks, bitmap, script) })
        return selected.ifEmpty { fallbackRawResults(allRaw) }
    }

    private suspend fun RecognitionPass.recognizeAllRaw(
        image: InputImage,
        recognized: OcrScript? = null,
        existing: List<Text.TextBlock> = emptyList(),
    ): Map<OcrScript, List<Text.TextBlock>> = coroutineScope {
        val jobs = OcrScript.entries.map { script ->
            script to async { if (script == recognized) existing else runRecognizer(image, recognizerFor(script)) }
        }
        jobs.associate { (script, job) ->
            script to job.await()
        }
    }

    private fun shouldTile(bitmap: Bitmap): Boolean =
        bitmap.height > 2600 && bitmap.height > bitmap.width * 1.35f

    private suspend fun RecognitionPass.recognizeTiled(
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
                val tileResults = recognizeRegion(tile, normalizedLang)
                tileResults.forEach { result ->
                    val shifted = result.boundingBox?.let { box ->
                        Rect(box).apply { offset(0, startY) }
                    }
                    results.add(result.copy(boundingBox = shifted))
                }
            } finally {
                if (tile !== bitmap) tile.recycle()
            }
            if (startY + height >= bitmap.height) break
            startY += step
        }
        return dedupeOverlappingResults(results)
    }

    private suspend fun RecognitionPass.recognizeScaledFallback(
        bitmap: Bitmap,
        normalizedLang: String,
        script: OcrScript?,
    ): List<TextRecognitionResult> {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return emptyList()
        val maxDim = maxOf(width, height)
        val minDim = minOf(width, height)
        val scale = when {
            maxDim > 3200 -> 2400f / maxDim
            maxDim < 1600 -> minOf(2f, 2400f / maxDim)
            minDim < 1400 && maxDim < 2400 -> minOf(1.5f, 2800f / maxDim)
            else -> return emptyList()
        }
        if (scale <= 0f || scale in 0.99f..1.01f) return emptyList()
        val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
        try {
            val results = if (script == null) {
                recognizeBitmapContent(scaled, normalizedLang)
            } else {
                mergeBlocks(runRecognizer(InputImage.fromBitmap(scaled, 0), recognizerFor(script)), scaled, script)
            }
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
                result.copy(boundingBox = box)
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun fallbackRawResults(
        rawByScript: Map<OcrScript, List<Text.TextBlock>>,
    ): List<TextRecognitionResult> {
        val candidates = rawByScript.values.flatten().mapNotNull(::cleanBlock)
        return dedupeOverlappingResults(candidates).sortedWith(
            compareBy<TextRecognitionResult> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE },
        )
    }

    private fun cleanBlock(block: Text.TextBlock): TextRecognitionResult? {
        val text = OcrWatermarkFilter.cleanText(block.text)
        if (text.none { it.isLetterOrDigit() }) return null
        val box = Rect()
        val confidences = mutableListOf<Float>()
        for (line in block.lines) {
            val cleaned = OcrWatermarkFilter.cleanText(line.text)
            if (cleaned.isEmpty()) continue
            confidences.add(line.confidence)
            val elements = line.elements
            if (cleaned != line.text.trim() && elements.isNotEmpty()) {
                val remaining = Rect()
                for (element in elements) {
                    if (!OcrWatermarkFilter.isLikelyWatermark(element.text)) {
                        element.boundingBox?.let { remaining.union(it) }
                    }
                }
                if (!remaining.isEmpty) {
                    box.union(remaining)
                    continue
                }
            }
            line.boundingBox?.let { box.union(it) }
        }
        if (box.isEmpty) box.set(block.boundingBox ?: return null)
        val confidence = if (confidences.isEmpty()) 0f else confidences.average().toFloat()
        return if (box.isEmpty) null else TextRecognitionResult(text, box, confidence)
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

    private suspend fun RecognitionPass.recoverShortKoreanReplies(blocks: List<Text.TextBlock>, bitmap: Bitmap): List<TextRecognitionResult> {
        val lines = blocks.flatMap { it.lines }
        val hasKorean = lines.any { it.text.count(::isHangul) >= 2 && !OcrWatermarkFilter.isLikelyWatermark(it.text) }
        val replies = lines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            box.takeIf {
                it.height() >= 12 && it.width() in it.height()..it.height() * 9 &&
                    line.text.none(Char::isLetterOrDigit) && line.text.any { mark -> mark in "!?！？….," }
            }
        }.take(6)
        if (replies.isEmpty()) return emptyList()

        fun padded(box: Rect): Rect = Rect(box).apply {
            inset(-height() / 12, -height() / 12)
            intersect(0, 0, bitmap.width, bitmap.height)
        }
        val rowHeight = 96
        val inkHeight = 56
        val replyStart = 220
        val sheet = Bitmap.createBitmap(replyStart + 560, rowHeight * replies.size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sheet)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { textSize = 50f }
            canvas.drawColor(Color.WHITE)
            replies.forEachIndexed { index, box ->
                val top = index * rowHeight + 20
                val reply = padded(box)
                val replyEnd = replyStart + reply.width() * inkHeight / reply.height()
                canvas.drawText("가나다라", 15f, top + 47f, paint)
                canvas.drawBitmap(bitmap, reply, Rect(replyStart, top, replyEnd, top + inkHeight), paint)
            }
            val candidates = runRecognizer(InputImage.fromBitmap(sheet, 0), koreanRecognizer).flatMap { it.lines }
            return replies.mapIndexedNotNull { index, box ->
                val elements = candidates.flatMap { it.elements }.filter { element ->
                    val rect = element.boundingBox ?: return@filter false
                    rect.centerY() / rowHeight == index && rect.left >= replyStart - 8 && rect.centerX() >= replyStart
                }
                val text = elements.joinToString(" ") { it.text }
                if (text.none(::isHangul)) return@mapIndexedNotNull null
                val confidence = elements.map { it.confidence }.average().toFloat()
                if (confidence < 0.42f || (!hasKorean && (confidence < 0.65f || text.count(::isHangul) < 2))) return@mapIndexedNotNull null
                TextRecognitionResult(text, Rect(box), confidence)
            }
        } finally {
            sheet.recycle()
        }
    }

    private suspend fun RecognitionPass.mergeBlocks(blocks: List<Text.TextBlock>, bitmap: Bitmap, script: OcrScript): List<TextRecognitionResult> {
        val recovered = if (script == OcrScript.KOREAN) recoverShortKoreanReplies(blocks, bitmap) else emptyList()
        val filteredBlocks = (blocks.mapNotNull(::cleanBlock) + recovered).filter { block ->
            val box = block.boundingBox ?: return@filter false
            isLikelyValidMangaText(block.text, box, bitmap.width, bitmap.height)
        }

        val uniqueBlocks = mutableListOf<TextRecognitionResult>()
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

                    val vertical = currentBox.height() > currentBox.width() * 1.15f &&
                        targetBox.height() > targetBox.width() * 1.15f && containsCjkCharacters(uniqueBlocks[j].text)
                    val lineSize = if (vertical) minOf(currentBox.width(), targetBox.width()) else minOf(currentBox.height(), targetBox.height())
                    val gap = (lineSize * 0.65f).toInt().coerceIn(6, 48)
                    val aligned = if (vertical) {
                        val shared = minOf(currentBox.bottom, targetBox.bottom) - maxOf(currentBox.top, targetBox.top)
                        horizontalDist <= gap && shared >= minOf(currentBox.height(), targetBox.height()) * 0.4f
                    } else {
                        val shared = minOf(currentBox.right, targetBox.right) - maxOf(currentBox.left, targetBox.left)
                        verticalDist <= gap && shared >= minOf(currentBox.width(), targetBox.width()) * 0.4f
                    }
                    if (aligned) {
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
                val confidence = cluster.map { uniqueBlocks[it].confidence }.average().toFloat()
                mergedResults.add(TextRecognitionResult(cleanedMergedText, currentBox, confidence))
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
                val intersections = merged.filter { overlapRatio(candidate.boundingBox, it.boundingBox) > 0.35f }
                if (intersections.isEmpty()) {
                    merged.add(candidate)
                } else if (intersections.size == 1 && candidate.isStrongerReadingThan(intersections.single())) {
                    merged[merged.indexOf(intersections.single())] = candidate
                }
            }
        }
        return merged.sortedWith(
            compareBy<TextRecognitionResult> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE },
        )
    }

    private fun TextRecognitionResult.isStrongerReadingThan(other: TextRecognitionResult): Boolean {
        val overlap = overlapRatio(boundingBox, other.boundingBox)
        if (overlap < 0.7f) return false
        val candidateRect = boundingBox ?: return false
        val otherRect = other.boundingBox ?: return false
        if (candidateRect.width().toLong() * candidateRect.height() < otherRect.width().toLong() * otherRect.height() / 2) return false
        if (text.any(::isHangul) && other.text.none(::isHangul) && other.confidence < 0.4f && confidence > other.confidence) return true
        return confidence > other.confidence + 0.16f && confidence >= 0.48f
    }

    private fun isExtraCandidate(result: TextRecognitionResult, script: OcrScript): Boolean {
        val text = result.text
        val count = when (script) {
            OcrScript.LATIN -> return countCjkCharacters(text) == 0 && (
                countLatinLetters(text) >= 4 ||
                    (countLatinLetters(text) >= 2 && text.any { it in "!?" })
                )
            OcrScript.JAPANESE -> text.count { isKana(it) || isHan(it) }
            OcrScript.CHINESE -> text.count(::isHan)
            OcrScript.KOREAN -> text.count(::isHangul)
        }
        return count >= 2 || (count == 1 && text.any { it in "!?！？…" })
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
        val confidence: Float = 0f,
    )
}
