package com.localflow.kb

import org.junit.Assume.assumeTrue
import org.junit.Test

/** Parameter sweep for autocorrect thresholds (prints a table; run manually). Enable with -Dtune=true */
class TuneTest {
    @Test fun sweep() {
        assumeTrue(System.getProperty("tune") == "true" || System.getenv("TUNE") == "1")
        for (w in listOf(1.0f, 0.8f, 0.65f)) for (tr in listOf(4.5f, 3.5f)) for (pl in listOf(2.4f, 3.0f)) {
            Predictor.LM_WEIGHT = w; ErrorModel.TRANSPOSE = tr; Predictor.UNKNOWN_PER_LETTER = pl
            println("TUNE lmWeight=$w transpose=$tr perLetter=$pl")
            MisspellingBenchTest().bench(); LmEvalTest().evaluate()
        }
        Predictor.LM_WEIGHT = 0.65f; ErrorModel.TRANSPOSE = 3.5f; Predictor.UNKNOWN_PER_LETTER = 2.4f; Predictor.MARGIN = 1.5f; Predictor.AMBIGUITY = 1.0f
        return
        Predictor.UNKNOWN_PER_LETTER = 2.6f; Predictor.MARGIN = 1f; Predictor.AMBIGUITY = 1.5f
    }
}
