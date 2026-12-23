package com.oddbitlab.hox.keyboard

import android.content.Context
import com.oddbitlab.hox.speech.DictationSounds
import com.oddbitlab.hox.speech.SoundCue
import com.oddbitlab.hox.speech.SpeechModel
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A hidden keyboard holds no sound pools, unless a dictation is still using them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiddenKeyboardSoundsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private class FakePool : KeySoundPool {
        var released = false
        override fun load(assetPath: String) = 1
        override fun play(soundId: Int, volume: Float) {}
        override fun release() { released = true }
    }

    private val pools = mutableListOf<FakePool>()
    private lateinit var ime: HexKeyboard

    private fun clickLoaded() = pools.count { !it.released } == 1

    private fun dictationSoundsLoaded(): Boolean {
        var dropped = false
        DictationSounds.play(SoundCue.Stop) { if (it == null) dropped = true }
        return !dropped
    }

    @Before fun open() {
        SpeechModel.resetDictatingForTest()
        KeyClick.resetForTest()
        KeyClick.loadRunner = { it.run() }
        KeyClick.poolFactory = { _, _ -> FakePool().also { pools += it } }
        TypingPreferences(context).keySound = KeySound.On
        SpeechPreferences(context).dictationSounds = true
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.onWindowShown()
        DictationSounds.prepare(context)
    }

    @After fun close() {
        ime.onDestroy()
        DictationSounds.release()
        KeyClick.resetForTest()
        SpeechModel.resetDictatingForTest()
    }

    @Test fun hidingTheKeyboardGivesBothSoundPoolsBackAndShowingItLoadsTheClickAgain() {
        assertTrue(clickLoaded())
        assertTrue(dictationSoundsLoaded())
        ime.onWindowHidden()
        assertFalse(clickLoaded())
        assertFalse(dictationSoundsLoaded())
        ime.onWindowShown()
        assertTrue(clickLoaded())
        assertEquals(2, pools.size)
    }

    @Test fun aDictationStillRunningKeepsItsSoundsAndTheyGoAtTheNextTrim() {
        SpeechModel.dictationStarted()
        ime.onWindowHidden()
        @Suppress("DEPRECATION") ime.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(clickLoaded())
        assertTrue(dictationSoundsLoaded())
        SpeechModel.resetDictatingForTest()
        ime.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertFalse(clickLoaded())
        assertFalse(dictationSoundsLoaded())
    }

    @Test fun showingTheKeyboardLoadsNothingWhenTheClickIsThePhonesOwn() {
        ime.onWindowHidden()
        TypingPreferences(context).keySound = KeySound.FollowPhone
        ime.onWindowShown()
        assertFalse(clickLoaded())
    }
}
