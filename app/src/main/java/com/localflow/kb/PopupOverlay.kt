package com.localflow.kb

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Transparent layer on top of the whole keyboard that draws key previews and long-press popups (they may extend above the keyboard). */
class PopupOverlay(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
    private var theme = Themes.all[0]
    private var corner = 10f
    private var typeface: Typeface = Typeface.DEFAULT

    private var prevRect: RectF? = null
    private var prevText = ""
    private var altAnchor: RectF? = null
    private var items: List<String> = emptyList()
    private var sel = 0
    private var altLeft = 0f
    private var cell = 0f

    fun applyTheme(t: KbTheme, cornerDp: Int, tf: Typeface) {
        theme = t; corner = cornerDp * d; typeface = tf; invalidate()
    }

    fun showPreview(r: RectF, label: String) { prevRect = r; prevText = label; invalidate() }
    fun hidePreview() { if (prevRect != null) { prevRect = null; invalidate() } }

    fun showAlts(anchor: RectF, list: List<String>, selected: Int) {
        altAnchor = anchor; items = list; sel = selected
        cell = maxOf(anchor.width() * 0.95f, 38 * d)
        val w = cell * list.size
        altLeft = (anchor.centerX() - w / 2f).coerceIn(2 * d, maxOf(2 * d, width - w - 2 * d))
        invalidate()
    }
    fun updateAlts(selected: Int) { if (altAnchor != null && selected != sel) { sel = selected; invalidate() } }
    fun hideAlts() { if (altAnchor != null) { altAnchor = null; items = emptyList(); invalidate() } }
    fun altIndexAt(x: Float): Int = if (items.isEmpty()) 0 else ((x - altLeft) / cell).toInt().coerceIn(0, items.size - 1)

    override fun onTouchEvent(event: MotionEvent): Boolean = false

    override fun onDraw(c: Canvas) {
        text.typeface = typeface
        prevRect?.let { k ->
            val w = k.width() * 1.3f; val h = k.height() * 1.25f
            val l = (k.centerX() - w / 2).coerceIn(2 * d, maxOf(2 * d, width - w - 2 * d))
            val r = RectF(l, k.top - h - 2 * d, l + w, k.top - 2 * d)
            if (r.top < 0) r.offset(0f, -r.top)
            c.drawRoundRect(RectF(r).apply { offset(0f, 2 * d) }, corner, corner, shadow)
            fill.color = theme.popup; c.drawRoundRect(r, corner, corner, fill)
            text.color = theme.popupText; text.textSize = h * 0.5f
            c.drawText(prevText, r.centerX(), r.centerY() - (text.fontMetrics.ascent + text.fontMetrics.descent) / 2, text)
        }
        altAnchor?.let { k ->
            val h = k.height() * 1.15f
            val top = (k.top - h - 4 * d).coerceAtLeast(2 * d)
            val r = RectF(altLeft, top, altLeft + cell * items.size, top + h)
            c.drawRoundRect(RectF(r).apply { offset(0f, 2 * d) }, corner, corner, shadow)
            fill.color = theme.popup; c.drawRoundRect(r, corner, corner, fill)
            text.textSize = h * 0.5f
            items.forEachIndexed { i, s ->
                val cr = RectF(altLeft + i * cell, top, altLeft + (i + 1) * cell, top + h)
                if (i == sel) { selFill.color = theme.accent; c.drawRoundRect(cr.apply { inset(2 * d, 2 * d) }, corner, corner, selFill) }
                text.color = if (i == sel) contrastOn(theme.accent) else theme.popupText
                c.drawText(s, cr.centerX(), cr.centerY() - (text.fontMetrics.ascent + text.fontMetrics.descent) / 2, text)
            }
        }
    }

}

/** Black or white, whichever is readable on [bg]. */
fun contrastOn(bg: Int): Int {
    val r = (bg shr 16) and 0xFF; val g = (bg shr 8) and 0xFF; val b = bg and 0xFF
    return if ((0.299 * r + 0.587 * g + 0.114 * b) > 150) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
}
