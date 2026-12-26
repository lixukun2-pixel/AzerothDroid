package com.lscardinali.azerothdroid.setup

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress

class ClientDataInstallerTest {

    @Test
    fun openDownloadConnectionFollowsRedirectsAndPreservesRange() {
        val payload = "0123456789abcdef".toByteArray()
        var receivedRange: String? = null
        var receivedUa: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/start") { exchange ->
            exchange.responseHeaders.add("Location", "/final")
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_MOVED_TEMP, -1)
            exchange.close()
        }
        server.createContext("/final") { exchange ->
            receivedRange = exchange.requestHeaders.getFirst("Range")
            receivedUa = exchange.requestHeaders.getFirst("User-Agent")
            val slice = payload.copyOfRange(6, payload.size)
            exchange.responseHeaders.add("Content-Type", "application/zip")
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_PARTIAL, slice.size.toLong())
            exchange.responseBody.use { it.write(slice) }
        }
        server.start()
        try {
            val port = server.address.port
            val conn = ClientDataInstaller.openDownloadConnection("http://127.0.0.1:$port/start", resumeFrom = 6L)
            try {
                assertEquals(HttpURLConnection.HTTP_PARTIAL, conn.responseCode)
                assertEquals("bytes=6-", receivedRange)
                assertEquals("AzerothDroid", receivedUa)
                assertEquals("6789abcdef", conn.inputStream.readBytes().decodeToString())
            } finally {
                conn.disconnect()
            }
        } finally {
            server.stop(0)
        }
    }
}
