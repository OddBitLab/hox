package com.oddbitlab.hox.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.oddbitlab.hox.R
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Real renders of ClipboardPage's own Kotlin Views: measured, laid out and drawn with Robolectric native graphics. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ClipboardPageScreenshotTest {
    private enum class State { Populated, Empty, Off, Menu, Clear, Shot, Partial }

    @Test fun rendersRealClipboardStates() {
        val output = outputDirectory()
        output.mkdirs()
        val written = mutableListOf<File>()
        for (night in listOf(false, true)) {
            for (state in State.entries) written += render(state, night, output)
        }
        assertEquals(14, written.distinctBy { it.name }.size)
        written.forEach {
            assertTrue(it.isFile)
            assertTrue(it.name, it.length() > 4_000)
        }
    }

    private fun render(state: State, night: Boolean, output: File): File {
        val context = context(night)
        val density = context.resources.displayMetrics.density
        assertTrue("density $density", density >= 2.625f)
        seedHistory(when (state) {
            State.Empty, State.Off -> emptyList()
            State.Shot, State.Partial -> shotItems(context, System.currentTimeMillis())
            else -> sampleItems(context, System.currentTimeMillis())
        })

        val panel = FrameLayout(context).apply { setBackgroundColor(context.getColor(R.color.keyboard)) }
        val scroll = FixedChildScrollView(context).apply { isFillViewport = true; fixedChildHeight = true }
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        var on = state != State.Off
        lateinit var page: ClipboardPage
        page = ClipboardPage(context, body,
            paste = {},
            redraw = { page.fill() },
            historyOn = { on },
            setHistory = { on = it },
            screenshotMissing = { state == State.Partial },
            screenshotAccess = { if (state == State.Partial) ScreenshotRules.Access.Partial else ScreenshotRules.Access.Full })
        if (state == State.Clear) page.clearing = true
        page.fill()
        when (state) {
            State.Menu -> {
                val target = findTag(panel, "A note with enough text to show a multi-line clipboard tile in the panel")
                    ?: error("Clipboard tile not found")
                assertTrue(target.performLongClick())
                ShadowLooper.idleMainLooper()
            }
            else -> Unit
        }

        val width = (412f * density).roundToInt()
        val height = ((4 * KeyboardMetrics.ROW + KeyboardMetrics.BOTTOM + KeyboardMetrics.ROW1_REACH) * density).roundToInt()
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        panel.layout(0, 0, width, height)
        waitForThumbnails(panel)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        panel.draw(Canvas(bitmap))
        val prefix = System.getenv("HOX_CLIPBOARD_SHOT_PREFIX") ?: "job2-clipboard"
        val file = File(output, "$prefix-${state.name.lowercase()}-${if (night) "dark" else "light"}.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(width, bitmap.width)
        assertEquals(height, bitmap.height)
        assertTrue("$file looks blank", distinctColors(bitmap) > 20)
        seedHistory(emptyList())
        return file
    }

    private fun context(night: Boolean): Context {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration)
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        configuration.orientation = Configuration.ORIENTATION_PORTRAIT
        configuration.screenWidthDp = 412
        configuration.smallestScreenWidthDp = 412
        configuration.screenHeightDp = 892
        return app.createConfigurationContext(configuration)
    }

    /** The job fixture: three text items, one image and one pinned item. Times exercise the meta line. */
    private fun sampleItems(context: Context, now: Long): List<CopiedText> {
        val image = generatedImage(context, Color.rgb(34, 116, 96), Color.rgb(238, 183, 84))
        return listOf(
            CopiedText("Pickup at 18:30\nNorth entrance", now - 26 * 60 * 60_000L, pinned = true),
            CopiedText("A note with enough text to show a multi-line clipboard tile in the panel", now - 2 * 60_000L),
            CopiedText("", now - 12 * 60_000L, image = image),
            CopiedText("Kitchen table\n2 m linen fabric\nBrass handles", now - 45 * 60_000L),
        )
    }

    private fun shotItems(context: Context, now: Long) = listOf(
        CopiedText("", now, image = generatedImage(context, Color.rgb(36, 105, 92), Color.rgb(238, 198, 92))),
        CopiedText("A text item below the new screenshot", now - 8 * 60_000L),
    )

    private fun generatedImage(context: Context, background: Int, foreground: Int): CopiedImage {
        val bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = foreground }
        canvas.drawCircle(74f, 72f, 44f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(118f, 42f, 202f, 118f, paint)
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return ClipboardImages.copyStream(ByteArrayInputStream(bytes), ClipboardImages.dir(context), "image/png")
            ?: error("Generated clipboard image was not kept")
    }

    private fun seedHistory(items: List<CopiedText>) {
        val field = ClipboardHistory::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(ClipboardHistory, items)
    }

    private fun allViews(view: View): List<View> = listOf(view) + ((view as? ViewGroup)?.let { group ->
        (0 until group.childCount).flatMap { allViews(group.getChildAt(it)) }
    } ?: emptyList())

    private fun findTag(view: View, tag: String) = allViews(view).firstOrNull { (it.tag as? ClipboardTileTag)?.id == tag }
    private fun findDescription(view: View, description: String) =
        allViews(view).firstOrNull { it.contentDescription?.toString() == description }

    private fun waitForThumbnails(view: View) {
        fun pending(v: View): Boolean {
            if (v is ImageView && v.tag is String && v.drawable == null) return true
            return (v as? ViewGroup)?.let { group -> (0 until group.childCount).any { pending(group.getChildAt(it)) } } == true
        }
        repeat(200) {
            ShadowLooper.idleMainLooper()
            if (!pending(view)) return
            Thread.sleep(5)
        }
        assertTrue("clipboard image thumbnails did not decode", !pending(view))
    }

    private fun distinctColors(bitmap: Bitmap): Int {
        val colors = HashSet<Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                colors += bitmap.getPixel(x, y)
                x += 17
            }
            y += 17
        }
        return colors.size
    }

    private fun outputDirectory(): File =
        System.getenv("HOX_CLIPBOARD_SHOT_DIR")?.let(::File) ?: File("build/outputs/clipboard-screenshots")
}
