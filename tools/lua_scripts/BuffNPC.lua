print(">>Script: 合剂助手（80级合剂） loading...OK")

-- 定义NPC ID
local BUFF_NPC_ID = 50001

-- 定义消耗物品ID和数量
local COST_ITEM_ID = 60005
local COST_ITEM_COUNT = 0

-- 80级合剂法术ID
local FLASKS = {
    [1]  = 53760, -- 无尽怒气合剂（物理DPS）
    [2]  = 53758, -- 石血合剂（坦克）
    [3]  = 53755  -- 冰霜巨龙合剂（法系/治疗）
}

-- 80级食物"饱食"buff法术ID（鱼肉筵席，按职责区分攻强/法强）
-- 攻强版 57325 = +79攻强 +39耐 +79AP；法强版 57327 = +45法强 +39耐 +45SP
local FOOD_AP = 57325 -- 物理DPS/坦克：攻强版
local FOOD_SP = 57327 -- 法系/治疗：法强版

-- 卡尔亚直接AddAura的通用团队Buff（非祝福类）
local RAID_BUFFS = {
    48470, -- motw 野性印记 Gift of the Wild（德鲁伊）
    43002, -- int 奥术智慧 Arcane Brilliance（法师）
    47440, -- ap 命令怒吼 Commanding Shout（战士，+最大生命值）
    48074, -- spirit 精神祷言 Prayer of Spirit（牧师）
    48162, -- stam 坚韧祷言 Prayer of Fortitude（牧师，耐力）
    48170, -- shd 暗影防护祷言 Prayer of Shadow Protection（牧师）
}

-- 4种圣骑祝福（per-caster互斥：同一施法者同一目标只能1种）
-- 卡尔亚不释放任何祝福（只放合剂+食物+通用buff）；4个临时NPC各放1种祝福
local BLESS_NPCS = {
    [1] = 48934, -- 力量祝福 Greater Blessing of Might
    [2] = 48938, -- 智慧祝福 Greater Blessing of Wisdom
    [3] = 25898, -- 王者祝福 Greater Blessing of Kings（官方原版）
    [4] = 25899, -- 庇护祝福 Greater Blessing of Sanctuary
}

-- 全局状态
local buffingInProgress = false
local playerCooldowns = {}

-- 检查玩家是否在团队中
local function IsPlayerInRaid(player)
    local group = player:GetGroup()
    if not group then return false end
    
    -- 检查是否是团队（而不是小队）
    local groupType = group:GetGroupType()
    return groupType == 2 -- 2 表示团队
end

-- 检查并扣除物品
local function CheckAndDeductItems(player)
    -- 检查物品数量
    local itemCount = player:GetItemCount(COST_ITEM_ID)
    
    if itemCount < COST_ITEM_COUNT then
       -- player:SendBroadcastMessage("|cFFFF0000需要"..COST_ITEM_COUNT.."个[消耗品]才能使用此服务！|r")
       -- player:SendBroadcastMessage("|cFFFF0000你只有"..itemCount.."个|r")
        return false
    end
    
    -- 扣除物品
    player:RemoveItem(COST_ITEM_ID, COST_ITEM_COUNT)
    --player:SendBroadcastMessage("|cFF00FF00已扣除"..COST_ITEM_COUNT.."个[艾泽拉斯遗产]|r")
    return true
end

-- 根据职业天赋判定职责，返回(合剂id, 食物id)——每种只加一种，不重复
-- 用技能ID判定（已在Spell.dbc核对）
local function GetRoleConsumables(player)
    local class = player:GetClass()

    if class == 1 then -- 战士
        local spec = player:GetActiveSpec()
        if player:HasTalent(46968, spec) then      -- 震荡波 → 防战(坦克)
            return FLASKS[2], FOOD_AP
        end
        return FLASKS[1], FOOD_AP           -- 武器/狂暴(物理DPS)
    elseif class == 2 then -- 圣骑
        local spec = player:GetActiveSpec()
        if player:HasTalent(53563, spec) then      -- 圣光道标 → 奶骑(治疗)
            return FLASKS[3], FOOD_SP
        elseif player:HasTalent(53595, spec) then  -- 正义之锤 → 防骑(坦克)
            return FLASKS[2], FOOD_AP
        end
        return FLASKS[1], FOOD_AP           -- 惩戒(物理DPS)
    elseif class == 3 then -- 猎人
        return FLASKS[1], FOOD_AP           -- 物理DPS
    elseif class == 4 then -- 盗贼
        return FLASKS[1], FOOD_AP           -- 物理DPS（固定）
    elseif class == 5 then -- 牧师
        local spec = player:GetActiveSpec()
        if player:HasTalent(47540, spec) then      -- 苦修 → 戒律(治疗)
            return FLASKS[3], FOOD_SP
        elseif player:HasTalent(47788, spec) then  -- 守护之魂 → 神牧(治疗)
            return FLASKS[3], FOOD_SP
        end
        return FLASKS[3], FOOD_SP           -- 消散 → 暗牧(法系DPS)
    elseif class == 6 then -- 死亡骑士
        local spec = player:GetActiveSpec()
        if player:HasTalent(55050, spec) then      -- 心脏打击 → 血DK(坦克)
            return FLASKS[2], FOOD_AP
        end
        return FLASKS[1], FOOD_AP           -- 冰/邪(物理DPS)
    elseif class == 7 then -- 萨满
        local spec = player:GetActiveSpec()
        if player:HasTalent(51533, spec) then      -- 野性狼魂 → 增强(物理DPS)
            return FLASKS[1], FOOD_AP
        end
        return FLASKS[3], FOOD_SP           -- 元素/恢复(法系/治疗)
    elseif class == 8 then -- 法师
        return FLASKS[3], FOOD_SP           -- 法系DPS（固定）
    elseif class == 9 then -- 术士
        return FLASKS[3], FOOD_SP           -- 法系DPS（固定）
    elseif class == 11 then -- 德鲁伊
        -- 用HasTalent判定天赋技能(比HasSpell可靠,直接查天赋点 m_talents,不受当前spec法术书影响)
        local spec = player:GetActiveSpec()
        if player:HasTalent(61336, spec) then     -- 生存本能 → 熊坦
            return FLASKS[2], FOOD_AP     -- 熊坦：方案A统一鱼肉筵席
        elseif player:HasTalent(48438, spec) then -- 野性成长 → 恢复(治疗)
            return FLASKS[3], FOOD_SP
        elseif player:HasTalent(48505, spec) then -- 星辰坠落 → 鸟德(法系DPS)
            return FLASKS[3], FOOD_SP
        end
        return FLASKS[1], FOOD_AP           -- 猫(物理DPS)
    end

    return nil, nil
end

-- 根据职责给单个目标加合剂+食物（各只一种）
-- 合剂和食物都是APPLY_AURA直接加属性buff → 统一AddAura
local function AddConsumables(player)
    local flaskId, foodId = GetRoleConsumables(player)
    if flaskId then
        player:AddAura(flaskId, player)
    end
    if foodId then
        player:AddAura(foodId, player)
    end
end

-- 给单个目标加全部通用团队Buff（含祝福等所有，卡尔亚AddAura）
local function AddRaidBuffs(player)
    for _, spellId in ipairs(RAID_BUFFS) do
        player:AddAura(spellId, player)
    end
end

-- 添加所有Buff（通用团队Buff + 按职责的合剂/食物）
local function AddAllBuffs(player)
    AddRaidBuffs(player)
    AddConsumables(player)
end



-- 获取团队目标队列
local function GetRaidTargets(player)
    local targets = {}
    
    -- 添加自己
    table.insert(targets, player)
    
    -- 添加团队成员
    local group = player:GetGroup()
    if group and IsPlayerInRaid(player) then
        local members = group:GetMembers()
        for _, member in ipairs(members) do
            table.insert(targets, member)
        end
    end
    
    return targets
end

-- 处理单个目标
local function ProcessTarget(target)
    if not target then return end
    
    -- 清除debuff
    
    
    -- 添加所有Buff
    AddAllBuffs(target)
end

-- 主Buff函数
local function StartBuffing(player)
    if buffingInProgress then 
        player:SendBroadcastMessage("Buff添加已在进行中，请等待完成")
        return
    end
    
    -- 检查是否在团队中
    if not IsPlayerInRaid(player) then
        player:SendBroadcastMessage("|cFFFF0000你必须在一个团队中才能使用此服务！|r")
        return
    end
    
    -- 获取玩家GUID作为唯一标识
    local guid = player:GetGUID()
    
    -- 检查冷却时间
    if playerCooldowns[guid] and os.time() < playerCooldowns[guid] then
        local remaining = playerCooldowns[guid] - os.time()
        player:SendBroadcastMessage("团队Buff冷却中，剩余"..math.floor(remaining).."秒")
        return
    end
    
    buffingInProgress = true
    local targetsQueue = GetRaidTargets(player)
    
    player:SendBroadcastMessage("开始为团队添加Buff...")
    
    -- 处理所有目标（非祝福通用buff + 合剂/食物）
    for _, target in ipairs(targetsQueue) do
        ProcessTarget(target)
        player:SendBroadcastMessage("已为 "..target:GetName().." 添加Buff")
        -- 添加延迟避免服务器过载
        for i=1,1000000 do end -- 简单延迟
    end
    
    -- === 施放4种祝福（per-caster互斥，用4个不同施法者NPC）===
    -- 卡尔亚不释放祝福；召唤4个相同的50001 NPC，各放1种祝福，放完移除
    -- [显形版本] 地面可见，与卡尔亚分开站（已验证能正常施法）
    local px, py, pz = player:GetX(), player:GetY(), player:GetZ()
    local offset = { {3,0}, {-3,0}, {0,3}, {0,-3} }  -- 四个方位分开(与卡尔亚错开)
    for i, spellId in ipairs(BLESS_NPCS) do
        local ox = px + offset[i][1]
        local oy = py + offset[i][2]
        local npc = player:SpawnCreature(BUFF_NPC_ID, ox, oy, pz, 0, 3, 3000)
        if npc then
            npc:SetNPCFlags(0)                    -- 关交互
            for _, t in ipairs(targetsQueue) do
                npc:CastSpell(t, spellId, true)
            end
        end
    end
    
    buffingInProgress = false
    playerCooldowns[guid] = os.time() + 120  -- 120秒冷却
    player:SendBroadcastMessage("团队Buff添加完成！")
end

-- NPC对话处理
local function OnGossipHello(event, player, object)
    -- 创建菜单
    player:GossipClearMenu()
    
    -- 显示消耗品信息
    local itemCount = player:GetItemCount(COST_ITEM_ID)
    local isInRaid = IsPlayerInRaid(player)
    
    -- 添加当前拥有艾泽拉斯遗产显示
    --player:GossipMenuAddItem(0, "当前拥有艾泽拉斯遗产: |cFFFFFF00"..itemCount.."|r", 0, 0)
    
    -- 分隔线
    --player:GossipMenuAddItem(0, "|cFF00FFFF------------------------|r", 0, 0)
    
    -- 检查是否在团队中
    if not isInRaid then
        player:GossipMenuAddItem(0, "|cFFFF0000你必须在一个团队中才能使用此服务|r", 0, 0)
        player:GossipMenuAddItem(0, "|cFF00FF00------------------------|r", 0, 0)
    else
        -- 使用标准方法添加菜单项
        player:GossipMenuAddItem(0, "|TInterface\\Icons\\INV_Misc_Head_Dragon_01:30:30:-15:0|t 一键合剂吃喝", 0, 1)
    end
    
    player:GossipMenuAddItem(0, "|TInterface\\Icons\\Ability_Spy:30:30:-15:0|t 取消", 0, 2)
    
    -- 使用标准方法设置对话框文本
   local welcomeText = "欢迎使用合剂助手！\n免费为全团添加80级合剂\n\n"..
                       "|cFF00FF00物理:|r 无尽怒气合剂  |cFF00FF00坦克:|r 石血合剂  |cFF00FF00法系/治疗:|r 冰霜巨龙合剂"
    
    -- 添加团队状态提示
    if not isInRaid then
        welcomeText = welcomeText .. "\n\n|cFFFF0000注意：你必须在一个团队中才能使用此服务！|r"
    else
        welcomeText = welcomeText .. "\n\n|cFF00FF00当前状态：你已在一个团队中|r"
    end
    
    player:GossipSendMenu(1, object, 0, welcomeText)
end

-- Gossip选择处理
local function OnGossipSelect(event, player, object, sender, intid, code, menu_id)
    player:GossipComplete()
    
    -- 取消选项不需要处理
    if intid == 2 then
        return true
    end
    
    -- 检查是否在团队中
    if not IsPlayerInRaid(player) then
        player:SendBroadcastMessage("|cFFFF0000错误：你必须在一个团队中才能使用此服务！|r")
        return true
    end
    
    -- 检查并扣除物品
    if not CheckAndDeductItems(player) then
        return true
    end
    
    -- 根据选项执行不同功能
    if intid == 1 then
        -- 为全团添加Buff（卡尔亚只放合剂+食物+通用buff，4个临时NPC放4祝福）
        StartBuffing(player)
    end
    
    return true
end

-- 创建NPC命令（GM使用）
local function CreateBuffNPC(event, player, command)
    if command:find("createbuffnpc") then
        local map = player:GetMap()
        local x, y, z, o = player:GetLocation()
        
        -- 创建NPC
        local npc = map:SpawnCreature(BUFF_NPC_ID, x, y, z, o)
        if npc then
            player:SendBroadcastMessage("团队Buff助手NPC创建成功!")
        else
            player:SendBroadcastMessage("无法创建NPC，请检查NPC ID是否正确")
        end
        return false
    end
end


-- 注册NPC事件
print("注册NPC事件...")
local success, err = pcall(function()
    RegisterCreatureGossipEvent(BUFF_NPC_ID, 1, OnGossipHello)   -- OnGossipHello
    RegisterCreatureGossipEvent(BUFF_NPC_ID, 2, OnGossipSelect) -- OnGossipSelect
end)

if success then
    print(">>Script: NPC事件注册成功! NPC ID: "..BUFF_NPC_ID)
else
    print(">>Script: NPC事件注册失败! 错误: "..err)
end

