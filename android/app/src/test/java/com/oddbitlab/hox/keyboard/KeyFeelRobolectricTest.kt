package com.oddbitlab.hox.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.VibrationAttributes
import android.os.VibratorManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Robolectric tests for KeyHaptics (ShadowVibrator), KeyClick (pool lifecycle & recording silence),
 * and SystemFeedback (Settings.System & ShadowAudioManager). */
@RunWith(RobolectricTestRunner::class)
class KeyFeelRobolectricTest {

    @After fun cleanUp() {
        KeyClick.resetForTest()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [34])
    fun tapUsesUsageMediaWhenOwnAndUsageTouchOtherwiseOnApi33Plus() {
        val ctx = context()
        val vibrator = ctx.getSystemService(VibratorManager::class.java)!!.defaultVibrator
        val shadow = Shadows.shadowOf(vibrator)
        shadow.setHasVibrator(true)
        shadow.setHasAmplitudeControl(true)

        // Following phone: USAGE_TOUCH, no bypass flags.
        tap(ctx, haptics = true, tap = Tap.Press, strength = null, own = false)
        assertTrue(shadow.isVibrating)
        val touchAttrs = shadow.vibrationAttributesFromLastVibration as VibrationAttributes
        assertEquals(VibrationAttributes.USAGE_TOUCH, touchAttrs.usage)
        assertEquals(0, touchAttrs.flags)

        // Turned on in Hox: USAGE_MEDIA, no bypass flags, for every Tap kind.
        for (kind in Tap.entries) {
            tap(ctx, haptics = true, tap = kind, strength = 50, own = true)
            val mediaAttrs = shadow.vibrationAttributesFromLastVibration as VibrationAttributes
            assertEquals("Tap.$kind usage", VibrationAttributes.USAGE_MEDIA, mediaAttrs.usage)
            assertEquals("Tap.$kind flags", 0, mediaAttrs.flags)
        }
    }

    @Test
    @Config(sdk = [31])
    fun tapUsesAudioAttributesMediaWhenOwnAndSonificationOtherwiseBeforeApi33() {
        val ctx = context()
        val vibrator = ctx.getSystemService(VibratorManager::class.java)!!.defaultVibrator
        val shadow = Shadows.shadowOf(vibrator)
        shadow.setHasVibrator(true)

        val touchAudio = legacyVibrationAttributes(own = false)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, touchAudio.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, touchAudio.contentType)

        val mediaAudio = legacyVibrationAttributes(own = true)
        assertEquals(AudioAttributes.USAGE_MEDIA, mediaAudio.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, mediaAudio.contentType)

        tap(ctx, haptics = true, tap = Tap.Press, strength = null, own = false)
        assertTrue(shadow.isVibrating)
        val touchAttrs = shadow.vibrationAttributesFromLastVibration as VibrationAttributes
        val getAudioUsage = VibrationAttributes::class.java.getMethod("getAudioUsage")
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, getAudioUsage.invoke(touchAttrs))

        tap(ctx, haptics = true, tap = Tap.Press, strength = null, own = true)
        val mediaAttrs = shadow.vibrationAttributesFromLastVibration as VibrationAttributes
        assertEquals(AudioAttributes.USAGE_MEDIA, getAudioUsage.invoke(mediaAttrs))
    }

    @Test
    @Config(sdk = [34])
    fun allFourAospKeypressAssetsAreBundled() {
        val ctx = context()
        for (sound in listOf(
            AudioManager.FX_KEYPRESS_STANDARD,
            AudioManager.FX_KEYPRESS_SPACEBAR,
            AudioManager.FX_KEYPRESS_DELETE,
            AudioManager.FX_KEYPRESS_RETURN,
        )) {
            val bytes = ctx.assets.open(KeyClick.asset(sound)).use { it.readBytes() }
            assertTrue("${KeyClick.asset(sound)} is empty", bytes.isNotEmpty())
        }
    }

    @Test
    @Config(sdk = [34])
    fun tapDoesNotVibrateWhenHapticsIsOffEvenIfOwnIsTrue() {
        val ctx = context()
        val vibrator = ctx.getSystemService(VibratorManager::class.java)!!.defaultVibrator
        val shadow = Shadows.shadowOf(vibrator)
        shadow.setHasVibrator(true)

        val beforeStopped = TapCounts.stopped.get()
        tap(ctx, haptics = false, tap = Tap.Press, strength = 50, own = true)
        assertFalse(shadow.isVibrating)
        assertEquals(beforeStopped + 1, TapCounts.stopped.get())
    }

    @Test
    @Config(sdk = [34])
    fun systemFeedbackReadsPhoneSettingsAndRingerMode() {
        val ctx = context()
        // Missing settings default to enabled.
        assertTrue(SystemFeedback.touchFeedbackEnabled(ctx))
        assertTrue(SystemFeedback.touchSoundsEnabled(ctx))

        @Suppress("DEPRECATION")
        Settings.System.putInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 0)
        assertFalse(SystemFeedback.touchFeedbackEnabled(ctx))
        assertFalse(SystemFeedback.touchSoundsEnabled(ctx))

        @Suppress("DEPRECATION")
        Settings.System.putInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1)
        assertTrue(SystemFeedback.touchFeedbackEnabled(ctx))
        assertTrue(SystemFeedback.touchSoundsEnabled(ctx))

        val audio = ctx.getSystemService(AudioManager::class.java)!!
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, SystemFeedback.ringerMode(ctx))
        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
        assertEquals(AudioManager.RINGER_MODE_SILENT, SystemFeedback.ringerMode(ctx))
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        assertEquals(AudioManager.RINGER_MODE_NORMAL, SystemFeedback.ringerMode(ctx))
    }

    private class FakePool(private val onLoaded: (KeySoundPool, Int) -> Unit) : KeySoundPool {
        val loadedPaths = mutableMapOf<Int, String>()
        val plays = mutableListOf<Pair<Int, Float>>()
        var released = false
        private var nextId = 1

        override fun load(assetPath: String): Int {
            val id = nextId++
            loadedPaths[id] = assetPath
            return id
        }

        fun finishLoadingAll() {
            loadedPaths.keys.forEach { onLoaded(this, it) }
        }

        override fun play(soundId: Int, volume: Float) {
            plays += soundId to volume
        }

        override fun release() {
            released = true
        }
    }

    @Test
    @Config(sdk = [34])
    fun keyClickPlaysOwnPoolOnlyAfterLoadAndIsNeverLateNorCreatedOnTouch() {
        val ctx = context()
        val pools = mutableListOf<FakePool>()
        val systemPlays = mutableListOf<Int>()
        KeyClick.loadRunner = { it.run() }
        KeyClick.poolFactory = { _, onLoaded -> FakePool(onLoaded).also { pools += it } }
        KeyClick.systemPlayer = { _, sound -> systemPlays += sound }

        // Touch path with state On before load() never creates a pool and stays silent.
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_STANDARD, KeySound.On, 70, recording = false)
        assertEquals(0, pools.size)
        assertEquals(0, systemPlays.size)

        // Load starts one pool with all four AOSP assets.
        KeyClick.load(ctx)
        assertEquals(1, pools.size)
        val pool = pools.single()
        assertEquals(
            setOf(
                "sounds/keys/KeypressStandard.wav",
                "sounds/keys/KeypressSpacebar.wav",
                "sounds/keys/KeypressDelete.wav",
                "sounds/keys/KeypressReturn.wav",
            ),
            pool.loadedPaths.values.toSet(),
        )

        // Press before loading finishes is silent, and stays silent (never late!) once load completes.
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_SPACEBAR, KeySound.On, 70, recording = false)
        assertEquals(0, pool.plays.size)
        pool.finishLoadingAll()
        assertEquals(0, pool.plays.size)

        // Press after load plays the mapped sample at KeyClick.scalar(percent).
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_SPACEBAR, KeySound.On, 70, recording = false)
        assertEquals(1, pool.plays.size)
        val (playedId, playedVol) = pool.plays.single()
        assertEquals("sounds/keys/KeypressSpacebar.wav", pool.loadedPaths[playedId])
        assertEquals(KeyClick.scalar(70), playedVol, 1e-6f)
        assertEquals(0, systemPlays.size)

        // Recording silences own sound AND system sound.
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_STANDARD, KeySound.On, 70, recording = true)
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_STANDARD, KeySound.FollowPhone, 70, recording = true)
        assertEquals(1, pool.plays.size)
        assertEquals(0, systemPlays.size)

        // FollowPhone when not recording delegates to system touch sound.
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_DELETE, KeySound.FollowPhone, 70, recording = false)
        assertEquals(listOf(AudioManager.FX_KEYPRESS_DELETE), systemPlays)

        // Off plays neither.
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_RETURN, KeySound.Off, 100, recording = false)
        assertEquals(1, pool.plays.size)
        assertEquals(1, systemPlays.size)

        // Release frees the pool; subsequent presses are silent and don't recreate it.
        KeyClick.release()
        assertTrue(pool.released)
        KeyClick.play(ctx, AudioManager.FX_KEYPRESS_STANDARD, KeySound.On, 100, recording = false)
        assertEquals(1, pool.plays.size)
        assertEquals(1, pools.size)
    }

    @Test
    @Config(sdk = [34])
    fun keyClickPreviewPlaysWhenFreshlyLoadedAndDoesNotReplayLater() {
        val ctx = context()
        val pools = mutableListOf<FakePool>()
        KeyClick.loadRunner = { it.run() }
        KeyClick.poolFactory = { _, onLoaded -> FakePool(onLoaded).also { pools += it } }

        KeyClick.preview(ctx, 100)
        assertEquals(1, pools.size)
        val pool = pools.single()
        assertEquals(0, pool.plays.size)

        pool.finishLoadingAll()
        assertEquals(1, pool.plays.size)
        assertEquals("sounds/keys/KeypressStandard.wav", pool.loadedPaths[pool.plays[0].first])
        assertEquals(KeyClick.scalar(100), pool.plays[0].second, 1e-6f)

        // Second preview plays immediately without recreating the pool.
        KeyClick.preview(ctx, 40)
        assertEquals(1, pools.size)
        assertEquals(2, pool.plays.size)
        assertEquals(KeyClick.scalar(40), pool.plays[1].second, 1e-6f)
    }
}
