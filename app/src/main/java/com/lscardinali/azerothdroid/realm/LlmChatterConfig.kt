package com.lscardinali.azerothdroid.realm

import java.net.URI

/**
 * mod-llm-chatter: AI-powered roleplay conversations for mod-playerbots, backed by the
 * bundled Termux Python bridge. Compiled into worldserver, off by default until enabled.
 *
 * All channels (party, raid, proximity/world, general, guild, battlegrounds, letters/rumors)
 * are individually toggleable; defaults match the local dungeon-only realm (party + raid +
 * memory on; world/general/guild/BG/letters off) and Simplified Chinese (`CN`) output.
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
    /** Party chat reactions and banter (GroupChatter). */
    val groupChatter: Boolean = true,
    /** Raid dialogue and morale (RaidChatter). */
    val raidChatter: Boolean = true,
    /** Nearby /say chatter in the open world and instances (ProximityChatter). */
    val proximityChatter: Boolean = false,
    /** Ambient General channel chatter (GeneralChannel). */
    val generalChannel: Boolean = false,
    /** Guild chat greetings and conversations (GuildChatter). */
    val guildChatter: Boolean = false,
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

        put(ENABLE, flag(enabled))
        put(PROVIDER, cleanProvider)
        put(MODEL, cleanModel)
        put(LANGUAGE, cleanLang)
        // Structured output requires jsonschema/rpds-py and stricter models; keep off on phone.
        put(STRUCTURED_OUTPUT, "0")
        // Chinese tokenizes ~3x larger than English; give proximity replies room when CN is active.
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

        put(GROUP_ENABLE, flag(groupChatter))
        put(RAID_ENABLE, flag(raidChatter))
        put(PROXIMITY_ENABLE, flag(proximityChatter))
        put(GENERAL_ENABLE, flag(generalChannel))
        put(GUILD_ENABLE, flag(guildChatter))
        put(BG_ENABLE, flag(bgChatter))
        put(MEMORY_ENABLE, flag(memoryAndBackstory))
        put(BACKSTORY_ENABLE, flag(memoryAndBackstory))
        put(LETTERS_ENABLE, flag(lettersAndRumors))
        put(RUMORS_ENABLE, flag(lettersAndRumors))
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
        const val PROVIDER = "LLMChatter.Provider"
        const val MODEL = "LLMChatter.Model"
        const val LANGUAGE = "LLMChatter.Language"
        const val STRUCTURED_OUTPUT = "LLMChatter.StructuredOutput.Enable"
        const val PROXIMITY_MAX_TOKENS = "LLMChatter.ProximityChatter.MaxTokensPerLine"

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
        const val RAID_ENABLE = "LLMChatter.RaidChatter.Enable"
        const val PROXIMITY_ENABLE = "LLMChatter.ProximityChatter.Enable"
        const val GENERAL_ENABLE = "LLMChatter.GeneralChannel.Enable"
        const val GUILD_ENABLE = "LLMChatter.GuildChatter.Enable"
        const val BG_ENABLE = "LLMChatter.BGChatter.Enable"
        const val MEMORY_ENABLE = "LLMChatter.Memory.Enable"
        const val BACKSTORY_ENABLE = "LLMChatter.Backstory.Enable"
        const val LETTERS_ENABLE = "LLMChatter.Letters.Enable"
        const val RUMORS_ENABLE = "LLMChatter.Rumors.Enable"

        /** DataStore preference keys for unified baseUrl / apiKey fields. */
        const val PREF_BASE_URL = "LLMChatter.Ui.BaseUrl"
        const val PREF_API_KEY = "LLMChatter.Ui.ApiKey"

        val PROVIDERS = setOf("openai_compatible", "google", "openrouter", "openai", "anthropic", "ollama")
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
