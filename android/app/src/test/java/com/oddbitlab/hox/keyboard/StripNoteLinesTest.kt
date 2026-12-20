package com.oddbitlab.hox.keyboard

import android.widget.TextView
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
