package com.oddbitlab.hox.speech

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictationFixStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("speech", Context.MODE_PRIVATE)

    @Before fun clear() { prefs.edit().clear().commit() }

    private fun seed(fixes: String?, disabled: Set<String> = emptySet()) {
        val edit = prefs.edit()
        if (fixes == null) edit.remove("dictationFixes") else edit.putString("dictationFixes", fixes)
        if (disabled.isEmpty()) edit.remove("dictationFixesOff")
        else edit.putString("dictationFixesOff", disabled.joinToString("\n"))
        edit.commit()
    }

    private fun assertMatchesReference(raw: String?, disabled: Set<String> = emptySet()) {
        seed(raw, disabled)
        val store = DictationFixStore(context)
        val decoded = DictationFixes.decode(raw.orEmpty())
        val expectedActive = DictationFixes.active(DictationFixes.learned(decoded), disabled)
        val expectedUsable = DictationFixes.usable(decoded, disabled)
        val (active, usable) = store.activeAndUsable()
        assertEquals(expectedActive, active)
        assertEquals(expectedUsable, usable)
        assertEquals(expectedActive, store.active())
        assertEquals(expectedUsable, store.usable())
        assertEquals(DictationFixes.learned(decoded), store.learned())
        assertEquals(decoded.isNotEmpty(), store.hasRecords())
    }

    @Test fun emptyStoreHasNoActiveOrUsableFixes() {
        assertMatchesReference(null)
        assertMatchesReference("")
        assertMatchesReference("\n\n")
    }

    @Test fun smallStoreMatchesTheReferenceDecode() {
        val learned = DictationFix("cloud", "Claude", 2, 0, 1, near = mapOf("<ask" to 2))
        val once = DictationFix("there", "their", 1, 0, 2, near = mapOf("<see" to 1))
        val other = DictationFix("open code", "OpenCode", 2, 0, 3)
        val records = listOf(learned, once, other)
        assertMatchesReference(DictationFixes.encode(records))
        assertMatchesReference(DictationFixes.encode(records), setOf(learned.id, once.id))
    }

    @Test fun malformedStoreMatchesTheReferenceDecode() {
        val good = DictationFix("cloud", "Claude", 2, 0, 1)
        val raw = listOf(
            "garbage",
            "",
            DictationFixes.encode(listOf(good)),
            "only\ttwo",
            "cloud\tClaude\t-1\t0\t1",
            "cloud\tClaude\t2\t-1\t1",
            "open code\tOpenCode\t1\t0\t2",
            "you\t\t2\t0\t1",
            "decode failure\tstill works\t3\t0\t4\tabc",
        ).joinToString("\n")
        assertMatchesReference(raw)
        assertMatchesReference(raw, setOf(good.id))
    }

    @Test fun changedPrefsAreDecodedAgain() {
        val first = listOf(DictationFix("cloud", "Claude", 2, 0, 1))
        seed(DictationFixes.encode(first))
        val store = DictationFixStore(context)
        assertEquals(first, store.activeAndUsable().first)
        val second = listOf(DictationFix("there", "their", 2, 0, 2))
        seed(DictationFixes.encode(second))
        val (active, usable) = store.activeAndUsable()
        assertEquals(second, active)
        assertEquals(second, usable)
        assertTrue(active.none { it.heard == "cloud" })
        assertFalse(usable.isEmpty())
    }
}
