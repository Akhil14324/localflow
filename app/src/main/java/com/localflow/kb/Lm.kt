package com.localflow.kb

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.min

data class Cand(val id: Int, val score: Float)

/**
 * Word n-gram language model (trigram with stupid backoff), loaded from assets/lm.bin built by tools/lm_build.cpp.
 * All probabilities are log2. Id 0 is the sentence-start marker, words are 1..vocabSize ordered by frequency.
 */
class LanguageModel private constructor(
    val vocabSize: Int,
    private val words: Array<String>,
    private val display: HashMap<Int, String>,
    private val uniQ: ByteArray,
    private val off2: IntArray, private val next2: IntArray, private val pr2: ByteArray,
    private val keys3: LongArray, private val off3: IntArray, private val next3: IntArray, private val pr3: ByteArray,
) {
    private val idOf = HashMap<String, Int>(vocabSize * 2).also { m -> for (i in 1..vocabSize) m[words[i]] = i }
    private val alpha: IntArray = (1..vocabSize).sortedBy { words[it] }.toIntArray()
    private val sym: LongArray = buildSymIndex()

    fun id(w: String): Int = idOf[w] ?: 0
    fun word(id: Int): String = words[id]
    /** Display form with the corpus' usual capitalisation ("I", "London", "iPhone"). */
    fun display(id: Int): String = display[id] ?: words[id]
    fun contains(w: String) = idOf.containsKey(w)

    /** Plain a-z words (2+ letters) by frequency, for glide matching. */
    fun glideWords(max: Int): List<String> = (1..vocabSize).asSequence().map { words[it] }.filter { w -> w.length >= 2 && w.all { it in 'a'..'z' } }.take(max).toList()
    fun unigramLogP(id: Int): Float = -(uniQ[id - 1].toInt() and 0xFF) / 8f

    // ---- scoring ------------------------------------------------------------------------------------

    private fun find(arr: IntArray, from: Int, to: Int, x: Int): Int {
        var lo = from; var hi = to - 1
        while (lo <= hi) { val mid = (lo + hi) ushr 1; val m = arr[mid]; if (m < x) lo = mid + 1 else if (m > x) hi = mid - 1 else return mid }
        return -1
    }

    /** log2 P(w | u v) with stupid backoff. u,v = previous two word ids (0 = sentence start). */
    fun logP(u: Int, v: Int, w: Int): Float {
        if (w <= 0) return -40f
        if (v != 0) {
            val ci = Arrays.binarySearch(keys3, (u.toLong() shl 17) or v.toLong())
            if (ci >= 0) { val p = find(next3, off3[ci], off3[ci + 1], w); if (p >= 0) return -(pr3[p].toInt() and 0xFF) / 8f }
        }
        val p2 = find(next2, off2[v], off2[v + 1], w)
        if (p2 >= 0) return -(pr2[p2].toInt() and 0xFF) / 8f + BACKOFF
        return unigramLogP(w) + (if (v != 0) 2 * BACKOFF else BACKOFF)
    }

    /** Most likely next words after "u v". */
    fun next(u: Int, v: Int, k: Int): List<Cand> {
        val best = HashMap<Int, Float>()
        fun put(w: Int, s: Float) { if (w <= 0 || !usable(w)) return; val o = best[w]; if (o == null || s > o) best[w] = s }
        if (v != 0) {
            val ci = Arrays.binarySearch(keys3, (u.toLong() shl 17) or v.toLong())
            if (ci >= 0) for (p in off3[ci] until off3[ci + 1]) put(next3[p], -(pr3[p].toInt() and 0xFF) / 8f)
        }
        for (p in off2[v] until off2[v + 1]) put(next2[p], -(pr2[p].toInt() and 0xFF) / 8f + BACKOFF)
        for (w in 1..minOf(60, vocabSize)) put(w, unigramLogP(w) + (if (v != 0) 2 * BACKOFF else BACKOFF))
        return best.entries.sortedByDescending { it.value }.take(k).map { Cand(it.key, it.value) }
    }

    private fun usable(id: Int): Boolean { val w = words[id]; return w.length > 1 || w == "a" || w == "i" }

    /** Words starting with [prefix] (longer than it), best first given the context. */
    fun complete(prefix: String, u: Int, v: Int, k: Int): List<Cand> {
        if (prefix.isEmpty()) return emptyList()
        var lo = 0; var hi = alpha.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (words[alpha[mid]] < prefix) lo = mid + 1 else hi = mid }
        var end = lo
        while (end < alpha.size && words[alpha[end]].startsWith(prefix)) end++
        if (end == lo) return emptyList()
        var ids = alpha.copyOfRange(lo, end)
        if (ids.size > 400) { ids.sort(); ids = ids.copyOf(400) }
        return ids.filter { words[it].length > prefix.length && usable(it) }.map { Cand(it, logP(u, v, it)) }.sortedByDescending { it.score }.take(k)
    }

    // ---- typo candidates (deletion-neighbourhood index, SymSpell style) ------------------------------------------

    private fun h(s: CharSequence): Long = (s.toString().hashCode().toLong() and 0xFFFFFFFFL)

    private fun buildSymIndex(): LongArray {
        var n = 0
        for (i in 1..vocabSize) { val l = words[i].length; if (l in 2..16) n += 1 + (if (l >= 3) l else 0) + (if (l >= 6) l * (l - 1) / 2 else 0) }
        val out = LongArray(n); var p = 0
        val sb = StringBuilder()
        for (i in 1..vocabSize) {
            val w = words[i]; val l = w.length; if (l !in 2..16) continue
            out[p++] = (h(w) shl 32) or i.toLong()
            if (l >= 3) for (d in 0 until l) { sb.setLength(0); sb.append(w, 0, d).append(w, d + 1, l); out[p++] = (h(sb) shl 32) or i.toLong() }
            if (l >= 6) for (d in 0 until l) for (e in d + 1 until l) { sb.setLength(0); sb.append(w, 0, d).append(w, d + 1, e).append(w, e + 1, l); out[p++] = (h(sb) shl 32) or i.toLong() }
        }
        out.sort()
        return out
    }

    /** Vocabulary words whose deletion-neighbourhood overlaps that of [typed]: every word within two edits (long words) or one edit (short words). */
    fun typoCandidates(typed: String): IntArray {
        val l = typed.length
        if (l < 2 || l > 16) return IntArray(0)
        val seen = HashSet<Int>()
        val variants = ArrayList<Long>(l * 8)
        variants += h(typed)
        val sb = StringBuilder()
        if (l >= 3) for (d in 0 until l) { sb.setLength(0); sb.append(typed, 0, d).append(typed, d + 1, l); variants += h(sb) }
        if (l >= 6) for (d in 0 until l) for (e in d + 1 until l) { sb.setLength(0); sb.append(typed, 0, d).append(typed, d + 1, e).append(typed, e + 1, l); variants += h(sb) }
        for (hv in variants) {
            var lo = 0; var hi = sym.size
            val key = hv shl 32
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (sym[mid] < key) lo = mid + 1 else hi = mid }
            while (lo < sym.size && (sym[lo] ushr 32) == hv) { seen += (sym[lo] and 0xFFFFFFFFL).toInt(); lo++ }
        }
        return seen.toIntArray()
    }

    companion object {
        const val BACKOFF = -1.3219281f   // log2(0.4)

        fun load(input: InputStream): LanguageModel {
            val inp = DataInputStream(input.buffered(1 shl 16))
            val magic = ByteArray(4); inp.readFully(magic)
            require(String(magic) == "LFLM") { "not a LocalFlow language model" }
            fun int() = Integer.reverseBytes(inp.readInt())
            int() // version
            val v = int(); val n2 = int(); val n3 = int(); val nk3 = int(); val nForms = int()
            val uniQ = ByteArray(v).also { inp.readFully(it) }
            val words = Array(v + 1) { "<s>" }
            for (i in 1..v) { val l = inp.readUnsignedByte(); val b = ByteArray(l); inp.readFully(b); words[i] = String(b, Charsets.UTF_8) }
            val display = HashMap<Int, String>()
            repeat(nForms) { val id = int(); val l = inp.readUnsignedByte(); val b = ByteArray(l); inp.readFully(b); display[id] = String(b, Charsets.UTF_8) }
            val buf = ByteArray(1 shl 16)
            fun ints(n: Int): IntArray { val a = IntArray(n); var i = 0; while (i < n) { val c = min(n - i, buf.size / 4); inp.readFully(buf, 0, c * 4); ByteBuffer.wrap(buf, 0, c * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(a, i, c); i += c }; return a }
            fun longs(n: Int): LongArray { val a = LongArray(n); var i = 0; while (i < n) { val c = min(n - i, buf.size / 8); inp.readFully(buf, 0, c * 8); ByteBuffer.wrap(buf, 0, c * 8).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer().get(a, i, c); i += c }; return a }
            val off2 = ints(v + 2); val next2 = ints(n2); val pr2 = ByteArray(n2).also { inp.readFully(it) }
            val keys3 = longs(nk3); val off3 = ints(nk3 + 1); val next3 = ints(n3); val pr3 = ByteArray(n3).also { inp.readFully(it) }
            return LanguageModel(v, words, display, uniQ, off2, next2, pr2, keys3, off3, next3, pr3)
        }
    }
}

/** Typo model: how likely is it that [typed] was meant to be [cand]? Costs are in bits (higher = less likely). Knows about neighbouring keys and common human spelling slips. */
object ErrorModel {
    private val centers = Layouts.normalizedLetterCenters()
    private fun adjacent(a: Char, b: Char): Boolean {
        val p = centers[a] ?: return false; val q = centers[b] ?: return false
        val dx = p.x - q.x; val dy = p.y - q.y
        return dx * dx + dy * dy <= 1.35f * 1.35f
    }
    private fun vowel(c: Char) = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'
    private val SOUNDALIKE = setOf("ck", "cs", "sz", "gj", "fv", "kq", "xs", "yi", "uw")

    const val SUB_ADJ = 4.0f; const val SUB_FAR = 8.0f; const val SUB_VOWEL = 3.0f; const val SUB_SOUND = 3.5f
    @JvmField var TRANSPOSE = 3.5f; const val TRANSPOSE_IE = 2.0f
    const val EXTRA_LETTER = 5.5f; const val EXTRA_DOUBLE = 2.5f
    const val MISSING_LETTER = 6.5f; const val MISSING_DOUBLE = 2.5f; const val MISSING_VOWEL = 5.0f
    const val FIRST_LETTER = 2.0f

    private fun sub(a: Char, b: Char): Float {
        if (a == b) return 0f
        if (vowel(a) && vowel(b)) return SUB_VOWEL
        if (("" + a + b) in SOUNDALIKE || ("" + b + a) in SOUNDALIKE) return SUB_SOUND
        return if (adjacent(a, b)) SUB_ADJ else SUB_FAR
    }

    /** Optimal-string-alignment cost; returns >= [limit] when the words are too different. */
    fun cost(typed: String, cand: String, limit: Float = 18f): Float {
        val n = typed.length; val m = cand.length
        if (kotlin.math.abs(n - m) > 3) return limit
        val d = Array(n + 1) { FloatArray(m + 1) }
        for (i in 1..n) d[i][0] = d[i - 1][0] + extra(typed, i - 1)
        for (j in 1..m) d[0][j] = d[0][j - 1] + missing(cand, j - 1)
        for (i in 1..n) for (j in 1..m) {
            val a = typed[i - 1]; val b = cand[j - 1]
            var best = d[i - 1][j - 1] + sub(a, b)
            best = min(best, d[i - 1][j] + extra(typed, i - 1))
            best = min(best, d[i][j - 1] + missing(cand, j - 1))
            if (i > 1 && j > 1 && a == cand[j - 2] && typed[i - 2] == b) {
                val ie = (a == 'i' && b == 'e') || (a == 'e' && b == 'i')
                best = min(best, d[i - 2][j - 2] + (if (ie) TRANSPOSE_IE else TRANSPOSE))
            }
            d[i][j] = best
        }
        var c = d[n][m]
        if (n > 0 && m > 0 && typed[0] != cand[0]) c += FIRST_LETTER
        return c
    }

    /** The typed word has an extra letter at [i]. */
    private fun extra(t: String, i: Int): Float {
        val c = t[i]
        return if ((i > 0 && t[i - 1] == c) || (i + 1 < t.length && t[i + 1] == c)) EXTRA_DOUBLE else EXTRA_LETTER
    }

    /** The typed word is missing candidate letter [j]. */
    private fun missing(cand: String, j: Int): Float {
        val c = cand[j]
        if ((j > 0 && cand[j - 1] == c) || (j + 1 < cand.length && cand[j + 1] == c)) return MISSING_DOUBLE   // forgot to double a letter
        return if (vowel(c)) MISSING_VOWEL else MISSING_LETTER
    }
}
