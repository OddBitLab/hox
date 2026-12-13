package com.oddbitlab.hox.speech

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelStorageTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun onlyKnownDownloadedFilesAndImportedGgufsAreDeletable() {
        val root = context.noBackupFilesDir
        assertTrue(ModelStorage.allowedModelFile(root, File(root, ModelStore.small.fileName)))
        assertTrue(ModelStorage.allowedModelFile(root, File(root, ModelStore.english.fileName)))
        assertTrue(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(root, "settings.json")))
        assertFalse(ModelStorage.allowedModelFile(root, File(root, "abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "../abc.gguf")))
        assertFalse(ModelStorage.allowedModelFile(root, File(File(root, "custom-models"), "abc.bin")))
    }

    @Test fun theActiveModelIsNeverOfferedForDeletion() {
        val root = context.noBackupFilesDir
        val file = File(root, ModelStore.small.fileName)
        val active = StoredSpeechModel("whisper-small", "Whisper Small", file, 10, active = true, custom = false)
        val inactive = StoredSpeechModel("parakeet", "Parakeet English", File(root, ModelStore.english.fileName), 20,
            active = false, custom = false)
        assertEquals(listOf(inactive), ModelStorage.inactive(listOf(active, inactive)))
        assertFalse(ModelStorage.delete(context, active))
    }

    @Test fun aReplacementOfferNeedsASuccessfulLoadAndHasInactiveFiles() {
        val root = context.noBackupFilesDir
        val active = StoredSpeechModel("mox", "Mox", File(File(root, "custom-models"), "mox.gguf"), 30, active = true, custom = true)
        val old = StoredSpeechModel("whisper-small", "Whisper Small", File(root, ModelStore.small.fileName), 10,
            active = false, custom = false)
        val models = listOf(active, old)
        val choice = ActiveSpeechModel(SpeechModelKind.Custom, "mox")
        assertEquals(emptyList<StoredSpeechModel>(), ModelStorage.replacementOffer(choice, models, loadedOnce = false, alreadyOffered = false))
        assertEquals(listOf(old), ModelStorage.replacementOffer(choice, models, loadedOnce = true, alreadyOffered = false))
        assertEquals(emptyList<StoredSpeechModel>(), ModelStorage.replacementOffer(choice, models, loadedOnce = true, alreadyOffered = true))
    }
}
