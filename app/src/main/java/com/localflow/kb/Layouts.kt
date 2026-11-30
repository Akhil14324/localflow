package com.localflow.kb

enum class KeyKind { CHAR, SHIFT, BACKSPACE, SPACE, ENTER, SYMBOLS, ABC, MORE, GLOBE, MIC, SPACER }

data class KeyDef(
    val label: String, val kind: KeyKind = KeyKind.CHAR, val weight: Float = 1f,
    val hint: String? = null, val alts: String = "", val text: String = label,
)

/** Key layouts. Weights per row sum to 10 so key width = rowWidth / 10 * weight. */
object Layouts {
    private val ALTS = mapOf(
        'a' to "àáâäæãåā", 'e' to "èéêëēėę", 'i' to "îïíīįì", 'o' to "ôöòóœøōõ", 'u' to "ûüùúū",
        'c' to "çćč", 'n' to "ñń", 's' to "ßśš", 'y' to "ýÿ", 'z' to "žźż", 'l' to "ł", 'd' to "ð",
    )
    private const val TOP = "qwertyuiop"
    private const val MID = "asdfghjkl"
    private const val BOT = "zxcvbnm"
    private val DIGIT_ALTS = mapOf('1' to "¹½⅓¼", '2' to "²⅔", '3' to "³¾", '4' to "⁴", '5' to "⁵", '6' to "⁶", '7' to "⁷", '8' to "⁸", '9' to "⁹", '0' to "⁰ⁿ°")

    private fun letter(c: Char, hint: String? = null) = KeyDef(c.toString(), KeyKind.CHAR, 1f, hint, ALTS[c] ?: "")

    val numberRow = "1234567890".map { KeyDef(it.toString(), KeyKind.CHAR, 1f, null, DIGIT_ALTS[it] ?: "") }

    fun letterPage(cfg: KbConfig): List<List<KeyDef>> {
        val rows = mutableListOf<List<KeyDef>>()
        if (cfg.numberRow) rows += numberRow
        rows += TOP.mapIndexed { i, c -> letter(c, if (!cfg.numberRow) "1234567890"[i].toString() else null) }
        rows += listOf(KeyDef("", KeyKind.SPACER, 0.5f)) + MID.map { letter(it) } + KeyDef("", KeyKind.SPACER, 0.5f)
        rows += listOf(KeyDef("shift", KeyKind.SHIFT, 1.5f)) + BOT.map { letter(it) } + KeyDef("del", KeyKind.BACKSPACE, 1.5f)
        rows += bottomRow(cfg, symbolsLabel = "?123", symbolsKind = KeyKind.SYMBOLS)
        return rows
    }

    private fun bottomRow(cfg: KbConfig, symbolsLabel: String, symbolsKind: KeyKind): List<KeyDef> {
        val keys = mutableListOf(KeyDef(symbolsLabel, symbolsKind, 1.4f), KeyDef(",", KeyKind.CHAR, 1f, null, ",;"))
        if (cfg.bottomGlobe) keys += KeyDef("globe", KeyKind.GLOBE, 1f)
        if (cfg.bottomMic) keys += KeyDef("mic", KeyKind.MIC, 1f)
        val used = keys.sumOf { it.weight.toDouble() } + 1.0 + 1.5
        keys += KeyDef(cfg.spaceLabel, KeyKind.SPACE, (10.0 - used).toFloat())
        keys += KeyDef(".", KeyKind.CHAR, 1f, null, "!.?")   // long-press: ! on the left, . in the middle, ? on the right
        keys += KeyDef("enter", KeyKind.ENTER, 1.5f)
        return keys
    }

    private fun sym(s: String, alts: Map<Char, String> = emptyMap()) = s.map { KeyDef(it.toString(), KeyKind.CHAR, 1f, null, alts[it] ?: "") }

    fun symbolsPage1(cfg: KbConfig): List<List<KeyDef>> = listOf(
        numberRow,
        sym("@#$%&-+()/", mapOf('$' to "€£¥¢₹", '-' to "–—•", '&' to "§", '%' to "‰")),
        listOf(KeyDef("=\\<", KeyKind.MORE, 1.5f)) + sym("*\"':;!?", mapOf('"' to "“”„«»", '\'' to "‘’‚", '!' to "¡", '?' to "¿")) + KeyDef("del", KeyKind.BACKSPACE, 1.5f),
        bottomRow(cfg, "ABC", KeyKind.ABC),
    )

    fun symbolsPage2(cfg: KbConfig): List<List<KeyDef>> = listOf(
        sym("~`|•√π÷×¶∆"),
        sym("£¢€¥^°={}\\"),
        listOf(KeyDef("?123", KeyKind.MORE, 1.5f)) + sym("%©®™✓[]<>") .take(7) + KeyDef("del", KeyKind.BACKSPACE, 1.5f),
        bottomRow(cfg, "ABC", KeyKind.ABC),
    )

    /** Letter-key centres in key-width units for the 3 letter rows (no number row). Used by tests and as a reference. */
    fun normalizedLetterCenters(): Map<Char, Pt> {
        val m = HashMap<Char, Pt>()
        TOP.forEachIndexed { i, c -> m[c] = Pt(i + 0.5f, 0.5f) }
        MID.forEachIndexed { i, c -> m[c] = Pt(i + 1.0f, 1.5f) }
        BOT.forEachIndexed { i, c -> m[c] = Pt(i + 2.0f, 2.5f) }
        return m
    }
}
