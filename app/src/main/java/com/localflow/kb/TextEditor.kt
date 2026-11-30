package com.localflow.kb

import android.view.inputmethod.InputConnection
import com.localflow.text.PostProcessor

/** Text-insertion rules of the typing keyboard (auto-space, glide commit, suggestions, double-space full stop...). Works on any InputConnection. */
class TextEditor(
    private val ic: () -> InputConnection?,
    private val cfg: () -> KbConfig,
    private val dict: () -> WordDictionary?,
    private val decoder: () -> GlideDecoder?,
) {
    private class LastCommit(val len: Int, val leading: Boolean, val trailing: Boolean, val alts: List<String>) {
        var endPos = -1; var awaiting = true
    }
    private var last: LastCommit? = null
    private var lastSpaceAt = 0L

    fun reset() { last = null; lastSpaceAt = 0 }

    /** Types a character/string (letters, punctuation, alternatives). */
    fun text(t: String) {
        val c = ic() ?: return
        val lc = last
        if (lc != null && lc.trailing && t.length == 1 && t[0] in ".,!?;:" && c.getTextBeforeCursor(1, 0)?.toString() == " ") c.deleteSurroundingText(1, 0)
        last = null
        c.commitText(t, 1)
    }

    fun space(nowMs: Long) {
        val c = ic() ?: return
        if (cfg().doubleSpacePeriod && nowMs - lastSpaceAt < 500) {
            val b = c.getTextBeforeCursor(2, 0)
            if (b != null && b.length == 2 && b[1] == ' ' && b[0].isLetterOrDigit()) {
                c.deleteSurroundingText(1, 0); c.commitText(". ", 1); lastSpaceAt = 0; last = null; return
            }
        }
        last = null
        c.commitText(" ", 1); lastSpaceAt = nowMs
    }

    /** Commits the best glide candidate; returns the (case-adapted) candidates for the suggestion strip, or null if nothing matched. */
    fun glide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int): List<String>? {
        val c = ic() ?: return null
        val cands = decoder()?.decode(path, centers, keyW, 3) ?: return null
        if (cands.isEmpty()) return null
        val words = cands.map { w -> when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w } }
        val leading = PostProcessor.needsLeadingSpace(c.getTextBeforeCursor(1, 0), words[0])
        val trailing = cfg().glideSpace
        val out = (if (leading) " " else "") + words[0] + (if (trailing) " " else "")
        c.commitText(out, 1)
        last = LastCommit(out.length, leading, trailing, words)
        return words
    }

    /** User tapped a suggestion: replaces the glided word or completes the word being typed. */
    fun pickSuggestion(word: String) {
        val c = ic() ?: return
        val lc = last
        if (lc != null && lc.alts.isNotEmpty()) {
            c.deleteSurroundingText(lc.len, 0)
            val out = (if (lc.leading) " " else "") + word + " "
            c.commitText(out, 1)
            last = LastCommit(out.length, lc.leading, true, emptyList())
        } else {
            val cur = Suggest.currentWord(c.getTextBeforeCursor(40, 0) ?: "")
            if (cur.isNotEmpty()) c.deleteSurroundingText(cur.length, 0)
            c.commitText("$word ", 1)
            last = LastCommit(word.length + 1, false, true, emptyList())
        }
    }

    fun deleteWord() {
        val c = ic() ?: return
        val b = c.getTextBeforeCursor(64, 0)?.toString() ?: return
        var i = b.length
        while (i > 0 && b[i - 1].isWhitespace()) i--
        while (i > 0 && !b[i - 1].isWhitespace()) i--
        if (b.length - i > 0) { last = null; c.deleteSurroundingText(b.length - i, 0) }
    }

    /** Strip contents: glide alternatives right after a glide, otherwise completions for the word before the cursor. */
    fun suggestions(): List<String> {
        val c = ic() ?: return emptyList()
        last?.let { if (it.alts.isNotEmpty()) return it.alts }
        val d = dict() ?: return emptyList()
        return Suggest.forWord(d, Suggest.currentWord(c.getTextBeforeCursor(40, 0) ?: ""))
    }

    /** Call from onUpdateSelection: forgets the last commit if the cursor was moved by something else. */
    fun selectionChanged(start: Int, end: Int) {
        last?.let { lc ->
            if (lc.awaiting) { lc.endPos = start; lc.awaiting = false }
            else if (start != lc.endPos || end != start) last = null
        }
    }

    fun forgetLast() { last = null }
}
