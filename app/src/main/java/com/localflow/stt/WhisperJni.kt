package com.localflow.stt

/** Native bridge. Names must match native/whisper_jni.cpp (kept by ProGuard rules). */
object WhisperJni {
    init { System.loadLibrary("localflow_jni") }

    external fun version(): String
    external fun systemInfo(): String
    external fun initContext(modelPath: String): Long
    external fun freeContext(ptr: Long)
    external fun transcribe(ptr: Long, threads: Int, audio: FloatArray): String?
}
