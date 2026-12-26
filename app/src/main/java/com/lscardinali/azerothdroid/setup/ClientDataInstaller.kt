package com.lscardinali.azerothdroid.setup

import android.os.StatFs
import android.util.Log
import com.lscardinali.azerothdroid.realm.DataPack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * Setup phase for the client data, the same way AzerothCore's Docker setup does it:
 * download the pinned client-data release zip, extract it into place, then delete the
 * zip. An interrupted download resumes where it stopped (HTTP Range).
 */
class ClientDataInstaller(private val dataPack: DataPack) {

    sealed interface Progress {
        data object Idle : Progress
        data class Downloading(val bytes: Long, val total: Long) : Progress
        data class Extracting(val files: Int, val total: Int) : Progress
        data object Done : Progress
        data class Failed(val message: String) : Progress
    }

    private val target = dataPack.clientData
    private val work = File(target.parentFile, "client-data-setup")
    private val archive = File(work, "client-data.zip")
    private val partial = File(work, "client-data.zip.part")
    private val staging = File(work, "extracted")

    /** Blocking. Reports through [progress]; never throws. */
    fun run() {
        try {
            if (dataPack.clientDataInstalled) {
                _progress.value = Progress.Done
                return
            }
            work.mkdirs()
            if (!archive.isFile) download()
            extract()
            _progress.value = Progress.Done
        } catch (e: Exception) {
            Log.e(TAG, "Client data setup failed", e)
            _progress.value = Progress.Failed(e.message ?: e.toString())
        }
    }

    private fun download() {
        var resumeFrom = if (partial.isFile) partial.length() else 0L
        var connection = openDownloadConnection(dataPack.clientDataUrl, resumeFrom)
        try {
            if (connection.responseCode == HTTP_RANGE_NOT_SATISFIABLE && resumeFrom > 0L) {
                connection.disconnect()
                partial.delete()
                resumeFrom = 0L
                connection = openDownloadConnection(dataPack.clientDataUrl, 0L)
            }
            val code = connection.responseCode
            val resumed = code == HttpURLConnection.HTTP_PARTIAL && resumeFrom > 0L
            if (code != HttpURLConnection.HTTP_OK && !resumed) throw IOException("下载失败：HTTP $code")
            if (connection.contentType?.lowercase()?.startsWith("text/html") == true) {
                throw IOException("下载地址返回了网页而非压缩包")
            }
            val offset = if (resumed) resumeFrom else 0L
            val total = offset + connection.contentLengthLong
            // Zip and extracted data exist together until the zip is deleted.
            ensureFreeSpace(total - offset + total * EXTRACTED_RATIO)

            RandomAccessFile(partial, "rw").use { file ->
                file.setLength(offset)
                file.seek(offset)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(1 shl 16)
                    var done = offset
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        file.write(buffer, 0, read)
                        done += read
                        if (done - lastReport > REPORT_EVERY) {
                            _progress.value = Progress.Downloading(done, total)
                            lastReport = done
                        }
                    }
                    if (connection.contentLengthLong > 0 && done != total) throw IOException("下载未完成")
                }
            }
            check(partial.renameTo(archive)) { "无法完成下载" }
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun extract() {
        staging.deleteRecursively()
        staging.mkdirs()
        ZipFile(archive).use { zip ->
            val entries = zip.entries().toList()
            ensureFreeSpace(entries.sumOf { it.size.coerceAtLeast(0) })
            entries.forEachIndexed { index, entry ->
                val file = File(staging, entry.name)
                check(file.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                    "unsafe path in archive: ${entry.name}"
                }
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                }
                if (index % 200 == 0) _progress.value = Progress.Extracting(index, entries.size)
            }
        }
        val missing = REQUIRED_DIRS.filterNot { File(staging, it).isDirectory }
        check(missing.isEmpty()) { "服务端地图包缺少文件：$missing" }
        File(staging, DataPack.VERSION_FILE).writeText(dataPack.clientDataVersion)

        target.deleteRecursively()
        check(staging.renameTo(target)) { "无法移动服务端地图包" }
        archive.delete()
        work.deleteRecursively()
    }

    private fun ensureFreeSpace(bytes: Long) {
        val free = StatFs(work.path).availableBytes
        check(free > bytes + MARGIN) {
            "存储空间不足：需要 ${(bytes + MARGIN) / MB} MB，当前剩余 ${free / MB} MB"
        }
    }

    companion object {
        private const val TAG = "ClientDataInstaller"
        private const val MB = 1024L * 1024
        private const val MARGIN = 256 * MB
        private const val REPORT_EVERY = 4 * MB
        private const val MAX_REDIRECTS = 8
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        /** The release unpacks to roughly 3x its zip size. */
        private const val EXTRACTED_RATIO = 3
        private val REQUIRED_DIRS = listOf("dbc", "maps", "vmaps", "mmaps")

        private val _progress = MutableStateFlow<Progress>(Progress.Idle)
        /** Shared with the UI, which runs in the same process as [SetupService]. */
        val progress: StateFlow<Progress> = _progress.asStateFlow()

        /** Follows 301/302/303/307/308 redirects (required by ModelScope/CDN endpoints). */
        internal fun openDownloadConnection(startUrl: String, resumeFrom: Long): HttpURLConnection {
            var current = URL(startUrl)
            repeat(MAX_REDIRECTS + 1) { hop ->
                val connection = (current.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "AzerothDroid")
                    if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
                }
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
    }
}
