package com.oddbitlab.hox.keyboard

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A lock screen can show the keyboard in a notification's reply: nothing copied or captured is shown or collected
 * then, nothing typed is learned, and unlocking brings it all back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LockedPhoneTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var controller: ServiceController<HexKeyboard>
    private lateinit var ime: HexKeyboard

    @Before fun setUp() {
        ScreenshotSwitchRegressionTest.TestMediaProvider.reset()
        Robolectric.setupContentProvider(ScreenshotSwitchRegressionTest.TestMediaProvider::class.java, "media")
        ClipboardHistory.deleteAll(context)
        ClipboardOffer.clear(context)
        screenshotPrefs().edit().clear().commit()
        controller = Robolectric.buildService(HexKeyboard::class.java)
        ime = controller.create().get()
        ime.feedback.keyboardTools = true
        ime.feedback.offerCopied = true
        if (!ime.feedback.clipboardHistory) ime.setClipboardHistory(true)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("t", "secret code"))
        ClipboardHistory.copied(context, ClipDescription("t", arrayOf("text/plain")),
            { ClipData.newPlainText("t", "secret code") }, privateField = false)
        ClipboardHistory.flush()
    }

    @After fun tearDown() {
        runCatching { controller.destroy() }
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        ClipboardOffer.clear(context)
        screenshotPrefs().edit().clear().commit()
        ScreenshotSwitchRegressionTest.TestMediaProvider.reset()
        locked(false)
    }

    private fun screenshotPrefs() = context.getSharedPreferences("screenshot_history", Context.MODE_PRIVATE)

    private fun locked(on: Boolean) =
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(on)

    private fun broadcast(action: String) {
        context.sendBroadcast(Intent(action))
        ShadowLooper.idleMainLooper()
    }

    private fun field(type: Int = InputType.TYPE_CLASS_TEXT) = EditorInfo().apply {
        inputType = type
        packageName = "example.messages"
        fieldId = 1
    }

    private fun open(info: EditorInfo = field()) {
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        strip().notice(null)
        strip().update()
    }

    private fun keyboard() = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
    private fun part(name: String) = KeyboardView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(keyboard())
    private fun strip() = part("strip") as StripView
    private fun menu() = part("menu") as SpeechMenu
    private fun shown(name: String) =
        (StripView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(strip()) as View).visibility == View.VISIBLE

    private fun menuRows(): List<String> {
        fun all(view: View): List<View> = listOf(view) +
            ((view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        return all(menu()).mapNotNull { it.contentDescription?.toString() }
    }

    private val clipboardRow get() = context.getString(com.oddbitlab.hox.R.string.keyboard_menu_clipboard)

    @Test fun anUnlockedPhoneOffersTheCopy() {
        open()
        assertTrue(shown("copyRow"))
        keyboard().openMenu()
        assertTrue(menuRows().any { it.startsWith(clipboardRow) })
        assertTrue(ime.engine.learnsTyping)
    }

    @Test fun aLockedPhoneShowsNothingCopied() {
        locked(true)
        open()
        assertFalse(shown("copyRow"))
        assertFalse(shown("toolClipboard"))
        assertFalse(shown("toolPaste"))
        keyboard().openMenu()
        assertFalse(menuRows().any { it.startsWith(clipboardRow) })
    }

    @Test fun unlockingWithTheKeyboardOpenBringsItAllBack() {
        locked(true)
        open()
        locked(false)
        broadcast(Intent.ACTION_USER_PRESENT)
        assertTrue(shown("copyRow"))
        assertTrue(ime.engine.learnsTyping)
        keyboard().openMenu()
        assertTrue(menuRows().any { it.startsWith(clipboardRow) })
    }

    @Test fun lockingWithTheClipboardPageOpenClosesIt() {
        open()
        keyboard().openClipboard()
        assertEquals(View.VISIBLE, menu().visibility)
        locked(true)
        broadcast(Intent.ACTION_SCREEN_ON)
        assertEquals(View.GONE, menu().visibility)
        assertFalse(shown("copyRow"))
    }

    @Test fun aBroadcastWithoutALockChangeLeavesTheMenuOpen() {
        open()
        keyboard().openClipboard()
        broadcast(Intent.ACTION_SCREEN_ON)
        assertEquals(View.VISIBLE, menu().visibility)
    }

    @Test fun nothingTypedOnALockedPhoneIsLearnedAndTheFieldItselfIsNotPrivate() {
        locked(true)
        open()
        assertFalse(ime.engine.learnsTyping)
        assertFalse(ime.engine.privateField)
    }

    @Test fun aPrivateFieldStaysPrivateAfterUnlocking() {
        locked(true)
        open(field().apply { imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING })
        locked(false)
        broadcast(Intent.ACTION_USER_PRESENT)
        assertFalse(ime.engine.learnsTyping)
        assertTrue(ime.engine.privateField)
        open(field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(ime.engine.secure)
        assertTrue(ime.engine.privateField)
    }

    @Test fun screenshotsAreNeitherOfferedNorCollectedWhileLocked() {
        shadowOf(ime).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        ime.feedback.offerScreenshot = true
        ScreenshotSwitchRegressionTest.TestMediaProvider.rows = listOf(
            ScreenshotSwitchRegressionTest.TestMediaProvider.Row(31, System.currentTimeMillis() / 1000 - 5, 0))
        locked(true)
        open()
        settle()
        assertNull(ime.screenshotOffer)
        assertFalse(shown("shotRow"))
        assertEquals(0, ScreenshotSwitchRegressionTest.TestMediaProvider.queries)
        assertEquals(0, ClipboardHistory.items(context).count { it.isImage })

        locked(false)
        broadcast(Intent.ACTION_USER_PRESENT)
        val until = System.currentTimeMillis() + 3_000
        while ((ime.screenshotOffer == null || ClipboardHistory.items(context).none { it.isImage }) &&
            System.currentTimeMillis() < until) settle()
        assertNotNull(ime.screenshotOffer)
        assertEquals(1, ClipboardHistory.items(context).count { it.isImage })
    }

    private fun settle() {
        Thread.sleep(100)
        ShadowLooper.idleMainLooper()
    }
}
