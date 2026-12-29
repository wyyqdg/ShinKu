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

internal fun dialogueBounds(parts: List<Pair<String, Rect?>>, dialogue: String): Rect? {
    val range = OcrWatermarkFilter.dialogueRange(parts.joinToString("") { it.first }, dialogue) ?: return null
    val box = Rect()
    var offset = 0
    for ((text, bounds) in parts) {
        val length = text.count { !it.isWhitespace() }
        val start = (range.first - offset).coerceAtLeast(0)
        val end = (range.last + 1 - offset).coerceAtMost(length)
        offset += length
        if (start >= end) continue
        if (bounds == null || bounds.isEmpty) return null
        val clipped = Rect(bounds)
        if (bounds.width() >= bounds.height()) {
            clipped.left = bounds.left + bounds.width() * start / length
            clipped.right = bounds.left + bounds.width() * end / length
        } else {
            clipped.top = bounds.top + bounds.height() * start / length
            clipped.bottom = bounds.top + bounds.height() * end / length
        }
        box.union(clipped)
    }
    return box.takeUnless { it.isEmpty }
}

internal fun shareDialogueBubble(first: Rect, second: Rect, cjk: Boolean): Boolean {
    val vertical = cjk && first.height() > first.width() * 1.15f && second.height() > second.width() * 1.15f
    val across = minOf(first.right, second.right) - maxOf(first.left, second.left)
    val down = minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)
    val lineSize = if (vertical) minOf(first.width(), second.width()) else minOf(first.height(), second.height())
    val gap = (lineSize * 0.65f).toInt().coerceIn(6, 48)
    return if (vertical) {
        across >= -gap && down >= minOf(first.height(), second.height()) * 0.4f
    } else {
        down >= -gap && across >= minOf(first.width(), second.width()) * 0.4f
    }
}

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
        forceRefresh: Boolean = false,
        process: suspend (TextRecognizer, InputImage) -> List<Text.TextBlock> = { recognizer, image -> recognizer.process(image).await().textBlocks },
    ): RecognizedPage {
        val normalizedLang = sourceLanguage.trim().lowercase()
        val cacheIdentity = imageIdentity?.takeIf { it.isNotBlank() } ?: bitmapFingerprint(bitmap)
        val cacheKey = "$cacheIdentity:$normalizedLang"
        if (!forceRefresh) recognitionCache[cacheKey]?.let { return RecognizedPage(it, complete = true) }
        val pass = RecognitionPass(process)
        val results = if (shouldTile(bitmap)) {
            pass.recognizeTiled(bitmap, normalizedLang)
        } else {
            pass.recognizeRegion(bitmap, normalizedLang)
        }
        val cleanedResults = results.mapNotNull { result ->
            val cleaned = OcrWatermarkFilter.cleanText(result.text)
            val box = result.boundingBox?.let { Rect(it) } ?: return@mapNotNull null
            if (cleaned.isEmpty() || !box.intersect(0, 0, bitmap.width, bitmap.height)) return@mapNotNull null
            result.copy(text = cleaned, boundingBox = box)
        }

        if (pass.complete && cleanedResults.isNotEmpty()) {
            recognitionCache[cacheKey] = cleanedResults
        }
        return RecognizedPage(cleanedResults, pass.complete)
    }

    private suspend fun RecognitionPass.recognizeRegion(bitmap: Bitmap, normalizedLang: String): List<TextRecognitionResult> {
        val direct = recognizeBitmapContent(bitmap, normalizedLang)
        val script = requestedScript(normalizedLang) ?: direct.joinToString { it.text }.let { text ->
            when {
                text.any(::isHangul) -> OcrScript.KOREAN
                text.any(::isKana) -> OcrScript.JAPANESE
                text.any(::isHan) -> OcrScript.CHINESE
                countLatinLetters(text) >= 2 -> OcrScript.LATIN
                else -> null
            }
        }
        val tinyText = direct.any { (it.boundingBox?.height() ?: Int.MAX_VALUE) < 28 }
        val sparseKorean = script == OcrScript.KOREAN && direct.size <= 5
        if (direct.size > 2 && !tinyText && !sparseKorean) return direct
        val scaled = recognizeScaledFallback(bitmap, normalizedLang, script)
        if (direct.isEmpty()) return scaled
        val merged = direct.toMutableList()
        for (extra in scaled) {
            val matches = merged.indices.filter { overlapRatio(extra.boundingBox, merged[it].boundingBox) > 0.35f }
            if (matches.isEmpty()) {
                merged.add(extra)
            } else if (matches.size == 1) {
                val index = matches.single()
                val previous = merged[index]
                if (extra.isStrongerReadingThan(previous) && extra.text.count(Char::isLetterOrDigit) >= previous.text.count(Char::isLetterOrDigit)) {
                    merged[index] = extra.copy(constrainMask = previous.constrainMask || extra.constrainMask)
                }
            }
        }
        return merged.sortedWith(compareBy({ it.boundingBox?.top }, { it.boundingBox?.left }))
    }

    private suspend fun RecognitionPass.recognizeBitmapContent(
        bitmap: Bitmap,
        normalizedLang: String,
        scanBubbles: Boolean = true,
    ): List<TextRecognitionResult> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val requested = requestedScript(normalizedLang)
        if (requested != null) {
            val ownRaw = runRecognizer(image, recognizerFor(requested))
            val ownResults = mergeBlocks(ownRaw, bitmap, requested, scanBubbles, requested == OcrScript.KOREAN)
            if (ownResults.qualityScore() >= MIN_OWN_ENGINE_QUALITY) {
                return excludeLogos(ownResults, ownRaw)
            }
            val allRaw = recognizeAllRaw(image, requested, ownRaw)
            val merged = allRaw.mapValues { (script, blocks) ->
                if (script == requested) ownResults else mergeBlocks(blocks, bitmap, script, scanBubbles)
            }
            val selected = selectBestResults(merged)
            return excludeLogos(selected.ifEmpty { fallbackRawResults(allRaw) }, allRaw.values.flatten())
        }

        val allRaw = recognizeAllRaw(image)
        val noReading = allRaw.values.all { blocks ->
            blocks.none { block -> OcrWatermarkFilter.cleanText(block.text).any(Char::isLetter) }
        }
        val merged = allRaw.mapValues { (script, blocks) ->
            mergeBlocks(blocks, bitmap, script, scanBubbles, probeWithoutHangul = noReading)
        }
        val selected = selectBestResults(merged)
        return excludeLogos(selected.ifEmpty { fallbackRawResults(allRaw) }, allRaw.values.flatten())
    }

    private fun Text.TextBlock.dialogueLines(): List<String> = OcrWatermarkFilter.cleanLines(
        lines.joinToString("\n") { it.text.replace('\r', ' ').replace('\n', ' ') },
    )

    private fun excludeLogos(results: List<TextRecognitionResult>, raw: List<Text.TextBlock>): List<TextRecognitionResult> {
        val logos = raw.flatMap { block ->
            val cleaned = block.dialogueLines()
            block.lines.mapIndexedNotNull { index, line ->
                if (line.text.isNotBlank() && cleaned[index].isEmpty()) line.boundingBox else null
            }
        }
        if (logos.isEmpty()) return results
        return results.mapNotNull { result ->
            val bounds = result.boundingBox ?: return@mapNotNull null
            val isLogo = logos.any { logo ->
                logo.contains(bounds.centerX(), bounds.centerY()) && overlapRatio(logo, bounds) >= 0.8f &&
                    bounds.width().toLong() * bounds.height() <= logo.width().toLong() * logo.height() * 2
            }
            if (isLogo) return@mapNotNull null
            val nearby = Rect(bounds).apply { inset(-width() / 2, -height() / 2) }
            if (logos.any { Rect.intersects(nearby, it) }) result.copy(constrainMask = true) else result
        }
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
        val requestedScale = when {
            maxDim > 3200 -> 2400f / maxDim
            maxDim < 1600 -> minOf(2f, 2400f / maxDim)
            minDim < 1400 && maxDim < 2400 -> minOf(1.5f, 2800f / maxDim)
            maxDim < 2600 -> minOf(1.4f, 3000f / maxDim)
            else -> 2200f / maxDim
        }
        val scale = minOf(requestedScale, kotlin.math.sqrt(5_500_000f / width / height))
        if (scale <= 0f || scale in 0.99f..1.01f) return emptyList()
        val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
        try {
            val results = if (script == null) {
                recognizeBitmapContent(scaled, normalizedLang, scanBubbles = false)
            } else {
                val raw = runRecognizer(InputImage.fromBitmap(scaled, 0), recognizerFor(script))
                excludeLogos(mergeBlocks(raw, scaled, script, scanBubbles = false), raw)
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
        val candidates = rawByScript.values.flatten().flatMap(::cleanBlock)
        return dedupeOverlappingResults(candidates).sortedWith(
            compareBy<TextRecognitionResult> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE },
        )
    }

    private fun cleanBlock(block: Text.TextBlock): List<TextRecognitionResult> {
        val lines = block.lines
        if (lines.isEmpty()) {
            val text = OcrWatermarkFilter.cleanText(block.text)
            val bounds = block.boundingBox ?: return emptyList()
            if (text.none(Char::isLetterOrDigit) || bounds.isEmpty) return emptyList()
            val clipped = dialogueBounds(listOf(block.text to bounds), text)
            return listOf(TextRecognitionResult(text, clipped ?: bounds, constrainMask = text != block.text))
        }
        val cleaned = block.dialogueLines()
        val removedLogo = lines.indices.any { cleaned[it] != lines[it].text.trim() }
        val result = mutableListOf<TextRecognitionResult>()
        val group = mutableListOf<String>()
        val box = Rect()
        var totalConfidence = 0f
        fun finishGroup() {
            if (!box.isEmpty && group.any { it.any(Char::isLetterOrDigit) }) {
                result.add(TextRecognitionResult(group.joinToString(" "), Rect(box), totalConfidence / group.size, removedLogo))
            }
            group.clear()
            box.setEmpty()
            totalConfidence = 0f
        }
        for ((index, line) in lines.withIndex()) {
            val dialogue = cleaned[index]
            if (dialogue.isEmpty()) continue
            val original = line.boundingBox ?: block.boundingBox ?: continue
            val bounds = if (dialogue == line.text.trim()) {
                original
            } else {
                dialogueBounds(line.elements.map { it.text to it.boundingBox }, dialogue)
                    ?: dialogueBounds(listOf(line.text to original), dialogue)
                    ?: original
            }
            if (bounds.isEmpty) continue
            if (!box.isEmpty && !shareDialogueBubble(box, bounds, containsCjkCharacters(dialogue))) finishGroup()
            group.add(dialogue)
            totalConfidence += line.confidence
            box.union(bounds)
        }
        finishGroup()
        return result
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
        "chinese", "zh", "zh-cn", "zh-tw", "zh-hans", "zh-hant", "chinese (simplified)", "chinese (traditional)" -> OcrScript.CHINESE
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

    private suspend fun RecognitionPass.recoverShortKoreanReplies(
        blocks: List<Text.TextBlock>,
        bitmap: Bitmap,
        scanBubbles: Boolean,
        probeWithoutHangul: Boolean,
    ): List<TextRecognitionResult> {
        val lines = blocks.flatMap { it.lines }
        val hasKorean = lines.any { line -> OcrWatermarkFilter.cleanText(line.text).count(::isHangul) >= 2 }
        val probeReplies = probeWithoutHangul || hasKorean
        val doubtful = lines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            box.takeIf {
                it.height() >= 8 && it.width() in it.height() / 2..it.height() * 9 &&
                    (line.text.none(Char::isLetterOrDigit) || (probeReplies && line.text.none(::isHangul) && line.text.count(Char::isLetterOrDigit) <= 2)) &&
                    line.text.any { mark -> mark in "!?！？….," }
            }
        }
        val missed = if (scanBubbles && probeReplies) {
            ShortReplyBubbles.uncovered(bitmap, lines.mapNotNull { it.boundingBox }.filterNot { it in doubtful })
        } else {
            emptyList()
        }
        val expanded = doubtful.map { partial -> missed.firstOrNull { Rect.intersects(it, partial) } ?: partial }
        val replies = (expanded + missed).distinct().mapNotNull { bounds ->
            Rect(bounds).takeIf { it.intersect(0, 0, bitmap.width, bitmap.height) && it.height() >= 3 && it.width() >= 3 }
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
                val replyEnd = replyStart + (reply.width() * inkHeight / reply.height()).coerceIn(1, sheet.width - replyStart)
                canvas.drawText("가나다라", 15f, top + 47f, paint)
                canvas.drawBitmap(bitmap, reply, Rect(replyStart, top, replyEnd, top + inkHeight), paint)
            }
            val candidates = runRecognizer(InputImage.fromBitmap(sheet, 0), koreanRecognizer).flatMap { it.lines }
            return replies.mapIndexedNotNull { index, box ->
                val elements = candidates.flatMap { it.elements }.filter { element ->
                    val rect = element.boundingBox ?: return@filter false
                    rect.centerY() / rowHeight == index && rect.left >= replyStart - 8 && rect.centerX() >= replyStart
                }
                val text = OcrWatermarkFilter.cleanText(elements.joinToString(" ") { it.text })
                if (text.none(::isHangul)) return@mapIndexedNotNull null
                val confidence = elements.map { it.confidence }.average().toFloat()
                if (confidence < 0.42f || (!hasKorean && (confidence < 0.65f || text.count(::isHangul) < 2))) return@mapIndexedNotNull null
                if (box in missed && (confidence < 0.55f || (text.count(::isHangul) < 2 && text.none { it in "!?！？…" }))) return@mapIndexedNotNull null
                TextRecognitionResult(text, Rect(box), confidence, constrainMask = true)
            }
        } finally {
            sheet.recycle()
        }
    }

    private suspend fun RecognitionPass.mergeBlocks(
        blocks: List<Text.TextBlock>,
        bitmap: Bitmap,
        script: OcrScript,
        scanBubbles: Boolean,
        probeWithoutHangul: Boolean = false,
    ): List<TextRecognitionResult> {
        val recovered = if (script == OcrScript.KOREAN) {
            recoverShortKoreanReplies(blocks, bitmap, scanBubbles, probeWithoutHangul)
        } else {
            emptyList()
        }
        val filteredBlocks = (recovered + blocks.flatMap(::cleanBlock)).mapNotNull { block ->
            val box = block.boundingBox?.let { Rect(it) } ?: return@mapNotNull null
            if (!box.intersect(0, 0, bitmap.width, bitmap.height)) return@mapNotNull null
            if (!isLikelyValidMangaText(block.text, box, bitmap.width, bitmap.height)) return@mapNotNull null
            block.copy(boundingBox = box)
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

                    if (shareDialogueBubble(currentBox, targetBox, containsCjkCharacters(uniqueBlocks[j].text))) {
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
            if (cleanedMergedText != mergedText) {
                val parts = sortedClusterIndices.map { uniqueBlocks[it].text to uniqueBlocks[it].boundingBox }
                dialogueBounds(parts, cleanedMergedText)?.let { currentBox.set(it) }
            }

            if (
                cleanedMergedText.isNotEmpty() &&
                isLikelyValidMangaText(cleanedMergedText, currentBox, bitmap.width, bitmap.height)
            ) {
                val confidence = cluster.map { uniqueBlocks[it].confidence }.average().toFloat()
                val constrain = cluster.any { uniqueBlocks[it].constrainMask } || cleanedMergedText != mergedText
                mergedResults.add(TextRecognitionResult(cleanedMergedText, currentBox, confidence, constrain))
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
        val constrainMask: Boolean = false,
    )
}
