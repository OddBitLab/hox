package com.oddbitlab.hox.keyboard

import android.media.AudioAttributes
import android.media.AudioManager
import android.os.VibrationAttributes
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure behaviour tests for key vibration and key sound rules, preference migrations, and choice mapping. */
class KeyFeelTest {

    // 1. Effective vibration state: all 8 combinations of (haptics, hapticsOwn, touchFeedback).
    @Test fun effectiveVibrationStateCoversAllCombinations() {
        assertFalse(vibrationActive(haptics = false, hapticsOwn = false, touchFeedback = false))
        assertFalse(vibrationActive(haptics = false, hapticsOwn = false, touchFeedback = true))
        assertFalse(vibrationActive(haptics = false, hapticsOwn = true, touchFeedback = false))
        assertFalse(vibrationActive(haptics = false, hapticsOwn = true, touchFeedback = true))
        // Existing install with haptics=true, hapticsOwn=false follows phone touch feedback.
        assertFalse(vibrationActive(haptics = true, hapticsOwn = false, touchFeedback = false))
        assertTrue(vibrationActive(haptics = true, hapticsOwn = false, touchFeedback = true))
        // Explicitly turned on in Hox: active regardless of phone touch feedback.
        assertTrue(vibrationActive(haptics = true, hapticsOwn = true, touchFeedback = false))
        assertTrue(vibrationActive(haptics = true, hapticsOwn = true, touchFeedback = true))
    }

    // 2. Vibration usage chosen on Android 13+ and before Android 13.
    @Test fun vibrationUsageUsesMediaOnlyWhenOwn() {
        assertEquals(VibrationAttributes.USAGE_TOUCH, vibrationUsage(own = false))
        assertEquals(VibrationAttributes.USAGE_MEDIA, vibrationUsage(own = true))
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, legacyVibrationUsage(own = false))
        assertEquals(AudioAttributes.USAGE_MEDIA, legacyVibrationUsage(own = true))
    }

    // 3. Update from an old install: no new vibration, no new sound, keeps saved volume.
    @Test fun updateFromOldInstallStartsNeitherNewVibrationNorNewSound() {
        val store = CountingPrefs()
        // Old install had haptics=true (default saved) and keyClickPercent=75, no hapticsOwn, no keySound.
        store.edit().putBoolean("haptics", true).putInt(TypingPreferences.KEY_CLICK_PERCENT, 75).apply()
        val typing = TypingPreferences(store)

        assertTrue(typing.haptics)
        assertFalse(typing.hapticsOwn)
        assertEquals(KeySound.FollowPhone, typing.keySound)
        assertEquals(75, typing.keyClickPercent)
        // With phone settings off, neither vibration nor key sound is active after the update.
        assertFalse(vibrationActive(typing.haptics, typing.hapticsOwn, touchFeedback = false))
        assertFalse(keySoundActive(typing.keySound, touchSounds = false))
        assertEquals(KeyClickAction.System, KeyClick.action(typing.keySound, recording = false))
    }

    @Test fun oldInstallWithHapticsOffStaysOffEvenWithPhoneTouchFeedbackOn() {
        val store = CountingPrefs()
        store.edit().putBoolean("haptics", false).apply()
        val typing = TypingPreferences(store)

        assertFalse(typing.haptics)
        assertFalse(typing.hapticsOwn)
        assertFalse(vibrationActive(typing.haptics, typing.hapticsOwn, touchFeedback = true))
    }

    // 4. Switch on/off transitions and caching.
    @Test fun turningVibrationOnAndOffUpdatesHapticsAndHapticsOwnTogether() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        // Default install: haptics=true, hapticsOwn=false.
        assertTrue(typing.haptics)
        assertFalse(typing.hapticsOwn)

        // Turning ON in Hox sets both true, so it works even with phone touch feedback off.
        typing.setVibration(true)
        assertTrue(typing.haptics)
        assertTrue(typing.hapticsOwn)
        assertTrue(vibrationActive(typing.haptics, typing.hapticsOwn, touchFeedback = false))

        // Turning OFF in Hox clears both.
        typing.setVibration(false)
        assertFalse(typing.haptics)
        assertFalse(typing.hapticsOwn)
        assertFalse(vibrationActive(typing.haptics, typing.hapticsOwn, touchFeedback = true))

        // Turning ON again restores own vibration.
        typing.setVibration(true)
        assertTrue(typing.haptics)
        assertTrue(typing.hapticsOwn)
    }

    @Test fun hapticsOwnAndKeySoundUseCachedReads() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertFalse(typing.hapticsOwn)
        assertFalse(typing.hapticsOwn)
        assertEquals(1, store.readsByKey[TypingPreferences.HAPTICS_OWN])

        typing.hapticsOwn = true
        assertTrue(typing.hapticsOwn)
        assertTrue(typing.hapticsOwn)
        assertEquals(2, store.readsByKey[TypingPreferences.HAPTICS_OWN])

        assertEquals(KeySound.FollowPhone, typing.keySound)
        assertEquals(KeySound.FollowPhone, typing.keySound)
        assertEquals(1, store.readsByKey[TypingPreferences.KEY_SOUND])

        typing.keySound = KeySound.On
        assertEquals(KeySound.On, typing.keySound)
        assertEquals(KeySound.On, typing.keySound)
        assertEquals(2, store.readsByKey[TypingPreferences.KEY_SOUND])
    }

    @Test fun choosingVolumeWhileNotSetTurnsKeySoundOn() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)
        assertEquals(KeySound.FollowPhone, typing.keySound)

        typing.chooseKeySoundVolume(KeySoundVolume.Loud)
        assertEquals(KeySound.On, typing.keySound)
        assertEquals(100, typing.keyClickPercent)

        // Choosing another volume while already On keeps it On.
        typing.chooseKeySoundVolume(KeySoundVolume.Quiet)
        assertEquals(KeySound.On, typing.keySound)
        assertEquals(60, typing.keyClickPercent)
    }

    @Test fun holdAndSlideIsOnIfEitherIsOnAndSetsBothTogether() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)
        assertFalse(typing.holdAndSlide)

        typing.holdClick = true
        assertTrue(typing.holdAndSlide)
        typing.holdClick = false
        typing.slideTicks = true
        assertTrue(typing.holdAndSlide)

        typing.setHoldAndSlide(false)
        assertFalse(typing.holdClick)
        assertFalse(typing.slideTicks)
        assertFalse(typing.holdAndSlide)

        typing.setHoldAndSlide(true)
        assertTrue(typing.holdClick)
        assertTrue(typing.slideTicks)
        assertTrue(typing.holdAndSlide)
    }

    @Test fun choosingVibrationStrengthUpdatesKeyVibrationAndPercent() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        typing.chooseVibrationStrength(VibrationStrength.Strong)
        assertTrue(typing.keyVibration)
        assertEquals(100, typing.keyVibrationPercent)
        assertEquals(100, typing.vibrationPercent)

        typing.chooseVibrationStrength(VibrationStrength.Phone)
        assertFalse(typing.keyVibration)
        assertNull(typing.vibrationPercent)

        typing.chooseVibrationStrength(VibrationStrength.Light)
        assertTrue(typing.keyVibration)
        assertEquals(25, typing.keyVibrationPercent)
        assertEquals(25, typing.vibrationPercent)
    }

    // 5. Key sound state, what plays, asset mapping, and silence while recording.
    @Test fun keySoundParsesStoredValues() {
        assertEquals(KeySound.FollowPhone, KeySound.of(null))
        assertEquals(KeySound.On, KeySound.of("on"))
        assertEquals(KeySound.Off, KeySound.of("off"))
        assertEquals(KeySound.FollowPhone, KeySound.of("unknown"))
    }

    @Test fun keySoundEffectiveStateCoversAllCombinations() {
        assertFalse(keySoundActive(KeySound.FollowPhone, touchSounds = false))
        assertTrue(keySoundActive(KeySound.FollowPhone, touchSounds = true))
        assertTrue(keySoundActive(KeySound.On, touchSounds = false))
        assertTrue(keySoundActive(KeySound.On, touchSounds = true))
        assertFalse(keySoundActive(KeySound.Off, touchSounds = false))
        assertFalse(keySoundActive(KeySound.Off, touchSounds = true))
    }

    @Test fun keySoundActionAndSilenceWhileRecording() {
        assertEquals(KeyClickAction.System, KeyClick.action(KeySound.FollowPhone, recording = false))
        assertEquals(KeyClickAction.Own, KeyClick.action(KeySound.On, recording = false))
        assertEquals(KeyClickAction.Silent, KeyClick.action(KeySound.Off, recording = false))
        // Recording silences BOTH own and Android's sound.
        assertEquals(KeyClickAction.Silent, KeyClick.action(KeySound.FollowPhone, recording = true))
        assertEquals(KeyClickAction.Silent, KeyClick.action(KeySound.On, recording = true))
        assertEquals(KeyClickAction.Silent, KeyClick.action(KeySound.Off, recording = true))
    }

    @Test fun keySoundMapsAllFourAndroidKeypressEffectsToAssets() {
        assertEquals("sounds/keys/KeypressStandard.wav", KeyClick.asset(AudioManager.FX_KEYPRESS_STANDARD))
        assertEquals("sounds/keys/KeypressSpacebar.wav", KeyClick.asset(AudioManager.FX_KEYPRESS_SPACEBAR))
        assertEquals("sounds/keys/KeypressDelete.wav", KeyClick.asset(AudioManager.FX_KEYPRESS_DELETE))
        assertEquals("sounds/keys/KeypressReturn.wav", KeyClick.asset(AudioManager.FX_KEYPRESS_RETURN))
        assertEquals("sounds/keys/KeypressStandard.wav", KeyClick.asset(-1))
    }

    // 6. Nearest choice for a saved percent.
    @Test fun vibrationStrengthMapsSavedPercentToNearestChoice() {
        // keyVibration off always shows Phone's own regardless of saved percent.
        for (p in listOf(5, 25, 50, 75, 100)) {
            assertEquals(VibrationStrength.Phone, VibrationStrength.of(keyVibration = false, percent = p))
        }
        assertEquals(VibrationStrength.Light, VibrationStrength.of(true, 5))
        assertEquals(VibrationStrength.Light, VibrationStrength.of(true, 25))
        assertEquals(VibrationStrength.Light, VibrationStrength.of(true, 37))
        assertEquals(VibrationStrength.Medium, VibrationStrength.of(true, 38))
        assertEquals(VibrationStrength.Medium, VibrationStrength.of(true, 50))
        assertEquals(VibrationStrength.Medium, VibrationStrength.of(true, 75))
        assertEquals(VibrationStrength.Strong, VibrationStrength.of(true, 76))
        assertEquals(VibrationStrength.Strong, VibrationStrength.of(true, 100))
    }

    @Test fun keySoundVolumeMapsSavedPercentToNearestChoice() {
        assertEquals(KeySoundVolume.Quiet, KeySoundVolume.nearest(5))
        assertEquals(KeySoundVolume.Quiet, KeySoundVolume.nearest(40))
        assertEquals(KeySoundVolume.Quiet, KeySoundVolume.nearest(60))
        assertEquals(KeySoundVolume.Quiet, KeySoundVolume.nearest(70))
        assertEquals(KeySoundVolume.Medium, KeySoundVolume.nearest(71))
        assertEquals(KeySoundVolume.Medium, KeySoundVolume.nearest(80))
        assertEquals(KeySoundVolume.Medium, KeySoundVolume.nearest(90))
        assertEquals(KeySoundVolume.Loud, KeySoundVolume.nearest(91))
        assertEquals(KeySoundVolume.Loud, KeySoundVolume.nearest(100))
    }

    // 7. Ringer text condition.
    @Test fun ringerQuietNoteShowsOnlyWhenKeySoundIsOnAndPhoneIsSilentOrVibrate() {
        assertFalse(ringerMuted(AudioManager.RINGER_MODE_NORMAL))
        assertTrue(ringerMuted(AudioManager.RINGER_MODE_VIBRATE))
        assertTrue(ringerMuted(AudioManager.RINGER_MODE_SILENT))

        assertFalse(keySoundQuietNote(active = true, ringerMode = AudioManager.RINGER_MODE_NORMAL))
        assertTrue(keySoundQuietNote(active = true, ringerMode = AudioManager.RINGER_MODE_VIBRATE))
        assertTrue(keySoundQuietNote(active = true, ringerMode = AudioManager.RINGER_MODE_SILENT))
        assertFalse(keySoundQuietNote(active = false, ringerMode = AudioManager.RINGER_MODE_VIBRATE))
        assertFalse(keySoundQuietNote(active = false, ringerMode = AudioManager.RINGER_MODE_SILENT))
        assertTrue(keySoundQuietNote(active = true, ringerMode = AudioManager.RINGER_MODE_NORMAL, otherwiseMuted = true))
        assertFalse(keySoundQuietNote(active = false, ringerMode = AudioManager.RINGER_MODE_NORMAL, otherwiseMuted = true))
        assertFalse(doNotDisturbMutes(android.app.NotificationManager.INTERRUPTION_FILTER_ALL, systemAllowed = false))
        assertTrue(doNotDisturbMutes(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY, systemAllowed = false))
        assertFalse(doNotDisturbMutes(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY, systemAllowed = true))
        assertTrue(doNotDisturbMutes(android.app.NotificationManager.INTERRUPTION_FILTER_NONE, systemAllowed = true))
    }
}
