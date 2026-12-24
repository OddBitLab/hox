package com.oddbitlab.hox.keyboard

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.oddbitlab.hox.R
import com.oddbitlab.hox.useInter
import kotlin.math.roundToInt

/** The keyboard's clipboard panel: the strip keeps the page title and Back, and the copied items use the whole panel
 * as a two-column grid, pinned first. The on/off setting lives in Settings only. Tap pastes as before; a hold opens a
 * small sheet inside the IME with Pin/Unpin, Copy and Delete. Image thumbnails are clipped by RoundedThumbnailView
 * itself, so their corners cannot escape the card shape. */
internal class ClipboardPage(private val context: Context, private val body: LinearLayout,
                             private val paste: (CopiedText) -> Unit, private val redraw: () -> Unit,
                             private val historyOn: () -> Boolean, private val setHistory: (Boolean) -> Unit,
                             private val panelHeight: () -> Int = { 0 },
                             private val haptics: () -> Boolean = { false },
                             private val hapticsOwn: () -> Boolean = { false },
                             private val screenshotMissing: () -> Boolean = { false },
                             private val screenshotAccess: () -> ScreenshotRules.Access = { ScreenshotRules.Access.Full },
                             private val grantScreenshots: () -> Unit = {},
                             private val clearAction: (Boolean, () -> Unit) -> Unit = { _, _ -> }) {
    /** Transient sheet/dialog state. [holding] is the held item's id; the filter state is memory-only. */
    var holding: String? = null
    var clearing = false
    private var pinRefused = false
    var filter = ClipboardFilter.All
        private set
    private var entrance = true
    private var list: ScrollView? = null
    private var listScroll = 0
    private var listContent: LinearLayout? = null
    private var contentAvailable = 0
    private val density = context.resources.displayMetrics.density
    private fun dp(n: Float) = (density * n).roundToInt()
    private fun s(id: Int) = context.getString(id)
    private fun color(id: Int) = context.getColor(id)
    private val accent get() = color(R.color.accent)

    /** A fresh opening resets transient actions and in-memory filters, then plays one subtle content fade. */
    fun open() {
        holding = null; clearing = false; pinRefused = false; filter = ClipboardFilter.All
        entrance = true; list = null; listScroll = 0; listContent = null
    }

    fun fill() {
        list?.let { listScroll = it.scrollY }
        body.removeAllViews()
        val height = fixedPanelHeight()
        body.layoutParams?.height = height
        val root = FrameLayout(context)
        body.addView(root, LinearLayout.LayoutParams(-1, -1))
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.keyboard))
        }
        root.addView(page, FrameLayout.LayoutParams(-1, -1))

        val on = historyOn()
        val items = if (on) ClipboardHistory.items(context) else emptyList()
        if (items.none { !it.pinned }) clearing = false
        val held = if (on) items.firstOrNull { it.id == holding } else null
        if (held == null) holding = null
        clearAction(on && items.any { !it.pinned }) {
            clearing = true; holding = null; redraw()
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, dp(8f))
        }
        list = scroll
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        listContent = content
        contentAvailable = (height - dp(8f)).coerceAtLeast(dp(104f))
        populate(content, items, on, contentAvailable)
        // Restoring before the replacement content is measured clamps the position back to zero. Post for an
        // already-laid-out panel, and use the first real layout for the usual just-rebuilt one.
        scroll.post { scroll.scrollTo(0, listScroll) }
        scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int,
                                        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
                view.removeOnLayoutChangeListener(this)
                (view as ScrollView).scrollTo(0, listScroll)
            }
        })

        if (clearing) clearDialog(root, items.count { !it.pinned })
        else if (pinRefused) pinLimitDialog(root)
        else held?.let { actionSheet(root, it) }

        if (entrance) {
            entrance = false
            if (ValueAnimator.areAnimatorsEnabled()) {
                page.alpha = 0f
                page.animate().alpha(1f).setDuration(150).setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    private fun fixedPanelHeight(): Int {
        val given = panelHeight()
        if (given > 0) return given
        if (body.height > 0) return body.height
        return dp(4 * KeyboardMetrics.ROW + KeyboardMetrics.BOTTOM + KeyboardMetrics.ROW1_REACH)
    }

    private fun populate(parent: LinearLayout, items: List<CopiedText>, on: Boolean, available: Int) {
        val hinted = on && screenshotMissing()
        if (hinted) screenshotHint(parent)
        // The empty page centres in what the card leaves, not below it and out of sight.
        val free = if (hinted) available - dp(2f) - dp(48f) - dp(8f) else available
        when {
            !on -> emptyState(parent, free, off = true)
            items.isEmpty() -> emptyState(parent, free, off = false)
            else -> {
                val shown = ClipboardPresentation.filter(items, filter)
                if (shown.isEmpty()) {
                    noMatches(parent, free)
                    return
                }
                cards(parent, shown.filter { it.pinned } + shown.filter { !it.pinned })
            }
        }
    }

    private fun screenshotHint(parent: LinearLayout) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(color(R.color.key), dp(14f).toFloat())
            foreground = ripple(null, dp(14f).toFloat())
            setPadding(dp(10f), 0, dp(4f), 0)
        }
        card.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_image)
            imageTintList = ColorStateList.valueOf(color(R.color.quiet))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        card.addView(text(s(if (screenshotAccess() == ScreenshotRules.Access.Partial) R.string.keyboard_clipboard_screenshot_partial else R.string.keyboard_clipboard_screenshot_permission), 12.5f, 550, R.color.ink).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8f), 0, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(textAction(s(R.string.keyboard_clipboard_grant), R.color.ink) {
            grantScreenshots()
        }, LinearLayout.LayoutParams(-2, dp(40f)))
        parent.addView(card, LinearLayout.LayoutParams(-1, dp(48f)).apply {
            leftMargin = dp(10f); rightMargin = dp(10f); topMargin = dp(2f); bottomMargin = dp(8f)
        })
    }

    /** Two cards a row, the same height within a row; an odd last card keeps half the width. */
    private fun cards(parent: LinearLayout, items: List<CopiedText>) {
        items.chunked(2).forEachIndexed { index, pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { column, item ->
                row.addView(tile(item), LinearLayout.LayoutParams(0, -1, 1f).apply { if (column == 1) marginStart = dp(8f) })
            }
            // As tall as the row, like the cards: a filler with its own height makes LinearLayout ignore the card's, and the
            // row gets no height. A Space, since a plain View would take all the height it is offered.
            if (pair.size == 1) row.addView(Space(context), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8f) })
            parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(10f); rightMargin = dp(10f); topMargin = if (index == 0) dp(2f) else dp(8f)
            })
        }
    }

    private fun tile(item: CopiedText): View {
        val card = FrameLayout(context).apply {
            tag = ClipboardTileTag(item.id)
            minimumHeight = dp(if (item.isImage) 88f else 72f)
            clipToOutline = true
            background = rounded(color(R.color.key), dp(14f).toFloat(), withAlpha(color(R.color.rule), 0.72f))
            foreground = ripple(null, dp(14f).toFloat())
            isFocusable = true
            val label = if (item.isImage) s(R.string.keyboard_clipboard_image) else ClipboardRules.preview(item.text)
            contentDescription = listOfNotNull(label,
                if (item.pinned) s(R.string.keyboard_clipboard_pinned) else null,
                ageText(item)?.let { it }).joinToString(", ")
            setOnClickListener { clearing = false; holding = null; paste(item) }
            setOnLongClickListener {
                clearing = false; holding = item.id
                tap(context, haptics(), Tap.Press, own = hapticsOwn())
                redraw(); true
            }
            ViewCompat.addAccessibilityAction(this, s(if (item.pinned) R.string.keyboard_clipboard_unpin else R.string.keyboard_clipboard_pin)) { _, _ ->
                pinRefused = !ClipboardHistory.pin(context, item.id, !item.pinned); redraw(); true
            }
            ViewCompat.addAccessibilityAction(this, s(R.string.keyboard_clipboard_delete)) { _, _ ->
                ClipboardHistory.delete(context, item.id); redraw(); true
            }
        }
        if (item.isImage) imageCard(card, item) else textCard(card, item)
        if (item.pinned) {
            card.addView(badge(R.drawable.ic_pin, color(R.color.ink), color(R.color.modifier)).apply {
                tag = ClipboardBadge.Pin
            }, FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.END or Gravity.TOP).apply {
                marginEnd = dp(8f); topMargin = dp(8f)
            })
        }
        return card
    }

    private fun textCard(card: FrameLayout, item: CopiedText) {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(if (item.pinned) 38f else 12f), dp(9f))
        }
        column.addView(text(ClipboardRules.preview(item.text), 14.5f, 450, R.color.ink).apply {
            maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, -2))
        column.addView(Space(context), LinearLayout.LayoutParams(0, 0, 1f))
        column.addView(meta(item), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7f) })
        card.addView(column, FrameLayout.LayoutParams(-1, -1))
    }

    private fun imageCard(card: FrameLayout, item: CopiedText) {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6f), dp(6f), dp(6f), dp(8f))
        }
        column.addView(thumbnail(item), LinearLayout.LayoutParams(-1, dp(64f)))
        column.addView(Space(context), LinearLayout.LayoutParams(0, 0, 1f))
        column.addView(meta(item), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f); marginStart = dp(6f) })
        card.addView(column, FrameLayout.LayoutParams(-1, -1))
    }

    private fun thumbnail(item: CopiedText): View {
        val image = item.image ?: return View(context)
        val box = FrameLayout(context).apply {
            background = rounded(color(R.color.sheet), dp(10f).toFloat())
        }
        box.addView(ImageView(context).apply {
            tag = ClipboardImagePlaceholder
            setImageResource(R.drawable.ic_image)
            imageTintList = ColorStateList.valueOf(color(R.color.quiet))
            alpha = 0.72f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
        val thumb = RoundedThumbnailView(context).apply {
            radius = dp(10f).toFloat()
            cropTop = true
            foreground = context.thumbnailEdge(dp(10f).toFloat())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        box.addView(thumb, FrameLayout.LayoutParams(-1, -1))
        if (image.previewable) {
            ClipboardImages.file(context, image)?.let { file ->
                ClipboardImages.thumbnail(context, ThumbnailSource(image.file, file = file), thumb, dp(192f), dp(144f))
            }
        }
        return box
    }

    private fun meta(item: CopiedText): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        row.addView(ImageView(context).apply {
            setImageResource(if (item.isImage) R.drawable.ic_image else R.drawable.ic_text)
            imageTintList = ColorStateList.valueOf(color(R.color.quiet))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(13f), dp(13f)))
        val age = ageText(item) ?: s(if (item.isImage) R.string.keyboard_clipboard_type_image else R.string.keyboard_clipboard_type_text)
        row.addView(text(age, 11f, 550, R.color.quiet).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(5f), 0, 0, 0)
        }, LinearLayout.LayoutParams(-2, -2))
        return row
    }

    private fun ageText(item: CopiedText): String? {
        val age = ClipboardPresentation.age(item.copiedAt, System.currentTimeMillis()) ?: return null
        return when (age) {
            ClipboardAge.Now -> s(R.string.keyboard_clipboard_time_now)
            is ClipboardAge.Minutes -> context.resources.getQuantityString(R.plurals.keyboard_clipboard_minutes, age.count, age.count)
            is ClipboardAge.Hours -> context.resources.getQuantityString(R.plurals.keyboard_clipboard_hours, age.count, age.count)
            ClipboardAge.Yesterday -> s(R.string.keyboard_clipboard_time_yesterday)
            is ClipboardAge.Days -> context.resources.getQuantityString(R.plurals.keyboard_clipboard_days, age.count, age.count)
        }
    }

    private fun noMatches(parent: LinearLayout, available: Int) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = available
            setPadding(dp(32f), 0, dp(32f), dp(8f))
        }
        box.addView(text(s(R.string.keyboard_clipboard_no_matches), 15f, 600, R.color.ink).apply {
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        box.addView(text(s(R.string.keyboard_clipboard_no_matches_detail), 12.5f, 450, R.color.quiet).apply {
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4f), 0, 0)
        })
        parent.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    private fun emptyState(parent: LinearLayout, available: Int, off: Boolean) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = available
            setPadding(dp(32f), 0, dp(32f), dp(8f))
        }
        val well = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color(R.color.key))
                setStroke(dp(1f), withAlpha(color(R.color.rule), 0.7f))
            }
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_clipboard)
                imageTintList = ColorStateList.valueOf(color(R.color.quiet))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(dp(21f), dp(21f), Gravity.CENTER))
        }
        box.addView(well, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        box.addView(text(s(if (off) R.string.keyboard_clipboard_off_title else R.string.keyboard_clipboard_empty_title),
            15f, 600, R.color.ink).apply {
            gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(9f), 0, 0)
        }, LinearLayout.LayoutParams(-2, -2))
        if (off) {
            box.addView(text(s(R.string.keyboard_clipboard_off), 12.5f, 450, R.color.quiet).apply {
                gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4f), 0, 0)
            }, LinearLayout.LayoutParams(-2, -2))
            box.addView(accentButton(s(R.string.keyboard_clipboard_turn_on)) {
                clearing = false; holding = null; setHistory(true); redraw()
            }, LinearLayout.LayoutParams(-2, dp(38f)).apply { topMargin = dp(10f) })
        } else {
            box.addView(text(s(R.string.keyboard_clipboard_empty_detail), 12.5f, 450, R.color.quiet).apply {
                gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4f), 0, 0)
            }, LinearLayout.LayoutParams(-2, -2))
        }
        parent.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    private fun clearDialog(root: FrameLayout, unpinned: Int) {
        val overlay = modal(root) { clearing = false; redraw() }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(color(R.color.key), dp(16f).toFloat())
            setPadding(dp(16f), dp(14f), dp(16f), dp(6f))
        }
        card.addView(text(s(R.string.keyboard_clipboard_clear_title), 17f, 650, R.color.ink))
        card.addView(text(context.resources.getQuantityString(R.plurals.keyboard_clipboard_clear_confirm, unpinned, unpinned),
            13.5f, 450, R.color.quiet).apply {
            setPadding(0, dp(7f), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        buttons.addView(textAction(s(R.string.keyboard_clipboard_cancel), R.color.ink) {
            clearing = false; redraw()
        }, LinearLayout.LayoutParams(-2, dp(42f)))
        buttons.addView(textAction(s(R.string.keyboard_clipboard_clear), R.color.ink) {
            ClipboardHistory.clearUnpinned(context); clearing = false; redraw()
        }, LinearLayout.LayoutParams(-2, dp(42f)))
        card.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        overlay.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            leftMargin = dp(28f); rightMargin = dp(28f)
        })
    }

    /** The strip's notes are hidden while this page is open, so the refused pin is said here. */
    private fun pinLimitDialog(root: FrameLayout) {
        val overlay = modal(root) { pinRefused = false; redraw() }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(color(R.color.key), dp(16f).toFloat())
            setPadding(dp(16f), dp(14f), dp(16f), dp(6f))
        }
        card.addView(text(s(R.string.keyboard_clipboard_pin_limit), 15f, 600, R.color.ink).apply {
            maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        })
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        buttons.addView(textAction(s(R.string.keyboard_note_dismiss), R.color.ink) {
            pinRefused = false; redraw()
        }, LinearLayout.LayoutParams(-2, dp(42f)))
        card.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        overlay.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            leftMargin = dp(28f); rightMargin = dp(28f)
        })
    }

    private fun actionSheet(root: FrameLayout, item: CopiedText) {
        val overlay = modal(root) { holding = null; redraw() }
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedTop(color(R.color.key), dp(18f).toFloat())
            setPadding(dp(12f), dp(6f), dp(12f), dp(10f))
        }
        sheet.addView(View(context).apply {
            background = rounded(withAlpha(color(R.color.quiet), 0.35f), dp(2f).toFloat())
        }, LinearLayout.LayoutParams(dp(34f), dp(4f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8f) })
        val preview = if (item.isImage) s(R.string.keyboard_clipboard_image)
            else ClipboardRules.preview(item.text).replace('\n', ' ')
        sheet.addView(text(preview, 13f, 550, R.color.quiet).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val pinLabel = s(if (item.pinned) R.string.keyboard_clipboard_unpin else R.string.keyboard_clipboard_pin)
        actions.addView(sheetAction(R.drawable.ic_pin, pinLabel) {
            pinRefused = !ClipboardHistory.pin(context, item.id, !item.pinned); holding = null; redraw()
        }, LinearLayout.LayoutParams(0, dp(64f), 1f))
        actions.addView(sheetAction(R.drawable.ic_copy, s(R.string.keyboard_clipboard_copy)) {
            ClipboardSystemCopy.copy(context, item)
            holding = null; redraw()
        }, LinearLayout.LayoutParams(0, dp(64f), 1f))
        actions.addView(sheetAction(R.drawable.ic_trash, s(R.string.keyboard_clipboard_delete)) {
            ClipboardHistory.delete(context, item.id); holding = null; redraw()
        }, LinearLayout.LayoutParams(0, dp(64f), 1f))
        sheet.addView(actions, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun modal(root: FrameLayout, dismiss: () -> Unit): FrameLayout {
        val overlay = FrameLayout(context)
        overlay.addView(View(context).apply {
            setBackgroundColor(withAlpha(Color.BLACK, 0.32f))
            isClickable = true
            contentDescription = s(R.string.keyboard_clipboard_cancel)
            setOnClickListener { dismiss() }
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        return overlay
    }

    private fun sheetAction(icon: Int, label: String, act: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isFocusable = true; isClickable = true
        contentDescription = label
        background = ripple(null, dp(12f).toFloat())
        addView(ImageView(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(color(R.color.ink))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        // Icon and word share one centre line in each third of the sheet.
        addView(text(label, 12f, 600, R.color.ink).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(0, dp(6f), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, -2))
        setOnClickListener { act() }
    }

    private fun badge(icon: Int, tint: Int, fill: Int) = ImageView(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
        }
        setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun textAction(label: String, colorId: Int, act: () -> Unit) = text(label, 13.5f, 650, colorId).apply {
        gravity = Gravity.CENTER
        minWidth = dp(52f)
        isFocusable = true; isClickable = true
        contentDescription = label
        background = ripple(null, dp(12f).toFloat())
        setPadding(dp(10f), 0, dp(10f), 0)
        setOnClickListener { act() }
    }

    // The keyboard's own grey, as its keys: the clipboard page no longer carries the app's accent colour.
    private fun accentButton(label: String, act: () -> Unit) = text(label, 13.5f, 650, R.color.ink).apply {
        gravity = Gravity.CENTER
        minWidth = dp(104f)
        isFocusable = true; isClickable = true
        contentDescription = label
        background = ripple(rounded(color(R.color.modifier), dp(19f).toFloat()), dp(19f).toFloat())
        setPadding(dp(18f), 0, dp(18f), 0)
        setOnClickListener { act() }
    }

    private fun rounded(fill: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = radius; setColor(fill)
        if (stroke != null) setStroke(dp(1f), stroke)
    }

    private fun roundedTop(fill: Int, radius: Float) = GradientDrawable().apply {
        cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        setColor(fill)
    }

    private fun ripple(content: Drawable?, radius: Float, oval: Boolean = false): RippleDrawable {
        val mask = GradientDrawable().apply {
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(withAlpha(color(R.color.ink), 0.13f)), content, mask)
    }

    private fun text(value: String, size: Float, weight: Int, color: Int) = TextView(context).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); useInter(weight); includeFontPadding = false
        setTextColor(color(color))
    }
}

/** A thumbnail image view whose pixels are clipped to its own rounded geometry before drawing. This is deliberate:
 * clipToOutline depends on the background outline and did not clip ImageView pixels reliably in rendered output. */
internal class RoundedThumbnailView(context: Context) : ImageView(context) {
    var radius = 0f
        set(value) { field = value; update(); invalidate() }
    /** Screenshots are tall and often blank in their middle: crop from the top so the recognisable part shows. */
    var cropTop = false
        set(value) {
            field = value
            scaleType = if (value) ScaleType.MATRIX else ScaleType.CENTER_CROP
            invalidate()
        }
    private val path = Path()
    private val rect = RectF()
    private val cropMatrix = android.graphics.Matrix()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        update()
    }

    private fun update() {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val d = drawable
        if (cropTop && d != null && width > 0 && height > 0 && d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
            val scale = maxOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
            cropMatrix.reset()
            cropMatrix.setScale(scale, scale)
            imageMatrix = cropMatrix
        }
        super.onDraw(canvas)
    }

    override fun draw(canvas: Canvas) {
        if (radius <= 0f) { super.draw(canvas); return }
        val save = canvas.save()
        canvas.clipPath(path)
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}

/** The same hairline the strip's image chips draw: a white picture must not melt into a light card. */
internal fun Context.thumbnailEdge(radius: Float) = android.graphics.drawable.GradientDrawable().apply {
    setColor(android.graphics.Color.TRANSPARENT); cornerRadius = radius
    val ink = getColor(com.oddbitlab.hox.R.color.quiet)
    setStroke(maxOf(1, (resources.displayMetrics.density).roundToInt()), (ink and 0xFFFFFF) or (0x66 shl 24))
}

internal enum class ClipboardBadge { Pin }
internal object ClipboardImagePlaceholder
internal data class ClipboardTileTag(val id: String)
