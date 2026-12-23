package com.oddbitlab.hox.keyboard

import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.robolectric.shadows.ShadowLooper

/** Test classes share one process, so a keyboard created by an earlier class can still be loading the clipboard
 * history on its own thread, and deleting the image folder is queued on a worker. Both could land in the middle of
 * the next test: wait for them before resetting the history. A keyboard an earlier class never destroyed also still
 * listens to the history and would read it back, with its own settings, on every change: it is dropped first. */
internal fun awaitClipboardLeftovers() {
    ClipboardHistory.changed = null
    ShadowLooper.idleMainLooper()
    val loaders = setOf("Hox clipboard start", "Hox first-use warm-up")
    Thread.getAllStackTraces().keys.filter { it.name in loaders }.forEach { it.join(10_000) }
    val images = ClipboardImages::class.java.getDeclaredField("io").apply { isAccessible = true }
        .get(ClipboardImages) as ExecutorService
    images.submit {}.get(10, TimeUnit.SECONDS)
}
