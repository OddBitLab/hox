package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import java.io.File
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A very long copied text is refused before it is hashed — the fingerprint hashes the whole text and a
 * clip can arrive near the binder's cap — while an ordinary clip is still hashed once and never read twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardLongTextTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")
    private val hashedLengths = Collections.synchronizedList(ArrayList<Int>())

    @Before fun reset() {
        ClipboardHistory.deleteAll(context)
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        ClipboardDiagnostics.clearForTest(context)
        hashedLengths.clear()
        ClipboardSeen.fingerprintHookForTest = { hashedLengths += it }
    }

    @After fun clean() {
        ClipboardSeen.fingerprintHookForTest = null
        ClipboardHistory.deleteAll(context)
        ClipboardDiagnostics.clearForTest(context)
    }

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    /** An undated text clip, as Android before 13 delivers it. */
    private fun copy(text: String, announced: Boolean = true) {
        ClipboardHistory.copied(context, ClipDescription("test", arrayOf("text/plain")),
            { ClipData.newPlainText("test", text) }, privateField = false, announced = announced)
    }

    /** An image clip carrying a co-text, as Chrome's Copy image often delivers: a content URI, an image MIME
     * type and the text beside it. */
    private fun copyImageWithCoText(text: String, announced: Boolean = true) {
        val uri = android.net.Uri.parse("content://com.example.images/1")
        val clip = ClipData(ClipDescription("test", arrayOf("image/png", "text/plain")),
            ClipData.Item(text, null, uri))
        ClipboardHistory.copied(context, clip.description, { clip }, privateField = false, announced = announced)
    }

    private fun latestEvent(): String? = ClipboardDiagnostics.events(context).firstOrNull()?.detail

    @Test fun aTextOfAMillionCharactersNeverReachesTheHash() {
        copy("x".repeat(1_000_000))
        assertTrue("a very long text is refused before the hash, hashed lengths: $hashedLengths",
            hashedLengths.none { it > ClipboardRules.MAX_LENGTH })
        assertEquals("nothing of it is kept", emptyList<CopiedText>(), ClipboardHistory.items(context))
        assertTrue("the refusal is logged, latest: ${latestEvent()}", latestEvent()?.startsWith("too long") == true)
    }

    @Test fun theSameOverLongClipPolledAgainIsStillNotHashedOrKept() {
        val huge = "y".repeat(1_000_000)
        copy(huge)
        hashedLengths.clear()
        copy(huge, announced = false) // the keyboard-open poll of the same undated clip
        assertTrue("the poll refuses it before the hash too, hashed lengths: $hashedLengths",
            hashedLengths.none { it > ClipboardRules.MAX_LENGTH })
        assertEquals("the same clip is never imported", emptyList<CopiedText>(), ClipboardHistory.items(context))
    }

    @Test fun anOrdinaryClipIsStillHashedAndNotReadTwice() {
        copy("same")
        assertEquals(listOf("same"), ClipboardHistory.items(context).map { it.text })
        assertTrue("an ordinary text still reaches the hash: $hashedLengths", hashedLengths.contains(4))
        copy("same", announced = false) // the keyboard-open poll of the same undated clip
        assertEquals("the same clip is not imported twice", listOf("same"),
            ClipboardHistory.items(context).map { it.text })
        assertTrue("the poll is refused by the seen fingerprint, latest: ${latestEvent()}",
            latestEvent()?.startsWith("shouldRead=false") == true)
    }

    @Test fun anImageClipsOverLongCoTextNeverReachesTheHash() {
        copyImageWithCoText("x".repeat(1_000_000))
        assertTrue("an image clip's co-text is refused before the hash, hashed lengths: $hashedLengths",
            hashedLengths.none { it > ClipboardRules.MAX_LENGTH })
        assertTrue("the image itself is still taken",
            ClipboardDiagnostics.events(context).any { it.detail.startsWith("image capture started") })
    }

    @Test fun anImageClipWithAnOrdinaryCoTextIsStillRead() {
        copyImageWithCoText("co")
        assertTrue("the ordinary co-text still reaches the hash: $hashedLengths", hashedLengths.contains(2))
        assertTrue("it is not refused as too long",
            ClipboardDiagnostics.events(context).none { it.detail.startsWith("too long") })
    }
}
