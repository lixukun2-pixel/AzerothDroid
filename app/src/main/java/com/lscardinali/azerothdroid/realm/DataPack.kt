package com.lscardinali.azerothdroid.realm

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * The data the servers read besides their own binaries:
 *
 *  - SQL ([sourceDirectory]): bundled in the APK as assets/azerothcore/sql.zip and unpacked
 *    into app storage once per version. It is AzerothCore's SourceDirectory, read by its
 *    DB updater to create and update the databases.
 *  - Client data ([clientData]): dbc, maps, vmaps, mmaps. Derived from Blizzard's files, so
 *    it is never bundled; [ClientDataInstaller] downloads it during setup (or
 *    tools/push_data.py streams it in over adb). It lives in internal app storage: files
 *    adb writes into Android/data belong to the shell user and the app cannot read them.
 */
class DataPack(private val context: Context) {

    private val manifest by lazy {
        JSONObject(context.assets.open("azerothcore/manifest.json").bufferedReader().readText())
    }

    /** AzerothCore's SourceDirectory: data/sql and modules/<name>/data/sql. */
    val sourceDirectory = File(context.filesDir, "azerothcore-source")

    /** AzerothCore's DataDir: dbc, maps, vmaps, mmaps. */
    val clientData = File(context.filesDir, "client-data")

    /** The wowgaming/client-data release matching the bundled AzerothCore. */
    val clientDataVersion: String get() = manifest.getJSONObject("clientData").getString("version")
    val clientDataUrl: String get() = manifest.getJSONObject("clientData").getString("url")

    private val setupPrefs by lazy {
        context.getSharedPreferences(SETUP_PREFS, Context.MODE_PRIVATE)
    }

    /** User-provided mirror/direct URL for the current [clientDataVersion], or null to use [clientDataUrl]. */
    fun customClientDataUrl(): String? {
        if (setupPrefs.getString(PREF_CUSTOM_URL_VERSION, null) != clientDataVersion) return null
        return setupPrefs.getString(PREF_CUSTOM_URL, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun setCustomClientDataUrl(url: String?) {
        val cleaned = url?.trim()?.takeIf { it.isNotEmpty() && it != clientDataUrl }
        setupPrefs.edit().apply {
            if (cleaned == null) {
                remove(PREF_CUSTOM_URL)
                remove(PREF_CUSTOM_URL_VERSION)
            } else {
                putString(PREF_CUSTOM_URL, cleaned)
                putString(PREF_CUSTOM_URL_VERSION, clientDataVersion)
            }
        }.apply()
    }

    fun effectiveClientDataUrl(): String = customClientDataUrl() ?: clientDataUrl

    val clientDataInstalled: Boolean
        get() = installedVersion(clientData) == clientDataVersion

    private val sqlIdentity: String get() = manifest.getString("sqlIdentity")

    /** Blocking: unpacks the bundled SQL if this version is not unpacked yet. */
    fun installSql() {
        if (installedVersion(sourceDirectory) == sqlIdentity) return
        val staging = File(sourceDirectory.path + ".tmp")
        staging.deleteRecursively()
        ZipInputStream(context.assets.open("azerothcore/sql.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = File(staging, entry.name)
                check(target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                    "unsafe path in sql.zip: ${entry.name}"
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        File(staging, VERSION_FILE).writeText(sqlIdentity)
        sourceDirectory.deleteRecursively()
        check(staging.renameTo(sourceDirectory)) { "无法移动 SQL 文件" }
    }

    /**
     * AzerothCore's updater applies the SQL of every compiled module, so a module whose SQL should
     * wait for the player's choice has it parked outside the path the updater reads. Once applied
     * it stays in place: the updater would otherwise forget it and run it a second time on the
     * next enable, and new versions of the module must keep updating the same database.
     */
    fun setOptionalSql(module: String, enabled: Boolean) {
        val applied = sqlAppliedMarker(module)
        if (enabled) {
            applied.parentFile?.mkdirs()
            applied.createNewFile()
        }
        val active = File(sourceDirectory, "modules/$module/data/sql")
        val parked = File(sourceDirectory, "parked-sql/$module")
        val wanted = applied.exists()
        val (from, to) = if (wanted) parked to active else active to parked
        if (!from.exists()) return
        to.parentFile?.mkdirs()
        to.deleteRecursively()
        check(from.renameTo(to)) { "无法移动 $module 的 SQL 文件" }
    }

    /** Whether a realm start has already let [module]'s SQL into the world database. */
    fun optionalSqlApplied(module: String): Boolean = sqlAppliedMarker(module).exists()

    private fun sqlAppliedMarker(module: String) = File(context.filesDir, "azerothcore/$module.sql-applied")

    /** Throws with a user-facing message unless everything the servers need is present. */
    fun check() {
        check(installedVersion(sourceDirectory) == sqlIdentity) { "SQL 尚未解压" }
        check(clientDataInstalled) { "缺少客户端数据 $clientDataVersion：请先执行初始化" }
    }

    fun status(): JSONObject = JSONObject()
        .put("sql", installedVersion(sourceDirectory)?.take(10))
        .put("clientData", installedVersion(clientData))
        .put("clientDataExpected", clientDataVersion)

    companion object {
        const val VERSION_FILE = ".version"
        private const val SETUP_PREFS = "azerothdroid_setup"
        private const val PREF_CUSTOM_URL = "custom_client_data_url"
        private const val PREF_CUSTOM_URL_VERSION = "custom_client_data_url_version"

        fun installedVersion(dir: File): String? =
            File(dir, VERSION_FILE).takeIf { it.isFile }?.readText()?.trim()
    }
}
