package com.oddbitlab.hox.update

import org.junit.Assert.assertEquals
import org.junit.Test

/** The installer's status message before it goes into the problem log: control characters collapsed, paths and
 * URLs redacted token by token, and a hard length cap. */
class UpdateInstallMessageTest {
    @Test fun nullAndBlankMessagesReadNone() {
        assertEquals("none", cleanInstallerStatusMessage(null))
        assertEquals("none", cleanInstallerStatusMessage(""))
        assertEquals("none", cleanInstallerStatusMessage("   "))
        assertEquals("none", cleanInstallerStatusMessage("\u0000\u0001"))
    }

    @Test fun controlCharactersBecomeSingleSpaces() {
        assertEquals("bad package", cleanInstallerStatusMessage("bad\u0000package"))
        assertEquals("a b c", cleanInstallerStatusMessage("  a\u0001\u0002b   c  "))
        assertEquals("word word", cleanInstallerStatusMessage("word  word"))
    }

    @Test fun pathsAndUrlsAreRedactedTokenByToken() {
        assertEquals("bad package at [path]", cleanInstallerStatusMessage("bad package at /data/user/0/x/hox.apk"))
        assertEquals("bad package at [path]", cleanInstallerStatusMessage("bad package at C:\\Users\\x\\hox.apk"))
        assertEquals("[path]", cleanInstallerStatusMessage("content://media/external/42"))
        assertEquals("[path]", cleanInstallerStatusMessage("Content://media/42"))
        assertEquals("[path]", cleanInstallerStatusMessage("file:///sdcard/hox.apk"))
        assertEquals("see [path]", cleanInstallerStatusMessage("see https://evil.example/x.apk"))
        // A token is only redacted when it carries a path marker; plain words stay.
        assertEquals("INSTALL_FAILED_INVALID_APK", cleanInstallerStatusMessage("INSTALL_FAILED_INVALID_APK"))
    }

    @Test fun theMessageIsCappedAt180Characters() {
        assertEquals(180, cleanInstallerStatusMessage("word ".repeat(100)).length)
        assertEquals("[path]", cleanInstallerStatusMessage("/".repeat(500)))
    }
}
