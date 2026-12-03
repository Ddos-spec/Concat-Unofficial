package org.standalones.concat.spike.ai

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import org.standalones.concat.spike.ProjectDraftStore
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceCapabilityAndByokTest {
    private val localModels = mapOf(
        AiTask.TRANSCRIBE to "whisper-tiny",
        AiTask.UPSCALE to "realesrgan-4x",
    )
    private val cloudModels = mapOf(
        AiTask.UPSCALE to "fal-ai/clarity-upscaler",
        AiTask.SCRIPT to "anthropic/claude-sonnet-4",
    )
    private val allKeys = setOf(Provider.FAL, Provider.OPENROUTER)

    @Test
    fun lowRamProfilerRoutesHeavyJobsToCloud() {
        val context = RuntimeEnvironment.getApplication()
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo().apply {
            totalMem = 3072L * 1048576L
            availMem = 400L * 1048576L
            lowMemory = true
        }
        Shadows.shadowOf(activityManager).setMemoryInfo(memInfo)

        val powerManager = context.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(powerManager).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_NONE)

        val profile = DeviceCapabilityProfiler.collect(context, acceleratorVerified = false)
        assertEquals(ComputeTier.CLOUD_OFFLOAD, profile.tier())
        assertEquals(
            Provider.FAL,
            AiInferenceRouter.resolve(AiTask.UPSCALE, RoutingMode.AUTO, profile, localModels, cloudModels, allKeys).provider,
        )
        assertEquals(
            Provider.OPENROUTER,
            AiInferenceRouter.resolve(AiTask.SCRIPT, RoutingMode.AUTO, profile, localModels, cloudModels, allKeys).provider,
        )
    }

    @Test
    fun thermalThrottledProfilerRoutesHeavyJobsToCloud() {
        val context = RuntimeEnvironment.getApplication()
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo().apply {
            totalMem = 16384L * 1048576L
            availMem = 9000L * 1048576L
            lowMemory = false
        }
        Shadows.shadowOf(activityManager).setMemoryInfo(memInfo)

        val powerManager = context.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(powerManager).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)

        val profile = DeviceCapabilityProfiler.collect(context, acceleratorVerified = true)
        assertEquals(ComputeTier.CLOUD_OFFLOAD, profile.tier())
        assertEquals(
            Provider.FAL,
            AiInferenceRouter.resolve(AiTask.UPSCALE, RoutingMode.AUTO, profile, localModels, cloudModels, allKeys).provider,
        )
    }

    @Test
    fun flagshipProfilerKeepsLocalInference() {
        val context = RuntimeEnvironment.getApplication()
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo().apply {
            totalMem = 16384L * 1048576L
            availMem = 9000L * 1048576L
            lowMemory = false
        }
        Shadows.shadowOf(activityManager).setMemoryInfo(memInfo)

        val powerManager = context.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(powerManager).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_NONE)
        ShadowStatFs.registerStats(context.cacheDir.absolutePath, 1_000_000, 500_000, 500_000)

        val profile = DeviceCapabilityProfiler.collect(context, acceleratorVerified = true)
        assertEquals(ComputeTier.LOCAL_HEAVY, profile.tier())
        assertEquals(
            Provider.LOCAL_ONNX,
            AiInferenceRouter.resolve(AiTask.UPSCALE, RoutingMode.AUTO, profile, localModels, cloudModels, allKeys).provider,
        )
        assertEquals(
            Provider.LOCAL_WHISPER,
            AiInferenceRouter.resolve(AiTask.TRANSCRIBE, RoutingMode.AUTO, profile, localModels, cloudModels, allKeys).provider,
        )
    }

    @Test
    fun byokKeyStoreNeverLeaksIntoProjectJson() {
        val context = RuntimeEnvironment.getApplication()
        val falSecret = "fal_test_secret_999"
        val openRouterSecret = "sk-or-v1-test-secret-999"
        // Simulate isolated BYOK vault entries in private preferences.
        context.getSharedPreferences("concat_ai_vault", Context.MODE_PRIVATE)
            .edit()
            .putString("concat.cloud.v1.FAL", falSecret)
            .putString("concat.cloud.v1.OPENROUTER", openRouterSecret)
            .commit()

        val tempDir = File(context.cacheDir, "byok_isolation_test").apply { mkdirs() }
        val project = EditProject(
            clips = listOf(
                ClipView(
                    id = "c1",
                    name = "intro.mp4",
                    lane = 0u,
                    start = 0.0,
                    duration = 3.0,
                ),
            ),
            texts = emptyList(),
            effects = emptyList(),
            video = VideoInfo(width = 1920u, height = 1080u, fps = 30.0),
        )
        ProjectDraftStore.save(tempDir, project)

        val draftFile = File(tempDir, "last_draft.json")
        assertTrue(draftFile.isFile)
        val jsonText = draftFile.readText()
        assertFalse(jsonText.contains(falSecret))
        assertFalse(jsonText.contains(openRouterSecret))
        assertFalse(jsonText.contains("concat_ai_vault"))
        assertFalse(jsonText.contains("concat.cloud.v1"))
    }
}
