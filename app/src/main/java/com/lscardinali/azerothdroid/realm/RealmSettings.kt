package com.lscardinali.azerothdroid.realm

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/** Everything the settings screen edits; the world server renders it into its .conf files. */
data class RealmSettings(
    val world: WorldConfig = WorldConfig.DEFAULT,
    val bots: PlayerbotsConfig = PlayerbotsConfig.MODEST,
    val autoBalance: AutoBalanceConfig = AutoBalanceConfig.DEFAULT,
    val progression: IndividualProgressionConfig = IndividualProgressionConfig.DEFAULT,
    val llmChatter: LlmChatterConfig = LlmChatterConfig.DEFAULT,
) {
    fun errors(): List<String> =
        world.errors() + bots.errors() + autoBalance.errors() + progression.errors() + llmChatter.errors() + buildList {
            if (bots.maxLevel > world.maxPlayerLevel) {
                add("${PlayerbotsConfig.MAX_LEVEL} must not exceed ${WorldConfig.MAX_PLAYER_LEVEL}")
            }
        }

    companion object {
        val DEFAULT = RealmSettings()
    }
}

private val Context.realmSettings by preferencesDataStore("realm_settings")

/**
 * Persists [RealmSettings] in a Preferences DataStore. Preference names are the conf keys
 * (the first key of a fanned-out family), so a stored value is easy to trace to its line.
 * Only values that differ from the defaults are stored: missing ones read as defaults, so
 * reset is an empty store, and settings added or retuned in later versions take effect for
 * everyone who has not changed them.
 */
class RealmSettingsStore(context: Context) {

    private val store = context.applicationContext.realmSettings

    val settings: Flow<RealmSettings> = store.data.map(::decode)

    suspend fun save(settings: RealmSettings) {
        store.edit { encode(settings, it) }
    }

    /**
     * Blocking read for the realm start, which already runs off the main thread. Falls back
     * to the defaults if the stored values are invalid, so the realm still comes up.
     */
    fun load(): RealmSettings {
        val settings = runBlocking { settings.first() }
        val errors = settings.errors()
        if (errors.isEmpty()) return settings
        Log.w(TAG, "Stored settings invalid, using defaults: $errors")
        return RealmSettings.DEFAULT
    }

    companion object {
        private const val TAG = "RealmSettings"

        fun encode(settings: RealmSettings, prefs: MutablePreferences) {
            prefs.clear()
            fun <T> put(key: Preferences.Key<T>, value: T, default: T) {
                if (value != default) prefs[key] = value
            }
            val w = settings.world
            val dw = WorldConfig.DEFAULT
            with(WorldConfig) {
                put(float(XP_KILL), w.xpKill, dw.xpKill)
                put(float(XP_QUEST), w.xpQuest, dw.xpQuest)
                put(float(XP_EXPLORE), w.xpExplore, dw.xpExplore)
                put(float(REST_XP_KEYS.first()), w.restXp, dw.restXp)
                put(float(ITEM_DROP_KEYS.first()), w.itemDrop, dw.itemDrop)
                put(float(MONEY_DROP), w.moneyDrop, dw.moneyDrop)
                put(float(HONOR), w.honor, dw.honor)
                put(float(REPUTATION), w.reputation, dw.reputation)
                put(int(SKILL_GAIN_KEYS.first()), w.skillGain, dw.skillGain)
                put(int(MAX_PLAYER_LEVEL), w.maxPlayerLevel, dw.maxPlayerLevel)
                put(int(START_PLAYER_LEVEL), w.startPlayerLevel, dw.startPlayerLevel)
                put(int(START_HEROIC_PLAYER_LEVEL), w.startHeroicPlayerLevel, dw.startHeroicPlayerLevel)
                put(int(START_PLAYER_MONEY), w.startGold, dw.startGold)
                put(bool(ALL_FLIGHT_PATHS), w.allFlightPaths, dw.allFlightPaths)
                put(int(INSTANT_FLIGHT_PATHS), w.instantFlightPaths, dw.instantFlightPaths)
                put(bool(INSTANCE_IGNORE_LEVEL), w.instanceIgnoreLevel, dw.instanceIgnoreLevel)
                put(bool(INSTANCE_IGNORE_RAID), w.instanceIgnoreRaid, dw.instanceIgnoreRaid)
                put(int(INSTANCE_RESET_HOUR), w.instanceResetHour, dw.instanceResetHour)
                put(int(WINTERGRASP), w.wintergrasp, dw.wintergrasp)
                put(int(VISIBILITY_CONTINENTS), w.visibilityContinents, dw.visibilityContinents)
                put(int(VISIBILITY_INSTANCES), w.visibilityInstances, dw.visibilityInstances)
            }
            val b = settings.bots
            val db = PlayerbotsConfig.MODEST
            with(PlayerbotsConfig) {
                put(bool(RANDOM_BOT_AUTOLOGIN), b.randomBotsEnabled, db.randomBotsEnabled)
                put(int(MIN_RANDOM_BOTS), b.minRandomBots, db.minRandomBots)
                put(int(MAX_RANDOM_BOTS), b.maxRandomBots, db.maxRandomBots)
                put(int(ACCOUNT_COUNT), b.accountCount, db.accountCount)
                put(int(BOTS_PER_INTERVAL), b.botsPerInterval, db.botsPerInterval)
                put(int(ACTIVE_ALONE), b.activeAlonePercent, db.activeAlonePercent)
                put(int(MIN_LEVEL), b.minLevel, db.minLevel)
                put(int(MAX_LEVEL), b.maxLevel, db.maxLevel)
                put(bool(SYNC_LEVEL), b.syncLevelWithPlayers, db.syncLevelWithPlayers)
                put(bool(CONCENTRATE_IN_PLAYER_ZONE), b.concentrateInPlayerZone, db.concentrateInPlayerZone)
                put(bool(DISABLED_WITHOUT_REAL_PLAYER), b.disabledWithoutRealPlayer, db.disabledWithoutRealPlayer)
                put(stringPreferencesKey(MAPS_KEY), b.maps.sorted().joinToString(","), db.maps.sorted().joinToString(","))
                put(bool(JOIN_BG), b.joinBattlegrounds, db.joinBattlegrounds)
                put(bool(JOIN_LFG), b.joinLfg, db.joinLfg)
                put(int(GUILD_COUNT), b.guilds, db.guilds)
                put(int(ADD_CLASS_ACCOUNTS), b.addClassAccounts, db.addClassAccounts)
                put(int(MAX_ADDED_BOTS), b.maxAddedBots, db.maxAddedBots)
                put(bool(ALT_BOT_AUTOLOGIN), b.altBotAutologin, db.altBotAutologin)
                put(bool(INVITE_PLAYERS), b.invitePlayers, db.invitePlayers)
                put(bool(SUMMON_WHEN_GROUP), b.summonWhenGroup, db.summonWhenGroup)
                put(bool(DYNAMIC_LEVELS), b.dynamicLevelDistribution, db.dynamicLevelDistribution)
                put(float(DYNAMIC_LEVELS_WEIGHT), b.levelDistributionWeight, db.levelDistributionWeight)
                put(int(SMART_SCALE_FLOOR), b.smartScaleFloorMs, db.smartScaleFloorMs)
                put(int(SMART_SCALE_CEILING), b.smartScaleCeilingMs, db.smartScaleCeilingMs)
                put(float(DYNAMIC_LEVELS_NEIGHBORS), b.levelNeighborShare, db.levelNeighborShare)
                put(bool(DYNAMIC_LEVELS_SYNC_FACTIONS), b.levelSyncFactions, db.levelSyncFactions)
                put(int(TELEPORT_MIN), b.teleportMinSeconds, db.teleportMinSeconds)
                put(int(TELEPORT_MAX), b.teleportMaxSeconds, db.teleportMaxSeconds)
                put(float(CITY_CHANCE), b.cityChance, db.cityChance)
                put(bool(NARROW_BRACKETS_KEY), b.narrowLevelBrackets, db.narrowLevelBrackets)
                put(bool(ANY_STARTING_AREA), b.anyStartingArea, db.anyStartingArea)
            }
            val a = settings.autoBalance
            val da = AutoBalanceConfig.DEFAULT
            with(AutoBalanceConfig) {
                put(bool(ENABLE), a.enabled, da.enabled)
                put(int(MIN_PLAYERS), a.minPlayers, da.minPlayers)
                put(int(MIN_PLAYERS_RAID), a.minPlayersRaid, da.minPlayersRaid)
                put(int(DIFFICULTY_OFFSET), a.difficultyOffset, da.difficultyOffset)
                put(float(STAT_MODIFIER_KEYS.first()), a.statModifier, da.statModifier)
                put(bool(LEVEL_SCALING), a.levelScaling, da.levelScaling)
                put(bool(PLAYER_CHANGE_NOTIFY), a.announcePlayerChanges, da.announcePlayerChanges)
            }
            val p = settings.progression
            val dp = IndividualProgressionConfig.DEFAULT
            with(IndividualProgressionConfig) {
                put(bool(ENABLE), p.enabled, dp.enabled)
                put(int(PROGRESSION_LIMIT), p.progressionLimit, dp.progressionLimit)
                put(int(STARTING_PROGRESSION), p.startingProgression, dp.startingProgression)
                put(float(VANILLA_POWER), p.vanillaPower, dp.vanillaPower)
                put(float(TBC_POWER), p.tbcPower, dp.tbcPower)
                put(bool(BOT_ONLY_ADJUSTMENTS), p.botOnlyAdjustments, dp.botOnlyAdjustments)
                put(bool(ENFORCE_GROUP_RULES), p.enforceGroupRules, dp.enforceGroupRules)
                put(bool(DISABLE_RDF), p.disableRandomDungeonFinder, dp.disableRandomDungeonFinder)
                put(bool(DISABLE_QUEST_MARKERS), p.hideQuestMarkers, dp.hideQuestMarkers)
            }
            val l = settings.llmChatter
            val dl = LlmChatterConfig.DEFAULT
            with(LlmChatterConfig) {
                put(bool(ENABLE), l.enabled, dl.enabled)
                put(str(PROVIDER), l.provider, dl.provider)
                put(str(PREF_BASE_URL), l.baseUrl, dl.baseUrl)
                put(str(PREF_API_KEY), l.apiKey, dl.apiKey)
                put(str(MODEL), l.model, dl.model)
                put(str(LANGUAGE), l.language, dl.language)
                put(str(CHATTER_MODE), l.chatterMode, dl.chatterMode)
                put(str(PREF_ACTIVITY_LEVEL), l.activityLevel, dl.activityLevel)
                put(bool(GROUP_ENABLE), l.groupChatter, dl.groupChatter)
                put(bool(RAID_ENABLE), l.raidChatter, dl.raidChatter)
                put(bool(PROXIMITY_ENABLE), l.proximityChatter, dl.proximityChatter)
                put(bool(GENERAL_ENABLE), l.generalChannel, dl.generalChannel)
                put(bool(GUILD_ENABLE), l.guildChatter, dl.guildChatter)
                put(bool(BG_ENABLE), l.bgChatter, dl.bgChatter)
                put(bool(MEMORY_ENABLE), l.memoryAndBackstory, dl.memoryAndBackstory)
                put(bool(LETTERS_ENABLE), l.lettersAndRumors, dl.lettersAndRumors)
            }
        }

        fun decode(prefs: Preferences): RealmSettings {
            val dw = WorldConfig.DEFAULT
            val world = with(WorldConfig) {
                WorldConfig(
                    xpKill = prefs[float(XP_KILL)] ?: dw.xpKill,
                    xpQuest = prefs[float(XP_QUEST)] ?: dw.xpQuest,
                    xpExplore = prefs[float(XP_EXPLORE)] ?: dw.xpExplore,
                    restXp = prefs[float(REST_XP_KEYS.first())] ?: dw.restXp,
                    itemDrop = prefs[float(ITEM_DROP_KEYS.first())] ?: dw.itemDrop,
                    moneyDrop = prefs[float(MONEY_DROP)] ?: dw.moneyDrop,
                    honor = prefs[float(HONOR)] ?: dw.honor,
                    reputation = prefs[float(REPUTATION)] ?: dw.reputation,
                    skillGain = prefs[int(SKILL_GAIN_KEYS.first())] ?: dw.skillGain,
                    maxPlayerLevel = prefs[int(MAX_PLAYER_LEVEL)] ?: dw.maxPlayerLevel,
                    startPlayerLevel = prefs[int(START_PLAYER_LEVEL)] ?: dw.startPlayerLevel,
                    startHeroicPlayerLevel = prefs[int(START_HEROIC_PLAYER_LEVEL)] ?: dw.startHeroicPlayerLevel,
                    startGold = prefs[int(START_PLAYER_MONEY)] ?: dw.startGold,
                    allFlightPaths = prefs[bool(ALL_FLIGHT_PATHS)] ?: dw.allFlightPaths,
                    instantFlightPaths = prefs[int(INSTANT_FLIGHT_PATHS)] ?: dw.instantFlightPaths,
                    instanceIgnoreLevel = prefs[bool(INSTANCE_IGNORE_LEVEL)] ?: dw.instanceIgnoreLevel,
                    instanceIgnoreRaid = prefs[bool(INSTANCE_IGNORE_RAID)] ?: dw.instanceIgnoreRaid,
                    instanceResetHour = prefs[int(INSTANCE_RESET_HOUR)] ?: dw.instanceResetHour,
                    wintergrasp = prefs[int(WINTERGRASP)] ?: dw.wintergrasp,
                    visibilityContinents = prefs[int(VISIBILITY_CONTINENTS)] ?: dw.visibilityContinents,
                    visibilityInstances = prefs[int(VISIBILITY_INSTANCES)] ?: dw.visibilityInstances,
                )
            }
            val db = PlayerbotsConfig.MODEST
            val bots = with(PlayerbotsConfig) {
                PlayerbotsConfig(
                    randomBotsEnabled = prefs[bool(RANDOM_BOT_AUTOLOGIN)] ?: db.randomBotsEnabled,
                    minRandomBots = prefs[int(MIN_RANDOM_BOTS)] ?: db.minRandomBots,
                    maxRandomBots = prefs[int(MAX_RANDOM_BOTS)] ?: db.maxRandomBots,
                    accountCount = prefs[int(ACCOUNT_COUNT)] ?: db.accountCount,
                    botsPerInterval = prefs[int(BOTS_PER_INTERVAL)] ?: db.botsPerInterval,
                    activeAlonePercent = prefs[int(ACTIVE_ALONE)] ?: db.activeAlonePercent,
                    minLevel = prefs[int(MIN_LEVEL)] ?: db.minLevel,
                    maxLevel = prefs[int(MAX_LEVEL)] ?: db.maxLevel,
                    syncLevelWithPlayers = prefs[bool(SYNC_LEVEL)] ?: db.syncLevelWithPlayers,
                    concentrateInPlayerZone = prefs[bool(CONCENTRATE_IN_PLAYER_ZONE)] ?: db.concentrateInPlayerZone,
                    disabledWithoutRealPlayer = prefs[bool(DISABLED_WITHOUT_REAL_PLAYER)] ?: db.disabledWithoutRealPlayer,
                    maps = prefs[stringPreferencesKey(MAPS_KEY)]
                        ?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
                        ?: db.maps,
                    joinBattlegrounds = prefs[bool(JOIN_BG)] ?: db.joinBattlegrounds,
                    joinLfg = prefs[bool(JOIN_LFG)] ?: db.joinLfg,
                    guilds = prefs[int(GUILD_COUNT)] ?: db.guilds,
                    addClassAccounts = prefs[int(ADD_CLASS_ACCOUNTS)] ?: db.addClassAccounts,
                    maxAddedBots = prefs[int(MAX_ADDED_BOTS)] ?: db.maxAddedBots,
                    altBotAutologin = prefs[bool(ALT_BOT_AUTOLOGIN)] ?: db.altBotAutologin,
                    invitePlayers = prefs[bool(INVITE_PLAYERS)] ?: db.invitePlayers,
                    summonWhenGroup = prefs[bool(SUMMON_WHEN_GROUP)] ?: db.summonWhenGroup,
                    dynamicLevelDistribution = prefs[bool(DYNAMIC_LEVELS)] ?: db.dynamicLevelDistribution,
                    levelDistributionWeight = prefs[float(DYNAMIC_LEVELS_WEIGHT)] ?: db.levelDistributionWeight,
                    smartScaleFloorMs = prefs[int(SMART_SCALE_FLOOR)] ?: db.smartScaleFloorMs,
                    smartScaleCeilingMs = prefs[int(SMART_SCALE_CEILING)] ?: db.smartScaleCeilingMs,
                    levelNeighborShare = prefs[float(DYNAMIC_LEVELS_NEIGHBORS)] ?: db.levelNeighborShare,
                    levelSyncFactions = prefs[bool(DYNAMIC_LEVELS_SYNC_FACTIONS)] ?: db.levelSyncFactions,
                    teleportMinSeconds = prefs[int(TELEPORT_MIN)] ?: db.teleportMinSeconds,
                    teleportMaxSeconds = prefs[int(TELEPORT_MAX)] ?: db.teleportMaxSeconds,
                    cityChance = prefs[float(CITY_CHANCE)] ?: db.cityChance,
                    narrowLevelBrackets = prefs[bool(NARROW_BRACKETS_KEY)] ?: db.narrowLevelBrackets,
                    anyStartingArea = prefs[bool(ANY_STARTING_AREA)] ?: db.anyStartingArea,
                )
            }
            val da = AutoBalanceConfig.DEFAULT
            val autoBalance = with(AutoBalanceConfig) {
                AutoBalanceConfig(
                    enabled = prefs[bool(ENABLE)] ?: da.enabled,
                    minPlayers = prefs[int(MIN_PLAYERS)] ?: da.minPlayers,
                    minPlayersRaid = prefs[int(MIN_PLAYERS_RAID)] ?: da.minPlayersRaid,
                    difficultyOffset = prefs[int(DIFFICULTY_OFFSET)] ?: da.difficultyOffset,
                    statModifier = prefs[float(STAT_MODIFIER_KEYS.first())] ?: da.statModifier,
                    levelScaling = prefs[bool(LEVEL_SCALING)] ?: da.levelScaling,
                    announcePlayerChanges = prefs[bool(PLAYER_CHANGE_NOTIFY)] ?: da.announcePlayerChanges,
                )
            }
            val dp = IndividualProgressionConfig.DEFAULT
            val progression = with(IndividualProgressionConfig) {
                IndividualProgressionConfig(
                    enabled = prefs[bool(ENABLE)] ?: dp.enabled,
                    progressionLimit = prefs[int(PROGRESSION_LIMIT)] ?: dp.progressionLimit,
                    startingProgression = prefs[int(STARTING_PROGRESSION)] ?: dp.startingProgression,
                    vanillaPower = prefs[float(VANILLA_POWER)] ?: dp.vanillaPower,
                    tbcPower = prefs[float(TBC_POWER)] ?: dp.tbcPower,
                    botOnlyAdjustments = prefs[bool(BOT_ONLY_ADJUSTMENTS)] ?: dp.botOnlyAdjustments,
                    enforceGroupRules = prefs[bool(ENFORCE_GROUP_RULES)] ?: dp.enforceGroupRules,
                    disableRandomDungeonFinder = prefs[bool(DISABLE_RDF)] ?: dp.disableRandomDungeonFinder,
                    hideQuestMarkers = prefs[bool(DISABLE_QUEST_MARKERS)] ?: dp.hideQuestMarkers,
                )
            }
            val dl = LlmChatterConfig.DEFAULT
            val llmChatter = with(LlmChatterConfig) {
                LlmChatterConfig(
                    enabled = prefs[bool(ENABLE)] ?: dl.enabled,
                    provider = prefs[str(PROVIDER)] ?: dl.provider,
                    baseUrl = prefs[str(PREF_BASE_URL)] ?: dl.baseUrl,
                    apiKey = prefs[str(PREF_API_KEY)] ?: dl.apiKey,
                    model = prefs[str(MODEL)] ?: dl.model,
                    language = prefs[str(LANGUAGE)] ?: dl.language,
                    chatterMode = prefs[str(CHATTER_MODE)] ?: dl.chatterMode,
                    activityLevel = prefs[str(PREF_ACTIVITY_LEVEL)] ?: dl.activityLevel,
                    groupChatter = prefs[bool(GROUP_ENABLE)] ?: dl.groupChatter,
                    raidChatter = prefs[bool(RAID_ENABLE)] ?: dl.raidChatter,
                    proximityChatter = prefs[bool(PROXIMITY_ENABLE)] ?: dl.proximityChatter,
                    generalChannel = prefs[bool(GENERAL_ENABLE)] ?: dl.generalChannel,
                    guildChatter = prefs[bool(GUILD_ENABLE)] ?: dl.guildChatter,
                    bgChatter = prefs[bool(BG_ENABLE)] ?: dl.bgChatter,
                    memoryAndBackstory = prefs[bool(MEMORY_ENABLE)] ?: dl.memoryAndBackstory,
                    lettersAndRumors = prefs[bool(LETTERS_ENABLE)] ?: dl.lettersAndRumors,
                )
            }
            return RealmSettings(world, bots, autoBalance, progression, llmChatter)
        }

        private fun int(key: String) = intPreferencesKey(key)
        private fun float(key: String) = floatPreferencesKey(key)
        private fun bool(key: String) = booleanPreferencesKey(key)
        private fun str(key: String) = stringPreferencesKey(key)
    }
}
