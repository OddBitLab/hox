package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The service-side restart gate, ported from the independent fix: native positive field ids can keep a word;
 * anonymous web inputs cannot. */
class InputRestartPortTest {
    private fun sameInput(restarting: Boolean = true, inField: Boolean = true, typeChanged: Boolean = false,
                          packageName: String? = "app", previousPackage: String? = "app",
                          fieldId: Int = 7, previousFieldId: Int = 7, secure: Boolean = false) =
        InputRestart.sameInput(restarting, inField, typeChanged, packageName, previousPackage,
            fieldId, previousFieldId, secure)

    @Test fun aNativeRestartWithTheSameSelectionCanKeepTyping() {
        assertTrue(InputRestart.typing(sameInput(), selectionAgrees = true, fieldId = 7, initialSelStart = 4, initialSelEnd = 4))
    }

    @Test fun typingDoesNotSurviveADisagreeingSelection() {
        assertFalse(InputRestart.typing(sameInput(), selectionAgrees = false, fieldId = 7, initialSelStart = 4, initialSelEnd = 4))
    }

    @Test fun anonymousWebFieldIdsNeverKeepTyping() {
        for (fieldId in listOf(-1, 0)) {
            assertFalse(InputRestart.typing(sameInput(fieldId = fieldId, previousFieldId = fieldId),
                selectionAgrees = true, fieldId = fieldId, initialSelStart = 4, initialSelEnd = 4))
        }
    }

    @Test fun theKeysOutliveARestartOfTheirOwnBoxOnly() {
        assertTrue(InputRestart.keys(sameInput(), fieldId = 7))
        assertFalse(InputRestart.keys(sameInput(previousFieldId = 8), fieldId = 7))
        assertFalse(InputRestart.keys(sameInput(secure = true), fieldId = 7))
        assertFalse(InputRestart.keys(sameInput(restarting = false), fieldId = 7))
        for (id in listOf(-1, 0)) assertFalse(InputRestart.keys(sameInput(fieldId = id, previousFieldId = id), fieldId = id))
    }

    @Test fun theSameInputCheckRejectsEveryIdentityDifference() {
        assertFalse(sameInput(restarting = false))
        assertFalse(sameInput(inField = false))
        assertFalse(sameInput(typeChanged = true))
        assertFalse(sameInput(packageName = "other"))
        assertFalse(sameInput(packageName = null, previousPackage = null))
        assertFalse(sameInput(previousFieldId = 8))
        assertFalse(sameInput(secure = true))
    }

    @Test fun typingDoesNotSurviveARestartThatReportsNoSelection() {
        assertFalse(InputRestart.typing(sameInput(), selectionAgrees = true, fieldId = 7,
            initialSelStart = -1, initialSelEnd = 4))
        assertFalse(InputRestart.typing(sameInput(), selectionAgrees = true, fieldId = 7,
            initialSelStart = 4, initialSelEnd = -1))
        assertFalse(InputRestart.typing(sameInput(), selectionAgrees = true, fieldId = 7,
            initialSelStart = -1, initialSelEnd = -1))
    }

    @Test fun dictationCanStillUseSelectionEvidenceInAnonymousWebInputs() {
        assertFalse(InputRestart.dictation(sameInput(fieldId = 0, previousFieldId = 0), captureActive = true,
            selectionAgrees = false, fieldId = 0))
        assertTrue(InputRestart.dictation(sameInput(fieldId = 0, previousFieldId = 0), captureActive = true,
            selectionAgrees = true, fieldId = 0))
        assertFalse(InputRestart.dictation(sameInput(), captureActive = false, selectionAgrees = true, fieldId = 7))
    }

    @Test fun aWebViewReusingItsPositiveFieldIdForAnotherInputKeepsTheDictation() {
        val field = DictationField()
        field.started("com.webview")
        val spoken = field.current
        // The same package and positive field id, but the new input reports another selection.
        val sameEditor = InputRestart.dictation(sameInput(), captureActive = true, selectionAgrees = false, fieldId = 7)
        assertFalse("text dictated for the first input must not go into the second", sameEditor)
        field.started("com.webview", sameField = sameEditor)
        assertFalse(field.takes(spoken, connected = true, secure = false))
        assertEquals("com.webview", field.appOf(spoken))
        assertTrue(DictationField.offersKept(field.appOf(spoken), "com.webview", secure = false))
    }

    @Test fun aVerifiedRestartOfTheSameFieldStillCarriesTheDictation() {
        val field = DictationField()
        field.started("com.example")
        val spoken = field.current
        val sameEditor = InputRestart.dictation(sameInput(), captureActive = true, selectionAgrees = true, fieldId = 7)
        assertTrue(sameEditor)
        field.started("com.example", sameField = sameEditor)
        assertTrue(field.takes(spoken, connected = true, secure = false))
    }

    @Test fun aNativeRestartThatReportsNoSelectionIsStillTheSameField() {
        assertTrue(InputRestart.dictation(sameInput(), captureActive = true, selectionAgrees = false, fieldId = 7,
            selectionKnown = false))
    }

    @Test fun anAnonymousRestartWithoutSelectionEvidenceIsAnotherField() {
        assertFalse(InputRestart.dictation(sameInput(fieldId = 0, previousFieldId = 0), captureActive = true,
            selectionAgrees = false, fieldId = 0, selectionKnown = false))
    }
}
