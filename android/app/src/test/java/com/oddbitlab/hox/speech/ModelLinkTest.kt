package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelLinkTest {
    private fun accepted(text: String) = (ModelLinks.parse(text) as LinkParse.Accepted).link

    @Test fun parsesTheGoogleDriveShareForms() {
        val id = "abcDEF123_-x"
        val direct = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        assertEquals(direct, accepted("https://drive.google.com/file/d/$id/view?usp=sharing").url)
        assertEquals(direct, accepted("https://drive.google.com/open?id=$id").url)
        assertEquals(direct, accepted("https://drive.google.com/uc?id=$id&export=download&resourcekey=0-abc").url)
        assertTrue(accepted("https://drive.google.com/file/d/$id/view").drive)
    }

    @Test fun turnsAHuggingFaceBlobPageIntoItsFileAddress() {
        val link = accepted("https://huggingface.co/someone/model/blob/main/model.gguf")
        assertEquals("https://huggingface.co/someone/model/resolve/main/model.gguf", link.url)
    }

    @Test fun triesOtherSafeHttpsAddressesUnchanged() {
        val address = "https://models.example.org/path/model.gguf?download=1"
        assertEquals(address, accepted(address).url)
    }

    @Test fun refusesHttpUserInfoOddPortsAndLocalOrNumericHosts() {
        assertEquals(LinkParse.Rejected(LinkReject.NotHttps), ModelLinks.parse("http://example.org/model.gguf"))
        listOf(
            "https://127.0.0.1/model.gguf",
            "https://[::1]/model.gguf",
            "https://localhost/model.gguf",
            "https://printer.local/model.gguf",
            "https://user@example.org/model.gguf",
            "https://example.org:444/model.gguf",
        ).forEach { address ->
            assertEquals(address, LinkParse.Rejected(LinkReject.BadAddress), ModelLinks.parse(address))
        }
    }

    @Test fun choosesASafeDisplayName() {
        assertEquals("model.gguf", ModelLinks.fileName("attachment; filename=\"model.gguf\"", "https://x.test/a", "variant"))
        assertEquals("modèle.gguf", ModelLinks.fileName("attachment; filename*=UTF-8''mod%C3%A8le.gguf", "https://x.test/a", "variant"))
        assertEquals("last.gguf", ModelLinks.fileName(null, "https://x.test/folder/last.gguf?x=1", "variant"))
        assertEquals("variant", ModelLinks.fileName(null, "https://x.test/", "variant"))
        assertFalse(ModelLinks.fileName("attachment; filename=\"../bad/name.gguf\"", "https://x.test/a", "variant").contains('/'))
    }
}
