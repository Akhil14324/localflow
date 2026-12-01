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
    fun onClearClips()
    fun onThemeChosen(name: String)
    fun onCycleOneHanded()
    fun onClipChip(chip: ClipChip)
    fun onClipChipDismissed()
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

