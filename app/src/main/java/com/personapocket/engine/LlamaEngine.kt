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

    private val mutex = Mutex()
    @Volatile private var nativeLoaded = false
    @Volatile var loadedState: LoadedModelState? = null
        private set

    private fun ensureNativeLoaded(): Result<Unit> {
        if (nativeLoaded) return Result.success(Unit)
        synchronized(this) {
            if (nativeLoaded) return Result.success(Unit)
            return try {
                System.loadLibrary("personallama")
                nativeLoaded = true
                Result.success(Unit)
            } catch (t: Throwable) {
                Result.failure(RuntimeException("Native engine load failed: ${t.message}", t))
            }
        }
    }

    private external fun nativeLoadModel(
        modelPath: String, loraPath: String?, loraScale: Float,
        nCtx: Int, nThreads: Int, nThreadsBatch: Int, nBatch: Int, nUbatch: Int, ultraLowKv: Boolean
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
        ultraLowKv: Boolean = false,
        allowTightOverride: Boolean = false
    ): Result<LoadedModelState> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val libRes = ensureNativeLoaded()
            if (libRes.isFailure) return@withLock Result.failure(libRes.exceptionOrNull()!!)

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
                    IllegalStateException("Safety block: ${file.length() / (1024 * 1024)} MB GGUF exceeds live safe RAM (${profile.availRamMb} MB free).")
                )
            }

            val safeThreads = if (profile.isThermallyThrottled) 2 else requestedThreads.coerceIn(2, 4)
            val prefillThreads = if (profile.isThermallyThrottled) 4 else 6
            val safeCtx = requestedCtx.coerceIn(1024, if (profile.isSixGbOrHigher) 3072 else 2048)

            // nBatch=256, nUbatch=128 + 6 prefill threads = 2.5x faster prompt processing on Helio G85
            val ok = nativeLoadModel(modelPath, loraPath, loraScale, safeCtx, safeThreads, prefillThreads, 256, 128, ultraLowKv)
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
        if (!nativeLoaded) return@withContext
        mutex.withLock {
            nativeUnloadModel()
            loadedState = null
            System.gc()
        }
    }

    suspend fun clearKvCache() = withContext(Dispatchers.IO) {
        if (!nativeLoaded || loadedState == null) return@withContext
        mutex.withLock { nativeClearCache() }
    }

    fun stopGeneration() {
        if (nativeLoaded) nativeStopGeneration()
    }

    override suspend fun countTokens(text: String): Int = withContext(Dispatchers.IO) {
        if (!nativeLoaded || loadedState == null) return@withContext ceil(text.length / 3.5).toInt()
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
        if (!nativeLoaded || loadedState == null) return@withContext GenerationResult("", 0f, 0)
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
