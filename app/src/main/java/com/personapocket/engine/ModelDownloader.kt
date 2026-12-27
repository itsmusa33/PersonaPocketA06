package com.personapocket.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class PresetModel(
    val displayName: String,
    val repoId: String,
    val fileName: String,
    val approxMb: Int,
    val quant: String,
    val note: String
) {
    fun downloadUrl(): String = "https://huggingface.co/$repoId/resolve/main/$fileName?download=true"
}

data class DownloadProgress(
    val fileName: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val percent: Int
)

object ModelDownloader {
    private val cancelled = AtomicBoolean(false)

    // Verified Galaxy A06 safe GGUF presets on Hugging Face
    val curatedPresets = listOf(
        PresetModel(
            displayName = "Qwen2.5 0.5B Instruct (Fastest)",
            repoId = "bartowski/Qwen2.5-0.5B-Instruct-GGUF",
            fileName = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            approxMb = 398,
            quant = "Q4_K_M",
            note = "Ultra-fast ~14-18 tok/s, ~580 MB RAM (Safest for 4GB A06)"
        ),
        PresetModel(
            displayName = "Qwen3.5 0.8B (Recommended)",
            repoId = "unsloth/Qwen3.5-0.8B-GGUF",
            fileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            approxMb = 533,
            quant = "Q4_K_M",
            note = "Best speed & smartness balance (~760 MB RAM, 4GB & 6GB A06)"
        ),
        PresetModel(
            displayName = "Qwen2.5 1.5B Instruct (Higher Quality)",
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxMb = 1050,
            quant = "Q4_K_M",
            note = "Richer replies (~1.3 GB RAM; best with background apps closed or 6GB A06)"
        )
    )

    fun cancel() { cancelled.set(true) }

    fun buildHfUrl(input: String, optionalFileName: String = ""): Pair<String, String> {
        val clean = input.trim()
        return if (clean.startsWith("http://") || clean.startsWith("https://")) {
            val fname = optionalFileName.trim().ifBlank {
                clean.substringBefore("?").substringAfterLast("/").ifBlank { "downloaded_model.gguf" }
            }
            clean to if (fname.endsWith(".gguf", true)) fname else "$fname.gguf"
        } else {
            val fname = optionalFileName.trim()
            "https://huggingface.co/$clean/resolve/main/$fname?download=true" to fname
        }
    }

    private fun openWithRedirects(urlStr: String, resumeFromBytes: Long): HttpURLConnection {
        var current = urlStr
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "PersonaPocketA06/2.0")
                if (resumeFromBytes > 0L) {
                    setRequestProperty("Range", "bytes=$resumeFromBytes-")
                }
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                current = loc
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many HTTP redirects")
    }

    suspend fun downloadResumable(
        context: Context,
        url: String,
        fileName: String,
        approxSizeBytes: Long = 0L,
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        runCatching {
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (!safeName.lowercase().endsWith(".gguf")) error("File must end with .gguf")

            if (approxSizeBytes > 0L && !DeviceProfileHelper.hasSafeStorageHeadroom(context, approxSizeBytes)) {
                error("Need at least 2 GB spare storage after download to protect your phone's eMMC storage.")
            }

            val dir = File(context.getExternalFilesDir("models"), "base").apply { mkdirs() }
            val finalFile = File(dir, safeName)
            val partFile = File(dir, "$safeName.part")

            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            val conn = openWithRedirects(url, existingBytes)
            val code = conn.responseCode

            val append = (code == 206 && existingBytes > 0L)
            if (code == 416 && existingBytes > 0L) {
                // Already downloaded fully
                conn.disconnect()
                partFile.renameTo(finalFile)
                return@runCatching finalFile
            }
            if (code != 200 && code != 206) {
                conn.disconnect()
                error("Hugging Face returned HTTP $code. Check the repo & filename.")
            }
            if (!append) existingBytes = 0L

            val contentLen = conn.contentLengthLong
            val totalBytes = if (contentLen > 0L) existingBytes + contentLen else approxSizeBytes

            if (totalBytes > 0L && !DeviceProfileHelper.hasSafeStorageHeadroom(context, (totalBytes - existingBytes).coerceAtLeast(0L))) {
                conn.disconnect()
                error("Not enough free storage (need 2 GB spare space after download).")
            }

            var bytesRead = existingBytes
            var lastEmitMs = 0L
            conn.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (cancelled.get()) {
                            conn.disconnect()
                            error("Download paused/cancelled. Tap again to resume from ${bytesRead / (1024 * 1024)} MB.")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        bytesRead += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 250L) {
                            lastEmitMs = now
                            val pct = if (totalBytes > 0L) ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            onProgress(DownloadProgress(safeName, bytesRead, totalBytes, pct))
                        }
                    }
                }
            }
            conn.disconnect()
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) error("Failed to finalize downloaded file")
            onProgress(DownloadProgress(safeName, bytesRead, bytesRead, 100))
            finalFile
        }
    }
}
