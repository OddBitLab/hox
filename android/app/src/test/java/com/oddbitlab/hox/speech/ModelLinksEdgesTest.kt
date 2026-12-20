package com.oddbitlab.hox.speech

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edge cases of paste-a-link parsing and the redirect safety rule around it. */
class ModelLinksEdgesTest {
    private fun accepted(text: String) = (ModelLinks.parse(text) as LinkParse.Accepted).link

    @Test fun emptyAndMalformedInputIsRejected() {
        assertEquals(LinkParse.Rejected(LinkReject.BadAddress), ModelLinks.parse(""))
        assertEquals(LinkParse.Rejected(LinkReject.BadAddress), ModelLinks.parse("   "))
        assertEquals(LinkParse.Rejected(LinkReject.BadAddress), ModelLinks.parse("not a uri"))
        assertEquals(LinkParse.Rejected(LinkReject.BadAddress), ModelLinks.parse("https://"))
        assertEquals(LinkParse.Rejected(LinkReject.NotHttps), ModelLinks.parse("ftp://example.org/m.gguf"))
    }

    @Test fun aDriveLinkWithoutAValidFileIdIsTriedUnchanged() {
        val short = "https://drive.google.com/file/d/SHORT/view"
        assertEquals(short, accepted(short).url)
        assertFalse(accepted(short).drive)
        val badChars = "https://drive.google.com/open?id=abc%20DEF"
        assertEquals(badChars, accepted(badChars).url)
        assertFalse(accepted(badChars).drive)
        val notAShare = "https://drive.google.com/drive/my-drive"
        assertEquals(notAShare, accepted(notAShare).url)
        assertFalse(accepted(notAShare).drive)
        // The id length boundary is inclusive at 8.
        assertTrue(accepted("https://drive.google.com/open?id=abcdefgh").drive)
        assertFalse(accepted("https://drive.google.com/open?id=abcdefg").drive)
    }

    @Test fun onlyTheFirstBlobSegmentBecomesResolve() {
        assertEquals("https://huggingface.co/x/resolve/blob/m.gguf",
            accepted("https://huggingface.co/x/blob/blob/m.gguf").url)
        assertEquals("https://huggingface.co/x/raw/main/m.gguf",
            accepted("https://huggingface.co/x/raw/main/m.gguf").url)
    }

    @Test fun safeAddressesKeepTheirExplicitDefaultPortAndTrailingDot() {
        assertEquals("https://example.org:443/m.gguf", accepted("https://example.org:443/m.gguf").url)
        assertEquals("https://example.org./m.gguf", accepted("https://example.org./m.gguf").url)
    }

    @Test fun thePartKeyIsStableAndUniquePerAddress() {
        val key = ModelLinks.partKey("https://example.org/m.gguf")
        assertEquals(24, key.length)
        assertEquals(key, ModelLinks.partKey("https://example.org/m.gguf"))
        assertNotEquals(key, ModelLinks.partKey("https://example.org/other.gguf"))
        assertTrue(key.all { it in "0123456789abcdef" })
    }

    @Test fun googleSignInIsOnlyAccountsGoogleCom() {
        assertTrue(ModelLinks.isGoogleSignIn(URI("https://accounts.google.com/signin")))
        assertTrue(ModelLinks.isGoogleSignIn(URI("https://accounts.google.com./signin")))
        assertFalse(ModelLinks.isGoogleSignIn(URI("https://example.org/accounts.google.com")))
        assertFalse(ModelLinks.isGoogleSignIn(URI("https://accounts.google.com.evil.org/")))
    }

    @Test fun numericHostsAreRejectedInEveryForm() {
        // The rule's contract: "never a numeric or local-only host". Dotted quads are refused, and so must
        // every other numeric spelling be.
        for (host in listOf(
            "127.0.0.1", "2130706433", "1234.1.1.1", "0x7f.0.0.1",
            "0x7f000001", "0X7F000001", "0177.0.0.1", "2130706433.", "0x7f000001."
        )) {
            assertEquals(host, LinkParse.Rejected(LinkReject.BadAddress),
                ModelLinks.parse("https://$host/m.gguf"))
        }
    }

    @Test fun namedDomainsKeepBeingAccepted() {
        for (host in listOf("huggingface.co", "1password.com", "123.example.org", "drive.google.com", "github.com")) {
            val link = accepted("https://$host/m.gguf")
            assertEquals("https://$host/m.gguf", link.url)
            assertFalse(link.drive)
        }
    }
}
