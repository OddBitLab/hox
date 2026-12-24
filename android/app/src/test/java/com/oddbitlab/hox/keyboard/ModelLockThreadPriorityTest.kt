package com.oddbitlab.hox.keyboard

import android.os.Process
import com.oddbitlab.hox.speech.SpeechWordFrequencies
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The threads that open typing models hold a lock the first keyboard showing needs, so neither runs below normal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelLockThreadPriorityTest {
    private fun executor(owner: Any, name: String) =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as ExecutorService

    private fun <T> ExecutorService.ask(question: () -> T): T = submit(Callable { question() }).get(30, TimeUnit.SECONDS)

    @Test fun theSpeechFrequencyThreadRunsAtNormalPriority() {
        val worker = executor(SpeechWordFrequencies, "worker")
        assertEquals(Thread.NORM_PRIORITY, worker.ask { Thread.currentThread().priority })
    }

    @Test fun theTypingPackThreadRunsAtNormalPriorityAlsoWhileItOpensAPack() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val packs = executor(ime, "typingPacks")
        HexKeyboard::class.java.getDeclaredMethod("prepareTypingPack", String::class.java)
            .apply { isAccessible = true }.invoke(ime, "de")
        assertEquals(Thread.NORM_PRIORITY, packs.ask { Thread.currentThread().priority })
        assertEquals(Process.THREAD_PRIORITY_DEFAULT, packs.ask { Process.getThreadPriority(Process.myTid()) })
    }
}
