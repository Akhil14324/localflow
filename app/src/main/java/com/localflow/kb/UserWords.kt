package com.localflow.kb

import java.io.File

/**
 * Words the user typed that the built-in model does not know (names, slang). Stored only on the phone in [file];
 * a word counts as "known" (never autocorrected, offered as a completion) after it has been typed twice or the user rejected a correction.
 */
class UserWords(private val file: File?) {
    private val counts = HashMap<String, Int>()
    private var dirty = 0

    fun load() {
        counts.clear()
        try { file?.takeIf { it.exists() }?.forEachLine { l -> val t = l.split('\t'); if (t.size == 2) t[1].toIntOrNull()?.let { counts[t[0]] = it } } } catch (_: Exception) {}
    }

    fun isKnown(w: String) = (counts[w] ?: 0) >= 2

    /** The user typed [w] (not in the model). */
    fun seen(w: String) { if (w.length < 2 || w.length > 24) return; counts[w] = (counts[w] ?: 0) + 1; dirty++; if (counts.size > 3000) prune() }

    /** The user explicitly wants [w] left alone. */
    fun add(w: String) { if (w.length < 2 || w.length > 24) return; counts[w] = maxOf(2, counts[w] ?: 0); dirty++ }

    fun completions(prefix: String, max: Int): List<String> =
        counts.filter { it.value >= 2 && it.key.length > prefix.length && it.key.startsWith(prefix) }.entries.sortedByDescending { it.value }.take(max).map { it.key }

    fun clear() { counts.clear(); dirty = 0; try { file?.delete() } catch (_: Exception) {} }
    val size get() = counts.size

    fun saveIfDirty(force: Boolean = false) {
        if (file == null || (dirty == 0) || (!force && dirty < 10)) return
        try { file.writeText(counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }); dirty = 0 } catch (_: Exception) {}
    }

    private fun prune() { counts.entries.removeAll(counts.entries.sortedBy { it.value }.take(500).toSet()) }
}
