package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The setup layout preview is left-to-right like the keyboard itself, even under a right-to-left system
 * language: Q stays at the left edge, as on the real keys. The RTL condition is provided explicitly,
 * because Robolectric did not propagate the ldrtl qualifier into Compose's layout direction (with the
 * qualifier alone this test passed on the unpatched code). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ldrtl-w412dp-h892dp-xxhdpi")
class RtlPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun thePreviewDoesNotMirrorUnderAnRtlSystem() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                HexTheme {
                    LayoutTopRowPreview(spoken = Spoken.English)
                }
            }
        }
        val q = compose.onNodeWithText("Q").getBoundsInRoot()
        val p = compose.onNodeWithText("P").getBoundsInRoot()
        assertTrue("Q (left edge on the real keyboard) must stay left of P, got Q=$q P=$p", q.left < p.left)
    }

    @Test fun theFrenchPreviewKeepsAAtTheLeftEdge() {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                HexTheme {
                    LayoutTopRowPreview(spoken = Spoken.French)
                }
            }
        }
        // AZERTYUIOP: A first, P last.
        val a = compose.onNodeWithText("A").getBoundsInRoot()
        val p = compose.onNodeWithText("P").getBoundsInRoot()
        assertTrue("AZERTY starts with A at the left edge, got A=$a P=$p", a.left < p.left)
    }
}
