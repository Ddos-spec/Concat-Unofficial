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
}
