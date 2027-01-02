// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The phone's side of the desktop link over a real TLS socket on this machine. The certificate is
 * made for each run, and the other end speaks the desktop's lines and bytes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DesktopLinkTest {
    @get:Rule val folder = TemporaryFolder()

    private val token = "0123456789abcdefghijklmn"

    private fun line(input: InputStream): JSONObject {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0 || next == '\n'.code) break
            bytes.write(next)
        }
        return JSONObject(bytes.toString("UTF-8"))
    }

    private fun OutputStream.say(reply: JSONObject) {
        write((reply.toString() + "\n").toByteArray())
        flush()
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Runs [call] against a desktop that answers one connection with [desktop]. */
    private fun <T> paired(desktop: (InputStream, OutputStream) -> Unit, call: (DesktopPairing) -> T): T {
        val store = File(folder.newFolder(), "desktop.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").absolutePath
        val made = ProcessBuilder(
            keytool, "-genkeypair", "-keystore", store.absolutePath, "-storetype", "PKCS12",
            "-storepass", "throwaway", "-keypass", "throwaway", "-alias", "desk",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=desk",
        ).redirectErrorStream(true).start()
        val said = made.inputStream.bufferedReader().readText()
        check(made.waitFor(60, TimeUnit.SECONDS) && made.exitValue() == 0) { said }
        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "throwaway".toCharArray()) } }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keys, "throwaway".toCharArray()) }
        // The JDK's own TLS for the far end; the phone's side uses whatever it uses.
        val context = SSLContext.getInstance("TLS", "SunJSSE").apply { init(managers.keyManagers, null, null) }
        val server = context.serverSocketFactory.createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val serving = thread(isDaemon = true) {
            runCatching { server.accept().use { desktop(it.getInputStream(), it.getOutputStream()) } }
        }
        val fingerprint = sha256(keys.getCertificate("desk").encoded).joinToString("") { "%02x".format(it) }
        val pairing = requireNotNull(
            DesktopPairing.parse("concat://pair?h=127.0.0.1&p=${server.localPort}&t=$token&f=$fingerprint"),
        )
        try {
            return call(pairing)
        } finally {
            server.close()
            serving.join(5_000)
        }
    }

    @Test fun aPairingCodeIsReadAndAnythingElseRefused() {
        val good = "concat://pair?h=10.0.0.2&p=4100&t=$token&f=" + "a".repeat(64)
        assertEquals(DesktopPairing("10.0.0.2", 4100, token, "a".repeat(64)), DesktopPairing.parse(good))
        assertNull(DesktopPairing.parse(good.replace("concat://", "https://")))
        assertNull(DesktopPairing.parse(good.replace("p=4100", "p=70000")))
        assertNull(DesktopPairing.parse(good.replace(token, "short")))
        assertNull(DesktopPairing.parse(good.dropLast(1)))
    }

    @Test fun onlyThePairedCertificateIsTrusted() {
        var auth: JSONObject? = null
        val version = paired({ input, output ->
            auth = line(input)
            line(input)
            output.say(JSONObject().put("id", 1).put("result", JSONObject()))
            output.say(JSONObject().put("id", 2).put("result", JSONObject().put("version", "1.2.3")))
        }) { DesktopLink.ping(it) }
        assertTrue(version.contains("1.2.3"))
        assertEquals(token, auth?.getJSONObject("params")?.getString("token"))
        val refused = paired({ input, _ -> line(input) }) { pairing ->
            runCatching { DesktopLink.ping(pairing.copy(fingerprint = "0".repeat(64))) }.isFailure
        }
        assertTrue(refused)
    }

    @Test fun aProjectIsPushedByteForByte() {
        val project = folder.newFolder("Liburan")
        File(project, "concat.json").writeText("""{"tracks":[]}""")
        val clip = ByteArray(700_000) { (it * 31).toByte() }
        File(project, "media").mkdirs()
        File(project, "media/a.mp4").writeBytes(clip)
        val received = HashMap<String, ByteArray>()
        var name = ""
        val result = paired({ input, output ->
            val header = line(input).getJSONObject("params")
            name = header.getString("project")
            val files = header.getJSONArray("files")
            val data = DataInputStream(input)
            var total = 0L
            for (i in 0 until files.length()) {
                val entry = files.getJSONObject(i)
                val bytes = ByteArray(entry.getInt("size")).also { data.readFully(it) }
                received[entry.getString("path")] = bytes
                total += bytes.size
            }
            output.say(JSONObject().put("ok", true).put("path", "inbox/$name").put("files", files.length()).put("bytes", total))
        }) { DesktopLink.push(it, project) }
        assertEquals("Liburan", name)
        assertEquals(2, result.files)
        assertEquals(clip.size + 13L, result.bytes)
        assertArrayEquals(clip, received["media/a.mp4"])
    }

    /** The desktop's answer to a pull: a header, each file followed by its hash, then the word that it is done. */
    private fun sharing(files: List<Pair<String, ByteArray>>, damaged: Boolean): (InputStream, OutputStream) -> Unit =
        { input, output ->
            line(input)
            val listed = JSONArray()
            files.forEach { (path, bytes) -> listed.put(JSONObject().put("path", path).put("size", bytes.size)) }
            output.say(JSONObject().put("ok", true).put("hash", "sha256-after-file").put("files", listed))
            files.forEach { (_, bytes) ->
                output.write(bytes)
                output.write(if (damaged) ByteArray(32) else sha256(bytes))
            }
            output.say(JSONObject().put("ok", true).put("complete", true))
        }

    @Test fun aSharedProjectArrivesWholeOrNotAtAll() {
        val files = listOf(
            "concat.json" to """{"tracks":[]}""".toByteArray(),
            "media/a.mp4" to ByteArray(300_000) { it.toByte() },
        )
        val root = folder.newFolder("inbox")
        val got = paired(sharing(files, damaged = false)) { DesktopLink.pullShared(it, "liburan", root) }
        assertArrayEquals(files[1].second, File(got, "media/a.mp4").readBytes())
        val bad = folder.newFolder("inbox-bad")
        val failed = paired(sharing(files, damaged = true)) { pairing ->
            runCatching { DesktopLink.pullShared(pairing, "liburan", bad) }.isFailure
        }
        assertTrue(failed)
        assertEquals(emptyList<String>(), bad.list()!!.toList())
    }

    @Test fun theListOfSharedProjectsIsRead() {
        val projects = paired({ input, output ->
            line(input)
            output.say(JSONObject().put("ok", true).put("projects", JSONArray().put("liburan").put("masak")))
        }) { DesktopLink.listShared(it) }
        assertEquals(listOf("liburan", "masak"), projects)
    }
}
