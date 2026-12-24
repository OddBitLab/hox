package com.oddbitlab.hox.speech

import android.content.Context
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.LateFixerHost
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Type's two files as one model on the phone. Its download is in HttpTransferTest, beside the fake source. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TypeModelTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        TypeModel.resetForTest(context)
        TypingPreferences(context).lateCorrection = true
    }

    private fun file(index: Int) = File(context.noBackupFilesDir, TypeModel.files[index].fileName)

    @Test fun thePinnedPairIsFiftyMegabytesOnOurRepository() {
        assertEquals(34_481_739L + 15_125_151L, TypeModel.sizeBytes)
        assertEquals(50, TypeModel.megabytes)
        assertEquals("type-encoder-798d36315074ba3c7f9f50c216d279491d4abbc20a21373c249f69e9bc2daa12.onnx",
            TypeModel.files[0].fileName)
        assertEquals("type-head-07bba7ec769d56eed3fbf4208ae1a4d4273d4d77e50f624cedbcc95061a48c19.onnx",
            TypeModel.files[1].fileName)
    }

    @Test fun aBadFileIsDeletedBeforeItIsEverLoadedAndTypeIsOfferedAgain() {
        TypeFiles.install(context)
        assertTrue(TypeModel.here)
        assertNotNull(TypeModel.verified(context))
        TypeFiles.put(context, 1, ByteArray(TypeFiles.bytes(1).size))
        file(1).setLastModified(1_000L)

        assertNull(TypeModel.verified(context))

        assertFalse(file(1).exists())
        assertFalse(TypeModel.here)
        assertEquals(TypeModel.State.Missing(75), TypeModel.state(context))
    }

    @Test fun deletingTellsTheKeyboardAndEmptiesBothFiles() {
        TypeFiles.install(context)
        var toldWhileFilesThere = false
        TypeModel.listen { toldWhileFilesThere = !TypeModel.here && file(0).exists() && file(1).exists() }

        TypeModel.delete(context)

        assertTrue("the keyboard lets go before the files do", toldWhileFilesThere)
        assertFalse(file(0).exists())
        assertFalse(file(1).exists())
        assertEquals(TypeModel.State.Missing(), TypeModel.state(context))
    }

    @Test fun storageListsItWithItsSizeAndNeverAsALeftOver() {
        TypeFiles.install(context)
        val stored = ModelStorage.list(context, activeSpeechModel(null, false, false, false, false))
        val type = stored.single { it.name == "Type" }
        assertEquals(4_000L, type.sizeBytes)
        assertTrue(ModelStorage.totalBytes(stored) >= 4_000L)
        assertTrue(ModelStorage.inactive(stored).none { it.id == type.id })
        assertTrue(ModelStorage.delete(context, type))
        assertFalse(file(0).exists())
    }

    @Test fun aLaterPinRemovesTheOldFilesAndLeavesTheSwitch() {
        val old = listOf("type-encoder-${"a".repeat(64)}.onnx", "type-head-${"b".repeat(64)}.part")
            .map { File(context.noBackupFilesDir, it).apply { writeText("old") } }
        TypingPreferences(context).lateCorrection = false

        ModelStorage.cleanLeftovers(context)

        old.forEach { assertFalse(it.name, it.exists()) }
        assertEquals(TypeModel.State.Missing(), TypeModel.state(context))
        assertFalse(TypingPreferences(context).lateCorrection)
    }

    @Test fun theKeyboardListensOnlyWhileItLives() {
        val listeners = TypeModel::class.java.getDeclaredField("listeners").apply { isAccessible = true }
            .get(TypeModel) as Set<*>
        val keyboard = Robolectric.buildService(HexKeyboard::class.java).create()
        assertEquals(1, listeners.size)
        keyboard.destroy()
        assertEquals(0, listeners.size)
    }

    @Test fun theKeyboardsFixerFollowsTheFiles() {
        TypeFiles.standIn()
        val fixer = LateFixerHost.create(context, Executor { it.run() })
        assertFalse(fixer.here())
        TypeFiles.install(context)
        assertTrue(fixer.here())
        TypeModel.delete(context)
        assertFalse(fixer.here())
    }

    /** With the real graphs (hox.fixerDir): downloaded files load from private storage, with the packed tables. */
    @Test fun theRealGraphsLoadFromTheDownloadedFiles() {
        val dir = System.getProperty("hox.fixerDir")
        assumeTrue(dir != null)
        listOf("encoder_step_int8.onnx", "decision_head_int8.onnx").forEachIndexed { i, name ->
            File(dir, "fixer/$name").copyTo(file(i), overwrite = true)
        }
        TypeModel.refresh(context)
        assertTrue(TypeModel.here)
        val fixer = LateFixerHost.create(context, Executor { it.run() })

        fixer.warm()
        ShadowLooper.idleMainLooper()

        assertNotNull("the model did not load", fixer.search)
        fixer.release()
    }

    /** No build packs a graph: the build itself fails if one gets in (app/build.gradle.kts). */
    @Test fun noGraphIsPacked() {
        fun walk(path: String): List<String> = context.assets.list(path).orEmpty().flatMap { name ->
            val child = if (path.isEmpty()) name else "$path/$name"
            listOf(child) + if ('.' in name) emptyList() else walk(child)
        }
        val assets = walk("")
        assertTrue(assets.isNotEmpty())
        assertEquals(emptyList<String>(), assets.filter { it.endsWith(".onnx") })
    }
}
