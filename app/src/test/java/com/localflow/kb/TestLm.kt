package com.localflow.kb

import java.io.File

/** Shared real language model for tests (loaded once from the bundled asset). */
object TestLm {
    val lm: LanguageModel by lazy { File("src/main/assets/lm.bin").inputStream().use { LanguageModel.load(it) } }
    val dict: WordDictionary by lazy { WordDictionary(lm.glideWords(50000)) }
    fun predictor(user: UserWords? = null) = Predictor(lm, { user?.isKnown(it) == true }) { p -> user?.completions(p, 2) ?: emptyList() }
}
