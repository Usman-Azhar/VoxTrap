// JNI bridge between WhisperLib.kt and the vendored whisper.cpp.
//
// The signatures match include/whisper.h in android/third_party/whisper.cpp
// (v1.9.6). Nothing here is guessed: the calls, the parameter struct and the
// segment accessors are the ones used by the "whisper" target in that checkout.

#include <jni.h>
#include <android/log.h>

#include <string>

#include "whisper.h"

#define TAG "VoxWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

namespace {

struct whisper_context * to_context(jlong ptr) {
    return reinterpret_cast<struct whisper_context *>(ptr);
}

// Copy a Java string into a std::string. Empty when the string is null.
std::string to_std_string(JNIEnv * env, jstring value) {
    if (value == nullptr) {
        return std::string();
    }
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return std::string();
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

} // namespace

extern "C" {

// long initContext(String modelPath) - 0 on failure.
JNIEXPORT jlong JNICALL
Java_com_example_voxtrap_WhisperLib_initContext(
        JNIEnv * env, jobject /* thiz */, jstring model_path) {
    try {
        if (model_path == nullptr) {
            return 0;
        }
        const char * path = env->GetStringUTFChars(model_path, nullptr);
        if (path == nullptr) {
            return 0;
        }
        struct whisper_context * ctx =
                whisper_init_from_file_with_params(path, whisper_context_default_params());
        env->ReleaseStringUTFChars(model_path, path);
        if (ctx == nullptr) {
            LOGI("initContext: could not load model");
            return 0;
        }
        return reinterpret_cast<jlong>(ctx);
    } catch (...) {
        return 0;
    }
}

// void freeContext(long ptr)
JNIEXPORT void JNICALL
Java_com_example_voxtrap_WhisperLib_freeContext(
        JNIEnv * /* env */, jobject /* thiz */, jlong ptr) {
    try {
        if (ptr != 0) {
            whisper_free(to_context(ptr));
        }
    } catch (...) {
        // Never let a C++ exception reach the JVM.
    }
}

// String transcribe(long ptr, float[] samples, String lang, int nThreads, String prompt, int audioCtx)
JNIEXPORT jstring JNICALL
Java_com_example_voxtrap_WhisperLib_transcribe(
        JNIEnv * env,
        jobject /* thiz */,
        jlong ptr,
        jfloatArray samples,
        jstring lang,
        jint n_threads,
        jstring prompt,
        jint audio_ctx) {
    try {
        struct whisper_context * ctx = to_context(ptr);
        if (ctx == nullptr || samples == nullptr) {
            return env->NewStringUTF("");
        }

        const jsize n_samples = env->GetArrayLength(samples);
        jfloat * audio = env->GetFloatArrayElements(samples, nullptr);
        if (audio == nullptr) {
            return env->NewStringUTF("");
        }

        const std::string lang_text = to_std_string(env, lang);
        const std::string prompt_text = to_std_string(env, prompt);

        struct whisper_full_params params =
                whisper_full_default_params(WHISPER_SAMPLING_GREEDY);

        // Greedy sampling, plain text, no timestamps, one segment.
        params.print_realtime   = false;
        params.print_progress   = false;
        params.print_timestamps = false;
        params.print_special    = false;
        params.translate        = false;
        params.no_context       = true;
        params.no_timestamps    = true;
        params.single_segment   = true;
        params.n_threads        = n_threads > 0 ? n_threads : 1;
        params.language         = lang_text.empty() ? nullptr : lang_text.c_str();
        params.initial_prompt   = prompt_text.empty() ? nullptr : prompt_text.c_str();
        // Smaller encoder context for short chunks; 0 keeps whisper's default.
        if (audio_ctx > 0) {
            params.audio_ctx = audio_ctx;
        }

        const int rc = whisper_full(ctx, params, audio, n_samples);
        env->ReleaseFloatArrayElements(samples, audio, JNI_ABORT);

        if (rc != 0) {
            LOGI("transcribe: whisper_full failed: %d", rc);
            return env->NewStringUTF("");
        }

        std::string text;
        const int n_segments = whisper_full_n_segments(ctx);
        for (int i = 0; i < n_segments; ++i) {
            const char * segment = whisper_full_get_segment_text(ctx, i);
            if (segment != nullptr) {
                text += segment;
            }
        }
        return env->NewStringUTF(text.c_str());
    } catch (...) {
        return env->NewStringUTF("");
    }
}

// String systemInfo()
JNIEXPORT jstring JNICALL
Java_com_example_voxtrap_WhisperLib_systemInfo(
        JNIEnv * env, jobject /* thiz */) {
    try {
        const char * info = whisper_print_system_info();
        return env->NewStringUTF(info != nullptr ? info : "");
    } catch (...) {
        return env->NewStringUTF("");
    }
}

} // extern "C"
