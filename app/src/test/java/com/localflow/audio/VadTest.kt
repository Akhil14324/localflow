package com.localflow.audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class VadTest {
    private val sr = 16000
    private fun silence(ms: Int, noise: Int = 20, seed: Int = 1): ShortArray {
        val r = Random(seed); return ShortArray(sr * ms / 1000) { (r.nextInt(-noise, noise + 1)).toShort() }
    }
    private fun tone(ms: Int, amp: Int = 6000): ShortArray =
        ShortArray(sr * ms / 1000) { (amp * sin(2 * PI * 220 * it / sr)).toInt().toShort() }

    @Test fun pureSilenceHasNoSpeech() = assertNull(Vad.trim(silence(3000)))
    @Test fun tooShortIsNoSpeech() = assertNull(Vad.trim(ShortArray(100)))
    @Test fun emptyIsNoSpeech() = assertNull(Vad.trim(ShortArray(0)))
    @Test fun brieClickIsNotSpeech() = assertNull(Vad.trim(silence(1000) + tone(40) + silence(1000, seed = 2)))

    @Test fun trimsLeadingAndTrailingSilence() {
        val pcm = silence(2000) + tone(1500) + silence(2000, seed = 3)
        val out = Vad.trim(pcm)!!
        assertTrue("shorter than input", out.size < pcm.size)
        assertTrue("keeps the speech", out.size >= sr * 1500 / 1000)
        assertTrue("not much more than speech + padding", out.size <= sr * (1500 + 700) / 1000)
    }

    @Test fun keepsSpeechOnlyAudio() {
        val out = Vad.trim(tone(2000))!!
        assertTrue(out.size >= sr * 2000 / 1000 - Vad.FRAME * 5)
    }

    @Test fun silenceDetectorFiresAfterSpeech() {
        val d = SilenceDetector(silenceMs = 1000)
        val frame = ShortArray(Vad.FRAME)
        var ev = SilenceDetector.Event.None
        val sil = silence(400); val sp = tone(600); val tail = silence(1500, seed = 4)
        for (chunk in listOf(sil, sp)) for (i in 0 until chunk.size / Vad.FRAME) {
            System.arraycopy(chunk, i * Vad.FRAME, frame, 0, Vad.FRAME); assertEquals(SilenceDetector.Event.None, d.feed(frame, Vad.FRAME))
        }
        for (i in 0 until tail.size / Vad.FRAME) {
            System.arraycopy(tail, i * Vad.FRAME, frame, 0, Vad.FRAME)
            ev = d.feed(frame, Vad.FRAME); if (ev != SilenceDetector.Event.None) break
        }
        assertEquals(SilenceDetector.Event.SilenceAfterSpeech, ev)
    }

    @Test fun silenceDetectorTimesOutWithoutSpeech() {
        val d = SilenceDetector(silenceMs = 1000, noSpeechTimeoutMs = 2000)
        val s = silence(3000); val frame = ShortArray(Vad.FRAME); var ev = SilenceDetector.Event.None
        for (i in 0 until s.size / Vad.FRAME) {
            System.arraycopy(s, i * Vad.FRAME, frame, 0, Vad.FRAME)
            ev = d.feed(frame, Vad.FRAME); if (ev != SilenceDetector.Event.None) break
        }
        assertEquals(SilenceDetector.Event.NoSpeech, ev)
    }
}
