package com.oddbitlab.hox.update

import android.app.Application
import android.content.Context
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.keyboard.StripNotice
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.updates.UpdatesShared
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

/** The update state kept in preferences across a process restart: the saved card is untrusted input, re-checked
 * against the same shape the signed manifest enforces, and the install marker only resumes a matching download. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCenterSavedStateTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)
    private val bytes = ByteArray(4_096) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun savedJson(versionCode: Long = 99, version: String = "9.9.9", beta: Boolean = false,
                          minOs: String? = "1", url: String = "https://oddbitlab.com/hox.apk",
                          digest: String = sha, size: Long = bytes.size.toLong(),
                          platform: String = "android"): String =
        JSONObject().put("platform", platform).put("version", version).put("versionCode", versionCode)
            .put("url", url).put("size", size).put("sha256", digest).put("beta", beta)
            .apply { if (minOs != null) put("minOs", minOs) }.toString()

    private fun openApp() {
        prefs.edit().putBoolean("automatic", false).commit()
        UpdateCenter.appOpened(context)
        UpdateCenter.awaitOpenForTest()
    }

    private fun writeApk(versionCode: Long = 99, contents: ByteArray = bytes): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(directory, "hox-$versionCode.apk").apply { writeBytes(contents) }
    }

    @Before fun cleanBefore() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        HexProblems.clearForTest(context)
        File(context.cacheDir, "updates").deleteRecursively()
    }

    @After fun cleanAfter() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        HexProblems.clearForTest(context)
        File(context.cacheDir, "updates").deleteRecursively()
    }

    @Test fun aSavedCardIsRestoredOnOpenAndItsApkReady() {
        prefs.edit().putString("appUpdateJson", savedJson()).commit()
        writeApk()
        openApp()
        val update = UpdateCenter.state.appUpdate
        assertEquals(99L, update?.versionCode)
        assertEquals("9.9.9", update?.version)
        val ready = UpdateCenter.state.transfer as? UpdateCenter.AppTransfer.Ready
        assertEquals("hox-99.apk", ready?.fileName)
    }

    @Test fun aSavedCardWithoutItsApkIsRestoredButNotReady() {
        prefs.edit().putString("appUpdateJson", savedJson()).commit()
        openApp()
        assertEquals(99L, UpdateCenter.state.appUpdate?.versionCode)
        assertEquals(UpdateCenter.AppTransfer.Idle, UpdateCenter.state.transfer)
    }

    @Test fun aSavedCardsChangelogSurvivesTheRoundTrip() {
        val json = JSONObject(savedJson()).put("changelog", JSONObject()
            .put("en", JSONObject().put("New", JSONArray().put("One")))
            .put("fr", JSONObject().put("New", JSONArray().put("Un")))).toString()
        prefs.edit().putString("appUpdateJson", json).commit()
        openApp()
        val changes = UpdateCenter.state.appUpdate?.changelog
        assertEquals(listOf("New" to "One"), changes?.language(false))
        assertEquals(listOf("New" to "Un"), changes?.language(true))
    }

    @Test fun anUppercaseSavedDigestIsAcceptedLowercased() {
        prefs.edit().putString("appUpdateJson", savedJson(digest = sha.uppercase())).commit()
        openApp()
        assertEquals(sha, UpdateCenter.state.appUpdate?.sha256)
    }

    @Test fun malformedSavedCardsAreIgnored() {
        val bad = listOf(
            "not json",
            JSONObject().put("platform", "android").toString(), // missing everything else
            savedJson(digest = "abc"),                          // wrong digest shape
            savedJson(platform = "windows"),
            savedJson(version = ""),
            savedJson(versionCode = 0),
            savedJson(size = 0),
            savedJson(url = "https://evil.example/hox.apk"),
        )
        for (json in bad) {
            UpdateCenter.resetForTest()
            prefs.edit().clear().putString("appUpdateJson", json).commit()
            openApp()
            assertNull("accepted: $json", UpdateCenter.state.appUpdate)
        }
    }

    @Test fun aSavedCardMustBeNewerThanThisBuild() {
        val cases = listOf(
            savedJson(versionCode = BuildConfig.VERSION_CODE.toLong()), // the same build
            savedJson(versionCode = BuildConfig.VERSION_CODE - 1L),      // an older build
            savedJson(version = "0.0.1"),                                // older name, newer code
        )
        for (json in cases) {
            UpdateCenter.resetForTest()
            prefs.edit().clear().putString("appUpdateJson", json).commit()
            openApp()
            assertNull("accepted: $json", UpdateCenter.state.appUpdate)
        }
        UpdateCenter.resetForTest()
        prefs.edit().clear().putString("appUpdateJson", savedJson()).commit()
        openApp()
        assertEquals(99L, UpdateCenter.state.appUpdate?.versionCode)
    }

    @Test fun aReleaseSharingTheTestBuildsNumberIsOffered() {
        // Changed expectation: a build named "x.y.z-test" and the release "x.y.z" with a newer version
        // code must be offered. The suffix-stripping comparison calls the names equal, and an equal name with a
        // newer code is an upgrade — the old gate demanded a strictly newer name and hid the release.
        prefs.edit().putString("appUpdateJson",
            savedJson(versionCode = BuildConfig.VERSION_CODE + 1L, version = BuildConfig.VERSION_NAME.substringBefore('-'))).commit()
        openApp()
        assertEquals(BuildConfig.VERSION_CODE + 1L, UpdateCenter.state.appUpdate?.versionCode)
    }

    @Test fun aMarkerSavedByANewerBuildNeverInstallsItselfOnAnOlderOne() {
        // The person downloaded the update and tapped Install on a newer build, then went back to an older
        // one: the older build must not launch the installer by itself when it opens.
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        prefs.edit().clear()
            .putString("appUpdateJson", savedJson(versionCode = 99, version = "9.9.9"))
            .putLong("pendingInstallVersionCode", 99L)
            .putString("pendingInstallSha256", sha)
            .putLong("pendingInstallSavedBy", BuildConfig.VERSION_CODE + 1L)
            .commit()
        writeApk(99)
        openApp()
        assertFalse("a downgraded build must clear the marker, not auto-install",
            prefs.contains("pendingInstallVersionCode"))
        assertTrue("no install session was created", context.packageManager.packageInstaller.mySessions.isEmpty())
    }

    @Test fun theMinOsGateRejectsUnknownAndTooNewValues() {
        for (minOs in listOf("99", "abc", null)) {
            UpdateCenter.resetForTest()
            prefs.edit().clear().putString("appUpdateJson", savedJson(minOs = minOs)).commit()
            openApp()
            assertNull("accepted minOs=$minOs", UpdateCenter.state.appUpdate)
        }
        UpdateCenter.resetForTest()
        prefs.edit().clear().putString("appUpdateJson", savedJson(minOs = "21")).commit()
        openApp()
        assertEquals(99L, UpdateCenter.state.appUpdate?.versionCode)
    }

    @Test fun aBetaCardNeverShowsWhateverIsStored() {
        // Try new versions early went away: the channel is fixed at stable, so a saved beta card is
        // never restored and writing the flag changes nothing.
        prefs.edit().clear().putString("appUpdateJson", savedJson(beta = true)).commit()
        openApp()
        assertNull(UpdateCenter.state.appUpdate)
        UpdateCenter.resetForTest()
        UpdateCenter.setBeta(context, true)
        openApp()
        assertNull(UpdateCenter.state.appUpdate)
        // A stable card is restored whatever was stored.
        UpdateCenter.resetForTest()
        prefs.edit().clear().putString("appUpdateJson", savedJson(beta = false)).commit()
        UpdateCenter.setBeta(context, true)
        openApp()
        assertEquals(99L, UpdateCenter.state.appUpdate?.versionCode)
    }

    @Test fun turningBetaOffDropsTheOfferedCards() {
        prefs.edit().clear().putString("appUpdateJson", savedJson()).commit()
        openApp()
        assertTrue(UpdateCenter.state.appUpdate != null)
        UpdateCenter.setBeta(context, false)
        assertNull(UpdateCenter.state.appUpdate)
        assertNull(UpdateCenter.state.modelOffer)
    }

    @Test fun automaticReadsItsStoredValueAndBetaIsFixedOff() {
        assertTrue(UpdateCenter.automatic(context))
        assertFalse(UpdateCenter.beta(context))
        UpdateCenter.setAutomatic(context, false)
        assertFalse(UpdateCenter.automatic(context))
        assertFalse(UpdateCenter.state.automatic)
        // The beta flag is still written, but the channel is fixed at stable: the getter never reads it.
        UpdateCenter.setBeta(context, true)
        assertFalse(UpdateCenter.beta(context))
    }

    @Test fun theInstallMarkerIsOnlyResumedForAMatchingSavedCard() {
        // A marker whose saved card is gone is cleared, and nothing installs.
        prefs.edit().clear()
            .putLong("pendingInstallVersionCode", 99L)
            .putString("pendingInstallSha256", sha)
            .commit()
        openApp()
        assertFalse(prefs.contains("pendingInstallVersionCode"))
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())

        // A zero code or blank digest is not a marker at all, and is left alone.
        prefs.edit().clear()
            .putLong("pendingInstallVersionCode", 0L)
            .putString("pendingInstallSha256", "")
            .commit()
        openApp()
        assertTrue(prefs.contains("pendingInstallVersionCode"))
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
    }

    @Test fun cleanOldApksKeepsOnlyTheReadyFileAndItsPart() {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val keep = File(directory, "hox-99.apk").apply { writeBytes(bytes) }
        val keepPart = File(directory, "hox-99.apk.part").apply { writeBytes(bytes) }
        val old = File(directory, "hox-98.apk").apply { writeBytes(bytes) }
        val oldPart = File(directory, "hox-98.apk.part").apply { writeBytes(bytes) }
        val notes = File(directory, "notes.txt").apply { writeText("hi") }
        UpdateCenter.cleanOldApks(context, keep)
        assertTrue(keep.exists())
        assertTrue(keepPart.exists())
        assertFalse(old.exists())
        assertFalse(oldPart.exists())
        assertTrue(notes.exists())
        // With nothing to keep, every apk and part goes; other files stay.
        UpdateCenter.cleanOldApks(context)
        assertFalse(keep.exists())
        assertFalse(keepPart.exists())
        assertTrue(notes.exists())
        // A missing directory is not an error.
        directory.deleteRecursively()
        UpdateCenter.cleanOldApks(context)
    }

    @Test fun upToDateIsSaidOnlyAfterACheckThatWorkedAndIsRemembered() {
        assertFalse("never checked", UpdateCenter.upToDate(context))
        UpdateCenter.finishCheck(context, null, manual = false)
        assertFalse("an automatic failure", UpdateCenter.upToDate(context))
        assertFalse(UpdateCenter.state.checkFailed)
        UpdateCenter.finishCheck(context, UpdateManifest(emptyMap(), emptyList()), manual = false)
        assertTrue(UpdateCenter.upToDate(context))
        UpdateCenter.resetForTest()
        assertTrue("remembered after a restart", UpdateCenter.upToDate(context))
        prefs.edit().putLong("currentVersionCode", BuildConfig.VERSION_CODE - 1L).commit()
        assertFalse("another build's check says nothing about this one", UpdateCenter.upToDate(context))
        UpdateCenter.finishCheck(context, UpdateManifest(emptyMap(), emptyList()), manual = true)
        UpdateCenter.finishCheck(context, null, manual = false)
        assertFalse("a later failure takes it back", UpdateCenter.upToDate(context))
    }

    @Test fun theKeyboardsUpdateLineStaysClosedForThatVersionOnly() {
        fun offer(code: Long) = UpdateCenter.setStateForTest(UpdateCenter.Snapshot(appUpdate = PlatformUpdate("android",
            "9.9.$code", code, "https://oddbitlab.com/hox.apk", 1, sha, "1", LocalizedChanges(emptyMap(), emptyMap()))))
        fun line(): StripNotice? {
            var shown: StripNotice? = null
            UpdatesShared.keyboardShown(context, secure = false) { shown = it }
            return shown
        }
        offer(99)
        line()!!.dismiss()
        assertNull(line())
        assertEquals("Home still has it", 99L, UpdateCenter.state.appUpdate?.versionCode)
        offer(100)
        assertTrue("a newer version shows again", line() != null)
    }

    @Test fun moxVersionPrefsDefaultAndRecord() {
        // Changed expectation: with no recorded key and no Mox file the phone claims "0", not the
        // current version — claiming the current one suppressed the offer of the Mox it does not have.
        assertEquals("0", UpdateCenter.installedMoxVersion(context))
        assertNull(UpdateCenter.moxPrevious(context))
        UpdateCenter.recordMoxInstalled(context, "2.1.0", "custom-abc")
        assertEquals("2.1.0", UpdateCenter.installedMoxVersion(context))
        assertEquals("custom-abc", UpdateCenter.moxPrevious(context))
        // A null or empty previous id does not overwrite the stored one.
        UpdateCenter.recordMoxInstalled(context, "2.2.0", null)
        assertEquals("2.2.0", UpdateCenter.installedMoxVersion(context))
        assertEquals("custom-abc", UpdateCenter.moxPrevious(context))
        UpdateCenter.recordMoxInstalled(context, "2.3.0", "")
        assertEquals("custom-abc", UpdateCenter.moxPrevious(context))
    }
}
