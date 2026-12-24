package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import java.io.File
import java.util.concurrent.TimeUnit
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.SwipeReader
import com.oddbitlab.hox.typing.TypingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Measure the main-thread cost of final swipe decoding using the TypingLatencyTest style,
 * and verify that when SwipePreview already decoded the exact same path, lift reuses it without
 * running a second decode on the main thread and without ever changing the word. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeLatencyTest {
    private var ime: HexKeyboard? = null

    private val pitch = 39.5
    private val syntheticGrid: KeyGrid = run {
        val centres = LinkedHashMap<Char, KeyPoint>()
        for ((r, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex())
            for ((i, c) in letters.withIndex())
                centres[c] = KeyPoint(201 + (i - (letters.length - 1) / 2.0) * pitch, 66.5 + 56 * r)
        KeyGrid(centres, pitch, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private val model by lazy { TypingModel.file(File("src/main/assets/typing/en.hextm"), "en") }

    @After fun tearDown() {
        runCatching { ime?.onDestroy() }
        ime = null
    }

    private fun strokeFor(word: String, grid: KeyGrid): SwipeStroke {
        val st = SwipeStroke(0)
        var t = 0.0
        for (i in word.indices) {
            val pt = grid.centres.getValue(word[i])
            if (i == 0) {
                st.add(pt.x, pt.y, t)
            } else {
                val prev = grid.centres.getValue(word[i - 1])
                for (step in 1..6) {
                    t += 0.015
                    val f = step / 6.0
                    st.add(prev.x + (pt.x - prev.x) * f, prev.y + (pt.y - prev.y) * f, t)
                }
            }
        }
        return st
    }

    private fun List<Long>.percentile(percent: Int) = this[size * percent / 100]

    private fun printCost(label: String, times: List<Long>, allocations: List<Long>) {
        val sortedTimes = times.sorted()
        val sortedAllocations = allocations.sorted()
        println(label + ": median=%.3f ms p95=%.3f ms max=%.3f ms; allocated median=%d B p95=%d B max=%d B".format(
            sortedTimes[sortedTimes.size / 2] / 1e6, sortedTimes.percentile(95) / 1e6, sortedTimes.last() / 1e6,
            sortedAllocations[sortedAllocations.size / 2], sortedAllocations.percentile(95), sortedAllocations.last()))
    }

    @Test fun measureFinalSwipeDecodeCostAndAllocations() {
        val reader = SwipeReader(SpatialDecoder(model)).apply { prepare(false) }
        val words = listOf("the", "quick", "brown", "jumps", "keyboard", "together", "something", "beautiful")
        val strokes = words.map { strokeFor(it, syntheticGrid) }
        // Warm JIT
        repeat(3) { for (st in strokes) reader.ranked(reader.decode(st.xs, st.ys, st.ts, st.count, syntheticGrid, null, 8).candidates) }

        val times = ArrayList<Long>()
        val allocations = ArrayList<Long>()
        repeat(5) {
            for (st in strokes) {
                val before = AllocationProbe.bytes()
                val start = System.nanoTime()
                val out = reader.ranked(reader.decode(st.xs, st.ys, st.ts, st.count, syntheticGrid, null, 8).candidates)
                times.add(System.nanoTime() - start)
                allocations.add(AllocationProbe.bytes() - before)
                assertTrue(out.isNotEmpty())
            }
        }
        printCost("latency swipe decode cost", times, allocations)
        assertTrue("allocations measured", allocations.all { it >= 0 })
    }

    private fun setUpKeyboard(): Triple<HexKeyboard, EditText, KeyPlaneView> {
        val service = Robolectric.buildService(HexKeyboard::class.java).create().get().also { ime = it }
        service.feedback.swipe = true
        service.feedback.autoCapitalize = false
        TypingModel.sharedAsset(service.assets, "en", service.noBackupFilesDir)
        val edit = EditText(service)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = 0
            initialSelEnd = 0
        }
        InputMethodService::class.java.getDeclaredField("mInputBinding").apply { isAccessible = true }
            .set(service, InputBinding(ic, Binder(), 0, 0))
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }
            .set(service, ic)
        InputMethodService::class.java.getDeclaredField("mInputEditorInfo").apply { isAccessible = true }
            .set(service, info)
        InputMethodService::class.java.getDeclaredField("mInputStarted").apply { isAccessible = true }
            .set(service, true)
        InputMethodService::class.java.getDeclaredField("mDecorViewVisible").apply { isAccessible = true }
            .set(service, true)
        service.onStartInput(info, false)
        service.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()

        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(service) as KeyboardView
        // onStartInputView already parented the view to the IME window; move it to a shown activity
        // so View.post and postDelayed run instead of waiting in the attach run queue.
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        return Triple(service, edit, keys)
    }

    private fun waitForPreviewIdle(preview: SwipePreview) {
        val field = SwipePreview::class.java.getDeclaredField("inFlight").apply { isAccessible = true }
        val deadline = System.nanoTime() + 5_000_000_000L
        while (field.getBoolean(preview) && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(2)
        }
        ShadowLooper.idleMainLooper()
    }

    @Test fun liftReusesPreviewWhenPathIsIdenticalWithoutMainThreadDecode() {
        val (_, edit, keys) = setUpKeyboard()
        val geoMethod = KeyPlaneView::class.java.getDeclaredMethod("geometry").apply { isAccessible = true }
        val grid = geoMethod.invoke(keys) as KeyGrid
        @Suppress("UNCHECKED_CAST")
        val letters = KeyPlaneView::class.java.getDeclaredField("letters").apply { isAccessible = true }.get(keys) as Map<Char, KeyCap>
        val preview = KeyPlaneView::class.java.getDeclaredField("preview").apply { isAccessible = true }.get(keys) as SwipePreview

        fun liftBytesFor(word: String, advanceOnUp: Boolean): Pair<String, Long> {
            edit.setText("")
            edit.setSelection(0)
            val first = letters.getValue(word.first())
            val firstRow = first.parent as View
            fun inKey(c: Char): Pair<Float, Float> {
                val pt = grid.centres.getValue(c)
                return (pt.x - first.left).toFloat() to (pt.y - firstRow.top).toFloat()
            }
            val pts = word.map(::inKey)
            val base = SystemClock.uptimeMillis()
            var t = base
            first.dispatchTouchEvent(MotionEvent.obtain(base, t, MotionEvent.ACTION_DOWN, pts[0].first, pts[0].second, 0))
            for (i in 1 until pts.size) {
                val (x0, y0) = pts[i - 1]
                val (x1, y1) = pts[i]
                for (step in 1..4) {
                    t += 20
                    val f = step / 4f
                    first.dispatchTouchEvent(MotionEvent.obtain(base, t, MotionEvent.ACTION_MOVE,
                        x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, 0))
                }
            }
            // Advance uptime past SwipePreview.INTERVAL_MS and send one final MOVE at the exact end point
            // so SwipePreview decodes the complete path off the main thread.
            waitForPreviewIdle(preview)
            ShadowLooper.idleMainLooper(SwipePreview.INTERVAL_MS + 20, TimeUnit.MILLISECONDS)
            val finalT = SystemClock.uptimeMillis()
            first.dispatchTouchEvent(MotionEvent.obtain(base, finalT, MotionEvent.ACTION_MOVE, pts.last().first, pts.last().second, 0))
            waitForPreviewIdle(preview)

            val upX = if (advanceOnUp) pts.last().first + 3f else pts.last().first
            val upY = pts.last().second
            val bytesBefore = AllocationProbe.bytes()
            val start = System.nanoTime()
            first.dispatchTouchEvent(MotionEvent.obtain(base, finalT + 5, MotionEvent.ACTION_UP, upX, upY, 0))
            val elapsedNs = System.nanoTime() - start
            val allocated = AllocationProbe.bytes() - bytesBefore
            ShadowLooper.idleMainLooper()
            println("lift($word, samePath=${!advanceOnUp}): %.3f ms, %d B -> '${edit.text}'".format(elapsedNs / 1e6, allocated))
            return edit.text.toString() to allocated
        }

        // Warm up once
        liftBytesFor("together", advanceOnUp = false)

        // Exact same path on lift: must reuse the preview result (no main-thread decode allocation)
        // and produce the exact same word as a fresh decode.
        val (reusedWord, reusedBytes) = liftBytesFor("keyboard", advanceOnUp = false)
        val (freshWord, freshBytes) = liftBytesFor("keyboard", advanceOnUp = true)

        assertEquals("Reused preview must never change which word comes out", freshWord, reusedWord)
        // Half, not less: what the running JVM has compiled by now moves both figures (13% to 37% seen).
        assertTrue("Expected fresh decode ($freshBytes B) to allocate far more than reused lift ($reusedBytes B)",
            reusedBytes * 2 < freshBytes)
    }

    @Test fun theLiftStartsNoPreviewButAMoveStillDoes() {
        val (_, edit, keys) = setUpKeyboard()
        val grid = KeyPlaneView::class.java.getDeclaredMethod("geometry").apply { isAccessible = true }.invoke(keys) as KeyGrid
        @Suppress("UNCHECKED_CAST")
        val letters = KeyPlaneView::class.java.getDeclaredField("letters").apply { isAccessible = true }.get(keys) as Map<Char, KeyCap>
        val preview = KeyPlaneView::class.java.getDeclaredField("preview").apply { isAccessible = true }.get(keys) as SwipePreview
        val inFlight = SwipePreview::class.java.getDeclaredField("inFlight").apply { isAccessible = true }
        val first = letters.getValue('k')
        val row = first.parent as View
        val points = "keyboard".map { c ->
            val point = grid.centres.getValue(c)
            (point.x - first.left).toFloat() to (point.y - row.top).toFloat()
        }
        /** Swipes the path and lifts, [late] after the preview interval (where a preview could start) or within it. */
        fun swipe(late: Boolean): String {
            edit.setText("")
            edit.setSelection(0)
            ShadowLooper.idleMainLooper(1_000, TimeUnit.MILLISECONDS)
            val base = SystemClock.uptimeMillis()
            fun send(action: Int, time: Long, x: Float, y: Float) {
                val event = MotionEvent.obtain(base, time, action, x, y, 0)
                first.dispatchTouchEvent(event)
                event.recycle()
            }
            send(MotionEvent.ACTION_DOWN, base, points[0].first, points[0].second)
            var time = base
            for (i in 1 until points.size) {
                val (x0, y0) = points[i - 1]
                val (x1, y1) = points[i]
                for (step in 1..4) {
                    if (i == points.lastIndex && step == 4) break
                    time += 20
                    send(MotionEvent.ACTION_MOVE, time, x0 + (x1 - x0) * step / 4f, y0 + (y1 - y0) * step / 4f)
                }
            }
            waitForPreviewIdle(preview)

            // A move past the interval starts a preview; the main looper is not run, so it stays in flight.
            ShadowLooper.idleMainLooper(SwipePreview.INTERVAL_MS + 20, TimeUnit.MILLISECONDS)
            send(MotionEvent.ACTION_MOVE, time + 10, points.last().first - 3f, points.last().second)
            assertTrue("a moving finger is still previewed", inFlight.getBoolean(preview))
            waitForPreviewIdle(preview)

            // The lift's point is one no preview has read.
            if (late) ShadowLooper.idleMainLooper(SwipePreview.INTERVAL_MS + 20, TimeUnit.MILLISECONDS)
            send(MotionEvent.ACTION_UP, time + 20, points.last().first, points.last().second)
            assertEquals("no preview for the lift", false, inFlight.getBoolean(preview))
            ShadowLooper.idleMainLooper()
            return edit.text.toString()
        }

        swipe(late = false)
        val soon = swipe(late = false)
        assertTrue("a word went in", soon.isNotBlank())
        assertEquals("the same word, however late the lift", soon, swipe(late = true))
    }
}
