package com.oddbitlab.hox

import android.content.Context
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Translations that said something else than the English text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TextFixesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun text(id: Int) = context.getString(id)

    @Test @Config(qualifiers = "zh-rCN")
    fun chineseReportAProblemSharesAReportNotALocation() {
        val report = text(R.string.settings_privacy_feedback)
        assertFalse(report, report.contains("分享位置"))
        assertTrue(report, report.contains("分享到哪里"))
    }

    @Test @Config(qualifiers = "de-rDE")
    fun germanKeepsSieAtThePinLimit() {
        assertEquals("Höchstens 20 angeheftet. Lösen Sie eines.", text(R.string.keyboard_clipboard_pin_limit))
    }

    @Test @Config(qualifiers = "tr-rTR")
    fun turkishKeepsThePoliteFormAtThePinLimit() {
        assertEquals("En fazla 20 sabit. Birinin sabitlemesini kaldırın.", text(R.string.keyboard_clipboard_pin_limit))
    }

    @Test fun chineseSaysYouOneWay() {
        for (file in File("src/main/res/values-zh-rCN").listFiles().orEmpty())
            assertFalse(file.name, file.readText().contains("您"))
    }

    @Test @Config(qualifiers = "fr-rFR")
    fun frenchUsesAndroidsOwnWordForItsSettings() {
        for (id in listOf(R.string.setup_settings, R.string.setup_mic_settings_action,
            R.string.setup_mic_settings_hint, R.string.setup_keyboard_detail, R.string.setup_keyboard_enable_action,
            R.string.model_open_settings,
            R.string.keyboard_tool_settings)) {
            val value = text(id)
            assertTrue(value, value.contains("paramètres", ignoreCase = true))
            assertFalse(value, value.contains("réglages", ignoreCase = true))
        }
        // Android's own name for Quick Settings.
        assertTrue(text(R.string.quick_dictation).contains("réglages rapides"))
    }

    private fun signatureExampleIsTheDefault() {
        val detail = text(R.string.signature_detail)
        assertTrue(detail, detail.contains("“" + text(R.string.signature_default) + "”"))
    }

    @Test @Config(qualifiers = "tr-rTR")
    fun turkishProblemsAndSignatureTexts() {
        signatureExampleIsTheDefault()
        assertFalse(text(R.string.problems_detail).contains("uzunluklar"))
    }

    @Test @Config(qualifiers = "zh-rCN")
    fun chineseTexts() {
        signatureExampleIsTheDefault()
        assertFalse(text(R.string.problems_detail).contains("错误类；"))
        val clear = context.resources.getQuantityString(R.plurals.keyboard_clipboard_clear_confirm, 3, 3)
        assertFalse("images are cleared too", clear.contains("文字"))
        val steps = context.resources.getQuantityString(R.plurals.home_finish_setup, 2, 2)
        for (value in listOf(steps, context.getString(R.string.home_ready_downloading, 4),
            context.getString(R.string.settings_layout_follows, "English"),
            context.getString(R.string.model_loading, 4))) assertFalse(value, value.contains(", "))
    }

    @Test @Config(qualifiers = "es-rES")
    fun spanishDeletingTheActiveModelPromisesNoBuiltInOne() {
        assertEquals("Es el modelo activo. Hox usará otro modelo del teléfono o te pedirá que descargues uno.",
            text(R.string.speech_model_delete_active))
    }
}
