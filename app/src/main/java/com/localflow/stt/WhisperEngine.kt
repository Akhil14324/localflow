package com.localflow.stt

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import java.util.concurrent.Executors

class WhisperException(message: String) : Exception(message)

data class InferenceStats(val audioSec: Float, val inferenceMs: Long) {
    val rtf: Float get() = if (audioSec <= 0f) 0f else (inferenceMs / 1000f) / audioSec
}

/**
 * Kotlin wrapper over whisper.cpp. All native calls run on one dedicated background thread,
 * so they are serialized and never touch the main thread.
 */
class WhisperEngine {
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "whisper-infer") }.asCoroutineDispatcher()

    @Volatile private var ctx = 0L
    @Volatile var loadedPath: String? = null
        private set
    @Volatile var lastStats: InferenceStats? = null
        private set

    val isLoaded: Boolean get() = ctx != 0L

    suspend fun load(modelPath: String) = withContext(dispatcher) {
        if (ctx != 0L && loadedPath == modelPath) return@withContext
        freeInternal()
        val t0 = SystemClock.elapsedRealtime()
        val p = WhisperJni.initContext(modelPath)
        if (p == 0L) throw WhisperException("Could not load model (file corrupted or unsupported)")
        ctx = p
        loadedPath = modelPath
        Log.i(TAG, "Model loaded in ${SystemClock.elapsedRealtime() - t0} ms, native heap ${nativeHeapMb()} MB")
    }

    suspend fun transcribe(pcm16kMono: FloatArray): String = withContext(dispatcher) {
        if (ctx == 0L) throw WhisperException("Model not loaded")
        val t0 = SystemClock.elapsedRealtime()
        val out = WhisperJni.transcribe(ctx, THREADS, pcm16kMono)
            ?: throw WhisperException("Transcription failed")
        val st = InferenceStats(pcm16kMono.size / 16000f, SystemClock.elapsedRealtime() - t0)
        lastStats = st
        Log.i(TAG, "Transcribed %.1fs audio in %d ms, RTF=%.2f, native heap %d MB"
            .format(st.audioSec, st.inferenceMs, st.rtf, nativeHeapMb()))
        out.trim()
    }

    suspend fun unload() = withContext(dispatcher) {
        if (ctx != 0L) {
            freeInternal()
            Log.i(TAG, "Model unloaded, native heap ${nativeHeapMb()} MB")
        }
    }

    private fun freeInternal() {
        if (ctx != 0L) WhisperJni.freeContext(ctx)
        ctx = 0L
        loadedPath = null
    }

    companion object {
        const val TAG = "WhisperEngine"
        const val THREADS = 4
        fun nativeHeapMb(): Long = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
    }
}

/** Process-wide engine plus the idle-unload timer. */
object EngineHost {
    val whisper = WhisperEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleJob: Job? = null

    @Synchronized fun cancelIdle() { idleJob?.cancel(); idleJob = null }

    @Synchronized fun scheduleIdleUnload(seconds: Int) {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(seconds * 1000L)
            whisper.unload()
        }
    }

    fun unloadNow() { cancelIdle(); scope.launch { whisper.unload() } }
}
