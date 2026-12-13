package com.oddbitlab.hox.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.View
import android.widget.FrameLayout
import java.io.File
import java.io.FileOutputStream
import com.oddbitlab.hox.R
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.Suggestion.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Settings › Keyboard › Offer what I just copied, on the real keyboard: the strip shows a fresh copy before next-word
 * predictions (a field that already has text), as Gboard's suggestion row does, and a word being typed uses it up.
 * Also writes real renders of the strip (no HTML mocks). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class JustCopiedStripTest {
    private val next = listOf(Suggestion("the", Kind.Next), Suggestion("I", Kind.Next), Suggestion("and", Kind.Next))
    private val typing = listOf(Suggestion("hel", Kind.Typed), Suggestion("hello", Kind.Word), Suggestion("help", Kind.Word))

    @After fun reset() = seed(emptyList())

    @Test fun aFreshCopyShowsBeforeNextWordPredictionsAndTypingDoesNotEndIt() {
        val strip = strip()
        seed(listOf(CopiedText("https://example.com/meeting-notes", System.currentTimeMillis() - 5_000)))

        // A field with text: the keyboard opens on next-word predictions. The copy takes the line.
        strip.suggestions(next)
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        // Predictions showing did not use it up.
        assertNotNull(ClipboardOffer.current(strip.context))
        render(strip, "copy-before-predictions")

        // A letter typed: typing may use the strip in other circumstances, but it is not one of the copy offer's
        // terminal events. The copied text stays offered for paste, dismiss, replacement or expiry.
        typed(strip)
        strip.suggestions(typing)
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        assertNotNull(ClipboardOffer.current(strip.context))
        render(strip, "typing-after-copy")

        // Back to next words: it is still offered.
        strip.suggestions(next)
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
    }

    @Test fun selectingAWordToCopyItDoesNotUseUpTheCopy() {
        val strip = strip()
        seed(listOf(CopiedText("je", System.currentTimeMillis() - 1_000)))
        // Copied from the field: the chip stays offered while the cursor sits on the selected word.
        // Nothing was typed, and even typing would not be one of the offer's terminal events.
        strip.suggestions(listOf(null, null, null))
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        strip.suggestions(listOf(Suggestion("je", Kind.Typed), Suggestion("j'ai", Kind.Word), Suggestion("jeu", Kind.Word)))
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        assertEquals(View.GONE, view(strip, "slotRow").visibility)
        assertNotNull(ClipboardOffer.current(strip.context))
        render(strip, "copy-after-selecting-word")
    }

    @Test fun anEditMadeBeforeTheCopyDoesNotUseItUp() {
        val strip = strip()
        typed(strip, System.currentTimeMillis() - 10_000)
        seed(listOf(CopiedText("copied after typing", System.currentTimeMillis() - 5_000)))
        strip.suggestions(next)
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
    }


    @Test fun aFreshImageCopyThatCannotShowAThumbnailDoesNotHidePredictions() {
        val strip = strip()
        val image = CopiedImage("f".repeat(64) + ".png", "image/png", previewable = false)
        seed(listOf(CopiedText("", System.currentTimeMillis() - 1_000, image = image)))
        strip.suggestions(next)
        strip.update()
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "slotRow").visibility)
    }

    @Test fun aFreshImageCopyWhoseFileIsMissingDoesNotHidePredictions() {
        val strip = strip()
        val image = CopiedImage("e".repeat(64) + ".png", "image/png")
        seed(listOf(CopiedText("", System.currentTimeMillis() - 1_000, image = image)))
        strip.suggestions(next)
        strip.update()
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "slotRow").visibility)
    }

    @Test fun typingDoesNotHideAFreshTextCopy() {
        for (item in listOf(CopiedText("fresh text", System.currentTimeMillis() - 1_000))) {
            val strip = strip()
            seed(listOf(item))
            typed(strip)
            strip.suggestions(typing)
            strip.update()
            assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
            assertEquals(View.GONE, view(strip, "slotRow").visibility)
        }
    }


    @Test fun aTransientNonstandardHintDoesNotHideSuggestions() {
        val strip = strip()
        strip.suggestions(next)
        StripView::class.java.getDeclaredField("hint").apply { isAccessible = true }.set(strip, "voice hint")
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "slotRow").visibility)
    }

    @Test fun noFreshCopyLeavesThePredictions() {
        val strip = strip()
        seed(listOf(CopiedText("old", System.currentTimeMillis() - StripOfferRule.FRESH_MS - 1_000)))
        strip.suggestions(next)
        strip.update()
        assertEquals(View.GONE, view(strip, "copyRow").visibility)
        assertEquals(View.VISIBLE, view(strip, "slotRow").visibility)
        render(strip, "predictions-no-copy")
    }

    @Test fun anEmptyFieldStillShowsTheCopy() {
        val strip = strip()
        seed(listOf(CopiedText("Rendez-vous lundi 14 h", System.currentTimeMillis() - 5_000)))
        strip.suggestions(listOf(null, null, null))
        strip.update()
        assertEquals(View.VISIBLE, view(strip, "copyRow").visibility)
        render(strip, "copy-empty-field")
    }

    private fun strip(): StripView {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        // An ordinary text field (the engine starts as a password field until a field opens).
        ime.engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        val keyboard = KeyboardView(ime, ime)
        val field = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }
        return field.get(keyboard) as StripView
    }

    /** Something typed in the field now, as the engine records it. */
    private fun typed(strip: StripView, at: Long = System.currentTimeMillis()) {
        val ime = StripView::class.java.getDeclaredField("ime").apply { isAccessible = true }.get(strip) as HexKeyboard
        KeyboardEngine::class.java.getDeclaredField("lastEditAt").apply { isAccessible = true }.setLong(ime.engine, at)
    }

    private fun seed(items: List<CopiedText>) {
        ClipboardHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(ClipboardHistory, items)
        val context = RuntimeEnvironment.getApplication()
        items.maxByOrNull { it.copiedAt }?.let { ClipboardOffer.replace(context, it) } ?: ClipboardOffer.clear(context)
    }

    private fun view(strip: StripView, name: String): View =
        StripView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(strip) as View

    private fun render(strip: StripView, name: String) {
        ShadowLooper.idleMainLooper()
        val frame = FrameLayout(strip.context).apply { setBackgroundColor(strip.context.getColor(R.color.keyboard)) }
        (strip.parent as? android.view.ViewGroup)?.removeView(strip)
        frame.addView(strip, FrameLayout.LayoutParams(-1, -1))
        val density = strip.context.resources.displayMetrics.density
        val width = (412 * density).toInt(); val height = (56 * density).toInt()
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bitmap))
        val out = System.getenv("HOX_STRIP_SHOT_DIR")?.let(::File) ?: File("build/outputs/strip-screenshots")
        out.mkdirs()
        FileOutputStream(File(out, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        frame.removeView(strip)
    }
}
