package com.oddbitlab.hox.keyboard

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import android.widget.ImageView
import com.oddbitlab.hox.HexApplication
import com.oddbitlab.hox.speech.SpeechModel
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Memory running short drops the cached thumbnails; a page still showing them redraws without a blank frame. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = HexApplication::class)
class ClipboardThumbnailTrimTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val cache get() = ClipboardImages::class.java.getDeclaredField("cache").apply { isAccessible = true }
        .get(ClipboardImages) as LruCache<*, *>

    @Before fun reset() {
        SpeechModel.resetDictatingForTest()
        ClipboardImages.trimMemory()
        // A phone with memory to spare.
        val memory = ActivityManager.MemoryInfo().apply { availMem = 3_000_000_000L }
        Shadows.shadowOf(context.getSystemService(ActivityManager::class.java)).setMemoryInfo(memory)
    }
    @After fun clean() = SpeechModel.resetDictatingForTest()

    private fun trim(level: Int) = (RuntimeEnvironment.getApplication() as HexApplication).onTrimMemory(level)

    private fun picture(): ThumbnailSource {
        val file = File(context.cacheDir, "trim-${System.nanoTime()}.png")
        file.outputStream().use {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return ThumbnailSource(file.name, file = file)
    }

    private fun load(source: ThumbnailSource): ImageView {
        val view = ImageView(context)
        ClipboardImages.thumbnail(context, source, view, 32, 32)
        val deadline = System.currentTimeMillis() + 10_000
        while (view.drawable == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertNotNull("decoded", view.drawable)
        return view
    }

    private val ImageView.bitmap get() = (drawable as BitmapDrawable).bitmap

    @Test fun backgroundPressureEmptiesTheCacheEvenDuringADictation() {
        load(picture())
        SpeechModel.dictationStarted()
        trim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(0, cache.size())
    }

    @Test fun anOrdinaryHideKeepsTheCache() {
        load(picture())
        val before = cache.size()
        assertTrue(before > 0)
        trim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(before, cache.size())
    }

    @Test fun aRedrawWhileThePictureIsStillOnScreenShowsItAtOnce() {
        val source = picture()
        val onScreen = load(source)
        trim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        val redrawn = ImageView(context)
        ClipboardImages.thumbnail(context, source, redrawn, 32, 32)
        assertNotNull("no blank frame", redrawn.drawable)
        assertSame(onScreen.bitmap, redrawn.bitmap)
    }
}
