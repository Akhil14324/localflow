package com.localflow.kb

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.localflow.R

/**
 * Whole keyboard. Top bar (Gboard style): chevron toggles between the suggestion strip and a row of tool pills;
 * a pill opens its own panel (clipboard, text editing, themes, voice) whose header replaces the bar.
 */
class KeyboardRoot(ctx: Context, private val host: KeyboardHost) : FrameLayout(ctx) {
    enum class Mode { TYPE, VOICE, EDIT, CLIPBOARD, THEMES }

    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    val overlay = PopupOverlay(ctx)
    val typing = TypingView(ctx, host)
    private val voicePad = VoicePadView(ctx, host) { setMode(Mode.TYPE) }
    private val editPanel = TextEditPanelView(ctx, host)
    private val clipPanel = ClipboardPanelView(ctx, host) { setMode(Mode.TYPE) }
    private val themePanel = ThemePanelView(ctx, host)
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val content = FrameLayout(ctx)

    private val chevron = ImageView(ctx)
    private val stripFrame = FrameLayout(ctx)
    private val slotRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val slots = Array(3) { TextView(ctx) }
    private var slotItems = arrayOfNulls<Sug>(3)
    private val statusLabel = TextView(ctx)
    private val chipView = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = GONE; tag = "clipChip"; isClickable = true }
    private val chipThumb = ImageView(ctx)
    private val chipText = TextView(ctx)
    private val chipClose = ImageView(ctx).apply { tag = "clipChipClose"; isClickable = true }
    private var chip: ClipChip? = null
    private var lastStrip = Strip(emptyList(), -1)
    private var voiceBusy = false
    private val micBtn = ImageView(ctx)
    private val pillsScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
    private val pillsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val titleRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val backBtn = ImageView(ctx)
    private val titleText = TextView(ctx)
    private val actionBtn = ImageView(ctx)

    private var cfg = KbConfig()
    private var toolsOpen = false
    private var navInset = 0
    var mode = Mode.TYPE
        private set

    init {
        typing.overlay = overlay
        fun icon(v: ImageView, res: Int) { v.setImageResource(res); v.setPadding(dp(11), dp(11), dp(11), dp(11)); v.isClickable = true }
        icon(chevron, R.drawable.ic_chevron_right); icon(micBtn, R.drawable.ic_mic); icon(backBtn, R.drawable.ic_back); icon(actionBtn, R.drawable.ic_delete)
        chevron.setOnClickListener { toolsOpen = !toolsOpen; updateBar() }
        micBtn.setOnClickListener { setMode(Mode.VOICE) }
        backBtn.setOnClickListener { setMode(Mode.TYPE) }
        actionBtn.setOnClickListener { if (mode == Mode.CLIPBOARD) host.onClearClips() }

        slots.forEach { s ->
            s.gravity = Gravity.CENTER; s.maxLines = 1; s.textSize = 16f; s.setPadding(dp(4), 0, dp(4), 0)
            s.ellipsize = android.text.TextUtils.TruncateAt.END; s.isClickable = true
            s.setOnClickListener { slotItems[slots.indexOf(s)]?.let { host.onSuggestion(it) } }
            slotRow.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        stripFrame.addView(slotRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        statusLabel.gravity = Gravity.CENTER; statusLabel.textSize = 14f; statusLabel.visibility = GONE
        statusLabel.setOnClickListener { host.onStatusClick() }
        stripFrame.addView(statusLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pillsScroll.addView(pillsRow)
        chipThumb.scaleType = ImageView.ScaleType.CENTER_CROP
        chipThumb.clipToOutline = true
        chipThumb.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 6 * d) }
        }
        chipText.maxLines = 1; chipText.ellipsize = android.text.TextUtils.TruncateAt.END; chipText.textSize = 15f
        chipClose.setImageResource(R.drawable.ic_close); chipClose.setPadding(dp(8), dp(8), dp(8), dp(8))
        chipView.addView(chipThumb, LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(8), 0, dp(8), 0) })
        chipView.addView(chipText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        chipView.addView(chipClose, LinearLayout.LayoutParams(dp(36), dp(36)))
        chipView.setOnClickListener { chip?.let { host.onClipChip(it) } }
        chipClose.setOnClickListener { host.onClipChipDismissed() }
        stripFrame.addView(chipView, LayoutParams(LayoutParams.MATCH_PARENT, dp(36), Gravity.CENTER_VERTICAL).apply { setMargins(dp(4), 0, dp(4), 0) })

        titleText.textSize = 17f; titleText.gravity = Gravity.CENTER_VERTICAL
        titleRow.addView(backBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        titleRow.addView(titleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        titleRow.addView(actionBtn, LinearLayout.LayoutParams(dp(46), dp(46)))

        bar.addView(chevron, LinearLayout.LayoutParams(dp(44), dp(46)))
        bar.addView(stripFrame, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(pillsScroll, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(micBtn, LinearLayout.LayoutParams(dp(44), dp(46)))
        bar.addView(titleRow, LinearLayout.LayoutParams(0, dp(46), 1f))

        content.addView(typing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        for (p in listOf<View>(voicePad, editPanel, clipPanel, themePanel)) content.addView(p, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))
        column.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyConfig(cfg)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val nav = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom else 0
        if (nav != navInset) { navInset = nav; typing.setInsetBottom(nav) }
        return super.onApplyWindowInsets(insets)
    }

    /** Height is decided by the bar and keys only. The popup overlay is then sized to match, so it can never stretch the keyboard to full screen. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        column.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = column.measuredHeight
        setMeasuredDimension(w, h)
        overlay.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        column.layout(0, 0, r - l, column.measuredHeight)
        overlay.layout(0, 0, r - l, b - t)
    }

    private fun pill(label: String, iconRes: Int, onClick: () -> Unit): View {
        val t = cfg.theme
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true; setPadding(dp(12), 0, dp(14), 0) }
        row.background = styledBg(t.key, t.keyPressed, 20 * d)
        row.addView(ImageView(context).apply { setImageResource(iconRes); setColorFilter(t.keyText) }, LinearLayout.LayoutParams(dp(18), dp(18)))
        row.addView(TextView(context).apply { text = label; setTextColor(t.keyText); textSize = 13.5f; typeface = typefaceFor(cfg.font); setPadding(dp(7), 0, 0, 0) })
        row.setOnClickListener { onClick() }
        return row
    }

    private fun buildPills() {
        pillsRow.removeAllViews()
        val items = ArrayList<View>()
        items += pill("Clipboard", R.drawable.ic_clipboard) { setMode(Mode.CLIPBOARD) }
        if (cfg.toolbarEdit) items += pill("Text editing", R.drawable.ic_cursor) { setMode(Mode.EDIT) }
        items += pill("Themes", R.drawable.ic_palette) { setMode(Mode.THEMES) }
        if (cfg.toolbarVoice) items += pill("Voice", R.drawable.ic_mic) { setMode(Mode.VOICE) }
        items += pill("One-handed", R.drawable.ic_onehand) { host.onCycleOneHanded() }
        if (cfg.toolbarSettings) items += pill("Settings", R.drawable.ic_settings) { host.onOpenSettings() }
        items.forEach { pillsRow.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { setMargins(dp(3), 0, dp(3), 0) }) }
    }

    fun applyConfig(c: KbConfig) {
        cfg = c
        val t = c.theme
        val tf = typefaceFor(c.font)
        setBackgroundColor(t.background); bar.setBackgroundColor(t.background)
        slots.forEach { it.setTextColor(t.suggestionText); it.typeface = tf; it.textSize = 16f * c.fontPct / 100f }
        statusLabel.typeface = tf; titleText.typeface = tf; titleText.setTextColor(t.keyText)
        listOf(chevron, micBtn, backBtn, actionBtn).forEach { it.setColorFilter(t.specialText) }
        chipView.background = styledBg(t.key, t.keyPressed, 18 * d); chipText.setTextColor(t.keyText); chipText.typeface = tf; chipClose.setColorFilter(t.hint)
        buildPills()
        typing.applyConfig(c); voicePad.applyConfig(c); editPanel.applyConfig(c); clipPanel.applyConfig(c); themePanel.applyConfig(c)
        overlay.applyTheme(t, c.cornerDp, tf)
        setMode(mode)
    }

    fun setMode(m: Mode) {
        mode = m
        if (m != Mode.TYPE) toolsOpen = false
        typing.visibility = if (m == Mode.TYPE) VISIBLE else INVISIBLE      // stays measured so the keyboard height never jumps
        voicePad.visibility = if (m == Mode.VOICE) VISIBLE else GONE
        editPanel.visibility = if (m == Mode.EDIT) VISIBLE else GONE
        clipPanel.visibility = if (m == Mode.CLIPBOARD) VISIBLE else GONE
        themePanel.visibility = if (m == Mode.THEMES) VISIBLE else GONE
        if (m != Mode.TYPE) { overlay.hidePreview(); overlay.hideAlts() }
        updateBar()
    }

    private fun updateBar() {
        val typeMode = mode == Mode.TYPE
        chevron.visibility = if (typeMode) VISIBLE else GONE
        chevron.setImageResource(if (toolsOpen) R.drawable.ic_chevron_left else R.drawable.ic_chevron_right)
        stripFrame.visibility = if (typeMode && !toolsOpen) VISIBLE else GONE
        micBtn.visibility = if (typeMode && !toolsOpen && cfg.toolbarVoice) VISIBLE else GONE
        pillsScroll.visibility = if (typeMode && toolsOpen) VISIBLE else GONE
        titleRow.visibility = if (typeMode) GONE else VISIBLE
        actionBtn.visibility = if (mode == Mode.CLIPBOARD) VISIBLE else INVISIBLE
        titleText.text = when (mode) { Mode.VOICE -> "Voice typing"; Mode.EDIT -> "Text editing"; Mode.CLIPBOARD -> "Clipboard"; Mode.THEMES -> "Themes"; else -> "" }
    }

    fun setSuggestions(strip: Strip) {
        lastStrip = strip
        updateStrip()
        val items = strip.items
        val start = if (items.size == 1) 1 else 0
        slotItems = arrayOfNulls(3)
        for (i in items.indices) slotItems[start + i] = items[i]
        val tf = typefaceFor(cfg.font)
        for (i in slots.indices) {
            val it = slotItems[i]
            slots[i].text = it?.display ?: ""
            val primary = it != null && strip.primary >= 0 && i == start + strip.primary
            slots[i].setTypeface(tf, if (primary) Typeface.BOLD else Typeface.NORMAL)
            slots[i].setTextColor(if (it?.kind == Sug.Kind.LITERAL && !primary) cfg.theme.hint else cfg.theme.suggestionText)
        }
    }

    /** Opens/closes the pill row in the top bar. */
    fun showTools(open: Boolean) { toolsOpen = open && mode == Mode.TYPE; updateBar() }

    /** Shows freshly copied text / a screenshot in place of the word suggestions (until the user starts typing a word). */
    fun setClipChip(c: ClipChip?) {
        chip = c
        when (c) {
            is ClipChip.Text -> { chipText.text = c.preview; chipThumb.setImageResource(R.drawable.ic_clipboard); chipThumb.setColorFilter(cfg.theme.keyText); chipThumb.setPadding(dp(4), dp(4), dp(4), dp(4)) }
            is ClipChip.Image -> {
                chipText.text = c.label; chipThumb.setPadding(0, 0, 0, 0)
                val t = c.thumb
                if (t != null) { chipThumb.clearColorFilter(); chipThumb.setImageBitmap(t) } else { chipThumb.setImageResource(R.drawable.ic_image); chipThumb.setColorFilter(cfg.theme.keyText); chipThumb.setPadding(dp(4), dp(4), dp(4), dp(4)) }
            }
            null -> {}
        }
        updateStrip()
    }

    /** Chip when something fresh was copied and no word is being typed, otherwise the suggestion slots (or the voice status). */
    private fun updateStrip() {
        val showChip = chip != null && !voiceBusy && lastStrip.items.none { it.kind != Sug.Kind.NEXT }
        chipView.visibility = if (showChip) VISIBLE else GONE
        slotRow.visibility = if (voiceBusy || showChip) INVISIBLE else VISIBLE
    }

    fun setAutoShift(on: Boolean) = typing.setAutoShift(on)
    fun setClips(list: List<String>) = clipPanel.setClips(list)
    fun setSelecting(on: Boolean) = editPanel.setSelecting(on)
    fun setLevel(l: Float) = voicePad.setLevel(l)

    fun setVoiceState(s: KbState, msg: String?) {
        voicePad.setState(s, msg)
        val show = s == KbState.RECORDING || s == KbState.TRANSCRIBING || s == KbState.ERROR
        statusLabel.visibility = if (show) VISIBLE else GONE
        voiceBusy = show
        updateStrip()
        if (show) {
            statusLabel.text = msg ?: if (s == KbState.RECORDING) "Listening..." else "Transcribing..."
            statusLabel.setTextColor(when (s) { KbState.RECORDING -> 0xFFEF4444.toInt(); KbState.ERROR -> 0xFFFCA5A5.toInt(); else -> 0xFFF59E0B.toInt() })
        }
    }
}
