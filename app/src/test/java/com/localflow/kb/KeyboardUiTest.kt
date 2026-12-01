package com.localflow.kb

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class KeyboardUiTest {
    private class Rec : KeyboardHost {
        val log = ArrayList<String>()
        var glide: List<Pt>? = null; var glideCenters: Map<Char, Pt> = emptyMap(); var glideKeyW = 0f
        override fun onText(text: String) { log += "T:$text" }
        override fun onBackspace() { log += "BS" }
        override fun onEnter() { log += "ENTER" }
        override fun onSpace() { log += "SPACE" }
        override fun onCursorMove(steps: Int) { log += "CUR:$steps" }
        override fun onGlobe(long: Boolean) { log += "GLOBE:$long" }
        override fun onMic(down: Boolean) { log += "MIC:$down" }
        override fun onGlide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int) { glide = path; glideCenters = centers; glideKeyW = keyW; log += "GLIDE:$shift" }
        override fun onSuggestion(s: Sug) {}
        override fun onEditAction(a: EditAction) { log += "EDIT:$a" }
        override fun onSelectMode(on: Boolean) { log += "SEL:$on" }
        override fun onOpenSettings() { log += "SETTINGS" }
        override fun onStatusClick() {}
        override fun onPasteClip(text: String) { log += "CLIP:$text" }
        override fun onClearClips() { log += "CLEARCLIPS" }
        override fun onThemeChosen(name: String) { log += "THEME:$name" }
        override fun onCycleOneHanded() { log += "ONEHAND" }
        override fun onClipChip(chip: ClipChip) { log += "CHIP:" + ((chip as? ClipChip.Text)?.text ?: "image") }
        override fun onClipChipDismissed() { log += "CHIPX" }
    }

    private fun setup(cfg: KbConfig = KbConfig(), w: Int = 1080): Pair<KeyboardRoot, Rec> {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val rec = Rec()
        val root = KeyboardRoot(ctx, rec)
        root.applyConfig(cfg)
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        return root to rec
    }

    private fun touch(v: View, action: Int, x: Float, y: Float, t: Long = SystemClock.uptimeMillis()) {
        val e = MotionEvent.obtain(t, t, action, x, y, 0); v.dispatchTouchEvent(e); e.recycle()
    }
    private fun tap(v: View, x: Float, y: Float) { touch(v, MotionEvent.ACTION_DOWN, x, y); touch(v, MotionEvent.ACTION_UP, x, y) }

    /** Centre of a letter key in TypingView coordinates, found through the decoder's centre map. */
    private fun center(tv: TypingView, c: Char): Pt = tv.letterCenters()[c]!!

    private fun screenshot(root: View, name: String) {
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bmp))
        val f = File("build/screenshots/$name.png"); f.parentFile!!.mkdirs()
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun layoutHasSensibleSize() {
        val (root, _) = setup()
        assertTrue("height ${root.height}px (${root.height / 3}dp)", root.height in 700..1100)
        assertEquals(1080, root.width)
    }

    /** The IME window measures its input view with AT_MOST screen height. The keyboard must not grow to fill it (bug: keyboard drawn at the top of the screen). */
    @Test fun keyboardStaysCompactWhenWindowOffersFullScreenHeight() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val root = KeyboardRoot(ctx, Rec()); root.applyConfig(KbConfig())
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST))
        assertTrue("keyboard measured ${root.measuredHeight}px of a 2400px screen", root.measuredHeight in 700..1100)
        for (m in KeyboardRoot.Mode.values()) {
            root.setMode(m)
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST))
            assertTrue("$m measured ${root.measuredHeight}px", root.measuredHeight in 700..1100)
        }
    }

    @Test fun tapTypesLetter() {
        val (root, rec) = setup()
        val tv = root.typing; val p = center(tv, 'q')
        tap(tv, p.x, p.y)
        assertEquals(listOf("T:q"), rec.log)
    }

    @Test fun everyLetterKeyTypesItsLetter() {
        val (root, rec) = setup(KbConfig(glide = false))
        val tv = root.typing
        for (c in 'a'..'z') { val p = center(tv, c); tap(tv, p.x, p.y) }
        assertEquals(('a'..'z').map { "T:$it" }, rec.log)
    }

    @Test fun shiftThenLetterIsUppercaseThenResets() {
        val (root, rec) = setup()
        val tv = root.typing
        // shift key = left of 'z' on the third letter row
        val z = center(tv, 'z'); val shiftX = z.x - tv.letterCenters()['x']!!.x.let { (tv.letterCenters()['x']!!.x - z.x) } * 1.5f
        tap(tv, shiftX, z.y)
        assertEquals(1, tv.shift)
        tap(tv, center(tv, 'a').x, center(tv, 'a').y)
        assertEquals(listOf("T:A"), rec.log); assertEquals(0, tv.shift)
    }

    @Test fun longPressShowsAlternativesAndCommitsOne() {
        val (root, rec) = setup()
        val tv = root.typing; val p = center(tv, 'a')
        val t0 = SystemClock.uptimeMillis()
        touch(tv, MotionEvent.ACTION_DOWN, p.x, p.y, t0)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
        touch(tv, MotionEvent.ACTION_UP, p.x, p.y)
        assertEquals(1, rec.log.size); assertTrue(rec.log[0], rec.log[0].startsWith("T:") && rec.log[0] != "T:a")
    }

    @Test fun spaceBarSlideMovesCursor() {
        val (root, rec) = setup()
        val tv = root.typing
        val sp = tv.keyCenter(KeyKind.SPACE)!!
        val y = sp.y; val x0 = sp.x
        touch(tv, MotionEvent.ACTION_DOWN, x0, y)
        var x = x0; repeat(20) { x += 15f; touch(tv, MotionEvent.ACTION_MOVE, x, y) }
        touch(tv, MotionEvent.ACTION_UP, x, y)
        val moves = rec.log.filter { it.startsWith("CUR:") }.sumOf { it.removePrefix("CUR:").toInt() }
        assertTrue("moved $moves, log=${rec.log}", moves >= 3)
        assertFalse("no space typed after sliding", rec.log.contains("SPACE"))
    }

    @Test fun spaceBarTapTypesSpace() {
        val (root, rec) = setup()
        val tv = root.typing
        val sp = tv.keyCenter(KeyKind.SPACE)!!
        tap(tv, sp.x, sp.y)
        assertEquals(listOf("SPACE"), rec.log)
    }

    @Test fun glidePathReachesHost() {
        DictHolderTestSupport.load()
        val (root, rec) = setup()
        val tv = root.typing
        val word = "hello"
        val pts = word.map { center(tv, it) }
        touch(tv, MotionEvent.ACTION_DOWN, pts[0].x, pts[0].y)
        for (i in 1 until pts.size) for (s in 1..8) {
            val a = pts[i - 1]; val b = pts[i]
            touch(tv, MotionEvent.ACTION_MOVE, a.x + (b.x - a.x) * s / 8f, a.y + (b.y - a.y) * s / 8f)
        }
        touch(tv, MotionEvent.ACTION_UP, pts.last().x, pts.last().y)
        assertTrue(rec.log.toString(), rec.log.any { it.startsWith("GLIDE") })
        val dec = GlideDecoder(DictHolderTestSupport.dict)
        assertEquals("hello", dec.decode(rec.glide!!, rec.glideCenters, rec.glideKeyW, 3).first())
        assertTrue("no letters typed by the glide", rec.log.none { it.startsWith("T:") })
    }

    @Test fun glideDisabledTypesLetterInstead() {
        val (root, rec) = setup(KbConfig(glide = false))
        val tv = root.typing; val a = center(tv, 'h'); val b = center(tv, 'l')
        touch(tv, MotionEvent.ACTION_DOWN, a.x, a.y)
        for (s in 1..8) touch(tv, MotionEvent.ACTION_MOVE, a.x + (b.x - a.x) * s / 8f, a.y)
        touch(tv, MotionEvent.ACTION_UP, b.x, b.y)
        assertTrue(rec.log.toString(), rec.log.none { it.startsWith("GLIDE") }); assertEquals(1, rec.log.size)
    }

    @Test fun micKeyHoldReportsDownUp() {
        val (root, rec) = setup()
        val tv = root.typing; val m = tv.keyCenter(KeyKind.MIC)!!
        touch(tv, MotionEvent.ACTION_DOWN, m.x, m.y); touch(tv, MotionEvent.ACTION_UP, m.x, m.y)
        assertEquals(listOf("MIC:true", "MIC:false"), rec.log)
    }

    @Test fun backspaceKeyAndEnterAndGlobeWork() {
        val (root, rec) = setup(); val tv = root.typing
        val bs = tv.keyCenter(KeyKind.BACKSPACE)!!; tap(tv, bs.x, bs.y)
        val en = tv.keyCenter(KeyKind.ENTER)!!; tap(tv, en.x, en.y)
        val gl = tv.keyCenter(KeyKind.GLOBE)!!; tap(tv, gl.x, gl.y)
        assertEquals(listOf("BS", "ENTER", "GLOBE:false"), rec.log)
    }

    @Test fun symbolsPageSwitchAndBack() {
        val (root, rec) = setup(); val tv = root.typing
        val sy = tv.keyCenter(KeyKind.SYMBOLS)!!; tap(tv, sy.x, sy.y)
        assertNull("letters gone on the symbols page", tv.letterCenters()['a'])
        val ab = tv.keyCenter(KeyKind.ABC)!!; tap(tv, ab.x, ab.y)
        assertNotNull(tv.letterCenters()['a']); assertTrue(rec.log.isEmpty())
    }

    @Test fun twoFingerRollTypesBothLetters() {
        val (root, rec) = setup(KbConfig(glide = true)); val tv = root.typing
        val a = center(tv, 'f'); val b = center(tv, 'j'); val t = SystemClock.uptimeMillis()
        val e1 = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, a.x, a.y, 0); tv.dispatchTouchEvent(e1)
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }, MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = a.x; y = a.y }, MotionEvent.PointerCoords().apply { x = b.x; y = b.y })
        val e2 = MotionEvent.obtain(t, t + 5, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0); tv.dispatchTouchEvent(e2)
        val e3 = MotionEvent.obtain(t, t + 10, MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0); tv.dispatchTouchEvent(e3)
        val e4 = MotionEvent.obtain(t, t + 15, MotionEvent.ACTION_UP, 1, arrayOf(props[1]), arrayOf(coords[1]), 0, 0, 1f, 1f, 0, 0, 0, 0); tv.dispatchTouchEvent(e4)
        assertEquals(listOf("T:f", "T:j"), rec.log)
    }

    @Test fun toolbarButtonsSwitchModes() {
        val (root, _) = setup()
        assertEquals(KeyboardRoot.Mode.TYPE, root.mode)
        root.setMode(KeyboardRoot.Mode.EDIT); assertEquals(KeyboardRoot.Mode.EDIT, root.mode)
        root.setMode(KeyboardRoot.Mode.VOICE); assertEquals(KeyboardRoot.Mode.VOICE, root.mode)
    }

    private fun longPress(tv: TypingView, p: Pt, moveDx: Float = 0f) {
        touch(tv, MotionEvent.ACTION_DOWN, p.x, p.y)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(700))
        if (moveDx != 0f) touch(tv, MotionEvent.ACTION_MOVE, p.x + moveDx, p.y)
        touch(tv, MotionEvent.ACTION_UP, p.x + moveDx, p.y)
    }

    @Test fun longPressDotReleasedInPlaceTypesDot() {
        val (root, rec) = setup(); val tv = root.typing; val p = tv.charKeyCenter(".")!!
        longPress(tv, p); assertEquals(listOf("T:."), rec.log)
    }
    @Test fun longPressDotSlideLeftTypesExclamation() {
        val (root, rec) = setup(); val tv = root.typing; val p = tv.charKeyCenter(".")!!
        longPress(tv, p, -tv.keyWidthPx() * 1.1f); assertEquals(listOf("T:!"), rec.log)
    }
    @Test fun longPressDotSlideRightTypesQuestionMark() {
        val (root, rec) = setup(); val tv = root.typing; val p = tv.charKeyCenter(".")!!
        longPress(tv, p, tv.keyWidthPx() * 1.1f); assertEquals(listOf("T:?"), rec.log)
    }
    @Test fun longPressDotOffersNothingElse() {
        val (root, rec) = setup(); val tv = root.typing; val p = tv.charKeyCenter(".")!!
        for (dx in listOf(-3f, -2f, 2f, 3f)) { rec.log.clear(); longPress(tv, p, tv.keyWidthPx() * dx); assertTrue("dx=$dx -> ${rec.log}", rec.log == listOf("T:!") || rec.log == listOf("T:?")) }
    }
    @Test fun commaLongPressIsUnchanged() {
        val (root, rec) = setup(); val tv = root.typing; val p = tv.charKeyCenter(",")!!
        longPress(tv, p, tv.keyWidthPx() * 1.1f); assertEquals(listOf("T:;"), rec.log)     // comma popup keeps its original , and ; choices
    }

    // ---- copied text / screenshot chip in the suggestion bar ---------------------------------------------------------
    private fun chipOf(root: KeyboardRoot) = root.findViewWithTag<View>("clipChip")

    @Test fun copiedTextChipReplacesSuggestionsWhenNoWordIsBeingTyped() {
        val (root, _) = setup(); root.setClipChip(ClipChip.Text("Meeting at 5pm in room 204", 0))
        assertEquals(View.VISIBLE, chipOf(root).visibility)
        root.setSuggestions(Strip(listOf(Sug("the", Sug.Kind.NEXT), Sug("you", Sug.Kind.NEXT), Sug("I", Sug.Kind.NEXT)), 1))
        assertEquals("next-word suggestions do not hide it", View.VISIBLE, chipOf(root).visibility)
    }
    @Test fun chipHidesWhileAWordIsBeingTyped() {
        val (root, _) = setup(); root.setClipChip(ClipChip.Text("hello", 0))
        root.setSuggestions(Strip(listOf(Sug("\u201Cteh\u201D", Sug.Kind.LITERAL, "teh"), Sug("the", Sug.Kind.CORRECTION)), 1))
        assertEquals(View.GONE, chipOf(root).visibility)
        root.setSuggestions(Strip(emptyList(), -1)); assertEquals(View.VISIBLE, chipOf(root).visibility)
    }
    @Test fun noChipMeansNoChipView() { val (root, _) = setup(); assertEquals(View.GONE, chipOf(root).visibility); root.setClipChip(ClipChip.Text("x", 0)); root.setClipChip(null); assertEquals(View.GONE, chipOf(root).visibility) }
    @Test fun tappingTheChipPastes() { val (root, rec) = setup(); root.setClipChip(ClipChip.Text("Thanks!", 0)); chipOf(root).performClick(); assertEquals(listOf("CHIP:Thanks!"), rec.log) }
    @Test fun closeButtonDismisses() { val (root, rec) = setup(); root.setClipChip(ClipChip.Text("Thanks!", 0)); root.findViewWithTag<View>("clipChipClose").performClick(); assertEquals(listOf("CHIPX"), rec.log) }
    @Test fun imageChipShowsAndIsTappable() {
        val (root, rec) = setup()
        val img = ClipChip.Image(android.net.Uri.parse("content://media/external/images/media/1"), "image/png", "Screenshot", 0)
        img.thumb = android.graphics.Bitmap.createBitmap(40, 80, android.graphics.Bitmap.Config.ARGB_8888)
        root.setClipChip(img); assertEquals(View.VISIBLE, chipOf(root).visibility); chipOf(root).performClick(); assertEquals(listOf("CHIP:image"), rec.log)
    }
    @Test fun chipPreviewIsOneShortLine() {
        assertEquals("first line", ClipChip.Text("  first line \nsecond line", 0).preview)
        assertTrue(ClipChip.Text("x".repeat(200), 0).preview.length <= 60)
    }
    @Test fun screenshotFileNamesAreRecognised() {
        assertTrue(ScreenshotWatcher.isScreenshot("Screenshot_20241201-101500.png", null))
        assertTrue(ScreenshotWatcher.isScreenshot("IMG_0001.png", "Pictures/Screenshots/"))
        assertTrue(ScreenshotWatcher.isScreenshot("screen_shot-2024.jpg", null))
        assertFalse(ScreenshotWatcher.isScreenshot("IMG_20241201_101500.jpg", "DCIM/Camera/"))
        assertFalse(ScreenshotWatcher.isScreenshot(null, null))
    }

    @Test fun renderStatesForReview() {
        val sugg = Strip(listOf(Sug("\u201Csignifcant\u201D", Sug.Kind.LITERAL, "signifcant"), Sug("significant", Sug.Kind.CORRECTION), Sug("significantly", Sug.Kind.COMPLETION)), 1)
        fun fresh(): KeyboardRoot { val (r, _) = setup(); return r }
        fun remeasure(r: KeyboardRoot) { r.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); r.layout(0, 0, r.measuredWidth, r.measuredHeight) }
        fresh().also { it.setSuggestions(sugg); remeasure(it); screenshot(it, "v2_typing_suggestions") }
        fresh().also { it.showTools(true); remeasure(it); screenshot(it, "v2_pills") }
        fresh().also { it.setMode(KeyboardRoot.Mode.EDIT); remeasure(it); screenshot(it, "v2_text_editing") }
        fresh().also { it.setClipChip(ClipChip.Text("Meeting at 5pm in room 204, bring the laptop", 0)); remeasure(it); screenshot(it, "v3_chip_text") }
        fresh().also { val im = ClipChip.Image(android.net.Uri.parse("content://x/1"), "image/png", "Screenshot", 0); im.thumb = android.graphics.Bitmap.createBitmap(60, 120, android.graphics.Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).drawColor(0xFF3B82F6.toInt()) }; it.setClipChip(im); remeasure(it); screenshot(it, "v3_chip_image") }
        fresh().also { it.setClips(listOf("Meeting at 5pm in room 204", "https://example.com/a/long/link/that/keeps/going", "+91 98765 43210", "Thanks!")); it.setMode(KeyboardRoot.Mode.CLIPBOARD); remeasure(it); screenshot(it, "v2_clipboard") }
        fresh().also { it.setMode(KeyboardRoot.Mode.THEMES); remeasure(it); screenshot(it, "v2_themes") }
        fresh().also { it.setMode(KeyboardRoot.Mode.VOICE); remeasure(it); screenshot(it, "v2_voice") }
        val (r, _) = setup(KbConfig(themeName = "light")); r.setSuggestions(sugg); remeasure(r); screenshot(r, "v2_light")
    }

    @Test fun rendersAllThemesAndPanels() {
        for (t in Themes.all) { val (root, _) = setup(KbConfig(themeName = t.name)); screenshot(root, "type_${t.name}") }
        val (root, _) = setup(KbConfig(numberRow = false, cornerDp = 4, font = "serif", oneHanded = "right"))
        screenshot(root, "type_variant")
        val (r2, _) = setup(); r2.setMode(KeyboardRoot.Mode.EDIT); r2.setClips(listOf("hello world", "https://example.com/some/long/url")); r2.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); r2.layout(0, 0, r2.measuredWidth, r2.measuredHeight)
        screenshot(r2, "edit_panel")
        val (r3, _) = setup(); r3.setMode(KeyboardRoot.Mode.VOICE); r3.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); r3.layout(0, 0, r3.measuredWidth, r3.measuredHeight)
        screenshot(r3, "voice_panel")
        assertTrue(File("build/screenshots/type_midnight.png").length() > 1000)
    }
}

object DictHolderTestSupport {
    val dict: WordDictionary get() = TestLm.dict
    fun load() { dict.words.size }
}
