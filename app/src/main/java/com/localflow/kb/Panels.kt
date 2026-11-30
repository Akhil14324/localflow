package com.localflow.kb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.localflow.R

enum class KbState { IDLE, RECORDING, TRANSCRIBING, ERROR, DISABLED }
enum class EditAction { SELECT_ALL, CUT, COPY, PASTE, UNDO, REDO, LEFT, RIGHT, UP, DOWN, HOME, END, DELETE_WORD }

interface KeyboardHost : TypingHost {
    fun onSuggestion(s: Sug)
    fun onEditAction(a: EditAction)
    fun onSelectMode(on: Boolean)
    fun onOpenSettings()
    fun onStatusClick()
    fun onPasteClip(text: String)
}

internal fun styledBg(normal: Int, pressed: Int, cornerPx: Float): StateListDrawable {
    fun gd(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = cornerPx }
    return StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_pressed), gd(pressed)); addState(intArrayOf(), gd(normal)) }
}

internal fun typefaceFor(font: String): Typeface = when (font) {
    "serif" -> Typeface.SERIF; "mono" -> Typeface.MONOSPACE; "bold" -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT
}

private class LevelBar(ctx: Context) : View(ctx) {
    var level = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var bg = 0xFF2C3550.toInt(); var fg = 0xFF4ADE80.toInt()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = bg; c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
        if (level > 0.01f) { p.color = fg; c.drawRoundRect(RectF(0f, 0f, width * level, height.toFloat()), r, r, p) }
    }
}

/** Big hold-to-talk panel (the original voice keyboard), with a way back to typing. */
@SuppressLint("ClickableViewAccessibility")
class VoicePadView(ctx: Context, private val host: KeyboardHost, private val onBack: () -> Unit) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val status = TextView(ctx)
    private val meter = LevelBar(ctx)
    private val mic = FrameLayout(ctx)
    private val micIcon = ImageView(ctx)
    private val micBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val row = LinearLayout(ctx)
    private var theme = Themes.all[0]
    private var state = KbState.IDLE

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        status.apply { textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(8), dp(2)); setOnClickListener { host.onStatusClick() } }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(meter, LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply { setMargins(dp(40), dp(2), dp(40), dp(4)) })
        micIcon.setImageResource(R.drawable.ic_mic)
        mic.background = micBg
        mic.addView(micIcon, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        mic.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { host.onMic(true); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { host.onMic(false); true }
                else -> true
            }
        }
        addView(mic, LayoutParams(dp(88), dp(88)).apply { topMargin = dp(2) })
        row.orientation = HORIZONTAL; row.gravity = Gravity.CENTER
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(8); setMargins(dp(8), dp(8), dp(8), dp(4)) })
    }

    fun applyConfig(c: KbConfig) {
        theme = c.theme
        setBackgroundColor(theme.background)
        val tf = typefaceFor(c.font)
        status.typeface = tf
        val corner = c.cornerDp * d
        row.removeAllViews()
        fun key(label: String, w: Float, act: () -> Unit, repeat: Boolean = false) = TextView(context).apply {
            text = label; gravity = Gravity.CENTER; textSize = 15f; typeface = tf; setTextColor(theme.keyText)
            background = styledBg(theme.key, theme.keyPressed, corner); isClickable = true
            if (repeat) {
                val h = Handler(Looper.getMainLooper())
                val r = object : Runnable { override fun run() { act(); h.postDelayed(this, 55) } }
                setOnTouchListener { _, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { isPressed = true; act(); h.postDelayed(r, 420) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { isPressed = false; h.removeCallbacks(r) }
                    }; true
                }
            } else setOnClickListener { act() }
        }
        val lp = { w: Float -> LayoutParams(0, LayoutParams.MATCH_PARENT, w).apply { setMargins(dp(c.keyGapDp / 2 + 1), 0, dp(c.keyGapDp / 2 + 1), 0) } }
        row.addView(key("ABC", 1.3f, onBack), lp(1.3f))
        row.addView(key("space", 3f, { host.onSpace() }), lp(3f))
        row.addView(key("⌫", 1f, { host.onBackspace() }, repeat = true), lp(1f))
        row.addView(key("↵", 1f, { host.onEnter() }), lp(1f))
        if (c.bottomGlobe) row.addView(key("⌨", 1f, { host.onGlobe(false) }), lp(1f))
        setState(state, null)
    }

    fun setLevel(l: Float) { meter.level = l }

    fun setState(s: KbState, message: String?) {
        state = s
        val (color, text) = when (s) {
            KbState.IDLE -> theme.accent to (message ?: "Hold the mic and speak")
            KbState.RECORDING -> 0xFFEF4444.toInt() to (message ?: "Listening...")
            KbState.TRANSCRIBING -> 0xFFF59E0B.toInt() to (message ?: "Transcribing...")
            KbState.ERROR -> 0xFF6B7280.toInt() to (message ?: "Error")
            KbState.DISABLED -> 0xFF6B7280.toInt() to (message ?: "Dictation disabled")
        }
        micBg.setColor(color)
        micIcon.setColorFilter(Color.WHITE)
        status.text = text
        status.setTextColor(if (s == KbState.ERROR) 0xFFFCA5A5.toInt() else theme.keyText)
        meter.bg = theme.key; meter.fg = 0xFF4ADE80.toInt()
        if (s != KbState.RECORDING) meter.level = 0f
        mic.alpha = if (s == KbState.DISABLED) 0.4f else 1f
    }
}

/** Select all / cut / copy / paste / undo, cursor keys and clipboard history. */
@SuppressLint("ClickableViewAccessibility")
class EditPanelView(ctx: Context, private val host: KeyboardHost, private val onBack: () -> Unit) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val h = Handler(Looper.getMainLooper())
    private var cfg = KbConfig()
    private var selecting = false
    private var clips: List<String> = emptyList()
    private val clipRow = LinearLayout(ctx)
    private val scroll = HorizontalScrollView(ctx)
    private var selectBtn: TextView? = null

    init { orientation = VERTICAL }

    fun applyConfig(c: KbConfig) { cfg = c; build() }

    fun setClips(list: List<String>) { clips = list; buildClips() }

    private fun btn(label: String, repeat: Boolean = false, act: () -> Unit): TextView {
        val t = cfg.theme
        return TextView(context).apply {
            text = label; gravity = Gravity.CENTER; textSize = 14f * cfg.fontPct / 100f; typeface = typefaceFor(cfg.font)
            setTextColor(t.keyText); background = styledBg(t.key, t.keyPressed, cfg.cornerDp * d); isClickable = true
            if (repeat) {
                val r = object : Runnable { override fun run() { act(); h.postDelayed(this, 60) } }
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { v.isPressed = true; act(); h.postDelayed(r, 400) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; h.removeCallbacks(r) }
                    }; true
                }
            } else setOnClickListener { act() }
        }
    }

    private fun build() {
        removeAllViews()
        setBackgroundColor(cfg.theme.background)
        val m = dp(maxOf(2, cfg.keyGapDp / 2 + 1))
        fun row(vararg views: TextView): LinearLayout = LinearLayout(context).apply {
            orientation = HORIZONTAL
            views.forEach { addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(m, m, m, m) }) }
        }
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
        addView(row(
            btn("Select all") { host.onEditAction(EditAction.SELECT_ALL) },
            btn("Cut") { host.onEditAction(EditAction.CUT) },
            btn("Copy") { host.onEditAction(EditAction.COPY) },
            btn("Paste") { host.onEditAction(EditAction.PASTE) },
        ), lp)
        addView(row(
            btn("Home") { host.onEditAction(EditAction.HOME) },
            btn("←", true) { host.onEditAction(EditAction.LEFT) },
            btn("↑", true) { host.onEditAction(EditAction.UP) },
            btn("↓", true) { host.onEditAction(EditAction.DOWN) },
            btn("→", true) { host.onEditAction(EditAction.RIGHT) },
            btn("End") { host.onEditAction(EditAction.END) },
        ), lp)
        val sel = btn("") { selecting = !selecting; host.onSelectMode(selecting); styleSelect() }
        selectBtn = sel
        addView(row(
            btn("Undo") { host.onEditAction(EditAction.UNDO) },
            btn("Redo") { host.onEditAction(EditAction.REDO) },
            btn("⌫ word", true) { host.onEditAction(EditAction.DELETE_WORD) },
            sel,
        ), lp)
        val bottom = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        (scroll.parent as? android.view.ViewGroup)?.removeView(scroll)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.removeAllViews(); clipRow.removeAllViews(); clipRow.orientation = HORIZONTAL
        scroll.addView(clipRow)
        bottom.addView(scroll, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        bottom.addView(btn("ABC") { onBack() }, LayoutParams(dp(72), LayoutParams.MATCH_PARENT).apply { setMargins(m, m, m, m) })
        addView(bottom, lp)
        styleSelect(); buildClips()
    }

    private fun styleSelect() {
        val t = cfg.theme
        selectBtn?.apply {
            text = if (selecting) "Select: ON" else "Select: off"
            background = styledBg(if (selecting) t.accent else t.key, t.keyPressed, cfg.cornerDp * d)
            setTextColor(if (selecting) contrastOn(t.accent) else t.keyText)
        }
    }

    private fun buildClips() {
        clipRow.removeAllViews()
        val t = cfg.theme
        if (clips.isEmpty()) {
            clipRow.addView(TextView(context).apply { text = "Copied text appears here"; setTextColor(t.hint); textSize = 13f; setPadding(dp(8), 0, 0, 0); gravity = Gravity.CENTER_VERTICAL },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        clips.forEach { s ->
            val chip = TextView(context).apply {
                text = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > 28) it.take(27) + "…" else it }
                setTextColor(t.keyText); textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0)
                background = styledBg(t.special, t.keyPressed, cfg.cornerDp * d); isClickable = true
                setOnClickListener { host.onPasteClip(s) }
            }
            clipRow.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
        }
    }

    fun setSelecting(on: Boolean) { selecting = on; styleSelect() }
}

/** Whole keyboard: toolbar (edit / suggestions / voice / settings) + switchable content (typing, voice pad, edit panel). */
class KeyboardRoot(ctx: Context, private val host: KeyboardHost) : FrameLayout(ctx) {
    enum class Mode { TYPE, VOICE, EDIT }

    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    val overlay = PopupOverlay(ctx)
    val typing = TypingView(ctx, host)
    private val voicePad = VoicePadView(ctx, host) { setMode(Mode.TYPE) }
    private val edit = EditPanelView(ctx, host) { setMode(Mode.TYPE) }
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val toolbar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val content = FrameLayout(ctx)
    private val editBtn = ImageView(ctx)
    private val voiceBtn = ImageView(ctx)
    private val settingsBtn = ImageView(ctx)
    private val strip = FrameLayout(ctx)
    private val slotRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val slots = Array(3) { TextView(ctx) }
    private var slotItems = arrayOfNulls<Sug>(3)
    private val statusLabel = TextView(ctx)
    private var cfg = KbConfig()
    var mode = Mode.TYPE
        private set

    init {
        typing.overlay = overlay
        listOf(editBtn to R.drawable.ic_edit, voiceBtn to R.drawable.ic_mic, settingsBtn to R.drawable.ic_settings).forEach { (v, res) ->
            v.setImageResource(res); v.setPadding(dp(10), dp(10), dp(10), dp(10)); v.isClickable = true
            toolbar.addView(v, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        // order: edit | strip | voice | settings
        toolbar.removeAllViews()
        toolbar.addView(editBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        toolbar.addView(strip, LinearLayout.LayoutParams(0, dp(44), 1f))
        toolbar.addView(voiceBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        toolbar.addView(settingsBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        editBtn.setOnClickListener { setMode(if (mode == Mode.EDIT) Mode.TYPE else Mode.EDIT) }
        voiceBtn.setOnClickListener { setMode(if (mode == Mode.VOICE) Mode.TYPE else Mode.VOICE) }
        settingsBtn.setOnClickListener { host.onOpenSettings() }

        slots.forEach { s ->
            s.gravity = Gravity.CENTER; s.maxLines = 1; s.textSize = 16f; s.setPadding(dp(6), 0, dp(6), 0)
            s.ellipsize = android.text.TextUtils.TruncateAt.END; s.isClickable = true
            s.setOnClickListener { slotItems[slots.indexOf(s)]?.let { host.onSuggestion(it) } }
            slotRow.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        strip.addView(slotRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        statusLabel.gravity = Gravity.CENTER; statusLabel.textSize = 14f; statusLabel.visibility = GONE
        statusLabel.setOnClickListener { host.onStatusClick() }
        strip.addView(statusLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        content.addView(typing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(voicePad, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        content.addView(edit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        column.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setMode(Mode.TYPE)
        applyConfig(cfg)
    }

    /** Height is decided by the keys/toolbar only. The popup overlay is then sized to match, so it can never stretch the keyboard to full screen. */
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

    fun applyConfig(c: KbConfig) {
        cfg = c
        val t = c.theme
        setBackgroundColor(t.background); toolbar.setBackgroundColor(t.background)
        val tf = typefaceFor(c.font)
        slots.forEach { it.setTextColor(t.suggestionText); it.typeface = tf; it.textSize = 16f * c.fontPct / 100f }
        statusLabel.typeface = tf
        listOf(editBtn, voiceBtn, settingsBtn).forEach { it.setColorFilter(t.specialText) }
        editBtn.visibility = if (c.toolbarEdit) VISIBLE else GONE
        voiceBtn.visibility = if (c.toolbarVoice) VISIBLE else GONE
        settingsBtn.visibility = if (c.toolbarSettings) VISIBLE else GONE
        typing.applyConfig(c); voicePad.applyConfig(c); edit.applyConfig(c)
        overlay.applyTheme(t, c.cornerDp, tf)
        setMode(mode)
    }

    fun setMode(m: Mode) {
        mode = m
        typing.visibility = if (m == Mode.TYPE) VISIBLE else INVISIBLE   // stays measured so the keyboard height never jumps
        voicePad.visibility = if (m == Mode.VOICE) VISIBLE else GONE
        edit.visibility = if (m == Mode.EDIT) VISIBLE else GONE
        val t = cfg.theme
        editBtn.setColorFilter(if (m == Mode.EDIT) t.accent else t.specialText)
        voiceBtn.setColorFilter(if (m == Mode.VOICE) t.accent else t.specialText)
        if (m != Mode.TYPE) { overlay.hidePreview(); overlay.hideAlts() }
    }

    fun setSuggestions(strip: Strip) {
        val items = strip.items
        val start = if (items.size == 1) 1 else 0
        slotItems = arrayOfNulls(3)
        for (i in items.indices) slotItems[start + i] = items[i]
        val tf = typefaceFor(cfg.font)
        for (i in slots.indices) {
            val it = slotItems[i]
            slots[i].text = it?.display ?: ""
            val primary = it != null && strip.primary >= 0 && i == start + strip.primary
            slots[i].setTypeface(tf, if (primary) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            slots[i].setTextColor(if (it?.kind == Sug.Kind.LITERAL) cfg.theme.hint else cfg.theme.suggestionText)
        }
    }
    fun setAutoShift(on: Boolean) = typing.setAutoShift(on)
    fun setClips(list: List<String>) = edit.setClips(list)
    fun setLevel(l: Float) = voicePad.setLevel(l)

    fun setVoiceState(s: KbState, msg: String?) {
        voicePad.setState(s, msg)
        val show = s == KbState.RECORDING || s == KbState.TRANSCRIBING || s == KbState.ERROR
        statusLabel.visibility = if (show) VISIBLE else GONE
        slotRow.visibility = if (show) INVISIBLE else VISIBLE
        if (show) {
            statusLabel.text = msg ?: if (s == KbState.RECORDING) "Listening..." else "Transcribing..."
            statusLabel.setTextColor(when (s) { KbState.RECORDING -> 0xFFEF4444.toInt(); KbState.ERROR -> 0xFFFCA5A5.toInt(); else -> 0xFFF59E0B.toInt() })
        }
    }
}
