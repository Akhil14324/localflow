package com.localflow.kb

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

data class Pt(val x: Float, val y: Float)

/** Word list ordered by frequency (most common first), all lowercase. */
class WordDictionary(val words: List<String>) {
    private val rank = HashMap<String, Int>().also { m -> words.forEachIndexed { i, w -> m.putIfAbsent(w, i) } }
    private val byFirst: Map<Char, List<String>> = words.groupBy { it[0] }

    fun rankOf(w: String): Int = rank[w] ?: Int.MAX_VALUE
    fun contains(w: String) = rank.containsKey(w)
    fun startingWith(c: Char): List<String> = byFirst[c] ?: emptyList()

    /** Most frequent words that start with [prefix] and are longer than it. */
    fun complete(prefix: String, max: Int): List<String> {
        if (prefix.isEmpty()) return emptyList()
        val out = ArrayList<String>(max)
        for (w in startingWith(prefix[0])) {
            if (w.length > prefix.length && w.startsWith(prefix)) { out += w; if (out.size >= max) break }
        }
        return out
    }

    companion object {
        fun parse(lines: Sequence<String>) = WordDictionary(
            lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it.all { c -> c in 'a'..'z' } }.toList()
        )
    }
}

/** Shape-matching glide ("swipe") decoder: compares the finger path with the ideal path through each candidate word's keys. */
class GlideDecoder(private val dict: WordDictionary) {

    /** [ctx] (optional) returns log2 P(word | previous words); it replaces the plain frequency prior. [exclude] words are never returned. */
    fun decode(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, max: Int = 3, ctx: ((String) -> Float)? = null, exclude: (String) -> Boolean = { false }): List<String> {
        if (path.size < 2 || centers.isEmpty() || keyW <= 0f) return emptyList()
        val userLen = length(path)
        if (userLen < keyW * 0.8f) return emptyList()
        val user = resample(path, N)
        val start = path.first(); val end = path.last()
        val near = 1.6f * keyW
        val startKeys = centers.filter { dist(it.value, start) <= near }.keys
        val endKeys = centers.filter { dist(it.value, end) <= near }.keys
        if (startKeys.isEmpty() || endKeys.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<String, Float>>()
        for (c in startKeys) for (w in dict.startingWith(c)) {
            if (w.length < 2 || w.length > 18 || w.last() !in endKeys || exclude(w)) continue
            val poly = ArrayList<Pt>(w.length)
            var prev = ' '
            var ok = true
            for (ch in w) { if (ch == prev) continue; val p = centers[ch]; if (p == null) { ok = false; break }; poly += p; prev = ch }
            if (!ok || poly.size < 2) continue
            val tLen = length(poly)
            if (tLen < 1e-3f) continue
            val tmpl = resample(poly, N)
            var sum = 0f
            for (i in 0 until N) sum += dist(user[i], tmpl[i])
            val shape = sum / N / keyW
            // the first and last letters matter most: penalise a template that ends/starts away from the finger
            val ends = (dist(user[0], tmpl[0]) + dist(user[N - 1], tmpl[N - 1])) / keyW
            val lenPenalty = abs(ln((userLen / tLen).coerceIn(0.2f, 5f)))
            val prior = if (ctx != null) -0.07f * ctx(w).coerceAtLeast(-30f) else 0.10f * ln(dict.rankOf(w).toFloat() + 2f)
            scored += w to (shape + 0.5f * ends + 0.6f * lenPenalty + prior)
        }
        scored.sortBy { it.second }
        if (scored.isEmpty() || scored[0].second > 3.0f) return emptyList()
        return scored.take(max).map { it.first }
    }

    companion object {
        private const val N = 40
        fun dist(a: Pt, b: Pt): Float { val dx = a.x - b.x; val dy = a.y - b.y; return sqrt(dx * dx + dy * dy) }
        fun length(p: List<Pt>): Float { var s = 0f; for (i in 1 until p.size) s += dist(p[i - 1], p[i]); return s }

        /** Resamples a polyline to [n] points evenly spaced by arc length. */
        fun resample(p: List<Pt>, n: Int): List<Pt> {
            val total = length(p)
            if (total <= 0f) return List(n) { p[0] }
            val out = ArrayList<Pt>(n)
            val step = total / (n - 1)
            var acc = 0f; var i = 1; var cur = p[0]; out += cur
            var segStart = p[0]
            while (out.size < n - 1 && i < p.size) {
                val seg = dist(segStart, p[i])
                if (acc + seg >= step && seg > 0f) {
                    val t = (step - acc) / seg
                    cur = Pt(segStart.x + (p[i].x - segStart.x) * t, segStart.y + (p[i].y - segStart.y) * t)
                    out += cur; segStart = cur; acc = 0f
                } else { acc += seg; segStart = p[i]; i++ }
            }
            while (out.size < n) out += p.last()
            return out
        }
    }
}

/** Small text helpers for the suggestion strip. */
object Suggest {
    /** The word fragment right before the cursor (letters and apostrophes), or "". */
    fun currentWord(before: CharSequence): String {
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        return before.substring(i)
    }

    /** Applies the capitalisation of [typed] to [suggestion]. */
    fun adaptCase(typed: String, suggestion: String): String = when {
        typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> suggestion.uppercase()
        typed.isNotEmpty() && typed[0].isUpperCase() -> suggestion.replaceFirstChar { it.uppercaseChar() }
        else -> suggestion
    }

    fun forWord(dict: WordDictionary, typed: String): List<String> {
        if (typed.isEmpty()) return emptyList()
        val low = typed.lowercase()
        val comps = dict.complete(low, 3).map { adaptCase(typed, it) }
        val out = LinkedHashSet<String>()
        out += typed
        out.addAll(comps)
        return out.take(3)
    }
}
