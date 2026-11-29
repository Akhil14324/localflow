package com.localflow.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.localflow.R

enum class KbState { IDLE, RECORDING, TRANSCRIBING, ERROR, DISABLED }

interface KeyboardActions {
    fun onMicDown()
    fun onMicUp()
    fun onBackspace()
    fun onSpace()
    fun onEnter()
    fun onSwitchKeyboard()
    fun onStatusClick()
}

private class LevelBar(ctx: Context) : View(ctx) {
    var level = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2C3550") }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4ADE80") }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, bg)
        if (level > 0.01f) c.drawRoundRect(RectF(0f, 0f, width * level, height.toFloat()), r, r, fg)
    }
}

/** Voice-only keyboard: big hold-to-talk mic, backspace, space, enter, switch keyboard. Built in code (no XML). */
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class KeyboardView(ctx: Context, private val actions: KeyboardActions) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val status = TextView(ctx)
    private val meter = LevelBar(ctx)
    private val mic = FrameLayout(ctx)
    private val micIcon = ImageView(ctx)
    private val micBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#151B2D"))
        setPadding(dp(12), dp(8), dp(12), dp(8))

        status.apply {
            textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { actions.onStatusClick() }
        }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(meter, LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply { setMargins(dp(24), dp(4), dp(24), dp(4)) })

        micIcon.setImageResource(R.drawable.ic_mic)
        mic.background = micBg
        mic.addView(micIcon, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        mic.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { actions.onMicDown(); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { actions.onMicUp(); true }
                else -> true
            }
        }
        addView(mic, LayoutParams(dp(92), dp(92)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4) })

        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(iconKey(R.drawable.ic_keyboard) { actions.onSwitchKeyboard() }, keyLp(1f))
        row.addView(textKey("space") { actions.onSpace() }, keyLp(3f))
        row.addView(repeatKey(R.drawable.ic_backspace), keyLp(1f))
        row.addView(iconKey(R.drawable.ic_enter) { actions.onEnter() }, keyLp(1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(8) })

        setState(KbState.IDLE, null)
    }

    private fun keyLp(w: Float) = LayoutParams(0, LayoutParams.MATCH_PARENT, w).apply { setMargins(dp(3), 0, dp(3), 0) }

    private fun keyBg() = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.parseColor("#2C3550")) }

    private fun iconKey(res: Int, click: () -> Unit) = FrameLayout(context).apply {
        background = keyBg(); isClickable = true; setOnClickListener { click() }
        addView(ImageView(context).apply { setImageResource(res) },
            FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
    }

    private fun textKey(label: String, click: () -> Unit) = TextView(context).apply {
        text = label; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 15f
        background = keyBg(); isClickable = true; setOnClickListener { click() }
    }

    /** Backspace repeats while held. */
    private fun repeatKey(res: Int): View {
        val key = iconKey(res) {}
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val repeat = object : Runnable { override fun run() { actions.onBackspace(); h.postDelayed(this, 60) } }
        key.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { actions.onBackspace(); h.postDelayed(repeat, 400); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { h.removeCallbacks(repeat); true }
                else -> true
            }
        }
        return key
    }

    fun setLevel(l: Float) { meter.level = l }

    fun setState(state: KbState, message: String?) {
        val (color, text) = when (state) {
            KbState.IDLE -> "#3B82F6" to (message ?: "Ready")
            KbState.RECORDING -> "#EF4444" to (message ?: "Listening...")
            KbState.TRANSCRIBING -> "#F59E0B" to (message ?: "Transcribing...")
            KbState.ERROR -> "#6B7280" to (message ?: "Error")
            KbState.DISABLED -> "#6B7280" to (message ?: "Dictation disabled")
        }
        micBg.setColor(Color.parseColor(color))
        status.text = text
        status.setTextColor(if (state == KbState.ERROR) Color.parseColor("#FCA5A5") else Color.WHITE)
        if (state != KbState.RECORDING) meter.level = 0f
        mic.alpha = if (state == KbState.DISABLED) 0.4f else 1f
    }
}
