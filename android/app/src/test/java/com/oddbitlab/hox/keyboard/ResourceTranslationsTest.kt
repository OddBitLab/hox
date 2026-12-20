package com.oddbitlab.hox.keyboard

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every user-visible clipboard, screenshot and password-manager string must exist in each shipped language.
 * The test reads the resources directly, so it fails in testDebugUnitTest the moment a key is missing in one. */
class ResourceTranslationsTest {
    private val pattern = Regex("clipboard|screenshot|offer_|autofill|inline|paste|image|password_manager", RegexOption.IGNORE_CASE)
    private val languages = listOf("fr", "de", "es", "it", "nb", "tr", "zh-rCN")
    private val keyRe = Regex("<(?:string|plurals)\\s+name=\"([^\"]+)\"")

    private fun keys(file: File): Set<String> =
        if (file.isFile) keyRe.findAll(file.readText()).map { it.groupValues[1] }.toSet() else emptySet()

    private fun keysIn(dir: File): Set<String> =
        dir.listFiles().orEmpty().filter { it.extension == "xml" }.flatMap { keys(it) }.toSet()

    @Test fun clipboardScreenshotAndPasswordManagerStringsExistInEveryLanguage() {
        val res = File("src/main/res")
        assertTrue("test must run with android/app as its working directory", res.isDirectory)
        val required = keysIn(File(res, "values")).filter { pattern.containsMatchIn(it) }
        // 65 keys match after the new settings layout removed the clipboard-in-password-fields and
        // diagnostics strings; the floor only guards the pattern against silently matching nothing.
        assertTrue("the pattern must match the clipboard strings", required.size >= 60)
        val missing = linkedMapOf<String, MutableList<String>>()
        for (language in languages) {
            val have = keysIn(File(res, "values-$language"))
            for (key in required) if (key !in have) missing.getOrPut(language) { mutableListOf() }.add(key)
        }
        assertTrue("missing translations: " + missing.entries.joinToString("; ") { (lang, keys) -> "$lang: $keys" },
            missing.isEmpty())
    }

    @Test fun noLanguageFileDefinesAKeyTwice() {
        val res = File("src/main/res")
        val duplicates = mutableListOf<String>()
        for (language in languages + "default") {
            val dir = File(res, if (language == "default") "values" else "values-$language")
            dir.listFiles().orEmpty().filter { it.extension == "xml" }.forEach { file ->
                val keys = keyRe.findAll(file.readText()).map { it.groupValues[1] }.toList()
                keys.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.forEach {
                    duplicates += "${dir.name}/${file.name}:$it"
                }
            }
        }
        assertTrue("duplicate keys: $duplicates", duplicates.isEmpty())
    }
}
