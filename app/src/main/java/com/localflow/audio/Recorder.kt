package com.localflow.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.*

class RecorderException(message: String) : Exception(message)

/**
 * AudioRecord wrapper: 16 kHz, mono, PCM16. Reads on a background dispatcher.
 * The buffer is preallocated to [maxSeconds] so memory is bounded.
 */
class Recorder(
    private val maxSeconds: Int = 60,
    private val onFrame: (frame: ShortArray, n: Int) -> Unit = { _, _ -> },
    private val onAutoStopped: (reason: String) -> Unit = {},
) {
    private var record: AudioRecord? = null
    private var job: Job? = null
    private val buffer = ShortArray(maxSeconds * Vad.SAMPLE_RATE)
    @Volatile private var written = 0
    @Volatile private var stopRequested = false

    @SuppressLint("MissingPermission") // permission is checked by the caller (IME / Activity)
    fun start(scope: CoroutineScope) {
        val minBuf = AudioRecord.getMinBufferSize(
            Vad.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) throw RecorderException("Microphone not available on this device")
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, Vad.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, Vad.SAMPLE_RATE) // >= 0.5 s
            )
        } catch (e: Exception) {
            throw RecorderException("Cannot open microphone: ${e.message}")
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw RecorderException("Microphone unavailable (permission missing?)")
        }
        try { rec.startRecording() } catch (e: IllegalStateException) {
            rec.release(); throw RecorderException("Microphone is in use by another app")
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release(); throw RecorderException("Microphone is in use by another app")
        }
        record = rec
        job = scope.launch(Dispatchers.IO) {
            val frame = ShortArray(Vad.FRAME)
            var failReason: String? = null
            while (isActive && !stopRequested) {
                val n = rec.read(frame, 0, frame.size)
                if (n < 0) { failReason = "Microphone interrupted"; break }
                if (n == 0) continue
                val room = buffer.size - written
                val take = minOf(room, n)
                System.arraycopy(frame, 0, buffer, written, take)
                written += take
                onFrame(frame, n)
                if (take < n || written >= buffer.size) { failReason = "Maximum recording length reached"; break }
            }
            if (failReason != null && !stopRequested) onAutoStopped(failReason)
        }
    }

    /** Stops capture and returns everything recorded so far. */
    suspend fun stop(): ShortArray {
        stopRequested = true
        job?.join()
        record?.let {
            try { it.stop() } catch (_: IllegalStateException) {}
            it.release()
        }
        record = null
        return buffer.copyOf(written)
    }

    /** Aborts without returning audio. */
    fun cancel() {
        stopRequested = true
        job?.cancel()
        record?.let { try { it.stop() } catch (_: IllegalStateException) {}; it.release() }
        record = null
    }

    companion object {
        fun toFloat(pcm: ShortArray) = FloatArray(pcm.size) { pcm[it] / 32768f }
    }
}
