package com.oddbitlab.hox

import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Screenshots join the clipboard history only while the screenshot offer is on: the history switch says so. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardHistoryDetailTest {
    @Test fun theHistoryDetailNamesTheScreenshotSwitchInEveryLanguage() {
        for (language in listOf("en", "de", "es", "fr", "it", "nb", "tr", "zh-rCN")) {
            RuntimeEnvironment.setQualifiers(language)
            val context: Context = RuntimeEnvironment.getApplication()
            val detail = context.getString(R.string.clipboard_history_detail)
            assertTrue("$language: $detail", detail.contains(context.getString(R.string.offer_screenshot)))
        }
    }
}
