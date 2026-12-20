package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** What showing the keyboard costs on the service's main thread in a cold process and when another field opens after
 * a hide. Robolectric is not a phone and inflates less than one, so these milliseconds are comparative harness numbers;
 * the allocation and settings-read counts are the useful before/after measurement. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardOpenCostTest {
    private fun allocatedBytes() = AllocationProbe.bytes()

    private fun field(packageName: String, id: Int) = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        this.packageName = packageName
        fieldId = id
        initialSelStart = 0; initialSelEnd = 0
    }

    private data class Cost(val ms: Double, val bytes: Long, val settingsReads: Int, val settingsKeys: Map<String, Int>)

    private fun openField(ime: HexKeyboard, prefs: CountingPrefs, packageName: String, id: Int): Cost {
        prefs.resetReads()
        val bytes = allocatedBytes()
        val start = System.nanoTime()
        val info = field(packageName, id)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        return Cost((System.nanoTime() - start) / 1e6, allocatedBytes() - bytes, prefs.reads, prefs.readsByKey)
    }

    @Test fun openingPrintsMainThreadCostAndSettingsReads() {
        val controller = Robolectric.buildService(HexKeyboard::class.java)
        val ime = controller.get()
        val prefs = CountingPrefs()
        // The service has not been created yet: give its lazy TypingPreferences the counting store before anything reads it.
        val delegate = HexKeyboard::class.java.getDeclaredField("feedback\$delegate").apply { isAccessible = true }
        delegate.set(ime, lazy(LazyThreadSafetyMode.NONE) { TypingPreferences(prefs) })
        try {
            prefs.resetReads()
            val createBytes = allocatedBytes()
            val createStart = System.nanoTime()
            controller.create()
            val createMs = (System.nanoTime() - createStart) / 1e6
            val createAllocated = allocatedBytes() - createBytes
            val createSettings = prefs.reads

            val first = openField(ime, prefs, "test.one", 1)
            ime.onFinishInputView(false)
            ime.onWindowHidden()
            ShadowLooper.idleMainLooper()
            val reopen = openField(ime, prefs, "test.two", 2)

            println("latency open service create: %.3f ms, allocated %d B, settings reads %d".format(createMs, createAllocated, createSettings))
            println("latency open first field: %.3f ms, allocated %d B, settings reads %d %s".format(first.ms, first.bytes, first.settingsReads, first.settingsKeys))
            println("latency open another field: %.3f ms, allocated %d B, settings reads %d %s".format(reopen.ms, reopen.bytes, reopen.settingsReads, reopen.settingsKeys))
            assertTrue("the keyboard view exists", serviceView(ime) != null)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    private fun serviceView(ime: HexKeyboard) =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView?
}
