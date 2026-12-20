package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** Editor-action cases from the independent fix. In particular, Android's default-action boolean can mean only
 * "the action was invoked", never that the editor accepted it. */
class EnterPressPortTest {
    private class Editor(private val labelled: Boolean = true) : KeyboardTextTarget {
        val actions = ArrayList<Int>()
        val keys = ArrayList<Int>()
        var threw = false
        override var editorActionThrew = false
            private set
        override val connected = true
        override fun before(length: Int) = ""
        override fun after(length: Int) = ""
        override fun selected() = ""
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String) = true
        override fun deleteBefore(length: Int) = true
        override fun deleteCodePointsBefore(count: Int) = true
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int) = true
        override fun performEditorAction(id: Int): Boolean {
            actions += id
            editorActionThrew = threw
            return labelled && !threw
        }
        override fun sendKey(code: Int) { keys += code }
    }

    private val text = InputType.TYPE_CLASS_TEXT

    @Test fun aRefusedExplicitActionDoesNotAlsoSendEnter() {
        for (action in listOf(EditorInfo.IME_ACTION_SEND, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_PREVIOUS)) {
            val editor = Editor(labelled = false)

            assertEquals(EnterPress.Action, EnterPress.run(editor, text, action, null, 0))
            assertEquals(listOf(action), editor.actions)
            assertEquals(emptyList<Int>(), editor.keys)
        }
    }

    @Test fun aLabelledActionIsNotInvokedTwiceWhenItIsTheStandardAction() {
        val editor = Editor(labelled = false)

        assertEquals(EnterPress.Action,
            EnterPress.run(editor, text, EditorInfo.IME_ACTION_SEND, "Send", EditorInfo.IME_ACTION_SEND))
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), editor.actions)
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aRefusedLabelledActionDoesNotRunTheStandardAction() {
        val editor = Editor(labelled = false)

        assertEquals(EnterPress.Action, EnterPress.run(editor, text, EditorInfo.IME_ACTION_SEND, "Post", 42))
        assertEquals(listOf(42), editor.actions)
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aRefusedLabelledActionWithNoStandardActionDoesNotSendEnter() {
        val editor = Editor(labelled = false)

        assertEquals(EnterPress.Action, EnterPress.run(editor, text, EditorInfo.IME_ACTION_NONE, "Post", 42))
        assertEquals(listOf(42), editor.actions)
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aThrowingActionNeverFallsThroughToEnter() {
        val editor = Editor(labelled = false)
        editor.threw = true

        assertEquals(EnterPress.Action, EnterPress.run(editor, text, EditorInfo.IME_ACTION_UNSPECIFIED, null, 0))
        assertEquals(listOf(EditorInfo.IME_ACTION_UNSPECIFIED), editor.actions)
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aRefusedUnspecifiedActionStillSendsEnter() {
        val editor = Editor(labelled = false)

        assertEquals(EnterPress.Key, EnterPress.run(editor, text, EditorInfo.IME_ACTION_UNSPECIFIED, null, 0))
        assertEquals(listOf(EditorInfo.IME_ACTION_UNSPECIFIED), editor.actions)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), editor.keys)
    }

    @Test fun aTypeNullEditorNeverReceivesAnEditorAction() {
        val editor = Editor(labelled = true)

        assertEquals(EnterPress.Key, EnterPress.run(editor, InputType.TYPE_NULL, EditorInfo.IME_ACTION_DONE, null, 0))
        assertEquals(emptyList<Int>(), editor.actions)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), editor.keys)
    }

    @Test fun aTypeNullEditorNeverReceivesALabelledEditorActionEither() {
        val editor = Editor(labelled = true)

        assertEquals(EnterPress.Key, EnterPress.run(editor, InputType.TYPE_NULL, EditorInfo.IME_ACTION_SEND, "Post", 42))
        assertEquals(emptyList<Int>(), editor.actions)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), editor.keys)
    }

    @Test fun actionNoneIsNeverInvokedAsAnAction() {
        val editor = Editor(labelled = true)

        assertEquals(EnterPress.Key, EnterPress.run(editor, text, EditorInfo.IME_ACTION_NONE, null, 0))
        assertEquals(emptyList<Int>(), editor.actions)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), editor.keys)
    }

    @Test fun aRefusedLabelledActionWithNoActionIdKeepsTheEnterKeyFallback() {
        // A label but no action id of its own (UNSPECIFIED) that the editor refused: Enter falls back to
        // what a field without an action takes, as a refused unspecified standard action does.
        val editor = Editor(labelled = false)
        assertEquals(EnterPress.Key,
            EnterPress.run(editor, text, EditorInfo.IME_ACTION_NONE, "Send", EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(listOf(EditorInfo.IME_ACTION_UNSPECIFIED), editor.actions)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), editor.keys)

        // A multi-line field takes its line break instead of the key.
        val notes = Editor(labelled = false)
        assertEquals(EnterPress.LineBreak,
            EnterPress.run(notes, text or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE, "Send",
                EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(emptyList<Int>(), notes.keys)

        // An accepted labelled action still ends at the action.
        val taken = Editor(labelled = true)
        assertEquals(EnterPress.Action,
            EnterPress.run(taken, text, EditorInfo.IME_ACTION_NONE, "Send", EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(emptyList<Int>(), taken.keys)

        // A labelled action with its own id still ends there when refused, and a thrown one never falls through.
        val ownId = Editor(labelled = false)
        assertEquals(EnterPress.Action, EnterPress.run(ownId, text, EditorInfo.IME_ACTION_NONE, "Post", 42))
        assertEquals(emptyList<Int>(), ownId.keys)

        val threw = Editor(labelled = false)
        threw.threw = true
        assertEquals(EnterPress.Action,
            EnterPress.run(threw, text, EditorInfo.IME_ACTION_NONE, "Send", EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(emptyList<Int>(), threw.keys)
    }
}
