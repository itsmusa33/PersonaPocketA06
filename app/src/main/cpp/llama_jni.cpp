#include <jni.h>
#include <android/log.h>
#include "llama.h"

#include <algorithm>
#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <type_traits>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  "PersonaLlama", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "PersonaLlama", __VA_ARGS__)

namespace {

template <typename T, typename = void> struct has_load_mode : std::false_type {};
template <typename T> struct has_load_mode<T, std::void_t<decltype(std::declval<T&>().load_mode)>> : std::true_type {};

template <typename T, typename = void> struct has_flash_attn_type : std::false_type {};
template <typename T> struct has_flash_attn_type<T, std::void_t<decltype(std::declval<T&>().flash_attn_type)>> : std::true_type {};

template <typename T, typename = void> struct has_swa_full : std::false_type {};
template <typename T> struct has_swa_full<T, std::void_t<decltype(std::declval<T&>().swa_full)>> : std::true_type {};

template <typename T>
inline void configure_mmap(T& mp) {
    if constexpr (has_load_mode<T>::value) {
        mp.load_mode = LLAMA_LOAD_MODE_MMAP;
    } else {
        mp.use_mmap = true;
        mp.use_mlock = false;
    }
}

template <typename T>
inline void configure_context_compat(T& cp, bool enableFlashAttn) {
    if constexpr (has_flash_attn_type<T>::value) {
        cp.flash_attn_type = enableFlashAttn ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_AUTO;
    } else {
        cp.flash_attn = enableFlashAttn;
    }
    if constexpr (has_swa_full<T>::value) {
        cp.swa_full = true;
    }
}

template <typename Fn>
inline llama_sampler* call_penalties(
        Fn fn, const llama_vocab* vocab, int32_t last_n, float repeat, float freq, float present) {
    if constexpr (std::is_invocable_v<Fn, int32_t, int32_t, float, float, float>) {
        return fn(llama_vocab_n_tokens(vocab), last_n, repeat, freq, present);
    } else {
        return fn(last_n, repeat, freq, present);
    }
}

jbyteArray to_jbyte_array(JNIEnv* env, const char* data, size_t len) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (arr && len > 0) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(data));
    }
    return arr;
}

size_t complete_utf8_prefix_len(const std::string& s) {
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        size_t need = 1;
        if ((c & 0x80) == 0x00) need = 1;
        else if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        else { ++i; continue; }
        if (i + need > n) break;
        i += need;
    }
    return i;
}

std::string from_jbyte_array(JNIEnv* env, jbyteArray arr) {
    if (!arr) return "";
    jsize len = env->GetArrayLength(arr);
    if (len <= 0) return "";
    std::string out(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte*>(out.data()));
    return out;
}

std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
llama_adapter_lora* g_lora = nullptr;
std::vector<llama_token> g_cached_tokens;
std::atomic<bool> g_stop_requested{false};
std::atomic<bool> g_backend_initialized{false};

void unload_locked() {
    g_cached_tokens.clear();
    g_cached_tokens.shrink_to_fit();
    if (g_lora) {
        llama_adapter_lora_free(g_lora);
        g_lora = nullptr;
    }
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
}

llama_context* try_init_context(
        llama_model* model, uint32_t nCtx, uint32_t nBatch, uint32_t nUbatch,
        int32_t nThreads, ggml_type typeK, ggml_type typeV, bool flashAttn) {
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx;
    cp.n_batch = nBatch;
    cp.n_ubatch = nUbatch;
    cp.n_threads = nThreads;
    cp.n_threads_batch = nThreads;
    cp.type_k = typeK;
    cp.type_v = typeV;
    cp.embeddings = false;
    cp.offload_kqv = false;
    cp.no_perf = true;
    configure_context_compat(cp, flashAttn);
    return llama_init_from_model(model, cp);
}

std::vector<llama_token> tokenize_locked(const std::string& text, bool add_special) {
    int32_t max_toks = static_cast<int32_t>(text.size()) + 16;
    std::vector<llama_token> toks(max_toks);
    int32_t n = llama_tokenize(g_vocab, text.c_str(), static_cast<int32_t>(text.size()),
                               toks.data(), max_toks, add_special, true);
    if (n < 0) {
        toks.resize(-n);
        n = llama_tokenize(g_vocab, text.c_str(), static_cast<int32_t>(text.size()),
                           toks.data(), -n, add_special, true);
    }
    if (n < 0) return {};
    toks.resize(n);
    return toks;
}

std::string piece_from_token(const llama_vocab* vocab, llama_token tok) {
    char buf[256];
    int32_t n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, false);
    if (n < 0) {
        std::string big(-n, '\0');
        n = llama_token_to_piece(vocab, tok, big.data(), -n, 0, false);
        return (n > 0) ? big.substr(0, n) : "";
    }
    return (n > 0) ? std::string(buf, n) : "";
}

bool ends_with(const std::string& s, const std::string& suffix) {
    return suffix.size() <= s.size() &&
           s.compare(s.size() - suffix.size(), suffix.size(), suffix) == 0;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeLoadModel(
        JNIEnv* env, jobject, jstring jModelPath, jstring jLoraPath,
        jfloat loraScale, jint nCtx, jint nThreads, jint nBatch, jint nUbatch, jboolean ultraLowKv) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_backend_initialized.exchange(true)) {
        llama_backend_init();
    }
    unload_locked();

    const char* cModelPath = env->GetStringUTFChars(jModelPath, nullptr);
    std::string modelPath(cModelPath ? cModelPath : "");
    if (cModelPath) env->ReleaseStringUTFChars(jModelPath, cModelPath);

    std::string loraPath;
    if (jLoraPath != nullptr) {
        const char* cLora = env->GetStringUTFChars(jLoraPath, nullptr);
        if (cLora) {
            loraPath = cLora;
            env->ReleaseStringUTFChars(jLoraPath, cLora);
        }
    }

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    configure_mmap(mp);

    LOGI("Loading GGUF (min-RAM): %s (ctx=%d, threads=%d, batch=%d/%d)",
         modelPath.c_str(), nCtx, nThreads, nBatch, nUbatch);
    g_model = llama_model_load_from_file(modelPath.c_str(), mp);
    if (!g_model) {
        LOGE("llama_model_load_from_file failed");
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    if (!g_vocab) {
        unload_locked();
        return JNI_FALSE;
    }

    const uint32_t uCtx = static_cast<uint32_t>(nCtx);
    const uint32_t uBatch = static_cast<uint32_t>(nBatch);
    const uint32_t uUbatch = static_cast<uint32_t>(std::min(nBatch, nUbatch));

    if (ultraLowKv == JNI_TRUE) {
        g_ctx = try_init_context(g_model, uCtx, uBatch, uUbatch, nThreads, GGML_TYPE_Q8_0, GGML_TYPE_Q4_0, true);
    }
    if (!g_ctx) {
        g_ctx = try_init_context(g_model, uCtx, uBatch, uUbatch, nThreads, GGML_TYPE_Q8_0, GGML_TYPE_Q8_0, true);
    }
    if (!g_ctx) {
        LOGI("Falling back to F16 KV cache for model compatibility");
        g_ctx = try_init_context(g_model, uCtx, uBatch, uUbatch, nThreads, GGML_TYPE_F16, GGML_TYPE_F16, false);
    }
    if (!g_ctx) {
        LOGE("All llama_init_from_model strategies failed");
        unload_locked();
        return JNI_FALSE;
    }

    if (!loraPath.empty()) {
        g_lora = llama_adapter_lora_init(g_model, loraPath.c_str());
        if (g_lora) {
            float scale = loraScale;
            llama_adapter_lora* arr[1] = { g_lora };
            if (llama_set_adapters_lora(g_ctx, arr, 1, &scale) != 0) {
                LOGE("Failed to bind LoRA adapter");
                llama_adapter_lora_free(g_lora);
                g_lora = nullptr;
            }
        }
    }

    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeUnloadModel(JNIEnv*, jobject) {
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
}

JNIEXPORT void JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeClearCache(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
    }
    g_cached_tokens.clear();
    g_cached_tokens.shrink_to_fit();
}

JNIEXPORT void JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeStopGeneration(JNIEnv*, jobject) {
    g_stop_requested.store(true);
}

JNIEXPORT jint JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeCountTokens(JNIEnv* env, jobject, jbyteArray jTextBytes) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_vocab) return -1;
    std::string text = from_jbyte_array(env, jTextBytes);
    return static_cast<jint>(tokenize_locked(text, false).size());
}

JNIEXPORT jbyteArray JNICALL
Java_com_personapocket_engine_LlamaEngine_nativeGenerate(
        JNIEnv* env, jobject, jbyteArray jPromptBytes, jint maxTokens,
        jfloat temperature, jfloat topP, jfloat repeatPenalty,
        jobjectArray jStopStrings, jobject callbackObj) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx || !g_vocab) {
        return to_jbyte_array(env, "", 0);
    }
    g_stop_requested.store(false);

    std::string prompt = from_jbyte_array(env, jPromptBytes);

    std::vector<std::string> stops;
    if (jStopStrings != nullptr) {
        jsize nStops = env->GetArrayLength(jStopStrings);
        for (jsize i = 0; i < nStops; ++i) {
            auto js = static_cast<jstring>(env->GetObjectArrayElement(jStopStrings, i));
            const char* cs = env->GetStringUTFChars(js, nullptr);
            if (cs) {
                stops.emplace_back(cs);
                env->ReleaseStringUTFChars(js, cs);
            }
            env->DeleteLocalRef(js);
        }
    }

    jmethodID onTokenBytesMethod = nullptr;
    if (callbackObj != nullptr) {
        jclass cls = env->GetObjectClass(callbackObj);
        onTokenBytesMethod = env->GetMethodID(cls, "onTokenBytes", "([B)V");
        env->DeleteLocalRef(cls);
    }

    std::vector<llama_token> promptTokens = tokenize_locked(prompt, true);
    int32_t nCtx = static_cast<int32_t>(llama_n_ctx(g_ctx));
    if (promptTokens.empty() || static_cast<int32_t>(promptTokens.size()) >= nCtx - 8) {
        LOGE("Prompt empty or exceeds context (%zu / %d)", promptTokens.size(), nCtx);
        return to_jbyte_array(env, "", 0);
    }

    size_t commonPrefix = 0;
    size_t minLen = std::min(g_cached_tokens.size(), promptTokens.size());
    while (commonPrefix < minLen && g_cached_tokens[commonPrefix] == promptTokens[commonPrefix]) {
        ++commonPrefix;
    }
    if (commonPrefix == promptTokens.size() && commonPrefix > 0) {
        --commonPrefix;
    }

    llama_memory_t mem = llama_get_memory(g_ctx);
    if (commonPrefix == 0) {
        llama_memory_clear(mem, true);
        g_cached_tokens.clear();
    } else if (commonPrefix < g_cached_tokens.size()) {
        if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(commonPrefix), -1)) {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
            commonPrefix = 0;
        } else {
            g_cached_tokens.resize(commonPrefix);
        }
    }

    const int32_t nBatch = static_cast<int32_t>(llama_n_batch(g_ctx));
    for (size_t offset = commonPrefix; offset < promptTokens.size(); offset += nBatch) {
        if (g_stop_requested.load()) break;
        int32_t chunk = static_cast<int32_t>(
            std::min(static_cast<size_t>(nBatch), promptTokens.size() - offset));
        llama_batch batch = llama_batch_get_one(promptTokens.data() + offset, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("Prefill llama_decode failed");
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
            return to_jbyte_array(env, "", 0);
        }
    }
    g_cached_tokens = promptTokens;

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, call_penalties(llama_sampler_init_penalties, g_vocab, 64, repeatPenalty, 0.0f, 0.0f));
    if (temperature <= 0.05f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(topP, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string generated;
    std::string pendingUtf8;
    int32_t curPos = static_cast<int32_t>(promptTokens.size());

    for (int32_t step = 0; step < maxTokens && curPos < nCtx - 1; ++step) {
        if (g_stop_requested.load()) break;

        llama_token nextTok = llama_sampler_sample(sampler, g_ctx, -1);
        llama_sampler_accept(sampler, nextTok);

        if (llama_vocab_is_eog(g_vocab, nextTok)) break;

        std::string piece = piece_from_token(g_vocab, nextTok);
        generated += piece;
        pendingUtf8 += piece;

        bool hitStop = false;
        for (const auto& s : stops) {
            if (!s.empty() && ends_with(generated, s)) {
                generated.erase(generated.size() - s.size());
                hitStop = true;
                break;
            }
        }
        if (hitStop) break;

        if (onTokenBytesMethod && !pendingUtf8.empty()) {
            size_t validLen = complete_utf8_prefix_len(pendingUtf8);
            if (validLen > 0) {
                jbyteArray jBytes = to_jbyte_array(env, pendingUtf8.data(), validLen);
                if (jBytes) {
                    env->CallVoidMethod(callbackObj, onTokenBytesMethod, jBytes);
                    env->DeleteLocalRef(jBytes);
                }
                pendingUtf8.erase(0, validLen);
            }
        }

        llama_batch nextBatch = llama_batch_get_one(&nextTok, 1);
        if (llama_decode(g_ctx, nextBatch) != 0) break;
        g_cached_tokens.push_back(nextTok);
        ++curPos;
    }

    if (onTokenBytesMethod && !pendingUtf8.empty()) {
        jbyteArray jBytes = to_jbyte_array(env, pendingUtf8.data(), pendingUtf8.size());
        if (jBytes) {
            env->CallVoidMethod(callbackObj, onTokenBytesMethod, jBytes);
            env->DeleteLocalRef(jBytes);
        }
    }

    llama_sampler_free(sampler);
    return to_jbyte_array(env, generated.data(), generated.size());
}

} // extern "C"
