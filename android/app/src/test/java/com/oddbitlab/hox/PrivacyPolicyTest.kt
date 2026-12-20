package com.oddbitlab.hox

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The privacy policy ships in English and French, says Hox (never Hex, but one credit line), and names
 * exactly the network hosts the code contacts — no more, no fewer. The host lists are read out of the
 * policy files and out of the network sources, so the policy cannot drift from the code. */
class PrivacyPolicyTest {
    private val policyDir = File("../play/policy")
    private val english = File(policyDir, "privacy-policy.txt")
    private val french = File(policyDir, "privacy-policy-fr.txt")

    /** The sources that can open a connection. */
    private val networkSources = listOf(
        "src/main/java/com/oddbitlab/hox/update/UpdateManifest.kt",
        "src/main/java/com/oddbitlab/hox/update/UpdateNetwork.kt",
        "src/main/java/com/oddbitlab/hox/update/UpdateCenter.kt",
        "src/main/java/com/oddbitlab/hox/updates/UpdatesShared.kt",
        "src/main/java/com/oddbitlab/hox/speech/ModelStore.kt",
        "src/main/java/com/oddbitlab/hox/speech/Mox.kt",
        "src/main/java/com/oddbitlab/hox/speech/ModelLink.kt",
        "src/main/java/com/oddbitlab/hox/speech/ModelLinkDownload.kt",
    )

    /** Quoted tokens that are not contacted hosts: file names, and hosts the code rewrites or refuses
     * before any request is made (a pasted Drive link becomes drive.usercontent.google.com; a redirect
     * to a Google sign-in page is refused, never followed). */
    private val notContacted = setOf(
        "apk.part", "speech-model.gguf",
        "drive.google.com", "accounts.google.com",
    )

    /** Hosts the code can contact: every https:// address's host, and every quoted token that is
     * entirely a host (the allowlists name their hosts as plain strings). */
    private fun codeHosts(): Set<String> {
        val url = Regex("https://([a-z0-9.-]+)")
        val quoted = Regex("\"(\\.?[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,})\"")
        val hosts = mutableSetOf<String>()
        for (name in networkSources) {
            val text = File(name).readText()
            hosts += url.findAll(text).map { it.groupValues[1] }
            hosts += quoted.findAll(text).map { it.groupValues[1].removePrefix(".") }
        }
        return hosts - notContacted
    }

    /** Hosts a policy names: the host of each https:// address, and every bare domain left over
     * (an email address counts as its host). File names inside addresses never count, and a domain
     * at the end of a sentence still counts, so the lookahead allows a closing full stop. */
    private fun policyHosts(text: String): Set<String> {
        val url = Regex("https?://[^\\s,;)]+")
        val bare = Regex("(?<![\\w./-])((?:[a-z0-9-]+\\.)+[a-z]{2,})(?![\\w-])")
        val hosts = mutableSetOf<String>()
        var rest = text
        for (match in url.findAll(text)) {
            hosts += match.value.substringAfter("://").substringBefore('/')
            rest = rest.replace(match.value, " ")
        }
        hosts += bare.findAll(rest).map { it.groupValues[1] }
        return hosts
    }

    @Test fun bothPoliciesExist() {
        assertTrue("missing $english", english.isFile)
        assertTrue("missing $french", french.isFile)
    }

    @Test fun neitherPolicySaysHexButTheOneCreditLine() {
        for ((file, basedOn) in listOf(english to "based on", french to "basé sur")) {
            val lines = file.readText().lines().filter { it.contains("Hex") }
            assertEquals("${file.name}: expected exactly one line naming Hex, found $lines", 1, lines.size)
            val line = lines[0]
            assertTrue("${file.name}: the credit line must name Hox: $line", line.contains("Hox"))
            assertTrue("${file.name}: the credit line must say Hox is based on Hex: $line", line.contains(basedOn))
            assertTrue("${file.name}: the credit line must name the MIT licence: $line", line.contains("MIT"))
        }
    }

    @Test fun bothPoliciesNameTheSameHosts() {
        assertTrue("missing $english", english.isFile)
        assertTrue("missing $french", french.isFile)
        assertEquals(policyHosts(english.readText()), policyHosts(french.readText()))
    }

    @Test fun theNamedHostsAreExactlyTheOnesTheCodeContacts() {
        assertTrue("missing $english", english.isFile)
        assertEquals(codeHosts(), policyHosts(english.readText()))
    }
}
