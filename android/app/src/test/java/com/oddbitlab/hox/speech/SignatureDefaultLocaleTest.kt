package com.oddbitlab.hox.speech

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The default signature is in the app's language; a signature the person wrote is never changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignatureDefaultLocaleTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun theEnglishDefaultIsUnchanged() {
        assertEquals(Signature.DEFAULT_TEXT, SpeechPreferences(context).signatureText)
        assertEquals("Sent from Hox", SpeechPreferences(context).signatureText)
    }

    @Test
    @Config(qualifiers = "fr-rFR")
    fun theDefaultSignatureIsInTheAppsLanguage() {
        assertEquals("Envoyé depuis Hox", SpeechPreferences(context).signatureText)
    }

    @Test
    @Config(qualifiers = "fr-rFR")
    fun aSignatureThePersonWroteIsNeverChanged() {
        val prefs = SpeechPreferences(context)
        prefs.signatureText = "Bye"
        assertEquals("Bye", prefs.signatureText)
    }

    @Test
    @Config(qualifiers = "fr-rFR")
    fun aWrittenSignatureSurvivesEvenWhenItEqualsTheOldDefault() {
        val prefs = SpeechPreferences(context)
        prefs.signatureText = Signature.DEFAULT_TEXT
        assertEquals(Signature.DEFAULT_TEXT, prefs.signatureText)
    }
}
