package com.localflow.stt

import java.io.File

/** Native bridge. Names must match native/whisper_jni.cpp (kept by ProGuard rules). */
object WhisperJni {
    /** True if the CPU supports ARMv8.2 dot-product instructions (needed by the fast build). */
    private fun cpuHasDotProd(): Boolean = try {
        File("/proc/cpuinfo").useLines { lines ->
            lines.any { it.startsWith("Features") && " asimddp" in it.replace("\t", " ") }
        }
    } catch (_: Exception) { false }

    val libVariant: String =
        if (android.os.Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a" || cpuHasDotProd()) "localflow_jni" else "localflow_jni_v8"

    init { System.loadLibrary(libVariant) }

    external fun version(): String
    external fun systemInfo(): String
    external fun initContext(modelPath: String): Long
    external fun freeContext(ptr: Long)
    external fun transcribe(ptr: Long, threads: Int, audio: FloatArray): String?
}
