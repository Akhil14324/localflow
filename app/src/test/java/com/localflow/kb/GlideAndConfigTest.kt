package com.localflow.kb

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class GlideAndConfigTest {
    private val dict get() = TestLm.dict
    private val centers = Layouts.normalizedLetterCenters()

    /** A plausible finger path: polyline through key centres, corners cut (Chaikin), sampled with jitter. */
    private fun fingerPath(word: String, rnd: Random, jitter: Float = 0.18f): List<Pt> {
        var pts = ArrayList<Pt>()
        var prev = ' '
        for (c in word) { if (c != prev) pts += centers[c]!!; prev = c }
        if (pts.size < 2) pts += Pt(pts[0].x + 0.01f, pts[0].y)
        repeat(2) {
            val n = ArrayList<Pt>(); n += pts.first()
            for (i in 0 until pts.size - 1) {
                val a = pts[i]; val b = pts[i + 1]
                n += Pt(0.75f * a.x + 0.25f * b.x, 0.75f * a.y + 0.25f * b.y); n += Pt(0.25f * a.x + 0.75f * b.x, 0.25f * a.y + 0.75f * b.y)
            }
            n += pts.last(); pts = n
        }
        val dense = GlideDecoder.resample(pts, 80)
        return dense.map { Pt(it.x + (rnd.nextFloat() - 0.5f) * 2 * jitter, it.y + (rnd.nextFloat() - 0.5f) * 2 * jitter) }
    }

    @Test fun glideAccuracyOnCommonWords() {
        val words = "hello world people because thanks tomorrow message friend morning please about would there which think going where should phone coming something together before little really night house years great right again".split(" ")
        val rnd = Random(7)
        var top1 = 0; var top3 = 0
        val misses = ArrayList<String>()
        for (w in words) {
            val got = GlideDecoder(dict).decode(fingerPath(w, rnd), centers, 1f, 3)
            if (got.firstOrNull() == w) top1++
            if (w in got) top3++ else misses += "$w->$got"
        }
        println("glide top1=$top1/${words.size} top3=$top3/${words.size} misses=$misses")
        assertTrue("top-3 accuracy too low: $top3/${words.size} $misses", top3 >= words.size * 0.85)
        assertTrue("top-1 accuracy too low: $top1/${words.size}", top1 >= words.size * 0.6)
    }

    @Test fun glideRejectsTinyMovement() = assertTrue(GlideDecoder(dict).decode(listOf(Pt(1f, 1f), Pt(1.1f, 1f)), centers, 1f).isEmpty())
    @Test fun glideEmptyPath() = assertTrue(GlideDecoder(dict).decode(emptyList(), centers, 1f).isEmpty())

    @Test fun resampleKeepsEndpoints() {
        val r = GlideDecoder.resample(listOf(Pt(0f, 0f), Pt(10f, 0f)), 5)
        assertEquals(5, r.size); assertEquals(0f, r.first().x, 1e-4f); assertEquals(10f, r.last().x, 1e-4f); assertEquals(5f, r[2].x, 1e-3f)
    }

    // ---- dictionary / suggestions ----------------------------------------------------------------------
    @Test fun completeIsFrequencyOrdered() {
        val d = WordDictionary(listOf("the", "they", "them", "then", "apple"))
        assertEquals(listOf("they", "them"), d.complete("the", 2))
    }
    @Test fun completeEmptyPrefix() = assertTrue(WordDictionary(listOf("a")).complete("", 3).isEmpty())
    @Test fun realDictionaryCompletes() = assertTrue(dict.complete("beaut", 3).any { it.startsWith("beaut") })
    @Test fun glideWordsAreLowercaseLetters() = assertTrue(dict.words.all { w -> w.all { it in 'a'..'z' } && w.length >= 2 })
    @Test fun currentWordExtraction() {
        assertEquals("hel", Suggest.currentWord("say hel"))
        assertEquals("", Suggest.currentWord("say hello "))
        assertEquals("don't", Suggest.currentWord("I don't"))
    }
    @Test fun adaptCase() {
        assertEquals("Hello", Suggest.adaptCase("He", "hello")); assertEquals("HELLO", Suggest.adaptCase("HE", "hello")); assertEquals("hello", Suggest.adaptCase("he", "hello"))
    }
    @Test fun suggestionsIncludeTypedWord() {
        val s = Suggest.forWord(dict, "hel"); assertEquals("hel", s[0]); assertTrue(s.size in 2..3)
    }

    // ---- config ---------------------------------------------------------------------------------------
    @Test fun configRoundTrip() {
        val c = KbConfig(themeName = "ocean", heightPct = 120, cornerDp = 3, font = "mono", numberRow = false, spaceLabel = "Hi there", glide = false, cursorDp = 22, oneHanded = "left")
        assertEquals(c, KbConfig.decode(c.encode()))
    }
    @Test fun configDefaultsOnGarbage() { assertEquals(KbConfig(), KbConfig.decode(null)); assertEquals(KbConfig(), KbConfig.decode("???\nnonsense")) }
    @Test fun configClampsValues() {
        val c = KbConfig.decode("heightPct=9999\ncornerDp=-5\nhapticMs=0\noneHanded=sideways\ntheme=nope")
        assertEquals(150, c.heightPct); assertEquals(0, c.cornerDp); assertEquals(3, c.hapticMs); assertEquals("off", c.oneHanded); assertEquals("midnight", c.themeName)
    }
    @Test fun customColorSwitchesToCustomTheme() {
        val c = KbConfig().withColor(1, 0xFF123456.toInt())
        assertEquals("custom", c.themeName); assertEquals(0xFF123456.toInt(), c.theme.key)
        assertEquals(c, KbConfig.decode(c.encode()))
    }
    @Test fun allPresetsHaveTwelveColours() = Themes.all.forEach { assertEquals(12, it.toList().size) }
    @Test fun midnightIsPureBlack() = assertEquals(0xFF000000.toInt(), Themes.byName("midnight").background)

    // ---- layouts --------------------------------------------------------------------------------------
    @Test fun letterRowsSumToTen() {
        for (cfg in listOf(KbConfig(), KbConfig(numberRow = false), KbConfig(bottomMic = false, bottomGlobe = false)))
            for (page in listOf(Layouts.letterPage(cfg), Layouts.symbolsPage1(cfg), Layouts.symbolsPage2(cfg)))
                page.forEach { row -> assertEquals(10.0, row.sumOf { it.weight.toDouble() }, 1e-3) }
    }
    @Test fun allLettersPresent() {
        val letters = Layouts.letterPage(KbConfig()).flatten().filter { it.kind == KeyKind.CHAR }.map { it.label }.toSet()
        for (c in 'a'..'z') assertTrue("missing $c", c.toString() in letters)
    }
}
