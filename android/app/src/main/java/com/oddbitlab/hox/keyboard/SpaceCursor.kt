package com.oddbitlab.hox.keyboard

import android.view.KeyEvent
import java.text.BreakIterator
import kotlin.math.abs
import kotlin.math.sign

/** The space bar's touch, as Gboard's (black box, Pixel 8 emulator, API 36): a slide moves the cursor
 * along the line at once, one character after [start] of travel and one more each [step]; a press
 * that lifts within [QUICK_MS] types a space however far it drifted (Gboard: 150 ms always, 200 ms
 * for short drifts), and so does any press that never
 * moved the cursor. Only Hox's long press differs: held still, it opens the dictation-language menu, or with
 * Labs › Keyboard › Hold space to move the cursor it becomes a trackpad ([hold]), as iPhone Hox's space bar. In a
 * field of several lines the trackpad also steps up and down ([takeLine]). */
internal class SpaceGesture(private val start: Float, private val step: Float, private val stillSlop: Float) {
    companion object {
        const val QUICK_MS = 180L
        /** A line is this many character steps of travel: a thumb aiming sideways drifts more than one. */
        const val LINE_STEPS = 2
    }
    var sliding = false
        private set
    /** Held still past the hold delay with Labs › Keyboard › Hold space to move the cursor on ([hold]). */
    var held = false
        private set
    private var originX = 0f
    private var lastX = 0f
    private var originY = 0f
    private var downAt = 0L
    private var moved = 0f
    private var lastY = 0f
    // The trackpad's up and down: allowed, where the last step either way was taken, the characters last answered
    // and the line step not taken yet.
    private var vertical = false
    private var turnX = 0f
    private var turnY = 0f
    private var count = 0
    private var line = 0

    fun down(x: Float, y: Float, time: Long) {
        sliding = false; held = false; originX = x; lastX = x; originY = y; lastY = y; downAt = time; moved = 0f; line = 0
    }

    /** The finger moved: how many characters the cursor should be from where it was, or null until it slides. */
    fun move(x: Float, y: Float, time: Long): Int? {
        val dx = x - originX
        lastX = x; lastY = y
        if (held) return trackpad(x, y)
        moved = maxOf(moved, abs(dx), abs(y - originY))
        if (!sliding && abs(dx) >= start && time - downAt >= QUICK_MS) sliding = true
        return if (sliding) dx.sign.toInt() * characters(abs(dx)) else null
    }

    /** The held bar's characters from [originX]. A line is [LINE_STEPS] steps up or down from the last step, at least
     * twice as far as sideways, so a slanted sideways move stays sideways; characters then count from there. */
    private fun trackpad(x: Float, y: Float): Int {
        val rise = y - turnY
        val lineStep = LINE_STEPS * step
        if (vertical && abs(rise) >= lineStep && abs(rise) >= 2 * abs(x - turnX)) {
            line = rise.sign.toInt()
            turnY += line * lineStep; turnX = x; originX = x; count = 0
            return 0
        }
        val characters = (x - originX).sign.toInt() * (abs(x - originX) / step).toInt()
        if (characters != count) { count = characters; turnX = x; turnY = y }
        return characters
    }

    /** The line step the last [move] made, once: -1 up, 1 down, 0 none. */
    fun takeLine(): Int = line.also { line = 0 }

    fun characters(distance: Float) = if (distance < start) 0 else ((distance - start) / step).toInt() + 1

    /** The press was held still past the hold delay: the bar is a trackpad from where the finger is now, as iPhone
     * Hox's (one character each [step], no [start] to travel first), and lifting types nothing, moved or not. */
    fun hold(lines: Boolean = false) {
        held = true; sliding = true; originX = lastX
        vertical = lines; turnX = lastX; turnY = lastY; count = 0; line = 0
    }

    /** Still enough for a long press to mean the menu. */
    val still get() = moved < stillSlop

    /** The finger lifted: true when the press types its space. */
    fun up() = !sliding
}

/** Moves the cursor whole characters (grapheme clusters, so 👍🏽 is one) from where a slide began: left
 * from the selection's start, right from its end. Without a known position, or in a password field
 * whose text it shouldn't read, it steps with arrow keys instead. */
internal class CursorSlide(private val target: KeyboardTextTarget, start: Int, end: Int, private val readable: Boolean,
                           private val lines: Boolean = false) {
    private val window = 2000
    private val left: IntArray
    private val right: IntArray
    private val arrows = !readable || start < 0 || end < 0
    private val originStart: Int
    private val originEnd: Int
    private var at = 0
    // Set by the first line step: the positions read at the start no longer say where the cursor is.
    private var changedLine = false

    init {
        val beforeText = if (arrows) "" else target.before(window).orEmpty()
        val afterText = if (arrows) "" else target.after(window).orEmpty()
        originStart = if (arrows) 0 else maxOf(start, beforeText.length)
        originEnd = if (arrows) 0 else maxOf(end, originStart)
        left = if (arrows) IntArray(0) else boundaries(beforeText, backwards = true)
        right = if (arrows) IntArray(0) else boundaries(afterText, backwards = false)
    }

    /** Moves to [characters] from the origin; true when the cursor moved (false at the text's start or end, or
     * already there). With arrow keys the text's ends can't be read, so any step counts as a move. */
    fun moveTo(characters: Int): Boolean {
        if (changedLine) return stepTo(characters)
        if (arrows) {
            if (characters == at) return false
            while (at > characters) { target.sendKey(KeyEvent.KEYCODE_DPAD_LEFT); at-- }
            while (at < characters) { target.sendKey(KeyEvent.KEYCODE_DPAD_RIGHT); at++ }
            return true
        }
        val next = characters.coerceIn(-left.size, right.size)
        if (next == at) return false
        at = next
        when {
            next < 0 -> {
                val pos = (originStart - left[-next - 1]).coerceIn(0, originStart)
                target.setSelection(pos, pos)
            }
            next > 0 -> {
                val pos = originEnd + right[next - 1]
                target.setSelection(pos, pos)
            }
            else -> target.setSelection(originStart, originEnd)
        }
        return true
    }

    /** One line up ([direction] -1) or down (1) with an arrow key, in a field of several lines; characters count
     * from the new line. Only while there is text that way: an arrow key at the very start or end would move the
     * focus out of the field. On the first or last line it goes to the text's start or end. */
    fun moveLine(direction: Int): Boolean {
        if (!lines || !readable || direction == 0) return false
        changedLine = true; at = 0
        val text = if (direction < 0) target.before(1) else target.after(1)
        if (text.isNullOrEmpty()) return false
        target.sendKey(if (direction < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)
        return true
    }

    /** [moveTo] after a line step: arrow keys, no more of them than there are characters that way. None near
     * right-to-left text, where an arrow moves the other way and could leave the field. */
    private fun stepTo(characters: Int): Boolean {
        val by = characters - at
        if (by == 0) return false
        at = characters
        val before = target.before(window).orEmpty()
        val after = target.after(window).orEmpty()
        if (rightToLeft(before) || rightToLeft(after)) return false
        val count = minOf(abs(by), boundaries(if (by < 0) before else after, backwards = by < 0).size)
        repeat(count) { target.sendKey(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
        return count > 0
    }

    private companion object {
        fun rightToLeft(text: String) = text.any {
            val way = Character.getDirectionality(it)
            way == Character.DIRECTIONALITY_RIGHT_TO_LEFT || way == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
        }

        /** UTF-16 distances from the cursor to each character boundary, nearest first. */
        fun boundaries(text: String, backwards: Boolean): IntArray {
            if (text.isEmpty()) return IntArray(0)
            val it = BreakIterator.getCharacterInstance().apply { setText(text) }
            val out = ArrayList<Int>()
            if (backwards) {
                var p = it.last()
                while (true) { p = it.previous(); if (p == BreakIterator.DONE) break; out.add(text.length - p) }
            } else {
                var p = it.first()
                while (true) { p = it.next(); if (p == BreakIterator.DONE) break; out.add(p) }
            }
            return out.toIntArray()
        }
    }
}
