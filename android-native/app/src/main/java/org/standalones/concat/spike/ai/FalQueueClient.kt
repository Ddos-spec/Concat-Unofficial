package org.standalones.concat.spike.ai

import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

/** Text-prompt queue jobs only. Input-media upload is deliberately not enabled here. */
internal class FalQueueClient(private val gate: PaidGate) {
    suspend fun generate(key:String,model:String,prompt:String,maximum:Long,cap:Long,consent:Boolean):JSONObject = withContext(Dispatchers.IO) {
        require(model.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+){1,4}")) && prompt.length in 1..16000)
        val input=JSONObject().put("prompt",prompt)
        val id=gate.cacheKey("fal",model,input,key)
        coroutineContext.ensureActive()
        gate.get(id)?.let{return@withContext it}
        gate.reserve(maximum,cap,consent)
        val auth="Key $key";var cancelUrl:String?=null;var finished=false
        try {
            val job=CloudTransport.request("https://queue.fal.run/$model","queue.fal.run","POST",auth,input)
            cancelUrl=job.getString("cancel_url")
            val statusUrl=job.getString("status_url");val resultUrl=job.getString("response_url")
            val deadline=android.os.SystemClock.elapsedRealtime()+10*60*1000L
            var pause=500L
            while(android.os.SystemClock.elapsedRealtime()<deadline){
                coroutineContext.ensureActive()
                val status=CloudTransport.request(statusUrl,"queue.fal.run","GET",auth)
                when(status.getString("status")){
                    "COMPLETED"->{
                        finished=true
                        val result=CloudTransport.request(resultUrl,"queue.fal.run","GET",auth)
                        gate.put(id,result);return@withContext result
                    }
                    "IN_QUEUE","IN_PROGRESS"->{delay(pause+Random.nextLong(0,250));pause=(pause*2).coerceAtMost(5000)}
                    else->throw CloudFailure("Provider job did not complete")
                }
            }
            throw CloudFailure("Provider job timed out")
        } finally {
            val url=cancelUrl
            if(!finished && url!=null)withContext(NonCancellable){runCatching{CloudTransport.request(url,"queue.fal.run","PUT",auth)}}
        }
    }
}
