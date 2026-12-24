package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class LetterFeedbackTest {
    private fun showHold(options: List<String>, keyLeft: Int = 200): LetterFeedback {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val host = FrameLayout(activity)
        val key = View(activity)
        host.addView(key)
        host.layout(0, 0, 1080, 600)
        key.layout(keyLeft, 200, keyLeft + 100, 320)
        val feedback = LetterFeedback(host, KeyPaints(activity, KeyColor.Automatic))
        feedback.hold(key, listOf(options))
        return feedback
    }

    @Test fun frenchEHasEAcuteFirstAndSelectedNoPlainEAndDigitLast() {
        val holds = LetterFeedback.holds('e', "fr", '3')
        assertEquals(listOf("é", "è", "ê", "ë", "ē", "ę", "ė", "3"), holds)
        assertEquals("é", holds.first())
        assertFalse("e" in holds)
        assertEquals("3", holds.last())
        assertEquals("é", showHold(holds, keyLeft = 220).selected())
    }

    @Test fun frenchUppercaseEHasCapitalEAcuteFirstAndSelected() {
        val holds = LetterFeedback.holds('E', "fr", '3')
        assertEquals(listOf("É", "È", "Ê", "Ë", "Ē", "Ę", "Ė", "3"), holds)
        assertFalse("E" in holds)
        assertEquals("3", holds.last())
        assertEquals("É", showHold(holds, keyLeft = 220).selected())
    }

    @Test fun frenchAccentedKeysFollowUsageOrderAndSelectFirstUnderFinger() {
        val a = LetterFeedback.holds('a', "fr", '1')
        assertEquals(listOf("à", "â", "æ"), a.take(3))
        assertFalse("a" in a)
        assertEquals("1", a.last())

        val u = LetterFeedback.holds('u', "fr", '7')
        assertEquals(listOf("ù", "û", "ü"), u.take(3))
        assertFalse("u" in u)
        assertEquals("7", u.last())

        val i = LetterFeedback.holds('i', "fr", '8')
        assertEquals(listOf("î", "ï"), i.take(2))
        assertFalse("i" in i)
        assertEquals("8", i.last())

        val o = LetterFeedback.holds('o', "fr", '9')
        assertEquals(listOf("ô", "œ"), o.take(2))
        assertFalse("o" in o)
        assertEquals("9", o.last())
        // Right-side keys reverse visually away from the edge but still select the most-used accent under the finger.
        assertEquals("ô", showHold(o, keyLeft = 860).selected())

        val c = LetterFeedback.holds('c', "fr", null)
        assertEquals(listOf("ç", "ć", "č"), c)
        assertFalse("c" in c)
    }

    @Test fun keysWithoutAccentsStillKeepTheirDigitOnly() {
        assertEquals(listOf("4"), LetterFeedback.holds('r', "fr", '4'))
        assertEquals(listOf("5"), LetterFeedback.holds('t', "fr", '5'))
        assertEquals("4", showHold(LetterFeedback.holds('r', "fr", '4')).selected())
    }

    @Test fun everyLanguageOmitsPlainBaseLetterFromAccentOptions() {
        val languages = listOf("en", "fr", "es", "it", "de", KeyboardLetters.COMPACT_GERMAN,
            "pt", "nb", "hu", KeyboardLetters.HUNGARIAN_QWERTY, "sv", "tr")
        for (lang in languages) {
            for (c in "aeiou") {
                val opts = LetterFeedback.options(c, lang)
                assertFalse("$lang '$c' must not include plain base letter: $opts", c.toString() in opts)
            }
        }
    }

    /** Polish has no layout of its own and types on English's keys. */
    @org.junit.Test fun everyPolishLetterIsHeldOnEnglishKeys() {
        val bases = mapOf('ą' to 'a', 'ć' to 'c', 'ę' to 'e', 'ł' to 'l', 'ń' to 'n', 'ó' to 'o', 'ś' to 's', 'ź' to 'z', 'ż' to 'z')
        for ((letter, key) in bases) {
            org.junit.Assert.assertTrue("$letter", letter.toString() in LetterFeedback.options(key, "en"))
            org.junit.Assert.assertTrue("$letter", letter.uppercase() in LetterFeedback.options(key.uppercaseChar(), "en"))
        }
        // At the end: nobody's usual slide moves.
        org.junit.Assert.assertEquals(listOf("à", "á", "â", "ä", "æ", "ã", "å", "ā", "ą"), LetterFeedback.options('a', "en"))
    }
}
