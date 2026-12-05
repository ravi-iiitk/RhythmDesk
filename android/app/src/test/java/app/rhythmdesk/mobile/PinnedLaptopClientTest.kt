package app.rhythmdesk.mobile

import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class PinnedLaptopClientTest {
    @Test fun requiresThePairedCertificate() {
        val dir = Files.createTempDirectory("rhythm-tls-test").toFile()
        val file = dir.resolve("test.p12")
        val password = "test-password".toCharArray()
        val process = ProcessBuilder("keytool", "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "1", "-dname", "CN=localhost", "-storetype", "PKCS12", "-keystore", file.path, "-storepass", String(password), "-keypass", String(password), "-noprompt").redirectErrorStream(true).start()
        process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(0, process.waitFor())
        val store = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, password) } }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        val ssl = SSLContext.getInstance("TLS").apply { init(factory.keyManagers, null, null) }
        val server = ssl.serverSocketFactory.createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val statusHeaders = AtomicReference<Map<String, String>>()
        val serverThread = Thread {
            repeat(3) {
                runCatching {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val request = input.readLine() ?: ""
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            val separator = line.indexOf(':')
                            if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
                        }
                        if (request.contains("/v1/status")) statusHeaders.set(headers)
                        val body = if (request.contains("/v1/challenge")) "{\"instance\":\"${"cd".repeat(16)}\"}" else "{}"
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val pin = MessageDigest.getInstance("SHA-256").digest(store.getCertificate("test").encoded)
            val client = PinnedLaptopClient("127.0.0.1", server.localPort, "phone", ByteArray(32) { 7 }, pin)
            assertEquals("{}", client.request("GET", "/v1/status"))
            val headers = statusHeaders.get()
            assertEquals("phone", headers["x-rhythm-device"])
            assertEquals(RemoteRequestSigner.sign(ByteArray(32) { 7 }, "GET", "/v1/status", headers.getValue("x-rhythm-time").toLong(), headers.getValue("x-rhythm-instance"), headers.getValue("x-rhythm-nonce"), ""), headers["x-rhythm-signature"])
            val wrongPin = PinnedLaptopClient("127.0.0.1", server.localPort, "phone", ByteArray(32) { 7 }, ByteArray(32))
            assertThrows(java.io.IOException::class.java) { wrongPin.request("GET", "/v1/status") }
        } finally { server.close(); serverThread.join(2000); dir.deleteRecursively() }
    }
}
