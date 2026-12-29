package com.shinku.reader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shinku.reader.domain.source.interactor.GeminiVibeSearch
import com.shinku.reader.domain.source.interactor.MlKitTranslationInteractor
import com.shinku.reader.domain.source.interactor.ShortReplyBubbles
import com.shinku.reader.domain.source.interactor.TextRecognitionInteractor
import com.shinku.reader.domain.source.interactor.dialogueBounds
import com.shinku.reader.domain.source.interactor.shareDialogueBubble
import com.shinku.reader.ui.reader.model.ReaderPage
import com.shinku.reader.ui.reader.model.TranslatedBlock
import com.shinku.reader.ui.reader.viewer.ReaderPageImageView
import com.shinku.reader.ui.reader.viewer.TranslationOverlay
import com.shinku.reader.ui.reader.viewer.TranslationProjection
import com.shinku.reader.ui.reader.viewer.TranslationProjectionPage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderTranslationRenderingTest {
    @Test
    fun parentZoomAndImageScalingAreBothReversedBeforeChoosingAnArea() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val frame = ReaderPageImageView(context, isWebtoon = true)
            val parent = FrameLayout(context).apply {
                addView(frame)
                layout(0, 0, 300, 300)
                pivotX = 100f
                pivotY = 60f
                scaleX = 2f
                scaleY = 2f
                translationY = -25f
            }
            val image = ImageView(context).apply {
                setImageDrawable(
                    object : ColorDrawable(Color.GRAY) {
                        override fun getIntrinsicWidth() = 100
                        override fun getIntrinsicHeight() = 100
                    },
                )
            }
            frame.addView(image)
            frame.layout(0, 0, 200, 200)
            image.layout(0, 0, 200, 200)
            ReaderPageImageView::class.java.getDeclaredField("pageView").apply {
                isAccessible = true
                set(frame, image)
            }
            frame.updateTranslationOverlays(listOf(TranslationProjectionPage(ReaderPage(0))))
            val origin = IntArray(2)
            image.getLocationOnScreen(origin)
            val selection = Rect(240, 280, 360, 380).apply { offset(origin[0], origin[1]) }
            assertEquals(Rect(60, 70, 90, 95), frame.translationSelection(selection)?.pageRect)
            assertNull(frame.translationSelection(Rect(10, 50, 450, 480)))
            parent.scaleX = 0f
            assertNull(frame.translationSelection(selection))
        }
    }

    @Test
    fun failedRecognitionTileDoesNotSealTheRemainingDialogueInTheCache() = runBlocking {
        val bitmap = Bitmap.createBitmap(850, 3400, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 48f }
            canvas.drawText("HELLO FRIEND", 90f, 280f, paint)
            canvas.drawText("THE OTHER PAGE", 90f, 2900f, paint)
            val recognizer = TextRecognitionInteractor()
            val partial = recognizer.recognizePage(bitmap, "English", "strip") { detector, image ->
                if (image.height < 1800 || image.height > 2300) error("Unavailable tile")
                detector.process(image).await().textBlocks
            }
            assertFalse(partial.complete)
            assertTrue(partial.blocks.any { "HELLO" in it.text })
            assertTrue(partial.blocks.none { "OTHER" in it.text })
            val retry = recognizer.recognizePage(bitmap, "English", "strip")
            assertTrue(retry.complete)
            assertTrue(retry.blocks.any { "OTHER" in it.text })
            val hit = recognizer.recognizePage(bitmap, "English", "strip") { _, _ -> error("Should read cached OCR") }
            assertEquals(retry, hit)
            var freshPasses = 0
            val fresh = recognizer.recognizePage(bitmap, "English", "strip", forceRefresh = true) { detector, image ->
                freshPasses++
                detector.process(image).await().textBlocks
            }
            assertTrue(freshPasses > 0 && fresh.complete)
            val failed = recognizer.recognizePage(bitmap, "English", "strip", forceRefresh = true) { _, _ -> error("Offline") }
            assertFalse(failed.complete)
            assertEquals(fresh, recognizer.recognizePage(bitmap, "English", "strip") { _, _ -> error("Cache lost") })
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun chineseScriptsConvertInBothDirectionsWithoutDownloadingAModel() = runBlocking {
        val translator = MlKitTranslationInteractor()
        try {
            suspend fun convert(text: String, source: String, target: String) = translator.translateBlocks(
                listOf(GeminiVibeSearch.TranslationBlockInput(1, text)), target, source,
            ) { error("A Chinese script change should not request a model") }.single().text

            val simplified = "Chinese (Simplified)"
            val traditional = "Chinese (Traditional)"
            assertEquals("這裏沒有車", convert("这里没有车", simplified, traditional))
            assertEquals("这里没有车", convert("這裡沒有車", traditional, simplified))
        } finally {
            translator.close()
        }
    }

    @Test
    fun automaticLatinSourceDetectionDoesNotTreatSpanishAsEnglish() = runBlocking {
        val translator = MlKitTranslationInteractor()
        try {
            assertEquals("es", translator.identifySource("¿Dónde está mi casa?", null))
            assertEquals("en", translator.identifySource("Where is my house?", null))
            assertEquals("pt", translator.identifySource("¿Dónde está mi casa?", "pt"))
        } finally {
            translator.close()
        }
    }

    @Test
    fun differentChaptersWithTheSameIndexDrawAndHideIndependently() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val image = ImageView(instrumentation.targetContext).apply {
                setImageDrawable(
                    object : ColorDrawable(Color.GRAY) {
                        override fun getIntrinsicWidth() = 220
                        override fun getIntrinsicHeight() = 100
                    },
                )
                layout(0, 0, 220, 100)
            }
            val spreadPages = listOf("左", "右").map { text ->
                ReaderPage(0).apply {
                    showTranslation = true
                    translationBlocks = listOf(
                        TranslatedBlock(
                            "source", text, Rect(20, 20, 80, 80),
                            sourceWidth = 100, sourceHeight = 100, bgColor = Color.WHITE, textColor = Color.BLACK,
                        ),
                    )
                }
            }
            val overlay = TranslationOverlay(instrumentation.targetContext).apply {
                pageView = image
                page = spreadPages.first()
                layout(0, 0, 220, 100)
            }
            overlay.pages = TranslationProjection.spread(100, 100, 100, 100, 20, true).mapIndexed { index, projection ->
                TranslationProjectionPage(spreadPages[index], projection)
            }
            val output = Bitmap.createBitmap(220, 100, Bitmap.Config.ARGB_8888)
            fun checkVisible(left: Boolean, right: Boolean) {
                output.eraseColor(Color.TRANSPARENT)
                overlay.draw(Canvas(output))
                assertEquals(left, Color.alpha(output.getPixel(50, 50)) > 0)
                assertEquals(right, Color.alpha(output.getPixel(170, 50)) > 0)
                assertEquals(0, Color.alpha(output.getPixel(110, 50)))
            }
            checkVisible(true, true)
            spreadPages.first().suppressTranslationOverlay = true
            checkVisible(false, true)
            spreadPages.last().showTranslation = false
            checkVisible(false, false)
            spreadPages.first().suppressTranslationOverlay = false
            checkVisible(true, false)
            output.recycle()
        }
    }

    @Test
    fun onlyDialogueContributesToTheMaskEvenWhenALogoSpansMultipleOcrBoxes() {
        val words = Rect(120, 80, 300, 115)
        val parts = listOf("TOON" to Rect(165, 12, 239, 40), "뉴엑스툰" to Rect(168, 42, 240, 62), "만족스럽다..!" to words)
        assertEquals(words, dialogueBounds(parts, "만족스럽다..!"))
        assertEquals(Rect(0, 0, 80, 36), dialogueBounds(listOf("STOPTOOMICS.COM" to Rect(0, 0, 300, 36)), "STOP"))
        assertTrue(shareDialogueBubble(words, Rect(128, 118, 268, 151), cjk = true))
        assertTrue(shareDialogueBubble(Rect(55, 8, 85, 200), Rect(20, 12, 50, 198), cjk = true))
        assertFalse(shareDialogueBubble(words, Rect(330, 80, 415, 115), cjk = true))
        assertFalse(shareDialogueBubble(words, Rect(205, 290, 301, 321), cjk = true))
    }

    @Test
    fun smallBubbleProposalsIgnoreRecognizedTextAndBlankBubbles() = runBlocking {
        val bitmap = Bitmap.createBitmap(480, 500, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.DKGRAY)
            val paint = Paint().apply { color = Color.WHITE }
            canvas.drawOval(20f, 20f, 170f, 140f, paint)
            canvas.drawOval(260f, 290f, 410f, 410f, paint)
            canvas.drawRect(326f, 400f, 334f, 435f, paint)
            paint.color = Color.BLACK
            canvas.drawRect(300f, 340f, 320f, 364f, paint)
            canvas.drawRect(340f, 340f, 365f, 364f, paint)
            val candidate = ShortReplyBubbles.uncovered(bitmap, emptyList()).single()
            assertTrue(candidate.contains(Rect(300, 340, 365, 364)))
            assertTrue(candidate.bottom < 400)
            assertTrue(ShortReplyBubbles.uncovered(bitmap, listOf(Rect(298, 339, 370, 365))).isEmpty())
            var strips = 0
            val recognition = TextRecognitionInteractor().recognizePage(bitmap, "Auto-Detect", "empty-tile") { _, image ->
                if (image.width == 780 && image.height == 96) strips++
                emptyList()
            }
            assertEquals(1, strips)
            assertTrue(recognition.blocks.isEmpty())
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun koreanRepliesSurviveBesideAnUnrelatedLogo() = runBlocking {
        val bitmap = Bitmap.createBitmap(900, 1440, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 48f }
            canvas.drawText("TOON", 610f, 140f, paint)
            canvas.drawText("만족스럽다..!", 180f, 320f, paint)
            canvas.drawText("뭐, 뭐..?", 570f, 1050f, paint)
            val recognizer = TextRecognitionInteractor()
            for (language in listOf("Korean", "Auto-Detect")) {
                val blocks = recognizer.recognizeText(bitmap, language)
                val details = "$language: $blocks"
                assertTrue(details, blocks.any { it.text.contains("만족") })
                assertTrue(details, blocks.any { it.text.contains("뭐") && !it.text.contains("만족") && (it.boundingBox?.top ?: 0) > 900 })
                assertTrue(details, blocks.none { it.text.contains("TOON", ignoreCase = true) })
            }
        } finally {
            bitmap.recycle()
        }
    }
}
