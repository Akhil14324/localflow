package com.localflow.kb

import android.text.InputType

/** Which capitalisation modes to ask Android about for a field. Capital-every-word requests from apps are ignored unless [everyWord] is on. */
object Caps {
    fun requested(inputType: Int, everyWord: Boolean): Int {
        val mask = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or (if (everyWord) InputType.TYPE_TEXT_FLAG_CAP_WORDS else 0)
        return inputType and mask
    }
}
