package com.oddbitlab.hox

import com.oddbitlab.hox.keyboard.keyboardIdleHint
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelJobProblem
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.asMoxJob
import com.oddbitlab.hox.speech.canDictateNow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The first install without any model (the slim build bundles no Whisper tiny): every place that can say or look
 * "ready" tells the truth in each state, with one clear next action. Each row is one state of the first model's
 * life; the columns are what Home's status line, the keyboard's idle note and setup's Try step say for it, and
 * whether a dictation can run at all. The model page's Mox row states are pinned in SpeechModelsPageTest. */
class FirstModelStatesTest {
    private data class Row(
        val state: String,
        val customReady: Boolean = false,
        val fastEnglish: Boolean = false,
        val englishReady: Boolean = false,
        val small: ModelStore.State = ModelStore.State.Available,
        val smallReady: Boolean = false,
        val job: ModelImportJob.State = ModelImportJob.State.Idle,
        val tinyBundled: Boolean = false,
        val canDictate: Boolean,
        val home: HomeStatus,
        val homeValue: Int = 0,
        val keyboardHint: Int,
        /** The Try step's primary while no model can run, null when the ordinary try UI shows (a model can run). */
        val tryPrimary: Pair<Int, MoxPrimaryAction>? = null,
    )

    private val moxCopying = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox",
        106_573_465L, Mox.SIZE_BYTES)

    private val rows = listOf(
        Row("nothing yet", canDictate = false, home = HomeStatus.NoModel,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("downloading Mox", job = moxCopying, canDictate = false,
            home = HomeStatus.Downloading, homeValue = 42,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_pause to MoxPrimaryAction.Pause),
        Row("downloading Whisper small", small = ModelStore.State.Loading(42), canDictate = false,
            home = HomeStatus.Downloading, homeValue = 42,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("paused for Wi-Fi, Mox", job = ModelImportJob.State.WaitingForWifi(1L, ModelImportJob.Source.Link, "Mox", Mox.SIZE_BYTES),
            canDictate = false, home = HomeStatus.WaitingForWifi,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_mobile_data to MoxPrimaryAction.MobileData),
        Row("paused for Wi-Fi, Whisper small", small = ModelStore.State.WaitingForWifi,
            canDictate = false, home = HomeStatus.WaitingForWifi,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("failed, Mox connection", job = ModelImportJob.State.Failed(1L, ModelImportJob.Source.Link,
            ModelJobProblem.Connection, name = "Mox"),
            canDictate = false, home = HomeStatus.Failed,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_retry to MoxPrimaryAction.Retry),
        Row("failed, Whisper small connection", small = ModelStore.State.Retry(ModelStore.Problem.Connection),
            canDictate = false, home = HomeStatus.Failed,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("storage full, Mox", job = ModelImportJob.State.Failed(1L, ModelImportJob.Source.Link,
            ModelJobProblem.Space, name = "Mox"),
            canDictate = false, home = HomeStatus.Failed,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_retry to MoxPrimaryAction.Retry),
        Row("storage full, Whisper small", small = ModelStore.State.Retry(ModelStore.Problem.Space),
            canDictate = false, home = HomeStatus.Failed,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("checking the file (downloaded, hash answer pending)", customReady = true,
            canDictate = true, home = HomeStatus.Ready,
            keyboardHint = R.string.keyboard_hint_hold),
        Row("ready, Whisper small", small = ModelStore.State.Ready, smallReady = true,
            canDictate = true, home = HomeStatus.Ready,
            keyboardHint = R.string.keyboard_hint_hold),
        Row("deleted again", canDictate = false, home = HomeStatus.NoModel,
            keyboardHint = R.string.keyboard_hint_no_model,
            tryPrimary = R.string.setup_mox_download to MoxPrimaryAction.Download),
        Row("downloading while the tiny model is bundled (non-slim build)", tinyBundled = true,
            small = ModelStore.State.Loading(42), canDictate = true,
            home = HomeStatus.ReadyDownloading, homeValue = 42,
            keyboardHint = R.string.keyboard_hint_hold),
    )

    @Test fun everyStateTellsTheTruthEverywhere() {
        for (row in rows) {
            val canDictate = canDictateNow(row.customReady, row.fastEnglish, row.englishReady, row.smallReady, row.tinyBundled)
            assertEquals("${row.state}: can dictate", row.canDictate, canDictate)
            assertEquals("${row.state}: Home status",
                HomeStatusLine(row.home, row.homeValue), homeStatus(steps = 0, canDictate, row.small, row.job))
            assertEquals("${row.state}: keyboard idle note",
                row.keyboardHint, keyboardIdleHint(secure = false, micGranted = true, canDictate, compactShown = false))
            if (row.tryPrimary == null) {
                assertEquals("${row.state}: the Try step shows its ordinary UI", true, row.canDictate)
            } else {
                assertEquals("${row.state}: Try step primary",
                    row.tryPrimary, moxStepPrimary(installed = false, transfer = row.job, partialBytes = 0L))
            }
        }
    }

    @Test fun setupStepsStillOpenComeFirstOnHome() {
        assertEquals(HomeStatusLine(HomeStatus.FinishSetup, 2),
            homeStatus(steps = 2, canDictate = false, ModelStore.State.Available, ModelImportJob.State.Idle))
        assertEquals(HomeStatusLine(HomeStatus.FinishSetup, 1),
            homeStatus(steps = 1, canDictate = true, ModelStore.State.Ready, ModelImportJob.State.Idle))
    }

    @Test fun aSecureFieldOrAMissingMicrophonePermissionStillNameTheirOwnHint() {
        assertEquals(R.string.keyboard_hint_password, keyboardIdleHint(secure = true, micGranted = true, canDictate = false, compactShown = false))
        assertEquals(R.string.keyboard_hint_microphone, keyboardIdleHint(secure = false, micGranted = false, canDictate = false, compactShown = false))
        assertEquals(R.string.keyboard_hint_hardware, keyboardIdleHint(secure = false, micGranted = true, canDictate = true, compactShown = true))
    }

    @Test fun aPastedLinkJobIsNotMoxOnHomeEither() {
        val pastedLink = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, null, 1_000L, 2_000L)
        assertNull(pastedLink.asMoxJob())
        assertEquals(HomeStatusLine(HomeStatus.NoModel),
            homeStatus(steps = 0, canDictate = false, ModelStore.State.Available, pastedLink))
    }
}
