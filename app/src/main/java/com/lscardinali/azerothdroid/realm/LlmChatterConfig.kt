package com.lscardinali.azerothdroid.realm

import java.net.URI

/**
 * mod-llm-chatter: AI-powered conversations for mod-playerbots, backed by the bundled
 * Termux Python bridge. Compiled into worldserver, off by default until enabled.
 *
 * Defaults target authentic Chinese WoW 3.3.5a real-player chat (`normal` mode, `CN`
 * language, `standard` lively pacing) with party, raid, proximity (/say), General, Guild,
 * and memory enabled — every channel stays independently toggleable in Settings.
 */
data class LlmChatterConfig(
    val enabled: Boolean = false,
    /** Provider key understood by mod-llm-chatter: openai_compatible, google, openrouter, openai, anthropic, ollama. */
    val provider: String = DEFAULT_PROVIDER,
    /** Endpoint URL for openai_compatible / ollama / google / openrouter. */
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    /** Two-letter language code: CN (Simplified Chinese) or GB (English). */
    val language: String = DEFAULT_LANGUAGE,
    /** Personality mode: "normal" (real WoW player) or "roleplay" (in-world Azeroth character). */
    val chatterMode: String = DEFAULT_CHATTER_MODE,
    /** Pacing & trigger density preset: "quiet", "standard", or "lively". */
    val activityLevel: String = DEFAULT_ACTIVITY_LEVEL,
    /** Party chat reactions, quests, loot rolls, wipes and banter (GroupChatter). */
    val groupChatter: Boolean = true,
    /** Raid dialogue, callouts and morale (RaidChatter). */
    val raidChatter: Boolean = true,
    /** Nearby /say chatter in towns, open world and instances (ProximityChatter). */
    val proximityChatter: Boolean = true,
    /** Ambient General channel chatter and player replies (GeneralChannel). */
    val generalChannel: Boolean = true,
    /** Guild chat login greetings, banter and event reactions (GuildChatter). */
    val guildChatter: Boolean = true,
    /** Battleground callouts (BGChatter). */
    val bgChatter: Boolean = false,
    /** Persistent bot memories and generated backstories. */
    val memoryAndBackstory: Boolean = true,
    /** Post-dungeon/quest mail gifts and friendly NPC rumors. */
    val lettersAndRumors: Boolean = false,
) {
    fun overrides(): Map<String, String> = buildMap {
        val cleanProvider = sanitize(provider).lowercase().ifEmpty { DEFAULT_PROVIDER }
        val cleanBaseUrl = sanitize(baseUrl)
        val cleanApiKey = sanitize(apiKey)
        val cleanModel = sanitize(model)
        val cleanLang = sanitize(language).uppercase().ifEmpty { DEFAULT_LANGUAGE }
        val cleanMode = sanitize(chatterMode).lowercase().takeIf { it in CHATTER_MODES } ?: DEFAULT_CHATTER_MODE
        val cleanActivity = sanitize(activityLevel).lowercase().takeIf { it in ACTIVITY_LEVELS } ?: DEFAULT_ACTIVITY_LEVEL

        put(ENABLE, flag(enabled))
        put(CHATTER_MODE, cleanMode)
        put(PROVIDER, cleanProvider)
        put(MODEL, cleanModel)
        put(LANGUAGE, cleanLang)
        // Structured output requires jsonschema/rpds-py and stricter models; keep off on phone.
        put(STRUCTURED_OUTPUT, "0")
        // Short punchy real-player lines respond faster and avoid AI essay phrasing.
        val conciseCn = cleanLang == "CN" && cleanMode == "normal"
        put(MAX_TOKENS, if (conciseCn) "160" else "240")
        put(CONVERSATION_MAX_TOKENS, if (conciseCn) "380" else "520")
        put(PROXIMITY_MAX_TOKENS, if (cleanLang == "CN") "180" else "120")

        when (cleanProvider) {
            "openai_compatible" -> {
                put(OPENAI_COMPAT_BASE_URL, cleanBaseUrl)
                put(OPENAI_COMPAT_API_KEY, cleanApiKey)
            }
            "google" -> {
                put(GOOGLE_API_KEY, cleanApiKey)
                if (cleanBaseUrl.isNotEmpty()) put(GOOGLE_BASE_URL, cleanBaseUrl)
            }
            "openrouter" -> {
                put(OPENROUTER_API_KEY, cleanApiKey)
                if (cleanBaseUrl.isNotEmpty()) put(OPENROUTER_BASE_URL, cleanBaseUrl)
            }
            "openai" -> put(OPENAI_API_KEY, cleanApiKey)
            "anthropic" -> put(ANTHROPIC_API_KEY, cleanApiKey)
            "ollama" -> put(OLLAMA_BASE_URL, cleanBaseUrl)
        }

        // Channel master toggles
        put(GROUP_ENABLE, flag(groupChatter))
        put(RAID_ENABLE, flag(raidChatter))
        put(PROXIMITY_ENABLE, flag(proximityChatter))
        put(GENERAL_ENABLE, flag(generalChannel))
        put(GENERAL_PLAYER_REPLY, flag(generalChannel))
        put(GENERAL_LOOT_ENABLE, flag(generalChannel))
        put(GUILD_ENABLE, flag(guildChatter))
        put(GUILD_PLAYER_REPLIES, flag(guildChatter))
        put(GUILD_LOGIN_GREETING, flag(guildChatter))
        put(GUILD_MEET_GREETING, flag(guildChatter))
        put(BG_ENABLE, flag(bgChatter))
        put(MEMORY_ENABLE, flag(memoryAndBackstory))
        put(BACKSTORY_ENABLE, flag(memoryAndBackstory))
        put(LETTERS_ENABLE, flag(lettersAndRumors))
        put(RUMORS_ENABLE, flag(lettersAndRumors))

        // Real-time responsiveness: always prioritize live player speech and fast active polling.
        put(BRIDGE_MAX_CONCURRENT, "5")
        put(PRIORITY_ENABLE, "1")
        put(PRIORITY_YIELD, "1")
        put(GROUP_PLAYER_MSG_COOLDOWN, "0")
        put(GROUP_EMOTE_REACT_DELAY, "1")
        put(GROUP_LOOT_PURPLE, "100")
        put(GROUP_WIPE_CHANCE, "100")

        // Activity-level pacing, emotional expressiveness, and ambient/channel frequencies.
        // Note: BRIDGE_POLL is parsed with int() by mod-llm-chatter (idle polling seconds);
        // sub-second responsiveness while players are online uses BRIDGE_ACTIVE_POLL (float).
        when (cleanActivity) {
            "quiet" -> {
                put(BRIDGE_POLL, "2")
                put(BRIDGE_ACTIVE_POLL, "0.25")
                put(CONVERSATION_PACING, "1.15")
                put(ACTION_CHANCE, "10")
                put(EMOTE_CHANCE, "18")
                put(GROUP_PLAYER_CONV_CHANCE, "30")
                put(GROUP_PLAYER_SECOND_BOT_CHANCE, "20")
                put(GROUP_FOLLOWUP_MIN, "3")
                put(GROUP_FOLLOWUP_MAX, "6")
                put(GROUP_IDLE_INTERVAL, "45")
                put(GROUP_IDLE_CHANCE, "10")
                put(GROUP_IDLE_BOSS_CHANCE, "35")
                put(GROUP_BOT_QUESTION_CHANCE, "3")
                put(GROUP_BOT_QUESTION_COOLDOWN, "600")
                put(GROUP_KILL_CHANCE, "10")
                put(GROUP_KILL_COOLDOWN, "150")
                put(GROUP_LOOT_GREEN, "10")
                put(GROUP_LOOT_BLUE, "45")
                put(GROUP_CORPSE_RUN_CHANCE, "60")
                put(GROUP_QUEST_ACCEPT_CHANCE, "30")
                put(GROUP_QUEST_OBJ_CHANCE, "25")
                put(GROUP_QUEST_COMPLETE_CHANCE, "35")
                put(RAID_BATTLE_CRY_CHANCE, "50")
                put(RAID_IDLE_CHANCE, "15")
                put(PROXIMITY_SCAN_INTERVAL, "40")
                put(PROXIMITY_OUTDOOR_SCAN_INTERVAL, "40")
                put(PROXIMITY_CHANCE, "20")
                put(PROXIMITY_OUTDOOR_CHANCE, "20")
                put(PROXIMITY_CONV_CHANCE, "30")
                put(TRIGGER_INTERVAL, "45")
                put(TRIGGER_CHANCE, "12")
                put(CONVERSATION_CHANCE, "35")
                put(LOCATION_TOPICS_CHANCE, "25")
                put(GUILD_SUBZONE_TOPIC_CHANCE, "8")
                put(GUILD_ZONE_TOPIC_CHANCE, "8")
            }
            "lively" -> {
                put(BRIDGE_POLL, "1")
                put(BRIDGE_ACTIVE_POLL, "0.1")
                put(CONVERSATION_PACING, "0.65")
                put(ACTION_CHANCE, "22")
                put(EMOTE_CHANCE, "38")
                put(GROUP_PLAYER_CONV_CHANCE, "65")
                put(GROUP_PLAYER_SECOND_BOT_CHANCE, "55")
                put(GROUP_FOLLOWUP_MIN, "2")
                put(GROUP_FOLLOWUP_MAX, "3")
                put(GROUP_IDLE_INTERVAL, "18")
                put(GROUP_IDLE_CHANCE, "32")
                put(GROUP_IDLE_BOSS_CHANCE, "70")
                put(GROUP_BOT_QUESTION_CHANCE, "16")
                put(GROUP_BOT_QUESTION_COOLDOWN, "210")
                put(GROUP_KILL_CHANCE, "28")
                put(GROUP_KILL_COOLDOWN, "60")
                put(GROUP_LOOT_GREEN, "35")
                put(GROUP_LOOT_BLUE, "80")
                put(GROUP_CORPSE_RUN_CHANCE, "95")
                put(GROUP_QUEST_ACCEPT_CHANCE, "65")
                put(GROUP_QUEST_OBJ_CHANCE, "60")
                put(GROUP_QUEST_COMPLETE_CHANCE, "70")
                put(RAID_BATTLE_CRY_CHANCE, "85")
                put(RAID_IDLE_CHANCE, "45")
                put(PROXIMITY_SCAN_INTERVAL, "15")
                put(PROXIMITY_OUTDOOR_SCAN_INTERVAL, "15")
                put(PROXIMITY_CHANCE, "55")
                put(PROXIMITY_OUTDOOR_CHANCE, "55")
                put(PROXIMITY_CONV_CHANCE, "65")
                put(TRIGGER_INTERVAL, "18")
                put(TRIGGER_CHANCE, "38")
                put(CONVERSATION_CHANCE, "70")
                put(LOCATION_TOPICS_CHANCE, "60")
                put(GUILD_SUBZONE_TOPIC_CHANCE, "24")
                put(GUILD_ZONE_TOPIC_CHANCE, "24")
            }
            else -> {
                // "standard": natural lively CN WoW player pacing with vivid emotional reactions.
                put(BRIDGE_POLL, "1")
                put(BRIDGE_ACTIVE_POLL, "0.15")
                put(CONVERSATION_PACING, "0.85")
                put(ACTION_CHANCE, "15")
                put(EMOTE_CHANCE, "28")
                put(GROUP_PLAYER_CONV_CHANCE, "50")
                put(GROUP_PLAYER_SECOND_BOT_CHANCE, "40")
                put(GROUP_FOLLOWUP_MIN, "2")
                put(GROUP_FOLLOWUP_MAX, "4")
                put(GROUP_IDLE_INTERVAL, "25")
                put(GROUP_IDLE_CHANCE, "22")
                put(GROUP_IDLE_BOSS_CHANCE, "55")
                put(GROUP_BOT_QUESTION_CHANCE, "10")
                put(GROUP_BOT_QUESTION_COOLDOWN, "300")
                put(GROUP_KILL_CHANCE, "20")
                put(GROUP_KILL_COOLDOWN, "90")
                put(GROUP_LOOT_GREEN, "25")
                put(GROUP_LOOT_BLUE, "70")
                put(GROUP_CORPSE_RUN_CHANCE, "85")
                put(GROUP_QUEST_ACCEPT_CHANCE, "50")
                put(GROUP_QUEST_OBJ_CHANCE, "45")
                put(GROUP_QUEST_COMPLETE_CHANCE, "55")
                put(RAID_BATTLE_CRY_CHANCE, "75")
                put(RAID_IDLE_CHANCE, "35")
                put(PROXIMITY_SCAN_INTERVAL, "20")
                put(PROXIMITY_OUTDOOR_SCAN_INTERVAL, "20")
                put(PROXIMITY_CHANCE, "40")
                put(PROXIMITY_OUTDOOR_CHANCE, "40")
                put(PROXIMITY_CONV_CHANCE, "50")
                put(TRIGGER_INTERVAL, "25")
                put(TRIGGER_CHANCE, "25")
                put(CONVERSATION_CHANCE, "55")
                put(LOCATION_TOPICS_CHANCE, "45")
                put(GUILD_SUBZONE_TOPIC_CHANCE, "15")
                put(GUILD_ZONE_TOPIC_CHANCE, "15")
            }
        }
    }

    fun errors(): List<String> = buildList {
        if (!enabled) return@buildList
        val cleanProvider = sanitize(provider).lowercase()
        if (cleanProvider !in PROVIDERS) add("$PROVIDER 必须是 ${PROVIDERS.joinToString(", ")}")
        if (sanitize(model).isEmpty()) add("$MODEL 不能为空")
        val cleanUrl = sanitize(baseUrl)
        if (cleanProvider in URL_PROVIDERS) {
            if (cleanUrl.isEmpty()) {
                add("接口地址（Base URL）不能为空")
            } else if (!isValidHttpUrl(cleanUrl)) {
                add("接口地址必须以 http:// 或 https:// 开头且包含有效主机名")
            }
        }
        val cleanKey = sanitize(apiKey)
        val localEndpoint = cleanProvider == "ollama" || (cleanProvider == "openai_compatible" && isLocalUrl(cleanUrl))
        if (!localEndpoint && cleanKey.isEmpty()) {
            add("启用 AI 对话需要填写 API Key（本地 Ollama / 局域网接口可留空）")
        }
    }

    data class ProviderPreset(
        val id: String,
        val label: String,
        val note: String,
        val provider: String,
        val baseUrl: String,
        val model: String,
    )

    companion object {
        const val ENABLE = "LLMChatter.Enable"
        const val CHATTER_MODE = "LLMChatter.ChatterMode"
        const val PROVIDER = "LLMChatter.Provider"
        const val MODEL = "LLMChatter.Model"
        const val LANGUAGE = "LLMChatter.Language"
        const val STRUCTURED_OUTPUT = "LLMChatter.StructuredOutput.Enable"
        const val MAX_TOKENS = "LLMChatter.MaxTokens"
        const val CONVERSATION_MAX_TOKENS = "LLMChatter.ConversationMaxTokens"
        const val CONVERSATION_PACING = "LLMChatter.ConversationPacing"
        const val ACTION_CHANCE = "LLMChatter.ActionChance"
        const val EMOTE_CHANCE = "LLMChatter.EmoteChance"
        const val PROXIMITY_MAX_TOKENS = "LLMChatter.ProximityChatter.MaxTokensPerLine"

        const val BRIDGE_POLL = "LLMChatter.Bridge.PollIntervalSeconds"
        const val BRIDGE_ACTIVE_POLL = "LLMChatter.Bridge.ActivePollIntervalSeconds"
        const val BRIDGE_MAX_CONCURRENT = "LLMChatter.Bridge.MaxConcurrent"
        const val PRIORITY_ENABLE = "LLMChatter.PrioritySystem.Enable"
        const val PRIORITY_YIELD = "LLMChatter.PrioritySystem.BridgeYieldEnable"

        const val OPENAI_COMPAT_BASE_URL = "LLMChatter.OpenAICompatible.BaseUrl"
        const val OPENAI_COMPAT_API_KEY = "LLMChatter.OpenAICompatible.ApiKey"
        const val GOOGLE_API_KEY = "LLMChatter.Google.ApiKey"
        const val GOOGLE_BASE_URL = "LLMChatter.Google.BaseUrl"
        const val OPENROUTER_API_KEY = "LLMChatter.OpenRouter.ApiKey"
        const val OPENROUTER_BASE_URL = "LLMChatter.OpenRouter.BaseUrl"
        const val OPENAI_API_KEY = "LLMChatter.OpenAI.ApiKey"
        const val ANTHROPIC_API_KEY = "LLMChatter.Anthropic.ApiKey"
        const val OLLAMA_BASE_URL = "LLMChatter.Ollama.BaseUrl"

        const val GROUP_ENABLE = "LLMChatter.GroupChatter.Enable"
        const val GROUP_PLAYER_MSG_COOLDOWN = "LLMChatter.GroupChatter.PlayerMsgCooldown"
        const val GROUP_PLAYER_CONV_CHANCE = "LLMChatter.GroupChatter.PlayerMsgConversationChance"
        const val GROUP_PLAYER_SECOND_BOT_CHANCE = "LLMChatter.GroupChatter.PlayerMsgSecondBotChance"
        const val GROUP_FOLLOWUP_MIN = "LLMChatter.GroupChatter.FollowUpDelayMinSeconds"
        const val GROUP_FOLLOWUP_MAX = "LLMChatter.GroupChatter.FollowUpDelayMaxSeconds"
        const val GROUP_EMOTE_REACT_DELAY = "LLMChatter.GroupChatter.EmoteReactDelay"
        const val GROUP_IDLE_INTERVAL = "LLMChatter.GroupChatter.IdleCheckInterval"
        const val GROUP_IDLE_CHANCE = "LLMChatter.GroupChatter.IdleChance"
        const val GROUP_IDLE_BOSS_CHANCE = "LLMChatter.GroupChatter.IdleBossContextChance"
        const val GROUP_BOT_QUESTION_CHANCE = "LLMChatter.GroupChatter.BotQuestionChance"
        const val GROUP_BOT_QUESTION_COOLDOWN = "LLMChatter.GroupChatter.BotQuestionCooldown"
        const val GROUP_KILL_CHANCE = "LLMChatter.GroupChatter.KillChanceNormal"
        const val GROUP_KILL_COOLDOWN = "LLMChatter.GroupChatter.KillCooldown"
        const val GROUP_LOOT_GREEN = "LLMChatter.GroupChatter.LootChanceGreen"
        const val GROUP_LOOT_BLUE = "LLMChatter.GroupChatter.LootChanceBlue"
        const val GROUP_LOOT_PURPLE = "LLMChatter.GroupChatter.LootChancePurple"
        const val GROUP_WIPE_CHANCE = "LLMChatter.GroupChatter.WipeChance"
        const val GROUP_CORPSE_RUN_CHANCE = "LLMChatter.GroupChatter.CorpseRunChance"
        const val GROUP_QUEST_ACCEPT_CHANCE = "LLMChatter.GroupChatter.QuestAcceptChance"
        const val GROUP_QUEST_OBJ_CHANCE = "LLMChatter.GroupChatter.QuestObjectiveChance"
        const val GROUP_QUEST_COMPLETE_CHANCE = "LLMChatter.GroupChatter.QuestCompleteChance"

        const val RAID_ENABLE = "LLMChatter.RaidChatter.Enable"
        const val RAID_BATTLE_CRY_CHANCE = "LLMChatter.RaidChatter.BattleCryChance"
        const val RAID_IDLE_CHANCE = "LLMChatter.RaidChatter.IdleChance"

        const val PROXIMITY_ENABLE = "LLMChatter.ProximityChatter.Enable"
        const val PROXIMITY_SCAN_INTERVAL = "LLMChatter.ProximityChatter.ScanIntervalSeconds"
        const val PROXIMITY_OUTDOOR_SCAN_INTERVAL = "LLMChatter.ProximityChatter.OutdoorScanIntervalSeconds"
        const val PROXIMITY_CHANCE = "LLMChatter.ProximityChatter.Chance"
        const val PROXIMITY_OUTDOOR_CHANCE = "LLMChatter.ProximityChatter.OutdoorChance"
        const val PROXIMITY_CONV_CHANCE = "LLMChatter.ProximityChatter.ConversationChance"

        const val GENERAL_ENABLE = "LLMChatter.GeneralChannel.Enable"
        const val GENERAL_PLAYER_REPLY = "LLMChatter.GeneralChat.PlayerReplyEnable"
        const val GENERAL_LOOT_ENABLE = "LLMChatter.GeneralLoot.Enable"
        const val TRIGGER_INTERVAL = "LLMChatter.TriggerIntervalSeconds"
        const val TRIGGER_CHANCE = "LLMChatter.TriggerChance"
        const val CONVERSATION_CHANCE = "LLMChatter.ConversationChance"
        const val LOCATION_TOPICS_CHANCE = "LLMChatter.LocationTopics.Chance"

        const val GUILD_ENABLE = "LLMChatter.GuildChatter.Enable"
        const val GUILD_PLAYER_REPLIES = "LLMChatter.GuildChatter.PlayerReplies.Enable"
        const val GUILD_LOGIN_GREETING = "LLMChatter.GuildChatter.LoginGreeting.Enable"
        const val GUILD_MEET_GREETING = "LLMChatter.GuildChatter.MeetGreeting.Enable"
        const val GUILD_SUBZONE_TOPIC_CHANCE = "LLMChatter.GuildChatter.SubzoneTopicChance"
        const val GUILD_ZONE_TOPIC_CHANCE = "LLMChatter.GuildChatter.ZoneTopicChance"

        const val BG_ENABLE = "LLMChatter.BGChatter.Enable"
        const val MEMORY_ENABLE = "LLMChatter.Memory.Enable"
        const val BACKSTORY_ENABLE = "LLMChatter.Backstory.Enable"
        const val LETTERS_ENABLE = "LLMChatter.Letters.Enable"
        const val RUMORS_ENABLE = "LLMChatter.Rumors.Enable"

        /** DataStore preference keys for unified UI fields. */
        const val PREF_BASE_URL = "LLMChatter.Ui.BaseUrl"
        const val PREF_API_KEY = "LLMChatter.Ui.ApiKey"
        const val PREF_ACTIVITY_LEVEL = "LLMChatter.Ui.ActivityLevel"

        val PROVIDERS = setOf("openai_compatible", "google", "openrouter", "openai", "anthropic", "ollama")
        val CHATTER_MODES = setOf("normal", "roleplay")
        val ACTIVITY_LEVELS = setOf("quiet", "standard", "lively")
        private val URL_PROVIDERS = setOf("openai_compatible", "ollama")

        val PRESETS = listOf(
            ProviderPreset(
                id = "siliconflow",
                label = "硅基流动(免费)",
                note = "国内直连，Qwen2.5-7B 等开源模型常态免费",
                provider = "openai_compatible",
                baseUrl = "https://api.siliconflow.cn/v1",
                model = "Qwen/Qwen2.5-7B-Instruct",
            ),
            ProviderPreset(
                id = "bigmodel",
                label = "智谱GLM(免费)",
                note = "国内直连，glm-4-flash 轻量免费且中文自然",
                provider = "openai_compatible",
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                model = "glm-4-flash",
            ),
            ProviderPreset(
                id = "modelscope",
                label = "魔搭(免费)",
                note = "国内直连，每日免费调用 Qwen3-32B / DeepSeek",
                provider = "openai_compatible",
                baseUrl = "https://api-inference.modelscope.cn/v1",
                model = "Qwen/Qwen3-32B",
            ),
            ProviderPreset(
                id = "deepseek",
                label = "DeepSeek",
                note = "国内直连，低价高中文扮演质量",
                provider = "openai_compatible",
                baseUrl = "https://api.deepseek.com/v1",
                model = "deepseek-chat",
            ),
            ProviderPreset(
                id = "gemini",
                label = "Gemini(免费)",
                note = "需外网环境，gemini-2.5-flash 免费额度高",
                provider = "google",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/",
                model = "gemini-2.5-flash",
            ),
            ProviderPreset(
                id = "ollama",
                label = "局域网Ollama",
                note = "连接同一局域网电脑上运行的 Ollama（无需 Key）",
                provider = "ollama",
                baseUrl = "http://192.168.1.100:11434",
                model = "qwen3:4b",
            ),
        )

        const val DEFAULT_PROVIDER = "openai_compatible"
        const val DEFAULT_BASE_URL = "https://api.siliconflow.cn/v1"
        const val DEFAULT_MODEL = "Qwen/Qwen2.5-7B-Instruct"
        const val DEFAULT_LANGUAGE = "CN"
        const val DEFAULT_CHATTER_MODE = "normal"
        const val DEFAULT_ACTIVITY_LEVEL = "standard"

        val DEFAULT = LlmChatterConfig()

        private fun flag(on: Boolean) = if (on) "1" else "0"

        private fun sanitize(value: String): String =
            value.replace("\r", "").replace("\n", "").trim()

        internal fun isValidHttpUrl(raw: String): Boolean {
            val uri = runCatching { URI(raw) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase()
            return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }

        internal fun isLocalUrl(raw: String): Boolean {
            val host = runCatching { URI(raw).host?.lowercase() }.getOrNull() ?: return false
            return host == "localhost" ||
                host == "127.0.0.1" ||
                host.startsWith("192.168.") ||
                host.startsWith("10.") ||
                host.matches(Regex("""^172\.(1[6-9]|2\d|3[0-1])\..*"""))
        }
    }
}
