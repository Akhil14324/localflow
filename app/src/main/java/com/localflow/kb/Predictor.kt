package com.localflow.kb

import kotlin.math.max

/** Something the suggestion strip can show. [text] is what is displayed and inserted. */
data class Sug(val display: String, val kind: Kind, val insert: String = display) {
    enum class Kind { NEXT, COMPLETION, CORRECTION, LITERAL }
}

/** What the strip shows, already arranged for the 3 slots (best in the centre). [primary] = index of the item a space would apply (-1 if none). */
data class Strip(val items: List<Sug>, val primary: Int)

data class Fix(val typed: String, val replacement: String)

/** Next-word prediction, completions and conservative autocorrect on top of a [LanguageModel]. */
class Predictor(
    val lm: LanguageModel,
    private val isKnownUserWord: (String) -> Boolean = { false },
    private val userCompletions: (String) -> List<String> = { emptyList() },
) {
    var blockOffensive = true
    var nextWord = true

    private fun blocked(id: Int) = blockOffensive && lm.word(id) in OFFENSIVE
    fun isBlocked(word: String) = blockOffensive && word.lowercase() in OFFENSIVE

    /** A word the model has or one the user taught us. */
    fun isKnownWord(low: String): Boolean = lm.contains(low) || isKnownUserWord(low)

    /** True for words that look like a regular inflection of a known word (plural, -ed, -ing, -ly ...): these are more likely real words than random typos. */
    private fun looksLikeInflection(low: String): Boolean {
        val n = low.length; if (n < 5) return false
        // stem must be a real word; plurals may use short stems, other endings need 4+ letters; a dropped "e" is only restored for -ed/-ing/-er/-est
        fun stem(cut: Int, restoreE: Boolean, minStem: Int): Boolean {
            val b = low.substring(0, n - cut); if (b.length < minStem) return false
            return lm.contains(b) || (restoreE && lm.contains(b + "e")) || (b.length > 3 && b.last() == b[b.length - 2] && lm.contains(b.dropLast(1))) || (b.last() == 'i' && lm.contains(b.dropLast(1) + "y"))
        }
        return (low.endsWith("s") && !low.endsWith("ss") && stem(1, false, 3)) || (low.endsWith("es") && stem(2, false, 3)) || (low.endsWith("ed") && stem(2, true, 4)) ||
            (low.endsWith("ing") && stem(3, true, 4)) || (low.endsWith("ly") && stem(2, false, 4)) || (low.endsWith("er") && stem(2, true, 4)) || (low.endsWith("ers") && stem(3, true, 4)) ||
            (low.endsWith("est") && stem(3, true, 4)) || (low.endsWith("ness") && stem(4, false, 4)) || (low.endsWith("ment") && stem(4, false, 4)) || (low.endsWith("able") && stem(4, true, 4))
    }

    /** Probability helper for the glide decoder: log2 P(word | the words before the cursor). */
    fun contextScorer(before: CharSequence): (String) -> Float { val (u, v) = context(before); return { w -> lm.id(w).let { id -> if (id == 0) -25f else lm.logP(u, v, id) } } }


    /** The last two completed words before the cursor, as model ids (0 = sentence start / unknown). */
    fun context(before: CharSequence): Pair<Int, Int> {
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--      // skip the partial word
        val ids = IntArray(2); var found = 0
        while (i > 0 && found < 2) {
            val c = before[i - 1]
            when {
                c == '.' || c == '!' || c == '?' || c == '\n' -> break
                c.isLetter() -> {
                    var j = i
                    while (j > 0 && (before[j - 1].isLetter() || (before[j - 1] == '\'' && j > 1 && before[j - 2].isLetter()))) j--
                    ids[found++] = lm.id(before.substring(j, i).lowercase()); i = j
                    if (ids[found - 1] == 0) break
                }
                c.isDigit() -> break
                else -> i--
            }
        }
        return if (found == 0) 0 to 0 else if (found == 1) 0 to ids[0] else ids[1] to ids[0]
    }

    private fun atSentenceStart(before: CharSequence, partialLen: Int): Boolean {
        val s = before.substring(0, before.length - partialLen).trimEnd(' ', '\t')
        return s.isEmpty() || s.last() == '.' || s.last() == '!' || s.last() == '?' || s.last() == '\n'
    }

    private fun shown(id: Int, typed: String, startOfSentence: Boolean): String {
        var s = lm.display(id)
        if (typed.isNotEmpty() && typed[0].isUpperCase() || (typed.isEmpty() && startOfSentence)) s = s.replaceFirstChar { it.uppercaseChar() }
        if (typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() }) s = s.uppercase()
        return s
    }

    /** Arranges ranked items [best, 2nd, 3rd] into slots [2nd, best, 3rd]. */
    private fun arrange(ranked: List<Sug>): Pair<List<Sug>, Int> = when (ranked.size) {
        0 -> emptyList<Sug>() to -1
        1 -> listOf(ranked[0]) to 0
        2 -> listOf(ranked[1], ranked[0]) to 1
        else -> listOf(ranked[1], ranked[0], ranked[2]) to 1
    }

    /** Score of "the user really meant this unknown string": longer unknown strings are less likely to be genuine words. */
    private fun unknownScore(typed: String, sentenceStart: Boolean): Float {
        var s = -(UNKNOWN_BASE + UNKNOWN_PER_LETTER * typed.length)
        if (typed[0].isUpperCase()) s += CAPITALISED_BONUS
        if (looksLikeInflection(typed.lowercase())) s += INFLECTION_BONUS      // regular-looking forms (whackos, affordably) are probably real words
        return s
    }

    private class Ranked(val id: Int, val score: Float)

    /** Dictionary words the user may have meant by [low], best first (score = log2 P(word|context) - typing-error cost). */
    private fun rankCorrections(low: String, u: Int, v: Int, max: Int): List<Ranked> {
        val out = ArrayList<Ranked>()
        for (id in lm.typoCandidates(low)) {
            val w = lm.word(id)
            if (w.length < 2 || w == low || blocked(id)) continue
            val c = ErrorModel.cost(low, w); if (c >= 18f) continue
            out += Ranked(id, LM_WEIGHT * lm.logP(u, v, id) - c)
        }
        out.sortByDescending { it.score }
        return out.take(max)
    }

    /** Words that start like the typed text once one slip is fixed ("signifcan" -> "significant"). Used while the word is still being typed. */
    private fun prefixFixes(low: String, u: Int, v: Int): List<Ranked> {
        if (low.length < 4) return emptyList()
        val seen = HashSet<Int>(); val out = ArrayList<Ranked>()
        fun tryVariant(variant: String, cost: Float) {
            for (c in lm.complete(variant, u, v, 2)) if (!blocked(c.id) && seen.add(c.id)) out += Ranked(c.id, c.score - cost - 1f)
        }
        for (i in low.indices) {
            tryVariant(low.removeRange(i, i + 1), ErrorModel.EXTRA_LETTER)
            if (i + 1 < low.length) tryVariant(low.substring(0, i) + low[i + 1] + low[i] + low.substring(i + 2), ErrorModel.TRANSPOSE)
            for (c in 'a'..'z') {
                if (c != low[i]) tryVariant(low.substring(0, i) + c + low.substring(i + 1), ErrorModel.cost(low, low.substring(0, i) + c + low.substring(i + 1)))
                tryVariant(low.substring(0, i) + c + low.substring(i), ErrorModel.MISSING_LETTER)
            }
        }
        out.sortByDescending { it.score }
        return out.take(3)
    }

    /** The correction to apply when the user finishes the word, or null. */
    private fun decide(typed: String, ranked: List<Ranked>, sentStart: Boolean): Ranked? {
        if (ranked.isEmpty()) return null
        val best = ranked[0]
        if (best.score < unknownScore(typed, sentStart) + MARGIN) return null
        if (ranked.size > 1 && best.score - ranked[1].score < AMBIGUITY) return null
        return best
    }

    private fun eligibleForCorrection(typed: String, sentStart: Boolean): Boolean {
        if (typed.length < 3 || typed.any { it.isDigit() } || typed.contains('\'')) return false
        if (typed.length > 1 && typed.all { it.isUpperCase() }) return false                   // acronyms
        if (typed[0].isUpperCase() && !sentStart) return false                                  // mid-sentence capital = probably a name
        return true
    }

    /** Strip contents for the text before the cursor. */
    fun strip(before: CharSequence): Strip {
        val partial = trailingWord(before)
        val (u, v) = context(before)
        val sentStart = atSentenceStart(before, partial.length)
        if (partial.isEmpty()) {
            if (!nextWord || (before.isNotEmpty() && !before.last().isWhitespace())) return Strip(emptyList(), -1)
            val c = lm.next(u, v, 7).filter { !blocked(it.id) }.take(3)
            val (items, p) = arrange(c.map { Sug(shown(it.id, "", sentStart), Sug.Kind.NEXT) })
            return Strip(items, p)
        }
        val low = partial.lowercase()
        val known = isKnownWord(low)
        val literal = Sug("\u201C$partial\u201D", Sug.Kind.LITERAL, partial)
        val skip = HashSet<String>().also { it += low }

        val comps = ArrayList<Sug>()
        for (w in userCompletions(low)) if (skip.add(w)) comps += Sug(w, Sug.Kind.COMPLETION)
        for (c in lm.complete(low, u, v, 8)) { if (blocked(c.id)) continue; val t = shown(c.id, partial, sentStart); if (skip.add(t.lowercase())) comps += Sug(t, Sug.Kind.COMPLETION) }

        if (known) {
            val items = ArrayList<Sug>(3)
            items += Sug(partial, Sug.Kind.LITERAL, partial)
            items += comps.take(2)
            val (arranged, p) = arrange(items)
            return Strip(arranged, p)
        }

        // unknown word: look for what the user probably meant
        val eligible = eligibleForCorrection(partial, sentStart)
        val ranked = if (eligible) rankCorrections(low, u, v, 4) else emptyList()
        val s0 = unknownScore(partial, sentStart)
        val applied = if (eligible) decide(partial, ranked, sentStart) else null
        val fixes = ArrayList<Sug>()
        for (r in ranked) if (r.score >= s0 - DISPLAY_SLACK) { val t = shown(r.id, partial, sentStart); if (skip.add(t.lowercase())) fixes += Sug(t, Sug.Kind.CORRECTION) }
        if (eligible && fixes.size + comps.size < 2) for (r in prefixFixes(low, u, v)) {
            val t = shown(r.id, partial, sentStart); if (skip.add(t.lowercase())) comps += Sug(t, Sug.Kind.COMPLETION)
        }
        val extra = (fixes.drop(1) + comps)
        if (applied != null) {
            val best = fixes.first { it.insert.equals(shown(applied.id, partial, sentStart), true) }
            val rest = (fixes.filter { it !== best } + comps).take(1)
            return Strip(listOf(literal, best) + rest, 1)
        }
        // nothing to auto-apply: typed word stays in the centre, the best guesses flank it
        val left: Sug?; val right: Sug?
        if (comps.isNotEmpty()) { left = comps[0]; right = fixes.firstOrNull() ?: comps.getOrNull(1) }      // typed text is the start of real words: completions lead
        else { left = fixes.firstOrNull(); right = fixes.getOrNull(1) }
        val items = ArrayList<Sug>(3); left?.let { items += it }; items += literal; right?.let { items += it }
        return Strip(items, items.indexOf(literal))
    }

    /** The correction to apply when the user finishes the word [before] ends with (space or punctuation), or null to leave it alone. */
    fun autocorrect(before: CharSequence): Fix? {
        val typed = trailingWord(before)
        if (typed == "i" || typed in setOf("i'm", "i'll", "i've", "i'd")) return Fix(typed, typed.replaceFirstChar { it.uppercaseChar() })   // always capital I
        if (typed.length < 2) return null
        val low = typed.lowercase()
        if (isKnownWord(low)) return null
        val (u, v) = context(before)
        val sentStart = atSentenceStart(before, typed.length)
        COMMON_CONTRACTIONS[low]?.let { return Fix(typed, shown(lm.id(it), typed, sentStart)) }
        if (!eligibleForCorrection(typed, sentStart)) return null
        val best = decide(typed, rankCorrections(low, u, v, 3), sentStart) ?: return null
        return Fix(typed, shown(best.id, typed, sentStart))
    }

    companion object {
        @JvmField var LM_WEIGHT = 0.65f          // how much the word's likelihood in context counts versus the typing-error cost
        @JvmField var UNKNOWN_BASE = 8f             // bits: an unknown word is rare ...
        @JvmField var UNKNOWN_PER_LETTER = 2.4f     // ... and each of its letters makes a genuine unknown word less likely
        const val CAPITALISED_BONUS = 4f        // a capital at the start of a sentence is a weak hint of a name
        const val INFLECTION_BONUS = 8f
        const val DISPLAY_SLACK = 6f            // show suggestions that are almost good enough to apply automatically
        @JvmField var MARGIN = 1.5f          // how much better than "leave as typed" a fix must score
        @JvmField var AMBIGUITY = 1.0f       // how much better than the runner-up
        private val OFFENSIVE = setOf("fuck", "fucked", "fucking", "fucker", "fuckers", "fucks", "shit", "shitty", "shits", "bitch", "bitches", "bastard", "asshole", "assholes",
            "dick", "dicks", "cock", "cocks", "pussy", "cunt", "whore", "slut", "sluts", "nigger", "nigga", "niggas", "faggot", "fag", "retard", "retarded", "bullshit", "motherfucker", "porn", "dildo")
        private val COMMON_CONTRACTIONS = mapOf(
            "dont" to "don't", "cant" to "can't", "im" to "i'm", "ive" to "i've", "thats" to "that's", "whats" to "what's",
            "isnt" to "isn't", "doesnt" to "doesn't", "didnt" to "didn't", "couldnt" to "couldn't", "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't", "arent" to "aren't", "wasnt" to "wasn't", "werent" to "weren't", "havent" to "haven't",
            "hasnt" to "hasn't", "youre" to "you're", "theyre" to "they're", "theres" to "there's", "wont" to "won't",
        )

        fun trailingWord(before: CharSequence): String {
            var i = before.length
            while (i > 0 && (before[i - 1].isLetter() || (before[i - 1] == '\'' && i > 1 && before[i - 2].isLetter()))) i--
            return before.substring(i)
        }
    }
}
