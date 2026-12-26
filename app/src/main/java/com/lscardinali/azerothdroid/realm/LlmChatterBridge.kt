package com.lscardinali.azerothdroid.realm

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Runs mod-llm-chatter's Python bridge (`llm_chatter_bridge.py`) on the bundled Termux
 * Python 3 runtime (staged by tools/stage_python.py and tools/build_azerothcore.py).
 *
 * Python's lib-dynload C-extensions live in nativeLibraryDir as `libpymod_*.so` and are
 * exposed via symlinks under `filesDir/llm_chatter/python/lib/<stdlibDir>/lib-dynload` so
 * dlopen() works under Android's W^X / SELinux rules. The pure-Python standard library is
 * read directly from `python3XX.zip` without unpacking hundreds of files.
 */
class LlmChatterBridge(private val context: Context, private val native: NativeRuntime) {

    enum class State { STOPPED, STARTING, RUNNING, PAUSED, STOPPING, FAILED }

    @Volatile var state = State.STOPPED
        private set
    @Volatile var error: String? = null
        private set

    val root = File(context.filesDir, "llm_chatter")
    private val pythonDir = File(root, "python")
    private val bridgeDir = File(root, "bridge")
    val runDir = File(root, "run")
    val logsDir = File(root, "logs")
    private val pidFile = File(runDir, "bridge.pid")
    val logFile = File(logsDir, "bridge.log")
    val healthcheckFile = File(logsDir, "healthcheck.log")
    val requestLogFile = File(logsDir, "llm_requests.jsonl")

    private var process: Process? = null
    private var pythonVersion: String? = null

    fun start(settings: LlmChatterConfig, configFile: File) {
        if (!settings.enabled) {
            stop()
            return
        }
        if (state == State.RUNNING || state == State.STARTING) return
        error = null
        state = State.STARTING
        try {
            listOf(root, pythonDir, bridgeDir, runDir, logsDir, File(root, "tmp")).forEach { it.mkdirs() }
            val pyManifest = installPython()
            installBridge()
            killStale()
            pidFile.delete()
            NativeRuntime.trimLog(logFile)

            val stdlibDir = pyManifest.getString("stdlibDir")
            val stdlibZip = File(pythonDir, "lib/${pyManifest.getString("stdlibZip")}")
            val dynloadDir = File(pythonDir, "lib/$stdlibDir/lib-dynload")
            val certFile = File(pythonDir, "cert.pem")
            val bridgeScript = File(bridgeDir, "tools/llm_chatter_bridge.py")
            val pythonPath = listOf(
                File(bridgeDir, "pylibs").path,
                File(bridgeDir, "tools").path,
                stdlibZip.path,
                dynloadDir.path,
            ).joinToString(File.pathSeparator)

            // Write our real PID first (Process.pid() requires API 34+, while minSdk is 26),
            // then execute llm_chatter_bridge.py as __main__ with --config.
            val launcher =
                "import os,runpy,sys; " +
                    "p,s,c=sys.argv[1],sys.argv[2],sys.argv[3]; " +
                    "f=open(p,'w'); f.write(str(os.getpid())); f.close(); " +
                    "sys.argv=[s,'--config',c]; " +
                    "runpy.run_path(s,run_name='__main__')"

            process = native.command(
                EXECUTABLE,
                "-u", "-B", "-s", "-c", launcher,
                pidFile.path,
                bridgeScript.path,
                configFile.path,
                home = root,
                extraEnv = mapOf(
                    "PYTHONHOME" to pythonDir.path,
                    "PYTHONPATH" to pythonPath,
                    "PYTHONNOUSERSITE" to "1",
                    "PYTHONDONTWRITEBYTECODE" to "1",
                    "PYTHONUNBUFFERED" to "1",
                    "PYTHONUTF8" to "1",
                    "SSL_CERT_FILE" to certFile.path,
                ),
            )
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
                .start()

            awaitStarted()
            state = State.RUNNING
            Log.i(TAG, "mod-llm-chatter bridge running (Python $pythonVersion)")
        } catch (e: Exception) {
            Log.e(TAG, "mod-llm-chatter bridge failed to start", e)
            error = e.message
            state = State.FAILED
            terminate()
        }
    }

    fun checkExited(): Boolean {
        if (state != State.RUNNING && state != State.PAUSED) return false
        val pid = NativeRuntime.readPid(pidFile)
        if (pid != null && NativeRuntime.isRunning(pid, EXECUTABLE)) return false
        error = "意外退出，请查看「AI对话」日志"
        state = State.FAILED
        return true
    }

    @Synchronized
    fun pause() {
        if (state != State.RUNNING) return
        val pid = NativeRuntime.readPid(pidFile)?.takeIf { NativeRuntime.isRunning(it, EXECUTABLE) } ?: return
        android.os.Process.sendSignal(pid, SIGSTOP)
        state = State.PAUSED
        Log.i(TAG, "mod-llm-chatter bridge paused")
    }

    @Synchronized
    fun resume() {
        if (state != State.PAUSED) return
        NativeRuntime.readPid(pidFile)?.let { android.os.Process.sendSignal(it, SIGCONT) }
        state = State.RUNNING
        Log.i(TAG, "mod-llm-chatter bridge resumed")
    }

    fun stop() {
        if (state == State.STOPPED) return
        resume()
        state = State.STOPPING
        terminate()
        state = State.STOPPED
    }

    fun status(): JSONObject {
        val pid = NativeRuntime.readPid(pidFile)?.takeIf { NativeRuntime.isRunning(it, EXECUTABLE) }
        val memory = pid?.let { SystemStats.processMemory(it) }
        return JSONObject()
            .put("state", state.name)
            .put("version", pythonVersion)
            .put("error", error)
            .put("pid", pid)
            .put("rssKb", memory?.rssKb)
            .put("swapKb", memory?.swapKb)
            .put("peakRssKb", memory?.peakRssKb)
    }

    private fun installPython(): JSONObject {
        val manifest = native.manifest(PYTHON_COMPONENT)
        pythonVersion = manifest.getString("version")
        native.linkLibraries(PYTHON_COMPONENT)

        val stdlibDir = manifest.getString("stdlibDir")
        val stdlibZipName = manifest.getString("stdlibZip")
        val dynloadDir = File(pythonDir, "lib/$stdlibDir/lib-dynload").apply { mkdirs() }

        // Always verify dynload symlinks: nativeLibraryDir path changes on APK updates.
        val dynload = manifest.getJSONObject("dynload")
        for (origName in dynload.keys()) {
            val target = File(native.nativeDir, dynload.getString(origName))
            check(target.isFile) { "缺少 Python 扩展库 ${target.name}" }
            val link = File(dynloadDir, origName)
            val current = runCatching { Files.readSymbolicLink(link.toPath()) }.getOrNull()
            if (current != target.toPath()) {
                link.delete()
                Files.createSymbolicLink(link.toPath(), target.toPath())
            }
        }

        val stamp = File(pythonDir, ".installed")
        val identity = "${manifest.getString("stdlibSha256")} ${manifest.getString("certSha256")} ${native.installIdentity}"
        if (stamp.isFile && stamp.readText() == identity) return manifest

        native.copyAssets("$PYTHON_COMPONENT/$stdlibZipName", File(pythonDir, "lib/$stdlibZipName"))
        native.copyAssets("$PYTHON_COMPONENT/cert.pem", File(pythonDir, "cert.pem"))
        stamp.writeText(identity)
        return manifest
    }

    private fun installBridge() {
        val manifest = native.manifest(BRIDGE_COMPONENT)
        val stamp = File(bridgeDir, ".installed")
        val identity = "${manifest.getString("bridgeSha256")} ${native.installIdentity}"
        if (stamp.isFile && stamp.readText() == identity) return

        val staging = File(bridgeDir.path + ".tmp")
        staging.deleteRecursively()
        staging.mkdirs()
        val zipPath = "$BRIDGE_COMPONENT/${manifest.getString("bridgeZip")}"
        ZipInputStream(context.assets.open(zipPath).buffered()).use { zip ->
            val rootCanonical = staging.canonicalPath + File.separator
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = File(staging, entry.name)
                check(target.canonicalPath.startsWith(rootCanonical)) { "unsafe path in bridge.zip: ${entry.name}" }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        File(staging, ".installed").writeText(identity)
        bridgeDir.deleteRecursively()
        check(staging.renameTo(bridgeDir)) { "无法部署 AI 桥接脚本" }
    }

    private fun awaitStarted() {
        // Wait briefly to confirm Python imported the bridge cleanly and didn't exit immediately.
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            val proc = checkNotNull(process)
            if (!proc.isAlive) {
                error("AI 对话桥接器启动失败（退出码 ${proc.exitValue()}），请查看「AI对话」日志")
            }
            val pid = NativeRuntime.readPid(pidFile)
            if (pid != null && NativeRuntime.isRunning(pid, EXECUTABLE)) {
                // Give Python a short beat to catch immediate import/startup failures.
                Thread.sleep(500)
                check(proc.isAlive) { "AI 对话桥接器启动失败（退出码 ${proc.exitValue()}），请查看「AI对话」日志" }
                return
            }
            Thread.sleep(100)
        }
        val proc = checkNotNull(process)
        check(proc.isAlive) { "AI 对话桥接器已退出（代码 ${proc.exitValue()}），请查看「AI对话」日志" }
    }

    private fun killStale() {
        NativeRuntime.readPid(pidFile)?.let {
            if (NativeRuntime.isRunning(it, EXECUTABLE)) {
                Log.w(TAG, "Stopping stale llm_chatter bridge $it")
                NativeRuntime.terminate(it, EXECUTABLE, timeoutSec = 10)
            }
        }
    }

    private fun terminate() {
        NativeRuntime.readPid(pidFile)?.let { NativeRuntime.terminate(it, EXECUTABLE, timeoutSec = 10) }
        process?.let { if (!it.waitFor(5, TimeUnit.SECONDS)) it.destroyForcibly() }
        process = null
    }

    companion object {
        private const val TAG = "LlmChatterBridge"
        private const val SIGCONT = 18
        private const val SIGSTOP = 19
        private const val PYTHON_COMPONENT = "python"
        private const val BRIDGE_COMPONENT = "llm_chatter"
        private const val EXECUTABLE = "libpython3.so"
    }
}
