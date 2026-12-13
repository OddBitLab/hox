package com.oddbitlab.hox.keyboard

import android.app.AppOpsManager
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Clipboard access denial rules and the once-only user-facing HyperOS/MIUI hint. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardAccessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        HexProblems.clearForTest(context)
        ClipboardAccessHint.resetForTest(context)
    }

    @After fun clean() = reset()

    @Test fun onlyExplicitlyDeniedClipboardAppOpsCount() {
        assertTrue(ClipboardAccess.denied(AppOpsManager.MODE_IGNORED))
        assertTrue(ClipboardAccess.denied(AppOpsManager.MODE_ERRORED))
        assertFalse(ClipboardAccess.denied(AppOpsManager.MODE_ALLOWED))
        assertFalse(ClipboardAccess.denied(AppOpsManager.MODE_DEFAULT))
        assertFalse(ClipboardAccess.denied(AppOpsManager.MODE_FOREGROUND))
        assertFalse(ClipboardAccess.denied(null))
    }

    @Test fun theClipboardHintIsPlainHoxTextAndRecordedOnlyOnce() {
        assertTrue(ClipboardAccessHint.recordOnce(context))
        assertFalse(ClipboardAccessHint.recordOnce(context))

        val entries = HexProblems.entries(context).filter { it.area == ProblemArea.Clipboard }
        assertEquals(1, entries.size)
        assertEquals(ProblemLevel.Warn, entries.single().level)
        assertEquals(HexProblems.CLIPBOARD_ACCESS_HINT, entries.single().message)
        assertTrue(entries.single().message.startsWith("Hox cannot read the clipboard."))
        assertTrue(entries.single().message.contains("Other permissions"))
        assertFalse(entries.single().message.contains("Hex"))
    }
}
