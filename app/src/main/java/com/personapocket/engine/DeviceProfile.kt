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
        val mi = ActivityManager.MemoryInfo()
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getMemoryInfo(mi)
        }
        val totalMem = if (mi.totalMem > 0) mi.totalMem else 4L * GB
        val availMem = if (mi.availMem > 0) mi.availMem else 1500L * MB

        val rssMb = runCatching {
            val memInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memInfo)
            memInfo.totalPss / 1024L
        }.getOrDefault(80L)

        var tempC = 32.0f
        var pct = 60
        var charging = false
        runCatching {
            val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            tempC = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 320) ?: 320) / 10.0f
            val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 60) ?: 60
            val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            pct = (level * 100) / scale
            val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        }

        val freeStorageMb = runCatching {
            val storageDir = context.getExternalFilesDir("models") ?: context.filesDir
            StatFs(storageDir.absolutePath).availableBytes / MB
        }.getOrDefault(8192L)

        val is6Gb = totalMem > (4.5 * GB).toLong()
        val thermalStatus = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) pm.currentThermalStatus else PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)

        val hardStop = tempC >= 42.0f || thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val throttled = hardStop || tempC >= 38.0f || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        val tLabel = when {
            hardStop -> "Cool Down (${"%.1f".format(tempC)}°C)"
            throttled -> "Warm 2T (${"%.1f".format(tempC)}°C)"
            else -> "${"%.1f".format(tempC)}°C"
        }

        return DeviceRamProfile(
            totalRamMb = totalMem / MB,
            availRamMb = availMem / MB,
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

    fun hasSafeStorageHeadroom(context: Context, fileSizeBytes: Long): Boolean = runCatching {
        val dir = context.getExternalFilesDir("models") ?: context.filesDir
        StatFs(dir.absolutePath).availableBytes - fileSizeBytes >= 2L * GB
    }.getOrDefault(true)
}
