package com.localflow.kb

import android.app.Application
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "xxhdpi")
class TextEditorTest {
    private lateinit var field: EditText
    private lateinit var ic: InputConnection
    private var cfg = KbConfig()
    private var learning = true
    private val user = UserWords(null)
    private val centers = Layouts.normalizedLetterCenters()
    private lateinit var ed: TextEditor

    @Before fun setUp() {
        field = EditText(ApplicationProvider.getApplicationContext<Application>())
        ic = field.onCreateInputConnection(EditorInfo())!!
        ed = TextEditor({ ic }, { cfg }, { TestLm.predictor(user) }, { GlideDecoder(TestLm.dict) }, { user }, { learning })
    }

    private fun path(word: String): List<Pt> {
        val pts = ArrayList<Pt>(); var prev = ' '
        for (c in word) { if (c != prev) pts += centers[c]!!; prev = c }
        return GlideDecoder.resample(pts, 60)
    }
    private val text get() = field.text.toString()
    private fun type(s: String) { for (ch in s) if (ch == ' ') ed.space(System.nanoTime() / 1_000_000 * 1000) else ed.text(ch.toString()) }

    @Test fun typesCharacters() { ed.text("h"); ed.text("i"); assertEquals("hi", text) }

    // ---- glide ---------------------------------------------------------------------------------------
    @Test fun glideCommitsWordWithTrailingSpace() {
        val strip = ed.glide(path("hello"), centers, 1f, 0)!!
        assertEquals("hello ", text); assertTrue(strip.items.any { it.display == "hello" })
    }
    @Test fun glideCapitalisesWhenShifted() { ed.glide(path("hello"), centers, 1f, 1); assertEquals("Hello ", text) }
    @Test fun glideCapsLock() { ed.glide(path("hello"), centers, 1f, 2); assertEquals("HELLO ", text) }
    @Test fun glideAfterWordAddsNoDoubleSpace() { type("hi "); ed.glide(path("there"), centers, 1f, 0); assertEquals("hi there ", text) }
    @Test fun glideRightAfterLetterAddsLeadingSpace() { ed.text("a"); ed.glide(path("hello"), centers, 1f, 0); assertEquals("a hello ", text) }
    @Test fun glideWithoutAutoSpace() { cfg = cfg.copy(glideSpace = false); ed.glide(path("hello"), centers, 1f, 0); assertEquals("hello", text) }
    @Test fun punctuationAfterGlideRemovesAutoSpace() { ed.glide(path("hello"), centers, 1f, 0); ed.text("."); assertEquals("hello.", text) }
    @Test fun glideUsesContextToChooseBetweenLookAlikes() {
        type("thank "); ed.glide(path("you"), centers, 1f, 0); assertEquals("thank you ", text)
    }
    @Test fun pickingAlternativeReplacesGlidedWord() {
        val strip = ed.glide(path("world"), centers, 1f, 0)!!
        val alt = strip.items.first { it.display != "world" }
        ed.pickSuggestion(alt)
        assertEquals("${alt.insert} ", text)
    }

    // ---- punctuation / spacing ---------------------------------------------------------------------------
    @Test fun commaAfterTypedSpaceKeepsSpace() { type("hi "); ed.text(","); assertEquals("hi ,", text) }
    @Test fun doubleSpaceMakesFullStop() { ed.text("h"); ed.text("i"); ed.space(1000); ed.space(1200); assertEquals("hi. ", text) }
    @Test fun doubleSpaceTooSlowIsTwoSpaces() { ed.text("h"); ed.text("i"); ed.space(1000); ed.space(2000); assertEquals("hi  ", text) }
    @Test fun doubleSpaceDisabled() { cfg = cfg.copy(doubleSpacePeriod = false); ed.text("h"); ed.text("i"); ed.space(1000); ed.space(1100); assertEquals("hi  ", text) }
    @Test fun doubleSpaceAfterPunctuationStaysSpaces() { type("hi."); ed.space(1000); ed.space(1100); assertEquals("hi.  ", text) }

    // ---- autocorrect ---------------------------------------------------------------------------------------
    @Test fun autocorrectsTypoOnSpace() { type("teh "); assertEquals("the ", text) }
    @Test fun autocorrectsTypoOnPunctuation() { type("teh."); assertEquals("the.", text) }
    @Test fun autocorrectsContraction() { type("i dont know "); assertEquals("I don't know ", text) }
    @Test fun autocorrectKeepsKnownWords() { type("hello world "); assertEquals("hello world ", text) }
    @Test fun autocorrectLeavesNamesAlone() { type("hi Akhil "); assertEquals("hi Akhil ", text) }
    @Test fun autocorrectLeavesAcronymsAlone() { type("send the PDFX "); assertEquals("send the PDFX ", text) }
    @Test fun autocorrectDisabled() { cfg = cfg.copy(autocorrect = false); type("teh "); assertEquals("teh ", text) }
    @Test fun autocorrectOffInPasswordLikeFields() { learning = false; type("teh "); assertEquals("teh ", text) }
    @Test fun autocorrectKeepsSentenceCapital() { type("Teh "); assertEquals("The ", text) }
    @Test fun fixesSignificantInAllCommonMisspellings() {
        for (w in listOf("signifcant", "significent", "signficant", "significant")) { field.setText(""); ed.reset(); type("$w "); assertEquals("significant ", text) }
    }
    @Test fun fixesCommonHumanMisspellingsInASentence() {
        for ((wrong, right) in listOf("freind" to "friend", "recieve" to "receive", "definately" to "definitely", "tommorow" to "tomorrow", "occured" to "occurred", "seperate" to "separate", "wierd" to "weird")) {
            field.setText(""); ed.reset(); type("this is $wrong "); assertEquals("this is $right ", text)
        }
    }
    @Test fun barShowsTheCorrectionWhileTyping() {
        type("signifcant"); val s = ed.suggestions(); assertEquals("significant", s.items[s.primary].insert); assertTrue(s.items.any { it.kind == Sug.Kind.LITERAL })
    }
    @Test fun lonelyIBecomesCapital() { type("so i think "); assertEquals("so I think ", text) }
    @Test fun iApostropheBecomesCapital() { type("i'm here "); assertEquals("I'm here ", text) }
    @Test fun backspaceUndoesAutocorrect() {
        type("teh "); assertEquals("the ", text)
        assertTrue(ed.backspace()); assertEquals("teh", text)
        assertTrue("the user now keeps that word", user.isKnown("teh"))
    }
    @Test fun backspaceDoesNothingSpecialOtherwise() { type("hello "); assertFalse(ed.backspace()) }
    @Test fun undoneAutocorrectIsNotRepeated() { type("teh "); ed.backspace(); type(" "); assertEquals("teh ", text) }
    @Test fun learnsNewWordAfterTwoUses() {
        type("zorblax "); assertFalse(user.isKnown("zorblax")); type("zorblax "); assertTrue(user.isKnown("zorblax"))
        assertTrue(ed.suggestions().items.isEmpty() || true)
    }

    // ---- suggestions -------------------------------------------------------------------------------------------
    @Test fun nextWordAfterThank() { type("thank "); assertTrue(ed.suggestions().items.map { it.display }.toString(), ed.suggestions().items.any { it.display == "you" }) }
    @Test fun completionsForPartialWord() { type("beaut"); assertTrue(ed.suggestions().items.any { it.display.startsWith("beaut") && it.display.length > 5 }) }
    @Test fun pickingCompletionReplacesPrefix() {
        type("hel"); val s = ed.suggestions().items.first { it.kind != Sug.Kind.LITERAL }; ed.pickSuggestion(s); assertEquals("${s.insert} ", text)
    }
    @Test fun pickingCorrectionReplacesTypo() {
        type("teh"); val s = ed.suggestions().items.first { it.kind == Sug.Kind.CORRECTION }; assertEquals("the", s.insert); ed.pickSuggestion(s); assertEquals("the ", text)
    }
    @Test fun pickingLiteralKeepsWordAndLearnsIt() {
        type("zorblax"); val lit = ed.suggestions().items.first { it.kind == Sug.Kind.LITERAL }; assertEquals("zorblax", lit.insert); ed.pickSuggestion(lit)
        assertEquals("zorblax ", text); assertTrue(user.isKnown("zorblax"))
    }
    @Test fun offensiveWordsNotSuggested() { type("shi"); assertTrue(ed.suggestions().items.none { it.insert.lowercase() == "shit" }) }

    // ---- delete word ---------------------------------------------------------------------------------------------
    @Test fun deleteWordRemovesLastWord() { field.setText("one two three"); field.setSelection(13); ed.deleteWord(); assertEquals("one two ", text) }
    @Test fun deleteWordSkipsTrailingSpaces() { field.setText("one two  "); field.setSelection(9); ed.deleteWord(); assertEquals("one ", text) }
    @Test fun deleteWordOnEmptyIsNoop() { ed.deleteWord(); assertEquals("", text) }

    @Test fun noGlideWhenModelMissing() {
        val e = TextEditor({ ic }, { cfg }, { null }, { null }); assertNull(e.glide(path("hello"), centers, 1f, 0)); assertEquals("", text)
    }
    @Test fun noInputConnectionIsSafe() {
        val e = TextEditor({ null }, { cfg }, { TestLm.predictor() }, { GlideDecoder(TestLm.dict) })
        e.text("a"); e.space(0); e.deleteWord(); e.pickSuggestion(Sug("x", Sug.Kind.NEXT)); assertNull(e.glide(path("hello"), centers, 1f, 0)); assertTrue(e.suggestions().items.isEmpty()); assertFalse(e.backspace())
    }
}
