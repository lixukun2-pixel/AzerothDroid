package com.lscardinali.azerothdroid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lscardinali.azerothdroid.realm.AutoBalanceConfig
import com.lscardinali.azerothdroid.realm.DataPack
import com.lscardinali.azerothdroid.realm.IndividualProgressionConfig
import com.lscardinali.azerothdroid.realm.LlmChatterConfig
import com.lscardinali.azerothdroid.realm.PlayerbotsConfig
import com.lscardinali.azerothdroid.realm.RealmSettings
import com.lscardinali.azerothdroid.realm.RealmSettingsStore
import com.lscardinali.azerothdroid.realm.WorldConfig
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Edits [RealmSettings] as a draft and saves it to [RealmSettingsStore]. The world server
 * reads the store when it starts, so nothing here touches a running realm.
 * [primaryFocus] lands on the first setting.
 */
@Composable
fun SettingsScreen(modifier: Modifier, primaryFocus: FocusRequester, realmRunning: Boolean) {
    val context = LocalContext.current
    val store = remember { RealmSettingsStore(context) }
    val saved by store.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<RealmSettings?>(null) }
    LaunchedEffect(saved) { if (draft == null) draft = saved }
    val progressionInstalled = remember { DataPack(context).optionalSqlApplied(IndividualProgressionConfig.MODULE) }
    val inputMode = LocalInputModeManager.current
    // The draft arrives after the tab's first frame, too late for the tab bar's focus request.
    val loaded = draft != null
    LaunchedEffect(loaded) {
        // A focused text field opens the keyboard on the next drag across it, so only for controllers.
        if (loaded && inputMode.inputMode == InputMode.Keyboard) {
            withFrameNanos {}
            primaryFocus.requestFocus()
        }
    }
    // Fields whose text does not parse; their last good value is still in the draft.
    val unparsed = remember { mutableStateMapOf<String, Boolean>() }
    // Bumped on reset so every text field drops what was typed and shows the new value.
    var generation by remember { mutableIntStateOf(0) }

    Column(modifier.fillMaxSize()) {
        val current = draft
        if (current == null) {
            Text("加载中", Modifier.padding(16.dp))
            return@Column
        }
        val errors = current.errors()
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel("修改前提示", readable = true) {
                Text(
                    if (realmRunning) {
                        "服务器正在运行。保存的改动会在下次启动时生效：请先停止再启动。"
                    } else {
                        "保存的改动会在下次启动服务器时生效。"
                    },
                )
                Text(
                    "高内存占用选项会让机器人或玩家分散到更多地区。本服务器" +
                        "不会卸载已加载的地形，因此这些内容会一直占用内存直到服务器停止。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Not a focus target itself: requesting focus here enters its first setting.
            Column(Modifier.focusRequester(primaryFocus), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                key(generation) {
                    BotsCard(current.bots, unparsed) { draft = current.copy(bots = it) }
                    BotWorldCard(current.bots, unparsed) { draft = current.copy(bots = it) }
                    LlmChatterCard(current.llmChatter) { draft = current.copy(llmChatter = it) }
                    RatesCard(current.world, unparsed) { draft = current.copy(world = it) }
                    WorldCard(current.world, unparsed) { draft = current.copy(world = it) }
                    AutoBalanceCard(current.autoBalance, unparsed) { draft = current.copy(autoBalance = it) }
                    ProgressionCard(current.progression, progressionInstalled, unparsed) { draft = current.copy(progression = it) }
                }
            }
            AboutCard()
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (current != saved) Text("有未保存的改动", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { scope.launch { store.save(current) } },
                    enabled = current != saved && errors.isEmpty() && unparsed.none { it.value },
                    modifier = Modifier
                        .weight(1f)
                        .focusRing(ButtonDefaults.shape),
                ) { Text("保存") }
                OutlinedButton(modifier = Modifier.weight(1f).focusRing(ButtonDefaults.shape), onClick = {
                    draft = RealmSettings.DEFAULT
                    unparsed.clear()
                    generation++
                }) { Text("恢复默认") }
            }
        }
    }
}

/** The notices the app's licences ask an interactive program to show. */
@Composable
private fun AboutCard() {
    Panel("关于", readable = true) {
        Text(
            "AzerothDroid 是自由软件，不提供任何担保，采用 GNU GPL 第 2 版或更高版本许可。它包含 " +
                "AzerothCore、mod-playerbots、MariaDB 及其他按其各自许可证发布的软件，其中部分采用 " +
                "AGPL-3.0。许可证文本位于应用的 assets/licenses 文件夹。",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("源代码：https://github.com/lscardinali/AzerothDroid", style = MaterialTheme.typography.bodySmall)
        Text(
            "非官方项目，与暴雪娱乐无关，也未获得其认可。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BotsCard(bots: PlayerbotsConfig, unparsed: SnapshotStateMap<String, Boolean>, onChange: (PlayerbotsConfig) -> Unit) {
    SettingsCard("机器人") {
        Toggle("野外随机机器人", "会自行在世界上活动的随机机器人", bots.randomBotsEnabled) {
            onChange(bots.copy(randomBotsEnabled = it))
        }
        IntSetting(
            "随机机器人数量下限", bots.minRandomBots, PlayerbotsConfig.BOT_COUNT_RANGE, "个", unparsed,
            memoryHeavy = true,
        ) { onChange(bots.copy(minRandomBots = it)) }
        IntSetting(
            "随机机器人数量上限", bots.maxRandomBots, PlayerbotsConfig.BOT_COUNT_RANGE, "个", unparsed,
            note = "与下限相同可保持数量稳定", memoryHeavy = true,
        ) { onChange(bots.copy(maxRandomBots = it)) }
        IntSetting(
            "随机机器人账号数", bots.accountCount, PlayerbotsConfig.ACCOUNT_COUNT_RANGE, "个账号", unparsed,
            note = "每个账号 10 个角色；0 = 按机器人数量自动计算",
        ) { onChange(bots.copy(accountCount = it)) }
        IntSetting(
            "每周期处理的机器人数", bots.botsPerInterval, PlayerbotsConfig.BOTS_PER_INTERVAL_RANGE, "个", unparsed,
            note = "每周期登录和更新的机器人数量；小批量可避免卡顿",
        ) { onChange(bots.copy(botsPerInterval = it)) }
        IntSetting(
            "无人时的活动比例", bots.activeAlonePercent, PlayerbotsConfig.PERCENT_RANGE, "%", unparsed,
            note = "附近没有真人时仍模拟的机器人比例；较吃 CPU",
        ) { onChange(bots.copy(activeAlonePercent = it)) }
        IntSetting("机器人最低等级", bots.minLevel, WorldConfig.LEVEL_RANGE, "级", unparsed) {
            onChange(bots.copy(minLevel = it))
        }
        IntSetting("机器人最高等级", bots.maxLevel, WorldConfig.LEVEL_RANGE, "级", unparsed) {
            onChange(bots.copy(maxLevel = it))
        }
        Toggle("让机器人等级跟随玩家", "以在线玩家最高等级为上限", bots.syncLevelWithPlayers, memoryHeavy = true) {
            onChange(bots.copy(syncLevelWithPlayers = it))
        }
        Toggle("让机器人聚集到玩家区域", "机器人传送到有玩家的区域", bots.concentrateInPlayerZone, memoryHeavy = true) {
            onChange(bots.copy(concentrateInPlayerZone = it))
        }
        Toggle("仅在有玩家在线时", "真人玩家上线后机器人才登录，下线后离开", bots.disabledWithoutRealPlayer, memoryHeavy = true) {
            onChange(bots.copy(disabledWithoutRealPlayer = it))
        }
        PanelInset {
            Column { Label("机器人可前往的地图", "至少选择一个", memoryHeavy = true) }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerbotsConfig.MAPS.forEach { (id, name) ->
                    FilterChip(
                        selected = id in bots.maps,
                        onClick = { onChange(bots.copy(maps = if (id in bots.maps) bots.maps - id else bots.maps + id)) },
                        label = { Text(name) },
                        modifier = Modifier.focusRing(FilterChipDefaults.shape),
                    )
                }
            }
        }
        Toggle("参加战场", null, bots.joinBattlegrounds) { onChange(bots.copy(joinBattlegrounds = it)) }
        Toggle("加入随机副本队列", null, bots.joinLfg) { onChange(bots.copy(joinLfg = it)) }
        IntSetting(
            "机器人公会数", bots.guilds, PlayerbotsConfig.GUILD_COUNT_RANGE, "个", unparsed,
            note = "首次启动时创建；每个公会占用 10 个随机机器人",
        ) { onChange(bots.copy(guilds = it)) }
        IntSetting(
            "AddClass 账号池", bots.addClassAccounts, PlayerbotsConfig.ADD_CLASS_ACCOUNTS_RANGE, "个账号", unparsed,
            note = "供 .playerbots bot addclass 命令使用的账号，每个账号 10 个角色；0 表示关闭",
        ) { onChange(bots.copy(addClassAccounts = it)) }
        IntSetting("每名玩家可控制的机器人数", bots.maxAddedBots, PlayerbotsConfig.MAX_ADDED_BOTS_RANGE, "个", unparsed, note = "一名玩家可控制的队伍/团队机器人数量") {
            onChange(bots.copy(maxAddedBots = it))
        }
        Toggle("把我的其他角色作为机器人登录", null, bots.altBotAutologin) { onChange(bots.copy(altBotAutologin = it)) }
        Toggle("随机机器人邀请玩家", "加入队伍、团队和公会", bots.invitePlayers) { onChange(bots.copy(invitePlayers = it)) }
        Toggle("机器人加入队伍时自动召唤", null, bots.summonWhenGroup) { onChange(bots.copy(summonWhenGroup = it)) }
    }
}

@Composable
private fun LlmChatterCard(config: LlmChatterConfig, onChange: (LlmChatterConfig) -> Unit) {
    var showApiKey by remember { mutableStateOf(false) }
    SettingsCard("AI 机器人对话") {
        Toggle(
            "启用 AI 机器人对话",
            "mod-llm-chatter：内嵌 Python 桥接调用云端或局域网大模型，让机器人自然角色扮演聊天（关闭时不占用额外内存）",
            config.enabled,
        ) { onChange(config.copy(enabled = it)) }
        if (!config.enabled) return@SettingsCard

        val matchedPreset = LlmChatterConfig.PRESETS.firstOrNull {
            it.provider == config.provider && it.baseUrl == config.baseUrl
        }
        PanelInset {
            Label("推荐接口预设（点击自动填入地址与模型）", matchedPreset?.note ?: "支持任意 OpenAI 兼容接口、Gemini、OpenRouter、Anthropic 或局域网 Ollama", memoryHeavy = false)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LlmChatterConfig.PRESETS.forEach { preset ->
                    FilterChip(
                        selected = matchedPreset?.id == preset.id,
                        onClick = {
                            onChange(
                                config.copy(
                                    provider = preset.provider,
                                    baseUrl = preset.baseUrl,
                                    model = preset.model,
                                ),
                            )
                        },
                        label = { Text(preset.label) },
                        modifier = Modifier.focusRing(FilterChipDefaults.shape),
                    )
                }
            }
        }

        PanelInset {
            Label("接口协议（Provider）", null, memoryHeavy = false)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val providers = listOf(
                    "openai_compatible" to "OpenAI 兼容",
                    "google" to "Gemini",
                    "openrouter" to "OpenRouter",
                    "openai" to "OpenAI",
                    "anthropic" to "Anthropic",
                    "ollama" to "Ollama",
                )
                providers.forEach { (key, label) ->
                    FilterChip(
                        selected = config.provider == key,
                        onClick = {
                            if (config.provider != key) {
                                val nextBaseUrl = when (key) {
                                    "google" -> "https://generativelanguage.googleapis.com/v1beta/openai/"
                                    "openrouter" -> "https://openrouter.ai/api/v1"
                                    "ollama" -> "http://192.168.1.100:11434"
                                    "openai_compatible" -> LlmChatterConfig.DEFAULT_BASE_URL
                                    else -> ""
                                }
                                onChange(config.copy(provider = key, baseUrl = nextBaseUrl))
                            }
                        },
                        label = { Text(label) },
                        modifier = Modifier.focusRing(FilterChipDefaults.shape),
                    )
                }
            }
        }

        if (config.provider in setOf("openai_compatible", "ollama", "google", "openrouter")) {
            ControllerTextField(
                value = config.baseUrl,
                onValueChange = { onChange(config.copy(baseUrl = it)) },
                label = "接口地址（Base URL）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                supportingText = {
                    Text(
                        when (config.provider) {
                            "ollama" -> "示例：http://192.168.1.100:11434"
                            "google" -> "默认：https://generativelanguage.googleapis.com/v1beta/openai/"
                            "openrouter" -> "默认：https://openrouter.ai/api/v1"
                            else -> "示例：https://api.siliconflow.cn/v1 或 https://open.bigmodel.cn/api/paas/v4"
                        },
                    )
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        ControllerTextField(
            value = config.apiKey,
            onValueChange = { onChange(config.copy(apiKey = it)) },
            label = "API Key",
            visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
            supportingText = {
                Text(
                    if (config.provider == "ollama") {
                        "Ollama 通常无需填写"
                    } else {
                        "仅保存在本机应用数据中；局域网无鉴权服务可留空"
                    },
                )
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        PanelInset {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { showApiKey = !showApiKey },
                    modifier = Modifier.focusRing(ButtonDefaults.textShape),
                ) { Text(if (showApiKey) "隐藏 API Key" else "显示 API Key") }
            }
        }

        ControllerTextField(
            value = config.model,
            onValueChange = { onChange(config.copy(model = it)) },
            label = "模型名称（Model）",
            supportingText = { Text("例如 Qwen/Qwen2.5-7B-Instruct、glm-4-flash、Qwen/Qwen3-32B、deepseek-chat") },
            modifier = Modifier.padding(horizontal = 8.dp),
        )

        Choice(
            "机器人回复语言",
            if (config.language.equals("CN", ignoreCase = true)) 0 else 1,
            listOf(0 to "简体中文 (CN)", 1 to "English (GB)"),
            note = "开启简体中文后会同时向模型传入国服中文地图/怪物/任务名",
        ) { onChange(config.copy(language = if (it == 0) "CN" else "GB")) }

        Choice(
            "对话风格",
            if (config.chatterMode == "roleplay") 1 else 0,
            listOf(0 to "真人玩家", 1 to "角色扮演"),
            note = "真人玩家：像国服活人队友边打本边聊（短句/黑话/情绪鲜活）；角色扮演：艾泽拉斯原住民口吻",
        ) { onChange(config.copy(chatterMode = if (it == 1) "roleplay" else "normal")) }

        Choice(
            "聊天活跃度",
            when (config.activityLevel) {
                "quiet" -> 0
                "lively" -> 2
                else -> 1
            },
            listOf(0 to "安静省流", 1 to "标准真人", 2 to "话痨热闹"),
            note = "一键联动轮询即时性、表情频率与闲聊触发概率；你在频道说话始终 0 冷却优先响应",
        ) {
            onChange(
                config.copy(
                    activityLevel = when (it) {
                        0 -> "quiet"
                        2 -> "lively"
                        else -> "standard"
                    },
                ),
            )
        }

        PanelInset {
            Caption("对话频道与触发范围（可按需自由开关）")
            Text(
                "提示：开启综合 / 公会 / 野外闲聊时，建议同时在上方「机器人」中开启「野外随机机器人」（如 20-60 个）与「机器人公会数」（如 3-5 个），频道里才会有大量活人感机器人互相闲聊。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Toggle("小队聊天", "副本/野外组队时的战斗、任务、拾取 Roll 点、吐槽与互动", config.groupChatter) {
            onChange(config.copy(groupChatter = it))
        }
        Toggle("团本聊天", "团队副本 Boss 战喊话、开爆发提醒与士气互动", config.raidChatter) {
            onChange(config.copy(raidChatter = it))
        }
        Toggle("野外 / 附近闲聊 (/say)", "主城与野外路过搭话、围观起哄与随机闲聊", config.proximityChatter) {
            onChange(config.copy(proximityChatter = it))
        }
        Toggle("综合频道聊天", "世界/区域综合频道水友闲聊、晒出货、问任务与回复玩家", config.generalChannel) {
            onChange(config.copy(generalChannel = it))
        }
        Toggle("公会频道聊天", "公会兄弟上线问好、日常唠嗑与副本/PvP 事件互动", config.guildChatter) {
            onChange(config.copy(guildChatter = it))
        }
        Toggle("战场频道聊天", "战歌峡谷、阿拉希盆地、风暴之眼战场喊话与报点", config.bgChatter) {
            onChange(config.copy(bgChatter = it))
        }
        Toggle("长期记忆与人设背景", "记住与你一起通关的副本、Boss、成就和稳定性格", config.memoryAndBackstory) {
            onChange(config.copy(memoryAndBackstory = it))
        }
        Toggle("副本后邮件与 NPC 传闻", "通关副本或完成关键任务后机器人寄信赠礼，友善 NPC 传颂你的事迹", config.lettersAndRumors) {
            onChange(config.copy(lettersAndRumors = it))
        }
    }
}

/** Where bots are and how levels spread around the player: what makes the world feel lived in. */
@Composable
private fun BotWorldCard(bots: PlayerbotsConfig, unparsed: SnapshotStateMap<String, Boolean>, onChange: (PlayerbotsConfig) -> Unit) {
    SettingsCard("身边的机器人") {
        Toggle(
            "跟随玩家等级", "机器人等级向真人玩家所在等级段倾斜",
            bots.dynamicLevelDistribution,
        ) { onChange(bots.copy(dynamicLevelDistribution = it)) }
        FloatSetting(
            "向你的等级靠拢的权重", bots.levelDistributionWeight, PlayerbotsConfig.WEIGHT_RANGE, unparsed,
            note = "1 为轻微；10-15 会让约三分之一的机器人处于你的等级",
        ) { onChange(bots.copy(levelDistributionWeight = it)) }
        FloatSetting(
            "向相邻等级扩散", bots.levelNeighborShare, PlayerbotsConfig.SHARE_RANGE, unparsed,
            note = "相邻等级也获得该倾斜的比例；0.5 = 一半",
        ) { onChange(bots.copy(levelNeighborShare = it)) }
        Toggle(
            "双方阵营都跟随所有玩家等级", "你的等级也会影响敌方机器人等级，便于 PvP",
            bots.levelSyncFactions,
        ) { onChange(bots.copy(levelSyncFactions = it)) }
        Toggle(
            "贴近你的实际等级", "使用 5 级分段而非 10 级，让机器人更接近你的等级",
            bots.narrowLevelBrackets,
        ) { onChange(bots.copy(narrowLevelBrackets = it)) }
        Toggle(
            "所有种族的低级机器人", "让本阵营所有种族的低级机器人来到你的区域，而不只是本地种族",
            bots.anyStartingArea,
        ) { onChange(bots.copy(anyStartingArea = it)) }
        IntSetting(
            "传送间隔下限", bots.teleportMinSeconds / 60, minutes(PlayerbotsConfig.TELEPORT_RANGE),
            "分钟", unparsed, note = "更短可让机器人跟随你跨区域", memoryHeavy = true,
        ) { onChange(bots.copy(teleportMinSeconds = it * 60)) }
        IntSetting(
            "传送间隔上限", bots.teleportMaxSeconds / 60, minutes(PlayerbotsConfig.TELEPORT_RANGE),
            "分钟", unparsed, memoryHeavy = true,
        ) { onChange(bots.copy(teleportMaxSeconds = it * 60)) }
        IntSetting(
            "传送到主城的比例", (bots.cityChance * 100).roundToInt(), PlayerbotsConfig.PERCENT_RANGE, "%",
            unparsed, note = "10 级以上机器人前往银行家的比例，而非任务区域",
        ) { onChange(bots.copy(cityChance = it / 100f)) }
        IntSetting(
            "开始暂停远处机器人的延迟", bots.smartScaleFloorMs, PlayerbotsConfig.UPDATE_MS_RANGE, "毫秒更新耗时",
            unparsed, note = "自适应负载：服务器变慢时暂停远处的空闲机器人",
        ) { onChange(bots.copy(smartScaleFloorMs = it)) }
        IntSetting(
            "暂停全部远处机器人的延迟", bots.smartScaleCeilingMs, PlayerbotsConfig.UPDATE_MS_RANGE, "毫秒更新耗时",
            unparsed, note = "你附近的机器人始终保持活动",
        ) { onChange(bots.copy(smartScaleCeilingMs = it)) }
    }
}

private fun minutes(seconds: IntRange) = (seconds.first / 60)..(seconds.last / 60)

@Composable
private fun RatesCard(world: WorldConfig, unparsed: SnapshotStateMap<String, Boolean>, onChange: (WorldConfig) -> Unit) {
    SettingsCard("倍率") {
        RateSetting("击杀经验", world.xpKill, unparsed) { onChange(world.copy(xpKill = it)) }
        RateSetting("任务经验", world.xpQuest, unparsed) { onChange(world.copy(xpQuest = it)) }
        RateSetting("探索经验", world.xpExplore, unparsed) { onChange(world.copy(xpExplore = it)) }
        RateSetting("休息经验倍率", world.restXp, unparsed) { onChange(world.copy(restXp = it)) }
        RateSetting("物品掉落倍率", world.itemDrop, unparsed, note = "所有品质") { onChange(world.copy(itemDrop = it)) }
        RateSetting("金币掉落倍率", world.moneyDrop, unparsed) { onChange(world.copy(moneyDrop = it)) }
        RateSetting("荣誉倍率", world.honor, unparsed) { onChange(world.copy(honor = it)) }
        RateSetting("声望倍率", world.reputation, unparsed) { onChange(world.copy(reputation = it)) }
        IntSetting(
            "每次技能提升点数", world.skillGain, WorldConfig.SKILL_GAIN_RANGE, "点", unparsed,
            note = "专业技能、武器和防御技能",
        ) { onChange(world.copy(skillGain = it)) }
    }
}

@Composable
private fun WorldCard(world: WorldConfig, unparsed: SnapshotStateMap<String, Boolean>, onChange: (WorldConfig) -> Unit) {
    SettingsCard("世界") {
        IntSetting(
            "玩家最高等级", world.maxPlayerLevel, WorldConfig.LEVEL_RANGE, "级", unparsed,
            note = "80 为巫妖王之怒上限；更高需要自定义客户端数据",
        ) { onChange(world.copy(maxPlayerLevel = it)) }
        IntSetting("初始等级", world.startPlayerLevel, 1..world.maxPlayerLevel, "级", unparsed) {
            onChange(world.copy(startPlayerLevel = it))
        }
        IntSetting("死亡骑士初始等级", world.startHeroicPlayerLevel, 1..world.maxPlayerLevel, "级", unparsed) {
            onChange(world.copy(startHeroicPlayerLevel = it))
        }
        IntSetting("初始金币", world.startGold, WorldConfig.START_GOLD_RANGE, "金币", unparsed) {
            onChange(world.copy(startGold = it))
        }
        Toggle("解锁全部飞行点", "新角色知道双方阵营的所有飞行点", world.allFlightPaths) {
            onChange(world.copy(allFlightPaths = it))
        }
        Choice(
            "瞬间飞行", world.instantFlightPaths,
            listOf(0 to "关闭", 1 to "开启", 2 to "玩家自选"),
        ) { onChange(world.copy(instantFlightPaths = it)) }
        Toggle("忽略副本等级要求", null, world.instanceIgnoreLevel) { onChange(world.copy(instanceIgnoreLevel = it)) }
        Toggle("无需团队即可进入团队副本", null, world.instanceIgnoreRaid) { onChange(world.copy(instanceIgnoreRaid = it)) }
        IntSetting("每日副本重置时间", world.instanceResetHour, 0..23, "时", unparsed) {
            onChange(world.copy(instanceResetHour = it))
        }
        Choice(
            "冬拥湖", world.wintergrasp,
            listOf(1 to "开启", 0 to "仅关闭战斗", 2 to "完全关闭"),
            note = "仅关闭战斗仍会运行该区域；完全关闭最省资源",
            memoryHeavy = true,
        ) { onChange(world.copy(wintergrasp = it)) }
        IntSetting(
            "室外视距", world.visibilityContinents, WorldConfig.VISIBILITY_RANGE, "码", unparsed,
            memoryHeavy = true,
        ) { onChange(world.copy(visibilityContinents = it)) }
        IntSetting(
            "副本内视距", world.visibilityInstances, WorldConfig.VISIBILITY_RANGE, "码", unparsed,
            memoryHeavy = true,
        ) { onChange(world.copy(visibilityInstances = it)) }
    }
}

@Composable
private fun AutoBalanceCard(config: AutoBalanceConfig, unparsed: SnapshotStateMap<String, Boolean>, onChange: (AutoBalanceConfig) -> Unit) {
    SettingsCard("副本缩放") {
        Toggle("缩放副本和团队副本", "mod-autobalance：怪物强度按副本内玩家人数调整", config.enabled) {
            onChange(config.copy(enabled = it))
        }
        if (!config.enabled) return@SettingsCard
        IntSetting(
            "副本最低人数", config.minPlayers, AutoBalanceConfig.PLAYERS_RANGE, "人", unparsed,
            note = "副本难度不会低于这个人数",
        ) { onChange(config.copy(minPlayers = it)) }
        IntSetting(
            "团队副本最低人数", config.minPlayersRaid, AutoBalanceConfig.PLAYERS_RANGE, "人", unparsed,
        ) { onChange(config.copy(minPlayersRaid = it)) }
        IntSetting(
            "额外难度", config.difficultyOffset, AutoBalanceConfig.OFFSET_RANGE, "人", unparsed,
            note = "按额外增加这么多玩家来缩放",
        ) { onChange(config.copy(difficultyOffset = it)) }
        FloatSetting(
            "怪物强度", config.statModifier, AutoBalanceConfig.STAT_RANGE, unparsed,
            note = "1 = 按模块自动计算",
        ) { onChange(config.copy(statModifier = it)) }
        Toggle("缩放怪物等级", "怪物等级与副本内最高等级玩家一致", config.levelScaling) {
            onChange(config.copy(levelScaling = it))
        }
        Toggle("公告缩放变化", "玩家进出时发送消息", config.announcePlayerChanges) {
            onChange(config.copy(announcePlayerChanges = it))
        }
    }
}

@Composable
private fun ProgressionCard(
    config: IndividualProgressionConfig,
    installed: Boolean,
    unparsed: SnapshotStateMap<String, Boolean>,
    onChange: (IndividualProgressionConfig) -> Unit,
) {
    SettingsCard("个人进度") {
        Text(
            "mod-individual-progression：每个角色按经典、燃烧的远征、巫妖王之怒顺序推进内容。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (config.enabled) {
            OutlinedButton(
                onClick = { onChange(config.copy(enabled = false)) },
                modifier = Modifier.fillMaxWidth().focusRing(ButtonDefaults.shape),
            ) { Text("关闭") }
        } else {
            Button(
                onClick = { onChange(config.copy(enabled = true)) },
                modifier = Modifier.fillMaxWidth().focusRing(ButtonDefaults.shape),
            ) { Text("启用") }
        }
        Text(
            if (installed) {
                "已经安装在本服务器上，无法恢复到之前的状态。将它" +
                    "关闭只会停止规则。唯一恢复方法是卸载应用，但这也会删除" +
                    "你的角色和客户端数据。"
            } else {
                "此操作无法撤销。保存后，下次启动服务器时会重写世界数据库来安装它，" +
                    "并且服务器无法恢复到之前的状态。之后关闭" +
                    "只会停止规则。唯一恢复方法是卸载应用，但这也会删除你的" +
                    "角色和客户端数据。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        if (!config.enabled) return@SettingsCard
        IntSetting(
            "最高阶段", config.progressionLimit, IndividualProgressionConfig.LIMIT_RANGE, "阶段", unparsed,
            note = "0 = 无限制，7 = 停在经典，13 = 停在燃烧的远征",
        ) { onChange(config.copy(progressionLimit = it)) }
        IntSetting(
            "起始阶段", config.startingProgression, IndividualProgressionConfig.STAGE_RANGE, "阶段", unparsed,
            note = "0 = 经典，8 = 燃烧的远征，13 = 巫妖王之怒",
        ) { onChange(config.copy(startingProgression = it)) }
        FloatSetting(
            "经典阶段玩家强度", config.vanillaPower, IndividualProgressionConfig.POWER_RANGE, unparsed,
            note = "1 = 不修改；模块建议 0.5-0.6",
        ) { onChange(config.copy(vanillaPower = it)) }
        FloatSetting(
            "燃烧的远征阶段玩家强度", config.tbcPower, IndividualProgressionConfig.POWER_RANGE, unparsed,
            note = "1 = 不修改",
        ) { onChange(config.copy(tbcPower = it)) }
        Toggle("只调整机器人", "在副本和团队副本中，强度设置只影响机器人，不影响玩家", config.botOnlyAdjustments) {
            onChange(config.copy(botOnlyAdjustments = it))
        }
        Toggle("仅与相同阶段的玩家组队", null, config.enforceGroupRules) { onChange(config.copy(enforceGroupRules = it)) }
        Toggle("关闭随机副本查找器", null, config.disableRandomDungeonFinder) {
            onChange(config.copy(disableRandomDungeonFinder = it))
        }
        Toggle("隐藏任务标记", "在物体和怪物上隐藏，类似经典旧世", config.hideQuestMarkers) {
            onChange(config.copy(hideQuestMarkers = it))
        }
    }
}

@Composable
private fun IntSetting(
    label: String,
    value: Int,
    range: IntRange,
    unit: String,
    unparsed: SnapshotStateMap<String, Boolean>,
    note: String? = null,
    memoryHeavy: Boolean = false,
    onChange: (Int) -> Unit,
) = NumberSetting(
    label, value.toString(), "${range.first}-${range.last} $unit", KeyboardType.Number, unparsed, note, memoryHeavy,
    parse = { text -> text.trim().toIntOrNull()?.takeIf { it in range } },
    onChange = onChange,
)

/** Multipliers; 1 is blizzlike. */
@Composable
private fun RateSetting(
    label: String,
    value: Float,
    unparsed: SnapshotStateMap<String, Boolean>,
    note: String? = null,
    onChange: (Float) -> Unit,
) {
    val range = WorldConfig.RATE_RANGE
    NumberSetting(
        label, rate(value), "x${rate(range.start)}-x${rate(range.endInclusive)}，1 = 正常",
        KeyboardType.Decimal, unparsed, note, memoryHeavy = false,
        parse = { text -> text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in range } },
        onChange = onChange,
    )
}

/** A decimal value within [range]. */
@Composable
private fun FloatSetting(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unparsed: SnapshotStateMap<String, Boolean>,
    note: String? = null,
    onChange: (Float) -> Unit,
) = NumberSetting(
    label, rate(value), "${rate(range.start)}-${rate(range.endInclusive)}", KeyboardType.Decimal, unparsed, note,
    memoryHeavy = false,
    parse = { text -> text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in range } },
    onChange = onChange,
)

/**
 * A text field that pushes only parsed, in-range values to [onChange]; anything else is
 * flagged in [unparsed] so the screen can hold back saving. Range errors that span fields
 * (min above max) come from the model instead.
 */
@Composable
private fun <T> NumberSetting(
    label: String,
    initial: String,
    rangeText: String,
    keyboard: KeyboardType,
    unparsed: SnapshotStateMap<String, Boolean>,
    note: String?,
    memoryHeavy: Boolean,
    parse: (String) -> T?,
    onChange: (T) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val invalid = parse(text) == null
    ControllerTextField(
        value = text,
        onValueChange = {
            text = it
            val parsed = parse(it)
            unparsed[label] = parsed == null
            if (parsed != null) onChange(parsed)
        },
        label = label,
        isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        supportingText = {
            Column {
                Text(if (invalid) "必须为 $rangeText" else rangeText)
                note?.let { Text(it) }
                if (memoryHeavy) MemoryHeavy()
            }
        },
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

@Composable
private fun Toggle(label: String, note: String?, checked: Boolean, memoryHeavy: Boolean = false, onChange: (Boolean) -> Unit) {
    SwitchRow(label, note, checked, extra = if (memoryHeavy) ({ MemoryHeavy() }) else null, onChange = onChange)
}

@Composable
private fun Choice(
    label: String,
    value: Int,
    options: List<Pair<Int, String>>,
    note: String? = null,
    memoryHeavy: Boolean = false,
    onChange: (Int) -> Unit,
) {
    PanelInset {
        Column { Label(label, note, memoryHeavy) }
        // Equal heights when a long label wraps.
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            options.forEachIndexed { index, (option, name) ->
                val shape = SegmentedButtonDefaults.itemShape(index, options.size)
                SegmentedButton(
                    selected = value == option,
                    onClick = { onChange(option) },
                    shape = shape,
                    label = { Text(name, textAlign = TextAlign.Center) },
                    modifier = Modifier
                        .fillMaxHeight()
                        .focusRing(shape, outset = 0.dp),
                )
            }
        }
    }
}

@Composable
private fun Label(label: String, note: String?, memoryHeavy: Boolean) {
    Text(label, style = MaterialTheme.typography.bodyLarge)
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (memoryHeavy) MemoryHeavy()
}

@Composable
private fun MemoryHeavy() {
    Text("高内存占用", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium)
}

/** Cards of [SwitchRow]s and fields; fields, labels and chips pad themselves to line up. */
@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Panel(title, contentPadding = RowPanelPadding) { content() }
}

private fun rate(value: Float) = if (value % 1f == 0f) value.toLong().toString() else value.toString()
