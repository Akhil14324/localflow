package com.localflow.ime

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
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
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.localflow.DictationResult
import com.localflow.Pipeline
import com.localflow.audio.Recorder
import com.localflow.audio.RecorderException
import com.localflow.audio.SilenceDetector
import com.localflow.audio.Vad
import com.localflow.settings.Prefs
import com.localflow.settings.SettingsRepo
import com.localflow.stt.EngineHost
import com.localflow.text.PostProcessor
import com.localflow.ui.MainActivity
import kotlinx.coroutines.*
import kotlin.math.log10

class LocalFlowIME : InputMethodService(), KeyboardActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private var kb: KeyboardView? = null
    private var prefs = Prefs()
    private var state = KbState.IDLE
    private var fieldDisabled = false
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
        scope.launch { prefs = SettingsRepo.get(this@LocalFlowIME) }
    }

    override fun onCreateInputView(): View = KeyboardView(this, this).also { kb = it; refreshIdleState() }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        fieldDisabled = isPasswordField(info)
        scope.launch { prefs = SettingsRepo.get(this@LocalFlowIME) }
        if (state != KbState.TRANSCRIBING) { if (state == KbState.RECORDING) cancelRecording(); refreshIdleState() }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        cancelRecording()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val low = level in android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW..android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (low && state != KbState.RECORDING && state != KbState.TRANSCRIBING) EngineHost.unloadNow()
    }

    override fun onDestroy() {
        cancelRecording()
        scope.cancel()
        super.onDestroy()
    }

    // ---- state ---------------------------------------------------------------------------------

    private fun isPasswordField(info: EditorInfo?): Boolean {
        val t = info?.inputType ?: return false
        val cls = t and InputType.TYPE_MASK_CLASS
        val v = t and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun hasMic() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun setState(s: KbState, msg: String? = null) { state = s; kb?.setState(s, msg) }

    private fun refreshIdleState() = when {
        fieldDisabled -> setState(KbState.DISABLED, "Dictation disabled in password fields")
        !hasMic() -> setState(KbState.ERROR, "Microphone permission needed - tap to open LocalFlow")
        else -> setState(KbState.IDLE, if (prefs.toggleMode) "Tap mic to start" else "Hold mic to talk")
    }

    private fun flash(msg: String) {
        setState(KbState.ERROR, msg)
        main.postDelayed({ if (state == KbState.ERROR) refreshIdleState() }, 2500)
    }

    // ---- mic handling ----------------------------------------------------------------------------

    override fun onMicDown() {
        if (fieldDisabled) { setState(KbState.DISABLED, "Dictation disabled in password fields"); return }
        when (state) {
            KbState.TRANSCRIBING -> return                       // ignore presses while busy (no duplicate text)
            KbState.RECORDING -> { if (prefs.toggleMode) stopAndTranscribe(); return }
            else -> {}
        }
        micDownAt = System.currentTimeMillis()
        startRecording()
    }

    override fun onMicUp() {
        if (prefs.toggleMode || state != KbState.RECORDING) return
        // A very short tap in hold mode is accidental: discard instead of transcribing.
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
        try { rec.start(scope) } catch (e: RecorderException) {
            abandonFocus(); flash(e.message ?: "Microphone error"); return
        }
        recorder = rec
        silence = if (prefs.toggleMode && prefs.autoStop) SilenceDetector(2000) else null
        frameCount = 0
        setState(KbState.RECORDING, if (prefs.toggleMode) "Listening... tap to stop" else "Listening...")
        // Load the model while the user is speaking so it overlaps with recording.
        preloadJob = scope.launch { Pipeline.preload(this@LocalFlowIME) }
    }

    private fun onFrame(frame: ShortArray, n: Int) {
        if (++frameCount % 3 == 0) {
            val db = Vad.frameDb(frame, 0, n)
            val lvl = ((db + 60f) / 50f).coerceIn(0f, 1f)
            main.post { if (state == KbState.RECORDING) kb?.setLevel(lvl) }
        }
        when (silence?.feed(frame, n)) {
            SilenceDetector.Event.SilenceAfterSpeech, SilenceDetector.Event.NoSpeech ->
                main.post { if (state == KbState.RECORDING) stopAndTranscribe() }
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
            val result = Pipeline.run(applicationContext, pcm) {
                currentInputConnection?.getTextBeforeCursor(64, 0)
            }
            when (result) {
                is DictationResult.Text -> { commit(result.text); refreshIdleState() }
                DictationResult.NoSpeech -> flash("No speech detected")
                is DictationResult.Failure -> flash(result.message)
            }
            EngineHost.scheduleIdleUnload(prefs.idleUnloadSec.coerceAtLeast(5))
        }
    }

    // ---- text insertion ----------------------------------------------------------------------------

    private fun commit(text: String) {
        val ic = currentInputConnection ?: run { flash("No text field focused"); return }
        val before = ic.getTextBeforeCursor(1, 0)
        val out = if (PostProcessor.needsLeadingSpace(before, text)) " $text" else text
        if (!ic.commitText(out, 1)) {
            // Fallback for apps that handle commitText oddly: paste via clipboard.
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("LocalFlow", out))
            ic.performContextMenuAction(android.R.id.paste)
        }
    }

    // ---- keys --------------------------------------------------------------------------------------

    override fun onBackspace() { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }

    override fun onSpace() { currentInputConnection?.commitText(" ", 1) }

    override fun onEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noEnterAction = info?.imeOptions?.and(EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && !noEnterAction) {
            ic.performEditorAction(action)
        } else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    override fun onSwitchKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val switched = if (Build.VERSION.SDK_INT >= 28) switchToPreviousInputMethod()
        else @Suppress("DEPRECATION") imm.switchToLastInputMethod(window.window?.attributes?.token)
        if (!switched) imm.showInputMethodPicker()
    }

    override fun onStatusClick() {
        if (!hasMic() || state == KbState.ERROR) openApp()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- audio focus (phone calls, other apps) ------------------------------------------------------

    private fun requestFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    main.post { if (state == KbState.RECORDING) stopAndTranscribe() }
            }.build()
        focusRequest = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
