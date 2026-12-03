package org.standalones.concat.spike.ai

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs

internal object DeviceCapabilityProfiler {
    fun collect(context: Context, acceleratorVerified: Boolean? = null): HardwareProfile {
        val memory = ActivityManager.MemoryInfo()
        requireNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(memory)
        val power = context.getSystemService(PowerManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= 29 && power != null) when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> Thermal.NORMAL
            PowerManager.THERMAL_STATUS_MODERATE -> Thermal.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> Thermal.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL, PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> Thermal.CRITICAL
            else -> Thermal.UNKNOWN
        } else Thermal.UNKNOWN
        val battery = context.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val network = runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered }.getOrNull()
        val disk = runCatching { StatFs(context.cacheDir.absolutePath).availableBytes / 1048576L }.getOrNull()
        return HardwareProfile(memory.totalMem / 1048576L, memory.availMem / 1048576L,
            Runtime.getRuntime().availableProcessors(), thermal, battery, network, disk,
            memory.lowMemory, context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION), acceleratorVerified)
    }
}
