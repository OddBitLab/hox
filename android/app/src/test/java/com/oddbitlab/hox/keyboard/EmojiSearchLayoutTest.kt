package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.core.view.children
import com.oddbitlab.hox.speech.Spoken
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** The open search follows the keyboard's layout, Turkish included, which has no typing model; TalkBack names
 * follow the app's language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EmojiSearchLayoutTest {
    private var ime: HexKeyboard? = null

    @After fun clean() { ime?.onDestroy() }

    /** The spoken names of the results for [query] on [layout], by emoji. */
    private fun search(layout: Spoken, query: String): Map<String, String> {
        val service = Robolectric.buildService(HexKeyboard::class.java).create().get().also { ime = it }
        service.feedback.layout = layout
        service.feedback.emojiSearch = true
        val info = EditorInfo().apply { packageName = "com.example.notes" }
        service.onStartInput(info, false)
        val view = service.onCreateInputView() as View
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        service.onStartInputView(info, false)
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        ShadowLooper.idleMainLooper()
        val keyboard = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }
            .get(service) as KeyboardView
        keyboard.openEmoji()
        val keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(keyboard) as KeyPlaneView
        KeyPlaneView::class.java.getDeclaredMethod("beginSearch").apply { isAccessible = true }.invoke(keys)
        service.engine.emojiQuery!!.type(query)
        val worker = HexKeyboard::class.java.getDeclaredField("words").apply { isAccessible = true }
            .get(service) as ExecutorService
        worker.submit {}.get(30, TimeUnit.SECONDS)
        ShadowLooper.idleMainLooper()
        val results = KeyPlaneView::class.java.getDeclaredField("search").apply { isAccessible = true }.get(keys) as View
        val found = LinkedHashMap<String, String>()
        fun walk(v: View) {
            if (v is TextView && v.isFocusable && v.contentDescription != null) found[v.text.toString()] = v.contentDescription.toString()
            if (v is ViewGroup) v.children.forEach(::walk)
        }
        walk(results)
        return found
    }

    @Test fun aTurkishLayoutSearchesTurkishAndKeepsEnglishNamesInAnEnglishApp() {
        assertEquals("dog face", search(Spoken.Turkish, "kopek")["🐶"])
    }

    @Test @Config(qualifiers = "tr") fun aTurkishAppReadsTurkishNames() {
        assertEquals("köpek yüzü", search(Spoken.Turkish, "kopek")["🐶"])
    }

    @Test @Config(qualifiers = "nb") fun aNorwegianAppReadsNorwegianNames() {
        assertEquals("hundefjes", search(Spoken.Norwegian, "hund")["🐶"])
    }

    @Test fun anEnglishLayoutStaysEnglishOnly() {
        assertEquals(null, search(Spoken.English, "kopek")["🐶"])
    }
}
