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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "xxhdpi")
class TextEditorTest {
    private lateinit var field: EditText
    private lateinit var ic: InputConnection
    private var cfg = KbConfig()
    private val dict = WordDictionary.parse(File("src/main/assets/words.txt").readLines().asSequence())
    private val centers = Layouts.normalizedLetterCenters()
    private lateinit var ed: TextEditor

    @Before fun setUp() {
        field = EditText(ApplicationProvider.getApplicationContext<Application>())
        ic = field.onCreateInputConnection(EditorInfo())!!
        ed = TextEditor({ ic }, { cfg }, { dict }, { GlideDecoder(dict) })
    }

    private fun path(word: String): List<Pt> {
        val pts = ArrayList<Pt>(); var prev = ' '
        for (c in word) { if (c != prev) pts += centers[c]!!; prev = c }
        return GlideDecoder.resample(pts, 60)
    }
    private val text get() = field.text.toString()

    @Test fun typesCharacters() { ed.text("h"); ed.text("i"); assertEquals("hi", text) }

    @Test fun glideCommitsWordWithTrailingSpace() {
        val strip = ed.glide(path("hello"), centers, 1f, 0)
        assertEquals("hello ", text); assertEquals("hello", strip!![0]); assertTrue(strip.size in 2..3)
    }

    @Test fun glideCapitalisesWhenShifted() { ed.glide(path("hello"), centers, 1f, 1); assertEquals("Hello ", text) }
    @Test fun glideCapsLock() { ed.glide(path("hello"), centers, 1f, 2); assertEquals("HELLO ", text) }

    @Test fun glideAfterWordAddsNoDoubleSpace() {
        ed.text("hi"); ed.space(1000)
        ed.glide(path("there"), centers, 1f, 0)
        assertEquals("hi there ", text)
    }

    @Test fun glideRightAfterLetterAddsLeadingSpace() {
        ed.text("a"); ed.glide(path("hello"), centers, 1f, 0)
        assertEquals("a hello ", text)
    }

    @Test fun glideWithoutAutoSpace() { cfg = cfg.copy(glideSpace = false); ed.glide(path("hello"), centers, 1f, 0); assertEquals("hello", text) }

    @Test fun punctuationAfterGlideRemovesAutoSpace() {
        ed.glide(path("hello"), centers, 1f, 0); ed.text(".")
        assertEquals("hello.", text)
    }

    @Test fun commaAfterTypedSpaceKeepsSpace() { ed.text("hi"); ed.space(1000); ed.text(","); assertEquals("hi ,", text) }

    @Test fun pickingAlternativeReplacesGlidedWord() {
        val strip = ed.glide(path("world"), centers, 1f, 0)!!
        val alt = strip.first { it != "world" }
        ed.pickSuggestion(alt)
        assertEquals("$alt ", text)
    }

    @Test fun pickingCompletionReplacesPrefix() {
        "hel".forEach { ed.text(it.toString()) }
        ed.pickSuggestion("hello")
        assertEquals("hello ", text)
    }

    @Test fun suggestionsForPartialWord() {
        "beaut".forEach { ed.text(it.toString()) }
        val s = ed.suggestions(); assertEquals("beaut", s[0]); assertTrue(s.drop(1).all { it.startsWith("beaut") })
    }

    @Test fun suggestionsEmptyAfterSpace() { ed.text("hi"); ed.space(1000); assertTrue(ed.suggestions().isEmpty()) }

    @Test fun doubleSpaceMakesFullStop() {
        ed.text("hi"); ed.space(1000); ed.space(1200)
        assertEquals("hi. ", text)
    }

    @Test fun doubleSpaceTooSlowIsTwoSpaces() { ed.text("hi"); ed.space(1000); ed.space(2000); assertEquals("hi  ", text) }
    @Test fun doubleSpaceDisabled() { cfg = cfg.copy(doubleSpacePeriod = false); ed.text("hi"); ed.space(1000); ed.space(1100); assertEquals("hi  ", text) }
    @Test fun doubleSpaceAfterPunctuationStaysSpaces() { ed.text("hi."); ed.space(1000); ed.space(1100); assertEquals("hi.  ", text) }

    @Test fun deleteWordRemovesLastWord() { field.setText("one two three"); field.setSelection(13); ed.deleteWord(); assertEquals("one two ", text) }
    @Test fun deleteWordSkipsTrailingSpaces() { field.setText("one two  "); field.setSelection(9); ed.deleteWord(); assertEquals("one ", text) }
    @Test fun deleteWordOnEmptyIsNoop() { ed.deleteWord(); assertEquals("", text) }

    @Test fun noGlideWhenDictionaryMissing() {
        val e = TextEditor({ ic }, { cfg }, { null }, { null }); assertNull(e.glide(path("hello"), centers, 1f, 0)); assertEquals("", text)
    }
    @Test fun noInputConnectionIsSafe() {
        val e = TextEditor({ null }, { cfg }, { dict }, { GlideDecoder(dict) })
        e.text("a"); e.space(0); e.deleteWord(); e.pickSuggestion("x"); assertNull(e.glide(path("hello"), centers, 1f, 0)); assertTrue(e.suggestions().isEmpty())
    }
}
