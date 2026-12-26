package com.lscardinali.azerothdroid.setup

import android.content.ContentResolver
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Log
import com.lscardinali.azerothdroid.realm.DataPack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Setup phase for the client data, the same way AzerothCore's Docker setup does it:
 * download the pinned wowgaming/client-data release zip (from the official URL or a
 * user-supplied direct mirror) OR stream-extract a local client-data (.zip) picked by the user,
 * then move it into place. Interrupted remote downloads resume where they stopped (HTTP Range).
 */
class ClientDataInstaller(private val dataPack: DataPack) {

    sealed interface Progress {
        data object Idle : Progress
        data class Downloading(val bytes: Long, val total: Long) : Progress
        data class Extracting(
            val files: Int,
            val total: Int,
            val bytes: Long = 0L,
            val totalBytes: Long = 0L,
        ) : Progress
        data object Done : Progress
        data class Failed(val message: String) : Progress
    }

    private val target = dataPack.clientData
    private val work = File(target.parentFile, "client-data-setup")
    private val archive = File(work, "client-data.zip")
    private val partial = File(work, "client-data.zip.part")
    private val partialUrl = File(work, "client-data.zip.url")
    private val staging = File(work, "extracted")

    @Volatile private var cancelled = false
    @Volatile private var activeConnection: HttpURLConnection? = null

    fun cancel() {
        cancelled = true
        runCatching { activeConnection?.disconnect() }
    }

    /** Blocking. Downloads from [url] (or default effective URL) and extracts. Never throws. */
    fun run(url: String? = null) {
        val downloadUrl = url?.trim()?.takeIf { it.isNotEmpty() } ?: dataPack.effectiveClientDataUrl()
        try {
            if (dataPack.clientDataInstalled) {
                _progress.value = Progress.Done
                return
            }
            validateDownloadUrl(downloadUrl)?.let { throw IllegalArgumentException(it) }
            work.mkdirs()
            val previousUrl = partialUrl.takeIf { it.isFile }?.readText()?.trim()
            if (previousUrl != downloadUrl) {
                partial.delete()
                archive.delete()
                partialUrl.writeText(downloadUrl)
            }
            if (!archive.isFile) download(downloadUrl)
            checkNotCancelled()
            extractArchive()
            _progress.value = Progress.Done
        } catch (_: CancelledException) {
            staging.deleteRecursively()
            _progress.value = Progress.Idle
        } catch (e: Exception) {
            if (cancelled) {
                staging.deleteRecursively()
                _progress.value = Progress.Idle
            } else {
                Log.e(TAG, "Client data setup failed", e)
                _progress.value = Progress.Failed(e.message ?: e.toString())
            }
        } finally {
            activeConnection = null
        }
    }

    /** Blocking. Streams and extracts a local client-data (.zip) chosen via Android's document picker. */
    fun runLocal(contentResolver: ContentResolver, uri: Uri) {
        try {
            if (dataPack.clientDataInstalled) {
                _progress.value = Progress.Done
                return
            }
            work.mkdirs()
            staging.deleteRecursively()
            staging.mkdirs()

            val totalBytes = querySize(contentResolver, uri)
            ensureFreeSpace(if (totalBytes > 0) totalBytes * EXTRACTED_RATIO else FALLBACK_EXTRACTED_BYTES)
            _progress.value = Progress.Extracting(files = 0, total = 0, bytes = 0L, totalBytes = totalBytes)

            val input = contentResolver.openInputStream(uri)
                ?: throw IOException("无法读取所选文件，请重新选择")
            input.use { raw ->
                extractStream(
                    input = raw,
                    staging = staging,
                    isCancelled = { cancelled },
                    onProgress = { files, bytes ->
                        _progress.value = Progress.Extracting(
                            files = files,
                            total = 0,
                            bytes = bytes,
                            totalBytes = totalBytes,
                        )
                    },
                )
            }
            checkNotCancelled()
            finalizeExtracted()
            _progress.value = Progress.Done
        } catch (_: CancelledException) {
            staging.deleteRecursively()
            _progress.value = Progress.Idle
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (cancelled) {
                _progress.value = Progress.Idle
            } else {
                Log.e(TAG, "Local client data import failed", e)
                _progress.value = Progress.Failed(e.message ?: e.toString())
            }
        }
    }

    private fun download(url: String) {
        var resumeFrom = if (partial.isFile) partial.length() else 0L
        var connection = openDownloadConnection(url, resumeFrom) { activeConnection = it }
        try {
            if (connection.responseCode == HTTP_RANGE_NOT_SATISFIABLE && resumeFrom > 0L) {
                connection.disconnect()
                partial.delete()
                resumeFrom = 0L
                connection = openDownloadConnection(url, 0L) { activeConnection = it }
            }
            val code = connection.responseCode
            val resumed = code == HttpURLConnection.HTTP_PARTIAL && resumeFrom > 0L
            if (code != HttpURLConnection.HTTP_OK && !resumed) {
                throw IOException("下载失败：HTTP $code")
            }
            if (connection.contentType?.lowercase()?.startsWith("text/html") == true) {
                throw IOException("下载地址返回了网页而非压缩包（可能需要登录或链接已失效）")
            }

            val offset = if (resumed) resumeFrom else 0L
            val contentLength = connection.contentLengthLong
            val total = if (contentLength > 0) offset + contentLength else -1L
            val requiredBytes = if (total > 0) {
                (total - offset) + total * EXTRACTED_RATIO
            } else {
                FALLBACK_DOWNLOAD_AND_EXTRACT_BYTES
            }
            ensureFreeSpace(requiredBytes)
            _progress.value = Progress.Downloading(offset, total)

            RandomAccessFile(partial, "rw").use { file ->
                file.setLength(offset)
                file.seek(offset)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    var done = offset
                    var lastReport = offset
                    while (true) {
                        checkNotCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        file.write(buffer, 0, read)
                        done += read
                        if (done - lastReport >= REPORT_EVERY) {
                            _progress.value = Progress.Downloading(done, total)
                            lastReport = done
                        }
                    }
                    if (contentLength > 0 && done != total) throw IOException("下载未完成")
                }
            }
            checkNotCancelled()
            check(partial.renameTo(archive)) { "无法完成下载" }
        } finally {
            runCatching { connection.disconnect() }
            activeConnection = null
        }
    }

    private fun extractArchive() {
        staging.deleteRecursively()
        staging.mkdirs()
        ZipFile(archive).use { zip ->
            val entries = zip.entries().toList()
            if (entries.isEmpty()) throw IOException("下载的压缩包为空或已损坏")
            ensureFreeSpace(entries.sumOf { it.size.coerceAtLeast(0) })
            val buffer = ByteArray(IO_BUFFER_SIZE)
            entries.forEachIndexed { index, entry ->
                checkNotCancelled()
                val file = safeTargetFile(staging, entry.name, entry.isDirectory) ?: return@forEachIndexed
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        file.outputStream().use { output ->
                            copyWithCancel(input, output, buffer) { cancelled }
                        }
                    }
                }
                if (index % 200 == 0) _progress.value = Progress.Extracting(index, entries.size)
            }
        }
        finalizeExtracted()
    }

    private fun finalizeExtracted() {
        val dataRoot = resolveDataRoot(staging)
        File(dataRoot, DataPack.VERSION_FILE).writeText(dataPack.clientDataVersion)
        target.deleteRecursively()
        check(dataRoot.renameTo(target)) { "无法移动客户端数据" }
        archive.delete()
        partial.delete()
        partialUrl.delete()
        work.deleteRecursively()
    }

    private fun querySize(contentResolver: ContentResolver, uri: Uri): Long {
        runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0) return afd.length
            }
        }
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        if (size > 0) return size
                    }
                }
            }
        }
        return -1L
    }

    private fun ensureFreeSpace(bytes: Long) {
        val free = StatFs(work.path).availableBytes
        check(free > bytes + MARGIN) {
            "存储空间不足：需要 ${(bytes + MARGIN) / MB} MB，当前剩余 ${free / MB} MB"
        }
    }

    private fun checkNotCancelled() {
        if (cancelled) throw CancelledException()
    }

    private class CancelledException : Exception()

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
    }

    companion object {
        private const val TAG = "ClientDataInstaller"
        private const val MB = 1024L * 1024
        private const val MARGIN = 256 * MB
        private const val REPORT_EVERY = 4 * MB
        private const val IO_BUFFER_SIZE = 1 shl 16
        private const val MAX_REDIRECTS = 8
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        /** The release unpacks to roughly 3x its zip size. */
        private const val EXTRACTED_RATIO = 3
        private const val FALLBACK_EXTRACTED_BYTES = 3_600L * MB
        private const val FALLBACK_DOWNLOAD_AND_EXTRACT_BYTES = 4_800L * MB
        internal val REQUIRED_DIRS = listOf("dbc", "maps", "vmaps", "mmaps")

        private val _progress = MutableStateFlow<Progress>(Progress.Idle)
        /** Shared with the UI, which runs in the same process as [SetupService]. */
        val progress: StateFlow<Progress> = _progress.asStateFlow()

        internal fun reportFailure(message: String) {
            _progress.value = Progress.Failed(message)
        }

        /** Validates a user-supplied download URL; returns an error message or null when valid. */
        fun validateDownloadUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return "下载地址格式无效"
            val scheme = parsed.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return "下载地址必须以 http:// 或 https:// 开头"
            if (parsed.host.isNullOrBlank()) return "下载地址缺少域名或主机地址"
            return null
        }

        /**
         * Opens an HTTP(S) connection following 301/302/303/307/308 redirects (including
         * cross-protocol hops that HttpURLConnection refuses to follow automatically).
         */
        internal fun openDownloadConnection(
            startUrl: String,
            resumeFrom: Long,
            onOpen: (HttpURLConnection) -> Unit = {},
        ): HttpURLConnection {
            var current = URL(startUrl)
            repeat(MAX_REDIRECTS + 1) { hop ->
                val connection = (current.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "AzerothDroid")
                    if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
                }
                onOpen(connection)
                connection.connect()
                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("下载重定向缺少目标地址（HTTP $code）")
                    connection.disconnect()
                    if (hop == MAX_REDIRECTS) throw IOException("下载重定向次数过多")
                    current = URL(current, location)
                } else {
                    return connection
                }
            }
            throw IOException("下载重定向次数过多")
        }

        internal fun safeTargetFile(staging: File, entryName: String, isDirectory: Boolean = false): File? {
            val normalized = entryName.replace('\\', '/')
            val canonicalStaging = staging.canonicalPath
            val file = File(staging, normalized)
            val canonicalTarget = file.canonicalPath
            if (isDirectory && canonicalTarget == canonicalStaging) return null
            check(canonicalTarget.startsWith(canonicalStaging + File.separator)) {
                "unsafe path in archive: $entryName"
            }
            return file
        }

        /**
         * Streams a ZIP archive into [staging] without creating an intermediate copy on disk.
         */
        internal fun extractStream(
            input: InputStream,
            staging: File,
            isCancelled: () -> Boolean = { false },
            onProgress: (files: Int, bytes: Long) -> Unit = { _, _ -> },
        ): Int {
            val counting = CountingInputStream(input)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            var entryCount = 0
            var fileCount = 0
            var lastReportBytes = 0L
            ZipInputStream(BufferedInputStream(counting, IO_BUFFER_SIZE)).use { zip ->
                while (true) {
                    if (isCancelled()) throw CancelledException()
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    val file = safeTargetFile(staging, entry.name, entry.isDirectory)
                    if (file == null) {
                        zip.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        file.mkdirs()
                    } else {
                        file.parentFile?.mkdirs()
                        file.outputStream().use { output ->
                            copyWithCancel(zip, output, buffer, isCancelled)
                        }
                        fileCount++
                    }
                    zip.closeEntry()
                    if (fileCount % 200 == 0 || counting.bytesRead - lastReportBytes >= REPORT_EVERY) {
                        onProgress(fileCount, counting.bytesRead)
                        lastReportBytes = counting.bytesRead
                    }
                }
            }
            if (entryCount == 0) throw IOException("所选文件不是有效的 ZIP 压缩包")
            onProgress(fileCount, counting.bytesRead)
            return fileCount
        }

        /**
         * Accepts either a flat archive (dbc/, maps/, vmaps/, mmaps/ at root) or a single
         * top-level wrapper folder (e.g. client-data/dbc/, client-data/maps/...).
         */
        internal fun resolveDataRoot(staging: File): File {
            if (REQUIRED_DIRS.all { File(staging, it).isDirectory }) return staging
            val children = staging.listFiles()?.filter { it.name != "__MACOSX" }.orEmpty()
            if (children.size == 1 && children[0].isDirectory) {
                val nested = children[0]
                if (REQUIRED_DIRS.all { File(nested, it).isDirectory }) return nested
            }
            val missing = REQUIRED_DIRS.filterNot { File(staging, it).isDirectory }
            error("客户端数据包缺少目录：${missing.joinToString(", ")}")
        }

        private fun copyWithCancel(
            input: InputStream,
            output: java.io.OutputStream,
            buffer: ByteArray,
            isCancelled: () -> Boolean,
        ) {
            while (true) {
                if (isCancelled()) throw CancelledException()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
        }
    }
}
