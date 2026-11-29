// JNI bridge to whisper.cpp. Signatures follow examples/whisper.android (lib/src/main/jni/whisper/jni.c)
// and the API declared in native/whisper.cpp/include/whisper.h.
#include <jni.h>
#include <android/log.h>
#include <string>
#include "whisper.h"

#define TAG "LocalFlowJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_localflow_stt_WhisperJni_version(JNIEnv *env, jobject) {
    std::string v = std::string("whisper.cpp ") + whisper_version();
    LOGI("%s", v.c_str());
    return env->NewStringUTF(v.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_localflow_stt_WhisperJni_systemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_com_localflow_stt_WhisperJni_initContext(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_localflow_stt_WhisperJni_freeContext(JNIEnv *, jobject, jlong ptr) {
    if (ptr != 0) whisper_free(reinterpret_cast<whisper_context *>(ptr));
}

// Returns the concatenated transcript, or null on failure.
JNIEXPORT jstring JNICALL
Java_com_localflow_stt_WhisperJni_transcribe(JNIEnv *env, jobject, jlong ptr, jint threads, jfloatArray audio) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (!ctx) return nullptr;
    jfloat *samples = env->GetFloatArrayElements(audio, nullptr);
    const jsize n = env->GetArrayLength(audio);

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.print_realtime = false;
    p.print_progress = false;
    p.print_timestamps = false;
    p.print_special = false;
    p.translate = false;
    p.language = "en";
    p.n_threads = threads;
    p.no_context = true;
    p.single_segment = true;
    p.suppress_blank = true;
    p.suppress_nst = true;

    int rc = whisper_full(ctx, p, samples, n);
    env->ReleaseFloatArrayElements(audio, samples, JNI_ABORT);
    if (rc != 0) {
        LOGI("whisper_full failed rc=%d", rc);
        return nullptr;
    }
    std::string out;
    const int segs = whisper_full_n_segments(ctx);
    for (int i = 0; i < segs; i++) out += whisper_full_get_segment_text(ctx, i);
    return env->NewStringUTF(out.c_str());
}

}
