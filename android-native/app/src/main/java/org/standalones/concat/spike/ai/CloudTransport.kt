package org.standalones.concat.spike.ai

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal class CloudFailure(message: String): IllegalStateException(message)
internal object CloudTransport {
    const val LIMIT = 8 * 1024 * 1024
    fun request(url: String, origin: String, method: String, auth: String, body: JSONObject? = null): JSONObject {
        require(auth.length in 1..8192 && auth.all { it.code in 32..126 }) { "Invalid authorization header" }
        val target = URL(url)
        require(target.protocol == "https" && target.host == origin && target.port in listOf(-1,443) && target.userInfo == null && target.ref == null) { "Invalid provider URL" }
        val conn = target.openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            conn.requestMethod = method
            conn.setRequestProperty("Authorization",auth)
            conn.setRequestProperty("Accept","application/json")
            if (body != null) {
                val data = body.toString().toByteArray(Charsets.UTF_8)
                require(data.size <= 256 * 1024) { "Request too large" }
                conn.doOutput = true
                conn.setRequestProperty("Content-Type","application/json")
                conn.setFixedLengthStreamingMode(data.size)
                conn.outputStream.use { it.write(data) }
            }
            val status=conn.responseCode
            if (status !in 200..299) throw CloudFailure("Provider HTTP $status")
            if (conn.contentLengthLong > LIMIT) throw CloudFailure("Provider response too large")
            val output=ByteArrayOutputStream()
            conn.inputStream.use { stream ->
                val chunk=ByteArray(8192)
                while (true) {
                    val n=stream.read(chunk); if (n<0) break
                    if (output.size()+n>LIMIT) throw CloudFailure("Provider response too large")
                    output.write(chunk,0,n)
                }
            }
            return JSONObject(output.toString("UTF-8"))
        } finally { conn.disconnect() }
    }
    fun sha(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun canonical(value: Any?): String = when(value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",","{","}") { JSONObject.quote(it)+":"+canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",","[","]") { canonical(value.get(it)) }
        null,JSONObject.NULL -> "null"
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        else -> throw IllegalArgumentException("Unsupported JSON value")
    }
}

/** Conservatively reserves the maximum price before any paid network call.
 * Reservations survive app restarts; an ambiguous failure never refunds them. */
internal class PaidGate(context: Context) {
    private val prefs=context.applicationContext.getSharedPreferences("concat_ai_spend",Context.MODE_PRIVATE)
    private val root=File(context.cacheDir,"ai_cache").apply { check(mkdirs() || isDirectory) }
    fun dailyUsed(): Long = synchronized(lock) {
        prefs.getLong("day_${LocalDate.now(ZoneOffset.UTC)}",0L)
    }
    fun reserve(maximum: Long, dailyCap: Long, consent: Boolean) = synchronized(lock) {
        require(consent && maximum>0 && dailyCap>0) { "Explicit paid request approval required" }
        val key="day_${LocalDate.now(ZoneOffset.UTC)}"
        val previous=prefs.getLong(key,0L)
        require(previous>=0 && previous<=dailyCap && maximum<=dailyCap-previous) { "Daily budget exceeded" }
        check(prefs.edit().putLong(key,previous+maximum).commit()) { "Could not persist spend reservation" }
    }
    fun cacheKey(provider: String, model: String, request: JSONObject, key: String): String =
        CloudTransport.sha(CloudTransport.canonical(JSONArray().put(provider).put(model).put(request)
            .put(CloudTransport.sha(key.toByteArray(Charsets.UTF_8)))).toByteArray(Charsets.UTF_8))
    fun get(id: String): JSONObject? = synchronized(lock) {
        require(id.matches(Regex("[a-f0-9]{64}")))
        val f=File(root,id)
        if (!f.isFile || f.length()>2L*CloudTransport.LIMIT+1024L) return@synchronized null
        val wrapped=runCatching { JSONObject(f.readText()) }.getOrNull() ?: return@synchronized null
        val body=wrapped.optString("body")
        if (CloudTransport.sha(body.toByteArray(Charsets.UTF_8))!=wrapped.optString("sha256")) {f.delete();return@synchronized null}
        f.setLastModified(System.currentTimeMillis())
        JSONObject(body)
    }
    fun put(id: String, body: JSONObject) = synchronized(lock) {
        require(id.matches(Regex("[a-f0-9]{64}")))
        val text=body.toString();val bytes=text.toByteArray(Charsets.UTF_8)
        require(bytes.size<=CloudTransport.LIMIT)
        val wrapped=JSONObject().put("body",text).put("sha256",CloudTransport.sha(bytes)).toString().toByteArray(Charsets.UTF_8)
        val files=root.listFiles()?.filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}")) }?.sortedBy { it.lastModified() }.orEmpty()
        var total=files.sumOf { it.length() }
        val cap=2L*1024*1024*1024
        for(f in files) { if(total+wrapped.size<=cap)break;val n=f.length();if(f.delete())total-=n }
        require(total+wrapped.size<=cap) { "AI cache capacity exceeded" }
        val atomic=AtomicFile(File(root,id));val stream=atomic.startWrite()
        try {stream.write(wrapped);atomic.finishWrite(stream)} catch(e:Exception){atomic.failWrite(stream);throw e}
    }
    fun clear()=synchronized(lock){root.listFiles()?.filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}(\\.bak|\\.new)?")) }?.forEach { it.delete() };Unit}
    private companion object { val lock=Any() }
}
