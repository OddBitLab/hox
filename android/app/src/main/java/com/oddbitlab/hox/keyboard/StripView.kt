package com.oddbitlab.hox.keyboard

import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.SurfaceView
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.inline.InlineContentView
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.useInter
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The strip above the keys, with the Hox mark at its trailing end where Gboard has its mic (its leading end
 * with Labs › Keyboard › Hox key on the left).
 * Idle it shows three suggestions (the likeliest, or the autocorrection in a small chip, in the
 * middle) or a hint and the Hox menu button. Dictating, the mark becomes ✓ and the strip becomes
 * the recording bar: the dot waveform's well grows out of it, with ✕ beside ✓.
 * [compact] is Labs › Keyboard › Hardware keyboard's strip without keys: no Hox menu key, and no tools or emoji
 * panel whose page the keys are needed for. */
internal class StripView(context: Context, private val ime: HexKeyboard, private val host: KeyboardView,
                         private val compact: Boolean = false) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private fun px(value: Float) = (value * density).roundToInt()
    private fun color(id: Int) = context.getColor(id)
    private val ink = color(R.color.ink)
    private val quiet = color(R.color.quiet)
    private val key = color(R.color.key)
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val stripHeight = px(if (landscape) KeyboardMetrics.STRIP_LANDSCAPE else KeyboardMetrics.STRIP)
    private val centre = px(if (landscape) KeyboardMetrics.STRIP_CENTER_LANDSCAPE else KeyboardMetrics.STRIP_CENTER)
    private val side = px(KeyboardMetrics.SIDE)
    private val hexWidth = px(KeyboardMetrics.HEX_KEY)
    private val pill = px(KeyboardMetrics.PILL)
    private val cancelWidth = dp(40)

    private val idleRow = LinearLayout(context)
    private val statusText = TextView(context)
    private val slotRow = LinearLayout(context)
    // Android's inline autofill suggestions (Labs › Keyboard › Password manager suggestions), in the
    // slots' place while the service has any: its own chips, which Hox lays out and never reads.
    private val inlineArea = InlineClipLayout(context)
    private val inlineChips = InlineChips(context)
    /** The last field's chips just went and this one's may be on their way: the hint waits, so it doesn't flash between them. */
    private var inlineSettling = false
    private val inlineSettled = Runnable { inlineSettling = false; update() }
    /** A key callout or the menu is up: another process's chip surfaces must not sit above either. */
    private var inlineCovered = false
    private val slotViews = List(3) { FrameLayout(context) }
    private val words = List(3) { Word(context) }
    private val measurePaint = TextPaint()
    private val dividers = List(2) { View(context) }
    private var offered = arrayOfNulls<String>(3)
    private var offeredKinds: List<Suggestion.Kind?> = List(3) { null }
    private val menuKey = TextView(context)
    /** The Clipboard page's destructive action beside Done, only while that page has something it may clear. */
    private var menuAction: (() -> Unit)? = null
    private val menuActionKey = toolButton(R.drawable.ic_trash, R.string.keyboard_clipboard_delete_all) { menuAction?.invoke() }
    // The tools in the hint's place while the strip has nothing else to show (Labs › Keyboard ›
    // Keyboard tools): emoji, paste, Hox's Keyboard settings and undo of the last autocorrection.
    private val toolsRow = LinearLayout(context)
    private val toolEmoji = toolButton(R.drawable.ic_emoji, R.string.keyboard_emoji) { host.openEmoji() }
    private val toolPaste = toolButton(R.drawable.ic_paste, R.string.keyboard_tool_paste) { ime.pasteClipboard() }
    private val toolClipboard = toolButton(R.drawable.ic_clipboard, R.string.keyboard_menu_clipboard) { host.openClipboard() }
    private val toolSettings = toolButton(R.drawable.ic_settings, R.string.keyboard_tool_settings) { ime.openKeyboardSettings() }
    private val toolUndo = toolButton(R.drawable.ic_undo, R.string.keyboard_tool_undo) { ime.engine.undoAutocorrection() }
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    // Labs › Keyboard › Keyboard tools between words: a key at the line's start that swaps the suggestions for the
    // tools and back. The tools stay until the suggestions change (typing, a pick, another field).
    private val toolsKey = toolButton(R.drawable.ic_tools, R.string.keyboard_tools_show) { toolsPinned = !toolsPinned; update() }
    private var toolsPinned = false
    // Undo dictation, in the slots' place after a dictation (iPhone Hox's chip).
    private val undoChip = TextView(context)
    private val undoBox = CentredRow(context)
    private var undoing = false
    /** The hint line holds a dictation's note ("No speech heard", "Recording stopped at its limit"), not the idle hint. */
    private var noting = false
    /** The idle hint answers a tap on the Hox key (no model, no microphone, a password field): until [answered], or until
     * something is typed after [answeredAt], it has the line before a copied item, the suggestions and the tools. A hint
     * nobody asked for gives way to them. */
    private var answering = false
    private var answeredAt = 0L
    private val answered = Runnable { answering = false; update() }
    private val timer = Handler(Looper.getMainLooper())
    // A dismissible line in the hint's place (Hox Preview's update): it goes for this field once typing starts.
    private val noticeRow = LinearLayout(context)
    private val noticeText = TextView(context)
    private val noticeClose = FrameLayout(context)
    private var notice: StripNotice? = null
    // Settings › Keyboard › Offer what I just copied: the latest text or image copy, for 3 minutes unless pasted, dismissed or replaced.
    private val copyRow = CentredRow(context, trailingBlank = dp(16))
    private val copyImage = ImageChip(R.string.keyboard_clipboard_type_image, R.string.keyboard_clipboard_image)
    private val copyChip = TextView(context)
    private val copyClose = FrameLayout(context)
    private var copy: CopiedText? = null
    private val copyExpired = Runnable { update() }
    /** Where a copy's or a screenshot's chip was tapped away, and until when a second tap there is still the same
     * double tap: it must not land on what takes the chip's place. */
    private val tappedAway = Rect()
    private var tappedAwayUntil = 0L
    // Settings > Keyboard > Offer my last screenshot: the screenshot's thumbnail chip, once, in the same place.
    private val shotRow = CentredRow(context, trailingBlank = dp(16))
    private val shotImage = ImageChip(R.string.keyboard_screenshot, R.string.keyboard_screenshot_offer)
    private val shotClose = FrameLayout(context)
    private var shot: Screenshot? = null
    private val shotExpired = Runnable { update() }

    private val well = FrameLayout(context)
    private val scope = DotScopeView(context)
    private val cancelKey = FrameLayout(context)
    private val hexKey = FrameLayout(context)
    private val hexFace = View(context)
    private val mark = ImageView(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val check = ImageView(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val spinner = ProgressBar(context, null, 0, android.R.style.Widget_Material_ProgressBar_Small)

    private var idle = true
    /** The phase [status] last showed, so a delayed announcement only speaks for the phase it was scheduled for. */
    private var phase = SpeechPhase.Idle
    /** Labs › Keyboard › Hox key on the left, as [placeHexKey] last laid the strip out. */
    private var hexKeyLeft = false
    private var reveal: ValueAnimator? = null
    private val holdHint = context.getString(R.string.keyboard_hint_hold)
    var hint = holdHint
        private set
    /** The Hox menu replaces the keys. */
    var choosing = false
    val recording get() = !idle

    // The Hox key: a tap dictates (✓ then finishes), a still hold of 350 ms is push to talk, and
    // a slide of 10 dp opens the menu, as on iPhone. It stays mounted while it turns into ✓, so
    // a hold's own finger-up finishes the dictation it started.
    private var held = false
    private var tracking = false
    private var trackingPointer = MotionEvent.INVALID_POINTER_ID
    private var originX = 0f
    private var originY = 0f
    private val slide = 10 * density
    private val hold = Runnable { if (tracking) held = ime.beginSpeech() }

    init {
        // Everything centres on one line, set so the room above the Hox key's circle matches the room
        // below it down to row 1's keycaps.
        setPadding(0, (2 * centre - stripHeight).coerceAtLeast(0), 0, (stripHeight - 2 * centre).coerceAtLeast(0))
        clipChildren = false

        statusText.apply {
            useInter(500); setTextColor(quiet); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setOnClickListener { if (choosing) host.backInMenu() else hintTap()?.invoke() }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (!choosing && hintTap() != null) info.className = Button::class.java.name
                }
            }
        }
        toolsKey.visibility = GONE
        idleRow.addView(toolsKey, LinearLayout.LayoutParams(dp(40), -1))
        idleRow.addView(statusText, LinearLayout.LayoutParams(0, -1, 1f))
        noticeText.apply {
            // Two lines when it must, shrinking from 14 dp down to 10 only as far as it must, as a dictation's note beside
            // the ↶ chip does: "Swipe typing isn’t available in Nederlands yet" names its language even at 360 dp.
            useInter(500); setTextColor(ink); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false; setLineSpacing(0f, 0.85f)
            setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_DIP)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), 0); isFocusable = true
            setOnClickListener { notice?.let { notice = null; update(); it.tap() } }
        }
        noticeClose.apply {
            isFocusable = true
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(16), dp(16), Gravity.CENTER))
            setOnClickListener { notice?.let { notice = null; update(); it.dismiss() } }
        }
        noticeRow.addView(noticeText, LinearLayout.LayoutParams(0, -1, 1f))
        noticeRow.addView(noticeClose, LinearLayout.LayoutParams(dp(40), -1))
        noticeRow.visibility = GONE
        idleRow.addView(noticeRow, LinearLayout.LayoutParams(0, -1, 1f))
        for (i in 0..2) {
            if (i > 0) slotRow.addView(dividers[i - 1].apply { setBackgroundColor(color(R.color.rule)) },
                LinearLayout.LayoutParams(maxOf(1, dp(1) / 2 + 1), dp(20)).apply { gravity = Gravity.CENTER_VERTICAL })
            words[i].apply {
                useInter(450); gravity = Gravity.CENTER; setTextColor(ink); setTextSize(TypedValue.COMPLEX_UNIT_DIP, StripText.SIZE)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
                setPadding(dp(10), 0, dp(10), 0); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            slotViews[i].apply {
                isFocusable = true
                setOnClickListener { host.flushRollover(); offered[i]?.let(ime.engine::pickSuggestion) }
                addView(words[i], LayoutParams(LayoutParams.WRAP_CONTENT, dp(30), Gravity.CENTER))
            }
            slotRow.addView(slotViews[i], LinearLayout.LayoutParams(0, -1, 1f))
        }
        idleRow.addView(slotRow, LinearLayout.LayoutParams(0, -1, 1f))
        inlineArea.addView(inlineChips, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inlineArea.visibility = GONE
        idleRow.addView(inlineArea, LinearLayout.LayoutParams(0, -1, 1f))
        toolsRow.gravity = Gravity.CENTER_VERTICAL
        listOf(toolEmoji, toolPaste, toolClipboard, toolSettings, toolUndo).forEach {
            toolsRow.addView(it, LinearLayout.LayoutParams(dp(40), -1))
        }
        toolsRow.visibility = GONE
        idleRow.addView(toolsRow, LinearLayout.LayoutParams(0, -1, 1f))
        undoBox.apply {
            undoChip.apply {
                text = context.getString(R.string.keyboard_undo_dictation); useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
                gravity = Gravity.CENTER; includeFontPadding = false; isFocusable = true
                background = shape(key, dp(14).toFloat()); setPadding(dp(12), 0, dp(14), 0)
                compoundDrawablePadding = dp(6)
                setCompoundDrawablesRelativeWithIntrinsicBounds(context.getDrawable(R.drawable.ic_undo)?.mutate()?.apply {
                    setTint(ink); setBounds(0, 0, dp(16), dp(16))
                }, null, null, null)
                setOnClickListener { host.flushRollover(); ime.engine.undoDictation() }
            }
            addView(undoChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
            visibility = GONE
        }
        idleRow.addView(undoBox, LinearLayout.LayoutParams(0, -1, 1f))
        copyChip.apply {
            useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL; includeFontPadding = false; isFocusable = true
            background = shape(key, dp(14).toFloat()); setPadding(dp(12), 0, dp(14), 0)
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelativeWithIntrinsicBounds(context.getDrawable(R.drawable.ic_clipboard)?.mutate()?.apply {
                setTint(ink); setBounds(0, 0, dp(16), dp(16))
            }, null, null, null)
            setOnClickListener { tapAway(copyRow); host.flushRollover(); copy?.let { ClipboardOffer.clear(context, durable = false); copy = null; ime.pasteCopied(it); update() } }
        }
        copyClose.apply {
            isFocusable = true; contentDescription = context.getString(R.string.keyboard_note_dismiss)
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(16), dp(16), Gravity.CENTER))
            setOnClickListener { tapAway(copyRow); copy?.let { ClipboardOffer.clear(context, durable = false); copy = null; update() } }
        }
        copyImage.apply {
            setOnClickListener { tapAway(copyRow); host.flushRollover(); copy?.let { ClipboardOffer.clear(context, durable = false); copy = null; ime.pasteCopied(it); update() } }
        }
        copyRow.addView(copyImage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        // The chip is as wide as its words (at most [copyWidth]), with its ✕ right beside it: a short copy is a short chip.
        copyRow.addView(copyChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        copyRow.addView(copyClose, LinearLayout.LayoutParams(dp(48), -1))
        copyRow.visibility = GONE
        fullHeightTouch(copyRow, copyChip)
        fullHeightTouch(copyRow, copyImage)
        idleRow.addView(copyRow, LinearLayout.LayoutParams(0, -1, 1f))
        shotImage.apply {
            setOnClickListener { tapAway(shotRow); host.flushRollover(); ime.insertScreenshot() }
        }
        shotClose.apply {
            isFocusable = true; contentDescription = context.getString(R.string.keyboard_note_dismiss)
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(16), dp(16), Gravity.CENTER))
            setOnClickListener { tapAway(shotRow); ime.dismissScreenshot() }
        }
        shotRow.addView(shotImage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        shotRow.addView(shotClose, LinearLayout.LayoutParams(dp(48), -1))
        shotRow.visibility = GONE
        fullHeightTouch(shotRow, shotImage)
        idleRow.addView(shotRow, LinearLayout.LayoutParams(0, -1, 1f))
        menuKey.apply {
            useInter(550); gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
            setOnClickListener { host.flushRollover(); if (choosing) host.closeMenu() else host.openMenu() }
            setPadding(dp(8), 0, dp(8), 0); isFocusable = true; minimumWidth = dp(40)
        }
        menuActionKey.visibility = GONE
        idleRow.addView(menuActionKey, LinearLayout.LayoutParams(dp(48), -1))
        idleRow.addView(menuKey, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, -1))
        if (compact) menuKey.visibility = GONE
        addView(idleRow, LayoutParams(-1, -1))

        well.background = shape(color(R.color.sheet), pill / 2f)
        well.clipToOutline = true
        well.addView(scope, LayoutParams(-1, -1).apply { marginStart = dp(10); marginEnd = dp(10) })
        // TalkBack says "Recording" as the bar appears and "Transcribing" when it changes (a live region:
        // a pane title would stay behind as the keyboard window's name).
        scope.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        scope.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(well, LayoutParams(-1, pill, Gravity.CENTER_VERTICAL))

        cancelKey.apply {
            contentDescription = context.getString(R.string.keyboard_cancel_dictation); isFocusable = true
            setOnClickListener { ime.cancelSpeech() }
            addView(View(context).apply { isDuplicateParentStateEnabled = true; background = pressable(color(R.color.modifier)) },
                LayoutParams(pill, pill, Gravity.CENTER))
            addView(icon(R.drawable.ic_cancel), LayoutParams(dp(19), dp(19), Gravity.CENTER))
        }
        addView(cancelKey, LayoutParams(cancelWidth, -1))

        hexKey.apply {
            isFocusable = true
            hexFace.isDuplicateParentStateEnabled = true
            addView(hexFace, LayoutParams(pill, pill, Gravity.CENTER))
            mark.setImageResource(R.drawable.hex_mark); mark.imageTintList = ColorStateList.valueOf(ink)
            addView(mark, LayoutParams(px(KeyboardMetrics.MARK), px(KeyboardMetrics.MARK), Gravity.CENTER))
            check.setImageResource(R.drawable.ic_check); check.imageTintList = ColorStateList.valueOf(ink)
            addView(check, LayoutParams(dp(19), dp(19), Gravity.CENTER))
            spinner.indeterminateTintList = ColorStateList.valueOf(ink)
            spinner.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(spinner, LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { ime.toggleSpeech() }
            setOnTouchListener { v, e -> hexTouch(v, e) }
        }
        addView(hexKey, LayoutParams(hexWidth, -1))
        placeHexKey()
        showIdle(true)
    }

    /** The Hox key's end of the strip: the right, where Gboard has its mic, or the left with Labs › Keyboard ›
     * Hox key on the left. ✕ sits beside it and the recording well grows out of it towards the other end; the
     * idle row (hint, suggestions, menu key) keeps its order in the rest. The keyboard is always laid out
     * left to right, so start is the left. */
    fun placeHexKey() {
        val left = ime.feedback.hexKeyLeft
        hexKeyLeft = left
        val edge = if (left) Gravity.START else Gravity.END
        fun FrameLayout.LayoutParams.ends(hexEnd: Int, otherEnd: Int) = apply {
            marginStart = if (left) hexEnd else otherEnd; marginEnd = if (left) otherEnd else hexEnd
        }
        idleRow.layoutParams = (idleRow.layoutParams as LayoutParams).ends(side + hexWidth, side)
        well.layoutParams = (well.layoutParams as LayoutParams).ends(
            side + hexWidth + cancelWidth - (cancelWidth - pill) / 2 + dp(6), side + px(KeyboardMetrics.GAP / 2))
        cancelKey.layoutParams = (cancelKey.layoutParams as LayoutParams).apply { gravity = edge }.ends(side + hexWidth, 0)
        hexKey.layoutParams = (hexKey.layoutParams as LayoutParams).apply { gravity = edge }.ends(side, 0)
        // They centre on the whole strip, so they move with the idle row even when their own size stays.
        listOf(undoBox, copyRow, shotRow).forEach { it.requestLayout() }
    }

    /** One chip, with or without its ✕, centred between the strip's two ends and not just in the room the menu and Hox
     * keys leave, as far as it fits beside them. [trailingBlank]: the empty edge of the ✕'s touch target, which the eye
     * doesn't count. */
    private inner class CentredRow(context: Context, private val trailingBlank: Int = 0) : LinearLayout(context) {
        init { gravity = Gravity.CENTER }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            val shown = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
            if (shown.isEmpty()) return
            val start = shown.minOf { it.left }; val end = shown.maxOf { it.right }
            val middle = this@StripView.width / 2 - idleRow.left - l
            val shift = centredShift(start, end, trailingBlank, middle, r - l)
            shown.forEach { it.offsetLeftAndRight(shift) }
        }
    }

    /** The chip in [row], with its ✕, is being tapped away. */
    private fun tapAway(row: ViewGroup) {
        val shown = (0 until row.childCount).map(row::getChildAt).filter { it.visibility != GONE }
        tappedAway.set(shown.minOf { it.left }, 0, shown.maxOf { it.right }, row.height)
        offsetDescendantRectToMyCoords(row, tappedAway)
        tappedAwayUntil = SystemClock.uptimeMillis() + ViewConfiguration.getDoubleTapTimeout()
    }
    /** The second tap of a double tap on a chip stops here, see [tappedAway]. */
    override fun onInterceptTouchEvent(ev: MotionEvent) = secondTap(ev) || super.onInterceptTouchEvent(ev)
    override fun onTouchEvent(event: MotionEvent) = secondTap(event) || super.onTouchEvent(event)
    private fun secondTap(e: MotionEvent) = e.actionMasked == MotionEvent.ACTION_DOWN && e.eventTime < tappedAwayUntil &&
        tappedAway.contains(e.x.toInt(), e.y.toInt())

    private fun hexTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                host.flushRollover()
                held = false; tracking = true; trackingPointer = e.getPointerId(e.actionIndex)
                originX = e.x; originY = e.y; v.isPressed = true
                if (!recording) postDelayed(hold, 350)
            }
            // A second finger neither re-arms the hold nor cancels it: the finger that went down owns the key.
            MotionEvent.ACTION_POINTER_DOWN -> Unit
            MotionEvent.ACTION_MOVE -> if (tracking) {
                val idx = e.findPointerIndex(trackingPointer)
                if (idx >= 0) {
                    val x = e.getX(idx); val y = e.getY(idx)
                    if (recording) {
                        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                        if (x < -slop || x > v.width + slop || y < -slop || y > v.height + slop) {
                            tracking = false; v.isPressed = false
                        }
                    } else if (!held && hypot(originX - x, originY - y) > slide) {
                        removeCallbacks(hold); host.openMenu()
                        tracking = false; v.isPressed = false
                    }
                }
            }
            // The finger that armed the key lifted while another stays down: the hold dies with it (no
            // recording starts after its finger left), no tap is read into a two-finger gesture, and a
            // recording the hold started finishes as on a plain lift.
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == trackingPointer) {
                    trackingPointer = MotionEvent.INVALID_POINTER_ID
                    removeCallbacks(hold); v.isPressed = false
                    if (held) ime.finishSpeech()
                    held = false; tracking = false
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold); v.isPressed = false
                if (held) ime.finishSpeech() else if (tracking) v.performClick()
                held = false; tracking = false; trackingPointer = MotionEvent.INVALID_POINTER_ID
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                // A cancelled hold that discards plays Labs › Dictation sounds' cancel sound, as ✕ does: it is a discard.
                if (held) { if (DictationField.cancelledHoldFinishes(ime.isInputViewShown && isShown)) ime.finishSpeech() else ime.cancelSpeech() }
                held = false; tracking = false; trackingPointer = MotionEvent.INVALID_POINTER_ID; v.isPressed = false
            }
        }
        return true
    }

    /** The slots left to right, as placed ([Suggestion.place], [SteadyStrip]): with what was typed among
     * them, typed in quotes on the left then the fix (in a chip) or the likeliest word in the middle;
     * otherwise the likeliest word in the middle and the next on the left, as Gboard and iPhone place
     * them. The emoji always keeps the last slot (Labs › Keyboard › Emoji suggestions). */
    fun suggestions(slots: List<Suggestion?>) {
        // Typing or swiping started: the suggestions (a swipe's word so far) matter more than the notice, which comes
        // back in the next field.
        if (slots.any { it?.kind == Suggestion.Kind.Typed } || ime.engine.swiping) notice = null
        val shown = List(Suggestion.SLOTS) { slots.getOrNull(it) }
        val next = Array(Suggestion.SLOTS) { shown[it]?.text }
        // New suggestions (a letter typed, a word picked, another field) bring them back from the tools key's swap.
        if (!next.contentEquals(offered)) toolsPinned = false
        offered = next
        offeredKinds = List(Suggestion.SLOTS) { shown[it]?.kind }
        var chip = -1
        for (i in 0..2) {
            val slot = shown[i]
            val s = slot?.text.orEmpty()
            val typed = slot?.kind == Suggestion.Kind.Typed
            val fix = slot?.kind == Suggestion.Kind.Fix
            val emoji = slot?.kind == Suggestion.Kind.Emoji
            if (fix) chip = i
            this.words[i].text = if (typed) context.getString(R.string.keyboard_literal, s) else s
            this.words[i].background = if (fix) shape(key, dp(14).toFloat()) else null
            slotViews[i].contentDescription = when {
                s.isEmpty() -> null
                typed -> context.getString(R.string.keyboard_keep, s)
                fix -> context.getString(R.string.keyboard_correction, s)
                emoji -> context.getString(R.string.keyboard_suggest_emoji, s)
                else -> context.getString(R.string.keyboard_suggest, s)
            }
            slotViews[i].isEnabled = s.isNotEmpty()
        }
        // A divider only between two filled slots, and never beside the chip.
        val filled = (0..2).map { words[it].text.isNotEmpty() }
        if (shown.any { it != null } && filled.none()) {
            HexProblems.record(context, ProblemArea.Suggestions, ProblemLevel.Error,
                "suggestions_present_but_slots_empty kinds=" + offeredKinds.joinToString("+") { it?.name ?: "none" })
        }
        dividers[0].visibility = if (chip == 0 || chip == 1 || !filled[0] || !filled[1]) INVISIBLE else VISIBLE
        dividers[1].visibility = if (chip == 1 || chip == 2 || !filled[1] || !filled[2]) INVISIBLE else VISIBLE
        weigh()
        update()
    }
    /** Each slot's share of the row follows its word's width, so a short word leaves the room a long
     * one needs; a word still wider than its share shrinks ([Word]) before it is ellipsized. A slot
     * never falls below a tappable width. */
    private fun weigh() {
        for (i in 0..2) {
            val word = words[i]
            val params = slotViews[i].layoutParams as LinearLayout.LayoutParams
            val weight = if (word.text.isEmpty()) 0f else maxOf(
                naturalWidth(word) + word.paddingLeft + word.paddingRight, dp(56).toFloat())
            if (params.weight == weight) continue
            params.weight = weight; slotViews[i].layoutParams = params
        }
    }
    /** [word]'s width at the strip's own size, whatever size it shrank to for its last slot. */
    private fun naturalWidth(word: TextView): Float {
        measurePaint.set(word.paint)
        measurePaint.textSize = dpToPx(StripText.SIZE, resources.displayMetrics)
        return measurePaint.measureText(word.text, 0, word.text.length)
    }
    /** Whether [hint] at 14 dp is wider than the room the menu and Hox keys leave it. */
    private fun hintTooWide(): Boolean {
        return wide(statusText, hint) > roomBeside(R.string.keyboard_menu_open)
    }
    /** [view]'s width with [text] at 14 dp. */
    private fun wide(view: TextView, text: String): Float {
        measurePaint.set(view.paint)
        measurePaint.textSize = 14 * density
        return measurePaint.measureText(text) + view.paddingLeft + view.paddingRight
    }
    /** The width the Hox key and the menu key, saying [menu], leave the rest of the line. */
    private fun roomBeside(menu: Int): Float {
        val key = if (compact) 0f else maxOf(dp(40).toFloat(), wide(menuKey, context.getString(menu)))
        val strip = if (width > 0) width else resources.displayMetrics.widthPixels
        return strip - 2 * side - hexWidth - key
    }
    /** The widest the copy chip gets: 220 dp and no wider than fits about the strip's middle. A number is shown whole
     * as long as it fits beside its ✕ and the keys, even off the middle. */
    private fun copyWidth(label: String): Int {
        val centred = dp((resources.configuration.screenWidthDp - 215).coerceIn(100, 220))
        return if (JustCopied.number(label)) maxOf(centred, roomBeside(R.string.keyboard_menu_more).toInt() - dp(48)) else centred
    }
    /** Undo dictation shows in the slots' place, or goes. */
    fun undo(shown: Boolean) { undoing = shown; update() }
    /** Whether Undo dictation is held now, even while a note or notice has the line. */
    val showingUndo get() = undoing
    /** The dictation's note in the hint line, or null when the line holds the idle hint. */
    val shownNote get() = hint.takeIf { noting }
    /** The notice showing now, if any. */
    val shownNotice get() = notice
    /** Shows [notice] (or none) in the hint's place until typing starts, a tap or its ✕. */
    fun notice(notice: StripNotice?) {
        this.notice = notice
        noticeText.text = notice?.text; noticeText.contentDescription = notice?.text
        noticeClose.contentDescription = notice?.dismissLabel
        update()
    }
    /** Android's inline autofill suggestions in the slots' place: the service's own views, in its
     * order, which Hox lays out and never reads. [unpinned] scroll and [pinned] stay at their edge.
     * Two empty lists bring the slots and their words back; a note or notice still has the line to
     * itself, and the chips return after it. */
    fun inlineSuggestions(unpinned: List<View>, pinned: List<View>) {
        val had = !inlineChips.isEmpty
        inlineChips.show(unpinned, pinned)
        // Leaving a field empties the line more than once: only the first time starts the wait.
        if (!inlineChips.isEmpty) { removeCallbacks(inlineSettled); inlineSettling = false }
        else if (had) { removeCallbacks(inlineSettled); inlineSettling = true; postDelayed(inlineSettled, INLINE_SETTLE_MS) }
        inlineZOrder()
        update()
    }
    /** The menu or a key callout covers part of the strip: foreign chip surfaces drop their top z-order
     * for exactly that time, as FlorisBoard's smartbar does, and get it back when the keys are uncovered. */
    fun inlineCovered(covered: Boolean) {
        if (inlineCovered == covered) return
        inlineCovered = covered
        inlineZOrder()
    }
    private fun inlineZOrder() {
        val top = !choosing && !inlineCovered
        fun put(view: View) {
            if (view is InlineContentView) view.setZOrderedOnTop(top)
            (view as? ViewGroup)?.let { for (i in 0 until it.childCount) put(it.getChildAt(i)) }
        }
        put(inlineArea)
    }
    fun update() {
        if (answering && ime.engine.lastEditAt > answeredAt) { answering = false; timer.removeCallbacks(answered) }
        // A dictation's note wins over the notice (Hox Preview's update line), which returns with the idle hint:
        // after typing, a tap or the next dictation.
        val spoken = idle && !choosing && (noting || answering)
        val noted = idle && !choosing && notice != null && !spoken
        val undo = idle && !choosing && undoing && !noted
        // The service's own chips take the slots' place while it has any, and the strip shows nothing
        // else beside them, except the words beside its pinned icon alone.
        val chips = idle && !choosing && !spoken && !noted && !undo &&
            !inlineChips.isEmpty
        val beside = chips && inlineChips.onlyPinned && offered.any { it != null }
        val line = idle && !choosing && (!chips || beside) && !undo && !noted && !answering && offered.any { it != null }
        // Between two fields' chips the line stays empty for a moment instead of flashing the hint.
        val settling = inlineSettling && idle && !choosing && !chips && !undo && !noted && !spoken && !line
        // The one offer rule owns the active copied item and newest screenshot. The copied item's durable
        // reference owns its lifecycle: closing or recreating this view never completes it. Typing after the copy does,
        // as for a screenshot, so the suggestions get the line back; the item stays in the clipboard page.
        val now = System.currentTimeMillis()
        var copied = if (!ime.locked && ime.feedback.offerCopied && ime.feedback.clipboardHistory) ClipboardOffer.current(context, now) else null
        if (copied != null && StripOfferRule.typedAfter(copied.copiedAt, ime.engine.lastEditAt)) {
            ClipboardOffer.clear(context, durable = false)
            copied = null
        }
        fun copyCandidate(item: CopiedText?): StripOfferCandidate? {
            if (item == null) return null
            val displayable = JustCopied.displayable(item) { image -> ClipboardImages.file(context, image) != null }
            val kind = if (item.isImage) StripOfferKind.ImageCopy else StripOfferKind.TextCopy
            return StripOfferCandidate(kind, item.copiedAt.toString(), item.copiedAt, done = false, displayable)
        }
        var shotItem = ime.screenshotOffer.takeUnless { ime.locked }
        if (shotItem != null && StripOfferRule.typedAfter(shotItem.takenAt, ime.engine.lastEditAt)) {
            ime.markScreenshotTypedPast(shotItem.id)
            shotItem = null
        }
        val choice = StripOfferRule.choose(
            copyCandidate(copied),
            shotItem?.let { StripOfferCandidate(StripOfferKind.Screenshot, it.id.toString(), it.takenAt, done = false) },
            now = now, secure = ime.engine.secure,
            copiesEnabled = ime.feedback.offerCopied && ime.feedback.clipboardHistory,
            screenshotsEnabled = ime.feedback.offerScreenshot,
            allowCopyInSecure = ime.feedback.clipboardInPasswords)
        // Never over the menu's title, a dictation's note, a notice, Undo or a password manager's chips: it waits for them.
        val offerVisible = idle && !choosing && !chips && !settling && !undo && !noted && !spoken
        val offerCopy = if (!offerVisible) null else when (choice?.kind) {
            StripOfferKind.TextCopy, StripOfferKind.ImageCopy -> copied
            else -> null
        }
        val offerShot = if (offerVisible && choice?.kind == StripOfferKind.Screenshot) shotItem else null
        val hasOffer = offerCopy != null || offerShot != null
        val swap = line && !beside && !hasOffer && ime.feedback.toolsBetweenWords && ime.feedback.keyboardTools && !ime.engine.secure && !compact
        val pinned = swap && toolsPinned
        val show = line && !pinned && !hasOffer
        // A password field may offer Paste (the editor pastes; Hox reads nothing). Other non-idle hints
        // still keep the line, as does the password word itself whenever there is no clip.
        val busy = !idle || choosing || show || chips || settling || undo || noted || answering || (!ime.engine.secure && hint != holdHint)
        showCopy(offerCopy)
        showShot(offerShot)
        val tools = if (hasOffer) emptyList() else KeyboardTools.tools(enabled = ime.feedback.keyboardTools,
            busy = busy, secure = { ime.engine.secure },
            emoji = { !compact && ime.engine.emojiAvailable }, canUndo = { ime.engine.canUndoAutocorrection },
            clipboard = { !ime.locked && ime.hasClipboard() }, history = { !ime.locked && ime.feedback.clipboardHistory },
            clipboardInPasswords = { ime.feedback.clipboardInPasswords })
            // The strip without keys has no page for the clipboard history (it opens the Hox menu's page).
            .filter { !compact || it != StripTool.Clipboard }
        noticeRow.visibility = if (noted) VISIBLE else GONE
        undoBox.visibility = if (undo) VISIBLE else GONE
        // A note that came with text ("Recording stopped at its limit") shares the line with Undo, which then takes only its width,
        // and the menu key shrinks to ⋯ as it does beside suggestions, so the note isn't cut short.
        val shared = undo && spoken
        (undoBox.layoutParams as LinearLayout.LayoutParams).apply {
            if ((weight == 0f) != shared) { width = if (shared) LinearLayout.LayoutParams.WRAP_CONTENT else 0; weight = if (shared) 0f else 1f; undoBox.layoutParams = this }
        }
        // Beside a note, Undo is its ↶ alone, named for TalkBack, so the note can be read whole (on two lines if it
        // needs them) at 360 dp and large text; once the note goes, the chip has its words again.
        val look = undoLook(shared)
        // A dictation's note gets the two lines even without Undo beside it: a failed dictation inserts no text,
        // and its instruction must not be cut to one line. So does an idle hint too long for one line.
        val noteLines = if (spoken || !choosing && hintTooWide()) 2 else look.noteLines
        if (undoChip.text.isEmpty() == look.label) {
            undoChip.text = if (look.label) context.getString(R.string.keyboard_undo_dictation) else ""
            undoChip.contentDescription = if (look.label) null else context.getString(R.string.keyboard_undo_dictation)
            undoChip.compoundDrawablePadding = if (look.label) dp(6) else 0
            undoChip.setPadding(dp(if (look.label) 12 else 13), 0, dp(if (look.label) 14 else 13), 0)
        }
        if (statusText.maxLines != noteLines) {
            // Two lines of 14 dp fit the strip's 44 dp only set close together, and Chinese's taller lines only a little
            // smaller: the note shrinks, down to 10 dp, only as far as it must. In dp as the strip's other words.
            statusText.maxLines = noteLines
            statusText.includeFontPadding = noteLines == 1
            statusText.setLineSpacing(0f, if (noteLines == 1) 1f else 0.85f)
            if (noteLines == 1) {
                statusText.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                statusText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            } else statusText.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_DIP)
        }
        inlineArea.visibility = if (chips) VISIBLE else GONE
        (inlineArea.layoutParams as LinearLayout.LayoutParams).apply {
            val fixed = if (beside) inlineChips.pinnedWidth() else 0
            if (width != fixed) { width = fixed; weight = if (beside) 0f else 1f; inlineArea.layoutParams = this }
        }
        toolsKey.visibility = if (swap) VISIBLE else GONE
        toolsKey.isActivated = pinned
        toolsKey.contentDescription = context.getString(if (pinned) R.string.keyboard_tools_hide else R.string.keyboard_tools_show)
        slotRow.visibility = if (show) VISIBLE else GONE
        toolsRow.visibility = if (tools.isNotEmpty()) VISIBLE else GONE
        toolEmoji.visibility = if (StripTool.Emoji in tools) VISIBLE else GONE
        toolPaste.visibility = if (StripTool.Paste in tools) VISIBLE else GONE
        toolClipboard.visibility = if (StripTool.Clipboard in tools) VISIBLE else GONE
        toolUndo.visibility = if (StripTool.Undo in tools) VISIBLE else GONE
        statusText.visibility = when {
            !idle || show || chips || (undo && !spoken) || noted || tools.isNotEmpty() || hasOffer -> GONE
            settling -> INVISIBLE
            else -> VISIBLE
        }
        menuKey.text = context.getString(when {
            choosing -> R.string.keyboard_menu_done
            show || undo || chips || settling || hasOffer -> R.string.keyboard_menu_more
            else -> R.string.keyboard_menu_open
        })
        menuKey.contentDescription = context.getString(if (choosing) R.string.keyboard_menu_done else R.string.keyboard_menu)
    }
    /** The copy chip shows [fresh] (or goes), and goes by itself once the copy leaves the freshness window. */
    private fun showCopy(fresh: CopiedText?) {
        if (fresh != copy) {
            removeCallbacks(copyExpired)
            copy = fresh
            if (fresh != null) {
                val label = if (fresh.isImage) "" else JustCopied.label(fresh.text)
                copyChip.text = label
                copyChip.maxWidth = copyWidth(label)
                copyChip.contentDescription = context.getString(R.string.keyboard_paste_copied, label)
                copyImage.visibility = if (fresh.isImage) VISIBLE else GONE
                copyChip.visibility = if (fresh.isImage) GONE else VISIBLE
                if (fresh.isImage) fresh.image?.let { image ->
                    ClipboardImages.file(context, image)?.let { file ->
                        ClipboardImages.thumbnail(context, ThumbnailSource(image.file, file = file), copyImage.picture, dp(48), dp(48))
                    }
                }
                postDelayed(copyExpired, (fresh.copiedAt + StripOfferRule.FRESH_MS - System.currentTimeMillis()).coerceAtLeast(0) + 1)
            }
        }
        copyRow.visibility = if (fresh != null) VISIBLE else GONE
        if (fresh == null) { copyImage.visibility = GONE; copyChip.visibility = VISIBLE }
    }
    /** The screenshot chip shows [fresh] and decodes its thumbnail off the main thread. */
    private fun showShot(fresh: Screenshot?) {
        if (fresh != shot) {
            removeCallbacks(shotExpired)
            shot = fresh
            if (fresh != null) {
                ClipboardImages.thumbnail(context, ThumbnailSource("screenshot:" + fresh.id, uri = fresh.uri),
                    shotImage.picture, dp(48), dp(48))
                postDelayed(shotExpired, (fresh.takenAt + StripOfferRule.FRESH_MS - System.currentTimeMillis()).coerceAtLeast(0) + 1)
            }
        }
        shotRow.visibility = if (fresh != null) VISIBLE else GONE
    }
    /** The menu opened: the hint line shows its page's title and goes back a page when tapped. */
    fun menuOpened() {
        statusText.isClickable = true
        statusText.compoundDrawablePadding = dp(6)
        statusText.setCompoundDrawablesRelativeWithIntrinsicBounds(androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_back)?.mutate()?.apply {
            setTint(quiet); setBounds(0, 0, dp(15), dp(15))
        }, null, null, null)
        inlineZOrder()
    }
    /** What a tap on the hint does: a missing model or microphone is fixed in Hox. No other hint does anything, and
     * none in a password field. */
    private fun hintTap(): (() -> Unit)? = when {
        !idle || ime.engine.secure -> null
        hint == context.getString(R.string.keyboard_hint_no_model) ||
            hint == context.getString(R.string.keyboard_hint_mox_off) -> ime::openSpeechModels
        hint == context.getString(R.string.keyboard_hint_microphone) -> ime::openMicrophone
        else -> null
    }
    fun menuClosed() {
        statusText.isClickable = hintTap() != null
        statusText.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
        statusText.contentDescription = null
        menuActionKey.visibility = GONE
        menuAction = null
        menuKey.text = context.getString(R.string.keyboard_menu_open); statusText.text = hint; inlineZOrder()
    }
    fun title(text: String) {
        statusText.text = text
        statusText.contentDescription = text + ", " + context.getString(R.string.keyboard_back)
    }
    /** An action belonging to the menu page beside its Done key. Only one page uses one now; changing pages hides it. */
    fun menuAction(show: Boolean, action: () -> Unit) {
        menuAction = action
        menuActionKey.visibility = if (show) VISIBLE else GONE
    }

    /** Shows [phase]'s strip; [note] says [hint] is a dictation's note. The caller has already closed the menu if
     * dictation is running. */
    fun status(phase: SpeechPhase, hint: String, menuVisible: Boolean, note: Boolean = false) {
        this.hint = hint
        this.phase = phase
        answering = false; timer.removeCallbacks(answered)
        noting = note && phase == SpeechPhase.Idle
        val wasIdle = idleRow.visibility == VISIBLE
        idle = phase == SpeechPhase.Idle
        val processing = phase == SpeechPhase.Transcribing
        if (!menuVisible) { statusText.isClickable = hintTap() != null; menuKey.text = context.getString(R.string.keyboard_menu_open); statusText.text = hint }
        if (idle != wasIdle) showIdle(idle)
        spinner.visibility = if (processing) VISIBLE else GONE
        check.visibility = if (!idle && !processing) VISIBLE else GONE
        hexKey.contentDescription = context.getString(when {
            idle -> R.string.keyboard_hex
            processing -> R.string.keyboard_transcribing
            else -> R.string.keyboard_finish_dictation
        })
        // Set just after the bar shows, so the live region announces it. Only for the phase it was scheduled
        // for: a new dictation started within the delay must not hear the old phase's word.
        val state = context.getString(if (processing) R.string.keyboard_transcribing else R.string.keyboard_recording)
        if (idle) scope.contentDescription = null else scope.postDelayed({ if (this.phase == phase) scope.contentDescription = state }, 200)
        if (idle || phase == SpeechPhase.Opening) scope.clear()
    }
    /** The hint just set answers a tap: it shows now. */
    fun answer() {
        answering = true; answeredAt = System.currentTimeMillis()
        timer.postDelayed(answered, ANSWER_MS)
        update()
    }
    /** Before [status]: this phase's hint and whether it is idle, so the caller can close the menu first. */
    fun prepare(phase: SpeechPhase, hint: String) { this.hint = hint; this.phase = phase; idle = phase == SpeechPhase.Idle }
    fun setLevel(value: Float) = scope.push(value)

    /** Idle: suggestions and the Hox mark. Dictating: the mark is ✓ and the well grows out of it, leftwards (or
     * rightwards with the Hox key on the left). */
    private fun showIdle(idle: Boolean) {
        reveal?.cancel(); reveal = null
        idleRow.visibility = if (idle) VISIBLE else GONE
        well.visibility = if (idle) GONE else VISIBLE
        cancelKey.visibility = if (idle) GONE else VISIBLE
        mark.visibility = if (idle) VISIBLE else GONE
        hexFace.background = if (idle) pressable(android.graphics.Color.TRANSPARENT) else pressable(key)
        well.clipBounds = null
        if (idle || !ValueAnimator.areAnimatorsEnabled()) return
        cancelKey.alpha = 0f
        reveal = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240; interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                val w = well.width
                if (w > 0) well.clipBounds = if (hexKeyLeft) Rect(0, 0, (w * f).roundToInt(), well.height)
                    else Rect((w * (1 - f)).roundToInt(), 0, w, well.height)
                cancelKey.alpha = f
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (reveal === animation) { well.clipBounds = null; cancelKey.alpha = 1f; reveal = null }
                }
            })
            start()
        }
    }

    fun cancelGestures() {
        removeCallbacks(hold)
        held = false; tracking = false; trackingPointer = MotionEvent.INVALID_POINTER_ID
        hexKey.isPressed = false
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(copyExpired)
        removeCallbacks(shotExpired)
        removeCallbacks(inlineSettled); inlineSettling = false
        cancelGestures()
        reveal?.cancel(); reveal = null; well.clipBounds = null
        super.onDetachedFromWindow()
    }

    /** A slot's word: [StripText.SIZE] when it fits, smaller (down to [StripText.MIN]) before the
     * strip ellipsizes it. The slot's width arrives as the measure spec, so nothing waits for layout. */
    private class Word(context: Context) : TextView(context) {
        private val measure = TextPaint()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                val available = MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight
                measure.set(paint)
                val fitted = fitTextSize(available.toFloat(), StripText.SIZE, StripText.MIN) { sp ->
                    measure.textSize = dpToPx(sp, resources.displayMetrics)
                    ceil(measure.measureText(text, 0, text.length))
                }
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, fitted)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** One of the strip's tools: its icon on the strip's line, with the cancel key's round press. */
    private fun toolButton(res: Int, label: Int, action: () -> Unit) = FrameLayout(context).apply {
        isFocusable = true; contentDescription = context.getString(label)
        addView(View(context).apply { isDuplicateParentStateEnabled = true; background = pressable(android.graphics.Color.TRANSPARENT) },
            LayoutParams(pill, pill, Gravity.CENTER))
        addView(icon(res), LayoutParams(dp(19), dp(19), Gravity.CENTER))
        setOnClickListener { host.flushRollover(); action() }
    }
    private fun icon(res: Int) = ImageView(context).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(ink)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    /** A chip's pill is 30 dp in a strip that is itself shorter than 48 dp: its touch target grows to the strip's
     * full height, the most the strip allows. The delegate follows the chip as its width changes with the text. */
    private fun fullHeightTouch(parent: View, target: View) {
        fun refresh() {
            if (target.width == 0 || parent.height == 0) return
            val rect = android.graphics.Rect()
            target.getHitRect(rect)
            rect.top = 0; rect.bottom = parent.height
            parent.touchDelegate = android.view.TouchDelegate(rect, target)
        }
        target.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> parent.post(::refresh) }
        parent.post(::refresh)
    }
    /** A copied image or a screenshot looks like a copied text: one pill, the picture in the icon's place and what it is
     * beside it, since a picture this small doesn't say it alone. */
    private inner class ImageChip(label: Int, spoken: Int) : LinearLayout(context) {
        val picture = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(color(R.color.sheet), dp(7).toFloat()); clipToOutline = true; foreground = thumbnailEdge()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        init {
            gravity = Gravity.CENTER_VERTICAL; isFocusable = true
            background = shape(key, dp(14).toFloat()); setPadding(dp(5), 0, dp(14), 0)
            contentDescription = context.getString(spoken)
            addView(picture, LayoutParams(dp(22), dp(22)))
            addView(TextView(context).apply {
                useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(ink)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
                setText(label); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
    }
    /** A hairline around a thumbnail: a picture of a white page would melt into the light chip without it. */
    private fun thumbnailEdge() = GradientDrawable().apply {
        setColor(android.graphics.Color.TRANSPARENT); cornerRadius = dp(7).toFloat()
        setStroke(maxOf(1, dp(1)), (quiet and 0xFFFFFF) or (0x66 shl 24))
    }
    private fun shape(fill: Int, radius: Float) = GradientDrawable().apply { setColor(fill); cornerRadius = radius }
    private fun pressable(fill: Int) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(R.color.pressed)) })
        addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) })
    }
}

/** [size] in dp as pixels. The strip's words are in dp, not sp: as Gboard's suggestions (Gboard 15.1, emulator),
 * they keep their size whatever the system font size, so a larger font never crowds the strip. */
private fun dpToPx(size: Float, metrics: DisplayMetrics): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, metrics)

/** How long the strip stays empty for the next field's chips after the last field's went, in ms: longer than a
 * password manager usually takes, short enough that a field without chips has its hint back at once. */
private const val INLINE_SETTLE_MS = 300L

/** How long a hint that answers a tap keeps the line, as a learned word's note does. */
private const val ANSWER_MS = 4_000L

/** How Undo dictation looks beside the hint line: while a dictation's note shares the line ([shared]) the chip is its
 * ↶ alone and the note may take two lines; otherwise the chip says "Undo dictation" and the line is one. */
internal data class UndoLook(val label: Boolean, val noteLines: Int)
internal fun undoLook(shared: Boolean) = if (shared) UndoLook(label = false, noteLines = 2) else UndoLook(label = true, noteLines = 1)

/** A container for another process's inline suggestion surfaces. Without a transparent top surface
 * underneath them and explicit per-draw clip bounds, those surfaces can keep drawing outside this
 * scrolling row and over the keyboard around it (the failure HeliBoard's same container documents). */
private class InlineClipLayout(context: Context) : FrameLayout(context) {
    private val contentBounds = Rect()
    // Before the draw, not during it: a cut set while drawing shows one frame late.
    private val clipBeforeDraw = android.view.ViewTreeObserver.OnPreDrawListener { clipInlineContent(this, this); true }

    init {
        val backing = SurfaceView(context)
        backing.setZOrderOnTop(true)
        backing.holder.setFormat(PixelFormat.TRANSPARENT)
        backing.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(backing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(clipBeforeDraw)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(clipBeforeDraw)
        super.onDetachedFromWindow()
    }

    /** Every chip is cut at [frame]: the scrolling ones at their own row, so none shows around a pinned one. */
    private fun clipInlineContent(view: View, frame: ViewGroup) {
        if (view is InlineContentView) {
            // What [frame] shows now: a scrolled row's own offset is not part of the descendant's.
            contentBounds.set(0, 0, frame.width, frame.height)
            contentBounds.offset(frame.scrollX, frame.scrollY)
            frame.offsetRectIntoDescendantCoords(view, contentBounds)
            // Each set asks for a new frame, even with the same cut: set every time, the strip would never stop drawing.
            if (view.clipBounds != contentBounds) view.clipBounds = contentBounds
            return
        }
        val inner = view as? HorizontalScrollView ?: frame
        (view as? ViewGroup)?.let { for (i in 0 until it.childCount) clipInlineContent(it.getChildAt(i), inner) }
    }
}
