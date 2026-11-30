package com.localflow.kb

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Measures prediction quality on held-out casual text. Prints metrics; asserts only loose floors. Skipped if the eval corpus is absent. */
class LmEvalTest {
    private val evalFile = File("src/test/resources/eval_sample.txt")
    private val lmFile = File("src/main/assets/lm.bin")
    private val keyNeighbours: Map<Char, String> = run {
        val c = Layouts.normalizedLetterCenters()
        c.mapValues { (a, p) -> c.filter { (b, q) -> b != a && (p.x - q.x) * (p.x - q.x) + (p.y - q.y) * (p.y - q.y) <= 1.35f * 1.35f }.keys.joinToString("") }
    }

    private fun typo(w: String, rnd: Random): String {
        val i = 1 + rnd.nextInt(w.length - 1)           // keep the first letter
        return when (rnd.nextInt(10)) {
            0, 1, 2 -> { val nb = keyNeighbours[w[i]] ?: return w; w.substring(0, i) + nb[rnd.nextInt(nb.length)] + w.substring(i + 1) }   // adjacent key
            3, 4 -> if (i < w.length - 1) w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2) else w.substring(0, i - 1) + w[i] + w[i - 1]   // transposition
            5, 6 -> w.substring(0, i) + w.substring(i + 1)                                                  // missing letter
            7, 8 -> w.substring(0, i) + w[i] + w.substring(i)                                              // doubled letter
            else -> { val nb = keyNeighbours[w[i]] ?: return w; w.substring(0, i) + w[i] + nb[rnd.nextInt(nb.length)] + w.substring(i + 1) }  // extra neighbour key
        }
    }

    @Test fun evaluate() {
        assumeTrue(evalFile.exists() && lmFile.exists())
        for ((m, a) in listOf(1f to 1.5f)) { Predictor.MARGIN = m; Predictor.AMBIGUITY = a; runEval("margin=$m ambiguity=$a") }
        Predictor.MARGIN = 1f; Predictor.AMBIGUITY = 1.5f
    }

    private fun runEval(tag: String) {
        println("=== $tag")
        val t0 = System.currentTimeMillis()
        val lm = lmFile.inputStream().use { LanguageModel.load(it) }
        val loadMs = System.currentTimeMillis() - t0
        val pred = Predictor(lm)
        val rnd = Random(11)
        val sentences = evalFile.readLines().flatMap { l -> l.split(Regex("(?<=[.!?])\\s+")) }
            .map { Regex("[A-Za-z]+(?:'[A-Za-z]+)?").findAll(it).toList() to it }.filter { it.first.size >= 4 }.shuffled(rnd).take(2500)

        // next word
        var nn = 0; var top1 = 0; var top3 = 0
        for ((ms, text) in sentences.take(1250)) {
            val k = 1 + rnd.nextInt(ms.size - 1)
            val target = ms[k].value.lowercase(); if (!lm.contains(target)) continue
            val before = text.substring(0, ms[k].range.first)
            val st = pred.strip(before); val s = st.items.map { it.display.lowercase() }
            nn++; if (st.items.getOrNull(st.primary)?.display?.lowercase() == target) top1++; if (target in s) top3++
        }
        // completion (2-letter prefix)
        var nc = 0; var c1 = 0; var c3 = 0
        for ((ms, text) in sentences.take(2500)) {
            val k = 1 + rnd.nextInt(ms.size - 1); val w = ms[k].value
            if (w.length < 4 || !lm.contains(w.lowercase())) continue
            val before = text.substring(0, ms[k].range.first) + w.substring(0, 2)
            val st = pred.strip(before); val s = st.items.filter { it.kind == Sug.Kind.COMPLETION }.map { it.display.lowercase() }
            nc++; if ((st.items.getOrNull(st.primary)?.takeIf { it.kind == Sug.Kind.COMPLETION } ?: st.items.firstOrNull { it.kind == Sug.Kind.COMPLETION })?.display?.lowercase() == w.lowercase()) c1++; if (w.lowercase() in s) c3++
        }
        // autocorrect on synthetic typos
        var na = 0; var fixedRight = 0; var fixedWrong = 0; var left = 0
        val wrong = ArrayList<String>(); val missed = ArrayList<String>()
        for ((ms, text) in sentences) {
            val k = 1 + rnd.nextInt(ms.size - 1); val w = ms[k].value
            if (w.length < 4 || w[0].isUpperCase() || !lm.contains(w)) continue
            val ty = typo(w, rnd); if (ty == w || lm.contains(ty)) continue
            val before = text.substring(0, ms[k].range.first) + ty
            na++
            val fix = pred.autocorrect(before)
            when { fix == null -> { left++; if (missed.size < 12) missed.add("$ty(${w})") }
                fix.replacement.lowercase() == w -> fixedRight++
                else -> { fixedWrong++; if (wrong.size < 12) wrong.add("$ty->${fix.replacement}(${w})") } }
        }
        // false positives on real out-of-vocabulary tokens (names, slang, rare words)
        var noov = 0; var changed = 0; val oovChanges = ArrayList<String>()
        for ((ms, text) in sentences) for (m in ms) {
            val w = m.value; if (w.length < 4 || lm.contains(w.lowercase()) || w.lowercase() in setOf("dont","cant","thats","whats","isnt","doesnt","didnt","couldnt","wouldnt","shouldnt","arent","wasnt","werent","havent","hasnt","youre","theyre","theres","wont")) continue
            noov++
            val fix = pred.autocorrect(text.substring(0, m.range.last + 1))
            if (fix != null) { changed++; if (oovChanges.size < 25) oovChanges.add("${w}->${fix.replacement}") }
        }
        val t1 = System.currentTimeMillis()
        var calls = 0
        for ((ms, text) in sentences.take(300)) { pred.strip(text.substring(0, ms.last().range.first) + ms.last().value.take(2)); calls++ }
        val perStripMs = (System.currentTimeMillis() - t1) / calls.toDouble()

        println("LM load ${loadMs} ms, vocab ${lm.vocabSize}, strip() avg %.2f ms".format(perStripMs))
        println("NEXTWORD n=$nn top1=%.1f%% top3=%.1f%%".format(100.0 * top1 / nn, 100.0 * top3 / nn))
        println("COMPLETE(2 letters) n=$nc top1=%.1f%% top3=%.1f%%".format(100.0 * c1 / nc, 100.0 * c3 / nc))
        println("AUTOCORRECT n=$na fixedRight=%.1f%% fixedWrong=%.1f%% leftAlone=%.1f%%".format(100.0 * fixedRight / na, 100.0 * fixedWrong / na, 100.0 * left / na))
        println("  wrong: $wrong"); println("  missed: $missed")
        assert(top3 * 100.0 / nn >= 30) { "next-word top3 too low" }
        assert(fixedRight * 100.0 / na >= 75 && fixedWrong * 100.0 / na <= 4) { "autocorrect quality dropped" }
        println("OOV tokens n=$noov changed=%.1f%%  e.g. $oovChanges".format(100.0 * changed / maxOf(1, noov)))
    }
}
