package org.standalones.concat.spike.ai

internal enum class Thermal { UNKNOWN, NORMAL, MODERATE, SEVERE, CRITICAL }
internal enum class ComputeTier { LOCAL_HEAVY, LOCAL_LIGHT, CLOUD_OFFLOAD }
internal data class HardwareProfile(
    val totalRamMb: Long, val freeRamMb: Long, val cpuCount: Int,
    val thermal: Thermal, val batteryPercent: Int?, val metered: Boolean?,
    val diskFreeMb: Long?, val lowMemory: Boolean, val vulkanAdvertised: Boolean,
    // A platform feature flag is not evidence that an inference backend works.
    val acceleratorVerified: Boolean?, val localOom: Boolean = false,
) {
    fun tier(): ComputeTier = when {
        lowMemory || localOom || freeRamMb < 512 || (diskFreeMb != null && diskFreeMb < 512) ||
            thermal == Thermal.SEVERE || thermal == Thermal.CRITICAL -> ComputeTier.CLOUD_OFFLOAD
        totalRamMb >= 6144 && thermal != Thermal.MODERATE -> ComputeTier.LOCAL_HEAVY
        else -> ComputeTier.LOCAL_LIGHT
    }
}

