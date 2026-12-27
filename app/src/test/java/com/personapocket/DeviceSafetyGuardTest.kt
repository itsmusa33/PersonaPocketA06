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
