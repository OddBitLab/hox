package com.oddbitlab.hox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The knob of a switch that is off can be seen on its track (3:1 is the least for a control), in both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SwitchContrastTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** The colours at the middle of the left and of the right knob place. */
    private fun ends(on: Boolean): Pair<Int, Int> {
        compose.activity.setContent { HexTheme { Box(Modifier.testTag("switch")) { SwitchMark(on) } } }
        val at = compose.onNodeWithTag("switch").fetchSemanticsNode().boundsInRoot
        val view = compose.activity.findViewById<View>(android.R.id.content)
        val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(pixels))
        val knob = at.height / 2
        val y = (at.top + knob).toInt()
        return pixels.getPixel((at.left + knob).toInt(), y) to pixels.getPixel((at.right - knob).toInt(), y)
    }

    private fun theSwitchReads() {
        fun colour(id: Int) = compose.activity.getColor(id)
        val (knob, track) = ends(on = false)
        assertEquals(colour(R.color.quiet), knob)
        assertEquals("the track stays", colour(R.color.modifier), track)
        assertTrue("${ColorUtils.calculateContrast(knob, track)}", ColorUtils.calculateContrast(knob, track) >= 4.3)
        assertEquals("on stays as it was", colour(R.color.ink) to colour(R.color.page), ends(on = true))
    }

    @Test fun theOffKnobReadsInTheLightTheme() = theSwitchReads()
    @Test @Config(qualifiers = "+night") fun theOffKnobReadsInTheDarkTheme() = theSwitchReads()
}
