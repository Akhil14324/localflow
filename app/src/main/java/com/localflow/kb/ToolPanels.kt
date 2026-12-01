package com.localflow.kb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.localflow.R

internal fun cardBg(ctx: Context, color: Int, pressed: Int, cfg: KbConfig, radiusDp: Int? = null) =
    styledBg(color, pressed, (radiusDp ?: maxOf(cfg.cornerDp, 10)) * ctx.resources.displayMetrics.density)

/** Gboard-style text editing panel: arrow pad with Select, plus select all / copy / cut / paste / undo / redo. Keys repeat when held. */
@SuppressLint("ClickableViewAccessibility")
class TextEditPanelView(ctx: Context, private val host: KeyboardHost) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val h = Handler(Looper.getMainLooper())
    private var cfg = KbConfig()
    private var selecting = false
    private var selectBtn: View? = null

    init { orientation = HORIZONTAL }

    fun applyConfig(c: KbConfig) { cfg = c; build() }
    fun setSelecting(on: Boolean) { selecting = on; styleSelect() }

    private fun key(label: String? = null, icon: Int? = null, repeat: Boolean = false, act: () -> Unit): View {
        val t = cfg.theme
        val v: View = if (icon != null) ImageView(context).apply { setImageResource(icon); setColorFilter(t.keyText); scaleType = ImageView.ScaleType.CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        else TextView(context).apply { text = label; gravity = Gravity.CENTER; textSize = 14f * cfg.fontPct / 100f; typeface = typefaceFor(cfg.font); setTextColor(t.keyText) }
        v.background = cardBg(context, t.key, t.keyPressed, cfg); v.isClickable = true
        if (repeat) {
            val r = object : Runnable { override fun run() { act(); h.postDelayed(this, 60) } }
            v.setOnTouchListener { view, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { view.isPressed = true; act(); h.postDelayed(r, 400) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { view.isPressed = false; h.removeCallbacks(r) }
                }; true
            }
        } else v.setOnClickListener { act() }
        return v
    }

    private fun row(vararg v: Pair<View, Float>): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        val m = dp(maxOf(2, cfg.keyGapDp / 2 + 1))
        v.forEach { (view, w) -> addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, w).apply { setMargins(m, m, m, m) }) }
    }

    private fun spacer() = View(context)

    /** Plus-shaped arrow pad with Select in the middle on the left; Select all / Copy / Cut / Paste / Delete on the right. */
    private fun build() {
        removeAllViews()
        setBackgroundColor(cfg.theme.background)
        fun act(a: EditAction) = { host.onEditAction(a) }
        val pad = LinearLayout(context).apply { orientation = VERTICAL }
        val sel = key("Select") { selecting = !selecting; host.onSelectMode(selecting); styleSelect() }; selectBtn = sel
        pad.addView(row(spacer() to 1f, key(icon = R.drawable.ic_arrow_up, repeat = true, act = act(EditAction.UP)) to 1f, spacer() to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        pad.addView(row(key(icon = R.drawable.ic_arrow_left, repeat = true, act = act(EditAction.LEFT)) to 1f, sel to 1f, key(icon = R.drawable.ic_arrow_right, repeat = true, act = act(EditAction.RIGHT)) to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        pad.addView(row(spacer() to 1f, key(icon = R.drawable.ic_arrow_down, repeat = true, act = act(EditAction.DOWN)) to 1f, spacer() to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val right = LinearLayout(context).apply { orientation = VERTICAL }
        right.addView(row(key("Select all", act = act(EditAction.SELECT_ALL)) to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        right.addView(row(key("Copy", act = act(EditAction.COPY)) to 1f, key("Cut", act = act(EditAction.CUT)) to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        right.addView(row(key("Paste", act = act(EditAction.PASTE)) to 1f, key(icon = R.drawable.ic_backspace, repeat = true) { host.onBackspace() } to 1f), LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(pad, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), 0, dp(2), 0) })
        addView(right, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(2), 0, dp(4), 0) })
        styleSelect()
    }

    private fun styleSelect() {
        val t = cfg.theme
        selectBtn?.apply {
            (this as? TextView)?.text = if (selecting) "Select: ON" else "Select"
            background = cardBg(context, if (selecting) t.accent else t.key, t.keyPressed, cfg)
            (this as? TextView)?.setTextColor(if (selecting) contrastOn(t.accent) else t.keyText)
        }
    }
}

/** Clipboard history as cards (tap to paste). Kept in memory only. */
class ClipboardPanelView(ctx: Context, private val host: KeyboardHost, private val onPasted: () -> Unit) : ScrollView(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var cfg = KbConfig()
    private var clips: List<String> = emptyList()

    init { isFillViewport = true; addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }

    fun applyConfig(c: KbConfig) { cfg = c; build() }
    fun setClips(list: List<String>) { clips = list; build() }

    private fun build() {
        column.removeAllViews()
        val t = cfg.theme
        setBackgroundColor(t.background)
        column.setPadding(dp(6), dp(2), dp(6), dp(6))
        if (clips.isEmpty()) {
            column.addView(TextView(context).apply {
                text = "Copied text appears here.\nTap an item to paste it.\nKept in memory only and cleared when the keyboard restarts."
                setTextColor(t.hint); textSize = 14f; gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(160)))
            return
        }
        clips.chunked(2).forEach { pair ->
            val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { s -> r.addView(card(s), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
            if (pair.size == 1) r.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            column.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun card(s: String) = TextView(context).apply {
        val t = cfg.theme
        text = s.trim(); setTextColor(t.keyText); textSize = 14f * cfg.fontPct / 100f; typeface = typefaceFor(cfg.font)
        maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; minLines = 2
        setPadding(dp(12), dp(10), dp(12), dp(10)); isClickable = true
        background = cardBg(context, t.key, t.keyPressed, cfg, 12)
        setOnClickListener { host.onPasteClip(s); onPasted() }
    }
}

/** Quick theme picker: tap a card to switch theme immediately. */
class ThemePanelView(ctx: Context, private val host: KeyboardHost) : ScrollView(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var cfg = KbConfig()

    init { isFillViewport = true; addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }

    private class Swatch(ctx: Context, val theme: KbTheme, val selected: Boolean, val label: String, val labelColor: Int, val ring: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val dd = ctx.resources.displayMetrics.density
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val r = 10 * dd
            p.style = Paint.Style.FILL; p.color = theme.background; c.drawRoundRect(RectF(0f, 0f, w, h), r, r, p)
            val kw = (w - 16 * dd) / 5; val top = 8 * dd; val kh = (h - 34 * dd) / 2
            for (row in 0..1) for (col in 0..3) { p.color = if (row == 1 && col == 3) theme.accent else theme.key; val x = 8 * dd + col * (kw + 2 * dd) ; c.drawRoundRect(RectF(x, top + row * (kh + 3 * dd), x + kw, top + row * (kh + 3 * dd) + kh), 4 * dd, 4 * dd, p) }
            p.color = labelColor; p.textSize = 11 * dd; p.textAlign = Paint.Align.CENTER; c.drawText(label, w / 2, h - 7 * dd, p)
            if (selected) { p.style = Paint.Style.STROKE; p.strokeWidth = 3 * dd; p.color = ring; c.drawRoundRect(RectF(1.5f * dd, 1.5f * dd, w - 1.5f * dd, h - 1.5f * dd), r, r, p) }
        }
    }

    fun applyConfig(c: KbConfig) {
        cfg = c; val t = c.theme
        setBackgroundColor(t.background)
        column.removeAllViews(); column.setPadding(dp(6), dp(2), dp(6), dp(6))
        Themes.all.chunked(3).forEach { chunk ->
            val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { th ->
                val v = Swatch(context, th, c.themeName == th.name, th.label.substringBefore(" ("), th.keyText, t.accent)
                v.setOnClickListener { host.onThemeChosen(th.name) }
                r.addView(v, LinearLayout.LayoutParams(0, dp(78), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            repeat(3 - chunk.size) { r.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            column.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }
}
