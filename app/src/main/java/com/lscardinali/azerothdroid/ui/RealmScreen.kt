package com.lscardinali.azerothdroid.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lscardinali.azerothdroid.realm.AuthServer
import com.lscardinali.azerothdroid.realm.SystemStats
import com.lscardinali.azerothdroid.realm.WorldServer
import com.lscardinali.azerothdroid.setup.ClientDataInstaller
import org.json.JSONObject

/**
 * The home tab: one control for the whole realm, then how each server and the device are
 * doing. [status] is RealmService's status JSON, null while the service is not running.
 * [primaryFocus] goes on setup until the client data is in, then on Start/Stop.
 */
@Composable
fun RealmScreen(
    modifier: Modifier,
    primaryFocus: FocusRequester,
    status: JSONObject?,
    device: SystemStats.DeviceMemory,
    clientDataReady: Boolean,
    clientDataVersion: String,
    defaultClientDataUrl: String,
    initialCustomUrl: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDownloadSetup: (String) -> Unit,
    onResetCustomUrl: () -> Unit,
    onImportSetup: (Uri) -> Unit,
    onCancelSetup: () -> Unit,
) {
    val setup by ClientDataInstaller.progress.collectAsState()
    // Setup's button goes away once the data is in; hand focus on to Start.
    LaunchedEffect(clientDataReady) { if (clientDataReady) primaryFocus.requestFocus() }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!clientDataReady) {
            SetupPanel(
                version = clientDataVersion,
                defaultUrl = defaultClientDataUrl,
                initialCustomUrl = initialCustomUrl,
                progress = setup,
                focus = primaryFocus,
                onDownload = onDownloadSetup,
                onResetUrl = onResetCustomUrl,
                onImportLocal = onImportSetup,
                onCancel = onCancelSetup,
            )
        }
        RealmPanel(status, clientDataReady, if (clientDataReady) primaryFocus else null, onStart, onStop)
        if (status != null) ServersPanel(status)
        MemoryPanel(status, device)
        ConnectPanel(status)
    }
}

@Composable
private fun RealmPanel(
    status: JSONObject?,
    clientDataReady: Boolean,
    focus: FocusRequester?,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val servers = SERVERS.map { (key, _) -> status?.optJSONObject(key) }
    val states = servers.map { it?.optString("state") }
    val health = when {
        status == null -> Health.Down
        "FAILED" in states -> Health.Broken
        "STOPPING" in states -> Health.Stopping
        states.last() == "RUNNING" -> Health.Up
        states.last() == "PAUSED" -> Health.Sleeping
        else -> Health.Busy
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("服务器", style = MaterialTheme.typography.titleMedium)
                Text(
                    when (health) {
                        Health.Up -> "已运行 ${uptime(status?.optLong("uptimeSec") ?: 0)}。请用客户端登录。"
                        Health.Busy -> "正在启动${starting(states)}：通常一两分钟，首次启动会更久。"
                        Health.Broken -> "有服务进程启动失败，请查看下方和「日志」。"
                        Health.Stopping -> "正在保存玩家并关闭。"
                        Health.Sleeping -> "已休眠：一段时间无人游玩，登录后会唤醒。"
                        Health.Down -> if (clientDataReady) "已停止。" else "请先安装客户端数据。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HealthBadge(health)
        }
        if (health == Health.Busy || health == Health.Stopping) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        // One button for both, so it keeps controller focus when the realm starts or stops.
        val running = status != null
        Button(
            onClick = if (running) onStop else onStart,
            enabled = running || clientDataReady,
            colors = if (running) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                .focusRing(ButtonDefaults.shape),
        ) { Text(if (running) "停止服务器" else "启动服务器") }
    }
}

@Composable
private fun ServersPanel(status: JSONObject) {
    Panel("服务进程", contentPadding = PaddingValues(top = 16.dp), readable = true) {
        val rows = buildList {
            addAll(SERVERS)
            val llmState = status.optJSONObject("llmChatter")?.optString("state")
            if (!llmState.isNullOrEmpty() && llmState != "STOPPED") {
                add("llmChatter" to "AI 机器人对话")
            }
        }
        rows.forEach { (key, name) ->
            val server = status.optJSONObject(key) ?: return@forEach
            ListItem(
                headlineContent = { Text(name) },
                supportingContent = {
                    Column {
                        Text(detail(key, server))
                        if (!server.isNull("error")) Text(server.optString("error"), color = MaterialTheme.colorScheme.error)
                    }
                },
                trailingContent = { HealthBadge(Health.of(server.optString("state"))) },
                colors = cardListItemColors(),
            )
        }
    }
}

@Composable
private fun MemoryPanel(status: JSONObject?, device: SystemStats.DeviceMemory) {
    Panel("内存", readable = true) {
        Meter(
            "设备内存", device.totalKb - device.availableKb, device.totalKb,
            "${mb(device.availableKb)} / ${mb(device.totalKb)} 可用",
        )
        if (device.swapTotalKb > 0) {
            Meter(
                "压缩交换内存", device.swapTotalKb - device.swapFreeKb, device.swapTotalKb,
                "${mb(device.swapFreeKb)} / ${mb(device.swapTotalKb)} 可用",
            )
        }
        if (status != null) {
            Caption("服务器进程（内存 + 交换）")
            (SERVERS + ("llmChatter" to "AI 机器人对话")).forEach { (key, name) ->
                val server = status.optJSONObject(key) ?: return@forEach
                if (server.isNull("pid")) return@forEach
                ProcessRow(name, server.optLong("rssKb"), server.optLong("swapKb"))
            }
            status.optJSONObject("processes")?.optJSONObject("realmService")?.let {
                ProcessRow("应用", it.optLong("rssKb"), null)
            }
        }
        Text(
            "内存不足时 Android 会停止服务器进程。玩家每两分钟保存一次，" +
                "内存告急时还会再保存一次。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProcessRow(name: String, rssKb: Long, swapKb: Long?) {
    Row {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            if (swapKb == null) mb(rssKb) else "${mb(rssKb)} + ${mb(swapKb)}",
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun ConnectPanel(status: JSONObject?) {
    Panel("客户端连接", readable = true) {
        Text(
            "在 3.3.5a 客户端（Data/zhCN 等）的 realmlist.wtf 中设置：",
            style = MaterialTheme.typography.bodyMedium,
        )
        val realm = status?.optJSONObject("worldserver")?.optString("realmAddress")?.takeIf { it.isNotEmpty() }
        val addresses = SystemStats.lanAddresses()
        // Selectable by touch, but not a focus stop: a controller has nothing to do there.
        SelectionContainer(Modifier.focusProperties { canFocus = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RealmlistLine("set realmlist 127.0.0.1", "本机")
                addresses.forEach { (nic, ip) -> RealmlistLine("set realmlist $ip", "其他设备（$nic）") }
            }
        }
        if (addresses.isEmpty()) Text("无可用网络：目前只有本机客户端能连接。", style = MaterialTheme.typography.bodySmall)
        realm?.let {
            Text(
                "服务器广播地址为 $it；如果本机地址变化，请重启服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RealmlistLine(line: String, where: String) {
    Column {
        Text(where, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            line,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun SetupPanel(
    version: String,
    defaultUrl: String,
    initialCustomUrl: String?,
    progress: ClientDataInstaller.Progress,
    focus: FocusRequester,
    onDownload: (String) -> Unit,
    onResetUrl: () -> Unit,
    onImportLocal: (Uri) -> Unit,
    onCancel: () -> Unit,
) {
    var urlInput by rememberSaveable(defaultUrl) { mutableStateOf(initialCustomUrl ?: defaultUrl) }
    val trimmedUrl = urlInput.trim()
    val effectiveUrl = trimmedUrl.ifEmpty { defaultUrl }
    val urlError = ClientDataInstaller.validateDownloadUrl(trimmedUrl)
    val isCustomUrl = trimmedUrl.isNotEmpty() && trimmedUrl != defaultUrl
    val pickLocalZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportLocal(uri)
    }

    val buttonModifier = Modifier
        .fillMaxWidth()
        .focusRequester(focus)
        .focusRing(ButtonDefaults.shape)
    val secondaryButtonModifier = Modifier
        .fillMaxWidth()
        .focusRing(ButtonDefaults.shape)

    Panel("首次初始化") {
        Text(
            "世界服务器需要 WotLK 3.3.5a 服务端地图包（client-data，含 dbc/maps/vmaps/mmaps），版本 $version，" +
                "解压后约 3.5 GB。可在线下载（约 1.14 GB，支持断点续传），也可直接从手机本地导入 client-data 压缩包（.zip）。",
            style = MaterialTheme.typography.bodyMedium,
        )
        when (progress) {
            is ClientDataInstaller.Progress.Downloading -> {
                if (progress.total > 0) {
                    Meter(
                        "下载中",
                        progress.bytes / 1024,
                        progress.total / 1024,
                        "${mb(progress.bytes / 1024)} / ${mb(progress.total / 1024)}",
                    )
                } else {
                    Text(
                        "下载中：已下载 ${mb(progress.bytes / 1024)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                OutlinedButton(onClick = onCancel, modifier = secondaryButtonModifier) { Text("取消") }
            }
            is ClientDataInstaller.Progress.Extracting -> {
                when {
                    progress.total > 0 -> Meter(
                        "解压中",
                        progress.files.toLong(),
                        progress.total.toLong(),
                        "${progress.files} / ${progress.total} 个文件",
                    )
                    progress.totalBytes > 0 -> Meter(
                        "正在导入并解压",
                        progress.bytes / 1024,
                        progress.totalBytes / 1024,
                        "${mb(progress.bytes / 1024)} / ${mb(progress.totalBytes / 1024)} · ${progress.files} 个文件",
                    )
                    else -> {
                        Text(
                            "正在导入并解压（已解压 ${progress.files} 个文件）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                OutlinedButton(onClick = onCancel, modifier = secondaryButtonModifier) { Text("取消") }
            }
            is ClientDataInstaller.Progress.Failed, ClientDataInstaller.Progress.Idle -> {
                if (progress is ClientDataInstaller.Progress.Failed) {
                    Text(progress.message, color = MaterialTheme.colorScheme.error)
                }
                ControllerTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = "下载地址（可改国内直链，留空用官方源）",
                    isError = urlError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = {
                        Text(
                            urlError ?: "支持免登录的 http/https 直链（如国内网盘/对象存储/魔搭或 GitHub 加速链接）",
                            color = if (urlError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
                if (isCustomUrl || trimmedUrl.isEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = {
                                urlInput = defaultUrl
                                onResetUrl()
                            },
                            modifier = Modifier.focusRing(ButtonDefaults.textShape),
                        ) { Text("恢复官方默认地址") }
                    }
                }
                Button(
                    onClick = { onDownload(effectiveUrl) },
                    enabled = urlError == null,
                    modifier = buttonModifier,
                ) { Text(if (progress is ClientDataInstaller.Progress.Failed) "重试下载" else "下载并安装") }
                OutlinedButton(
                    onClick = { pickLocalZip.launch(arrayOf("*/*")) },
                    modifier = secondaryButtonModifier,
                ) { Text("从手机本地导入 client-data (.zip)") }
            }
            ClientDataInstaller.Progress.Done -> Text("已安装")
        }
    }
}

/** Status JSON key and display name, in start order. */
private val SERVERS = listOf("database" to "数据库", "authserver" to "登录服务器", "worldserver" to "世界服务器")

private fun detail(key: String, server: JSONObject): String = buildList {
    when (key) {
        "database" -> server.optString("version").substringAfter(':').takeIf { it.isNotEmpty() }?.let { add("MariaDB $it") }
        "authserver" -> add("端口 ${AuthServer.PORT}")
        "worldserver" -> add("端口 ${WorldServer.PORT}")
        "llmChatter" -> server.optString("version").takeIf { it.isNotEmpty() }?.let { add("Python $it") }
    }
    if (!server.isNull("pid")) add(mb(server.optLong("rssKb")))
}.joinToString(" · ")

private fun starting(states: List<String?>): String =
    when (states.indexOfFirst { it != "RUNNING" }) {
        0 -> "数据库"
        1 -> "登录服务器"
        else -> "世界服务器"
    }

private fun uptime(seconds: Long): String = when {
    seconds < 60 -> "${seconds}秒"
    seconds < 3600 -> "${seconds / 60}分钟"
    else -> "${seconds / 3600}小时 ${seconds % 3600 / 60}分钟"
}
