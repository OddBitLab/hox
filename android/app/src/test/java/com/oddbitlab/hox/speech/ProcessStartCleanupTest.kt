package com.oddbitlab.hox.speech

import android.app.Application
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The leftover cleanup runs at every process start (the app, the IME, the quick-settings activities), not only
 * when MainActivity opens: a keyboard-only upgrader must not keep stale model files forever. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProcessStartCleanupTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun theProcessStartRemovesAnOldPinnedModelFile() {
        val cleanedOnce = ModelStorage::class.java.getDeclaredField("cleanedOnce")
        cleanedOnce.isAccessible = true
        (cleanedOnce.get(ModelStorage) as AtomicBoolean).set(false)
        val old = File(context.noBackupFilesDir, "whisper-small-${"0".repeat(64)}.bin").apply { writeBytes(ByteArray(8)) }
        context.onCreate()
        val deadline = System.currentTimeMillis() + 5_000
        while (old.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse("the process start removed the old-hash model file", old.exists())
    }
}