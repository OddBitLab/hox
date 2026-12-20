package com.oddbitlab.hox.speech

import com.oddbitlab.hox.R
import com.oddbitlab.hox.diagnostics.fasterEnglishBuildLine
import com.oddbitlab.hox.diagnostics.ranOn
import com.oddbitlab.hox.files.ModelPageProblem
import com.oddbitlab.hox.files.ModelPageState
import com.oddbitlab.hox.files.OpenedFileModel
import com.oddbitlab.hox.files.OpenedFileProblem
import com.oddbitlab.hox.files.modelPageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParakeetBuildTest {
    private val cortexA53 = "processor\t: 0\nFeatures\t: fp asimd aes pmull crc32\n"
    private val snapdragon680 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32\n"
    private val cortexA55 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp ilrcpc\n"
    private val cortexA75 = "processor\t: 4\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"
    private val dimensity8400 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma lrcpc dcpop sha3 sm3 sm4 asimddp sha512 sve asimdfhm dit uscat ilrcpc flagm sb paca pacg dcpodp sve2 sveaes svepmull svebitperm svesha3 svesm4 flagm2 frint svei8mm svebf16 i8mm bf16 dgh bti\n"

    @Test fun cpuinfoSelectsBuildOnlyWhenEveryCoreHasRequiredTokens() {
        assertEquals(ParakeetBuild.Unsupported, parakeetBuildForCpuinfo(cortexA53))
        assertEquals(ParakeetBuild.Unsupported, parakeetBuildForCpuinfo(snapdragon680))
        // big.LITTLE: fast cores have dotprod+atomics, little cores do not.
        assertEquals(ParakeetBuild.Unsupported, parakeetBuildForCpuinfo(cortexA53 + cortexA75))
        // big.LITTLE: all cores have base features, only big core has i8mm.
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo(cortexA55 + dimensity8400))
        // i8mm without lrcpc/ilrcpc falls back to base because i8mm binary emits ldaprb and stlur.
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo("Features\t: fp asimd atomics fphp asimdhp asimddp i8mm\n"))
        assertEquals(ParakeetBuild.I8mm, parakeetBuildForCpuinfo(dimensity8400 + dimensity8400))
        // Empty Features value is a real line missing required flags.
        assertEquals(ParakeetBuild.Unsupported, parakeetBuildForCpuinfo("Features\t:\n"))
        // Exact tokens only, never substrings.
        assertEquals(ParakeetBuild.Unsupported, parakeetBuildForCpuinfo("Features\t: fp asimd xasimddp asimddp2 noatomics atomics_x svei8mm sme_i8mm\n"))
        // Missing or unreadable cpuinfo keeps today's base fallback.
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo(""))
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo("CPU implementer\t: 0x41\n"))
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo(null))
        // Bare "Features" without colon is ignored.
        assertEquals(ParakeetBuild.Base, parakeetBuildForCpuinfo("Features\n"))
    }

    @Test fun oldProcessorRoutesToStandardAndMapsToUserMessages() {
        var standardCalls = 0
        val decoded = transcribe(Engine.English, ShortArray(16_000), 16_000, { false },
            english = { _, _ -> EnglishResult.Unavailable(Unready.OldProcessor) },
            standard = { _, _ -> standardCalls++; "standard text" })
        assertEquals(Decoded("standard text", RanOn.OldProcessor), decoded)
        assertTrue(decoded.oldProcessor)
        assertFalse(decoded.lowMemory)
        assertEquals(1, standardCalls)

        assertEquals("standard dictation, as this phone's processor is too old for this model", ranOn(RanOn.OldProcessor))
        assertEquals(R.string.custom_model_old_processor, modelJobProblemRes(ModelJobProblem.OldProcessor))
        assertEquals(R.string.model_problem_old_processor_title, linkProblemTitleRes(ModelJobProblem.OldProcessor))
        assertEquals(R.string.custom_model_old_processor, linkProblemDetailRes(ModelJobProblem.OldProcessor))
        assertEquals(ModelPageState.Problem(ModelPageProblem.OldProcessor),
            modelPageState(OpenedFileModel.State.Problem(OpenedFileProblem.OldProcessor), ModelImportJob.State.Idle, null, null, false))
        assertEquals(ModelPageState.Problem(ModelPageProblem.OldProcessor),
            modelPageState(OpenedFileModel.State.Checking,
                ModelImportJob.State.Failed(7L, ModelImportJob.Source.File, ModelJobProblem.OldProcessor), 7L, null, false))
    }

    @Test fun diagnosticsNameTheLoadedBuildAndRepacking() {
        assertEquals("Faster English build: not loaded; weight repacking not known", fasterEnglishBuildLine(null, null))
        assertEquals("Faster English build: base; weight repacking on", fasterEnglishBuildLine("base", true))
        assertEquals("Faster English build: i8mm; weight repacking off", fasterEnglishBuildLine("i8mm", false))
        assertEquals("Faster English build: unsupported; weight repacking not known", fasterEnglishBuildLine("unsupported", null))
    }
}
