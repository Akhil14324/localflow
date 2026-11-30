package com.localflow.kb

import android.content.Context

/** Lazily loads the bundled English word list (assets/words.txt, frequency ordered) and the glide decoder. */
object DictHolder {
    @Volatile var dict: WordDictionary? = null
        private set
    @Volatile var decoder: GlideDecoder? = null
        private set

    fun load(ctx: Context) {
        if (dict != null) return
        synchronized(this) {
            if (dict != null) return
            val d = ctx.applicationContext.assets.open("words.txt").bufferedReader().useLines { WordDictionary.parse(it) }
            decoder = GlideDecoder(d); dict = d
        }
    }
}
