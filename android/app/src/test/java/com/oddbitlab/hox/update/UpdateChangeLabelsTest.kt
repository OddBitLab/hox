package com.oddbitlab.hox.update

import android.content.Context
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateChangeLabelsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun localized(locale: Locale): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }

    @Test fun englishSectionNamesUseTheResources() {
        val english = localized(Locale.ENGLISH)
        assertEquals("New", UpdateChangeLabels.label(english, "New"))
        assertEquals("Better", UpdateChangeLabels.label(english, "Better"))
        assertEquals("Fixed", UpdateChangeLabels.label(english, "Fixed"))
        assertEquals("Changed", UpdateChangeLabels.label(english, "Changed"))
        assertEquals("Worse or removed", UpdateChangeLabels.label(english, "Worse or removed"))
    }

    @Test fun frenchSectionNamesUseTheResources() {
        val french = localized(Locale.FRENCH)
        assertEquals("Nouveau", UpdateChangeLabels.label(french, "New"))
        assertEquals("Amélioré", UpdateChangeLabels.label(french, "Better"))
        assertEquals("Corrigé", UpdateChangeLabels.label(french, "Fixed"))
        assertEquals("Modifié", UpdateChangeLabels.label(french, "Changed"))
        assertEquals("Moins bien ou retiré", UpdateChangeLabels.label(french, "Worse or removed"))
    }

    @Test fun unknownSectionNamesAreShownAsTheyAre() {
        assertEquals("Future section", UpdateChangeLabels.label(localized(Locale.FRENCH), "Future section"))
    }
}
