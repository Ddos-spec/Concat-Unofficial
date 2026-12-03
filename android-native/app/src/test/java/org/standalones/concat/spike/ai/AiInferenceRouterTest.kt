package org.standalones.concat.spike.ai
import org.junit.Assert.*
import org.junit.Test
class AiInferenceRouterTest {
    private fun profile(free:Long,total:Long,thermal:Thermal=Thermal.NORMAL,accelerator:Boolean?=true)=HardwareProfile(total,free,4,thermal,80,false,10000,false,true,accelerator)
    @Test fun routingUsesActualCapabilityAndExplicitKeys(){
        val local=mapOf(AiTask.TRANSCRIBE to "installed",AiTask.UPSCALE to "installed")
        val remote=mapOf(AiTask.UPSCALE to "owner/model")
        val keys=setOf(Provider.FAL)
        assertEquals(Provider.LOCAL_WHISPER,AiInferenceRouter.resolve(AiTask.TRANSCRIBE,RoutingMode.AUTO,profile(900,3000),local,remote,keys).provider)
        assertEquals(Provider.FAL,AiInferenceRouter.resolve(AiTask.UPSCALE,RoutingMode.AUTO,profile(900,3000),local,remote,keys).provider)
        assertEquals(Provider.LOCAL_ONNX,AiInferenceRouter.resolve(AiTask.UPSCALE,RoutingMode.AUTO,profile(9000,16000),local,remote,keys).provider)
        assertEquals(Provider.FAL,AiInferenceRouter.resolve(AiTask.UPSCALE,RoutingMode.AUTO,profile(9000,16000,Thermal.SEVERE),local,remote,keys).provider)
        assertTrue(runCatching{AiInferenceRouter.resolve(AiTask.UPSCALE,RoutingMode.FORCE_CLOUD,profile(9000,16000),local,remote,emptySet())}.isFailure)
        assertTrue(runCatching{AiInferenceRouter.resolve(AiTask.UPSCALE,RoutingMode.AUTO,profile(9000,16000,accelerator=null),local,remote,keys)}.isFailure)
    }
}
