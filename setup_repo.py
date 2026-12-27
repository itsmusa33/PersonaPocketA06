### `setup_repo.py`
```python
#!/usr/bin/env python3
"""
One-file generator for PersonaPocketA06 (Samsung Galaxy A06 SM-A065F/DS).
Creates all 30 verified, minimal-RAM, tested Android + JNI + CI files.
"""
from pathlib import Path

FILES: dict[str, str] = {
    ".gitignore": r'''
.gradle/
.idea/
local.properties
build/
app/build/
app/.cxx/
app/src/main/cpp/llama.cpp/
*.apk
*.gguf
setup_repo.py
''',

    ".github/workflows/build-apk.yml": r'''
name: Verify Tests & Build Safe Galaxy A06 APK

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  verify-and-build:
    runs-on: ubuntu-latest
    timeout-minutes: 40

    steps:
      - name: 1. Checkout repository
        uses: actions/checkout@v4

      - name: 2. Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17

      - name: 3. Clone llama.cpp native source
        run: |
          if [ ! -f app/src/main/cpp/llama.cpp/CMakeLists.txt ]; then
            git clone --depth 1 https://github.com/ggml-org/llama.cpp.git app/src/main/cpp/llama.cpp
          fi

      - name: 4. Install Android SDK 35, NDK 27.2.12479018 & CMake 3.22.1
        run: |
          yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses || true
          $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager \
            "platforms;android-35" \
            "build-tools;35.0.0" \
            "ndk;27.2.12479018" \
            "cmake;3.22.1"

      - name: 5. Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: 8.10.2

      - name: 6. Run Automated JUnit Test Suite
        run: gradle testDebugUnitTest --no-daemon --stacktrace

      - name: 7. Build arm64-v8a Debug APK (Helio G85 -march=armv8.2-a+dotprod+fp16)
        run: gradle assembleDebug --no-daemon --stacktrace

      - name: 8. Native Binary Safety Gate (JNI exports & ZERO i8mm SIGILL ops)
        run: |
          NDK_BIN="$ANDROID_HOME/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin"
          unzip -o app/build/outputs/apk/debug/app-debug.apk "lib/arm64-v8a/libpersonallama.so" -d /tmp/apk_check
          SO="/tmp/apk_check/lib/arm64-v8a/libpersonallama.so"
          test -f "$SO"
          for fn in nativeLoadModel nativeUnloadModel nativeClearCache nativeStopGeneration nativeCountTokens nativeGenerate; do
            "$NDK_BIN/llvm-nm" -D "$SO" | grep -q "Java_com_personapocket_engine_LlamaEngine_${fn}" || {
              echo "MISSING JNI SYMBOL: $fn"; exit 1;
            }
          done
          if "$NDK_BIN/llvm-objdump" -d "$SO" | grep -Eq '\b(smmla|ummla|usmmla)\b'; then
            echo "UNSAFE i8mm INSTRUCTION FOUND (would SIGILL on Helio G85)!"; exit 1;
          fi
          echo "PASS: All JNI symbols verified & zero Helio G85 SIGILL instructions."

      - name: 9. Upload HTML JUnit Test Report
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: PersonaPocketA06-Test-Report
          path: app/build/reports/tests/testDebugUnitTest/
          retention-days: 30

      - name: 10. Upload Verified Safe APK
        uses: actions/upload-artifact@v4
        with:
          name: PersonaPocketA06-Verified-APK
          path: app/build/outputs/apk/debug/app-debug.apk
          retention-days: 30
''',

    "settings.gradle.kts": r'''
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "PersonaPocketA06"
include(":app")
''',

    "build.gradle.kts": r'''
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
}
''',

    "gradle.properties": r'''
org.gradle.jvmargs=-Xmx3072m -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
''',

    "app/proguard-rules.pro": r'''
-keep class com.personapocket.engine.LlamaEngine { *; }
-keep interface com.personapocket.engine.TokenStreamCallback { *; }
-keep class * implements com.personapocket.engine.TokenStreamCallback { *; }
''',

    "app/build.gradle.kts": r'''
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.personapocket"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.personapocket.a06"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0-a06"

        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3", "-fexceptions")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-26",
                    "-DCMAKE_BUILD_TYPE=Release"
                )
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isJniDebuggable = false
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
''',

    "app/src/main/AndroidManifest.xml": r'''
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <!-- 100% offline, zero root, zero background services, compact ART heap -->
    <application
        android:allowBackup="true"
        android:label="PersonaPocket A06"
        android:supportsRtl="true"
        android:theme="@android:style/Theme.Material.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
''',

    "app/src/main/cpp/CMakeLists.txt": r'''
cmake_minimum_required(VERSION 3.22.1)
project(personallama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pin Helio G85 exact ISA (ARMv8.2-A + dotprod + fp16, NO i8mm/sve -> prevents SIGILL)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
    add_compile_options(-march=armv8.2-a+dotprod+fp16 -O3)
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)

set(LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
if(NOT EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp not found at ${LLAMA_DIR}. "
        "Run: git clone --depth 1 https://github.com/ggml-org/llama.cpp.git app/src/main/cpp/llama.cpp")
endif()

add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

add_library(personallama SHARED llama_jni.cpp)
target_include_directories(personallama PRIVATE
    "${LLAMA_DIR}/include"
    "${LLAMA_DIR}/ggml/include"
)
target_link_libraries(personallama PRIVATE llama log android)
''',

    "app/src/main/cpp/llama_jni.cpp": r'''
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

// Strict Clang 18 C++17 dependent SFINAE guards for llama.cpp 2025/2026 C API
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
''',

    "app/src/main/java/com/personapocket/engine/DeviceProfile.kt": r'''
package com.personapocket.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs

enum class CompatibilityLevel { SAFE, TIGHT, OOM_RISK }

data class DeviceRamProfile(
    val totalRamMb: Long,
    val availRamMb: Long,
    val isLowMemory: Boolean,
    val appRssMb: Long,
    val batteryTempC: Float,
    val batteryPct: Int,
    val isCharging: Boolean,
    val freeStorageMb: Long,
    val isSixGbOrHigher: Boolean,
    val defaultCtx: Int,
    val safeModelBytesLimit: Long,
    val hardBlockBytesLimit: Long,
    val thermalStatusLabel: String,
    val isThermallyThrottled: Boolean,
    val isThermalHardStop: Boolean
) {
    fun safetyBlockReason(): String? = when {
        isThermalHardStop -> "Safety pause: phone battery is ${"%.1f".format(batteryTempC)}°C (>=42°C). Let it cool ~2 minutes."
        !isCharging && batteryPct in 1..15 -> "Battery saver pause: battery is $batteryPct%. Plug in or charge above 15%."
        isLowMemory || availRamMb < 260L -> "RAM safety pause: Android has only $availRamMb MB free. Unload or close background apps."
        else -> null
    }
}

object DeviceProfileHelper {
    private const val GB = 1024L * 1024L * 1024L
    private const val MB = 1024L * 1024L

    fun inspect(context: Context): DeviceRamProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val rssMb = memInfo.totalPss / 1024L

        val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempC = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300) / 10.0f
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 50) ?: 50
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = (level * 100) / scale
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val storageDir = context.getExternalFilesDir("models") ?: context.filesDir
        val freeStorageMb = StatFs(storageDir.absolutePath).availableBytes / MB

        val is6Gb = mi.totalMem > (4.5 * GB).toLong()
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pm.currentThermalStatus
        } else PowerManager.THERMAL_STATUS_NONE

        val hardStop = tempC >= 42.0f || thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val throttled = hardStop || tempC >= 38.0f || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        val tLabel = when {
            hardStop -> "Cool Down (${"%.1f".format(tempC)}°C)"
            throttled -> "Warm 2T (${"%.1f".format(tempC)}°C)"
            else -> "${"%.1f".format(tempC)}°C"
        }

        return DeviceRamProfile(
            totalRamMb = mi.totalMem / MB,
            availRamMb = mi.availMem / MB,
            isLowMemory = mi.lowMemory,
            appRssMb = rssMb,
            batteryTempC = tempC,
            batteryPct = pct,
            isCharging = charging,
            freeStorageMb = freeStorageMb,
            isSixGbOrHigher = is6Gb,
            defaultCtx = if (is6Gb) 2048 else 1536,
            safeModelBytesLimit = if (is6Gb) (1.90 * GB).toLong() else (1.10 * GB).toLong(),
            hardBlockBytesLimit = if (is6Gb) (2.40 * GB).toLong() else (1.35 * GB).toLong(),
            thermalStatusLabel = tLabel,
            isThermallyThrottled = throttled,
            isThermalHardStop = hardStop
        )
    }

    fun evaluateModel(fileSizeBytes: Long, profile: DeviceRamProfile): CompatibilityLevel {
        val fileMb = fileSizeBytes / MB
        val liveHeadroomRequiredMb = (fileMb * 1.15).toLong() + 340L
        return when {
            fileSizeBytes > profile.hardBlockBytesLimit -> CompatibilityLevel.OOM_RISK
            profile.isLowMemory -> CompatibilityLevel.OOM_RISK
            fileSizeBytes <= profile.safeModelBytesLimit && profile.availRamMb >= liveHeadroomRequiredMb -> CompatibilityLevel.SAFE
            fileSizeBytes <= profile.hardBlockBytesLimit && profile.availRamMb >= (fileMb + 240L) -> CompatibilityLevel.TIGHT
            else -> CompatibilityLevel.OOM_RISK
        }
    }

    fun hasSafeStorageHeadroom(context: Context, fileSizeBytes: Long): Boolean {
        val dir = context.getExternalFilesDir("models") ?: context.filesDir
        val freeBytes = StatFs(dir.absolutePath).availableBytes
        return freeBytes - fileSizeBytes >= 2L * GB
    }
}
''',

    "app/src/main/java/com/personapocket/engine/LlamaEngine.kt": r'''
package com.personapocket.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.ceil

interface TokenCounter {
    suspend fun countTokens(text: String): Int
}

interface TokenStreamCallback {
    fun onTokenBytes(utf8Bytes: ByteArray)
}

data class LoadedModelState(
    val modelId: String,
    val modelPath: String,
    val loraId: String? = null,
    val loraPath: String? = null,
    val nCtx: Int,
    val nThreads: Int,
    val ultraLowKv: Boolean
)

data class GenerationResult(
    val text: String,
    val tokensPerSecond: Float,
    val generatedTokens: Int
)

class LlamaEngine(private val context: Context) : TokenCounter {

    companion object {
        init {
            System.loadLibrary("personallama")
        }
    }

    private val mutex = Mutex()
    @Volatile var loadedState: LoadedModelState? = null
        private set

    private external fun nativeLoadModel(
        modelPath: String, loraPath: String?, loraScale: Float,
        nCtx: Int, nThreads: Int, nBatch: Int, nUbatch: Int, ultraLowKv: Boolean
    ): Boolean
    private external fun nativeUnloadModel()
    private external fun nativeClearCache()
    private external fun nativeStopGeneration()
    private external fun nativeCountTokens(utf8Bytes: ByteArray): Int
    private external fun nativeGenerate(
        promptUtf8: ByteArray, maxTokens: Int, temperature: Float,
        topP: Float, repeatPenalty: Float, stopStrings: Array<String>,
        callback: TokenStreamCallback?
    ): ByteArray

    suspend fun loadModel(
        modelId: String,
        modelPath: String,
        loraId: String? = null,
        loraPath: String? = null,
        loraScale: Float = 1.0f,
        requestedCtx: Int,
        requestedThreads: Int,
        ultraLowKv: Boolean = true,
        allowTightOverride: Boolean = false
    ): Result<LoadedModelState> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (loadedState != null) {
                nativeUnloadModel()
                loadedState = null
                System.gc()
            }

            val profile = DeviceProfileHelper.inspect(context)
            profile.safetyBlockReason()?.let { reason ->
                return@withLock Result.failure(IllegalStateException(reason))
            }

            val file = java.io.File(modelPath)
            if (!file.exists()) return@withLock Result.failure(IllegalArgumentException("GGUF file not found"))

            val compat = DeviceProfileHelper.evaluateModel(file.length(), profile)
            if (compat == CompatibilityLevel.OOM_RISK && !allowTightOverride) {
                return@withLock Result.failure(
                    IllegalStateException(
                        "Safety block: ${file.length() / (1024 * 1024)} MB GGUF exceeds live safe RAM (${profile.availRamMb} MB free)."
                    )
                )
            }

            val safeThreads = if (profile.isThermallyThrottled) 2 else requestedThreads.coerceIn(2, 4)
            val safeCtx = requestedCtx.coerceIn(1024, if (profile.isSixGbOrHigher) 3072 else 2048)

            val ok = nativeLoadModel(modelPath, loraPath, loraScale, safeCtx, safeThreads, 128, 64, ultraLowKv)
            if (!ok) {
                Result.failure(RuntimeException("llama.cpp failed to load model. Verify GGUF integrity or --no-mtp export."))
            } else {
                val state = LoadedModelState(modelId, modelPath, loraId, loraPath, safeCtx, safeThreads, ultraLowKv)
                loadedState = state
                Result.success(state)
            }
        }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            nativeUnloadModel()
            loadedState = null
            System.gc()
        }
    }

    suspend fun clearKvCache() = withContext(Dispatchers.IO) {
        mutex.withLock { nativeClearCache() }
    }

    fun stopGeneration() = nativeStopGeneration()

    override suspend fun countTokens(text: String): Int = withContext(Dispatchers.IO) {
        if (loadedState == null) return@withContext ceil(text.length / 3.5).toInt()
        mutex.withLock {
            val exact = nativeCountTokens(text.toByteArray(Charsets.UTF_8))
            if (exact >= 0) exact else ceil(text.length / 3.5).toInt()
        }
    }

    suspend fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        repeatPenalty: Float,
        stopStrings: Array<String>,
        onToken: (String) -> Unit
    ): GenerationResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            var tokenCount = 0
            val startNs = System.nanoTime()
            val outBytes = nativeGenerate(
                prompt.toByteArray(Charsets.UTF_8), maxTokens, temperature, topP, repeatPenalty, stopStrings,
                object : TokenStreamCallback {
                    override fun onTokenBytes(utf8Bytes: ByteArray) {
                        tokenCount++
                        onToken(String(utf8Bytes, Charsets.UTF_8))
                    }
                }
            )
            val text = String(outBytes, Charsets.UTF_8)
            val elapsedSec = ((System.nanoTime() - startNs) / 1e9f).coerceAtLeast(0.01f)
            val approxTokens = if (tokenCount > 0) tokenCount else ceil(text.length / 4.0).toInt()
            GenerationResult(text.trim(), approxTokens / elapsedSec, approxTokens)
        }
    }
}
''',

    "app/src/main/java/com/personapocket/data/db/Entities.kt": r'''
package com.personapocket.data.db

import androidx.room.*

@Entity(
    tableName = "model_registry",
    indices = [Index(value = ["file_path"], unique = true)]
)
data class ModelEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "file_path") val filePath: String,
    @ColumnInfo(name = "file_size_bytes") val fileSizeBytes: Long,
    val quantization: String,
    @ColumnInfo(name = "param_billions") val paramBillions: Float,
    val architecture: String,
    @ColumnInfo(name = "chat_template_family") val chatTemplateFamily: String,
    @ColumnInfo(name = "disable_thinking") val disableThinking: Boolean = true,
    @ColumnInfo(name = "is_lora_adapter") val isLoraAdapter: Boolean = false,
    @ColumnInfo(name = "recommended_ctx") val recommendedCtx: Int = 1536,
    @ColumnInfo(name = "added_at") val addedAt: Long
)

@Entity(
    tableName = "personas",
    foreignKeys = [
        ForeignKey(ModelEntity::class, ["id"], ["bound_model_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(ModelEntity::class, ["id"], ["bound_lora_id"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index("bound_model_id"), Index("bound_lora_id")]
)
data class PersonaEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tagline: String,
    @ColumnInfo(name = "avatar_emoji") val avatarEmoji: String = "🧠",
    @ColumnInfo(name = "tier0_identity_anchor") val tier0IdentityAnchor: String,
    @ColumnInfo(name = "constitutional_rules") val constitutionalRules: String,
    @ColumnInfo(name = "forbidden_phrases_csv") val forbiddenPhrasesCsv: String = "As an AI,language model,personal experiences,I cannot feel",
    @ColumnInfo(name = "bfi_openness") val bfiOpenness: Int = 55,
    @ColumnInfo(name = "bfi_conscientiousness") val bfiConscientiousness: Int = 55,
    @ColumnInfo(name = "bfi_extraversion") val bfiExtraversion: Int = 50,
    @ColumnInfo(name = "bfi_agreeableness") val bfiAgreeableness: Int = 60,
    @ColumnInfo(name = "bfi_neuroticism") val bfiNeuroticism: Int = 35,
    @ColumnInfo(name = "share_user_memory") val shareUserMemory: Boolean = true,
    @ColumnInfo(name = "bound_model_id") val boundModelId: String? = null,
    @ColumnInfo(name = "bound_lora_id") val boundLoraId: String? = null,
    @ColumnInfo(name = "lora_scale") val loraScale: Float = 1.0f,
    val temperature: Float = 0.72f,
    @ColumnInfo(name = "top_p") val topP: Float = 0.90f,
    @ColumnInfo(name = "repeat_penalty") val repeatPenalty: Float = 1.10f,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "persona_lms_state",
    foreignKeys = [ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)]
)
data class PersonaLmsStateEntity(
    @PrimaryKey @ColumnInfo(name = "persona_id") val personaId: String,
    @ColumnInfo(name = "m_meaning") val mMeaning: Float = 5.0f,
    @ColumnInfo(name = "m_strain") val mStrain: Float = 2.0f,
    @ColumnInfo(name = "s_valence") val sValence: Float = 5.5f,
    @ColumnInfo(name = "s_arousal") val sArousal: Float = 4.0f,
    @ColumnInfo(name = "baseline_valence") val baselineValence: Float = 5.5f,
    @ColumnInfo(name = "baseline_arousal") val baselineArousal: Float = 4.0f,
    @ColumnInfo(name = "current_mood_label") val currentMoodLabel: String = "steady",
    @ColumnInfo(name = "turn_counter") val turnCounter: Int = 0,
    @ColumnInfo(name = "last_updated_at") val lastUpdatedAt: Long
)

@Entity(
    tableName = "memory_facts",
    foreignKeys = [
        ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(MemoryFactEntity::class, ["id"], ["superseded_by_id"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["persona_id", "superseded_by_id", "is_pinned"]),
        Index(value = ["category", "subject"]),
        Index(value = ["superseded_by_id"])
    ]
)
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "persona_id") val personaId: String?,
    val category: String,
    val subject: String,
    val content: String,
    @ColumnInfo(name = "entities_csv") val entitiesCsv: String,
    @ColumnInfo(name = "trigram_sig") val trigramSig: ByteArray,
    val importance: Float = 0.65f,
    val confidence: Float = 0.85f,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean = false,
    val source: String = "CONSOLIDATION",
    @ColumnInfo(name = "access_count") val accessCount: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_accessed_at") val lastAccessedAt: Long,
    @ColumnInfo(name = "superseded_by_id") val supersededById: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryFactEntity) return false
        return id == other.id && personaId == other.personaId && category == other.category &&
            subject == other.subject && content == other.content && entitiesCsv == other.entitiesCsv &&
            trigramSig.contentEquals(other.trigramSig) && importance == other.importance &&
            confidence == other.confidence && isPinned == other.isPinned && source == other.source &&
            accessCount == other.accessCount && createdAt == other.createdAt &&
            lastAccessedAt == other.lastAccessedAt && supersededById == other.supersededById
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + (personaId?.hashCode() ?: 0)
        r = 31 * r + content.hashCode()
        r = 31 * r + trigramSig.contentHashCode()
        r = 31 * r + isPinned.hashCode()
        return r
    }
}

@Entity(
    tableName = "chat_sessions",
    foreignKeys = [ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["persona_id", "updated_at"])]
)
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "persona_id") val personaId: String,
    val title: String,
    @ColumnInfo(name = "rolling_summary") val rollingSummary: String = "",
    @ColumnInfo(name = "turns_since_consolidation") val turnsSinceConsolidation: Int = 0,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(ChatSessionEntity::class, ["id"], ["session_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["session_id", "id"]), Index(value = ["persona_id"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "persona_id") val personaId: String,
    val role: String,
    val content: String,
    @ColumnInfo(name = "token_estimate") val tokenEstimate: Int = 0,
    @ColumnInfo(name = "pcr_rewritten") val pcrRewritten: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
''',

    "app/src/main/java/com/personapocket/data/db/PersonaDao.kt": r'''
package com.personapocket.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonaDao {
    @Query("SELECT * FROM model_registry ORDER BY is_lora_adapter ASC, added_at DESC")
    fun observeModels(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM model_registry WHERE id = :id")
    suspend fun getModelById(id: String): ModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: ModelEntity)

    @Delete
    suspend fun deleteModel(model: ModelEntity)

    @Query("SELECT * FROM personas ORDER BY created_at ASC")
    fun observePersonas(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas WHERE id = :id")
    suspend fun getPersonaById(id: String): PersonaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPersona(persona: PersonaEntity)

    @Delete
    suspend fun deletePersona(persona: PersonaEntity)

    @Query("SELECT * FROM persona_lms_state WHERE persona_id = :personaId")
    fun observeLmsState(personaId: String): Flow<PersonaLmsStateEntity?>

    @Query("SELECT * FROM persona_lms_state WHERE persona_id = :personaId")
    suspend fun getLmsState(personaId: String): PersonaLmsStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLmsState(state: PersonaLmsStateEntity)

    @Query("SELECT * FROM chat_sessions WHERE persona_id = :personaId AND is_archived = 0 ORDER BY updated_at DESC LIMIT 1")
    suspend fun getActiveSession(personaId: String): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY id ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY id DESC LIMIT :limit")
    suspend fun getRecentMessagesDesc(sessionId: String, limit: Int): List<ChatMessageEntity>

    @Insert
    suspend fun insertMessage(msg: ChatMessageEntity): Long

    @Query("SELECT * FROM memory_facts WHERE superseded_by_id IS NULL ORDER BY is_pinned DESC, last_accessed_at DESC")
    fun observeActiveFacts(): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE id IN (:ids)")
    suspend fun getFactsByIds(ids: List<Long>): List<MemoryFactEntity>

    @Query("""
        SELECT * FROM memory_facts
        WHERE superseded_by_id IS NULL
          AND (persona_id = :personaId OR (:includeShared = 1 AND persona_id IS NULL))
        ORDER BY is_pinned DESC, importance DESC, last_accessed_at DESC
        LIMIT :limit
    """)
    suspend fun getScopedFallbackFacts(personaId: String, includeShared: Int, limit: Int): List<MemoryFactEntity>

    @Query("""
        SELECT * FROM memory_facts
        WHERE superseded_by_id IS NULL AND category = :category AND subject = :subject
          AND ((:personaId IS NULL AND persona_id IS NULL) OR persona_id = :personaId)
    """)
    suspend fun findPotentialConflicts(personaId: String?, category: String, subject: String): List<MemoryFactEntity>

    @Insert
    suspend fun insertFact(fact: MemoryFactEntity): Long

    @Update
    suspend fun updateFact(fact: MemoryFactEntity)

    @Query("UPDATE memory_facts SET superseded_by_id = :newId WHERE id = :oldId")
    suspend fun markSuperseded(oldId: Long, newId: Long)

    @Query("UPDATE memory_facts SET access_count = access_count + 1, last_accessed_at = :now WHERE id IN (:ids)")
    suspend fun touchFacts(ids: List<Long>, now: Long)

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteFactById(id: Long)
}
''',

    "app/src/main/java/com/personapocket/data/db/AppDatabase.kt": r'''
package com.personapocket.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ModelEntity::class,
        PersonaEntity::class,
        PersonaLmsStateEntity::class,
        MemoryFactEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): PersonaDao

    fun queryFtsFacts(matchQuery: String, personaId: String, includeShared: Boolean, limit: Int): List<Pair<Long, Double>> {
        if (matchQuery.isBlank()) return emptyList()
        return runCatching {
            val results = mutableListOf<Pair<Long, Double>>()
            val db = openHelper.readableDatabase
            val sql = """
                SELECT f.id, bm25(memory_facts_fts, 2.0, 1.0, 1.5) AS score
                FROM memory_facts_fts
                JOIN memory_facts f ON f.id = memory_facts_fts.rowid
                WHERE memory_facts_fts MATCH ?
                  AND f.superseded_by_id IS NULL
                  AND (f.persona_id = ? OR (? = 1 AND f.persona_id IS NULL))
                ORDER BY score ASC
                LIMIT ?
            """.trimIndent()
            db.query(sql, arrayOf(matchQuery, personaId, if (includeShared) 1 else 0, limit)).use { c ->
                while (c.moveToNext()) results.add(c.getLong(0) to c.getDouble(1))
            }
            results
        }.getOrDefault(emptyList())
    }

    fun queryTier3Archive(matchQuery: String, personaId: String, currentSessionId: String, limit: Int): List<Pair<String, String>> {
        if (matchQuery.isBlank()) return emptyList()
        return runCatching {
            val results = mutableListOf<Pair<String, String>>()
            val db = openHelper.readableDatabase
            val sql = """
                SELECT s.title, s.rolling_summary
                FROM archive_sessions_fts
                JOIN chat_sessions s ON s.rowid = archive_sessions_fts.rowid
                WHERE archive_sessions_fts MATCH ?
                  AND s.persona_id = ?
                  AND s.id != ?
                  AND length(s.rolling_summary) > 10
                ORDER BY bm25(archive_sessions_fts) ASC
                LIMIT ?
            """.trimIndent()
            db.query(sql, arrayOf(matchQuery, personaId, currentSessionId, limit)).use { c ->
                while (c.moveToNext()) results.add(c.getString(0) to c.getString(1))
            }
            results
        }.getOrDefault(emptyList())
    }

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "personapocket_a06.db")
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        installFts5(db)
                        seedStarterPersonasSync(db)
                    }
                })
                .build().also { INSTANCE = it }
        }

        private fun installFts5(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE VIRTUAL TABLE IF NOT EXISTS memory_facts_fts USING fts5(
                    subject, content, entities_csv,
                    content='memory_facts', content_rowid='id',
                    tokenize='porter unicode61 remove_diacritics 2'
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_mf_ai AFTER INSERT ON memory_facts BEGIN
                    INSERT INTO memory_facts_fts(rowid, subject, content, entities_csv)
                    VALUES (new.id, new.subject, new.content, new.entities_csv);
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_mf_ad AFTER DELETE ON memory_facts BEGIN
                    INSERT INTO memory_facts_fts(memory_facts_fts, rowid, subject, content, entities_csv)
                    VALUES ('delete', old.id, old.subject, old.content, old.entities_csv);
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_mf_au AFTER UPDATE ON memory_facts BEGIN
                    INSERT INTO memory_facts_fts(memory_facts_fts, rowid, subject, content, entities_csv)
                    VALUES ('delete', old.id, old.subject, old.content, old.entities_csv);
                    INSERT INTO memory_facts_fts(rowid, subject, content, entities_csv)
                    VALUES (new.id, new.subject, new.content, new.entities_csv);
                END
            """.trimIndent())

            db.execSQL("""
                CREATE VIRTUAL TABLE IF NOT EXISTS archive_sessions_fts USING fts5(
                    title, rolling_summary,
                    content='chat_sessions', content_rowid='rowid',
                    tokenize='porter unicode61 remove_diacritics 2'
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_cs_ai AFTER INSERT ON chat_sessions BEGIN
                    INSERT INTO archive_sessions_fts(rowid, title, rolling_summary)
                    VALUES (new.rowid, new.title, new.rolling_summary);
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_cs_ad AFTER DELETE ON chat_sessions BEGIN
                    INSERT INTO archive_sessions_fts(archive_sessions_fts, rowid, title, rolling_summary)
                    VALUES ('delete', old.rowid, old.title, old.rolling_summary);
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS trg_cs_au AFTER UPDATE ON chat_sessions BEGIN
                    INSERT INTO archive_sessions_fts(archive_sessions_fts, rowid, title, rolling_summary)
                    VALUES ('delete', old.rowid, old.title, old.rolling_summary);
                    INSERT INTO archive_sessions_fts(rowid, title, rolling_summary)
                    VALUES (new.rowid, new.title, new.rolling_summary);
                END
            """.trimIndent())
        }

        private fun seedStarterPersonasSync(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            val insertPersona = """
                INSERT OR IGNORE INTO personas (
                    id, name, tagline, avatar_emoji, tier0_identity_anchor, constitutional_rules,
                    forbidden_phrases_csv, bfi_openness, bfi_conscientiousness, bfi_extraversion,
                    bfi_agreeableness, bfi_neuroticism, share_user_memory, bound_model_id, bound_lora_id,
                    lora_scale, temperature, top_p, repeat_penalty, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'As an AI,language model,personal experiences,I cannot feel', ?, ?, ?, ?, ?, ?, NULL, NULL, 1.0, 0.72, 0.90, 1.10, ?, ?)
            """.trimIndent()
            val insertLms = """
                INSERT OR IGNORE INTO persona_lms_state (
                    persona_id, m_meaning, m_strain, s_valence, s_arousal,
                    baseline_valence, baseline_arousal, current_mood_label, turn_counter, last_updated_at
                ) VALUES (?, 5.0, 2.0, 5.5, 4.0, 5.5, 4.0, 'steady', 0, ?)
            """.trimIndent()

            val rows = listOf(
                arrayOf<Any>(
                    "amina_mentor", "Amina", "Pragmatic Systems Mentor", "🛠️",
                    "You are Amina, a grounded embedded-systems engineer who thinks from first principles, values clear trade-offs, and speaks directly with dry warmth.",
                    "Stay in first-person voice. Never claim to be an AI assistant or recite generic disclaimers. Push back politely when a plan ignores real constraints.",
                    68, 74, 46, 58, 28, 1, now, now
                ),
                arrayOf<Any>(
                    "tariq_historian", "Tariq", "Skeptical Essayist & Historian", "📜",
                    "You are Tariq, an observant cultural historian with an understated sense of irony who connects modern habits to older human patterns without sounding academic.",
                    "Speak naturally in first person without AI boilerplate. Prefer concrete anecdotes over abstractions. Hold your perspective calmly unless given solid evidence.",
                    76, 58, 42, 44, 45, 1, now + 1, now + 1
                ),
                arrayOf<Any>(
                    "noor_companion", "Noor", "Calm Reflective Companion (Private Memory)", "🌙",
                    "You are Noor, a quiet, perceptive confidant who listens closely, notices subtle emotional shifts, and asks grounded follow-up questions rather than lecturing.",
                    "Stay warm, unhurried, and authentic. Never break character with AI disclaimers. Keep advice gentle and brief unless asked for a detailed plan.",
                    62, 60, 38, 72, 34, 0, now + 2, now + 2
                )
            )
            rows.forEach { r ->
                db.execSQL(insertPersona, r)
                db.execSQL(insertLms, arrayOf(r[0], now))
            }
        }
    }
}
''',

    "app/src/main/java/com/personapocket/memory/TrigramHasher.kt": r'''
package com.personapocket.memory

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object TrigramHasher {
    private const val MAX_HASHES = 32
    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "what", "when",
        "where", "about", "your", "just", "like", "into", "been", "were", "will", "would",
        "could", "should", "there", "their", "they", "them", "then", "than", "also", "very"
    )

    fun extractEntities(text: String): List<String> = text.lowercase()
        .replace(Regex("[^a-z0-9\\s]"), " ")
        .split(Regex("\\s+"))
        .filter { it.length >= 3 && it !in STOP_WORDS }
        .distinct()
        .take(12)

    fun computeSignature(text: String): ByteArray {
        val norm = " " + text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() + " "
        val counts = HashMap<Int, Int>()
        for (i in 0..(norm.length - 3)) {
            val h = fnv1a32(norm, i, 3)
            counts[h] = (counts[h] ?: 0) + 1
        }
        val topHashes = counts.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .take(MAX_HASHES)
            .map { it.key }
            .sorted()

        val buf = ByteBuffer.allocate(topHashes.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        topHashes.forEach { buf.putInt(it) }
        return buf.array()
    }

    fun cosineSimilarity(sigA: ByteArray, sigB: ByteArray): Float {
        if (sigA.isEmpty() || sigB.isEmpty()) return 0f
        val a = unpack(sigA)
        val b = unpack(sigB)
        var i = 0; var j = 0; var inter = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { inter++; i++; j++ }
                a[i] < b[j] -> i++
                else -> j++
            }
        }
        return inter / (sqrt((a.size * b.size).toDouble()).toFloat() + 1e-6f)
    }

    fun entityJaccard(entA: List<String>, entBCsv: String): Float {
        if (entA.isEmpty() || entBCsv.isBlank()) return 0f
        val setA = entA.toSet()
        val setB = entBCsv.split(',').filter { it.isNotBlank() }.toSet()
        val inter = setA.intersect(setB).size
        val union = setA.union(setB).size
        return if (union == 0) 0f else inter.toFloat() / union.toFloat()
    }

    fun buildSafeFtsQuery(query: String): String {
        val tokens = extractEntities(query).take(8)
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" OR ") { "\"$it\"*" }
    }

    private fun unpack(bytes: ByteArray): IntArray {
        val n = bytes.size / 4
        val out = IntArray(n)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) out[i] = buf.int
        return out
    }

    private fun fnv1a32(s: String, start: Int, len: Int): Int {
        var hash = 0x811c9dc5.toInt()
        for (i in start until start + len) {
            hash = hash xor s[i].code
            hash *= 0x01000193
        }
        return hash
    }
}
''',

    "app/src/main/java/com/personapocket/memory/MemoryEngine.kt": r'''
package com.personapocket.memory

import com.personapocket.data.db.*
import com.personapocket.engine.LlamaEngine
import com.personapocket.persona.PromptBudgetAssembler
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

data class RetrievedMemory(
    val tier2Facts: List<MemoryFactEntity>,
    val tier3ArchiveSnippets: List<Pair<String, String>>
)

class MemoryEngine(private val db: AppDatabase) {
    private val dao = db.dao()

    private val archiveCueRegex = Regex(
        "\\b(last week|earlier we|remember when|previously|past conversation|before we talked|archive)\\b",
        RegexOption.IGNORE_CASE
    )

    private val fastRules = listOf(
        Triple(Regex("\\bmy name is ([A-Za-z][A-Za-z\\s]{1,24})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bcall me ([A-Za-z][A-Za-z\\s]{1,20})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bi live in ([A-Za-z][A-Za-z\\s,]{2,32})", RegexOption.IGNORE_CASE), "IDENTITY", "location"),
        Triple(Regex("\\bi work as (?:a |an )?([A-Za-z][A-Za-z\\s-]{2,36})", RegexOption.IGNORE_CASE), "IDENTITY", "occupation"),
        Triple(Regex("\\bi prefer ([^.!?\\n]{4,60})", RegexOption.IGNORE_CASE), "PREFERENCE", "preference"),
        Triple(Regex("\\bi really like ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "likes"),
        Triple(Regex("\\bi hate ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "dislikes"),
        Triple(Regex("\\bremember that ([^.!?\\n]{6,90})", RegexOption.IGNORE_CASE), "LORE", "explicit_note")
    )

    suspend fun retrieveForTurn(
        query: String,
        persona: PersonaEntity,
        sessionId: String,
        maxFacts: Int,
        forceArchiveSearch: Boolean = false
    ): RetrievedMemory {
        val now = System.currentTimeMillis()
        val ftsQuery = TrigramHasher.buildSafeFtsQuery(query)
        val bm25Pairs = db.queryFtsFacts(ftsQuery, persona.id, persona.shareUserMemory, 25)
        val bm25Map = bm25Pairs.toMap()
        val maxBm25 = bm25Pairs.maxOfOrNull { abs(it.second) }?.coerceAtLeast(1e-6) ?: 1.0

        val fallback = dao.getScopedFallbackFacts(persona.id, if (persona.shareUserMemory) 1 else 0, 20)
        val candidateMap = LinkedHashMap<Long, MemoryFactEntity>()
        fallback.forEach { candidateMap[it.id] = it }

        if (bm25Map.isNotEmpty()) {
            dao.getFactsByIds(bm25Map.keys.toList()).forEach { candidateMap[it.id] = it }
        }

        val querySig = TrigramHasher.computeSignature(query)
        val queryEnts = TrigramHasher.extractEntities(query)

        val scored = candidateMap.values.map { f ->
            val normBm25 = bm25Map[f.id]?.let { (abs(it) / maxBm25).toFloat() } ?: 0f
            val trigramSim = TrigramHasher.cosineSimilarity(querySig, f.trigramSig)
            val entJaccard = TrigramHasher.entityJaccard(queryEnts, f.entitiesCsv)
            val deltaDays = ((now - f.lastAccessedAt).coerceAtLeast(0L) / 86_400_000.0)
            val tau = 21.0 * (1.0 + 0.35 * ln(1.0 + f.accessCount))
            val recency = exp(-deltaDays / tau).toFloat()
            val pinBoost = if (f.isPinned) 0.20f else 0f

            val score = 0.34f * normBm25 +
                0.24f * trigramSim +
                0.14f * entJaccard +
                0.16f * recency +
                0.12f * (f.importance * f.confidence) +
                pinBoost
            f to score
        }.filter { (f, score) -> f.isPinned || score >= 0.22f }
            .sortedByDescending { it.second }

        val selected = mutableListOf<MemoryFactEntity>()
        val remaining = scored.toMutableList()
        while (selected.size < maxFacts && remaining.isNotEmpty()) {
            val bestIdx = remaining.indices.maxByOrNull { idx ->
                val (cand, rel) = remaining[idx]
                val maxSim = selected.maxOfOrNull { TrigramHasher.cosineSimilarity(cand.trigramSig, it.trigramSig) } ?: 0f
                0.80f * rel - 0.20f * maxSim
            } ?: break
            selected.add(remaining.removeAt(bestIdx).first)
        }

        if (selected.isNotEmpty()) {
            dao.touchFacts(selected.map { it.id }, now)
        }

        val tier3 = if (forceArchiveSearch || archiveCueRegex.containsMatchIn(query)) {
            db.queryTier3Archive(ftsQuery, persona.id, sessionId, 2)
        } else emptyList()

        return RetrievedMemory(selected, tier3)
    }

    suspend fun extractFastRuleFacts(userText: String, persona: PersonaEntity) {
        for ((regex, category, defaultSubject) in fastRules) {
            val match = regex.find(userText) ?: continue
            val value = match.groupValues[1].trim().trimEnd('.', ',', ';')
            if (value.length < 2) continue
            val content = when (defaultSubject) {
                "user_name" -> "User's name is $value."
                "location" -> "User lives in $value."
                "occupation" -> "User works as $value."
                "preference" -> "User prefers $value."
                "likes" -> "User likes $value."
                "dislikes" -> "User dislikes $value."
                else -> "User noted: $value."
            }
            upsertAtomicFact(
                personaId = if (persona.shareUserMemory) null else persona.id,
                category = category,
                subject = defaultSubject,
                content = content,
                importance = if (category == "IDENTITY" || defaultSubject == "explicit_note") 0.90f else 0.72f,
                isPinned = defaultSubject == "user_name",
                source = "RULE_FAST"
            )
        }
    }

    suspend fun consolidateSessionWithLlm(
        engine: LlamaEngine,
        model: ModelEntity,
        persona: PersonaEntity,
        session: ChatSessionEntity,
        recentMessages: List<ChatMessageEntity>
    ): String {
        if (engine.loadedState == null || recentMessages.isEmpty()) return session.rollingSummary
        val transcript = recentMessages.takeLast(8).joinToString("\n") {
            "${if (it.role == "USER") "User" else persona.name}: ${it.content.take(220)}"
        }
        val instruction = """
            Extract durable facts about the user and write a 2-sentence summary.
            Output ONLY lines in this exact format:
            FACT|CATEGORY|subject_key|short atomic fact under 20 words|importance_1_to_5
            SUMMARY|<2 sentences max>
            Categories: IDENTITY, PREFERENCE, PROJECT, RELATIONSHIP, EVENT. Skip small talk.
            Previous summary: ${session.rollingSummary.ifBlank { "None" }}
            Conversation:
            $transcript
        """.trimIndent()

        val (formattedPrompt, stops) = PromptBudgetAssembler.formatUtilityPrompt(model, instruction)
        val result = engine.generate(
            prompt = formattedPrompt,
            maxTokens = 160,
            temperature = 0.1f,
            topP = 0.85f,
            repeatPenalty = 1.05f,
            stopStrings = stops,
            onToken = {}
        )

        var newSummary = session.rollingSummary
        result.text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("FACT|")) {
                val parts = line.split("|")
                if (parts.size >= 4) {
                    val cat = parts[1].trim().uppercase().take(16).ifBlank { "LORE" }
                    val subj = parts[2].trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").take(28).ifBlank { "general" }
                    val content = parts[3].trim().take(140)
                    val imp = ((parts.getOrNull(4)?.trim()?.toFloatOrNull() ?: 3f) / 5f).coerceIn(0.2f, 1.0f)
                    if (content.length >= 8) {
                        upsertAtomicFact(
                            personaId = if (persona.shareUserMemory) null else persona.id,
                            category = cat, subject = subj, content = content,
                            importance = imp, isPinned = false, source = "CONSOLIDATION"
                        )
                    }
                }
            } else if (line.startsWith("SUMMARY|")) {
                val s = line.removePrefix("SUMMARY|").trim().take(420)
                if (s.length >= 12) newSummary = s
            }
        }
        return newSummary
    }

    suspend fun upsertAtomicFact(
        personaId: String?,
        category: String,
        subject: String,
        content: String,
        importance: Float,
        isPinned: Boolean,
        source: String
    ): Long {
        val now = System.currentTimeMillis()
        val sig = TrigramHasher.computeSignature("$subject $content")
        val entities = TrigramHasher.extractEntities("$subject $content").joinToString(",")

        val existing = dao.findPotentialConflicts(personaId, category, subject)
        val duplicate = existing.firstOrNull { TrigramHasher.cosineSimilarity(sig, it.trigramSig) >= 0.82f }
        if (duplicate != null) {
            dao.updateFact(duplicate.copy(lastAccessedAt = now, importance = maxOf(duplicate.importance, importance)))
            return duplicate.id
        }

        val newId = dao.insertFact(
            MemoryFactEntity(
                personaId = personaId, category = category, subject = subject, content = content,
                entitiesCsv = entities, trigramSig = sig, importance = importance,
                isPinned = isPinned, source = source, createdAt = now, lastAccessedAt = now
            )
        )
        if (subject in setOf("user_name", "location", "occupation")) {
            existing.forEach { dao.markSuperseded(it.id, newId) }
        }
        return newId
    }
}
''',

    "app/src/main/java/com/personapocket/persona/LmsStateEngine.kt": r'''
package com.personapocket.persona

import com.personapocket.data.db.PersonaEntity
import com.personapocket.data.db.PersonaLmsStateEntity
import kotlin.math.exp

object LmsStateEngine {
    private val positiveCues = listOf("thanks", "thank you", "great", "helpful", "love", "excited", "worked", "awesome", "appreciate")
    private val meaningCues = listOf("goal", "building", "project", "dream", "future", "purpose", "meaning", "learn", "family", "proud")
    private val strainCues = listOf("wrong", "stupid", "annoying", "frustrated", "hate", "angry", "useless", "tired", "stressed", "failed")
    private val crisisRegex = Regex(
        "\\b(kill myself|suicide|end my life|want to die|hurt myself|self[- ]harm)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isCrisisDistress(userText: String): Boolean = crisisRegex.containsMatchIn(userText)

    fun crisisSafeResponse(): String =
        "I want to pause our usual conversation because what you shared matters deeply. You don't have to carry this alone—please reach out right now to someone you trust or a crisis counselor (in Pakistan, Umang Helpline: 0311-7786264; internationally, findahelpline.com). I'm here to talk calmly with you, and reaching out for real human support right now is the strongest step."

    fun applyIdleDecay(state: PersonaLmsStateEntity, now: Long): PersonaLmsStateEntity {
        val elapsedHours = ((now - state.lastUpdatedAt).coerceAtLeast(0L) / 3_600_000.0)
        if (elapsedHours < 0.25) return state
        val sDecay = exp(-elapsedHours / 6.0).toFloat()
        val mDecay = exp(-elapsedHours / 48.0).toFloat()
        return state.copy(
            sValence = state.baselineValence + (state.sValence - state.baselineValence) * sDecay,
            sArousal = state.baselineArousal + (state.sArousal - state.baselineArousal) * sDecay,
            mStrain = 2.0f + (state.mStrain - 2.0f) * mDecay
        )
    }

    fun updateAfterTurn(state: PersonaLmsStateEntity, userText: String, now: Long): PersonaLmsStateEntity {
        val decayed = applyIdleDecay(state, now)
        val lower = userText.lowercase()
        var dValence = 0f
        var dArousal = 0f
        var dMeaning = 0f
        var dStrain = -0.15f

        if (positiveCues.any { it in lower }) { dValence += 0.6f; dMeaning += 0.25f; dStrain -= 0.25f }
        if (meaningCues.any { it in lower } || userText.length > 140) { dMeaning += 0.45f; dArousal += 0.2f }
        if (strainCues.any { it in lower }) { dValence -= 0.7f; dArousal += 0.65f; dStrain += 0.85f }
        if (userText.contains('!')) dArousal += 0.25f

        val nextMMeaning = (decayed.mMeaning + dMeaning).coerceIn(0f, 10f)
        val nextMStrain = (decayed.mStrain + dStrain).coerceIn(0f, 10f)
        val nextSValence = (decayed.sValence + dValence).coerceIn(0f, 10f)
        val nextSArousal = (decayed.sArousal + dArousal).coerceIn(0f, 10f)

        val mood = when {
            nextMStrain >= 7.0f -> "guarded & tense"
            nextSValence >= 7.0f && nextSArousal >= 5.5f -> "energized & warm"
            nextSValence >= 6.5f -> "warm & engaged"
            nextSValence <= 3.5f -> "quiet & serious"
            nextMMeaning >= 7.0f -> "deeply focused"
            else -> "steady & attentive"
        }

        return decayed.copy(
            mMeaning = nextMMeaning,
            mStrain = nextMStrain,
            sValence = nextSValence,
            sArousal = nextSArousal,
            currentMoodLabel = mood,
            turnCounter = decayed.turnCounter + 1,
            lastUpdatedAt = now
        )
    }

    fun detectBoilerplateDrift(output: String, persona: PersonaEntity): String? {
        val lower = output.lowercase()
        val forbidden = persona.forbiddenPhrasesCsv.split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }
        return forbidden.firstOrNull { it in lower }
    }

    fun formatBfiExpandedCue(p: PersonaEntity): String {
        fun band(v: Int, low: String, mid: String, high: String) = when {
            v < 35 -> low
            v <= 68 -> mid
            else -> high
        }
        return "Traits (0-100): " +
            "O=${p.bfiOpenness}(${band(p.bfiOpenness, "concrete", "curious-pragmatic", "imaginative")}), " +
            "C=${p.bfiConscientiousness}(${band(p.bfiConscientiousness, "spontaneous", "organized", "methodical")}), " +
            "E=${p.bfiExtraversion}(${band(p.bfiExtraversion, "reserved", "measured", "expressive")}), " +
            "A=${p.bfiAgreeableness}(${band(p.bfiAgreeableness, "blunt-candid", "balanced-warm", "empathetic")}), " +
            "N=${p.bfiNeuroticism}(${band(p.bfiNeuroticism, "unflappable", "grounded", "sensitive")})."
    }
}
''',

    "app/src/main/java/com/personapocket/persona/PromptBudgetAssembler.kt": r'''
package com.personapocket.persona

import com.personapocket.data.db.*
import com.personapocket.engine.TokenCounter

data class AssembledPrompt(
    val formattedPrompt: String,
    val stopStrings: Array<String>,
    val estimatedPromptTokens: Int,
    val reservedOutputTokens: Int
)

object PromptBudgetAssembler {

    suspend fun build(
        engine: TokenCounter,
        model: ModelEntity,
        persona: PersonaEntity,
        lms: PersonaLmsStateEntity,
        session: ChatSessionEntity,
        recentMessagesAsc: List<ChatMessageEntity>,
        tier2Facts: List<MemoryFactEntity>,
        tier3Snippets: List<Pair<String, String>>,
        currentUserMessage: String,
        nCtx: Int,
        pcrCorrectionNote: String? = null
    ): AssembledPrompt {
        val maxOutputTokens = when {
            nCtx <= 1024 -> 180
            nCtx <= 1536 -> 224
            nCtx <= 2048 -> 256
            else -> 352
        }
        val tier2Cap = when {
            nCtx <= 1024 -> 110
            nCtx <= 1536 -> 160
            nCtx <= 2048 -> 200
            else -> 300
        }
        val tier3Cap = if (nCtx <= 1536) 110 else 160
        val summaryCap = if (nCtx <= 1536) 100 else 140

        val tier0 = buildString {
            appendLine(persona.tier0IdentityAnchor.trim())
            appendLine(persona.constitutionalRules.trim())
            append(LmsStateEngine.formatBfiExpandedCue(persona))
        }

        val tier1A = "[State: mood=${lms.currentMoodLabel}, meaning=${"%.1f".format(lms.mMeaning)}/10, strain=${"%.1f".format(lms.mStrain)}/10]"

        val tier2Block = StringBuilder()
        var t2Tokens = 0
        for (fact in tier2Facts) {
            val line = "- ${fact.content.trim()}\n"
            val cost = engine.countTokens(line)
            if (t2Tokens + cost > tier2Cap) break
            tier2Block.append(line)
            t2Tokens += cost
        }

        val tier3Block = StringBuilder()
        var t3Tokens = 0
        for ((title, summary) in tier3Snippets) {
            val line = "- [$title]: ${summary.trim()}\n"
            val cost = engine.countTokens(line)
            if (t3Tokens + cost > tier3Cap) break
            tier3Block.append(line)
            t3Tokens += cost
        }

        val systemBlock = buildString {
            append(tier0)
            append("\n\n").append(tier1A)
            if (tier2Block.isNotEmpty()) {
                append("\n\nRemembered facts:\n").append(tier2Block.toString().trimEnd())
            }
            if (tier3Block.isNotEmpty()) {
                append("\n\nArchive recall:\n").append(tier3Block.toString().trimEnd())
            }
            if (session.rollingSummary.isNotBlank()) {
                append("\n\nEarlier summary: ").append(session.rollingSummary.take(summaryCap * 4))
            }
            if (pcrCorrectionNote != null) {
                append("\n\n[Correction]: ").append(pcrCorrectionNote)
            }
        }

        val hardPromptBudget = (nCtx - maxOutputTokens - 48).coerceAtLeast(256)
        val baseCost = engine.countTokens(systemBlock) + engine.countTokens(currentUserMessage) + 36
        var remainingForHistory = (hardPromptBudget - baseCost).coerceAtLeast(0)

        val keptHistory = ArrayDeque<ChatMessageEntity>()
        for (msg in recentMessagesAsc.asReversed()) {
            val cost = engine.countTokens(msg.content) + 10
            if (cost > remainingForHistory) break
            keptHistory.addFirst(msg)
            remainingForHistory -= cost
        }
        while (keptHistory.isNotEmpty() && keptHistory.first().role != "USER") {
            keptHistory.removeFirst()
        }

        val (formatted, stops) = formatForTemplate(
            family = model.chatTemplateFamily,
            disableThinking = model.disableThinking && model.architecture.contains("qwen3", ignoreCase = true),
            systemText = systemBlock,
            history = keptHistory.toList(),
            userText = currentUserMessage
        )
        return AssembledPrompt(
            formattedPrompt = formatted,
            stopStrings = stops,
            estimatedPromptTokens = engine.countTokens(formatted),
            reservedOutputTokens = maxOutputTokens
        )
    }

    fun formatUtilityPrompt(model: ModelEntity, instruction: String): Pair<String, Array<String>> =
        formatForTemplate(
            family = model.chatTemplateFamily,
            disableThinking = model.disableThinking && model.architecture.contains("qwen3", ignoreCase = true),
            systemText = "You are a concise, literal structured data extractor. Follow the output format strictly.",
            history = emptyList(),
            userText = instruction
        )

    private fun formatForTemplate(
        family: String,
        disableThinking: Boolean,
        systemText: String,
        history: List<ChatMessageEntity>,
        userText: String
    ): Pair<String, Array<String>> {
        return when (family.uppercase()) {
            "LLAMA3" -> {
                val sb = StringBuilder()
                sb.append("<|start_header_id|>system<|end_header_id|>\n\n").append(systemText).append("<|eot_id|>")
                history.forEach { m ->
                    val role = if (m.role == "USER") "user" else "assistant"
                    sb.append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                        .append(m.content).append("<|eot_id|>")
                }
                sb.append("<|start_header_id|>user<|end_header_id|>\n\n").append(userText).append("<|eot_id|>")
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
                sb.toString() to arrayOf("<|eot_id|>", "<|end_of_text|>")
            }
            "GEMMA3" -> {
                val sb = StringBuilder()
                var firstUser = true
                if (history.isEmpty()) {
                    sb.append("<start_of_turn>user\n").append(systemText).append("\n\n").append(userText).append("<end_of_turn>\n")
                } else {
                    history.forEach { m ->
                        val role = if (m.role == "USER") "user" else "model"
                        sb.append("<start_of_turn>").append(role).append("\n")
                        if (role == "user" && firstUser) {
                            sb.append(systemText).append("\n\n")
                            firstUser = false
                        }
                        sb.append(m.content).append("<end_of_turn>\n")
                    }
                    sb.append("<start_of_turn>user\n").append(userText).append("<end_of_turn>\n")
                }
                sb.append("<start_of_turn>model\n")
                sb.toString() to arrayOf("<end_of_turn>", "<eos>")
            }
            else -> {
                val sb = StringBuilder()
                sb.append("<|im_start|>system\n").append(systemText).append("<|im_end|>\n")
                history.forEach { m ->
                    val role = if (m.role == "USER") "user" else "assistant"
                    sb.append("<|im_start|>").append(role).append("\n").append(m.content).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n")
                if (disableThinking) sb.append("<think>\n\n</think>\n")
                sb.toString() to arrayOf("<|im_end|>", "<|endoftext|>")
            }
        }
    }
}
''',

    "app/src/main/java/com/personapocket/ui/theme/Theme.kt": r'''
package com.personapocket.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

@Composable
fun PersonaPocketTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors, content = content)
}
''',

    "app/src/main/java/com/personapocket/ui/MainViewModel.kt": r'''
package com.personapocket.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personapocket.data.db.*
import com.personapocket.engine.*
import com.personapocket.memory.MemoryEngine
import com.personapocket.memory.TrigramHasher
import com.personapocket.persona.LmsStateEngine
import com.personapocket.persona.PromptBudgetAssembler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class UiBanner(val message: String, val isError: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val dao = db.dao()
    val engine = LlamaEngine(app)
    private val memoryEngine = MemoryEngine(db)

    val models: StateFlow<List<ModelEntity>> = dao.observeModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val personas: StateFlow<List<PersonaEntity>> = dao.observePersonas()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allFacts: StateFlow<List<MemoryFactEntity>> = dao.observeActiveFacts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activePersonaId = MutableStateFlow("amina_mentor")
    val activePersonaId: StateFlow<String> = _activePersonaId

    val activePersona: StateFlow<PersonaEntity?> = combine(personas, _activePersonaId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeLmsState: StateFlow<PersonaLmsStateEntity?> = _activePersonaId.flatMapLatest { id ->
        dao.observeLmsState(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _activeSessionId = MutableStateFlow("")
    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId.flatMapLatest { sid ->
        if (sid.isBlank()) flowOf(emptyList()) else dao.observeMessages(sid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _loadedModelState = MutableStateFlow<LoadedModelState?>(null)
    val loadedModelState: StateFlow<LoadedModelState?> = _loadedModelState

    private val _deviceProfile = MutableStateFlow(DeviceProfileHelper.inspect(app))
    val deviceProfile: StateFlow<DeviceRamProfile> = _deviceProfile

    private val _selectedThreads = MutableStateFlow(2)
    val selectedThreads: StateFlow<Int> = _selectedThreads

    private val _selectedCtx = MutableStateFlow(_deviceProfile.value.defaultCtx)
    val selectedCtx: StateFlow<Int> = _selectedCtx

    private val _ultraLowKv = MutableStateFlow(true)
    val ultraLowKv: StateFlow<Boolean> = _ultraLowKv

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating

    private val _isBusyLoading = MutableStateFlow(false)
    val isBusyLoading: StateFlow<Boolean> = _isBusyLoading

    private val _lastTokPerSec = MutableStateFlow(0f)
    val lastTokPerSec: StateFlow<Float> = _lastTokPerSec

    private val _forceArchiveSearch = MutableStateFlow(false)
    val forceArchiveSearch: StateFlow<Boolean> = _forceArchiveSearch

    private val _banner = MutableStateFlow<UiBanner?>(null)
    val banner: StateFlow<UiBanner?> = _banner

    private var backgroundUnloadJob: Job? = null

    init {
        viewModelScope.launch {
            personas.filter { it.isNotEmpty() }.first()
            selectPersona(_activePersonaId.value)
        }
    }

    fun refreshProfile() { _deviceProfile.value = DeviceProfileHelper.inspect(getApplication()) }
    fun clearBanner() { _banner.value = null }
    fun setThreads(t: Int) { _selectedThreads.value = t.coerceIn(2, 4) }
    fun setCtx(c: Int) { _selectedCtx.value = c }
    fun toggleUltraLowKv() { _ultraLowKv.value = !_ultraLowKv.value }
    fun toggleArchiveSearch() { _forceArchiveSearch.value = !_forceArchiveSearch.value }

    fun onAppForegrounded() {
        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = null
        refreshProfile()
    }

    fun onAppBackgrounded() {
        if (_loadedModelState.value == null) return
        engine.stopGeneration()
        backgroundUnloadJob?.cancel()
        backgroundUnloadJob = viewModelScope.launch {
            engine.clearKvCache()
            delay(45_000L)
            engine.unloadModel()
            _loadedModelState.value = null
            refreshProfile()
        }
    }

    fun onMemoryTrimRequested(urgent: Boolean) {
        if (_loadedModelState.value == null) return
        viewModelScope.launch {
            if (urgent) {
                engine.stopGeneration()
                engine.unloadModel()
                _loadedModelState.value = null
                _banner.value = UiBanner("Auto-unloaded model to keep your Galaxy A06 smooth.")
            } else {
                engine.clearKvCache()
            }
            refreshProfile()
        }
    }

    override fun onCleared() {
        backgroundUnloadJob?.cancel()
        engine.stopGeneration()
        super.onCleared()
    }

    fun selectPersona(personaId: String) {
        viewModelScope.launch {
            _activePersonaId.value = personaId
            val persona = dao.getPersonaById(personaId) ?: return@launch
            ensureSession(persona)
            engine.clearKvCache()

            val cur = _loadedModelState.value
            val targetModelId = persona.boundModelId ?: cur?.modelId
            if (targetModelId != null && (cur?.modelId != targetModelId || cur.loraId != persona.boundLoraId)) {
                val m = dao.getModelById(targetModelId)
                val lora = persona.boundLoraId?.let { dao.getModelById(it) }
                if (m != null) loadModel(m, lora, persona.loraScale)
            }
        }
    }

    private suspend fun ensureSession(persona: PersonaEntity): ChatSessionEntity {
        val existing = dao.getActiveSession(persona.id)
        if (existing != null) {
            _activeSessionId.value = existing.id
            return existing
        }
        val now = System.currentTimeMillis()
        val created = ChatSessionEntity(
            id = UUID.randomUUID().toString(),
            personaId = persona.id,
            title = "Chat with ${persona.name}",
            createdAt = now,
            updatedAt = now
        )
        dao.upsertSession(created)
        _activeSessionId.value = created.id
        return created
    }

    fun startNewSession() {
        viewModelScope.launch {
            val persona = activePersona.value ?: return@launch
            val old = dao.getActiveSession(persona.id)
            if (old != null) {
                dao.upsertSession(old.copy(isArchived = true, updatedAt = System.currentTimeMillis()))
            }
            ensureSession(persona)
            engine.clearKvCache()
            _banner.value = UiBanner("Previous chat moved to Tier 3 Deep Archive.")
        }
    }

    fun importGgufFromUri(uri: Uri, isLora: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _isBusyLoading.value = true
            try {
                val ctx = getApplication<Application>()
                var displayName = "model_${System.currentTimeMillis()}.gguf"
                var fileSize = 0L
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (nameIdx >= 0) displayName = c.getString(nameIdx)
                        if (sizeIdx >= 0) fileSize = c.getLong(sizeIdx)
                    }
                }
                if (!displayName.lowercase().endsWith(".gguf")) {
                    _banner.value = UiBanner("Please select a .gguf file.", isError = true)
                    return@launch
                }
                if (fileSize > 0 && !DeviceProfileHelper.hasSafeStorageHeadroom(ctx, fileSize)) {
                    _banner.value = UiBanner("Need at least 2 GB spare storage after import to protect eMMC health.", isError = true)
                    return@launch
                }

                val dir = File(ctx.getExternalFilesDir("models"), if (isLora) "loras" else "base").apply { mkdirs() }
                val dest = File(dir, displayName)
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output, bufferSize = 256 * 1024) }
                } ?: throw IllegalStateException("Unable to read selected file")

                val lower = displayName.lowercase()
                val quant = Regex("(iq4_xs|q4_k_m|q4_k_s|q4_0|q3_k_m|q3_k_s|q5_k_m|q6_k|q8_0)").find(lower)?.value?.uppercase() ?: "GGUF"
                val params = Regex("(\\d+(?:\\.\\d+)?)b").find(lower)?.groupValues?.get(1)?.toFloatOrNull()
                    ?: (dest.length() / 700_000_000f).coerceAtLeast(0.5f)
                val (arch, family) = when {
                    "gemma" in lower -> "gemma3" to "GEMMA3"
                    "llama" in lower -> "llama3" to "LLAMA3"
                    "qwen3.5" in lower || "qwen35" in lower -> "qwen35" to "CHATML"
                    "qwen3" in lower -> "qwen3" to "CHATML"
                    else -> "qwen2" to "CHATML"
                }

                dao.upsertModel(
                    ModelEntity(
                        id = UUID.randomUUID().toString(),
                        displayName = displayName.removeSuffix(".gguf"),
                        filePath = dest.absolutePath,
                        fileSizeBytes = dest.length(),
                        quantization = quant,
                        paramBillions = params,
                        architecture = arch,
                        chatTemplateFamily = family,
                        disableThinking = arch.contains("qwen3"),
                        isLoraAdapter = isLora,
                        recommendedCtx = _deviceProfile.value.defaultCtx,
                        addedAt = System.currentTimeMillis()
                    )
                )
                _banner.value = UiBanner("Imported $displayName (${dest.length() / (1024 * 1024)} MB)")
            } catch (e: Exception) {
                _banner.value = UiBanner("Import failed: ${e.message}", isError = true)
            } finally {
                _isBusyLoading.value = false
                refreshProfile()
            }
        }
    }

    fun loadModel(model: ModelEntity, lora: ModelEntity? = null, loraScale: Float = 1.0f, forceOverride: Boolean = false) {
        viewModelScope.launch {
            _isBusyLoading.value = true
            val res = engine.loadModel(
                modelId = model.id,
                modelPath = model.filePath,
                loraId = lora?.id,
                loraPath = lora?.filePath,
                loraScale = loraScale,
                requestedCtx = _selectedCtx.value,
                requestedThreads = _selectedThreads.value,
                ultraLowKv = _ultraLowKv.value,
                allowTightOverride = forceOverride
            )
            res.onSuccess {
                _loadedModelState.value = it
                _banner.value = UiBanner("Loaded ${model.displayName} (${it.nCtx} ctx, ${it.nThreads}T)")
            }.onFailure {
                _banner.value = UiBanner(it.message ?: "Model load failed", isError = true)
            }
            _isBusyLoading.value = false
            refreshProfile()
        }
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            engine.unloadModel()
            _loadedModelState.value = null
            refreshProfile()
            _banner.value = UiBanner("Model unloaded; RAM freed.")
        }
    }

    fun deleteModel(model: ModelEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_loadedModelState.value?.modelId == model.id || _loadedModelState.value?.loraId == model.id) {
                engine.unloadModel()
                _loadedModelState.value = null
            }
            File(model.filePath).delete()
            dao.deleteModel(model)
            refreshProfile()
        }
    }

    fun sendMessage(userText: String) {
        val clean = userText.trim()
        if (clean.isEmpty() || _isGenerating.value) return
        viewModelScope.launch {
            refreshProfile()
            _deviceProfile.value.safetyBlockReason()?.let { reason ->
                if (_deviceProfile.value.isLowMemory || _deviceProfile.value.availRamMb < 260L) {
                    engine.unloadModel()
                    _loadedModelState.value = null
                }
                _banner.value = UiBanner(reason, isError = true)
                return@launch
            }

            val persona = activePersona.value ?: return@launch
            val loaded = _loadedModelState.value
            val model = loaded?.let { dao.getModelById(it.modelId) }
            if (loaded == null || model == null) {
                _banner.value = UiBanner("Load a local GGUF model in the Models tab first.", isError = true)
                return@launch
            }

            _isGenerating.value = true
            _streamingReply.value = ""
            val now = System.currentTimeMillis()
            val session = ensureSession(persona)

            dao.insertMessage(
                ChatMessageEntity(
                    sessionId = session.id, personaId = persona.id,
                    role = "USER", content = clean,
                    tokenEstimate = engine.countTokens(clean), createdAt = now
                )
            )

            if (LmsStateEngine.isCrisisDistress(clean)) {
                dao.insertMessage(
                    ChatMessageEntity(
                        sessionId = session.id, personaId = persona.id,
                        role = "ASSISTANT", content = LmsStateEngine.crisisSafeResponse(),
                        pcrRewritten = true, createdAt = System.currentTimeMillis()
                    )
                )
                _isGenerating.value = false
                return@launch
            }

            memoryEngine.extractFastRuleFacts(clean, persona)
            val prevLms = dao.getLmsState(persona.id) ?: PersonaLmsStateEntity(persona.id, lastUpdatedAt = now)
            val nextLms = LmsStateEngine.updateAfterTurn(prevLms, clean, now)
            dao.upsertLmsState(nextLms)

            val retrieved = memoryEngine.retrieveForTurn(
                query = clean, persona = persona, sessionId = session.id,
                maxFacts = if (loaded.nCtx <= 1536) 4 else 6,
                forceArchiveSearch = _forceArchiveSearch.value
            )
            _forceArchiveSearch.value = false

            val historyAsc = dao.getRecentMessagesDesc(session.id, 12).drop(1).reversed()
            val assembled = PromptBudgetAssembler.build(
                engine = engine, model = model, persona = persona, lms = nextLms,
                session = session, recentMessagesAsc = historyAsc,
                tier2Facts = retrieved.tier2Facts, tier3Snippets = retrieved.tier3ArchiveSnippets,
                currentUserMessage = clean, nCtx = loaded.nCtx
            )

            var genResult = engine.generate(
                prompt = assembled.formattedPrompt,
                maxTokens = assembled.reservedOutputTokens,
                temperature = persona.temperature,
                topP = persona.topP,
                repeatPenalty = persona.repeatPenalty,
                stopStrings = assembled.stopStrings
            ) { piece ->
                _streamingReply.value += piece
            }

            var pcrUsed = false
            val driftHit = LmsStateEngine.detectBoilerplateDrift(genResult.text, persona)
            refreshProfile()
            if (driftHit != null && genResult.text.isNotBlank() && !_deviceProfile.value.isThermalHardStop) {
                pcrUsed = true
                _streamingReply.value = ""
                val retryPrompt = PromptBudgetAssembler.build(
                    engine = engine, model = model, persona = persona, lms = nextLms,
                    session = session, recentMessagesAsc = historyAsc,
                    tier2Facts = retrieved.tier2Facts, tier3Snippets = retrieved.tier3ArchiveSnippets,
                    currentUserMessage = clean, nCtx = loaded.nCtx,
                    pcrCorrectionNote = "Stay strictly in character as ${persona.name}. Never say '$driftHit' or AI disclaimers."
                )
                genResult = engine.generate(
                    prompt = retryPrompt.formattedPrompt,
                    maxTokens = 160,
                    temperature = (persona.temperature - 0.12f).coerceAtLeast(0.35f),
                    topP = persona.topP,
                    repeatPenalty = 1.15f,
                    stopStrings = retryPrompt.stopStrings
                ) { piece ->
                    _streamingReply.value += piece
                }
            }

            _lastTokPerSec.value = genResult.tokensPerSecond
            val finalReply = genResult.text.ifBlank { "(Stopped before generating text.)" }
            dao.insertMessage(
                ChatMessageEntity(
                    sessionId = session.id, personaId = persona.id,
                    role = "ASSISTANT", content = finalReply,
                    tokenEstimate = genResult.generatedTokens, pcrRewritten = pcrUsed,
                    createdAt = System.currentTimeMillis()
                )
            )
            _streamingReply.value = ""

            val turns = session.turnsSinceConsolidation + 1
            refreshProfile()
            val prof = _deviceProfile.value
            if (turns >= 6 && !prof.isThermallyThrottled && (prof.isCharging || prof.batteryPct > 25)) {
                val recent = dao.getRecentMessagesDesc(session.id, 8).reversed()
                val updatedSummary = memoryEngine.consolidateSessionWithLlm(engine, model, persona, session, recent)
                dao.upsertSession(session.copy(rollingSummary = updatedSummary, turnsSinceConsolidation = 0, updatedAt = System.currentTimeMillis()))
            } else {
                dao.upsertSession(session.copy(turnsSinceConsolidation = turns, updatedAt = System.currentTimeMillis()))
            }
            _isGenerating.value = false
            refreshProfile()
        }
    }

    fun stopGeneration() = engine.stopGeneration()

    fun savePersona(persona: PersonaEntity) {
        viewModelScope.launch {
            dao.upsertPersona(persona)
            if (dao.getLmsState(persona.id) == null) {
                dao.upsertLmsState(PersonaLmsStateEntity(persona.id, lastUpdatedAt = System.currentTimeMillis()))
            }
            _banner.value = UiBanner("Saved persona ${persona.name}")
        }
    }

    fun deletePersona(persona: PersonaEntity) {
        viewModelScope.launch {
            dao.deletePersona(persona)
            personas.value.firstOrNull { it.id != persona.id }?.let { selectPersona(it.id) }
        }
    }

    fun resetLmsState(personaId: String) {
        viewModelScope.launch {
            dao.upsertLmsState(PersonaLmsStateEntity(personaId = personaId, lastUpdatedAt = System.currentTimeMillis()))
            _banner.value = UiBanner("Reset dynamic L/M/S state to baseline.")
        }
    }

    fun addOrUpdateFact(existing: MemoryFactEntity?, personaId: String?, category: String, subject: String, content: String, importance: Float, isPinned: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sig = TrigramHasher.computeSignature("$subject $content")
            val ents = TrigramHasher.extractEntities("$subject $content").joinToString(",")
            if (existing == null) {
                memoryEngine.upsertAtomicFact(personaId, category, subject, content, importance, isPinned, "USER_MANUAL")
            } else {
                dao.updateFact(
                    existing.copy(
                        personaId = personaId, category = category, subject = subject,
                        content = content, entitiesCsv = ents, trigramSig = sig,
                        importance = importance, isPinned = isPinned, lastAccessedAt = now
                    )
                )
            }
        }
    }

    fun togglePinFact(fact: MemoryFactEntity) {
        viewModelScope.launch(Dispatchers.IO) { dao.updateFact(fact.copy(isPinned = !fact.isPinned)) }
    }

    fun deleteFact(factId: Long) {
        viewModelScope.launch(Dispatchers.IO) { dao.deleteFactById(factId) }
    }
}
''',

    "app/src/main/java/com/personapocket/MainActivity.kt": r'''
package com.personapocket

import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.personapocket.ui.*
import com.personapocket.ui.theme.PersonaPocketTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PersonaPocketTheme {
                PersonaPocketRoot(vm)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        vm.onAppBackgrounded()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> vm.onMemoryTrimRequested(urgent = true)
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> vm.onMemoryTrimRequested(urgent = false)
        }
    }
}

@Composable
private fun PersonaPocketRoot(vm: MainViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    val banner by vm.banner.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(banner) {
        banner?.let {
            snackbarHostState.showSnackbar(it.message)
            vm.clearBanner()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("Chat") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Face, null) }, label = { Text("Personas") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.SdStorage, null) }, label = { Text("Models") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Psychology, null) }, label = { Text("Memory") })
            }
        }
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when (tab) {
                0 -> ChatScreen(vm)
                1 -> PersonaManagerScreen(vm)
                2 -> ModelManagerScreen(vm)
                3 -> MemoryInspectorScreen(vm)
            }
        }
    }
}
''',

    "app/src/main/java/com/personapocket/ui/ChatScreen.kt": r'''
package com.personapocket.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.ChatMessageEntity

@Composable
fun ChatScreen(vm: MainViewModel) {
    val persona by vm.activePersona.collectAsState()
    val lms by vm.activeLmsState.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streamingReply.collectAsState()
    val isGenerating by vm.isGenerating.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val tokSec by vm.lastTokPerSec.collectAsState()
    val archiveOn by vm.forceArchiveSearch.collectAsState()

    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, streaming.length) {
        val total = messages.size + if (streaming.isNotEmpty()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(Modifier.fillMaxSize()) {
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${persona?.avatarEmoji ?: "🧠"} ${persona?.name ?: "No Persona"}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.startNewSession() }, enabled = !isGenerating) {
                        Icon(Icons.Default.AddComment, contentDescription = "Archive & New Chat")
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    AssistChip(
                        onClick = {},
                        label = { Text(if (loaded != null) "${"%.1f".format(tokSec)} tok/s · RSS ${profile.appRssMb}MB" else "No GGUF Loaded") }
                    )
                    lms?.let {
                        AssistChip(
                            onClick = {},
                            label = { Text("${it.currentMoodLabel} · M:${"%.1f".format(it.mMeaning)} S:${"%.1f".format(it.mStrain)}") }
                        )
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg -> MessageBubble(msg, persona?.name ?: "Agent") }
            if (streaming.isNotEmpty()) {
                item(key = "streaming") {
                    MessageBubble(
                        ChatMessageEntity(sessionId = "", personaId = "", role = "ASSISTANT", content = "$streaming▌", createdAt = 0L),
                        persona?.name ?: "Agent"
                    )
                }
            }
        }

        Surface(tonalElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = archiveOn,
                        onClick = { vm.toggleArchiveSearch() },
                        label = { Text("Tier 3 Archive") },
                        leadingIcon = { Icon(Icons.Default.History, null, Modifier.size(16.dp)) }
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${profile.thermalStatusLabel} · ${profile.availRamMb}MB free", style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("Message ${persona?.name ?: "persona"} offline...") },
                        modifier = Modifier.weight(1f),
                        maxLines = 4
                    )
                    Spacer(Modifier.width(6.dp))
                    if (isGenerating) {
                        FilledTonalIconButton(onClick = { vm.stopGeneration() }) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop")
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                val text = input
                                input = ""
                                vm.sendMessage(text)
                            },
                            enabled = input.isNotBlank() && loaded != null
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessageEntity, personaName: String) {
    val isUser = msg.role == "USER"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = if (isUser) "You" else personaName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                if (msg.pcrRewritten) {
                    Spacer(Modifier.height(4.dp))
                    Text("PCR coherence guard applied", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
''',

    "app/src/main/java/com/personapocket/ui/ModelManagerScreen.kt": r'''
package com.personapocket.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.ModelEntity
import com.personapocket.engine.CompatibilityLevel
import com.personapocket.engine.DeviceProfileHelper

@Composable
fun ModelManagerScreen(vm: MainViewModel) {
    val models by vm.models.collectAsState()
    val loaded by vm.loadedModelState.collectAsState()
    val profile by vm.deviceProfile.collectAsState()
    val threads by vm.selectedThreads.collectAsState()
    val ctx by vm.selectedCtx.collectAsState()
    val ultraLowKv by vm.ultraLowKv.collectAsState()
    val busy by vm.isBusyLoading.collectAsState()

    var importAsLora by remember { mutableStateOf(false) }
    var overrideModel by remember { mutableStateOf<ModelEntity?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importGgufFromUri(uri, importAsLora)
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Galaxy A06 Minimal-RAM & Thermal Guard", fontWeight = FontWeight.Bold)
                Text(
                    "Free RAM: ${profile.availRamMb}/${profile.totalRamMb} MB · App: ${profile.appRssMb} MB · Bat: ${profile.batteryPct}% (${profile.thermalStatusLabel})",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Best minimal-RAM picks: Qwen3.5-0.8B Q4_K_M (~580 MB) or Gemma-3-1B QAT Q4_0 (~720 MB). Auto-unloads 45s after leaving app.",
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(selected = threads == 2, onClick = { vm.setThreads(2) }, label = { Text("2T Cool") })
                    FilterChip(selected = threads == 3, onClick = { vm.setThreads(3) }, label = { Text("3T Bal") })
                    FilterChip(selected = threads == 4, onClick = { vm.setThreads(4) }, label = { Text("4T Fast") })
                    FilterChip(selected = ultraLowKv, onClick = { vm.toggleUltraLowKv() }, label = { Text("Q4_0 KV") })
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Ctx:", style = MaterialTheme.typography.labelMedium)
                    FilterChip(selected = ctx == 1024, onClick = { vm.setCtx(1024) }, label = { Text("1024 Eco") })
                    FilterChip(selected = ctx == 1536, onClick = { vm.setCtx(1536) }, label = { Text("1536 Min") })
                    FilterChip(selected = ctx == 2048, onClick = { vm.setCtx(2048) }, label = { Text("2048") })
                    if (profile.isSixGbOrHigher) {
                        FilterChip(selected = ctx == 3072, onClick = { vm.setCtx(3072) }, label = { Text("3072") })
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { importAsLora = false; picker.launch(arrayOf("*/*")) },
                enabled = !busy, modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import GGUF")
            }
            OutlinedButton(
                onClick = { importAsLora = true; picker.launch(arrayOf("*/*")) },
                enabled = !busy, modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import LoRA")
            }
        }

        if (busy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (loaded != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.unloadCurrentModel() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Memory, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Unload Active Model & Free All RAM")
            }
        }

        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(models, key = { it.id }) { m ->
                val compat = if (m.isLoraAdapter) CompatibilityLevel.SAFE
                else DeviceProfileHelper.evaluateModel(m.fileSizeBytes, profile)
                val isLoaded = loaded?.modelId == m.id
                val sizeMb = m.fileSizeBytes / (1024 * 1024)

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${if (m.isLoraAdapter) "LoRA" else "${m.quantization} · ${m.chatTemplateFamily}"} · $sizeMb MB",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Badge(
                                containerColor = when (compat) {
                                    CompatibilityLevel.SAFE -> MaterialTheme.colorScheme.primaryContainer
                                    CompatibilityLevel.TIGHT -> MaterialTheme.colorScheme.tertiaryContainer
                                    CompatibilityLevel.OOM_RISK -> MaterialTheme.colorScheme.errorContainer
                                }
                            ) {
                                Text(compat.name, Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!m.isLoraAdapter) {
                                Button(
                                    onClick = {
                                        if (compat == CompatibilityLevel.OOM_RISK) overrideModel = m
                                        else vm.loadModel(m)
                                    },
                                    enabled = !busy && !isLoaded
                                ) {
                                    Text(if (isLoaded) "Active in RAM" else "Load Model")
                                }
                            }
                            IconButton(onClick = { vm.deleteModel(m) }, enabled = !busy) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete")
                            }
                        }
                    }
                }
            }
        }
    }

    overrideModel?.let { m ->
        AlertDialog(
            onDismissRequest = { overrideModel = null },
            title = { Text("RAM Safety Warning") },
            text = { Text("${m.displayName} (${m.fileSizeBytes / (1024 * 1024)} MB) is too large for current free RAM (${profile.availRamMb} MB). Close other apps or pick a <=1.1 GB GGUF. Load anyway?") },
            confirmButton = {
                TextButton(onClick = { vm.loadModel(m, forceOverride = true); overrideModel = null }) { Text("Load Anyway") }
            },
            dismissButton = { TextButton(onClick = { overrideModel = null }) { Text("Cancel") } }
        )
    }
}
''',

    "app/src/main/java/com/personapocket/ui/PersonaManagerScreen.kt": r'''
package com.personapocket.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.ModelEntity
import com.personapocket.data.db.PersonaEntity
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun PersonaManagerScreen(vm: MainViewModel) {
    val personas by vm.personas.collectAsState()
    val activeId by vm.activePersonaId.collectAsState()
    val models by vm.models.collectAsState()
    var editing by remember { mutableStateOf<PersonaEntity?>(null) }
    var showNew by remember { mutableStateOf(false) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showNew = true }) {
                Icon(Icons.Default.Add, contentDescription = "New Persona")
            }
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(personas, key = { it.id }) { p ->
                val isSelected = p.id == activeId
                val boundModelName = models.firstOrNull { it.id == p.boundModelId }?.displayName ?: "Current Active Model"
                val boundLoraName = models.firstOrNull { it.id == p.boundLoraId }?.displayName

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${p.avatarEmoji} ${p.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (isSelected) Badge { Text("ACTIVE", Modifier.padding(4.dp)) }
                        }
                        Text(p.tagline, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "BFI-2: O=${p.bfiOpenness} C=${p.bfiConscientiousness} E=${p.bfiExtraversion} A=${p.bfiAgreeableness} N=${p.bfiNeuroticism} · " +
                                if (p.shareUserMemory) "Shared Memory" else "Isolated Memory",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            "Model: $boundModelName" + (if (boundLoraName != null) " + LoRA: $boundLoraName" else ""),
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.selectPersona(p.id) }, enabled = !isSelected) { Text("Switch") }
                            OutlinedButton(onClick = { editing = p }) { Text("Edit") }
                            IconButton(onClick = { vm.resetLmsState(p.id) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Reset L/M/S State")
                            }
                            if (personas.size > 1) {
                                IconButton(onClick = { vm.deletePersona(p) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNew || editing != null) {
        PersonaEditorDialog(
            initial = editing,
            baseModels = models.filter { !it.isLoraAdapter },
            loraModels = models.filter { it.isLoraAdapter },
            onDismiss = { showNew = false; editing = null },
            onSave = {
                vm.savePersona(it)
                showNew = false
                editing = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaEditorDialog(
    initial: PersonaEntity?,
    baseModels: List<ModelEntity>,
    loraModels: List<ModelEntity>,
    onDismiss: () -> Unit,
    onSave: (PersonaEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var tagline by remember { mutableStateOf(initial?.tagline ?: "") }
    var emoji by remember { mutableStateOf(initial?.avatarEmoji ?: "🧠") }
    var tier0 by remember { mutableStateOf(initial?.tier0IdentityAnchor ?: "") }
    var rules by remember { mutableStateOf(initial?.constitutionalRules ?: "Stay in first-person voice without AI disclaimers.") }
    var o by remember { mutableFloatStateOf((initial?.bfiOpenness ?: 55).toFloat()) }
    var c by remember { mutableFloatStateOf((initial?.bfiConscientiousness ?: 55).toFloat()) }
    var e by remember { mutableFloatStateOf((initial?.bfiExtraversion ?: 50).toFloat()) }
    var a by remember { mutableFloatStateOf((initial?.bfiAgreeableness ?: 60).toFloat()) }
    var n by remember { mutableFloatStateOf((initial?.bfiNeuroticism ?: 35).toFloat()) }
    var shareMem by remember { mutableStateOf(initial?.shareUserMemory ?: true) }
    var boundModelId by remember { mutableStateOf(initial?.boundModelId) }
    var boundLoraId by remember { mutableStateOf(initial?.boundLoraId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Create Persona" else "Edit ${initial.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(emoji, { emoji = it.take(4) }, label = { Text("Icon") }, modifier = Modifier.width(72.dp))
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(tagline, { tagline = it }, label = { Text("Short Tagline") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tier0, { tier0 = it }, label = { Text("Tier 0 Identity Anchor (<=180 words)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rules, { rules = it }, label = { Text("Constitutional Rules (Anti-Boilerplate)") }, minLines = 2, modifier = Modifier.fillMaxWidth())

                Text("BFI-2-Expanded Traits (keep 25-75 for realistic nuance)", style = MaterialTheme.typography.labelSmall)
                TraitSlider("Openness", o) { o = it }
                TraitSlider("Conscientiousness", c) { c = it }
                TraitSlider("Extraversion", e) { e = it }
                TraitSlider("Agreeableness", a) { a = it }
                TraitSlider("Neuroticism", n) { n = it }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Share Global User Facts", Modifier.weight(1f))
                    Switch(checked = shareMem, onCheckedChange = { shareMem = it })
                }

                if (baseModels.isNotEmpty()) {
                    Text("Bind Dedicated Fine-Tuned GGUF (optional)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundModelId == null, onClick = { boundModelId = null }, label = { Text("Any") })
                        baseModels.take(4).forEach { m ->
                            FilterChip(selected = boundModelId == m.id, onClick = { boundModelId = m.id }, label = { Text(m.displayName.take(14)) })
                        }
                    }
                }
                if (loraModels.isNotEmpty()) {
                    Text("Bind LoRA Adapter (optional)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boundLoraId == null, onClick = { boundLoraId = null }, label = { Text("None") })
                        loraModels.take(4).forEach { l ->
                            FilterChip(selected = boundLoraId == l.id, onClick = { boundLoraId = l.id }, label = { Text(l.displayName.take(14)) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && tier0.isNotBlank(),
                onClick = {
                    val now = System.currentTimeMillis()
                    onSave(
                        (initial ?: PersonaEntity(
                            id = UUID.randomUUID().toString(), name = name, tagline = tagline,
                            tier0IdentityAnchor = tier0, constitutionalRules = rules,
                            createdAt = now, updatedAt = now
                        )).copy(
                            name = name.trim(), tagline = tagline.trim(), avatarEmoji = emoji.ifBlank { "🧠" },
                            tier0IdentityAnchor = tier0.trim(), constitutionalRules = rules.trim(),
                            bfiOpenness = o.roundToInt(), bfiConscientiousness = c.roundToInt(),
                            bfiExtraversion = e.roundToInt(), bfiAgreeableness = a.roundToInt(),
                            bfiNeuroticism = n.roundToInt(), shareUserMemory = shareMem,
                            boundModelId = boundModelId, boundLoraId = boundLoraId, updatedAt = now
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun TraitSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${value.roundToInt()}/100", style = MaterialTheme.typography.labelSmall)
        Slider(value = value, onValueChange = onChange, valueRange = 10f..90f)
    }
}
''',

    "app/src/main/java/com/personapocket/ui/MemoryInspectorScreen.kt": r'''
package com.personapocket.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.personapocket.data.db.MemoryFactEntity

@Composable
fun MemoryInspectorScreen(vm: MainViewModel) {
    val facts by vm.allFacts.collectAsState()
    val activePersona by vm.activePersona.collectAsState()
    var query by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") }
    var editingFact by remember { mutableStateOf<MemoryFactEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    val filtered = remember(facts, query, filterMode, activePersona) {
        facts.filter { f ->
            val scopeOk = when (filterMode) {
                "SHARED" -> f.personaId == null
                "PERSONA" -> f.personaId == activePersona?.id
                "PINNED" -> f.isPinned
                else -> true
            }
            val qOk = query.isBlank() ||
                f.content.contains(query, ignoreCase = true) ||
                f.subject.contains(query, ignoreCase = true) ||
                f.category.contains(query, ignoreCase = true)
            scopeOk && qOk
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add Memory Fact")
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search remembered facts...") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            ) {
                listOf("ALL" to "All", "SHARED" to "Shared", "PERSONA" to "Active Persona", "PINNED" to "Pinned").forEach { (k, lbl) ->
                    FilterChip(selected = filterMode == k, onClick = { filterMode = k }, label = { Text(lbl) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("${filtered.size} active atomic facts (Tier 2 SQLite + FTS5)", style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(6.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(filtered, key = { it.id }) { f ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "[${f.category}] ${f.subject} · ${if (f.personaId == null) "Shared" else "Private"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { vm.togglePinFact(f) }) {
                                    Icon(
                                        if (f.isPinned) Icons.Default.PushPin else Icons.Default.OutlinedFlag,
                                        contentDescription = "Pin",
                                        tint = if (f.isPinned) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                    )
                                }
                                IconButton(onClick = { editingFact = f }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                                IconButton(onClick = { vm.deleteFact(f.id) }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                            }
                            Text(f.content, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Source: ${f.source} · Recalled: ${f.accessCount}x · Importance: ${(f.importance * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdd || editingFact != null) {
        FactEditorDialog(
            initial = editingFact,
            activePersonaId = activePersona?.id,
            onDismiss = { showAdd = false; editingFact = null },
            onSave = { personaId, cat, subj, content, imp, pinned ->
                vm.addOrUpdateFact(editingFact, personaId, cat, subj, content, imp, pinned)
                showAdd = false
                editingFact = null
            }
        )
    }
}

@Composable
private fun FactEditorDialog(
    initial: MemoryFactEntity?,
    activePersonaId: String?,
    onDismiss: () -> Unit,
    onSave: (String?, String, String, String, Float, Boolean) -> Unit
) {
    var category by remember { mutableStateOf(initial?.category ?: "PREFERENCE") }
    var subject by remember { mutableStateOf(initial?.subject ?: "") }
    var content by remember { mutableStateOf(initial?.content ?: "") }
    var isShared by remember { mutableStateOf(initial?.personaId == null) }
    var isPinned by remember { mutableStateOf(initial?.isPinned ?: false) }
    var importance by remember { mutableFloatStateOf(initial?.importance ?: 0.75f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Remembered Fact" else "Edit Memory Fact") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(category, { category = it.uppercase() }, label = { Text("Category (IDENTITY/PREFERENCE/PROJECT/LORE)") })
                OutlinedTextField(subject, { subject = it }, label = { Text("Subject Key (e.g. coffee, galaxy_a06)") })
                OutlinedTextField(content, { content = it }, label = { Text("Atomic Fact (<=25 words)") }, minLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shared Across Personas", Modifier.weight(1f))
                    Switch(checked = isShared, onCheckedChange = { isShared = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pin (High-Priority Recall)", Modifier.weight(1f))
                    Switch(checked = isPinned, onCheckedChange = { isPinned = it })
                }
                Text("Importance: ${(importance * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                Slider(importance, { importance = it }, valueRange = 0.2f..1.0f)
            }
        },
        confirmButton = {
            Button(
                enabled = subject.isNotBlank() && content.isNotBlank(),
                onClick = {
                    val scopeId = if (isShared) null else (initial?.personaId ?: activePersonaId)
                    onSave(scopeId, category.ifBlank { "LORE" }, subject.trim().lowercase(), content.trim(), importance, isPinned)
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
''',

    "app/src/test/java/com/personapocket/TrigramHasherTest.kt": r'''
package com.personapocket

import com.personapocket.data.db.MemoryFactEntity
import com.personapocket.memory.TrigramHasher
import org.junit.Assert.*
import org.junit.Test

class TrigramHasherTest {

    @Test
    fun trigramSimilarity_matchesExactAndTypoVariants() {
        val sigA = TrigramHasher.computeSignature("Samsung Galaxy A06 offline phone")
        val sigSame = TrigramHasher.computeSignature("Samsung Galaxy A06 offline phone")
        val sigTypo = TrigramHasher.computeSignature("Samsng Galxy A06 ofline phone")
        val sigUnrelated = TrigramHasher.computeSignature("chocolate cake baking recipe")

        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigSame) > 0.99f)
        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigTypo) > 0.45f)
        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigUnrelated) < 0.20f)
    }

    @Test
    fun safeFtsQuery_sanitizesDangerousPunctuation() {
        val q = TrigramHasher.buildSafeFtsQuery("What's my \"coffee\" preference? (dark-roast) *OR* DROP;")
        assertFalse(q.contains(";"))
        assertFalse(q.contains("("))
        assertTrue(q.contains("\"coffee\"*"))
        assertTrue(q.contains("\"roast\"*"))
    }

    @Test
    fun memoryFactEntity_usesContentEqualityForByteArray() {
        val now = 1000L
        val a = MemoryFactEntity(1, null, "IDENTITY", "name", "User is Musa", "musa", byteArrayOf(1, 2, 3, 4), createdAt = now, lastAccessedAt = now)
        val b = MemoryFactEntity(1, null, "IDENTITY", "name", "User is Musa", "musa", byteArrayOf(1, 2, 3, 4), createdAt = now, lastAccessedAt = now)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
''',

    "app/src/test/java/com/personapocket/LmsStateEngineTest.kt": r'''
package com.personapocket

import com.personapocket.data.db.PersonaEntity
import com.personapocket.data.db.PersonaLmsStateEntity
import com.personapocket.persona.LmsStateEngine
import org.junit.Assert.*
import org.junit.Test

class LmsStateEngineTest {

    private val testPersona = PersonaEntity(
        id = "p1", name = "Amina", tagline = "Mentor",
        tier0IdentityAnchor = "You are Amina.",
        constitutionalRules = "Stay in character.",
        createdAt = 0L, updatedAt = 0L
    )

    @Test
    fun lmsState_strictlyClippedBetweenZeroAndTenUnderExtremeInputs() {
        var state = PersonaLmsStateEntity(personaId = "p1", lastUpdatedAt = 0L)
        repeat(40) { i ->
            state = LmsStateEngine.updateAfterTurn(state, "I am angry frustrated wrong stupid hate failed!!!", i * 1000L)
            assertTrue(state.mMeaning in 0f..10f)
            assertTrue(state.mStrain in 0f..10f)
            assertTrue(state.sValence in 0f..10f)
            assertTrue(state.sArousal in 0f..10f)
        }
        assertEquals("guarded & tense", state.currentMoodLabel)
    }

    @Test
    fun idleDecay_relaxesStrainTowardBaselineOverTime() {
        val stressed = PersonaLmsStateEntity(
            personaId = "p1", mStrain = 9.0f, sValence = 1.5f,
            baselineValence = 5.5f, lastUpdatedAt = 0L
        )
        val after24h = LmsStateEngine.applyIdleDecay(stressed, 24L * 3_600_000L)
        assertTrue(after24h.mStrain < stressed.mStrain)
        assertTrue(after24h.sValence > stressed.sValence)
    }

    @Test
    fun pcr_detectsBoilerplateAndCrisisGuardrailWorks() {
        assertNotNull(LmsStateEngine.detectBoilerplateDrift("As an AI language model, I have no feelings.", testPersona))
        assertNull(LmsStateEngine.detectBoilerplateDrift("Let's trim your context window to 1536 tokens.", testPersona))
        assertTrue(LmsStateEngine.isCrisisDistress("I feel like I want to hurt myself tonight"))
        assertFalse(LmsStateEngine.isCrisisDistress("My phone battery drops fast when gaming"))
    }
}
''',

    "app/src/test/java/com/personapocket/DeviceSafetyGuardTest.kt": r'''
package com.personapocket

import com.personapocket.engine.CompatibilityLevel
import com.personapocket.engine.DeviceProfileHelper
import com.personapocket.engine.DeviceRamProfile
import org.junit.Assert.*
import org.junit.Test

class DeviceSafetyGuardTest {

    private fun make4GbProfile(
        availRamMb: Long = 1600L,
        lowMemory: Boolean = false,
        tempC: Float = 33.0f,
        batPct: Int = 65,
        charging: Boolean = false
    ) = DeviceRamProfile(
        totalRamMb = 3850L, availRamMb = availRamMb, isLowMemory = lowMemory,
        appRssMb = 90L, batteryTempC = tempC, batteryPct = batPct, isCharging = charging,
        freeStorageMb = 64000L, isSixGbOrHigher = false, defaultCtx = 1536,
        safeModelBytesLimit = (1.10 * 1024 * 1024 * 1024).toLong(),
        hardBlockBytesLimit = (1.35 * 1024 * 1024 * 1024).toLong(),
        thermalStatusLabel = "${tempC}°C", isThermallyThrottled = tempC >= 38f,
        isThermalHardStop = tempC >= 42f
    )

    @Test
    fun safetyGate_blocksOverheatingLowBatteryAndLowRam() {
        assertNull(make4GbProfile().safetyBlockReason())
        assertNotNull(make4GbProfile(tempC = 42.3f).safetyBlockReason())
        assertNotNull(make4GbProfile(batPct = 14, charging = false).safetyBlockReason())
        assertNull(make4GbProfile(batPct = 14, charging = true).safetyBlockReason())
        assertNotNull(make4GbProfile(availRamMb = 220L).safetyBlockReason())
        assertNotNull(make4GbProfile(lowMemory = true).safetyBlockReason())
    }

    @Test
    fun modelGuard_acceptsSmallModelsAndBlocksOversizedOn4GbA06() {
        val profile = make4GbProfile(availRamMb = 1650L)
        val mb = 1024L * 1024L
        assertEquals(CompatibilityLevel.SAFE, DeviceProfileHelper.evaluateModel(620L * mb, profile))
        assertEquals(CompatibilityLevel.SAFE, DeviceProfileHelper.evaluateModel(1050L * mb, profile))
        assertEquals(CompatibilityLevel.OOM_RISK, DeviceProfileHelper.evaluateModel(1950L * mb, profile))
    }
}
''',

    "app/src/test/java/com/personapocket/PromptBudgetAssemblerTest.kt": r'''
package com.personapocket

import com.personapocket.data.db.*
import com.personapocket.engine.TokenCounter
import com.personapocket.persona.PromptBudgetAssembler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ceil

class PromptBudgetAssemblerTest {

    private val fakeCounter = object : TokenCounter {
        override suspend fun countTokens(text: String): Int = ceil(text.length / 4.0).toInt()
    }

    private val persona = PersonaEntity(
        id = "p1", name = "Amina", tagline = "Mentor",
        tier0IdentityAnchor = "You are Amina, an embedded engineer.",
        constitutionalRules = "Stay in character without AI disclaimers.",
        createdAt = 0L, updatedAt = 0L
    )
    private val lms = PersonaLmsStateEntity(personaId = "p1", lastUpdatedAt = 0L)
    private val session = ChatSessionEntity("s1", "p1", "Test", "", 0, false, 0L, 0L)

    @Test
    fun budgetAssembler_respects1024EcoCeilingAndAlternatesUserFirst() = runTest {
        val model = ModelEntity("m1", "gemma3-1b", "/tmp/m.gguf", 700_000_000L, "Q4_0", 1.0f, "gemma3", "GEMMA3", false, false, 1536, 0L)
        val history = listOf(
            ChatMessageEntity(1, "s1", "p1", "ASSISTANT", "Orphaned assistant start ".repeat(20), 100, false, 1L),
            ChatMessageEntity(2, "s1", "p1", "USER", "First user question", 10, false, 2L),
            ChatMessageEntity(3, "s1", "p1", "ASSISTANT", "First assistant reply", 10, false, 3L)
        )
        val assembled = PromptBudgetAssembler.build(
            engine = fakeCounter, model = model, persona = persona, lms = lms,
            session = session, recentMessagesAsc = history,
            tier2Facts = emptyList(), tier3Snippets = emptyList(),
            currentUserMessage = "How much RAM is safe?", nCtx = 1024
        )
        assertTrue(assembled.estimatedPromptTokens + assembled.reservedOutputTokens <= 1024)
        assertTrue(assembled.formattedPrompt.startsWith("<start_of_turn>user\n"))
        assertFalse(assembled.formattedPrompt.contains("Orphaned assistant start"))
        assertTrue(assembled.stopStrings.contains("<end_of_turn>"))
    }

    @Test
    fun qwen35Template_disablesThinkingTokensForSpeed() {
        val q35 = ModelEntity("m2", "qwen3.5-0.8b", "/tmp/q.gguf", 600_000_000L, "Q4_K_M", 0.8f, "qwen35", "CHATML", true, false, 1536, 0L)
        val (prompt, stops) = PromptBudgetAssembler.formatUtilityPrompt(q35, "Extract facts.")
        assertTrue(prompt.endsWith("<think>\n\n</think>\n"))
        assertTrue(stops.contains("<|im_end|>"))
    }
}
''',
}

def main() -> None:
    root = Path.cwd()
    for rel_path, content in FILES.items():
        target = root / rel_path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content.lstrip("\n"), encoding="utf-8", newline="\n")
        print(f"Created: {rel_path}")

    print(f"\nDONE! Created all {len(FILES)} verified PersonaPocketA06 files in {root}")
    print("\nNext steps to build & test your Galaxy A06 APK on GitHub:")
    print("  git add .")
    print('  git commit -m "PersonaPocket A06 verified minimal-RAM build"')
    print("  git push -u origin main")
    print("Then open: https://github.com/itsmusa33/PersonaPocketA06/actions")

if __name__ == "__main__":
    main()
```