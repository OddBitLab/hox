package com.oddbitlab.hox.keyboard

import android.content.ClipboardManager
import android.content.Context
import java.io.ByteArrayInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The image paste fallback: it reuses Android's clipboard and marks Hox's own copy so history does not duplicate it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardSystemCopyTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() = ClipboardHistory.deleteAll(context)

    @Test fun copyingAnImageToAndroidsClipboardMarksItAsHoxsOwnCopy() {
        val bytes = ByteArray(128) { it.toByte() }
        val image = ClipboardImages.copyStream(ByteArrayInputStream(bytes), ClipboardImages.dir(context), "image/png")!!
        val item = CopiedText("", System.currentTimeMillis(), image = image)

        assertTrue(ClipboardSystemCopy.copy(context, item))
        val clipboard = context.getSystemService(ClipboardManager::class.java)!!
        val clip = clipboard.primaryClip
        assertNotNull(clip)
        assertTrue("the fallback copy is marked as Hox's own",
            clip!!.description.extras?.getBoolean(ClipboardRules.OWN) == true)
        assertEquals(image.mimeType, clip.description.getMimeType(0))

        ClipboardHistory.copied(context, clip.description, { clip }, privateField = false, announced = true)
        assertTrue("Hox's own fallback copy must not enter history again",
            ClipboardHistory.items(context).none { it.image?.file == image.file })
    }
}
