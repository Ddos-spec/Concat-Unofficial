package org.standalones.concat.spike.ai

internal enum class AiTask { TRANSCRIBE, TTS, VOICE_CLONE, CUTOUT_PERSON, CUTOUT_OBJECT, SAM_BRUSH,
    UPSCALE, OPTICAL_FLOW, STEM_SEPARATION, SCRIPT, TRANSLATE, IMAGE, VIDEO }
internal enum class RoutingMode { AUTO, FORCE_LOCAL, FORCE_CLOUD }
internal enum class Provider { LOCAL_ONNX, LOCAL_WHISPER, FAL, OPENROUTER }
internal data class Route(val provider: Provider, val model: String)
internal class RouteRejected(message: String): IllegalStateException(message)

/** Local and cloud model names must come from actual installed/configured models. */
internal object AiInferenceRouter {
    fun resolve(task: AiTask, mode: RoutingMode, profile: HardwareProfile,
                local: Map<AiTask,String>, cloud: Map<AiTask,String>, keys: Set<Provider>): Route {
        val text = task == AiTask.SCRIPT || task == AiTask.TRANSLATE
        val generative = text || task == AiTask.IMAGE || task == AiTask.VIDEO
        val heavy = task in setOf(AiTask.VOICE_CLONE,AiTask.UPSCALE,AiTask.OPTICAL_FLOW,
            AiTask.STEM_SEPARATION,AiTask.SAM_BRUSH,AiTask.CUTOUT_OBJECT)
        val light = task == AiTask.TRANSCRIBE || task == AiTask.CUTOUT_PERSON
        val remote = if (text) Provider.OPENROUTER else Provider.FAL
        val tier = profile.tier()
        fun localRoute(): Route {
            if (generative) throw RouteRejected("No local implementation for this task")
            val model = local[task]?.takeIf { it.isNotBlank() } ?: throw RouteRejected("Local model not installed")
            return Route(if (task == AiTask.TRANSCRIBE) Provider.LOCAL_WHISPER else Provider.LOCAL_ONNX,model)
        }
        fun remoteRoute(): Route {
            if (remote !in keys) throw RouteRejected("Configure the provider key first")
            val model = cloud[task]?.takeIf { it.isNotBlank() } ?: throw RouteRejected("Configure the provider model first")
            return Route(remote,model)
        }
        if (mode == RoutingMode.FORCE_LOCAL) return localRoute()
        if (mode == RoutingMode.FORCE_CLOUD) return remoteRoute()
        if (heavy && tier == ComputeTier.LOCAL_HEAVY && profile.freeRamMb >= 1500 && profile.acceleratorVerified == null)
            throw RouteRejected("Accelerator capability has not been verified")
        val offload = generative || (!light && tier == ComputeTier.CLOUD_OFFLOAD) ||
            (heavy && (tier != ComputeTier.LOCAL_HEAVY || profile.freeRamMb < 1500 || profile.acceleratorVerified != true))
        if (!offload) return localRoute()
        if (remote !in keys && !generative && tier != ComputeTier.CLOUD_OFFLOAD &&
            profile.freeRamMb >= 1500 && profile.acceleratorVerified == true && !local[task].isNullOrBlank()) return localRoute()
        return remoteRoute()
    }
}
