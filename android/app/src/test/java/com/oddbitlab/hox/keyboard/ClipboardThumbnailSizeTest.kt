package com.oddbitlab.hox.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A clipboard-page thumbnail is no bigger than what its card can show, so the cache holds a screenful of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ClipboardThumbnailSizeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun picture(name: String, width: Int, height: Int): ThumbnailSource {
        val file = File(context.cacheDir, "$name.png")
        file.outputStream().use {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return ThumbnailSource("$name:${System.nanoTime()}", file = file)
    }

    private fun pageView() = RoundedThumbnailView(context).apply { cropTop = true }

    private fun load(source: ThumbnailSource, view: ImageView, width: Int, height: Int): Bitmap {
        ClipboardImages.thumbnail(context, source, view, width, height)
        val deadline = System.currentTimeMillis() + 10_000
        while (view.drawable == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertNotNull("decoded", view.drawable)
        return (view.drawable as BitmapDrawable).bitmap
    }

    private fun Bitmap.size() = width to height

    @Test fun aPageThumbnailOfAPhotoOnlyJustCoversItsCard() {
        assertEquals(576 to 432, load(picture("photo", 2016, 1512), pageView(), 576, 432).size())
    }

    @Test fun aPageThumbnailOfAScreenshotKeepsOnlyTheTopThatShows() {
        assertEquals(576 to 432, load(picture("tall", 1080, 2400), pageView(), 576, 432).size())
    }

    @Test fun aSmallPictureIsNotEnlarged() {
        assertEquals(200 to 150, load(picture("small", 200, 150), pageView(), 576, 432).size())
    }

    @Test fun theCentredStripChipKeepsTheWholePicture() {
        assertEquals(144 to 320, load(picture("chip", 1080, 2400), ImageView(context), 144, 144).size())
    }

    @Test fun aScreenfulOfPageThumbnailsStaysCached() {
        val sources = (1..6).map { picture("screen$it", 1080, 2400) }
        sources.forEach { load(it, pageView(), 576, 432) }
        sources.forEach {
            val again = pageView()
            ClipboardImages.thumbnail(context, it, again, 576, 432)
            assertNotNull("answered from the cache, without decoding again", again.drawable)
        }
    }
}
