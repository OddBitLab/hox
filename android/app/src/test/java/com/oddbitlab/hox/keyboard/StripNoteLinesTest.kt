package com.oddbitlab.hox.keyboard

import android.os.Looper
import android.view.View
import android.widget.TextView
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A dictation note without inserted text (a failed dictation) must keep its instruction visible: the strip and
 * the voice bar give it the two lines notes with Undo already had, at any font scale. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StripNoteLinesTest {
    private fun stripStatusText(view: KeyboardView): TextView {
        val strip = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(view)
        return StripView::class.java.getDeclaredField("statusText").apply { isAccessible = true }
            .get(strip) as TextView
    }

    @Test fun aNoteWithoutInsertedTextGetsTwoLinesInTheStrip() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val view = ime.onCreateInputView() as KeyboardView
            view.status(SpeechPhase.Idle, ime.getString(R.string.keyboard_note_mic_muted), note = true)
            assertEquals("a dictation's note gets two lines even when no text was inserted",
                2, stripStatusText(view).maxLines)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    @Test fun theIdleHintKeepsOneLine() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val view = ime.onCreateInputView() as KeyboardView
            view.status(SpeechPhase.Idle, ime.getString(R.string.keyboard_hint_hold))
            assertEquals(1, stripStatusText(view).maxLines)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    @Test
    @Config(sdk = [34], fontScale = 1.3f)
    fun theVoiceBarNoteGetsTwoLinesAtFontScale13() = voiceBarNoteGetsTwoLines()

    @Test
    @Config(sdk = [34], fontScale = 2.0f)
    fun theVoiceBarNoteGetsTwoLinesAtFontScale20() = voiceBarNoteGetsTwoLines()

    @Test
    @Config(sdk = [34], fontScale = 1.3f)
    fun theVoiceBarHintsGetTwoShrinkingLines() {
        val context = RuntimeEnvironment.getApplication()
        for (collapsed in listOf(false, true)) {
            val bar = VoiceBarView(context, tap = {}, cancel = {}, collapsed = collapsed)
            val statusText = VoiceBarView::class.java.getDeclaredField("statusText").apply { isAccessible = true }
                .get(bar) as TextView
            assertEquals("the hint may wrap, collapsed=$collapsed", 2, statusText.maxLines)
            assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, statusText.autoSizeTextType)
            // A hint that follows a note keeps the same room.
            bar.status(SpeechPhase.Idle, context.getString(R.string.keyboard_note_mic_muted), note = true)
            bar.status(SpeechPhase.Idle, context.getString(R.string.voice_only_hint))
            assertEquals(2, statusText.maxLines)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [34], qualifiers = "fr-w360dp-h800dp-xhdpi", fontScale = 1.3f)
    fun theVoiceBarHintIsReadInFullAfterAShorterStatus() {
        val context = RuntimeEnvironment.getApplication()
        val bar = VoiceBarView(context, tap = {}, cancel = {})
        val statusText = VoiceBarView::class.java.getDeclaredField("statusText").apply { isAccessible = true }
            .get(bar) as TextView
        val density = context.resources.displayMetrics.density
        fun layOut() {
            repeat(2) {
                bar.measure(View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((58 * density).toInt(), View.MeasureSpec.EXACTLY))
                bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
        fun assertReadInFull(id: Int) {
            bar.status(SpeechPhase.Idle, context.getString(id))
            layOut()
            val shown = statusText.layout
            val size = statusText.textSize / density
            val what = "${context.getString(id)}: ${shown.lineCount} lines at $size dp, ${statusText.width} px"
            assertEquals(what, 0, (0 until shown.lineCount).sumOf { shown.getEllipsisCount(it) })
            assertTrue(what, shown.lineCount <= 2 && shown.height <= statusText.height)
            assertTrue(what, size >= 13f)
        }
        assertReadInFull(R.string.voice_only_hint)
        bar.status(SpeechPhase.Listening, "OK")
        layOut()
        assertReadInFull(R.string.voice_only_hint)
        assertReadInFull(R.string.voice_bar_hint)
    }

    private fun voiceBarNoteGetsTwoLines() {
        val context = RuntimeEnvironment.getApplication()
        val bar = VoiceBarView(context, tap = {}, cancel = {})
        val note = context.getString(R.string.keyboard_note_mic_muted)
        val status = VoiceBarView::class.java.methods.first { it.name == "status" && it.parameterCount == 3 }
        status.invoke(bar, SpeechPhase.Idle, note, true)
        val statusText = VoiceBarView::class.java.getDeclaredField("statusText").apply { isAccessible = true }
            .get(bar) as TextView
        assertEquals("the voice bar gives a dictation's note two lines at this font scale", 2, statusText.maxLines)
    }
}
