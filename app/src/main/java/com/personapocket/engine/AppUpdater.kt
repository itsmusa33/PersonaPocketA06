package com.personapocket.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.personapocket.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val isNewer: Boolean
)

object AppUpdater {
    private const val VERSION_JSON_URL =
        "https://github.com/itsmusa33/PersonaPocketA06/releases/download/latest/version.json"

    private fun openFollowingRedirects(urlStr: String): HttpURLConnection {
        var current = urlStr
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "PersonaPocketA06/${BuildConfig.VERSION_NAME}")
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
        throw IllegalStateException("Too many redirects")
    }

    suspend fun checkForUpdate(): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openFollowingRedirects(VERSION_JSON_URL)
            if (conn.responseCode != 200) error("Release check failed (HTTP ${conn.responseCode})")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val obj = JSONObject(body)
            val remoteCode = obj.getInt("versionCode")
            val remoteName = obj.getString("versionName")
            val apkUrl = obj.getString("apkUrl")
            UpdateInfo(remoteCode, remoteName, apkUrl, remoteCode > BuildConfig.VERSION_CODE)
        }
    }

    suspend fun downloadAndInstall(context: Context, apkUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "PersonaPocketA06.apk")
            val conn = openFollowingRedirects(apkUrl)
            if (conn.responseCode != 200) error("Download failed (HTTP ${conn.responseCode})")
            conn.inputStream.use { input ->
                apkFile.outputStream().use { output -> input.copyTo(output, 128 * 1024) }
            }
            conn.disconnect()

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
