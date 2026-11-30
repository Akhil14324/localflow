package com.localflow.kb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.localflow.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

interface TypingHost {
    fun onText(text: String)
    fun onBackspace()
    fun onEnter()
    fun onSpace()
    fun onCursorMove(steps: Int)
    fun onGlobe(long: Boolean)
    fun onMic(down: Boolean)
    fun onGlide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int)
}

/** The QWERTY / symbols keyboard. Draws everything on one canvas; handles multi-touch, glide, long-press popups, space-bar cursor drag. */
@SuppressLint("ClickableViewAccessibility")
class TypingView(context: Context, private val host: TypingHost) : View(context) {
    enum class Page { LETTERS, SYM1, SYM2 }

    var overlay: PopupOverlay? = null
    var cfg = KbConfig()
        private set
    private var page = Page.LETTERS
    var shift = 0
        private set
    private var autoShifted = false
    private var lastShiftTap = 0L

    private class K(val def: KeyDef, val cell: RectF, val rect: RectF)
    private var keys: List<K> = emptyList()
    private var centers: Map<Char, Pt> = emptyMap()
    private var keyW = 0f

    private inner class P(val id: Int, var key: K?, val x0: Float, val y0: Float) {
        val path = ArrayList<Pt>()
        var mode = 0 // 0 tap, 1 glide, 2 space cursor, 3 alt popup
        var lastCursorX = x0
        var items: List<String> = emptyList()
        var sel = 0
        var longPressed = false
        var repeat: Runnable? = null
        val lp = Runnable { onLongPress(this) }
    }
    private val ps = HashMap<Int, P>()

    private val d = resources.displayMetrics.density
    private val h = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val trailP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val trailPath = Path()
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val icons = HashMap<Int, android.graphics.drawable.Drawable?>()
    private var typeface: Typeface = Typeface.DEFAULT

    private val rowDp = 52f
    private var insetBottom = 0f
    private fun bottomPx() = maxOf(cfg.bottomPadDp * d, insetBottom)

    /** Navigation-bar height reported by the window when the keyboard overlaps it (gesture bar area). */
    fun setInsetBottom(px: Int) { if (px.toFloat() != insetBottom) { insetBottom = px.toFloat(); requestLayout(); rebuild(); invalidate() } }

    fun applyConfig(c: KbConfig) {
        cfg = c
        typeface = when (c.font) { "serif" -> Typeface.SERIF; "mono" -> Typeface.MONOSPACE; "bold" -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT }
        label.typeface = typeface; hintP.typeface = typeface
        overlay?.applyTheme(c.theme, c.cornerDp, typeface)
        requestLayout(); rebuild(); invalidate()
    }

    fun setAutoShift(on: Boolean) {
        if (on && shift == 0) { shift = 1; autoShifted = true; invalidate() }
        else if (!on && shift == 1 && autoShifted) { shift = 0; autoShifted = false; invalidate() }
    }

    fun openSymbols() { if (page == Page.LETTERS) { page = Page.SYM1; rebuild(); invalidate() } }

    fun resetPage() { if (page != Page.LETTERS) { page = Page.LETTERS; rebuild(); invalidate() } }

    private fun pageRows(p: Page = page): List<List<KeyDef>> = when (p) {
        Page.LETTERS -> Layouts.letterPage(cfg)
        Page.SYM1 -> Layouts.symbolsPage1(cfg)
        Page.SYM2 -> Layouts.symbolsPage2(cfg)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val rows = Layouts.letterPage(cfg).size
        val hpx = ((rows * rowDp * cfg.heightPct / 100f + 4) * d + bottomPx()).toInt()
        setMeasuredDimension(MeasureSpec.getSize(wSpec), hpx)
    }

    override fun onSizeChanged(w: Int, hh: Int, ow: Int, oh: Int) { rebuild() }

    private fun rebuild() {
        val w = width.toFloat(); val hh = height.toFloat()
        if (w <= 0 || hh <= 0) return
        val rows = pageRows()
        val areaW = if (cfg.oneHanded == "off") w else w * 0.8f
        val left = when (cfg.oneHanded) { "right" -> w - areaW; else -> 0f }
        val top = 2 * d
        val rowH = (hh - top - (bottomPx() + 2 * d)) / rows.size
        val gapX = cfg.keyGapDp * d; val gapY = cfg.rowGapDp * d
        val out = ArrayList<K>()
        rows.forEachIndexed { r, row ->
            val total = row.sumOf { it.weight.toDouble() }.toFloat()
            var x = left
            val y = top + r * rowH
            for (k in row) {
                val cw = areaW * k.weight / total
                val cell = RectF(x, y, x + cw, y + rowH)
                val rect = RectF(x + gapX / 2, y + gapY / 2, x + cw - gapX / 2, y + rowH - gapY / 2)
                out += K(k, cell, rect); x += cw
            }
        }
        keys = out
        keyW = areaW / 10f
        centers = if (page == Page.LETTERS) out.filter { it.def.kind == KeyKind.CHAR && it.def.text.length == 1 && it.def.text[0] in 'a'..'z' }
            .associate { it.def.text[0] to Pt(it.rect.centerX(), it.rect.centerY()) } else emptyMap()
    }

    private fun keyAt(x: Float, y: Float): K? {
        var best: K? = null; var bd = Float.MAX_VALUE
        for (k in keys) {
            if (k.def.kind == KeyKind.SPACER) continue
            if (k.cell.contains(x, y)) return k
            val dx = x - k.rect.centerX(); val dy = y - k.rect.centerY()
            val dd = dx * dx + dy * dy
            if (dd < bd) { bd = dd; best = k }
        }
        return if (bd < (keyW * 1.2f) * (keyW * 1.2f)) best else null
    }

    // ---- touch ---------------------------------------------------------------------------------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; down(e.getPointerId(i), e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val i = e.actionIndex; up(e.getPointerId(i), false) }
            MotionEvent.ACTION_CANCEL -> ps.keys.toList().forEach { up(it, true) }
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float) {
        val key = keyAt(x, y)
        val p = P(id, key, x, y); p.path.add(Pt(x, y)); ps[id] = p
        if (key == null) return
        feedback()
        when (key.def.kind) {
            KeyKind.BACKSPACE -> {
                host.onBackspace()
                val r = object : Runnable { override fun run() { host.onBackspace(); h.postDelayed(this, 55) } }
                p.repeat = r; h.postDelayed(r, 420)
            }
            KeyKind.MIC -> host.onMic(true)
            KeyKind.GLOBE -> h.postDelayed(p.lp, 500)
            KeyKind.CHAR -> {
                if (cfg.keyPreview) showPreview(key)
                if (altItems(key).isNotEmpty()) h.postDelayed(p.lp, cfg.longPressMs.toLong())
            }
            else -> {}
        }
        invalidate()
    }

    private fun move(id: Int, x: Float, y: Float) {
        val p = ps[id] ?: return
        p.path.add(Pt(x, y))
        when (p.mode) {
            3 -> { val o = overlayOffset(); val i = overlay?.altIndexAt(x + o.x) ?: 0; p.sel = i; overlay?.updateAlts(i) }
            2 -> {
                val px = cfg.cursorDp * d
                val steps = ((x - p.lastCursorX) / px).toInt()
                if (steps != 0) { host.onCursorMove(steps); p.lastCursorX += steps * px; tick() }
            }
            1 -> invalidate()
            else -> {
                val key = p.key ?: return
                val dist = hypot(x - p.x0, y - p.y0)
                val isLetter = key.def.kind == KeyKind.CHAR && key.def.text.length == 1 && key.def.text[0].isLetter()
                when {
                    key.def.kind == KeyKind.SPACE && cfg.spaceCursor && abs(x - p.x0) > cfg.cursorDp * d * 1.5f -> {
                        p.mode = 2; p.lastCursorX = x; h.removeCallbacks(p.lp); feedback()
                    }
                    isLetter && cfg.glide && ps.size == 1 && page == Page.LETTERS && dist > keyW * 0.9f -> {
                        p.mode = 1; h.removeCallbacks(p.lp); overlay?.hidePreview(); overlay?.hideAlts(); invalidate()
                    }
                    key.def.kind == KeyKind.CHAR -> {
                        val nk = keyAt(x, y)
                        if (nk != null && nk !== key && nk.def.kind == KeyKind.CHAR) {
                            h.removeCallbacks(p.lp); p.key = nk
                            if (cfg.keyPreview) showPreview(nk)
                            if (altItems(nk).isNotEmpty()) h.postDelayed(p.lp, cfg.longPressMs.toLong())
                            invalidate()
                        }
                    }
                }
            }
        }
    }

    private fun up(id: Int, cancelled: Boolean) {
        val p = ps.remove(id) ?: return
        h.removeCallbacks(p.lp); p.repeat?.let { h.removeCallbacks(it) }
        overlay?.hidePreview()
        val key = p.key
        if (key?.def?.kind == KeyKind.MIC) host.onMic(false)
        if (!cancelled) when (p.mode) {
            1 -> {
                host.onGlide(p.path.toList(), centers, keyW, shift)
                if (shift == 1) { shift = 0; autoShifted = false }
            }
            3 -> { overlay?.hideAlts(); p.items.getOrNull(p.sel)?.let { host.onText(it); consumeShift() } }
            0 -> if (key != null && !p.longPressed) activate(key.def)
        } else overlay?.hideAlts()
        if (p.mode == 3) overlay?.hideAlts()
        invalidate()
    }

    private fun activate(def: KeyDef) {
        when (def.kind) {
            KeyKind.CHAR -> {
                val isLetter = def.text.length == 1 && def.text[0].isLetter()
                host.onText(if (isLetter && shift != 0) def.text.uppercase() else def.text)
                if (isLetter) consumeShift()
            }
            KeyKind.SPACE -> host.onSpace()
            KeyKind.ENTER -> host.onEnter()
            KeyKind.SHIFT -> {
                val now = System.currentTimeMillis()
                shift = when {
                    shift == 2 -> 0
                    shift == 1 && !autoShifted && now - lastShiftTap < 350 -> 2
                    shift == 1 -> 0
                    else -> 1
                }
                autoShifted = false; lastShiftTap = now
            }
            KeyKind.SYMBOLS -> { page = Page.SYM1; rebuild() }
            KeyKind.ABC -> { page = Page.LETTERS; rebuild() }
            KeyKind.MORE -> { page = if (page == Page.SYM1) Page.SYM2 else Page.SYM1; rebuild() }
            KeyKind.GLOBE -> host.onGlobe(false)
            else -> {}
        }
    }

    private fun consumeShift() { if (shift == 1) { shift = 0; autoShifted = false } }

    private fun altItems(k: K): List<String> {
        val items = ArrayList<String>()
        k.def.hint?.forEach { items += it.toString() }
        k.def.alts.forEach { items += it.toString() }
        val upper = shift != 0 && k.def.text.length == 1 && k.def.text[0].isLetter()
        return if (upper) items.map { it.uppercase() } else items
    }

    private fun onLongPress(p: P) {
        val key = p.key ?: return
        if (key.def.kind == KeyKind.GLOBE) { p.longPressed = true; feedback(); host.onGlobe(true); return }
        val items = altItems(key)
        if (items.isEmpty() || p.mode != 0) return
        p.mode = 3; p.items = items; p.longPressed = true; p.sel = 0
        overlay?.hidePreview()
        val o = overlayOffset()
        overlay?.showAlts(RectF(key.rect).apply { offset(o.x, o.y) }, items, 0)
        // Preselect the alternative under the finger so a quick slide works naturally.
        val i = overlay?.altIndexAt(key.rect.centerX() + o.x) ?: 0
        p.sel = i; overlay?.updateAlts(i)
        feedback()
    }

    private fun overlayOffset(): PointF {
        val ov = overlay ?: return PointF(0f, 0f)
        val a = IntArray(2); val b = IntArray(2)
        getLocationInWindow(a); ov.getLocationInWindow(b)
        return PointF((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat())
    }

    private fun showPreview(k: K) {
        val o = overlayOffset()
        overlay?.showPreview(RectF(k.rect).apply { offset(o.x, o.y) }, keyLabel(k.def))
    }

    // ---- feedback ----------------------------------------------------------------------------------

    private fun feedback() {
        if (cfg.haptic) {
            try { vibrator?.vibrate(VibrationEffect.createOneShot(cfg.hapticMs.toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) }
            catch (_: Exception) { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
        }
        if (cfg.sound) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, cfg.soundVol / 100f)
    }

    private fun tick() { if (cfg.haptic) try { vibrator?.vibrate(VibrationEffect.createOneShot(max(3, cfg.hapticMs / 2).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {} }

    // ---- drawing -----------------------------------------------------------------------------------

    private fun keyLabel(def: KeyDef): String {
        if (def.kind != KeyKind.CHAR) return def.label
        val letter = def.text.length == 1 && def.text[0].isLetter()
        return if (letter && (shift != 0 || cfg.uppercaseLabels)) def.text.uppercase() else def.text
    }

    private fun icon(res: Int) = icons.getOrPut(res) { ContextCompat.getDrawable(context, res)?.mutate() }

    private fun drawIcon(c: Canvas, res: Int, r: RectF, color: Int, scale: Float = 0.5f) {
        val dr = icon(res) ?: return
        val s = min(r.height(), r.width()) * scale
        dr.setBounds((r.centerX() - s / 2).toInt(), (r.centerY() - s / 2).toInt(), (r.centerX() + s / 2).toInt(), (r.centerY() + s / 2).toInt())
        dr.setTint(color); dr.draw(c)
    }

    override fun onDraw(c: Canvas) {
        val t = cfg.theme
        c.drawColor(t.background)
        val corner = cfg.cornerDp * d
        stroke.strokeWidth = cfg.borderDp * d; stroke.color = t.hint and 0x00FFFFFF or 0x66000000
        val pressedKeys = ps.values.filter { it.mode == 0 || it.mode == 3 }.mapNotNull { it.key }
        for (k in keys) {
            val kind = k.def.kind
            if (kind == KeyKind.SPACER) continue
            val special = kind == KeyKind.SHIFT || kind == KeyKind.BACKSPACE || kind == KeyKind.SYMBOLS || kind == KeyKind.ABC ||
                kind == KeyKind.MORE || kind == KeyKind.GLOBE || kind == KeyKind.MIC
            val pressed = pressedKeys.any { it === k }
            fill.color = when {
                pressed -> t.keyPressed
                kind == KeyKind.ENTER -> t.accent
                kind == KeyKind.SHIFT && shift == 2 -> t.accent
                kind == KeyKind.SHIFT && shift == 1 -> t.key
                special -> t.special
                else -> t.key
            }
            c.drawRoundRect(k.rect, corner, corner, fill)
            if (cfg.borderDp > 0) c.drawRoundRect(k.rect, corner, corner, stroke)
            val fg = if (kind == KeyKind.ENTER) contrastOn(t.accent) else if (kind == KeyKind.SHIFT && shift == 2) contrastOn(t.accent) else if (special) t.specialText else t.keyText
            when (kind) {
                KeyKind.SHIFT -> drawIcon(c, if (shift == 2) R.drawable.ic_shift_lock else R.drawable.ic_shift, k.rect, fg, 0.5f)
                KeyKind.BACKSPACE -> drawIcon(c, R.drawable.ic_backspace, k.rect, fg, 0.5f)
                KeyKind.ENTER -> drawIcon(c, R.drawable.ic_enter, k.rect, fg, 0.5f)
                KeyKind.GLOBE -> drawIcon(c, R.drawable.ic_keyboard, k.rect, fg, 0.5f)
                KeyKind.MIC -> drawIcon(c, R.drawable.ic_mic, k.rect, fg, 0.55f)
                KeyKind.SPACE -> {
                    if (cfg.spaceLabel.isNotEmpty()) {
                        label.color = t.hint; label.textSize = min(k.rect.height() * 0.30f, 16 * d) * cfg.fontPct / 100f
                        c.drawText(k.def.label, k.rect.centerX(), baseline(label, k.rect.centerY()), label)
                    }
                }
                else -> {
                    label.color = fg
                    val base = if (kind == KeyKind.CHAR) 0.40f else 0.30f
                    label.textSize = min(k.rect.height() * base, k.rect.width() * 0.62f) * cfg.fontPct / 100f
                    c.drawText(keyLabel(k.def), k.rect.centerX(), baseline(label, k.rect.centerY()), label)
                    val hint = k.def.hint
                    if (cfg.hints && hint != null && kind == KeyKind.CHAR) {
                        hintP.color = t.hint; hintP.textSize = k.rect.height() * 0.22f * cfg.fontPct / 100f
                        c.drawText(hint.take(1), k.rect.right - 4 * d, k.rect.top + hintP.textSize + 2 * d, hintP)
                    }
                }
            }
        }
        // glide trail
        val g = ps.values.firstOrNull { it.mode == 1 }
        if (g != null && cfg.trail && g.path.size > 1) {
            trailPath.reset(); trailPath.moveTo(g.path[0].x, g.path[0].y)
            for (i in 1 until g.path.size) trailPath.lineTo(g.path[i].x, g.path[i].y)
            trailP.color = (t.trail and 0x00FFFFFF) or 0xAA000000.toInt(); trailP.strokeWidth = cfg.trailDp * d
            c.drawPath(trailPath, trailP)
        }
    }

    private fun baseline(p: Paint, cy: Float) = cy - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        ps.values.forEach { h.removeCallbacks(it.lp); it.repeat?.let { r -> h.removeCallbacks(r) } }
        ps.clear()
    }

    /** Called by glide decoding result path in tests / debug: letter centres of the current page. */
    fun letterCenters(): Map<Char, Pt> = centers

    /** Centre of the character key whose text is [text] on the current page (used by UI tests). */
    fun charKeyCenter(text: String): Pt? = keys.firstOrNull { it.def.kind == KeyKind.CHAR && it.def.text == text }?.let { Pt(it.rect.centerX(), it.rect.centerY()) }

    fun keyWidthPx() = keyW

    /** Centre of the first key of [kind] on the current page (used by UI tests). */
    fun keyCenter(kind: KeyKind): Pt? = keys.firstOrNull { it.def.kind == kind }?.let { Pt(it.rect.centerX(), it.rect.centerY()) }
}
