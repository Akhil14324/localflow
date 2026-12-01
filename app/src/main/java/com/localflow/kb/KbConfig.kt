package com.localflow.kb

/** All colours of a keyboard theme, as ARGB ints. */
data class KbTheme(
    val name: String, val label: String,
    val background: Int, val key: Int, val keyPressed: Int, val special: Int, val accent: Int,
    val keyText: Int, val specialText: Int, val hint: Int, val suggestionText: Int,
    val trail: Int, val popup: Int, val popupText: Int,
) {
    fun toList() = listOf(background, key, keyPressed, special, accent, keyText, specialText, hint, suggestionText, trail, popup, popupText)

    companion object {
        val COLOR_LABELS = listOf("Keyboard background", "Key", "Key (pressed)", "Special key (shift, delete...)", "Action key (enter)",
            "Key text", "Special key text/icons", "Small hint text", "Suggestion text", "Glide trail", "Popup background", "Popup text")
        fun fromList(name: String, label: String, c: List<Int>) = KbTheme(name, label, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8], c[9], c[10], c[11])
    }
}

object Themes {
    private fun t(n: String, l: String, bg: Long, key: Long, pr: Long, sp: Long, ac: Long, tx: Long, hint: Long, trail: Long, pop: Long) =
        KbTheme(n, l, bg.toInt(), key.toInt(), pr.toInt(), sp.toInt(), ac.toInt(), tx.toInt(), tx.toInt(), hint.toInt(), tx.toInt(), trail.toInt(), pop.toInt(), tx.toInt())

    val all = listOf(
        t("midnight", "Midnight (pure black)", 0xFF000000, 0xFF1A1A1A, 0xFF3A3A3A, 0xFF0F0F0F, 0xFF3B82F6, 0xFFFFFFFF, 0xFF8A8A8A, 0xFF3B82F6, 0xFF2A2A2A),
        t("graphite", "Graphite", 0xFF1B1D21, 0xFF2D3036, 0xFF454A52, 0xFF23262B, 0xFF4ADE80, 0xFFF1F5F9, 0xFF94A3B8, 0xFF4ADE80, 0xFF3A3F47),
        t("ocean", "Ocean", 0xFF0A1628, 0xFF14263F, 0xFF21406A, 0xFF0E1D33, 0xFF38BDF8, 0xFFE0F2FE, 0xFF7AA2C7, 0xFF38BDF8, 0xFF1D3557),
        t("purple", "Purple night", 0xFF120B1F, 0xFF241838, 0xFF3C2A5C, 0xFF1A1129, 0xFFA78BFA, 0xFFF3E8FF, 0xFF9F8FBF, 0xFFA78BFA, 0xFF33224F),
        t("forest", "Forest", 0xFF07140E, 0xFF12261B, 0xFF1F4130, 0xFF0C1C13, 0xFF22C55E, 0xFFE8FFEF, 0xFF7FAF92, 0xFF22C55E, 0xFF1B3A2A),
        t("rose", "Rose dark", 0xFF1A0A10, 0xFF2D141E, 0xFF4A2433, 0xFF220F17, 0xFFFB7185, 0xFFFFE4EA, 0xFFB88A97, 0xFFFB7185, 0xFF3D1B28),
        t("light", "Light", 0xFFE8EAEE, 0xFFFFFFFF, 0xFFD0D4DB, 0xFFCDD1D8, 0xFF2563EB, 0xFF111827, 0xFF6B7280, 0xFF2563EB, 0xFFFFFFFF),
    )
    fun byName(n: String) = all.firstOrNull { it.name == n } ?: all[0]
}

/** Every user-tunable setting of the typing keyboard. Serialised as simple key=value lines (see [encode]/[decode]). */
data class KbConfig(
    val themeName: String = "midnight",
    val customColors: List<Int> = Themes.all[0].toList(),
    // size & shape
    val heightPct: Int = 100, val bottomPadDp: Int = 10, val oneHanded: String = "off",
    val keyGapDp: Int = 4, val rowGapDp: Int = 6, val cornerDp: Int = 10, val borderDp: Int = 0,
    val fontPct: Int = 100, val font: String = "sans",
    // content
    val numberRow: Boolean = true, val hints: Boolean = true, val uppercaseLabels: Boolean = false,
    val keyPreview: Boolean = true, val spaceLabel: String = "LocalFlow",
    val bottomGlobe: Boolean = true, val bottomMic: Boolean = true,
    val toolbarEdit: Boolean = true, val toolbarVoice: Boolean = true, val toolbarSettings: Boolean = true,
    // feel
    val haptic: Boolean = true, val hapticMs: Int = 12, val sound: Boolean = false, val soundVol: Int = 50, val longPressMs: Int = 350,
    // typing behaviour
    val autoCap: Boolean = true, val doubleSpacePeriod: Boolean = true, val suggestions: Boolean = true,
    val autocorrect: Boolean = true, val nextWord: Boolean = true, val blockOffensive: Boolean = true,
    val clipChip: Boolean = true,            // show freshly copied text / screenshots in the suggestion bar
    val screenshotChip: Boolean = true,      // include new screenshots (needs photo access)
    val capEveryWord: Boolean = false,       // obey apps that ask for a capital on every word (names, titles); off = capitals only at sentence starts
    // glide
    val glide: Boolean = true, val trail: Boolean = true, val trailDp: Int = 6, val glideSpace: Boolean = true,
    // space bar
    val spaceCursor: Boolean = true, val cursorDp: Int = 16,
    val ver: Int = 2,
) {
    val theme: KbTheme
        get() = if (themeName == "custom") KbTheme.fromList("custom", "Custom", customColors.padTo12()) else Themes.byName(themeName)

    private fun List<Int>.padTo12() = if (size >= 12) this else this + List(12 - size) { 0xFF000000.toInt() }

    /** Returns a copy with one theme colour changed; switches to the "custom" theme. */
    fun withColor(index: Int, argb: Int): KbConfig {
        val c = theme.toList().toMutableList(); c[index] = argb
        return copy(themeName = "custom", customColors = c)
    }

    fun encode(): String = buildString {
        fun p(k: String, v: Any) { append(k).append('=').append(v).append('\n') }
        p("theme", themeName); p("custom", customColors.joinToString(",") { Integer.toHexString(it) })
        p("heightPct", heightPct); p("bottomPadDp", bottomPadDp); p("oneHanded", oneHanded)
        p("keyGapDp", keyGapDp); p("rowGapDp", rowGapDp); p("cornerDp", cornerDp); p("borderDp", borderDp)
        p("fontPct", fontPct); p("font", font)
        p("numberRow", numberRow); p("hints", hints); p("uppercaseLabels", uppercaseLabels); p("keyPreview", keyPreview)
        p("spaceLabel", spaceLabel.replace("\n", " ")); p("bottomGlobe", bottomGlobe); p("bottomMic", bottomMic)
        p("toolbarEdit", toolbarEdit); p("toolbarVoice", toolbarVoice); p("toolbarSettings", toolbarSettings)
        p("haptic", haptic); p("hapticMs", hapticMs); p("sound", sound); p("soundVol", soundVol); p("longPressMs", longPressMs)
        p("autoCap", autoCap); p("doubleSpacePeriod", doubleSpacePeriod); p("suggestions", suggestions)
        p("autocorrect", autocorrect); p("nextWord", nextWord); p("blockOffensive", blockOffensive); p("capEveryWord", capEveryWord); p("clipChip", clipChip); p("screenshotChip", screenshotChip)
        p("glide", glide); p("trail", trail); p("trailDp", trailDp); p("glideSpace", glideSpace)
        p("spaceCursor", spaceCursor); p("cursorDp", cursorDp); p("ver", ver)
    }

    companion object {
        fun decode(raw: String?): KbConfig {
            val d = KbConfig()
            if (raw.isNullOrBlank()) return d
            val m = raw.lineSequence().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
            fun i(k: String, def: Int, lo: Int, hi: Int) = (m[k]?.toIntOrNull() ?: def).coerceIn(lo, hi)
            fun b(k: String, def: Boolean) = m[k]?.toBooleanStrictOrNull() ?: def
            fun s(k: String, def: String) = m[k] ?: def
            val custom = m["custom"]?.split(",")?.mapNotNull { it.trim().toLongOrNull(16)?.toInt() }?.takeIf { it.size == 12 } ?: d.customColors
            val theme = s("theme", d.themeName).let { n -> if (n == "custom" || Themes.all.any { it.name == n }) n else d.themeName }
            val old = (m["ver"]?.toIntOrNull() ?: 1) < 2          // v1 configs: take the new, roomier default for the bottom gap
            return KbConfig(
                themeName = theme, customColors = custom,
                heightPct = i("heightPct", d.heightPct, 60, 150), bottomPadDp = if (old) d.bottomPadDp else i("bottomPadDp", d.bottomPadDp, 0, 48),
                oneHanded = s("oneHanded", d.oneHanded).takeIf { it in setOf("off", "left", "right") } ?: "off",
                keyGapDp = i("keyGapDp", d.keyGapDp, 0, 12), rowGapDp = i("rowGapDp", d.rowGapDp, 0, 16),
                cornerDp = i("cornerDp", d.cornerDp, 0, 28), borderDp = i("borderDp", d.borderDp, 0, 4),
                fontPct = i("fontPct", d.fontPct, 70, 150),
                font = s("font", d.font).takeIf { it in setOf("sans", "serif", "mono", "bold") } ?: "sans",
                numberRow = b("numberRow", d.numberRow), hints = b("hints", d.hints), uppercaseLabels = b("uppercaseLabels", d.uppercaseLabels),
                keyPreview = b("keyPreview", d.keyPreview), spaceLabel = s("spaceLabel", d.spaceLabel).take(24),
                bottomGlobe = b("bottomGlobe", d.bottomGlobe), bottomMic = b("bottomMic", d.bottomMic),
                toolbarEdit = b("toolbarEdit", d.toolbarEdit), toolbarVoice = b("toolbarVoice", d.toolbarVoice),
                toolbarSettings = b("toolbarSettings", d.toolbarSettings),
                haptic = b("haptic", d.haptic), hapticMs = i("hapticMs", d.hapticMs, 3, 60), sound = b("sound", d.sound),
                soundVol = i("soundVol", d.soundVol, 5, 100), longPressMs = i("longPressMs", d.longPressMs, 150, 800),
                autoCap = b("autoCap", d.autoCap), doubleSpacePeriod = b("doubleSpacePeriod", d.doubleSpacePeriod),
                suggestions = b("suggestions", d.suggestions), autocorrect = b("autocorrect", d.autocorrect),
                nextWord = b("nextWord", d.nextWord), blockOffensive = b("blockOffensive", d.blockOffensive), capEveryWord = b("capEveryWord", d.capEveryWord), clipChip = b("clipChip", d.clipChip), screenshotChip = b("screenshotChip", d.screenshotChip),
                glide = b("glide", d.glide), trail = b("trail", d.trail), trailDp = i("trailDp", d.trailDp, 2, 14), glideSpace = b("glideSpace", d.glideSpace),
                spaceCursor = b("spaceCursor", d.spaceCursor), cursorDp = i("cursorDp", d.cursorDp, 6, 40), ver = 2,
            )
        }
    }
}
