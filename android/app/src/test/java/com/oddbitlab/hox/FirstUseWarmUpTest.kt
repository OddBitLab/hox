package com.oddbitlab.hox

import androidx.test.core.app.ApplicationProvider
import com.oddbitlab.hox.keyboard.ClipboardDiagnostics
import com.oddbitlab.hox.keyboard.ClipboardHistory
import com.oddbitlab.hox.keyboard.ClipboardOffer
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FirstUseWarmUpTest {
    private lateinit var app: android.content.Context

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        resetField(HexProblems, "loaded", null)
        resetField(ClipboardDiagnostics, "loadedRing", null)
        resetField(ClipboardHistory, "loaded", null)
        resetField(ClipboardOffer, "loaded", null)
        resetField(ClipboardOffer, "read", false)
    }

    @Test fun skipsClipboardHistoryAndOfferWhenClipboardHistoryIsOff() {
        TypingPreferences(app).clipboardHistory = false
        FirstUseWarmUp.warm(app)

        assertNotNull(readField(HexProblems, "loaded"))
        assertNotNull(readField(ClipboardDiagnostics, "loadedRing"))
        assertNull(readField(ClipboardHistory, "loaded"))
        assertFalse(readField(ClipboardOffer, "read") as Boolean)
    }

    @Test fun loadsClipboardHistoryAndOfferWhenClipboardHistoryIsOn() {
        TypingPreferences(app).clipboardHistory = true
        FirstUseWarmUp.warm(app)

        assertNotNull(readField(HexProblems, "loaded"))
        assertNotNull(readField(ClipboardDiagnostics, "loadedRing"))
        assertNotNull(readField(ClipboardHistory, "loaded"))
        assertTrue(readField(ClipboardOffer, "read") as Boolean)
    }

    private fun resetField(target: Any, name: String, value: Any?) {
        target::class.java.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private fun readField(target: Any, name: String): Any? =
        target::class.java.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
