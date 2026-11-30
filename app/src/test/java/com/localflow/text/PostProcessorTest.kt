package com.localflow.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostProcessorTest {
    private fun pp(
        fillers: Boolean = true, youKnow: Boolean = false, commands: Boolean = false,
        dict: List<Pair<String, String>> = emptyList(),
    ) = PostProcessor(PostProcessor.Options(fillers, youKnow, commands, dict))

    // --- whitespace -------------------------------------------------------------------------
    @Test fun emptyString() = assertEquals("", pp().process(""))
    @Test fun onlyWhitespace() = assertEquals("", pp().process("   \n\t  "))
    @Test fun trimsAndCollapsesSpaces() = assertEquals("Hello there friend.", pp().process("  Hello    there \n friend.  "))
    @Test fun collapsesNewlinesFromWhisper() = assertEquals("One two.", pp().process("One\n\ntwo."))

    // --- fillers ------------------------------------------------------------------------------
    @Test fun removesUm() = assertEquals("I think so.", pp().process("I um think so."))
    @Test fun removesUhWithComma() = assertEquals("Well, I guess.", pp().process("Well, uh, I guess."))
    @Test fun removesElongatedFillers() = assertEquals("Okay then.", pp().process("Ummm okay uhhh then."))
    @Test fun removesErm() = assertEquals("It is fine.", pp().process("It is erm fine."))
    @Test fun fillerCaseInsensitive() = assertEquals("Hello world.", pp().process("UM hello UH world."))
    @Test fun onlyFillerWordsGivesEmpty() = assertEquals("", pp().process("Um, uh, erm."))
    @Test fun fillersKeptWhenDisabled() = assertEquals("Um hello.", pp(fillers = false).process("Um hello."))
    @Test fun doesNotTouchWordsContainingFiller() = assertEquals("The umbrella is humming.", pp().process("The umbrella is humming."))
    @Test fun likeIsNotRemoved() = assertEquals("I like it, like, a lot.", pp().process("I like it, like, a lot."))
    @Test fun fillerAtSentenceStartRecapitalizes() = assertEquals("Yes. No way.", pp().process("Yes. Um, no way."))
    @Test fun youKnowKeptByDefault() = assertEquals("It was, you know, great.", pp().process("It was, you know, great."))
    @Test fun youKnowRemovedWhenEnabled() = assertEquals("It was, great.", pp(youKnow = true).process("It was, you know, great."))
    @Test fun hmmRemoved() = assertEquals("Maybe.", pp().process("Hmm. Maybe."))

    // --- artifacts ----------------------------------------------------------------------------
    @Test fun blankAudioTag() = assertEquals("", pp().process("[BLANK_AUDIO]"))
    @Test fun musicTags() = assertEquals("", pp().process("[Music] (music) [ Silence ]"))
    @Test fun tagInsideSentence() = assertEquals("Hello world.", pp().process("Hello [BLANK_AUDIO] world."))
    @Test fun nonSpeechParensRemoved() = assertEquals("Thanks.", pp().process("(applause) Thanks."))
    @Test fun normalParensKept() = assertEquals("Call me (maybe) later.", pp().process("Call me (maybe) later."))
    @Test fun musicNotes() = assertEquals("", pp().process("♪ ♪"))
    @Test fun asteriskMusic() = assertEquals("", pp().process("*music*"))

    // --- spoken commands ------------------------------------------------------------------------
    @Test fun commandsOffByDefault() = assertEquals("Hello new line world.", pp().process("Hello new line world."))
    @Test fun newLine() = assertEquals("Hello\nWorld", pp(commands = true).process("Hello new line world"))
    @Test fun newLineWithWhisperPunctuation() = assertEquals("Hello.\nWorld.", pp(commands = true).process("Hello. New line. World."))
    @Test fun newParagraph() = assertEquals("First\n\nSecond", pp(commands = true).process("First new paragraph second"))
    @Test fun commaCommand() = assertEquals("Hello, world", pp(commands = true).process("Hello comma world"))
    @Test fun periodCommand() = assertEquals("Hello. World", pp(commands = true).process("Hello period world"))
    @Test fun fullStopCommand() = assertEquals("Done.", pp(commands = true).process("Done full stop"))
    @Test fun questionMarkCommand() = assertEquals("How are you?", pp(commands = true).process("How are you question mark"))
    @Test fun commandsWithWhisperPunct() = assertEquals("Hi, there.", pp(commands = true).process("Hi, comma, there. Period."))

    // --- capitalisation -------------------------------------------------------------------------
    @Test fun capitalizesAtStartOfField() = assertEquals("Hello there.", pp().process("hello there.", ""))
    @Test fun capitalizesNullBefore() = assertEquals("Hello.", pp().process("hello.", null))
    @Test fun capitalizesAfterPeriod() = assertEquals("Next one.", pp().process("next one.", "Done. "))
    @Test fun capitalizesAfterNewline() = assertEquals("Next.", pp().process("next.", "line one\n"))
    @Test fun doesNotCapitalizeMidSentence() = assertEquals("and then.", pp().process("and then.", "I went home "))
    @Test fun capitalizeSkipsLeadingQuote() = assertEquals("\"Hello\" she said.", pp().process("\"hello\" she said.", null))

    // --- dictionary -----------------------------------------------------------------------------
    @Test fun dictionaryReplaces() =
        assertEquals("I use Claude Code daily.", pp(dict = listOf("claude code" to "Claude Code")).process("I use claude code daily."))
    @Test fun dictionaryCaseInsensitiveAndWordBounded() =
        assertEquals("Open Claude Code and codes.", pp(dict = listOf("claude code" to "Claude Code")).process("Open CLAUDE CODE and codes."))
    @Test fun dictionaryNoPartialWordMatch() =
        assertEquals("The cat is concatenated.", pp(dict = listOf("cat" to "dog")).process("The cat is concatenated.").replace("dog", "cat"))
    @Test fun dictionaryKeepsCasingOverCapitalization() =
        assertEquals("iPhone is great.", pp(dict = listOf("iphone" to "iPhone")).process("iphone is great.", ""))
    @Test fun dictionarySpecialCharsEscaped() =
        assertEquals("Use C#.", pp(dict = listOf("c sharp" to "C#")).process("Use c sharp."))

    // --- helpers --------------------------------------------------------------------------------
    @Test fun parseDictionary() {
        val d = PostProcessor.parseDictionary("claude code=>Claude Code\n\nbad line\n  open ai => OpenAI \n=>x")
        assertEquals(listOf("claude code" to "Claude Code", "open ai" to "OpenAI"), d)
    }
    @Test fun leadingSpaceAfterWord() = assertTrue(PostProcessor.needsLeadingSpace("hello", "world"))
    @Test fun noLeadingSpaceAtStart() = assertFalse(PostProcessor.needsLeadingSpace("", "world"))
    @Test fun noLeadingSpaceAfterSpace() = assertFalse(PostProcessor.needsLeadingSpace("hello ", "world"))
    @Test fun noLeadingSpaceBeforePunctuation() = assertFalse(PostProcessor.needsLeadingSpace("hello", ", world"))
    @Test fun noLeadingSpaceAfterNewline() = assertFalse(PostProcessor.needsLeadingSpace("hello\n", "world"))

    // --- voice dictation case/punctuation (Whisper capitalises every phrase and ends it with a full stop) -----------
    private fun voice(raw: String, before: CharSequence?, keepPeriod: Boolean = false, proper: Set<String> = setOf("london", "monday")) =
        PostProcessor(PostProcessor.Options(keepFinalPeriod = keepPeriod, isProperNoun = { it in proper })).process(raw, before)

    @Test fun midSentenceSpeechIsLowerCase() = assertEquals("to the market", voice("To the market.", "I want to go "))
    @Test fun midSentenceAfterCommaIsLowerCase() = assertEquals("and then we left", voice("And then we left.", "We arrived, "))
    @Test fun startOfFieldIsCapitalised() = assertEquals("Hello there", voice("hello there.", ""))
    @Test fun afterFullStopIsCapitalised() = assertEquals("Next one", voice("next one.", "Done. "))
    @Test fun afterNewlineIsCapitalised() = assertEquals("Next", voice("next", "line one\n"))
    @Test fun midSentenceKeepsI() = assertEquals("I think so", voice("I think so.", "well "))
    @Test fun midSentenceKeepsIApostrophe() = assertEquals("I'm here", voice("I'm here.", "yes "))
    @Test fun midSentenceKeepsAcronym() = assertEquals("NASA launched it", voice("NASA launched it.", "then "))
    @Test fun midSentenceKeepsProperNoun() = assertEquals("London is big", voice("London is big.", "I think "))
    @Test fun midSentenceKeepsMixedCase() = assertEquals("iPhone is out", voice("iPhone is out.", "the "))
    @Test fun finalFullStopDroppedByDefault() = assertEquals("Hello there", voice("Hello there.", null))
    @Test fun finalQuestionMarkKept() = assertEquals("How are you?", voice("How are you?", null))
    @Test fun finalFullStopKeptWhenWanted() = assertEquals("Hello there.", voice("Hello there.", null, keepPeriod = true))
    @Test fun ellipsisKept() = assertEquals("Well...", voice("Well...", null))
    @Test fun innerFullStopsKept() = assertEquals("Hi. How are you", voice("Hi. How are you.", null))
    @Test fun twoDictationsInARowReadNaturally() {
        val first = voice("I want to go.", "")                                   // "I want to go"
        val second = voice("To the market.", "$first ")                        // continues the sentence
        assertEquals("I want to go to the market", "$first $second")
    }
}
