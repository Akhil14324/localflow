package com.localflow

import android.content.Context
import android.util.Log
import com.localflow.audio.Recorder
import com.localflow.audio.Vad
import com.localflow.kb.DictHolder
import com.localflow.models.ModelManager
import com.localflow.settings.SettingsRepo
import com.localflow.stt.EngineHost
import com.localflow.stt.InferenceStats
import com.localflow.stt.WhisperException
import com.localflow.text.PostProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface DictationResult {
    data class Text(val text: String, val stats: InferenceStats?) : DictationResult
    data object NoSpeech : DictationResult
    data class Failure(val message: String) : DictationResult
}

/** PCM -> VAD gate -> Whisper -> post-processing. Shared by the keyboard and the in-app test screen. */
object Pipeline {
    private const val TAG = "Pipeline"

    /** Loads the model if needed (called when recording starts so loading overlaps with speaking). */
    suspend fun preload(ctx: Context): String? {
        val prefs = SettingsRepo.get(ctx)
        val model = withContext(Dispatchers.IO) { ModelManager.resolve(ctx, prefs.activeModel) }
            ?: return "No valid model found. Open LocalFlow and import a model."
        return try { EngineHost.whisper.load(model.file.absolutePath); null } catch (e: WhisperException) { e.message }
    }

    suspend fun run(ctx: Context, pcm: ShortArray, textBefore: () -> CharSequence?): DictationResult {
        val prefs = SettingsRepo.get(ctx)
        val speech = Vad.trim(pcm) ?: return DictationResult.NoSpeech.also { Log.i(TAG, "VAD: no speech") }
        // Whisper needs at least ~1 s of input; pad short utterances with silence.
        val padded = if (speech.size < Vad.SAMPLE_RATE) speech.copyOf(Vad.SAMPLE_RATE) else speech

        preload(ctx)?.let { return DictationResult.Failure(it) }
        return try {
            val raw = EngineHost.whisper.transcribe(Recorder.toFloat(padded))
            val proc = PostProcessor(
                PostProcessor.Options(
                    removeFillers = prefs.removeFillers,
                    removeYouKnow = prefs.removeYouKnow,
                    spokenCommands = prefs.spokenCommands,
                    dictionary = PostProcessor.parseDictionary(prefs.dictionary),
                    keepFinalPeriod = prefs.endWithPeriod,
                    isProperNoun = { w -> DictHolder.lm?.let { lm -> val id = lm.id(w); id != 0 && lm.display(id).firstOrNull()?.isUpperCase() == true } ?: false },
                )
            )
            val text = proc.process(raw, textBefore())
            if (text.isBlank()) DictationResult.NoSpeech else DictationResult.Text(text, EngineHost.whisper.lastStats)
        } catch (e: WhisperException) {
            DictationResult.Failure(e.message ?: "Transcription failed")
        } catch (e: OutOfMemoryError) {
            EngineHost.unloadNow()
            DictationResult.Failure("Out of memory - try a smaller model")
        }
    }
}
