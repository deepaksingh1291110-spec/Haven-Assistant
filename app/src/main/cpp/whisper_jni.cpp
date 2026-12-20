#include <jni.h>
#include <mutex>
#include <string>
#include "whisper.h"

namespace {
std::mutex g_whisper_mutex;
whisper_context *g_whisper_ctx = nullptr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_haven_assistant_SttEngine_nativeInit(
    JNIEnv *env,
    jobject /* thiz */,
    jstring model_path_j
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (g_whisper_ctx != nullptr) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
    }

    const char *model_path = env->GetStringUTFChars(model_path_j, nullptr);
    if (model_path == nullptr) return JNI_FALSE;

    whisper_context_params cparams = whisper_context_default_params();
    g_whisper_ctx = whisper_init_from_file_with_params(model_path, cparams);
    env->ReleaseStringUTFChars(model_path_j, model_path);

    return g_whisper_ctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_haven_assistant_SttEngine_nativeFree(
    JNIEnv * /* env */,
    jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (g_whisper_ctx != nullptr) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_haven_assistant_SttEngine_nativeTranscribe(
    JNIEnv *env,
    jobject /* thiz */,
    jfloatArray samples_j,
    jstring language_j,
    jint threads_j
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (g_whisper_ctx == nullptr) {
        return env->NewStringUTF("");
    }

    const jsize n_samples = env->GetArrayLength(samples_j);
    if (n_samples <= 0) {
        return env->NewStringUTF("");
    }

    jfloat *samples = env->GetFloatArrayElements(samples_j, nullptr);
    if (samples == nullptr) {
        return env->NewStringUTF("");
    }

    const char *lang = env->GetStringUTFChars(language_j, nullptr);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads_j > 0 ? threads_j : 4;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.no_context = true;
    params.single_segment = false;
    params.language = (lang != nullptr && lang[0] != '\0') ? lang : "en";

    const int rc = whisper_full(g_whisper_ctx, params, samples, n_samples);

    if (lang != nullptr) {
        env->ReleaseStringUTFChars(language_j, lang);
    }
    env->ReleaseFloatArrayElements(samples_j, samples, JNI_ABORT);

    if (rc != 0) {
        return env->NewStringUTF("");
    }

    std::string out;
    const int n_segments = whisper_full_n_segments(g_whisper_ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char *seg = whisper_full_get_segment_text(g_whisper_ctx, i);
        if (seg != nullptr) {
            out += seg;
        }
    }

    return env->NewStringUTF(out.c_str());
}

// Android CPU-only build stubs for optional Apple Neural Engine (ANEForge) symbols
// referenced by recent whisper.cpp src/whisper.cpp when compiled directly.
extern "C" {
__attribute__((weak)) void * whisper_aneforge_init(const char * /*path_model*/) {
    return nullptr;
}
__attribute__((weak)) void whisper_aneforge_free(void * /*ctx*/) {
}
__attribute__((weak)) void whisper_aneforge_encode(
    void * /*ctx*/,
    int /*n_mel*/,
    int /*n_len*/,
    const float * /*mel*/,
    float * /*out*/
) {
}
}