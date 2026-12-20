package com.oddbitlab.hox.update

import android.app.Application
import android.content.Context
import com.oddbitlab.hox.speech.CustomGgufInfo
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.ImportResult
import com.oddbitlab.hox.speech.Mox
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Mox version the update check believes the phone has: never the current one when nothing recorded it and
 * no pinned Mox file is here, the pinned one when such a file is, and recorded when a pinned download installs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoxVersionTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)

    @Before fun cleanBefore() {
        prefs.edit().clear().commit()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    @After fun cleanAfter() {
        prefs.edit().clear().commit()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    @Test fun anUnsetMoxVersionDoesNotClaimTheCurrentOne() {
        assertEquals("0", UpdateCenter.installedMoxVersion(context))
    }

    @Test fun aPinnedMoxFileMeansThePinnedVersionEvenWithoutARecordedKey() {
        installPinnedMoxFile()
        assertEquals(UpdateCenter.CURRENT_MOX_VERSION, UpdateCenter.installedMoxVersion(context))
    }

    @Test fun aPinnedDownloadRecordsTheVersion() {
        assertEquals("0", UpdateCenter.installedMoxVersion(context))
        UpdateCenter.recordPinnedMoxInstalled(context)
        assertEquals(UpdateCenter.CURRENT_MOX_VERSION, UpdateCenter.installedMoxVersion(context))
        assertNull("no rollback previous is invented", UpdateCenter.moxPrevious(context))
    }

    @Test fun aRecordedKeyWinsOverTheFiles() {
        prefs.edit().putString("moxVersion", "2.1.0").commit()
        installPinnedMoxFile()
        assertEquals("2.1.0", UpdateCenter.installedMoxVersion(context))
    }

    /** A small file whose manifest entry carries the pinned Mox sha: list() sees it and isMox matches. */
    private fun installPinnedMoxFile() {
        // install() moves into custom-models, which the import flow creates earlier; the test creates it here.
        File(context.noBackupFilesDir, "custom-models").mkdirs()
        val part = File(context.cacheDir, "mox-part.gguf").apply { writeBytes(ByteArray(8)) }
        val result = CustomModels.install(context, part, CustomGgufInfo("cohere_v2", "mox-v2-phone-q4_0"),
            "Mox", 8, Mox.SHA256)
        assertTrue("the pinned file installs: $result", result is ImportResult.Imported)
    }
}