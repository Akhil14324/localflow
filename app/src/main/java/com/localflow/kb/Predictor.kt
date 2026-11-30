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
        val known = lm.contains(low) || isKnownUserWord(low)
        val fix = if (!known) correction(partial, before, u, v, sentStart) else null
        val literal = Sug("\u201C$partial\u201D", Sug.Kind.LITERAL, partial)
        val ranked = ArrayList<Sug>(3)
        val skip = HashSet<String>().also { it += low }
        if (fix != null) { ranked += Sug(fix.replacement, Sug.Kind.CORRECTION); skip += fix.replacement.lowercase() }
        for (w in userCompletions(low)) if (skip.add(w) && ranked.size < 2) ranked += Sug(w, Sug.Kind.COMPLETION)
        for (c in lm.complete(low, u, v, 8)) {
            if (blocked(c.id)) continue
            val s = shown(c.id, partial, sentStart)
            if (skip.add(s.lowercase()) && ranked.size < 3) ranked += Sug(s, Sug.Kind.COMPLETION)
        }
        if (fix != null) {
            // [typed word in quotes] [correction] [next best]
            val items = listOf(literal, ranked[0]) + ranked.drop(1).take(1)
            return Strip(items, 1)
        }
        if (!known) {
            // unknown word: show it literally in the centre so it is clear what a space will keep
            val others = ranked.take(2)
            val items = if (others.isEmpty()) listOf(literal) else listOf(others[0], literal) + others.drop(1)
            return Strip(items, items.indexOf(literal))
        }
        val items = ArrayList<Sug>(3)
        items += Sug(partial, Sug.Kind.LITERAL, partial)       // the (known) word as typed, so the user can keep it
        items += ranked.take(2)
        val (arranged, p) = arrange(items)
        return Strip(arranged, p)
    }

    /** The correction to apply when the user finishes the word [typed] (space or punctuation), or null to leave it alone. */
    fun autocorrect(before: CharSequence): Fix? {
        val typed = trailingWord(before)
        if (typed.length < 2) return null
        val low = typed.lowercase()
        if (lm.contains(low) || isKnownUserWord(low)) return null
        val (u, v) = context(before)
        return correction(typed, before, u, v, atSentenceStart(before, typed.length))
    }

    private fun correction(typed: String, before: CharSequence, u: Int, v: Int, sentStart: Boolean): Fix? {
        if (typed.length < 3 || typed.any { it.isDigit() }) return null
        if (typed.length > 1 && typed.all { it.isUpperCase() }) return null                 // acronyms
        val low = typed.lowercase()
        COMMON_CONTRACTIONS[low]?.let { return Fix(typed, shown(lm.id(it), typed, sentStart).let { s -> if (it == "i'm" || it.startsWith("i'")) s else s }) }
        val capitalised = typed[0].isUpperCase() && !sentStart                                  // mid-sentence capital = probably a name
        if (capitalised) return null
        val typedScore = if (typed[0].isUpperCase()) UNKNOWN_CAPITALISED else UNKNOWN_WORD
        var best = -1; var bestS = -1e9f; var second = -1e9f
        for (id in lm.typoCandidates(low)) {
            val w = lm.word(id)
            if (w.length < 3) continue
            val c = ErrorModel.cost(low, w); if (c >= 14f) continue
            val s = lm.logP(u, v, id) - c
            if (s > bestS) { second = bestS; bestS = s; best = id } else if (s > second) second = s
        }
        if (best <= 0) return null
        if (bestS < typedScore + MARGIN) return null
        if (bestS - second < AMBIGUITY) return null
        return Fix(typed, shown(best, typed, sentStart))
    }

    companion object {
        const val UNKNOWN_WORD = -22f
        const val UNKNOWN_CAPITALISED = -13f
        @JvmField var MARGIN = 1.0f          // how much better than "leave as typed" a fix must score
        @JvmField var AMBIGUITY = 1.5f       // how much better than the runner-up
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
