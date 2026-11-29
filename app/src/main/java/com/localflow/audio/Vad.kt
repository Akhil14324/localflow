package com.localflow.audio

import kotlin.math.log10
import kotlin.math.sqrt

/** Energy-based voice activity detection (M6, step 1). Pure Kotlin, unit tested. */
object Vad {
    const val SAMPLE_RATE = 16000
    const val FRAME = 320                     // 20 ms
    private const val MIN_DB = -48f           // absolute floor for the speech threshold (dBFS)
    private const val MARGIN_DB = 10f         // speech must be this far above the noise floor
    private const val PAD_FRAMES = 12         // 240 ms kept on both sides of speech
    private const val MIN_SPEECH_FRAMES = 8   // 160 ms of speech needed, else "no speech"

    fun frameDb(buf: ShortArray, start: Int, n: Int): Float {
        if (n <= 0) return -120f
        var sum = 0.0
        for (i in start until start + n) { val v = buf[i] / 32768.0; sum += v * v }
        val rms = sqrt(sum / n)
        return if (rms < 1e-6) -120f else (20 * log10(rms)).toFloat()
    }

    private const val MAX_THRESHOLD_DB = -35f // if the whole clip is loud (no silence to calibrate on), still accept it
    fun threshold(noiseFloorDb: Float) = maxOf(minOf(noiseFloorDb + MARGIN_DB, MAX_THRESHOLD_DB), MIN_DB)

    /** Returns the audio with leading/trailing silence trimmed, or null if no speech was found. */
    fun trim(pcm: ShortArray): ShortArray? {
        val frames = pcm.size / FRAME
        if (frames < MIN_SPEECH_FRAMES) return null
        val db = FloatArray(frames) { frameDb(pcm, it * FRAME, FRAME) }
        val sorted = db.sorted()
        val floor = sorted[(frames * 0.1f).toInt().coerceIn(0, frames - 1)]
        val thr = threshold(floor)
        val speech = BooleanArray(frames) { db[it] > thr }
        // A frame counts as speech onset/offset only if >=3 of the 5 frames from there are speech.
        fun dense(i: Int): Boolean {
            var c = 0
            for (j in i until minOf(i + 5, frames)) if (speech[j]) c++
            return c >= 3
        }
        var first = -1
        var last = -1
        for (i in 0 until frames) if (speech[i] && dense(i)) { if (first < 0) first = i; last = i }
        if (first < 0) return null
        last = minOf(frames - 1, last + 4)
        if (speech.count { it } < MIN_SPEECH_FRAMES) return null
        val from = maxOf(0, first - PAD_FRAMES) * FRAME
        val to = minOf(frames, last + 1 + PAD_FRAMES) * FRAME
        return pcm.copyOfRange(from, to)
    }
}

/**
 * Streaming silence detector for toggle mode auto-stop.
 * Fires [Event.SilenceAfterSpeech] after [silenceMs] of quiet following speech, and
 * [Event.NoSpeech] if nothing was said for [noSpeechTimeoutMs].
 */
class SilenceDetector(private val silenceMs: Int = 2000, private val noSpeechTimeoutMs: Int = 8000) {
    enum class Event { None, SilenceAfterSpeech, NoSpeech }

    private var frames = 0
    private var floor = Float.MAX_VALUE
    private var speechRun = 0
    private var heardSpeech = false
    private var quietFrames = 0

    fun feed(frame: ShortArray, n: Int): Event {
        val db = Vad.frameDb(frame, 0, n)
        frames++
        if (frames <= 15) floor = minOf(floor, db)           // calibrate on the first 300 ms
        val thr = Vad.threshold(if (floor == Float.MAX_VALUE) -60f else floor)
        val loud = db > thr
        if (loud) { speechRun++; quietFrames = 0 } else { speechRun = 0; if (heardSpeech) quietFrames++ }
        if (!heardSpeech && speechRun >= 3) heardSpeech = true
        val ms = frames * 20
        return when {
            heardSpeech && quietFrames * 20 >= silenceMs -> Event.SilenceAfterSpeech
            !heardSpeech && ms >= noSpeechTimeoutMs -> Event.NoSpeech
            else -> Event.None
        }
    }
}
