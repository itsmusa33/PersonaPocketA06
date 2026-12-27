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
    val ultraLowKv: Boolean,
    val loadTimeMs: Long = 0L
)

data class GenerationResult(
    val text: String,
    val tokensPerSecond: Float,
    val generatedTokens: Int,
    val ttftMs: Long = 0L
)

data class BenchmarkRow(
    val threads: Int,
    val loadMs: Long,
    val ttftMs: Long,
    val tokPerSec: Float,
    val error: String? = null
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

            val t0 = System.nanoTime()
            val ok = nativeLoadModel(modelPath, loraPath, loraScale, safeCtx, safeThreads, prefillThreads, 256, 128, ultraLowKv)
            val loadMs = (System.nanoTime() - t0) / 1_000_000L
            if (!ok) {
                Result.failure(RuntimeException("llama.cpp failed to load model. Verify GGUF integrity or --no-mtp export."))
            } else {
                val state = LoadedModelState(modelId, modelPath, loraId, loraPath, safeCtx, safeThreads, ultraLowKv, loadMs)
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
        if (!nativeLoaded || loadedState == null) return@withContext GenerationResult("", 0f, 0, 0L)
        mutex.withLock {
            var tokenCount = 0
            val startNs = System.nanoTime()
            var firstTokenNs = 0L
            val outBytes = nativeGenerate(
                prompt.toByteArray(Charsets.UTF_8), maxTokens, temperature, topP, repeatPenalty, stopStrings,
                object : TokenStreamCallback {
                    override fun onTokenBytes(utf8Bytes: ByteArray) {
                        if (firstTokenNs == 0L) firstTokenNs = System.nanoTime()
                        tokenCount++
                        onToken(String(utf8Bytes, Charsets.UTF_8))
                    }
                }
            )
            val endNs = System.nanoTime()
            val text = String(outBytes, Charsets.UTF_8)
            val ttftMs = if (firstTokenNs > 0L) (firstTokenNs - startNs) / 1_000_000L else (endNs - startNs) / 1_000_000L
            val decodeSec = if (firstTokenNs > 0L && tokenCount > 1) {
                ((endNs - firstTokenNs) / 1e9f).coerceAtLeast(0.01f)
            } else {
                ((endNs - startNs) / 1e9f).coerceAtLeast(0.01f)
            }
            val approxTokens = if (tokenCount > 0) tokenCount else ceil(text.length / 4.0).toInt()
            GenerationResult(text.trim(), approxTokens / decodeSec, approxTokens, ttftMs)
        }
    }

    // Phase 3.1: Real on-device benchmark across 2, 3, and 4 threads (Load ms, TTFT ms, tok/s)
    suspend fun runBenchmark(
        modelId: String,
        modelPath: String,
        nCtx: Int,
        ultraLowKv: Boolean,
        threadCounts: List<Int> = listOf(2, 3, 4),
        onProgress: (String) -> Unit
    ): List<BenchmarkRow> = withContext(Dispatchers.IO) {
        val rows = mutableListOf<BenchmarkRow>()
        val benchPrompt = "<|im_start|>system\nBe concise.<|im_end|>\n<|im_start|>user\nExplain in two short sentences why offline AI on a phone protects privacy.<|im_end|>\n<|im_start|>assistant\n"
        val stops = arrayOf("<|im_end|>", "<|eot_id|>", "<end_of_turn>")

        for (t in threadCounts) {
            val prof = DeviceProfileHelper.inspect(context)
            val block = prof.safetyBlockReason()
            if (block != null) {
                rows.add(BenchmarkRow(t, 0L, 0L, 0f, block))
                break
            }
            onProgress("Testing $t threads (loading model)...")
            val loadRes = loadModel(
                modelId = modelId, modelPath = modelPath, requestedCtx = nCtx,
                requestedThreads = t, ultraLowKv = ultraLowKv, allowTightOverride = false
            )
            if (loadRes.isFailure) {
                rows.add(BenchmarkRow(t, 0L, 0L, 0f, loadRes.exceptionOrNull()?.message ?: "Load failed"))
                continue
            }
            val loadMs = loadRes.getOrThrow().loadTimeMs
            clearKvCache()
            onProgress("Testing $t threads (generating 48 tokens)...")
            val gen = generate(benchPrompt, 48, 0.2f, 0.9f, 1.05f, stops) {}
            rows.add(BenchmarkRow(t, loadMs, gen.ttftMs, gen.tokensPerSecond, null))
        }
        rows
    }
}
