package com.oddbitlab.hox

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.VibrationAttributes
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.keyboard.KeyClick
import com.oddbitlab.hox.keyboard.KeySound
import com.oddbitlab.hox.keyboard.KeySoundPool
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class VibrationSoundRowsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakePool(private val onLoaded: (KeySoundPool, Int) -> Unit) : KeySoundPool {
        val plays = mutableListOf<Pair<Int, Float>>()
        var released = false
        private var nextId = 1
        override fun load(assetPath: String): Int {
            val id = nextId++
            onLoaded(this, id)
            return id
        }
        override fun play(soundId: Int, volume: Float) { plays += soundId to volume }
        override fun release() { released = true }
    }

    @After fun tearDown() {
        KeyClick.resetForTest()
    }

    private fun mount(typing: TypingPreferences) {
        val prefs = compose.activity.getSharedPreferences("typing", Context.MODE_PRIVATE)
        compose.setContent {
            var revision by remember { mutableIntStateOf(0) }
            DisposableEffect(prefs) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            HexTheme {
                Card {
                    VibrationSoundRows(typing, revision)
                }
            }
        }
    }

    @Test fun vibrationReflectsEffectiveStateTurnsOnWithMediaTapAndShowsStrengthAndHoldSlide() {
        val ctx = compose.activity
        @Suppress("DEPRECATION")
        Settings.System.putInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 0)
        val vibrator = ctx.getSystemService(VibratorManager::class.java)!!.defaultVibrator
        val shadow = Shadows.shadowOf(vibrator)
        shadow.setHasVibrator(true)
        shadow.setHasAmplitudeControl(true)

        val typing = TypingPreferences(ctx)
        assertTrue(typing.haptics)
        assertFalse(typing.hapticsOwn)

        mount(typing)

        // Effective state is OFF because phone touch feedback is off and hapticsOwn is false.
        compose.onNodeWithText("Vibration").assertIsOff()
        compose.onNodeWithText("A light tap on each key").assertIsDisplayed()
        compose.onAllNodesWithText("Strength").assertCountEquals(0)
        compose.onAllNodesWithText("Also on hold and slide").assertCountEquals(0)

        // Turning Vibration ON sets hapticsOwn=true, vibrates at once with USAGE_MEDIA, and reveals sub-rows.
        compose.onNodeWithText("Vibration").performClick()
        compose.waitForIdle()

        assertTrue(typing.haptics)
        assertTrue(typing.hapticsOwn)
        assertTrue(shadow.isVibrating)
        assertEquals(VibrationAttributes.USAGE_MEDIA, (shadow.vibrationAttributesFromLastVibration as VibrationAttributes).usage)

        compose.onNodeWithText("Vibration").assertIsOn()
        compose.onNodeWithText("Strength").assertIsDisplayed()
        compose.onNodeWithText("Phone’s own").assertIsDisplayed()
        compose.onNodeWithText("Also on hold and slide").assertIsDisplayed().assertIsOff()

        // Choosing Strong updates keyVibration=true, percent=100.
        compose.onNodeWithText("Strength").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Strong").performClick()
        compose.waitForIdle()

        assertTrue(typing.keyVibration)
        assertEquals(100, typing.keyVibrationPercent)
        compose.onNodeWithText("Strong").assertIsDisplayed()

        // Toggling "Also on hold and slide" sets both holdClick and slideTicks together.
        compose.onNodeWithText("Also on hold and slide").performClick()
        compose.waitForIdle()
        assertTrue(typing.holdClick)
        assertTrue(typing.slideTicks)
        compose.onNodeWithText("Also on hold and slide").assertIsOn()
    }

    @Test fun strengthRowIsHiddenWhenVibratorHasNoAmplitudeControl() {
        val ctx = compose.activity
        @Suppress("DEPRECATION")
        Settings.System.putInt(ctx.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        val vibrator = ctx.getSystemService(VibratorManager::class.java)!!.defaultVibrator
        val shadow = Shadows.shadowOf(vibrator)
        shadow.setHasVibrator(true)
        shadow.setHasAmplitudeControl(false)

        val typing = TypingPreferences(ctx)
        mount(typing)

        compose.onNodeWithText("Vibration").assertIsOn()
        compose.onAllNodesWithText("Strength").assertCountEquals(0)
        compose.onNodeWithText("Also on hold and slide").assertIsDisplayed()
    }

    @Test fun keySoundShowsMutedNoteOnSilentOrVibrateAndChoosingVolumeTurnsNotSetToOn() {
        val ctx = compose.activity
        Settings.System.putInt(ctx.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1)
        val audio = ctx.getSystemService(AudioManager::class.java)!!
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE

        val pools = mutableListOf<FakePool>()
        KeyClick.loadRunner = { it.run() }
        KeyClick.poolFactory = { _, onLoaded -> FakePool(onLoaded).also { pools += it } }

        val typing = TypingPreferences(ctx)
        assertEquals(KeySound.FollowPhone, typing.keySound)

        mount(typing)

        // Effective state is ON (FollowPhone + Touch sounds on), and ringer is vibrate -> shows quiet note.
        compose.onNodeWithText("Key sound").assertIsOn()
        compose.onNodeWithText("Your phone is on silent, vibrate or Do Not Disturb, or its ring volume is at 0, so keys stay quiet").assertIsDisplayed()
        compose.onNodeWithText("Volume").assertIsDisplayed()

        // Choosing Loud while state is FollowPhone switches state to On and previews a click.
        compose.onNodeWithText("Volume").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Loud").performClick()
        compose.waitForIdle()

        assertEquals(KeySound.On, typing.keySound)
        assertEquals(100, typing.keyClickPercent)
        assertEquals(1, pools.size)
        assertEquals(1, pools.single().plays.size)

        // Turning Key sound OFF sets state to Off, releases the pool, hides Volume, and restores normal detail.
        compose.onNodeWithText("Key sound").performClick()
        compose.waitForIdle()

        assertEquals(KeySound.Off, typing.keySound)
        assertTrue(pools.single().released)
        compose.onNodeWithText("Key sound").assertIsOff()
        compose.onNodeWithText("A short click on each key").assertIsDisplayed()
        compose.onAllNodesWithText("Volume").assertCountEquals(0)
    }

    @Test fun keySoundSaysWhyItIsQuietInDoNotDisturb() {
        val ctx = compose.activity
        val notifications = ctx.getSystemService(android.app.NotificationManager::class.java)!!
        Shadows.shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_NONE)
        val typing = TypingPreferences(ctx)
        typing.keySound = KeySound.On
        mount(typing)
        compose.onNodeWithText("Your phone is on silent, vibrate or Do Not Disturb, or its ring volume is at 0, so keys stay quiet").assertIsDisplayed()
    }

    @Test fun keySoundSaysWhyItIsQuietWithTheRingVolumeAtZero() {
        val ctx = compose.activity
        val audio = ctx.getSystemService(AudioManager::class.java)!!
        audio.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        val typing = TypingPreferences(ctx)
        typing.keySound = KeySound.On
        mount(typing)
        compose.onNodeWithText("Your phone is on silent, vibrate or Do Not Disturb, or its ring volume is at 0, so keys stay quiet").assertIsDisplayed()
    }
}
