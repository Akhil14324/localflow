package com.localflow.kb

import android.text.InputType.*
import org.junit.Assert.assertEquals
import org.junit.Test

class CapsTest {
    private val sentences = TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_CAP_SENTENCES
    @Test fun sentencesFieldAsksForSentenceCaps() = assertEquals(TYPE_TEXT_FLAG_CAP_SENTENCES, Caps.requested(sentences or TYPE_TEXT_FLAG_MULTI_LINE or TYPE_TEXT_FLAG_AUTO_CORRECT, false))
    @Test fun everyWordRequestIgnoredByDefault() = assertEquals(0, Caps.requested(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_CAP_WORDS, false))
    @Test fun everyWordRequestObeyedWhenEnabled() = assertEquals(TYPE_TEXT_FLAG_CAP_WORDS, Caps.requested(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_CAP_WORDS, true))
    @Test fun allCapsFieldsStillWork() = assertEquals(TYPE_TEXT_FLAG_CAP_CHARACTERS, Caps.requested(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_CAP_CHARACTERS, false))
    @Test fun plainFieldAsksForNothing() = assertEquals(0, Caps.requested(TYPE_CLASS_TEXT, false))
    @Test fun configRoundTripsCapEveryWord() = assertEquals(KbConfig(capEveryWord = true), KbConfig.decode(KbConfig(capEveryWord = true).encode()))
}
