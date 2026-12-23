package com.oddbitlab.hox.keyboard

import android.util.Size
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Android draws each password manager chip once and throws on a second try. The keyboard closed and opened again on
 * the same field gets no new answer, so it shows the kept chips: asking again crashed the keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InlineAnswerTest {
    private lateinit var ime: HexKeyboard

    @Before fun create() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.passwordManagerSuggestions = true
    }

    @After fun destroy() {
        runCatching { ime.onDestroy() }
    }

    @Test fun openingTheKeyboardAgainOnTheSameFieldDrawsNoChipTwice() {
        val answer = answer(chips = 2)
        assertTrue(ime.onInlineSuggestionsResponse(answer))
        // The first show drew them: Android refuses another draw of the same chip.
        assertThrows(IllegalStateException::class.java) {
            answer.inlineSuggestions.first().inflate(ime, wrap, ime.mainExecutor) { }
        }
        repeat(3) { showAgain() }
    }

    private val wrap = Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    /** What onStartInputView does with the open field's kept answer. */
    private fun showAgain() {
        HexKeyboard::class.java.getDeclaredMethod("showInlineResponse").apply { isAccessible = true }.invoke(ime)
    }

    /** An answer as Android builds it; its factories are hidden from apps. */
    private fun answer(chips: Int): InlineSuggestionsResponse {
        val spec = InlinePresentationSpec.Builder(Size(1, 1), Size(900, 200)).build()
        val list = List(chips) {
            val info = hidden(InlineSuggestionInfo::class.java, "newInlineSuggestionInfo", spec,
                InlineSuggestionInfo.SOURCE_AUTOFILL, null, InlineSuggestionInfo.TYPE_SUGGESTION, false)
            hidden(InlineSuggestion::class.java, "newInlineSuggestion", info)
        }
        return hidden(InlineSuggestionsResponse::class.java, "newInlineSuggestionsResponse", list)
    }

    private fun <T> hidden(type: Class<T>, name: String, vararg args: Any?): T {
        val factory = type.declaredMethods.first { it.name == name && it.parameterCount == args.size }
        factory.isAccessible = true
        return type.cast(factory.invoke(null, *args))!!
    }
}
