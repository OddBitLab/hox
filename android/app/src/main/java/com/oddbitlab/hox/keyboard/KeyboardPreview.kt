package com.oddbitlab.hox.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.LetterCase
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.useInter
import kotlin.math.roundToInt

/** The keyboard as it opens in an empty text field, only to look at (setup's first step): the strip, the letters and the
 * bottom row in the person's own layout, height and colours, built from the keyboard's own caps, rows and sizes, so it
 * changes with them. It is laid out as wide as the screen, as the keyboard is, then drawn smaller to fit the room it is
 * given. It takes no touch and no focus, and TalkBack does not see it. */
@SuppressLint("ViewConstructor")
internal class KeyboardPreview(context: Context, private val typing: TypingPreferences, layout: Spoken,
                               private val spoken: DictationLanguage) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private fun px(value: Float) = (value * density).roundToInt()
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val caps = KeyCaps(context, KeyPaints(context, typing.drawnKeyColor), KeyRows.labelBase(resources), haptics = { false })
    private val size = KeySize.of(resources, typing.height).rows
    private val side = KeyboardMetrics.SIDE * density
    private val gap = KeyboardMetrics.GAP * density
    /** The page the engine shows first: the letters, a capital waiting where sentences start with one. */
    private val page = KeyboardPage(layout, symbols = false, more = false, shifted = typing.autoCapitalize, locked = false,
        enter = EnterKey.from(null), numberRow = typing.numberRow,
        currency = if (typing.localCurrency) LocalCurrency.local() else null)
    private val board = LinearLayout(context)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        layoutDirection = LAYOUT_DIRECTION_LTR
        board.orientation = LinearLayout.VERTICAL
        board.setBackgroundColor(context.getColor(R.color.keyboard))
        addStrip()
        addLetters()
        addBottom()
        addView(board)
    }

    override fun dispatchTouchEvent(event: MotionEvent) = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val full = maxOf(width, resources.displayMetrics.widthPixels)
        board.measure(MeasureSpec.makeMeasureSpec(full, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val scale = width.toFloat() / full
        board.pivotX = 0f; board.pivotY = 0f; board.scaleX = scale; board.scaleY = scale
        setMeasuredDimension(width, (board.measuredHeight * scale).roundToInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) =
        board.layout(0, 0, board.measuredWidth, board.measuredHeight)

    private fun icon(res: Int) = ImageView(context).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(context.getColor(R.color.ink))
    }

    /** The strip with nothing typed and nothing copied, as [StripView] places it: the tools, the menu key, the Hox key. */
    private fun addStrip() {
        val height = px(if (landscape) KeyboardMetrics.STRIP_LANDSCAPE else KeyboardMetrics.STRIP)
        val centre = px(if (landscape) KeyboardMetrics.STRIP_CENTER_LANDSCAPE else KeyboardMetrics.STRIP_CENTER)
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(KeyboardMetrics.SIDE), (2 * centre - height).coerceAtLeast(0), px(KeyboardMetrics.SIDE),
                (height - 2 * centre).coerceAtLeast(0))
        }
        fun cell(view: View, width: Int, icon: Int) = row.addView(FrameLayout(context).apply {
            addView(view, FrameLayout.LayoutParams(icon, icon, Gravity.CENTER))
        }, LinearLayout.LayoutParams(width, -1))
        val hox = { cell(icon(R.drawable.hex_mark), px(KeyboardMetrics.HEX_KEY), px(KeyboardMetrics.MARK)) }
        if (typing.hexKeyLeft) hox()
        val tools = KeyboardTools.tools(enabled = typing.keyboardTools, busy = false, secure = { false }, emoji = { true },
            canUndo = { false }, clipboard = { false }, history = { typing.clipboardHistory },
            clipboardInPasswords = { typing.clipboardInPasswords })
        if (StripTool.Emoji in tools) cell(icon(R.drawable.ic_emoji), px(40f), px(19f))
        if (StripTool.Clipboard in tools) cell(icon(R.drawable.ic_clipboard), px(40f), px(19f))
        if (StripTool.Settings in tools) cell(icon(R.drawable.ic_settings), px(40f), px(19f))
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(TextView(context).apply {
            text = context.getString(R.string.keyboard_menu_open)
            useInter(550); gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(context.getColor(R.color.ink)); setPadding(px(8f), 0, px(8f), 0)
        }, LinearLayout.LayoutParams(-2, -1))
        if (!typing.hexKeyLeft) hox()
        board.addView(row, LinearLayout.LayoutParams(-1, height))
    }

    private fun row(columns: Float, height: RowSize, above: Int, under: Int): KeyRowLayout {
        val pitch = px(height.pitch); val key = px(height.key)
        val top = (pitch - key) / 2
        return KeyRowLayout(context, columns, side, gap, top + above, pitch - key - top + under).also {
            board.addView(it, LinearLayout.LayoutParams(-1, pitch + above + under))
        }
    }

    private fun addLetters() {
        val lines = page.lines
        val columns = KeyboardMetrics.columns(lines).toFloat()
        val edge = KeyboardMetrics.sideWidth(page, lines)
        val numbered = KeyRows.withNumberRow(size, landscape)
        val reach = if (landscape) 0 else px(KeyboardMetrics.ROW1_REACH)
        page.digits?.let { digits ->
            val row = row(columns, numbered.digits, reach, 0)
            digits.forEachIndexed { i, c -> row.add(caps.cap(c.toString(), "") {}, i * columns / digits.length, columns / digits.length) }
        }
        for ((index, line) in lines.withIndex()) {
            val row = row(columns, if (page.digits != null) numbered.letters else size,
                if (index == 0 && page.digits == null) reach else 0, 0)
            // Rows 1 and 2 centre their letters; row 3's share what shift and delete leave.
            var at = if (index < 2) (columns - line.length) / 2f else edge
            val width = if (index < 2) 1f else (columns - 2 * edge) / line.length
            if (index == 2) row.add(caps.icon(if (page.shifted) R.drawable.ic_shift_on else R.drawable.ic_shift, "", caps.modifier, {}), 0f, edge)
            for ((position, c) in line.withIndex()) {
                val key = caps.cap(if (page.shifted) LetterCase.upper(c, page.letterLayout).toString() else c.toString(), "") {}
                val symbol = if (typing.letterSymbols) LetterFeedback.letterSymbol(c, topRow = index == 0, currency = page.currency) else null
                key.hint((page.hint(index, position) ?: symbol)?.toString())
                row.add(key, at, width); at += width
            }
            if (index == 2) row.add(caps.icon(R.drawable.ic_delete, "", caps.modifier, {}), columns - edge, edge)
        }
    }

    private fun addBottom() {
        val row = row(10f, size, 0, px(if (landscape) KeyboardMetrics.BOTTOM_LANDSCAPE else KeyboardMetrics.BOTTOM))
        var at = 0f
        fun add(key: KeyCap, width: Float) { row.add(key, at, width); at += width }
        add(caps.cap(context.getString(if (page.arabic) R.string.keyboard_numbers_label_arabic else R.string.keyboard_numbers_label),
            "", caps.modifier, 17f) {}, KeyboardMetrics.MODE)
        add(caps.cap(page.commaText, "", caps.modifier) {}, KeyboardMetrics.COMMA)
        add(caps.icon(R.drawable.ic_emoji, "", caps.key, {}), KeyboardMetrics.EMOJI)
        add(caps.cap(spoken.label, "", caps.key, 14f) {}.apply { label?.setTextColor(caps.paints.quiet) }, KeyboardMetrics.SPACE)
        add(caps.cap(page.periodText, "", caps.modifier) {}, KeyboardMetrics.PERIOD)
        add(caps.icon(R.drawable.ic_enter, "", caps.modifier, {}), KeyboardMetrics.ENTER)
    }
}
