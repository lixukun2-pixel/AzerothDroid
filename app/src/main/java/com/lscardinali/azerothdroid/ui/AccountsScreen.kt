package com.lscardinali.azerothdroid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lscardinali.azerothdroid.realm.RealmService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Game accounts in the auth database. Needs the realm's database to be running.
 * [primaryFocus] goes on the name field; with the database down there is nothing to focus.
 */
@Composable
fun AccountsScreen(modifier: Modifier, primaryFocus: FocusRequester, databaseRunning: Boolean) {
    val scope = rememberCoroutineScope()
    var existing by remember { mutableStateOf<List<String>?>(null) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var gm by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    suspend fun refresh() {
        existing = withContext(Dispatchers.IO) { runCatching { RealmService.accounts()?.list() }.getOrNull() }
    }
    // The database comes up a few seconds after the service; load (again) once it does.
    LaunchedEffect(databaseRunning) { if (databaseRunning) refresh() else existing = null }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!databaseRunning) {
            Panel { Text("启动服务器后即可查看和创建账号。", style = MaterialTheme.typography.bodyMedium) }
            return@Column
        }
        Panel("当前服务器账号", contentPadding = PaddingValues(top = 16.dp, bottom = 8.dp), readable = true) {
            val accounts = existing
            when {
                accounts == null -> Text(
                    "加载中…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                accounts.isEmpty() -> Text(
                    "还没有账号，请在下方创建。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                else -> accounts.forEach { account ->
                    ListItem(
                        headlineContent = { Text(account) },
                        leadingContent = { Icon(Icons.Filled.Person, contentDescription = null) },
                        colors = cardListItemColors(),
                    )
                }
            }
        }
        Panel("新建账号", contentPadding = RowPanelPadding) {
            PanelInset {
                ControllerTextField(
                    name, { name = it.filter(Char::isLetterOrDigit).take(16) }, "账号名",
                    supportingText = { Text("最多 16 位字母或数字") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.focusRequester(primaryFocus),
                )
                ControllerTextField(
                    password, { password = it.take(16) }, "密码",
                    supportingText = { Text("最多 16 位字符；客户端不区分大小写") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
            SwitchRow("GM 权限", "允许使用 .gm on、.playerbots 等 GM 命令", gm) { gm = it }
            PanelInset {
                Button(
                    onClick = {
                        scope.launch {
                            message = withContext(Dispatchers.IO) {
                                runCatching {
                                    val accounts = checkNotNull(RealmService.accounts()) { "数据库未运行" }
                                    accounts.create(name, password, gm)
                                    true to "已创建 ${name.uppercase()}"
                                }.getOrElse {
                                    val text = it.message ?: it.toString()
                                    false to if ("Duplicate entry" in text) "${name.uppercase()} 已存在" else text
                                }
                            }
                            if (message?.first == true) {
                                name = ""
                                password = ""
                                // Create just disabled itself; start the next account.
                                primaryFocus.requestFocus()
                            }
                            refresh()
                        }
                    },
                    enabled = name.isNotEmpty() && password.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRing(ButtonDefaults.shape),
                ) { Text("创建账号") }
                message?.let { (ok, text) ->
                    Text(text, color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
