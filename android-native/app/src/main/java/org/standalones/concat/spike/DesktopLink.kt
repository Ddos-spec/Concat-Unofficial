package org.standalones.concat.spike

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * What a Concat desktop shows as a QR code: where it is on the network, the token it takes, and the
 * SHA-256 of the certificate it presents. The phone trusts that one certificate and no other, which
 * is what lets a machine that made its own certificate be reached safely without an account or a
 * relay.
 */
internal data class DesktopPairing(val host: String, val port: Int, val token: String, val fingerprint: String) {
    companion object {
        /** `concat://pair?h=..&p=..&t=..&f=..`, or null when [text] is anything else. */
        fun parse(text: String): DesktopPairing? {
            val uri = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "concat" || uri.host != "pair") return null
            val host = uri.getQueryParameter("h")?.takeIf { it.isNotBlank() } ?: return null
            val port = uri.getQueryParameter("p")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = uri.getQueryParameter("t")?.takeIf { it.length >= 20 } ?: return null
            val fingerprint = uri.getQueryParameter("f")?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } } ?: return null
            return DesktopPairing(host, port, token, fingerprint)
        }
    }
}

/** A project that reached the desktop: the folder it landed in there, and what was sent. */
internal data class PushResult(val path: String, val files: Int, val bytes: Long)

internal object DesktopLink {
    private const val CONNECT_MS = 5_000
    private const val READ_MS = 30_000

    /** Opens a TLS socket that accepts exactly the certificate whose SHA-256 is the pairing's. */
    private fun open(pairing: DesktopPairing): SSLSocket {
        val pinned = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("no client certificates")

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw CertificateException("the desktop sent no certificate")
                val seen = MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) }
                if (seen != pairing.fingerprint) throw CertificateException("this is not the desktop that was paired")
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(pinned), SecureRandom()) }
        val raw = Socket()
        raw.connect(InetSocketAddress(pairing.host, pairing.port), CONNECT_MS)
        raw.soTimeout = READ_MS
        raw.tcpNoDelay = true
        val socket = context.socketFactory.createSocket(raw, pairing.host, pairing.port, true) as SSLSocket
        socket.startHandshake()
        return socket
    }

    /** Asks the desktop's API for its version through the paired door; the desktop's name for itself. */
    fun ping(pairing: DesktopPairing): String = open(pairing).use { socket ->
        val out = socket.outputStream
        val reader = socket.inputStream.bufferedReader()
        out.write(
            (JSONObject().put("id", 1).put("method", "auth").put("params", JSONObject().put("token", pairing.token)).toString() + "\n").toByteArray(),
        )
        out.write((JSONObject().put("id", 2).put("method", "version").toString() + "\n").toByteArray())
        out.flush()
        var version: String? = null
        repeat(4) {
            val line = reader.readLine() ?: return@repeat
            val reply = runCatching { JSONObject(line) }.getOrNull() ?: return@repeat
            if (reply.optInt("id", -1) == 2) version = reply.optJSONObject("result")?.toString() ?: reply.toString()
            reply.optJSONObject("error")?.let { throw IllegalStateException(it.optString("message", "ditolak desktop")) }
            if (version != null) return@use version!!
        }
        throw IllegalStateException("desktop tidak menjawab")
    }

    /**
     * Sends every file under [dir] (a project folder: concat.json plus media/) to the desktop's inbox,
     * header first, then the files' bytes back to back.
     */
    fun push(pairing: DesktopPairing, dir: File, onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> }): PushResult {
        val files = dir.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(dir).invariantSeparatorsPath }.toList()
        require(files.isNotEmpty()) { "proyek kosong" }
        val total = files.sumOf { it.length() }
        val header = JSONObject()
            .put("method", "push")
            .put(
                "params",
                JSONObject()
                    .put("token", pairing.token)
                    .put("project", dir.name)
                    .put(
                        "files",
                        JSONArray().also { list ->
                            files.forEach { list.put(JSONObject().put("path", it.relativeTo(dir).invariantSeparatorsPath).put("size", it.length())) }
                        },
                    ),
            )
        return open(pairing).use { socket ->
            val out = socket.outputStream
            out.write((header.toString() + "\n").toByteArray())
            var sent = 0L
            val buffer = ByteArray(256 * 1024)
            files.forEach { file ->
                BufferedInputStream(file.inputStream()).use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        sent += n
                        onProgress(sent, total)
                    }
                }
            }
            out.flush()
            val line = socket.inputStream.bufferedReader().readLine() ?: throw IllegalStateException("desktop menutup sambungan sebelum menjawab")
            val reply = JSONObject(line)
            if (!reply.optBoolean("ok")) throw IllegalStateException(reply.optString("error", "ditolak desktop"))
            PushResult(reply.optString("path"), reply.optInt("files"), reply.optLong("bytes"))
        }
    }

    private fun readLineBounded(input: java.io.InputStream): JSONObject {
        val output=java.io.ByteArrayOutputStream()
        while(true){val byte=input.read();if(byte<0)throw java.io.EOFException("Desktop connection ended")
            if(byte==10)break
            require(output.size()<256*1024){"Desktop header too large"};output.write(byte)
        }
        return JSONObject(output.toString("UTF-8"))
    }
    private fun sendRequest(socket:SSLSocket,method:String,token:String,project:String?=null){
        val params=JSONObject().put("token",token);if(project!=null)params.put("project",project)
        socket.outputStream.apply{write((JSONObject().put("method",method).put("params",params).toString()+"\n").toByteArray(Charsets.UTF_8));flush()}
    }
    private fun validId(id:String)=id.matches(Regex("[A-Za-z0-9_-]{1,64}"))
    fun listShared(pairing:DesktopPairing):List<String> = open(pairing).use { socket ->
        sendRequest(socket,"list_shared",pairing.token)
        val response=readLineBounded(socket.inputStream)
        check(response.optBoolean("ok")){response.optString("error","Desktop rejected request")}
        val projects=response.getJSONArray("projects");require(projects.length()<=1000)
        (0 until projects.length()).map{projects.getString(it).also{id->require(validId(id))}}.distinct()
    }
    private fun safeRelative(path:String):Boolean = path.length in 1..400 && path.split('/').all{part->
        part.isNotEmpty() && part!="." && part!=".." && !part.endsWith('.') && !part.endsWith(' ') &&
            part.none{it.code<32 || it in "\\:<>\"|?*"} &&
            !part.substringBefore('.').uppercase(java.util.Locale.ROOT).matches(Regex("CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[0-9]|LPT[0-9]"))
    }
    /** Receive only an explicitly shared bundle. SHA-256 after each file and
     * final acknowledgement are required before the private directory is committed. */
    fun pullShared(pairing:DesktopPairing,id:String,root:File,onProgress:(Long,Long)->Unit={_,_->}):File {
        require(validId(id));check(root.mkdirs() || root.isDirectory)
        val staging=java.nio.file.Files.createTempDirectory(root.toPath(),".incoming-").toFile()
        var committed=false
        try {
            open(pairing).use{socket->
                sendRequest(socket,"pull_shared",pairing.token,id)
                val input=BufferedInputStream(socket.inputStream)
                val header=readLineBounded(input);check(header.optBoolean("ok")){header.optString("error","Desktop rejected request")}
                require(header.getString("hash")=="sha256-after-file")
                val files=header.getJSONArray("files");require(files.length() in 1..5000)
                val seen=HashSet<String>();var total=0L
                val plan=(0 until files.length()).map{i->
                    val entry=files.getJSONObject(i);val path=entry.getString("path");val size=entry.getLong("size")
                    require(safeRelative(path) && (path=="concat.json" || path.startsWith("media/") || path.startsWith("fonts/")))
                    require(seen.add(path.lowercase(java.util.Locale.ROOT)) && size>=0 && size<=16L*1024*1024*1024-total)
                    total+=size;path to size
                }
                require(plan.any{it.first=="concat.json"});require(staging.usableSpace>total+16L*1024*1024){"Not enough storage"}
                val buffer=ByteArray(256*1024);var received=0L
                for((path,size) in plan){
                    val dest=File(staging,path).canonicalFile;require(dest.toPath().startsWith(staging.canonicalFile.toPath()))
                    check(dest.parentFile?.mkdirs()==true || dest.parentFile?.isDirectory==true)
                    val hash=MessageDigest.getInstance("SHA-256");var left=size
                    dest.outputStream().use{out->while(left>0){
                        val n=input.read(buffer,0,minOf(buffer.size.toLong(),left).toInt());if(n<0)throw java.io.EOFException("File truncated")
                        out.write(buffer,0,n);hash.update(buffer,0,n);left-=n;received+=n;onProgress(received,total)
                    };out.fd.sync()}
                    val expected=ByteArray(32);java.io.DataInputStream(input).readFully(expected)
                    require(MessageDigest.isEqual(hash.digest(),expected)){"File checksum mismatch"}
                }
                val complete=readLineBounded(input);check(complete.optBoolean("ok") && complete.optBoolean("complete"))
                val document=File(staging,"concat.json");require(document.length() in 1..16L*1024*1024)
                val parsed=JSONObject(document.readText());require(parsed.optJSONArray("timelines")!=null || parsed.optJSONArray("tracks")!=null)
            }
            val target=File(root,"$id-${java.util.UUID.randomUUID()}")
            java.nio.file.Files.move(staging.toPath(),target.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            committed=true;return target
        }finally{if(!committed)staging.deleteRecursively()}
    }

}
