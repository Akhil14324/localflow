package com.localflow.kb

import android.view.inputmethod.InputConnection
import com.localflow.text.PostProcessor

/**
 * Text-insertion rules of the typing keyboard: auto-space, glide commit, suggestions, autocorrect (with backspace-to-undo),
 * double-space full stop, learning of new words. Works on any InputConnection.
 */
class TextEditor(
    private val ic: () -> InputConnection?,
    private val cfg: () -> KbConfig,
    private val predictor: () -> Predictor?,
    private val decoder: () -> GlideDecoder?,
    private val user: () -> UserWords? = { null },
    private val learningAllowed: () -> Boolean = { true },     // false in password / no-suggestion fields
) {
    private class LastCommit(val len: Int, val leading: Boolean, val trailing: Boolean, val alts: List<String>) {
        var endPos = -1; var awaiting = true
    }
    private class AppliedFix(val typed: String, val replacement: String, val terminator: String)

    private var last: LastCommit? = null
    private var fix: AppliedFix? = null
    private var lastSpaceAt = 0L

    fun reset() { last = null; fix = null; lastSpaceAt = 0 }
    fun forgetLast() { last = null; fix = null }

    private fun isTerminator(c: Char) = c == ' ' || c in ".,!?;:)\"\n"

    /** Called right before a word-ending character is committed: applies autocorrect or learns the word. Returns true if a fix was applied. */
    private fun finishWord(c: InputConnection, terminator: String): Boolean {
        val p = predictor() ?: return false
        if (!learningAllowed()) return false
        val before = c.getTextBeforeCursor(80, 0) ?: return false
        val typed = Predictor.trailingWord(before)
        if (typed.isEmpty()) return false
        p.blockOffensive = cfg().blockOffensive
        val f = if (cfg().autocorrect) p.autocorrect(before) else null
        if (f != null) {
            c.deleteSurroundingText(f.typed.length, 0); c.commitText(f.replacement, 1)
            fix = AppliedFix(f.typed, f.replacement, terminator)
            return true
        }
        if (typed.length < 2) return false
        val low = typed.lowercase()
        if (!p.lm.contains(low) && typed.all { it.isLetter() || it == '\'' }) user()?.seen(low)
        return false
    }

    /** Autocorrect the word before the cursor when Enter is pressed (no undo possible afterwards). */
    fun beforeEnter() { val c = ic() ?: return; last = null; finishWord(c, "\n"); fix = null }

    /** Types a character/string (letters, punctuation, alternatives). */
    fun text(t: String) {
        val c = ic() ?: return
        val lc = last
        if (lc != null && lc.trailing && t.length == 1 && t[0] in ".,!?;:" && c.getTextBeforeCursor(1, 0)?.toString() == " ") c.deleteSurroundingText(1, 0)
        last = null; fix = null
        if (t.length == 1 && isTerminator(t[0]) && t[0] != ' ') finishWord(c, t)
        c.commitText(t, 1)
        if (fix != null && fix!!.terminator != t) fix = null
    }

    fun space(nowMs: Long) {
        val c = ic() ?: return
        if (cfg().doubleSpacePeriod && nowMs - lastSpaceAt < 500) {
            val b = c.getTextBeforeCursor(2, 0)
            if (b != null && b.length == 2 && b[1] == ' ' && b[0].isLetterOrDigit()) {
                c.deleteSurroundingText(1, 0); c.commitText(". ", 1); lastSpaceAt = 0; last = null; fix = null; return
            }
        }
        last = null; fix = null
        finishWord(c, " ")
        c.commitText(" ", 1); lastSpaceAt = nowMs
    }

    /** Backspace right after an autocorrect restores what the user typed (and remembers it as a word to leave alone). Returns true if handled. */
    fun backspace(): Boolean {
        val f = fix ?: return false
        fix = null; last = null
        val c = ic() ?: return false
        val b = c.getTextBeforeCursor(f.replacement.length + f.terminator.length, 0)?.toString()
        if (b != f.replacement + f.terminator) return false
        c.deleteSurroundingText(b.length, 0)
        c.commitText(f.typed, 1)
        user()?.add(f.typed.lowercase())
        return true
    }

    /** Commits the best glide candidate; returns the strip to show, or null if nothing matched. */
    fun glide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int): Strip? {
        val c = ic() ?: return null
        val dec = decoder() ?: return null
        val p = predictor()
        val before = c.getTextBeforeCursor(120, 0) ?: ""
        p?.blockOffensive = cfg().blockOffensive
        val cands = dec.decode(path, centers, keyW, 3, p?.contextScorer(before)) { w -> p?.isBlocked(w) == true }
        if (cands.isEmpty()) return null
        val words = cands.map { w -> when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w } }
        val leading = PostProcessor.needsLeadingSpace(before.takeLast(1), words[0])
        val trailing = cfg().glideSpace
        val out = (if (leading) " " else "") + words[0] + (if (trailing) " " else "")
        fix = null
        c.commitText(out, 1)
        last = LastCommit(out.length, leading, trailing, words)
        return altStrip(words)
    }

    private fun altStrip(words: List<String>): Strip = when (words.size) {
        1 -> Strip(listOf(Sug(words[0], Sug.Kind.COMPLETION)), 0)
        2 -> Strip(listOf(Sug(words[1], Sug.Kind.COMPLETION), Sug(words[0], Sug.Kind.COMPLETION)), 1)
        else -> Strip(listOf(Sug(words[1], Sug.Kind.COMPLETION), Sug(words[0], Sug.Kind.COMPLETION), Sug(words[2], Sug.Kind.COMPLETION)), 1)
    }

    /** User tapped a suggestion: replaces the glided word, or completes / corrects the word being typed, or inserts the predicted next word. */
    fun pickSuggestion(s: Sug) {
        val c = ic() ?: return
        val lc = last
        fix = null
        if (lc != null && lc.alts.isNotEmpty()) {
            c.deleteSurroundingText(lc.len, 0)
            val out = (if (lc.leading) " " else "") + s.insert + " "
            c.commitText(out, 1)
            last = LastCommit(out.length, lc.leading, true, emptyList())
            return
        }
        val cur = Predictor.trailingWord(c.getTextBeforeCursor(80, 0) ?: "")
        if (cur.isNotEmpty()) c.deleteSurroundingText(cur.length, 0)
        c.commitText(s.insert + " ", 1)
        last = LastCommit(s.insert.length + 1, false, true, emptyList())
        if (s.kind == Sug.Kind.LITERAL && learningAllowed()) { val low = s.insert.lowercase(); if (predictor()?.lm?.contains(low) == false) user()?.add(low) }
    }

    fun deleteWord() {
        val c = ic() ?: return
        val b = c.getTextBeforeCursor(64, 0)?.toString() ?: return
        var i = b.length
        while (i > 0 && b[i - 1].isWhitespace()) i--
        while (i > 0 && !b[i - 1].isWhitespace()) i--
        if (b.length - i > 0) { last = null; fix = null; c.deleteSurroundingText(b.length - i, 0) }
    }

    /** Strip contents: glide alternatives right after a glide, otherwise predictions for the text before the cursor. */
    fun suggestions(): Strip {
        val c = ic() ?: return Strip(emptyList(), -1)
        last?.let { if (it.alts.isNotEmpty()) return altStrip(it.alts) }
        val p = predictor() ?: return Strip(emptyList(), -1)
        p.blockOffensive = cfg().blockOffensive; p.nextWord = cfg().nextWord
        return p.strip(c.getTextBeforeCursor(120, 0) ?: "")
    }

    /** Call from onUpdateSelection: forgets the last commit if the cursor was moved by something else. */
    fun selectionChanged(start: Int, end: Int) {
        last?.let { lc ->
            if (lc.awaiting) { lc.endPos = start; lc.awaiting = false }
            else if (start != lc.endPos || end != start) last = null
        }
    }
}
