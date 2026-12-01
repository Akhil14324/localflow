package com.localflow.ime

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.graphics.BitmapFactory
import android.util.Size
import androidx.core.view.WindowCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.localflow.DictationResult
import com.localflow.Pipeline
import com.localflow.audio.Recorder
import com.localflow.audio.RecorderException
import com.localflow.audio.SilenceDetector
import com.localflow.audio.Vad
import com.localflow.kb.*
import com.localflow.settings.Prefs
import com.localflow.settings.SettingsRepo
import com.localflow.stt.EngineHost
import com.localflow.text.PostProcessor
import com.localflow.ui.MainActivity
import kotlinx.coroutines.*
import kotlin.math.abs

class LocalFlowIME : InputMethodService(), KeyboardHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var root: KeyboardRoot? = null
    private var prefs = Prefs()
    private var kb = KbConfig()

    // field state
    private var passwordField = false
    private var noSuggest = false
    private var selectMode = false

    // typing state
    private val editor = TextEditor({ currentInputConnection }, { kb }, { DictHolder.predictor }, { DictHolder.decoder }, { DictHolder.user }, { !passwordField && !noSuggest })
    private val clips = ArrayList<String>()
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var freshChip: ClipChip? = null           // newest copied text / screenshot, shown in the suggestion bar
    private var shots: ScreenshotWatcher? = null
    private var ignoreNextClip = false
    private val expireChip = Runnable { freshChip = null; applyChip() }

    // voice state
    private var state = KbState.IDLE
    private var recorder: Recorder? = null
    private var silence: SilenceDetector? = null
    private var preloadJob: Job? = null
    private var pipelineJob: Job? = null
    private var micDownAt = 0L
    private var frameCount = 0
    private var focusRequest: AudioFocusRequest? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            prefs = SettingsRepo.get(this@LocalFlowIME)
            applyKbConfig(SettingsRepo.getKb(this@LocalFlowIME))
        }
        scope.launch(Dispatchers.Default) {
            try { DictHolder.load(this@LocalFlowIME) } catch (_: Throwable) {}
            withContext(Dispatchers.Main) { afterEdit() }       // show predictions as soon as the model is ready
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val l = ClipboardManager.OnPrimaryClipChangedListener { onClipChanged(cm) }
        clipListener = l; cm.addPrimaryClipChangedListener(l)
    }

    override fun onCreateInputView(): View = KeyboardRoot(this, this).also {
        root = it; it.applyConfig(kb); it.setClips(clips.toList()); refreshIdleState(); afterEdit()
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        passwordField = isPasswordField(info)
        applyChip(); updateScreenshotWatcher(); applyWindowColors()
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        noSuggest = passwordField || cls != InputType.TYPE_CLASS_TEXT && cls != 0 ||
            (cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_URI ||
                v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_FILTER)) ||
            (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
        selectMode = false; root?.setSelecting(false); editor.reset()
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) root?.typing?.openSymbols()
        else root?.typing?.resetPage()
        scope.launch {
            prefs = SettingsRepo.get(this@LocalFlowIME)
            val k = SettingsRepo.getKb(this@LocalFlowIME)
            if (k != kb) applyKbConfig(k)
            refreshIdleState(); afterEdit()
        }
        if (state != KbState.TRANSCRIBING) { if (state == KbState.RECORDING) cancelRecording(); refreshIdleState() }
        afterEdit()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        DictHolder.user?.saveIfDirty(force = true)
        cancelRecording()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candStart: Int, candEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candStart, candEnd)
        editor.selectionChanged(newSelStart, newSelEnd)
        afterEdit()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val low = level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW..ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (low && state != KbState.RECORDING && state != KbState.TRANSCRIBING) EngineHost.unloadNow()
    }

    override fun onDestroy() {
        shots?.stop(); main.removeCallbacks(expireChip)
        DictHolder.user?.saveIfDirty(force = true)
        cancelRecording()
        clipListener?.let { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).removePrimaryClipChangedListener(it) }
        scope.cancel()
        super.onDestroy()
    }

    private fun isPasswordField(info: EditorInfo?): Boolean {
        val t = info?.inputType ?: return false
        val cls = t and InputType.TYPE_MASK_CLASS
        val v = t and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    // ==================================================================================================
    // Typing
    // ==================================================================================================

    /** Updates auto-shift and the suggestion strip from the text around the cursor. */
    private fun afterEdit() {
        val r = root ?: return
        val ic = currentInputConnection
        if (ic == null) { r.setSuggestions(Strip(emptyList(), -1)); return }
        val info = currentInputEditorInfo
        val caps = kb.autoCap && !passwordField && info != null && ic.getCursorCapsMode(Caps.requested(info.inputType, kb.capEveryWord)) != 0
        r.setAutoShift(caps)
        if (!kb.suggestions || noSuggest) { r.setSuggestions(Strip(emptyList(), -1)); return }
        r.setSuggestions(editor.suggestions())
    }

    override fun onText(text: String) { editor.text(text) }

    override fun onBackspace() {
        if (editor.backspace()) return          // undid an autocorrect
        editor.forgetLast()
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun onSpace() { editor.space(SystemClock.uptimeMillis()) }

    override fun onEnter() {
        val ic = currentInputConnection ?: return
        editor.beforeEnter()
        val info = currentInputEditorInfo
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noEnterAction = info?.imeOptions?.and(EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && !noEnterAction) ic.performEditorAction(action)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    override fun onCursorMove(steps: Int) {
        val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(steps)) { sendKey(code, if (selectMode) KeyEvent.META_SHIFT_ON else 0) }
    }

    private fun sendKey(code: Int, meta: Int = 0) {
        val ic = currentInputConnection ?: return
        val t = SystemClock.uptimeMillis()
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta))
    }

    override fun onGlide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int) {
        editor.glide(path, centers, keyW, shift)?.let { root?.setSuggestions(it) }
    }

    override fun onSuggestion(s: Sug) { editor.pickSuggestion(s) }

    // ==================================================================================================
    // Edit panel (select all / cut / copy / paste / undo / cursor keys)
    // ==================================================================================================

    override fun onSelectMode(on: Boolean) { selectMode = on }

    override fun onClearClips() { clips.clear(); root?.setClips(emptyList()) }

    override fun onThemeChosen(name: String) = saveConfig(kb.copy(themeName = name))

    override fun onCycleOneHanded() {
        saveConfig(kb.copy(oneHanded = when (kb.oneHanded) { "off" -> "left"; "left" -> "right"; else -> "off" }))
    }

    // ==================================================================================================
    // Fresh clipboard item / screenshot in the suggestion bar, window colours
    // ==================================================================================================

    private fun applyKbConfig(k: KbConfig) {
        kb = k; root?.applyConfig(k)
        applyChip(); updateScreenshotWatcher(); applyWindowColors()
    }

    /** Colours the system navigation bar under the keyboard like the keyboard itself (otherwise it stays white). */
    private fun applyWindowColors() {
        val w = window?.window ?: return
        val bg = kb.theme.background
        try {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            w.navigationBarColor = bg
            if (Build.VERSION.SDK_INT >= 28) w.navigationBarDividerColor = bg
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = contrastOn(bg) == 0xFF000000.toInt()
        } catch (_: Throwable) {}
    }

    private fun onClipChanged(cm: ClipboardManager) {
        try {
            if (ignoreNextClip) { ignoreNextClip = false; return }
            val c = cm.primaryClip ?: return
            if (c.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
            val item = c.getItemAt(0) ?: return
            val d = c.description
            val image = (0 until d.mimeTypeCount).map { d.getMimeType(it) }.firstOrNull { it.startsWith("image/") }
            val uri = item.uri
            if (image != null && uri != null) { showChip(ClipChip.Image(uri, image, "Copied image", System.currentTimeMillis())); return }
            val s = item.coerceToText(this)?.toString() ?: return
            if (s.isBlank() || s.length > 1000) return
            clips.remove(s); clips.add(0, s); while (clips.size > 15) clips.removeAt(clips.size - 1)     // memory only, never saved
            root?.setClips(clips.toList())
            showChip(ClipChip.Text(s, System.currentTimeMillis()))
        } catch (_: Exception) {}
    }

    private fun showChip(c: ClipChip) {
        freshChip = c
        main.removeCallbacks(expireChip); main.postDelayed(expireChip, ClipChip.LIFETIME_MS)
        applyChip()
        if (c is ClipChip.Image) scope.launch(Dispatchers.IO) {
            val bmp = try {
                if (Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(c.uri, Size(192, 192), null)
                else contentResolver.openInputStream(c.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) }
            } catch (_: Exception) { null }
            c.thumb = bmp
            withContext(Dispatchers.Main) { if (freshChip === c) applyChip() }
        }
    }

    private fun applyChip() {
        val c = freshChip
        val visible = c != null && kb.clipChip && !passwordField && (c !is ClipChip.Image || true)
        root?.setClipChip(if (visible) c else null)
    }

    private fun dismissChip() { freshChip = null; main.removeCallbacks(expireChip); applyChip() }

    override fun onClipChipDismissed() = dismissChip()

    override fun onClipChip(chip: ClipChip) {
        val ic = currentInputConnection ?: return
        when (chip) {
            is ClipChip.Text -> { editor.forgetLast(); ic.commitText(chip.text, 1); dismissChip() }
            is ClipChip.Image -> commitImage(chip)
        }
    }

    private fun commitImage(chip: ClipChip.Image) {
        val ic = currentInputConnection; val info = currentInputEditorInfo
        if (ic == null || info == null) return
        val accepted = EditorInfoCompat.getContentMimeTypes(info).any { ClipDescription.compareMimeTypes(chip.mime, it) }
        if (!accepted) {
            // the app has no picture input: put the picture on the clipboard so it can be pasted by hand
            try { ignoreNextClip = true; (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newUri(contentResolver, chip.label, chip.uri)) } catch (_: Exception) { ignoreNextClip = false }
            flash("This app can't take pictures here - copied, paste it manually")
            return
        }
        val ok = InputConnectionCompat.commitContent(ic, info, InputContentInfoCompat(chip.uri, ClipDescription(chip.label, arrayOf(chip.mime)), null),
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (ok) dismissChip() else flash("The app did not accept the picture")
    }

    private fun hasMediaPermission(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateScreenshotWatcher() {
        val wanted = kb.clipChip && kb.screenshotChip && hasMediaPermission()
        if (wanted && shots == null) shots = ScreenshotWatcher(this) { chip -> main.post { showChip(chip) } }.also { it.start() }
        else if (!wanted) { shots?.stop(); shots = null }
    }

    private fun saveConfig(n: KbConfig) {
        applyKbConfig(n)
        scope.launch { SettingsRepo.setKb(this@LocalFlowIME, n) }
    }

    override fun onPasteClip(text: String) { editor.forgetLast(); currentInputConnection?.commitText(text, 1); (freshChip as? ClipChip.Text)?.let { if (it.text == text) dismissChip() } }

    private fun contextOrCtrl(menuId: Int, keyCode: Int) {
        val ic = currentInputConnection ?: return
        if (!ic.performContextMenuAction(menuId)) sendKey(keyCode, KeyEvent.META_CTRL_ON)
    }

    override fun onEditAction(a: EditAction) {
        val shiftMeta = if (selectMode) KeyEvent.META_SHIFT_ON else 0
        when (a) {
            EditAction.SELECT_ALL -> contextOrCtrl(android.R.id.selectAll, KeyEvent.KEYCODE_A)
            EditAction.CUT -> contextOrCtrl(android.R.id.cut, KeyEvent.KEYCODE_X)
            EditAction.COPY -> contextOrCtrl(android.R.id.copy, KeyEvent.KEYCODE_C)
            EditAction.PASTE -> { editor.forgetLast(); contextOrCtrl(android.R.id.paste, KeyEvent.KEYCODE_V) }
            EditAction.UNDO -> sendKey(KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON)
            EditAction.REDO -> sendKey(KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
            EditAction.LEFT -> sendKey(KeyEvent.KEYCODE_DPAD_LEFT, shiftMeta)
            EditAction.RIGHT -> sendKey(KeyEvent.KEYCODE_DPAD_RIGHT, shiftMeta)
            EditAction.UP -> sendKey(KeyEvent.KEYCODE_DPAD_UP, shiftMeta)
            EditAction.DOWN -> sendKey(KeyEvent.KEYCODE_DPAD_DOWN, shiftMeta)
            EditAction.HOME -> sendKey(KeyEvent.KEYCODE_MOVE_HOME, shiftMeta)
            EditAction.END -> sendKey(KeyEvent.KEYCODE_MOVE_END, shiftMeta)
            EditAction.DELETE_WORD -> editor.deleteWord()
        }
    }

    // ==================================================================================================
    // Keys / navigation
    // ==================================================================================================

    override fun onGlobe(long: Boolean) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (long) { imm.showInputMethodPicker(); return }
        val switched = if (Build.VERSION.SDK_INT >= 28) switchToPreviousInputMethod()
        else @Suppress("DEPRECATION") imm.switchToLastInputMethod(window.window?.attributes?.token)
        if (!switched) imm.showInputMethodPicker()
    }

    override fun onOpenSettings() = openApp()

    override fun onStatusClick() { if (!hasMic() || state == KbState.ERROR) openApp() }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ==================================================================================================
    // Voice dictation (hold or toggle the mic key / voice pad)
    // ==================================================================================================

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun setState(s: KbState, msg: String? = null) { state = s; root?.setVoiceState(s, msg) }

    private fun refreshIdleState() = when {
        passwordField -> setState(KbState.DISABLED, "Dictation disabled in password fields")
        !hasMic() -> setState(KbState.ERROR, "Microphone permission needed - tap to open LocalFlow")
        else -> setState(KbState.IDLE, if (prefs.toggleMode) "Tap mic to start" else "Hold mic and speak")
    }

    private fun flash(msg: String) {
        setState(KbState.ERROR, msg)
        main.postDelayed({ if (state == KbState.ERROR) refreshIdleState() }, 2500)
    }

    override fun onMic(down: Boolean) { if (down) onMicDown() else onMicUp() }

    private fun onMicDown() {
        if (passwordField) { flash("Dictation disabled in password fields"); return }
        when (state) {
            KbState.TRANSCRIBING -> return
            KbState.RECORDING -> { if (prefs.toggleMode) stopAndTranscribe(); return }
            else -> {}
        }
        micDownAt = System.currentTimeMillis()
        startRecording()
    }

    private fun onMicUp() {
        if (prefs.toggleMode || state != KbState.RECORDING) return
        if (System.currentTimeMillis() - micDownAt < 250) { cancelRecording(); refreshIdleState(); return }
        stopAndTranscribe()
    }

    private fun startRecording() {
        if (!hasMic()) { openApp(); return }
        if (!requestFocus()) { flash("Audio is in use (call?)"); return }
        EngineHost.cancelIdle()
        val rec = Recorder(
            maxSeconds = prefs.maxRecordSec.coerceIn(5, 300),
            onFrame = { frame, n -> onFrame(frame, n) },
            onAutoStopped = { main.post { if (state == KbState.RECORDING) stopAndTranscribe() } },
        )
        try { rec.start(scope) } catch (e: RecorderException) { abandonFocus(); flash(e.message ?: "Microphone error"); return }
        recorder = rec
        silence = if (prefs.toggleMode && prefs.autoStop) SilenceDetector(2000) else null
        frameCount = 0
        setState(KbState.RECORDING, if (prefs.toggleMode) "Listening... tap mic to stop" else "Listening...")
        preloadJob = scope.launch { Pipeline.preload(this@LocalFlowIME) }
    }

    private fun onFrame(frame: ShortArray, n: Int) {
        if (++frameCount % 3 == 0) {
            val lvl = ((Vad.frameDb(frame, 0, n) + 60f) / 50f).coerceIn(0f, 1f)
            main.post { if (state == KbState.RECORDING) root?.setLevel(lvl) }
        }
        when (silence?.feed(frame, n)) {
            SilenceDetector.Event.SilenceAfterSpeech, SilenceDetector.Event.NoSpeech -> main.post { if (state == KbState.RECORDING) stopAndTranscribe() }
            else -> {}
        }
    }

    private fun cancelRecording() {
        recorder?.cancel(); recorder = null
        preloadJob?.cancel()
        abandonFocus()
        if (state == KbState.RECORDING) refreshIdleState()
    }

    private fun stopAndTranscribe() {
        val rec = recorder ?: return
        recorder = null; silence = null
        setState(KbState.TRANSCRIBING)
        pipelineJob = scope.launch {
            val pcm = rec.stop()
            abandonFocus()
            when (val result = Pipeline.run(applicationContext, pcm) { currentInputConnection?.getTextBeforeCursor(64, 0) }) {
                is DictationResult.Text -> { commitDictation(result.text); refreshIdleState() }
                DictationResult.NoSpeech -> flash("No speech detected")
                is DictationResult.Failure -> flash(result.message)
            }
            EngineHost.scheduleIdleUnload(prefs.idleUnloadSec.coerceAtLeast(5))
        }
    }

    private fun commitDictation(text: String) {
        val ic = currentInputConnection ?: run { flash("No text field focused"); return }
        editor.forgetLast()
        val before = ic.getTextBeforeCursor(1, 0)
        val out = if (PostProcessor.needsLeadingSpace(before, text)) " $text" else text
        if (!ic.commitText(out, 1)) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("LocalFlow", out))
            ic.performContextMenuAction(android.R.id.paste)
        }
    }

    private fun requestFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    main.post { if (state == KbState.RECORDING) stopAndTranscribe() }
            }.build()
        focusRequest = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() { focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }; focusRequest = null }
}
