package com.oddbitlab.hox.keyboard

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.oddbitlab.hox.R
import com.oddbitlab.hox.label
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpokenText
import com.oddbitlab.hox.speech.Style
import com.oddbitlab.hox.useInter
import kotlin.math.roundToInt


/** A ScrollView whose direct child can be forced to the viewport height. ScrollView normally measures children with an
 * unspecified height, so even an exact LayoutParams height expands with content; Clipboard instead owns scrolling itself
 * and needs a fixed surface so its dialogs and sheets stay inside the visible IME panel. */
internal open class FixedChildScrollView(context: Context) : ScrollView(context) {
    var fixedChildHeight = false
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (!fixedChildHeight || childCount == 0) return
        val child = getChildAt(0)
        val width = (measuredWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        val height = (measuredHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        child.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
    }
}

/** Stays inside the IME window; opening a choice never changes the active editor. */
internal class SpeechMenu(context: Context, private val ime: HexKeyboard,
                          private val title: (String) -> Unit, private val close: () -> Unit,
                          private val menuAction: (Boolean, () -> Unit) -> Unit = { _, _ -> }) : FixedChildScrollView(context) {
    private enum class Page(val title: Int) {
        Home(R.string.keyboard_menu), Style(R.string.keyboard_menu_style), Language(R.string.keyboard_menu_language),
        Feedback(R.string.keyboard_menu_feedback),
        Accents(R.string.keyboard_menu_accents), Clipboard(R.string.keyboard_menu_clipboard),
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var page = Page.Home
    /** Labs › Keyboard › Clipboard history's page; [direct]: opened from the strip's tool, so going back leaves the menu. */
    private val clipboard = ClipboardPage(context, body, paste = { close(); ime.pasteCopied(it) }, redraw = { show(Page.Clipboard) },
        historyOn = { ime.feedback.clipboardHistory }, setHistory = { ime.setClipboardHistory(it) },
        panelHeight = { layoutParams?.height ?: height }, haptics = { ime.feedback.haptics },
        hapticsOwn = { ime.feedback.hapticsOwn },
        screenshotMissing = { ime.feedback.offerScreenshot && Screenshots.access(context) != ScreenshotRules.Access.Full },
        screenshotAccess = { Screenshots.access(context) },
        grantScreenshots = { close(); ime.openClipboardSettings() },
        clearAction = { show, action -> menuAction(show, action) })
    private var direct = false
    private val prefs get() = ime.preferences
    init { addView(body); isFillViewport = true }
    // Only Clipboard fills a fixed IME-height child. The menu's other short pages keep the usual scrolling measurement.
    private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    private fun s(id: Int) = context.getString(id)
    private fun more(value: String) = context.getString(R.string.keyboard_menu_more_value, value)
    private fun onOff(on: Boolean) = s(if (on) R.string.keyboard_on else R.string.keyboard_off)
    private val chosen get() = s(R.string.keyboard_menu_chosen)
    fun home() = show(Page.Home)
    fun language() = show(Page.Language)
    fun accents(values: List<String>, pick: (String) -> Unit) {
        page = Page.Accents; title(s(page.title)); body.removeAllViews(); scrollTo(0, 0)
        values.forEach { v -> row(v, "") { pick(v) } }
    }
    /** Automatic with the language it dictates in now, in that language's own name ("Automatic · English"): it
     * follows the keyboard layout or the phone, never the speech, so the menu says which one it is. With Labs › Automatic
     * listens for the language choosing among several, it names none ("Automatic"), and its entry in the list names
     * them all ([choices]: "Automatic · English, Español"). */
    private fun automatic(choices: Boolean = false): String {
        val among = prefs.automaticCandidates
        if (among.size <= 1) return s(R.string.keyboard_menu_automatic) + " (" + among.first().label + ")"
        return s(R.string.keyboard_menu_automatic) + if (choices) " (" + among.joinToString(s(R.string.language_list_separator)) { it.label } + ")" else ""
    }
    /** More characters came from a key, so going back leaves the menu. */
    fun back() { if (page == Page.Home || page == Page.Accents || page == Page.Clipboard && direct) close() else home() }
    val onClipboard get() = page == Page.Clipboard
    fun clipboardPage(direct: Boolean) {
        this.direct = direct; clipboard.open(); show(Page.Clipboard)
    }

    /** Clipboard history changed while the page was already open: redraw it in place. ClipboardPage.fill keeps
     * the scroll offset, and a held item's sheet stays up whenever that item still exists. */
    fun clipboardHistoryChanged() {
        if (visibility == VISIBLE && page == Page.Clipboard) clipboard.fill()
    }

    private fun show(next: Page) {
        // The Clipboard page redraws in place after a hold, Pin or Clear: it keeps its scroll.
        val again = next == Page.Clipboard && page == Page.Clipboard
        fixedChildHeight = next == Page.Clipboard
        page = next; title(s(next.title)); body.removeAllViews()
        menuAction(false) {}
        if (next != Page.Clipboard) body.layoutParams?.height = -2
        if (!again) scrollTo(0, 0)
        when (next) {
            Page.Home -> {
                // Labs › Keyboard › Clipboard history; in password fields only when allowed in Clipboard settings.
                if (!ime.locked && ime.feedback.clipboardHistory && (!ime.engine.secure || ime.feedback.clipboardInPasswords))
                    row(s(R.string.keyboard_menu_clipboard), s(R.string.keyboard_menu_arrow)) { clipboardPage(direct = false) }
                row(s(R.string.keyboard_menu_style), more(s(prefs.style.label))) { show(Page.Style) }
                row(s(R.string.keyboard_menu_language), more(prefs.language?.label ?: automatic())) { show(Page.Language) }
                row(s(R.string.keyboard_menu_feedback), s(R.string.keyboard_menu_arrow)) { show(Page.Feedback) }
                // A language with nothing to clean says so rather than an On that would never run (SpokenText.cleans).
                if ((prefs.language?.let { listOf(it) } ?: prefs.automaticCandidates).any { SpokenText.cleans(it.code) })
                    row(s(R.string.keyboard_menu_clean), onOff(prefs.clean)) { prefs.clean = !prefs.clean; home() }
                else row(s(R.string.keyboard_menu_clean), s(R.string.keyboard_menu_clean_unavailable)) {}
                // Small voice bar › From the Hox menu: the keys collapse into a dictation bar in this field.
                if (ime.feedback.voiceBarFromMenu && !ime.engine.secure)
                    row(s(R.string.voice_only), "") { close(); ime.collapseKeys() }
                // The system's own switcher sits in the navigation bar; this reaches the next keyboard without it.
                row(s(R.string.keyboard_next), "") { close(); ime.nextIme() }
            }
            Page.Feedback -> {
                val f = ime.feedback
                row(s(R.string.keyboard_menu_popups), onOff(f.popups)) { f.popups = !f.popups; show(next) }
                val vibrationOn = vibrationActive(f.haptics, f.hapticsOwn, SystemFeedback.touchFeedbackEnabled(context))
                row(s(R.string.keyboard_menu_haptics), onOff(vibrationOn)) {
                    val turningOn = !vibrationOn
                    f.setVibration(turningOn)
                    if (turningOn) tap(context, true, Tap.Press, f.vibrationPercent, own = true)
                    show(next)
                }
            }
            Page.Style -> Style.entries.forEach { value -> row(s(value.label), if (prefs.style == value) chosen else "",
                selected = prefs.style == value) {
                prefs.style = value; home()
            } }
            // Labs › Keyboard › Recent languages first: the last languages picked here lead, after Automatic. Off, the
            // order is fixed and nothing is recorded.
            Page.Language -> {
                val recent = ime.feedback.recentLanguagesFirst
                // The active custom model writes only the languages its own metadata lists, so the menu offers
                // those — as Settings' Language page does for Mox — and a saved one it cannot write stays listed,
                // marked when the model is Mox (the string names Mox). Built-in models and imports that recorded no
                // languages offer every language, as before.
                val model = CustomModels.selected(context)
                val codes = when {
                    model == null -> emptyList()
                    model.languages.isNotEmpty() -> model.languages
                    Mox.isMox(model) -> Mox.languages(context)
                    else -> emptyList()
                }
                val writes = codes.mapNotNull { DictationLanguage.matching(it) }.toSet()
                val ordered = if (recent) DictationLanguage.recentFirst(prefs.recentLanguages) else DictationLanguage.entries
                val choices = if (writes.isEmpty()) listOf(null) + ordered
                    else listOf(null) + ordered.filter { it in writes } +
                        listOfNotNull(prefs.language?.takeIf { it !in writes })
                choices.forEach { value ->
                    val cannotWrite = value != null && writes.isNotEmpty() && value !in writes &&
                        model?.let { Mox.isMox(it) } == true
                    row(value?.label ?: automatic(choices = true),
                        if (cannotWrite) s(R.string.mox_cannot_write) else if (prefs.language == value) chosen else "",
                        selected = prefs.language == value) {
                        prefs.language = value
                        if (recent && value != null) prefs.recentLanguages = DictationLanguage.recorded(prefs.recentLanguages, value)
                        close()
                    }
                }
            }
            Page.Accents -> Unit
            Page.Clipboard -> clipboard.fill()
        }
    }

    private fun row(label: String, value: String, selected: Boolean = false, click: () -> Unit) {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(4))
            minimumHeight = dp(44); isFocusable = true
            // The current choice is announced as selected, not read out as a ✓ character; the visible ✓ stays.
            this.isSelected = selected
            contentDescription = if (value.isEmpty() || value == chosen) label else label + ", " + value.trimEnd(' ', '›')
            if (selected) {
                setAccessibilityDelegate(object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.isSelected = true
                    }
                })
            }
            setOnClickListener { click() }
        }
        fun text(s: String, weight: Int, color: Int) = TextView(context).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); useInter(weight); includeFontPadding = false
            setTextColor(context.getColor(color)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(text(label, 500, R.color.ink), LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(text(value, 450, R.color.quiet))
        body.addView(line)
    }
}
