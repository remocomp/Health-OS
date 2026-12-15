// Minimal JNI bridge to whisper.cpp. Audio arrives as 16 kHz mono float samples held only in memory.
#include <jni.h>
#include <string>
#include <thread>
#include <android/log.h>
#include "whisper.h"

extern "C" JNIEXPORT jlong JNICALL
Java_os_health_app_voice_WhisperNative_init(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_os_health_app_voice_WhisperNative_free(JNIEnv *, jobject, jlong ctx) {
    if (ctx) whisper_free(reinterpret_cast<whisper_context *>(ctx));
}

extern "C" JNIEXPORT jstring JNICALL
Java_os_health_app_voice_WhisperNative_transcribe(JNIEnv *env, jobject, jlong ctx, jfloatArray audio,
                                                    jstring language, jstring prompt, jint threads) {
    auto *c = reinterpret_cast<whisper_context *>(ctx);
    if (!c) return env->NewStringUTF("");
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const char *lang = env->GetStringUTFChars(language, nullptr);
    const char *pr = env->GetStringUTFChars(prompt, nullptr);
    p.language = lang;
    p.translate = false;
    p.detect_language = false;
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.initial_prompt = pr;
    p.n_threads = threads > 0 ? threads : 4;

    jsize n = env->GetArrayLength(audio);
    jfloat *samples = env->GetFloatArrayElements(audio, nullptr);
    int rc = whisper_full(c, p, samples, n);
    env->ReleaseFloatArrayElements(audio, samples, JNI_ABORT);

    std::string out;
    if (rc == 0) {
        int segs = whisper_full_n_segments(c);
        for (int i = 0; i < segs; i++) out += whisper_full_get_segment_text(c, i);
    }
    env->ReleaseStringUTFChars(language, lang);
    env->ReleaseStringUTFChars(prompt, pr);
    return env->NewStringUTF(out.c_str());
}
