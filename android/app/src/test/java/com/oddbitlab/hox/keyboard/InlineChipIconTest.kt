package com.oddbitlab.hox.keyboard

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.VersionUtils
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A password manager draws its chip with the style Hox asks for, and its icon can have any size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
@SuppressLint("RestrictedApi")
class InlineChipIconTest {
    private lateinit var ime: HexKeyboard

    @Before fun create() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.passwordManagerSuggestions = true
        // Hox asks for chips only once its window is on the screen.
        ime.getSystemService(WindowManager::class.java).addView(ime.window!!.window!!.decorView, WindowManager.LayoutParams())
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After fun destroy() {
        runCatching { ime.onDestroy() }
    }

    @Test fun aBigIconIsShrunkWholeAndNeverCut() = everySizeIsWhole(alone = false)

    /** Managers pin a chip that is their icon and nothing else. */
    @Test fun aBigIconAloneIsShrunkWholeAndNeverCut() = everySizeIsWhole(alone = true)

    private fun everySizeIsWhole(alone: Boolean) {
        for (px in listOf(48, 72, 144, 324)) {
            val icon = drawn(px, alone)
            val shown = FloatArray(9).also { icon.imageMatrix.getValues(it) }[Matrix.MSCALE_X] * px
            assertTrue("$px px icon is not on the chip", icon.width > 0 && icon.height > 0)
            assertTrue("$px px icon is cut: $shown in ${icon.width}x${icon.height}",
                shown <= icon.width + 1 && shown <= icon.height + 1)
            assertTrue("$px px icon is wider than 20 dp", icon.width <= 60)
        }
    }

    /** The chip's icon view once laid out in a chip as tall as the strip's. */
    private fun drawn(px: Int, alone: Boolean): ImageView {
        assertTrue("window", ime.window!!.window!!.decorView.isAttachedToWindow)
        val spec = ime.onCreateInlineSuggestionsRequest(Bundle())!!.inlinePresentationSpecs.first()
        val style = InlineSuggestionUi.fromBundle(
            VersionUtils.readStyleByVersion(spec.style, UiVersions.INLINE_UI_VERSION_1)!!)!!
        val tap = PendingIntent.getActivity(ime, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val content = InlineSuggestionUi.newContentBuilder(tap).setContentDescription("Test Shop")
            .apply { if (!alone) setTitle("Test Shop").setSubtitle("jane@example.com") }
            .setStartIcon(Icon.createWithBitmap(Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888))).build()
        val chip = InlineSuggestionUi.render(ime, content, style)
        val height = spec.maxSize.height
        chip.measure(View.MeasureSpec.makeMeasureSpec(spec.maxSize.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        chip.layout(0, 0, chip.measuredWidth, height)
        val icons = images(chip).filter { it.drawable != null }
        assertEquals(1, icons.size)
        return icons.single()
    }

    private fun images(view: View): List<ImageView> = when (view) {
        is ImageView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { images(view.getChildAt(it)) }
        else -> emptyList()
    }
}
