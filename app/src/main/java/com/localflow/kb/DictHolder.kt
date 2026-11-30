package com.localflow.kb

import android.content.Context
import java.io.File

/** Lazily loads the bundled language model (assets/lm.bin), the glide decoder and the user's learned words. */
object DictHolder {
    @Volatile var lm: LanguageModel? = null
        private set
    @Volatile var predictor: Predictor? = null
        private set
    @Volatile var decoder: GlideDecoder? = null
        private set
    @Volatile var user: UserWords? = null
        private set

    fun load(ctx: Context) {
        if (predictor != null) return
        synchronized(this) {
            if (predictor != null) return
            val app = ctx.applicationContext
            val model = app.assets.open("lm.bin").use { LanguageModel.load(it) }
            val u = UserWords(File(app.filesDir, "user_words.txt")).also { it.load() }
            decoder = GlideDecoder(WordDictionary(model.glideWords(50000)))
            user = u; lm = model
            predictor = Predictor(model, u::isKnown) { prefix -> u.completions(prefix, 2) }
        }
    }

    /** Forgets everything learned from the user's typing. */
    fun clearLearned(ctx: Context) {
        val u = user ?: UserWords(File(ctx.applicationContext.filesDir, "user_words.txt"))
        u.clear()
    }
}
