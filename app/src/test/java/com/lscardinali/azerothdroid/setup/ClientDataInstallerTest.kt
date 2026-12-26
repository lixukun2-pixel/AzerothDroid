package com.lscardinali.azerothdroid.setup

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ClientDataInstallerTest {

    private fun buildZip(entries: Map<String, ByteArray?>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (bytes != null) zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun validateDownloadUrlAcceptsValidAndRejectsInvalid() {
        assertNull(ClientDataInstaller.validateDownloadUrl(""))
        assertNull(ClientDataInstaller.validateDownloadUrl("   "))
        assertNull(ClientDataInstaller.validateDownloadUrl("https://github.com/wowgaming/client-data/releases/download/v20.0/data.zip"))
        assertNull(ClientDataInstaller.validateDownloadUrl("http://192.168.1.50:8080/client-data.zip?token=abc"))
        assertNotNull(ClientDataInstaller.validateDownloadUrl("ftp://example.com/data.zip"))
        assertNotNull(ClientDataInstaller.validateDownloadUrl("file:///sdcard/client-data.zip"))
        assertNotNull(ClientDataInstaller.validateDownloadUrl("https:///missing-host.zip"))
        assertNotNull(ClientDataInstaller.validateDownloadUrl("not a url"))
    }

    @Test
    fun extractStreamSupportsFlatArchiveAndRootDotEntry() {
        val staging = Files.createTempDirectory("client-data-flat").toFile()
        try {
            val zip = buildZip(
                mapOf(
                    "./" to null,
                    "dbc/Spell.dbc" to "spell".toByteArray(),
                    "maps/0004331.map" to "map".toByteArray(),
                    "vmaps/000.vmtree" to "vmap".toByteArray(),
                    "mmaps/000.mmap" to "mmap".toByteArray(),
                ),
            )
            val count = ClientDataInstaller.extractStream(ByteArrayInputStream(zip), staging)
            assertEquals(4, count)
            val root = ClientDataInstaller.resolveDataRoot(staging)
            assertEquals(staging.canonicalFile, root.canonicalFile)
            assertEquals("spell", File(root, "dbc/Spell.dbc").readText())
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun extractStreamUnwrapsSingleNestedFolderAndIgnoresMacOsJunk() {
        val staging = Files.createTempDirectory("client-data-nested").toFile()
        try {
            val zip = buildZip(
                mapOf(
                    "__MACOSX/._client-data" to "junk".toByteArray(),
                    "client-data/dbc/Map.dbc" to "dbc".toByteArray(),
                    "client-data/maps/000.map" to "map".toByteArray(),
                    "client-data/vmaps/000.vmtree" to "vmap".toByteArray(),
                    "client-data/mmaps/000.mmap" to "mmap".toByteArray(),
                ),
            )
            ClientDataInstaller.extractStream(ByteArrayInputStream(zip), staging)
            val root = ClientDataInstaller.resolveDataRoot(staging)
            assertEquals(File(staging, "client-data").canonicalFile, root.canonicalFile)
            assertEquals("dbc", File(root, "dbc/Map.dbc").readText())
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun extractStreamNormalizesWindowsSeparators() {
        val staging = Files.createTempDirectory("client-data-win").toFile()
        try {
            val zip = buildZip(
                mapOf(
                    "dbc\\AreaTable.dbc" to "area".toByteArray(),
                    "maps\\001.map" to "m".toByteArray(),
                    "vmaps\\001.vmtree" to "v".toByteArray(),
                    "mmaps\\001.mmap" to "mm".toByteArray(),
                ),
            )
            ClientDataInstaller.extractStream(ByteArrayInputStream(zip), staging)
            val root = ClientDataInstaller.resolveDataRoot(staging)
            assertEquals("area", File(root, "dbc/AreaTable.dbc").readText())
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun extractStreamRejectsNonZipAndMissingDirsAndZipSlip() {
        val staging = Files.createTempDirectory("client-data-bad").toFile()
        try {
            // Non-zip content
            val nonZipErr = runCatching {
                ClientDataInstaller.extractStream(ByteArrayInputStream("<html>login</html>".toByteArray()), staging)
            }.exceptionOrNull()
            assertTrue(nonZipErr is IOException)

            // Missing required dirs
            val incomplete = buildZip(mapOf("dbc/a.dbc" to "x".toByteArray()))
            ClientDataInstaller.extractStream(ByteArrayInputStream(incomplete), staging)
            val missingErr = runCatching { ClientDataInstaller.resolveDataRoot(staging) }.exceptionOrNull()
            assertTrue(missingErr?.message?.contains("maps") == true)

            // Zip-slip path traversal
            val evil = buildZip(mapOf("../escape.txt" to "bad".toByteArray()))
            val slipErr = runCatching {
                ClientDataInstaller.extractStream(ByteArrayInputStream(evil), staging)
            }.exceptionOrNull()
            assertTrue(slipErr?.message?.contains("unsafe path") == true)
        } finally {
            staging.deleteRecursively()
        }
    }

    @Test
    fun openDownloadConnectionFollows307RedirectAndPreservesRange() {
        val payload = "0123456789abcdef".toByteArray()
        var receivedRange: String? = null
        var receivedUa: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/start") { exchange ->
            exchange.responseHeaders.add("Location", "/final")
            exchange.sendResponseHeaders(307, -1)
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
