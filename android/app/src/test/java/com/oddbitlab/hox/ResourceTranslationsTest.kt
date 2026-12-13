package com.oddbitlab.hox

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** French, Turkish and Simplified Chinese are complete app languages: every translatable key in the default
 * resources exists there, with the same type, formatting arguments, escaped line breaks and inline markup. */
class ResourceTranslationsTest {
    private data class Entry(val file: String, val element: Element) {
        val name get() = element.getAttribute("name")
        val translatable get() = element.getAttribute("translatable") != "false"
    }

    private fun entries(dir: String): Map<String, Entry> {
        val root = File("src/main/res", dir)
        return root.listFiles().orEmpty().filter { it.name.startsWith("strings") && it.extension == "xml" }
            .sortedBy { it.name }.flatMap { file ->
                val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                val children = builder.parse(file).documentElement.childNodes
                (0 until children.length).mapNotNull { children.item(it) as? Element }
                    .filter { it.tagName == "string" || it.tagName == "plurals" }
                    .map { it.getAttribute("name") to Entry(file.name, it) }
            }.toMap()
    }

    private val format = Regex("%(?:\\d+\\$)?\\d*(?:\\.\\d+)?[sdfoxXeEgGaA]")

    private fun formats(text: String): List<String> =
        format.findAll(text.replace("%%", "")).map { it.value }.toList().sorted()

    private fun parts(entry: Entry): List<String> = when (entry.element.tagName) {
        "plurals" -> (0 until entry.element.childNodes.length).mapNotNull { entry.element.childNodes.item(it) as? Element }
            .filter { it.tagName == "item" }.map { it.textContent }
        else -> listOf(entry.element.textContent)
    }

    private fun formatShapes(entry: Entry) = parts(entry).map { formats(it) }.toSet()

    private fun markup(entry: Entry): List<String> {
        fun inside(e: Element): List<String> = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
            .flatMap { listOf(it.tagName) + inside(it) }
        return parts(entry).zip(
            when (entry.element.tagName) {
                "plurals" -> (0 until entry.element.childNodes.length).mapNotNull { entry.element.childNodes.item(it) as? Element }
                    .filter { it.tagName == "item" }
                else -> listOf(entry.element)
            }).flatMap { (_, item) -> inside(item) }.sorted()
    }

    private fun escapedNewlines(entry: Entry) = parts(entry).map { part ->
        var count = 0
        var at = 0
        while (part.indexOf("\\n", at).also { if (it >= 0) at = it + 2 } >= 0) count++
        count
    }.sum()

    @Test fun completeLanguagesHaveEveryTranslatableKey() {
        val base = entries("values")
        for (dir in listOf("values-fr", "values-tr", "values-zh-rCN")) {
            val translated = entries(dir)
            val wanted = base.filterValues { it.translatable }
            val missing = wanted.keys - translated.keys
            val extra = translated.keys - base.keys
            val wrongType = wanted.keys.filter { key ->
                translated[key]?.element?.tagName != wanted.getValue(key).element.tagName
            }
            assertEquals("$dir missing: $missing", emptyList<String>(), missing.sorted())
            assertEquals("$dir extra: $extra", emptyList<String>(), extra.sorted())
            assertEquals("$dir wrong types: $wrongType", emptyList<String>(), wrongType.sorted())
        }
    }

    @Test fun translationsKeepTheSameFormattingArgumentsAndMarkup() {
        val base = entries("values").filterValues { it.translatable }
        for (dir in listOf("values-fr", "values-tr", "values-zh-rCN")) {
            val translated = entries(dir)
            val badFormats = ArrayList<String>()
            val badMarkup = ArrayList<String>()
            val badNewlines = ArrayList<String>()
            for ((key, source) in base) {
                val target = translated[key] ?: continue
                val sourceShapes = formatShapes(source)
                val targetShapes = formatShapes(target)
                if (targetShapes.isEmpty() || !sourceShapes.containsAll(targetShapes)) badFormats +=
                    "$key ${source.file}: $sourceShapes != ${target.file}: $targetShapes"
                if (markup(source) != markup(target)) badMarkup += key
                if (escapedNewlines(source) != escapedNewlines(target)) badNewlines += key
            }
            assertEquals("$dir placeholder mismatches", emptyList<String>(), badFormats.sorted())
            assertEquals("$dir markup mismatches", emptyList<String>(), badMarkup.sorted())
            assertEquals("$dir escaped-newline mismatches", emptyList<String>(), badNewlines.sorted())
        }
    }

    @Test fun singularQuantitiesExistWhereTheLanguageUsesThem() {
        val base = entries("values").filterValues { it.translatable && it.element.tagName == "plurals" }
        for ((dir, needsOne) in mapOf("values-fr" to true, "values-tr" to true, "values-zh-rCN" to false)) {
            val translated = entries(dir)
            for ((key, source) in base) {
                val target = translated[key] ?: continue
                val quantities = (0 until target.element.childNodes.length)
                    .mapNotNull { target.element.childNodes.item(it) as? Element }
                    .filter { it.tagName == "item" }.map { it.getAttribute("quantity") }.toSet()
                if (needsOne) assertTrue("$dir $key has no one quantity", "one" in quantities)
                else assertFalse("$dir $key has an unneeded one quantity", "one" in quantities)
                assertTrue("$dir $key has no quantities", quantities.isNotEmpty())
                assertTrue("$dir $key lost the other quantity", "other" in quantities || key !in base.keys)
            }
        }
    }

    @Test fun countableNumbersArePluralsUnlessTheyAreMeasurementsOrOrdinals() {
        val measurementsOrOrdinals = mapOf(
            "setup_step_count" to "setup step ordinal",
            "setup_mox_size" to "download size in MB",
            "setup_mox_downloading" to "download percentage",
            "setup_mox_progress_mb" to "downloaded and total size in MB",
            "setup_mox_paused" to "paused download percentage",
            "setup_mox_interrupted" to "download percentage",
            "models_total" to "storage size in MB",
            "models_size" to "file size in MB",
            "models_cleanup_detail" to "storage size in MB",
            "speech_model_mox_detail" to "download size in MB",
            "setup_try_model_loading" to "download percentage",
            "setup_try_built_in_loading" to "download percentage",
            "model_loading" to "download percentage",
            "speech_model_custom_detail" to "file size in MB",
            "speech_model_delete_detail" to "file size in MB",
            "home_ready_downloading" to "download percentage",
            "fast_english_detail" to "file size in MB",
            "fast_english_download" to "file size in MB",
            "fast_english_loading" to "file size and download percentage",
            "fast_english_ready" to "file size in MB",
            "fast_english_waiting_wifi" to "file size in MB",
            "fast_english_chosen_waiting" to "file size in MB",
            "fast_english_chosen_loading" to "file size and download percentage",
            "pick_model_detail" to "file size in MB",
            "hold_delay_millis" to "milliseconds",
            "delete_words_delay_ms" to "milliseconds",
            "delete_words_speedup_percent" to "percentage",
            "adaptive_touch_learning" to "progress toward a fixed total",
            "key_click_volume_percent" to "percentage",
            "key_vibration_percent" to "percentage",
            "diagnostics_running" to "test number of a total",
            "diagnostics_tap_pulse" to "milliseconds",
            "diagnostics_tap_strength" to "percentage",
            "feedback_picture" to "ordinal picture number",
            "feedback_remove_picture" to "ordinal picture number",
            "feedback_sending" to "upload percentage",
        )
        val decimal = Regex("%(?:\\d+\\$)?\\d*(?:\\.\\d+)?d")
        val countedStrings = entries("values").filterValues { entry ->
            entry.translatable && entry.element.tagName == "string" &&
                decimal.containsMatchIn(entry.element.textContent.replace("%%", ""))
        }.keys.sorted()
        assertEquals(measurementsOrOrdinals.keys.sorted(), countedStrings)
    }

    @Test fun translationsDoNotUseEmDashes() {
        for (dir in listOf("values-fr", "values-tr", "values-zh-rCN")) {
            val bad = entries(dir).filterValues { it.element.textContent.contains('—') }.keys.sorted()
            assertEquals("$dir em dashes: $bad", emptyList<String>(), bad)
        }
    }
}
