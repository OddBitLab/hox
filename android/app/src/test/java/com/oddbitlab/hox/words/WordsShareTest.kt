package com.oddbitlab.hox.words

import android.content.Context
import androidx.activity.ComponentActivity
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** My words › Share: every share hands out its own file, so a second share never rewrites the bytes a first
 * share's recipient (Mail, Drive, which read lazily) is still going to read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WordsShareTest {
    private val activity: ComponentActivity by lazy { Robolectric.buildActivity(ComponentActivity::class.java).setup().get() }
    private val context: Context get() = activity

    @After fun clean() {
        File(context.cacheDir, "words-out").deleteRecursively()
    }

    private fun written() = WordsWriter.phone("0.3.23-test", listOf("zorbex"), emptyList(), emptyList(), false)

    @Test fun twoSharesHandOutTwoDifferentFiles() {
        share(context, written())
        share(context, written())
        val files = File(context.cacheDir, "words-out").listFiles().orEmpty()
            .filter { it.name.endsWith(".hexwords") }.sortedBy { it.name }
        assertEquals("each share keeps its own file: ${files.map { it.name }}", 2, files.size)
        assertEquals(written().bytes.toList(), files[0].readBytes().toList())
        assertEquals(written().bytes.toList(), files[1].readBytes().toList())
    }
}