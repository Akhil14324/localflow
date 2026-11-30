package com.localflow.text

/**
 * Rule-based cleanup of Whisper output (M5). Pure Kotlin, no Android dependencies.
 *
 * Pipeline: trim/collapse -> strip non-speech tags -> remove fillers -> spoken commands
 *           -> capitalise at sentence start -> custom dictionary -> final trim.
 */
class PostProcessor(private val options: Options = Options()) {

    data class Options(
        val removeFillers: Boolean = true,
        val removeYouKnow: Boolean = false,
        val spokenCommands: Boolean = false,
        val dictionary: List<Pair<String, String>> = emptyList(),
        /** Whisper ends every phrase with a full stop; keep it only if the user asked for that. */
        val keepFinalPeriod: Boolean = true,
        /** Words whose capital letter must survive mid-sentence (names, "I", places...). Receives the lower-case word. */
        val isProperNoun: (String) -> Boolean = { false },
    )

    /** @param textBefore text before the cursor (null/empty = start of field). */
    fun process(raw: String, textBefore: CharSequence? = null): String {
        var t = collapse(raw)
        t = stripArtifacts(t)
        if (options.removeFillers) t = removeFillers(t)
        t = collapse(t)
        if (options.spokenCommands) t = applyCommands(t)
        if (!options.keepFinalPeriod) t = dropFinalPeriod(t)
        t = fixCase(t, textBefore)
        t = applyDictionary(t)
        return t.trim(' ', '\t')
    }

    // ---- step 1 -------------------------------------------------------------------------------
    private fun collapse(s: String) = s.replace(Regex("\\s+"), " ").trim()

    // ---- step 3 -------------------------------------------------------------------------------
    private fun stripArtifacts(s: String): String {
        var t = s.replace(Regex("\\[[^\\]]*\\]"), " ")                       // [BLANK_AUDIO], [Music], [ Silence ]
        t = t.replace(Regex("\\(([^)]*)\\)")) { m ->                          // (music) (applause) (laughs)
            if (NON_SPEECH.matches(m.groupValues[1].trim())) " " else m.value
        }
        t = t.replace(Regex("\\*([^*]*)\\*")) { m ->                          // *music*
            if (NON_SPEECH.matches(m.groupValues[1].trim())) " " else m.value
        }
        t = t.replace(Regex("[♪♫♬]+"), " ")
        return collapse(t)
    }

    // ---- step 2 -------------------------------------------------------------------------------
    private fun removeFillers(s: String): String {
        val words = StringBuilder("u+m+|u+h+|uhm+|erm+|hm+|uh-huh|mhm+")
        if (options.removeYouKnow) words.append("|you know")
        // Filler plus its trailing comma/period. A marker is left when the filler opened a sentence,
        // so the next word can be re-capitalised ("Yes. Um, no" -> "Yes. No").
        val re = Regex("(?<![\\p{L}\\p{N}'-])(?:$words)(?![\\p{L}\\p{N}'-])[,.]?", RegexOption.IGNORE_CASE)
        var out = StringBuilder()
        var last = 0
        for (m in re.findAll(s)) {
            out.append(s, last, m.range.first)
            val before = out.toString().trimEnd()
            val atStart = before.isEmpty() || before.last() in ".!?"
            if (atStart) out.append(MARK)
            last = m.range.last + 1
        }
        out.append(s, last, s.length)
        var t = out.toString()
        t = t.replace(Regex("$MARK\\s*(\\p{L})")) { it.groupValues[1].uppercase() }
        t = t.replace(MARK.toString(), "")
        // tidy punctuation orphaned by removal: "so , I" -> "so, I", ", ," -> ","
        t = t.replace(Regex("\\s+([,.!?])"), "$1").replace(Regex(",\\s*,+"), ",").replace(Regex("^[,.]\\s*"), "")
        return collapse(t)
    }

    // ---- step 4 -------------------------------------------------------------------------------
    private fun applyCommands(s: String): String {
        var t = s
        val pre = "[,.]?"        // whisper often punctuates around spoken command words
        t = t.replace(Regex("\\s*\\bnew\\s+paragraph\\b$pre\\s*", RegexOption.IGNORE_CASE), "\n\n")
        t = t.replace(Regex("\\s*\\bnew\\s*line\\b$pre\\s*", RegexOption.IGNORE_CASE), "\n")
        t = t.replace(Regex("[,.]?\\s*\\b(?:period|full\\s+stop)\\b[,.]?", RegexOption.IGNORE_CASE), ".")
        t = t.replace(Regex("[,.]?\\s*\\bcomma\\b[,.]?", RegexOption.IGNORE_CASE), ",")
        t = t.replace(Regex("[,.?]?\\s*\\bquestion\\s+mark\\b[,.?]?", RegexOption.IGNORE_CASE), "?")
        // punctuation attaches to the previous word, a space follows if text continues on the same line
        t = t.replace(Regex("\\s+([.,?])"), "$1")
        t = t.replace(Regex("([.,?])(?=[\\p{L}\\p{N}])"), "$1 ")
        // capitalise after commands that end a sentence / start a line
        t = t.replace(Regex("([.?]\\s+|\\n+)(\\p{Ll})")) { it.groupValues[1] + it.groupValues[2].uppercase() }
        return t.trim(' ', '\t')
    }

    // ---- step 5 -------------------------------------------------------------------------------
    /** Whisper always starts with a capital and ends with a full stop. Keep the capital only where a keyboard would put one. */
    private fun dropFinalPeriod(s: String): String =
        if (s.endsWith(".") && !s.endsWith("..") && !s.endsWith("...")) s.dropLast(1).trimEnd() else s

    private fun fixCase(s: String, before: CharSequence?): String {
        if (s.isEmpty()) return s
        val i = s.indexOfFirst { it.isLetter() }
        if (i < 0 || s.substring(0, i).any { it.isLetterOrDigit() }) return s
        return if (atSentenceStart(before)) s.substring(0, i) + s[i].uppercaseChar() + s.substring(i + 1)
        else lowerFirstWord(s, i)
    }

    /** Mid-sentence: "To the market" -> "to the market", but keep "I", "I'm", acronyms and proper nouns. */
    private fun lowerFirstWord(s: String, i: Int): String {
        var j = i
        while (j < s.length && (s[j].isLetter() || (s[j] == '\'' && j + 1 < s.length && s[j + 1].isLetter()))) j++
        val word = s.substring(i, j)
        if (word == "I" || word.startsWith("I'")) return s
        if (word.length > 1 && word.all { it.isUpperCase() }) return s                 // acronym
        if (word.length > 1 && word.drop(1).any { it.isUpperCase() }) return s         // iPhone, McDonald
        if (options.isProperNoun(word.lowercase())) return s
        return s.substring(0, i) + word[0].lowercaseChar() + s.substring(i + 1)
    }

    // ---- step 6 -------------------------------------------------------------------------------
    private fun applyDictionary(s: String): String {
        var t = s
        for ((from, to) in options.dictionary) {
            if (from.isBlank()) continue
            val re = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(from.trim()) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            t = t.replace(re) { to }
        }
        return t
    }

    companion object {
        private const val MARK = '\u0001'
        private val NON_SPEECH = Regex(
            "(?i)(music|musical|applause|laughter|laughs|laughing|silence|noise|sighs|coughs|coughing|" +
                "cheering|clapping|inaudible|blank_audio|background noise|static|beep|bleep|sound|sounds|crowd|singing)"
        )

        fun atSentenceStart(before: CharSequence?): Boolean {
            if (before.isNullOrEmpty()) return true
            val t = before.toString().trimEnd(' ', '\t')
            if (t.isEmpty()) return true
            if (t.endsWith("\n")) return true
            return t.last() in ".!?"
        }

        /** True when a space must be inserted before [text] so it does not glue to the previous word. */
        fun needsLeadingSpace(before: CharSequence?, text: String): Boolean {
            if (text.isEmpty() || before.isNullOrEmpty()) return false
            val last = before.last()
            if (last.isWhitespace() || last == '(' || last == '[') return false
            val first = text.first()
            if (first.isWhitespace() || first in ",.;:!?)]") return false
            return true
        }

        /** Parses lines of "spoken=>written". Blank lines and malformed lines are ignored. */
        fun parseDictionary(raw: String): List<Pair<String, String>> =
            raw.lineSequence().mapNotNull { line ->
                val i = line.indexOf("=>")
                if (i <= 0) null else line.substring(0, i).trim().takeIf { it.isNotEmpty() }
                    ?.let { it to line.substring(i + 2).trim() }
            }.toList()
    }
}
