#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <sched.h>
#include <sstream>
#include <string>
#include <unistd.h>
#include <vector>

#include "llama.h"

#define LOG_TAG "HavenGGUF"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
bool g_backend_ready = false;

std::atomic<bool> g_stop_flag{false};

std::string g_model_desc = "none";
std::string g_last_stats = "{}";
int g_n_ctx = 2048;
int g_n_threads = 4;

// Detect fastest CPU cluster (big/prime cores) dynamically.
// On Snapdragon 6 Gen 4 (Realme P3), this picks cores 4-7 (Cortex-A720, mask 0xf0).
void pin_to_big_cores() {
    long n_cpus = sysconf(_SC_NPROCESSORS_CONF);
    if (n_cpus <= 0 || n_cpus > 16) return;

    std::vector<long> freqs(n_cpus, 0);
    long max_freq = 0;
    for (long i = 0; i < n_cpus; ++i) {
        char path[128];
        std::snprintf(path, sizeof(path),
                      "/sys/devices/system/cpu/cpu%ld/cpufreq/cpuinfo_max_freq", i);
        FILE* f = std::fopen(path, "r");
        if (!f) continue;
        long khz = 0;
        if (std::fscanf(f, "%ld", &khz) == 1) {
            freqs[i] = khz;
            if (khz > max_freq) max_freq = khz;
        }
        std::fclose(f);
    }

    if (max_freq <= 0) return;

    // Pick every core running at >= 75% of the peak clock (excludes little A520 cores)
    long threshold = (max_freq * 75) / 100;
    cpu_set_t mask;
    CPU_ZERO(&mask);
    int selected = 0;
    for (long i = 0; i < n_cpus; ++i) {
        if (freqs[i] >= threshold) {
            CPU_SET(static_cast<int>(i), &mask);
            selected++;
        }
    }

    if (selected > 0) {
        if (sched_setaffinity(0, sizeof(mask), &mask) == 0) {
            LOGI("Pinned thread to %d big core(s) (threshold=%ld kHz)", selected, threshold);
        }
    }
}

void ensure_backend_locked() {
    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }
}

void free_locked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
    g_model_desc = "none";
}

// Check if byte sequence ends on a complete UTF-8 character boundary
bool is_valid_utf8_complete(const std::string& s) {
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        size_t need = 0;
        if (c < 0x80) need = 1;
        else if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        else return false;
        if (i + need > n) return false;
        for (size_t k = 1; k < need; ++k) {
            if ((static_cast<unsigned char>(s[i + k]) & 0xC0) != 0x80) return false;
        }
        i += need;
    }
    return true;
}

// Safe JNI UTF-8 string helper (uses Java String constructor with UTF-8 bytes)
jstring to_jstring_utf8(JNIEnv* env, const std::string& s) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(s.size()));
    if (!bytes) return nullptr;
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(s.size()),
                            reinterpret_cast<const jbyte*>(s.data()));
    jclass str_cls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(str_cls, "<init>", "([BLjava/lang/String;)V");
    jstring utf8 = env->NewStringUTF("UTF-8");
    jstring result = static_cast<jstring>(env->NewObject(str_cls, ctor, bytes, utf8));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(str_cls);
    return result;
}

// GetStringUTFChars would break emoji, so ask Java for real UTF-8 bytes.
std::string from_jstring(JNIEnv* env, jstring js) {
    if (!js) return "";
    jclass str_cls = env->FindClass("java/lang/String");
    jmethodID get_bytes = env->GetMethodID(str_cls, "getBytes", "(Ljava/lang/String;)[B");
    jstring utf8 = env->NewStringUTF("UTF-8");
    jbyteArray bytes = static_cast<jbyteArray>(env->CallObjectMethod(js, get_bytes, utf8));
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(str_cls);
    if (!bytes) return "";
    const jsize length = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(length), '\0');
    if (length > 0) {
        env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte*>(&out[0]));
    }
    env->DeleteLocalRef(bytes);
    return out;
}

std::string token_to_bytes(const llama_vocab* vocab, llama_token tok) {
    char buf[128];
    int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
    if (n > 0) {
        return std::string(buf, static_cast<size_t>(n));
    }
    if (n < 0) {
        std::string big(static_cast<size_t>(-n), '\0');
        int n2 = llama_token_to_piece(vocab, tok, &big[0], static_cast<int>(big.size()), 0, true);
        if (n2 > 0) {
            big.resize(static_cast<size_t>(n2));
            return big;
        }
    }
    return "";
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeLoad(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring j_path,
    jint n_ctx,
    jint n_threads,
    jboolean pin_big
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensure_backend_locked();
    free_locked();

    const std::string path = from_jstring(env, j_path);
    if (path.empty()) {
        LOGE("Model path is empty");
        return JNI_FALSE;
    }

    if (pin_big) {
        pin_to_big_cores();
    }

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // CPU-only (uses llama.cpp v1.1.1 default load flags)

    LOGI("Loading GGUF model: %s", path.c_str());
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (!g_model) {
        LOGE("Failed to load model: %s", path.c_str());
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    if (!g_vocab) {
        LOGE("Failed to get model vocab");
        free_locked();
        return JNI_FALSE;
    }

    g_n_ctx = (n_ctx > 128) ? n_ctx : 2048;
    g_n_threads = (n_threads > 0) ? n_threads : 4;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(g_n_ctx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    cparams.n_threads = g_n_threads;
    cparams.n_threads_batch = g_n_threads;
    cparams.no_perf = true;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to create llama context (ctx=%d)", g_n_ctx);
        free_locked();
        return JNI_FALSE;
    }

    char desc_buf[256] = {0};
    llama_model_desc(g_model, desc_buf, sizeof(desc_buf));
    g_model_desc = desc_buf;
    LOGI("Loaded model: %s (ctx=%d, threads=%d)", g_model_desc.c_str(), g_n_ctx, g_n_threads);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeUnload(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    g_stop_flag.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    free_locked();
    LOGI("Model unloaded");
}

JNIEXPORT void JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeStop(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    g_stop_flag.store(true);
}

JNIEXPORT jboolean JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeIsLoaded(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeGetModelDesc(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return to_jstring_utf8(env, g_model_desc);
}

JNIEXPORT jstring JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeGetLastStats(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return to_jstring_utf8(env, g_last_stats);
}

JNIEXPORT jboolean JNICALL
Java_com_haven_assistant_ai_llm_GgufNative_nativeGenerateStream(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring j_prompt,
    jint max_tokens,
    jfloat temp,
    jint top_k,
    jfloat top_p,
    jlong seed,
    jint n_threads,
    jboolean pin_big,
    jobject callback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx || !g_vocab || !callback) {
        LOGE("Cannot generate: model/context/callback missing");
        return JNI_FALSE;
    }

    g_stop_flag.store(false);

    if (pin_big) {
        pin_to_big_cores();
    }

    int active_threads = (n_threads > 0) ? n_threads : g_n_threads;
    llama_set_n_threads(g_ctx, active_threads, active_threads);

    // Safe full memory/state reset: works cleanly for Transformers, LFM2, and Mamba2
    llama_memory_clear(llama_get_memory(g_ctx), true);

    const std::string prompt = from_jstring(env, j_prompt);
    const int reserve = std::min(std::max(static_cast<int>(max_tokens), 256), g_n_ctx / 2);
    const int n_max_prompt = std::max(64, g_n_ctx - reserve);

    // Tokenize prompt
    int n_est = -llama_tokenize(g_vocab, prompt.c_str(), static_cast<int>(prompt.size()),
                                nullptr, 0, true, true);
    if (n_est <= 0) {
        LOGE("Tokenize failed for prompt");
        return JNI_FALSE;
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_est));
    int n_prompt = llama_tokenize(g_vocab, prompt.c_str(), static_cast<int>(prompt.size()),
                                  prompt_tokens.data(), static_cast<int>(prompt_tokens.size()),
                                  true, true);
    if (n_prompt <= 0) {
        LOGE("Tokenize produced no tokens");
        return JNI_FALSE;
    }
    prompt_tokens.resize(static_cast<size_t>(n_prompt));
    if (n_prompt > n_max_prompt) {
        // Drop from the middle: the system prompt is first, the latest message is last.
        const int head = n_max_prompt / 4;
        const int excess = n_prompt - n_max_prompt;
        prompt_tokens.erase(prompt_tokens.begin() + head,
                            prompt_tokens.begin() + head + excess);
        n_prompt = n_max_prompt;
    }

    jclass cb_cls = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_cls, "onToken", "(Ljava/lang/String;)V");
    if (!on_token) {
        env->DeleteLocalRef(cb_cls);
        LOGE("Callback missing onToken(String)");
        return JNI_FALSE;
    }

    // Build sampler chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    if (temp <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        if (top_k > 0) llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
        if (top_p > 0.0f && top_p < 1.0f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(
            static_cast<uint32_t>(seed >= 0 ? seed : LLAMA_DEFAULT_SEED)));
    }

    auto t0 = std::chrono::steady_clock::now();

    // Prefill prompt in chunks of 256 tokens
    const int chunk_size = 256;
    for (int pos = 0; pos < n_prompt; pos += chunk_size) {
        if (g_stop_flag.load()) {
            llama_sampler_free(smpl);
            env->DeleteLocalRef(cb_cls);
            return JNI_TRUE;
        }
        int take = std::min(chunk_size, n_prompt - pos);
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + pos, take);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("Prompt decode failed at pos=%d", pos);
            llama_sampler_free(smpl);
            env->DeleteLocalRef(cb_cls);
            return JNI_FALSE;
        }
    }

    auto t1 = std::chrono::steady_clock::now();

    int n_gen = 0;
    const int limit = (max_tokens > 0) ? max_tokens : 256;
    const int max_total = std::max(0, g_n_ctx - n_prompt - 1);
    const int gen_cap = std::min(limit, max_total);

    std::string utf8_buf;
    llama_token curr_tok = 0;

    while (n_gen < gen_cap && !g_stop_flag.load()) {
        curr_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, curr_tok)) {
            break;
        }

        std::string piece = token_to_bytes(g_vocab, curr_tok);
        if (!piece.empty()) {
            utf8_buf += piece;
            if (is_valid_utf8_complete(utf8_buf)) {
                jstring jt = to_jstring_utf8(env, utf8_buf);
                if (jt) {
                    env->CallVoidMethod(callback, on_token, jt);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                        g_stop_flag.store(true);
                    }
                    env->DeleteLocalRef(jt);
                }
                utf8_buf.clear();
            }
        }

        llama_batch next_batch = llama_batch_get_one(&curr_tok, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            LOGE("Token decode failed at gen=%d", n_gen);
            break;
        }
        n_gen++;
    }

    // Flush any remaining complete UTF-8 bytes
    if (!utf8_buf.empty() && is_valid_utf8_complete(utf8_buf)) {
        jstring jt = to_jstring_utf8(env, utf8_buf);
        if (jt) {
            env->CallVoidMethod(callback, on_token, jt);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                g_stop_flag.store(true);
            }
            env->DeleteLocalRef(jt);
        }
    }

    auto t2 = std::chrono::steady_clock::now();
    double prompt_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();
    double gen_ms = std::chrono::duration<double, std::milli>(t2 - t1).count();
    double tps = (gen_ms > 0.0 && n_gen > 0) ? (n_gen / (gen_ms / 1000.0)) : 0.0;
    double pp_tps = (prompt_ms > 0.0 && n_prompt > 0) ? (n_prompt / (prompt_ms / 1000.0)) : 0.0;

    std::ostringstream oss;
    oss.precision(2);
    oss << std::fixed
        << "{\"prompt_tokens\":" << n_prompt
        << ",\"prompt_ms\":" << prompt_ms
        << ",\"prompt_tps\":" << pp_tps
        << ",\"gen_tokens\":" << n_gen
        << ",\"gen_ms\":" << gen_ms
        << ",\"tokens_per_sec\":" << tps
        << ",\"stopped\":" << (g_stop_flag.load() ? "true" : "false")
        << "}";
    g_last_stats = oss.str();

    LOGI("Done: %s", g_last_stats.c_str());

    llama_sampler_free(smpl);
    env->DeleteLocalRef(cb_cls);
    return JNI_TRUE;
}

} // extern "C"
