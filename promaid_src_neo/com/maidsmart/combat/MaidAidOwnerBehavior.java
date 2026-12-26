package com.maidsmart.combat;

import com.maidsmart.angel.AngelVfx;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;

/**
 * （每 3 秒检查一次，命中即止）：
 * 1. 血量 < 30%（aidHealthThreshold）：喷溅治疗药水 → 滞留治疗药水 → 金苹果/附魔
 *    金苹果（即时增益）→ 喷溅/滞留再生药水 → 普通治疗药水直接喂给主人（效果立刻生效）→
 *    喂高饱食物（让主人自然回血）；
 * 2. 着火：喷溅/滞留抗火药水 → 普通抗火直接喂给主人；
 * 3. 负面效果（中毒/凋零/缓慢/虚弱/失明/饥饿/反胃/黑暗/漂浮）：牛奶桶塞背包（全解）
 *    → 蜂蜜瓶（解中毒 + 回饱食）；
 * 4. 饱食度 < 12（aidFoodThreshold）：按饱和度恢复量喂最优食物（EmotionalActionExecutor.
 *    FOODS 全清单 21 种：金胡萝卜 > 熟牛排/猪排 > 兔肉煲 > …；主人背包满自动退回）。
 * 药水识别统一用药水注册名（net.minecraft.core.registries.BuiltInRegistries.POTION，1.20.1 实证：治疗 =
 * healing/strong_healing、再生 = regeneration/long_regeneration/strong_regeneration、
 * 抗火 = fire_resistance/long_fire_resistance）——不再用 MobEffect 字段名比对
 * （早期内部 修过 HEALTH_BOOST 不是 instant_health 的坑）。 总开关：combat.aidOwnerEnable（默认开）+ 两个阈值可调。 同时女仆战斗时也应该可以传递食物"）：互助链补两条——① 饮用型药水直接喂姐妹 （finishUsingItem 强制饮用，空瓶返还；旧版只投喷溅/滞留，普通药水从不传递）； ② 姐妹正在战斗（脑内有攻击目标）且血不满时喂食（战斗续航，低血链已喂则跳过）。
 */
public class MaidAidOwnerBehavior extends Behavior<EntityMaid> {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 早期内部g12：投掷间隔【按女仆记】——旧版 aidCooldown 是共享 int：多个女仆
     *  tick 同一个行为实例，远处的女仆也会无条件递减它（60 tick 被 2 个女仆一起
     *  减 → 实际 1.5 秒），女仆越多投掷越频繁 */
    private final java.util.Map<java.util.UUID, Integer> aidCds = new java.util.HashMap<>();

    private void setAidCooldown(java.util.UUID id, int ticks) {
        this.aidCds.entrySet().removeIf(e -> e.getValue() <= 0); // 过期清理
        if (ticks <= 0) {
            this.aidCds.remove(id);
        } else {
            this.aidCds.put(id, ticks);
        }
    }

    /** 早期内部g13【效果判定是情境药水的正门】：主人身上是否已有该效果——
     *  只要有效果（哪怕剩余 1 秒）就不投，任何变体都不需要：规则
     *  "一旦主人身上有这种效果，变体药水就都不需要投了"。效果消失瞬间
     *  立即重投（每 tick 检查，无空档）。不再依赖 CD 记时间。 */
    private static boolean hasEffectOn(net.minecraft.world.entity.LivingEntity target, String effectId) {
        try {
            for (net.minecraft.world.effect.MobEffectInstance eff : target.getActiveEffects()) {
                net.minecraft.resources.ResourceLocation key =
                        net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(eff.getEffect().value());
                if (key != null && effectId.equals(key.toString())) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }
    /** 早期内部g7【投喂药水 CD】——按【女仆 + 药水种类】记冷却（key = maidUUID +
     *  "|" + potionKey，如 uuid|minecraft:long_swiftness）：CD = 该药水最长效果时长，
     *  期间同种不再投，**其他种照投**（投了力量、迅捷还能投）；瞬间治疗短 CD（60 tick）。
     *  aidCooldown（3 秒）只是【投掷间隔】，与种类 CD 相互独立。
     *  早期内部十六（审查 P2）：旧版 key 只有 potionKey（按效果种类），被多个女仆
     *  共享 tick 时跨女仆互占——A 女仆给主人投了治疗，B 女仆的治疗链跟着进 CD；投给
     *  姐妹的治疗也占用主人的 CD。改为 (maidUUID, potionKey) 二元 key，每个女仆独立。 */
    private final java.util.Map<String, Long> potionCds = new java.util.HashMap<>();

    private static String potionCdKey(java.util.UUID maidId, String pkey) {
        return maidId.toString() + "|" + pkey;
    }

    private boolean potionReady(String key, long now) {
        Long t2 = this.potionCds.get(key);
        if (t2 == null) {
            return true;
        }
        if (now < t2) {
            return false;
        }
        this.potionCds.remove(key); // 过期条目懒清理，防 Map 膨胀
        return true;
    }

    private void markPotionUsed(String key, long now, int cd) {
        this.potionCds.put(key, now + Math.max(60, cd));
    }

    /** 药水【效果种类】key（如 minecraft:swiftness）——"同一种药水" CD 的 key。
     *  早期内部g9：long_/strong_ 前缀与形态（饮用/喷溅/滞留）不计——同效果不同
     *  变体视为同种（否则普通/延长/喷溅/滞留抗火各是一个 key，跳岩浆会把每种
     *  变体各投一瓶，实测"多扔了不少药水"） */
    private static String potionKey(ItemStack stack) {
        try {
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                return "unknown";
            }
            net.minecraft.resources.ResourceLocation key =
                    net.minecraft.core.registries.BuiltInRegistries.POTION.getKey(potion);
            if (key == null) {
                return "unknown";
            }
            String id = key.toString(); // minecraft:long_swiftness
            int dot = id.indexOf(':');
            String ns = dot >= 0 ? id.substring(0, dot + 1) : "minecraft:";
            String base = dot >= 0 ? id.substring(dot + 1) : id;
            if (base.startsWith("long_")) {
                base = base.substring(5);
            }
            if (base.startsWith("strong_")) {
                base = base.substring(7);
            }
            return ns + base; // minecraft:swiftness
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return "unknown";
        }
    }
    /** 早期内部：canUse 首调诊断标记（只打第一条） */
    private boolean canUseLogged = false;

    /** 治疗药水（Potion 注册名）——喷溅/滞留投掷、普通饮用直接喂 */
    private static final java.util.Set<String> HEAL_POTIONS = java.util.Set.of(
            "minecraft:healing", "minecraft:strong_healing");
    /** 再生药水（持续回血，低血兜底） */
    private static final java.util.Set<String> REGEN_POTIONS = java.util.Set.of(
            "minecraft:regeneration", "minecraft:long_regeneration", "minecraft:strong_regeneration");
    /** 抗火药水（着火时） */
    private static final java.util.Set<String> FIRE_RESIST_POTIONS = java.util.Set.of(
            "minecraft:fire_resistance", "minecraft:long_fire_resistance");
    /** 早期内部g：水肺药水（主人溺水时） */
    private static final java.util.Set<String> WATER_BREATHING_POTIONS = java.util.Set.of(
            "minecraft:water_breathing", "minecraft:long_water_breathing");
    /** 早期内部g：增益药水（迅捷/力量——主人附近有威胁时助战） */
    private static final java.util.Set<String> BUFF_POTIONS = java.util.Set.of(
            "minecraft:swiftness", "minecraft:long_swiftness", "minecraft:strong_swiftness",
            "minecraft:strength", "minecraft:long_strength", "minecraft:strong_strength");
    /**
     * 【亡灵专属支援池】伤害药水（harming）——亡灵吃到它反而是【治疗】。
     *
     * <p>字节码实证：{@code MobEffect}（instant_damage）对
     * {@code isInvertedHealAndHarm()} 为真的实体走 {@code heal(...)}，所以伤害药水对亡灵
     * 是回血品。反向地，治疗药水（instant_health）会对亡灵【扣血】——所以对亡灵绝不能
     * 走普通治疗池。
     */
    private static final java.util.Set<String> HARMING_POTIONS = java.util.Set.of(
            "minecraft:harming", "minecraft:strong_harming");
    /** 需要解除的负面效果（牛奶全解；蜂蜜只解中毒但回饱食） */
    private static final java.util.Set<String> NEGATIVE_EFFECTS = java.util.Set.of(
            "minecraft:poison", "minecraft:wither", "minecraft:slowness", "minecraft:weakness",
            "minecraft:blindness", "minecraft:hunger", "minecraft:nausea", "minecraft:darkness",
            "minecraft:levitation");

    /** 【R1252】true = 只喂主人（190）；false = 只喂姐妹/友军（255） */
    private final boolean ownerChain;

    public MaidAidOwnerBehavior() {
        this(true);
    }

    public MaidAidOwnerBehavior(boolean ownerChain) {
        super(java.util.Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
        this.ownerChain = ownerChain;
        // 早期内部 诊断：行为构造 = 类被加载 + 实例被创建（女仆 Brain 构建时调用）
        LOGGER.info("aid-owner constructed");
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        // R1636：天使不做支援——她是 Boss，不是女仆；旧版会把药水/食物随手塞给别的单位。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false;
        }
        // 早期内部 诊断：canUse 被 Brain 调用过一次后不再刷（只打第一条）
        if (!this.canUseLogged) {
            this.canUseLogged = true;
            LOGGER.info("aid-owner canUse first-call: enabled={}",
                    com.maidsmart.config.MaidSmartConfig.AID_OWNER_ENABLE.get());
        }
        return com.maidsmart.config.MaidSmartConfig.AID_OWNER_ENABLE.get();
    }

    /**
     * 早期内部【重大修复】：canStillUse 必须重写为 true——原版 1.20.1 Behavior 的
     * canStillUse 默认返回【false】！行为 tryStart 后下一个 tick 就 tickOrStop →
     * canStillUse false → 立即 stop，tick() 永远不会执行。投喂行为从 早期内部 诞生
     * 起就一直没 tick 过（WaterClutch/SelfPreservation 都重写了所以正常）。
     */
    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        // R1636：天使整条支援链关闭
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false;
        }
        // 重写为 true 的原因见上（1.20.1 默认 false 会让行为立刻 stop）；
        // TD-10：把总开关也问一遍——关掉开关时正在跑的这轮即刻停，不用等它自己跑完。
        return com.maidsmart.config.MaidSmartConfig.AID_OWNER_ENABLE.get();
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return; } // R2056：睡眠中不执行被动技能
        if (!this.ownerChain) {
            // 【R1252】只做姐妹/友军支援：自己喝药（250）先于这一档
            this.aidMaidSisters(level, maid, gameTime);
            this.aidFriendlyUnits(level, maid, gameTime);
            return;
        }
        java.util.UUID maidId = maid.getUUID();
        Integer c = this.aidCds.get(maidId);
        if (c != null && c > 0) {
            this.aidCds.put(maidId, c - 1); // 早期内部g12：只减自己女仆的投掷间隔
            return;
        }
        if (!(maid.getOwner() instanceof ServerPlayer owner)) {
            return;
        }
        if (!owner.isAlive()) {
            return;
        }
        // 主人不在身边（> 16 格）不管——贴身辅助。
        // 早期内部六：主人不在身边时【女仆互助仍要运作】（两女仆外出战斗、
        // 主人在家的情况）——互助检查挪到主人距离判定之前，主人链照旧只在 16 格内。
        boolean ownerNear = !(maid.position().distanceTo(owner.position()) > 16.0);
        if (!ownerNear) {
            return; // 【R1252】姐妹/友军支援已挪到 255 实例
        }
        boolean aided = false;
        double hpRatio = owner.getHealth() / Math.max(1.0f, owner.getMaxHealth());
        // 早期内部十六（审查 P1-4）：本轮【任意实质动作】成功后统一收尾记
        // 投喂 CD（60 tick = 3 秒）——旧版只有增益链一处 setAidCooldown，治疗链的
        // 金苹果/喂食 fallback 完全不设防：主人低血 + 治疗药水在种类 CD 内时
        // 每 tick fallback 金苹果 → 几十个金苹果几秒蒸发（喂食同理每 tick 喂一个）。
        // try/finally 保证早退路径也记账。
        // 溺水掉血后 hp 跌到阈值 → 旧版治疗链先抢到（aided=true）→ 水肺分支
        // 被短路跳过，溺水的人只被扔治疗（救不了溺水，纯浪费）；着火同理。
        // 情境药水 CD 内（8 分钟）不重复投，主人在情境中时不需要治疗凑热闹。 1. 着火 → 抗火药水（早期内部g13：正门 = 主人身上无抗火效果才投—— 效果在就绝不投，任何变体都不需要；效果消失立即重投，无空档）
        if (owner.isOnFire() && !this.hasEffectOn(owner, "minecraft:fire_resistance")) {
            if (this.throwPotionToOwner(level, maid, owner, FIRE_RESIST_POTIONS, "抗火", false, MaidSupportPolicy.Ctx.COUNTER) >= 0
                    || this.giveDrinkablePotion(maid, owner, FIRE_RESIST_POTIONS, "抗火", false, MaidSupportPolicy.Ctx.COUNTER) >= 0) {
                aided = true;
            }
        }
        // 2. 主人溺水（泡水且氧气不足）→ 水肺药水（早期内部g13：正门 = 主人
        //    无效果才投）
        if (!aided && owner.isInWater() && owner.getAirSupply() < 60
                && !this.hasEffectOn(owner, "minecraft:water_breathing")) {
            if (this.throwPotionToOwner(level, maid, owner, WATER_BREATHING_POTIONS, "水肺", false, MaidSupportPolicy.Ctx.COUNTER) >= 0
                    || this.giveDrinkablePotion(maid, owner, WATER_BREATHING_POTIONS, "水肺", false, MaidSupportPolicy.Ctx.COUNTER) >= 0) {
                aided = true;
            }
        }
        // 3. 负面效果 → 牛奶（全解）/ 蜂蜜瓶（解中毒 + 回饱食）——早期内部：
        //    改为【直接喂】（旧版塞主人背包/手上，反馈："投喂应该直接喂给主人"）
        //    早期内部：提前到治疗分支【之前】——旧版在治疗(3)之后：主人中毒+低血时
        //    治疗先处理 → 负面解除被短路 → 蜂蜜/牛奶永远不喂（反馈："还是不会喂蜂蜜"）。
        //    先解毒再治疗更合理（中毒持续掉血，先断源头）
        if (!aided && this.hasNegativeEffect(owner)) {
            if (this.feedMilkOrHoneyDirect(maid, owner)) {
                aided = true;
            }
        }
        // 4. 血量低 → 治疗链（早期内部：形态/物品按效果强度排，不再单一药水）
        //    早期内部g15【治疗链只看血量】："环境优先"由分支顺序保证（g11：
        //    着火/溺水分支在本分支之前——环境处理成功则 aided 短路跳过治疗；
        //    环境没处理成功（没药水/CD）治疗兜底保命）。旧版 g13/g14 额外加
        //    "情境跳过"条件（身上有抗火/水肺效果就不治），实测：抗火效果残留
        //    2 分钟期间低血竟不治疗（"低血跑到女仆面前不享受治疗"）——删掉
        if (!aided && hpRatio < com.maidsmart.config.MaidSmartConfig.AID_HEALTH_THRESHOLD.get()) {
            // 早期内部g7：种类 CD 已内化到 throw/give（同种 CD 内自动跳过），
            // 调用处只判成败；aidCooldown 3 秒仍是投掷间隔
            if (this.throwPotionToOwner(level, maid, owner, HEAL_POTIONS, "治疗", true, MaidSupportPolicy.Ctx.HEAL) >= 0) {
                aided = true;
            }
            if (!aided && this.useGoldenApple(maid, owner)) {
                aided = true; // 金苹果：吸收+再生即时生效，比再生药水更顶用
            }
            if (!aided && this.throwPotionToOwner(level, maid, owner, REGEN_POTIONS, "再生", true, MaidSupportPolicy.Ctx.HEAL) >= 0) {
                aided = true;
            }
            if (!aided && this.giveDrinkablePotion(maid, owner, HEAL_POTIONS, "治疗", true, MaidSupportPolicy.Ctx.HEAL) >= 0) {
                aided = true; // 普通治疗药水直接喂给主人（效果立刻生效）
            }
            // 早期内部：饱食度满时不喂食物（feedHealingFood 内部判定）——满饥饿低血时
            // 食物回血慢又浪费；药水/金苹果给 buff 的不受影响（走上面的档）
            if (!aided && this.feedHealingFood(maid, owner)) {
                aided = true; // 高饱食物 → 主人自然回血
            }
        }
        // 5. 饱食度低 → 喂最优食物（全清单按饱和度排序，早期内部 起）
        //    早期内部：不再依赖 !aided——旧版：负面解除(3)喂牛奶成功（清效果但不加
        //    饱食）→ aided=true → 饱食分支被短路 → 饿了女仆不喂（反馈："饿了喂
        //    蜂蜜而女仆没触发"）。饱食投喂独立判定：即使本轮已做其他动作，饱食仍低
        //    就继续喂（蜂蜜/食物都能直接加饱食，连续动作合理）
        if (owner.getFoodData().getFoodLevel() < com.maidsmart.config.MaidSmartConfig.AID_FOOD_THRESHOLD.get()) {
            if (com.maidsmart.action.EmotionalActionExecutor.giveFoodToOwner(maid, owner)) {
                maid.getChatBubbleManager().addTextChatBubble("主人饿了吧，给你带了吃的～");
                aided = true;
            }
        }
        // 5.5 口渴值低 → 喂水（早期内部五百七十一：软联动「口渴」口渴模组 Was Taken——
        // 判定位点 = 口渴值，与饱食度分支同款独立判定（不依赖 !aided）。
        // 效果 = 主人自己喝：饮品自己的 finishUsingItem 走完整路径（药水瓶的口渴由
        // TWT 的 MixinPotionItem 施加、TWT 自家物品自己结算、可食用走 FoodData 路径，
        // 玻璃瓶/陶碗/空桶等容器返还照旧）；其他 mod 的装水工具由 口渴模组Compat
        // 按钩子同口径兜底。模组不在场时 available() 为假，整条分支零开销）。
        if (com.maidsmart.action.ThirstCompat.available()
                && com.maidsmart.config.MaidSmartConfig.AID_THIRST_THRESHOLD != null) {
            Integer thirst = com.maidsmart.action.ThirstCompat.ownerThirst(owner);
            if (thirst != null
                    && thirst < com.maidsmart.config.MaidSmartConfig.AID_THIRST_THRESHOLD.get()) {
                if (this.feedDrinkToOwner(maid, owner)) {
                    maid.getChatBubbleManager().addTextChatBubble("主人口渴了吧，给你带了喝的～");
                    aided = true;
                }
            }
        }
        // 6. 主人附近有威胁且没有力量/迅捷增益 → 增益药水助战（早期内部g7：
        this.ownerBuffChain(level, maid, owner, aided, maidId);

        // 早期内部十六（审查 P1-4）：本轮做过任何实质投喂 → 3 秒内不再进入
        // 本 tick 主链（含金苹果/喂食 fallback——它们没有自己的种类 CD）
        if (aided) {
            this.setAidCooldown(maidId, 60);
        }

        // 女仆互助（战斗支援）：同主人、16 格内低血/着火的其他女仆也投药水，每轮最多救一个；
        // 有富余才帮（不抢自己保命那瓶）。互助链按女仆独立 CD（sisterAidCds），防 N 只女仆
        // 互邻时每 tick 全量扫描。自己喝药优先级更高，支援实例挂在 255。
    }

    /**
     * <h2>
     * 并补充界定：「原版的那些宠物以及仆从这些有什么共同特点？他们都是算作友军的。」
     * 「因为他们没有饥饿值，所以他们只能吃药水这些治疗效果……支援药水以及一些效用性食物
     * （金苹果这种），也就是说相比于女仆间支援，等于少了普通的食物和不死图腾支援。」
     * <h2>"友军"判据（唯一共同点 = 有主人，字节码实证）</h2>
     * 原版宠物与模组仆从的共同特点就是<b>归属于同一位主人</b>——这正是原版 {@code net.minecraft.world.entity.OwnableEntity}（唯一抽象方法 {@code getOwnerUUID()}）： <ul> <li>原版宠物：{@code TamableAnimal}（狼/猫/鹦鹉/狐狸…）、{@code AbstractHorse} （马/驴/骆驼…）**都实现 {@code OwnableEntity}**（javap 实证）；</li> <li>模组仆从：诡厄巫法 {@code Owned} extends {@code PathfinderMob} implements {@code IOwned, OwnableEntity}（javap 实证）——红石巨兽/下界合金巨兽全在这条链上。</li> </ul> 所以判据 = <b>目标是 {@code OwnableEntity} 且其 {@code getOwnerUUID()} 与本女仆的主人 UUID 相同</b>。不写死任何实体 id、不挑"哪几种宠物/仆从"——凡是主人名下的可拥有单位一律算友军。 再叠一道 {@code isAlliedTo}（同队/同盟，与 {@link FriendlyFireGuard#isFriendly} 同口径）， 让组队/整合包自定义的友方也享受支援。 <h2>支援内容（比女仆间支援少两样）</h2> 友方单位<b>没有饥饿值</b>（宠物吃食靠 {@code Animal.isFood} 的繁殖/驯服语义，仆从更是 没有 FoodData）——普通食物喂了没有意义，不死图腾这类"塞背包/替他挡死"的机制也只对女仆 自己成立。所以本链只做：<b>药水（抗火 / 治疗 / 再生 / 饮用型直接喂）+ 效用性食物 （金苹果 / 附魔金苹果）+ 负面效果解除（牛奶 / 蜂蜜）</b>；<b>不做</b>普通食物投喂与不死图腾。 <h2>与女仆互助的关系</h2> 女仆（{@code 女仆基类}）本身也是 {@code OwnableEntity}，会被本链扫到——但**先跑的女仆互助 链已把同主女仆优先处理**（每轮最多救一个、成功即记 3 秒 CD），本链在同 tick 让位； 女仆互助链没救成（没道具/CD 内）时本链也不再重复处理同主女仆，避免"女仆吃两遍"。 开关见 {@link com.maidsmart.config.MaidSmartConfig#AID_FRIENDLY_UNITS}；关掉 = 只支援主人与女仆。
     */
    private void aidFriendlyUnits(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.config.MaidSmartConfig.AID_FRIENDLY_UNITS.get()) {
            return;
        }
        try {
            java.util.UUID maidId = maid.getUUID();
            Integer c = this.aidCds.get(maidId);
            if (c != null && c > 0) {
                return; // 与女仆互助链共用同一个 3 秒间隔：主人链/姐妹链刚动过手就整轮让位
            }
            if (!this.hasFriendlyAidItem(maid)) {
                return; // 没有可用支援道具 = 不扫描、不播报、不消耗
            }
            for (net.minecraft.world.entity.LivingEntity ally : level.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class,
                    maid.getBoundingBox().inflate(16.0))) {
                if (ally == maid || !ally.isAlive() || ally.level() != level) {
                    continue;
                }
                if (ally instanceof EntityMaid) {
                    continue; // 女仆走专门的互助链（含普通食物/图腾），不在这里重复处理
                }
                if (ally.getUUID().equals(maid.getOwnerUUID())) {
                    continue; // 主人走前面那条更完整的专属链（含喂食/图腾/饮品），不在这里重复
                }
                if (!this.sameFriendlySide(maid, ally)) {
                    continue; // 不是"我们这一边"的（非同主 / 非同队）→ 不碰
                }
                double hpRatio = ally.getHealth() / Math.max(1.0f, ally.getMaxHealth());
                String action = null;
                // 【亡灵支援后门】先判"生死颠倒"（亡灵）——整条治疗链都要换池子：
                //   治疗药水(instant_health) 对它是【扣血】、再生被 canBeAffected 拒收、
                //   伤害药水(instant_damage) 对它是【回血】。见 isInvertedHeal / HARMING_POTIONS。
                boolean undead = isInvertedHeal(ally);
                // 早期内部八百一十七：配置开关「支援亡灵单位」——关掉 = 支援链完全跳过亡灵目标
                // （两张支援分类表原样保留，只是不再对亡灵动手）。
                if (undead && !com.maidsmart.config.MaidSmartConfig.AID_UNDEAD_UNITS.get()) {
                    continue;
                }
                boolean aided = false;
                // 1. 着火 → 抗火药水（同女仆链顺序：情境保命最先）
                if (ally.isOnFire() && !hasEffectOn(ally, "minecraft:fire_resistance")) {
                    if (this.throwPotionTo(level, maid, ally, FIRE_RESIST_POTIONS, "抗火", false) >= 0) {
                        action = "扔了抗火药水";
                    }
                }
                // 2. 负面效果 → 牛奶/蜂蜜（全解 / 解中毒；兽类没有"不想被清增益"的心智，同女仆链规则）
                if (action == null && hasNegativeEffectOn(ally)) {
                    action = this.feedAllyMilkOrHoney(maid, ally);
                }
                // 3. 低血 → 治疗链
                boolean lowHp = action == null
                        && hpRatio < com.maidsmart.config.MaidSmartConfig.AID_HEALTH_THRESHOLD.get();
                if (lowHp && !undead) {
                    // 3a. 非亡灵：原链（喷溅治疗 → 金苹果 → 再生 → 饮用型治疗）
                    if (this.throwPotionTo(level, maid, ally, HEAL_POTIONS, "治疗", true) >= 0) {
                        action = "扔了治疗药水";
                    }
                    if (action == null) {
                        action = this.goldenAppleOnAlly(maid, ally);
                    }
                    if (action == null
                            && this.throwPotionTo(level, maid, ally, REGEN_POTIONS, "再生", true) >= 0) {
                        action = "扔了再生药水";
                    }
                    if (action == null) {
                        action = this.feedDrinkablePotionToAlly(maid, ally, HEAL_POTIONS, "治疗", true);
                    }
                } else if (lowHp) {
                    // 【亡灵专属池】伤害药水(即时回血) → 后门金苹果(吸收+强制再生) →
                    //   后门饮用型伤害药水。**绝不**走 HEAL_POTIONS/REGEN_POTIONS。
                    float hpBefore = ally.getHealth();
                    if (this.throwPotionTo(level, maid, ally, HARMING_POTIONS, "伤害", true) >= 0) {
                        action = "扔了伤害药水";
                        aided = true;
                    }
                    if (action == null) {
                        action = this.goldenAppleOnAllyUndead(maid, ally);
                        aided = action != null; // 早期内部八百一十七续：前两条后门路径漏置 aided，导致特殊语音不播
                    }
                    if (action == null) {
                        action = this.feedDrinkablePotionToAlly(maid, ally, HARMING_POTIONS, "伤害", true);
                        aided = action != null;
                    }
                    // 早期内部八百一十七续：瞬时效果（instant_damage 对亡灵=回血）不进效果栏，留一条前后血量日志便于核对
                    if (action != null) {
                        com.maidsmart.tool.PromaidLog.log("亡灵支援",
                                com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + action
                                        + " → 友军血量 " + hpBefore + " → " + ally.getHealth());
                    }
                }
                // 注意：这里**没有**普通食物投喂、**没有**不死图腾——友军没有饥饿值，
                // 这两样对它们无意义（见方法注释"支援内容"）。
                if (action != null) {
                    // 【亡灵特殊语音】只在这一轮【真的用了】亡灵专属池时才播那一句。
                    maid.getChatBubbleManager().addTextChatBubble(undead && aided
                            ? "我知道这在对你有用！" : "我来帮你！");
                    String allyName = ally.getDisplayName() != null
                            ? ally.getDisplayName().getString() : "友军";
                    String maidName = maid.getDisplayName() != null
                            ? maid.getDisplayName().getString() : "女仆";
                    if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                        for (net.minecraft.server.level.ServerPlayer viewer : level.players()) {
                            viewer.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                    "\u00a7a[maid_smart] " + maidName + " 支援了友军 " + allyName
                                            + "：" + action));
                        }
                    }
                    this.setAidCooldown(maidId, 60); // 与其它链共用 3 秒间隔
                    return; // 每轮最多救一个
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /**
     * <p>判据两条（任一成立即友军）：<br>
     * ① <b>同主</b>：目标实现 {@code OwnableEntity}（原版宠物 TamableAnimal/AbstractHorse、
     *    模组仆从如诡厄 Owned 都在这条接口上——javap 实证），且其 {@code getOwnerUUID()} 与
     *    本女仆主人的 UUID 相同。这是"原版宠物与仆从的共同特点 = 都归属于主人"的落地。<br>
     * ② <b>同盟</b>：{@code isAlliedTo}（同队/同盟，与 {@link FriendlyFireGuard#isFriendly} 同口径）。
     * <p>刻意<b>不</b>用 {@code getOwner()}（在线实体）：主人下线时它会变 null， 认领关系应跟着 UUID 走（与 {@link com.maidsmart.tool.MaidScope} 同一口径）。 全程只读 + 异常兜底 false。
     */
    private boolean sameFriendlySide(EntityMaid maid, net.minecraft.world.entity.Entity target) {
        try {
            java.util.UUID myOwner = maid.getOwnerUUID();
            if (target instanceof net.minecraft.world.entity.OwnableEntity owned) {
                java.util.UUID theirOwner = owned.getOwnerUUID();
                if (myOwner != null && theirOwner != null && myOwner.equals(theirOwner)) {
                    return true;
                }
            }
            return maid.isAlliedTo(target); // 同队 / 同盟
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /** 早期内部七百七十一：友军链的可用道具预检——只看"药水 + 金苹果 + 牛奶/蜂蜜"
     *  （友军不吃普通食物、不接图腾，见 aidFriendlyUnits 注释）。 */
    private static boolean hasFriendlyAidItem(EntityMaid maid) {
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isFriendlyAidItem(inv.getStackInSlot(i))) {
                    return true;
                }
            }
            return isFriendlyAidItem(maid.getMainHandItem()) || isFriendlyAidItem(maid.getOffhandItem())
                    || com.maidsmart.tool.MaidExtraContainer.contains(maid,
                            MaidAidOwnerBehavior::isFriendlyAidItem);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /** 友军链认的支援道具：药水（饮用/喷溅/滞留）、金苹果/附魔金苹果、牛奶桶、蜂蜜瓶。
     *  刻意<b>不含</b>普通食物——友军没有饥饿值（见 aidFriendlyUnits）。
     *  伤害药水也算数：对亡灵友军它是回血品（见 {@link #HARMING_POTIONS}）。 */
    private static boolean isFriendlyAidItem(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.Item it = s.getItem();
        if (it instanceof net.minecraft.world.item.PotionItem
                || it instanceof net.minecraft.world.item.SplashPotionItem
                || it instanceof net.minecraft.world.item.LingeringPotionItem) {
            return true;
        }
        if (it == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE
                || it == net.minecraft.world.item.Items.GOLDEN_APPLE) {
            return true;
        }
        net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:milk_bucket"));
        if (milk != null && it == milk) {
            return true;
        }
        return it == net.minecraft.world.item.Items.HONEY_BOTTLE;
    }

    /** 早期内部七百七十一：给友军单位喂牛奶/蜂蜜（与姐妹链同款，只是目标泛化成 LivingEntity）。
     *  牛奶直接 removeAllEffects（全解）；蜂蜜走物品自己的进食逻辑解中毒并回饱食（对兽类无害）。 */
    private String feedAllyMilkOrHoney(EntityMaid maid, net.minecraft.world.entity.LivingEntity ally) {
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.HONEY_BOTTLE
                        || "minecraft:milk_bucket".equals(String.valueOf(
                                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()))), -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.parse("minecraft:milk_bucket"));
            if (milk != null) {
                for (int i = 0; i < inv.getSlots(); i++) {
                    ItemStack stack = inv.getStackInSlot(i);
                    if (stack.isEmpty() || stack.getItem() != milk) {
                        continue;
                    }
                    // 早期内部八百一十七：支援物品分类表门禁（友军牛奶·对策类）
                    if (!MaidSupportPolicy.allow(stack, isInvertedHeal(ally), MaidSupportPolicy.Ctx.COUNTER)) {
                        continue;
                    }
                    ItemStack milkShow = stack.copy(); // 扣料前快照（副手举它）
                    inv.extractItem(i, 1, false);
                    ally.removeAllEffects(); // 全解
                    net.minecraft.world.item.Item bucket = net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .get(net.minecraft.resources.ResourceLocation.parse("minecraft:bucket"));
                    if (bucket != null) {
                        net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                                inv, new ItemStack(bucket), false);
                    }
                    maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    com.maidsmart.combat.BombPose.showGated(maid, milkShow); // 副手举一下这桶牛奶
                    playSoundAt(ally, "minecraft:entity.generic.drink");
                    return "喂了牛奶（负面全解）";
                }
            }
            net.minecraft.world.item.Item honey = net.minecraft.world.item.Items.HONEY_BOTTLE;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || stack.getItem() != honey) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（友军蜂蜜·对策类）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(ally), MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                ItemStack taken = inv.extractItem(i, 1, false);
                if (taken.isEmpty()) {
                    continue;
                }
                ItemStack honeyShow = taken.copy(); // 扣料前快照（副手举它）
                int eaten = com.maidsmart.combat.MaidMealBridge.eatByItemLogic(ally, taken);
                if (eaten == 0) {
                    net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, taken, false);
                    continue;
                }
                // 不调 MaidMealBridge.applySelfEatingEffect——那是 女仆框架 女仆餐食系统专属
                //（形参就是 女仆基类）；友军是兽/仆从，走它自己的 finishUsingItem 回饱食即可。
                ally.removeEffect(net.minecraft.world.effect.MobEffects.POISON);
                playSoundAt(ally, "minecraft:entity.generic.drink");
                net.minecraft.world.item.Item bottle = net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .get(net.minecraft.resources.ResourceLocation.parse("minecraft:glass_bottle"));
                if (bottle != null) {
                    net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                            inv, new ItemStack(bottle), false);
                }
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                com.maidsmart.combat.BombPose.showGated(maid, honeyShow); // 副手举一下这瓶蜂蜜
                return "喂了蜂蜜瓶（解中毒+回饱食）";
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return null;
    }

    /** 早期内部七百七十一：金苹果/附魔金苹果给友军（附魔优先，效果同姐妹链，
     *  目标泛化成 LivingEntity——友军不食用普通食物，金苹果走即时增益路径）。 */
    private String goldenAppleOnAlly(EntityMaid maid, net.minecraft.world.entity.LivingEntity ally) {
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE
                        || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（友军金苹果·回复类）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(ally), MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) {
                    bestSlot = i;
                    enchanted = true;
                    break;
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) {
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return null;
            }
            ItemStack appleShow = inv.getStackInSlot(bestSlot).copy(); // 扣料前留快照（副手举它）
            inv.extractItem(bestSlot, 1, false);
            applyEffect(ally, "minecraft:absorption", 2400, enchanted ? 3 : 0);
            applyEffect(ally, "minecraft:regeneration", enchanted ? 600 : 100, enchanted ? 4 : 1);
            if (enchanted) {
                applyEffect(ally, "minecraft:damage_resistance", 6000, 0);
                applyEffect(ally, "minecraft:fire_resistance", 6000, 0);
            }
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.maidsmart.combat.BombPose.showGated(maid, appleShow); // 补动作表现：副手举这颗苹果
            playSoundAt(ally, "minecraft:entity.generic.eat");
            return enchanted ? "喂了附魔金苹果" : "喂了金苹果";
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return null;
        }
    }

    /**
     * 【亡灵专属池】金苹果给亡灵友军——吸收/抗性照给，**再生走强制后门**
     * （{@link #applyGoldenAppleForUndead}）。返回动作描述，null=没喂成。
     */
    private String goldenAppleOnAllyUndead(EntityMaid maid, net.minecraft.world.entity.LivingEntity ally) {
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE
                        || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（亡灵友军专属池·回复类）
                if (!MaidSupportPolicy.allow(stack, true, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) {
                    bestSlot = i;
                    enchanted = true;
                    break;
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) {
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return null;
            }
            ItemStack appleShow = inv.getStackInSlot(bestSlot).copy();
            inv.extractItem(bestSlot, 1, false);
            applyGoldenAppleForUndead(ally, enchanted);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.maidsmart.combat.BombPose.showGated(maid, appleShow);
            playSoundAt(ally, "minecraft:entity.generic.eat");
            return enchanted ? "喂了附魔金苹果（亡灵专供）" : "喂了金苹果（亡灵专供）";
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return null;
        }
    }

    /** 早期内部七百七十一：饮用型药水直接喂友军（finishUsingItem 强制饮用，空瓶返还；
     *  目标泛化成 LivingEntity，与姐妹链 feedDrinkablePotionTo 同口径）。 */
    private String feedDrinkablePotionToAlly(EntityMaid maid, net.minecraft.world.entity.LivingEntity ally,
                                             java.util.Set<String> potionNames, String label, boolean useCd) {
        com.maidsmart.tool.MaidExtraContainer.pull(maid,
                s -> s.getItem() instanceof net.minecraft.world.item.PotionItem, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.PotionItem)) {
                    continue;
                }
                if (!isPotionOf(stack, potionNames)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（喂友军喝药水·治疗/处境共用口）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(ally), MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                if (useCd && !this.potionReady(
                        potionCdKey(maid.getUUID(), potionKey(stack)), maid.level().getGameTime())) {
                    continue;
                }
                ItemStack taken = inv.extractItem(i, 1, false);
                if (taken.isEmpty()) {
                    continue;
                }
                ItemStack drinkShow = taken.copy(); // 扣料前快照（副手举它）
                // 效果仍交给物品自己的 finishUsingItem 结算（非玩家目标的施药分支与玩家无关，照常生效）。
                ItemStack result = taken.getItem().finishUsingItem(taken, ally.level(), ally);
                // 早期内部八百一十七·十三【根因·javap 实证，1.20.1/1.21.1 同构】：PotionItem 的消耗被
                // if (player != null) 包着——目标不是玩家时原栈**原样返回**。旧版把 result 又插回
                // 背包 ⇒ 净消耗 0（表现：喂了很多次，药水一瓶没少）。这里 taken 已从背包取出、
                // **不再插回** = 显式净消耗 1，容器按原版口径返还：物品自己交了别的容器就用它的，
                // 否则补一个空玻璃瓶。
                ItemStack back = (!result.isEmpty() && result.getItem() != drinkShow.getItem())
                        ? result // 物品自己交还了别的容器
                        : new ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE);
                net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, back, false);
                if (useCd) {
                    int maxDur = 0;
                    for (net.minecraft.world.effect.MobEffectInstance e : potionEffectsOf(drinkShow)) {
                        maxDur = Math.max(maxDur, e.getDuration());
                    }
                    this.markPotionUsed(
                            potionCdKey(maid.getUUID(), potionKey(drinkShow)),
                            maid.level().getGameTime(), maxDur > 0 ? maxDur : 60);
                }
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                com.maidsmart.combat.BombPose.showGated(maid, drinkShow); // 副手举一下这瓶药水
                playSoundAt(ally, "minecraft:entity.generic.drink");
                return "喂了" + label + "药水";
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return null;
    }

    /** 早期内部六：给附近受伤/着火的姐妹女仆丢药水（治疗/再生；着火先抗火）
     *  早期内部八（反馈："把套给主人的支援方案全复刻一部分给女仆，主人更高优先级"）：
     *  互助链对齐主人链——着火抗火 → 负面效果（牛奶/蜂蜜）→ 低血（治疗/金苹果/
     *  再生/喂食）。主人链永远先跑完（tick 里顺序固定），同 tick 主人有需求时
     *  互助轮空。 */
    private void aidMaidSisters(ServerLevel level, EntityMaid maid, long gameTime) {
        // 早期内部：女仆互助总开关——关掉后女仆只管主人，不互相支援（两个调用点共用此门）
        if (!com.maidsmart.config.MaidSmartConfig.AID_MAID_MUTUAL.get()) {
            return;
        }
        try {
            // 早期内部十六（审查 P1-4）：互助链独立 CD（3 秒）——旧版无任何节流：
            // 本方法在 tick 里被调用两次（主人不在分支 + 主链尾部），每 tick 全量扫描
            // 16 格内姐妹（N 只互邻时 O(N²)/tick），金苹果/喂食 fallback 同样每 tick
            // 连发清空背包。CD 与主人链共用 setAidCooldown（同一个女仆同一份间隔）。
            java.util.UUID maidId = maid.getUUID();
            Integer c = this.aidCds.get(maidId);
            if (c != null && c > 0) {
                return; // 主链已设的投喂间隔内互助也让位（本 tick 主链 return 时 aidCds
                // 不递减——互助链不消耗间隔计数，纯让位判定）
            }
            // 早期内部一百二十六（反馈："女仆没有可支援道具却会说话，系统提示喂了
            // 空气"）：白名单预检——背包+双手连一样能用的支援物品（药水/金苹果/牛奶/
            // 蜂蜜/FOODS 食物）都没有就整轮跳过：不说话、不扫描、不消耗。旧版依赖各
            // 分支返回 null，但手上的【活引用】会被同 tick 其他系统（隐藏物品槽/任务
            // 换手）清空或替换，feedSisterFood 会把空栈当"喂了空气"播报。预检是硬门槛：
            // 没道具 = 不支援 = 静默。
            if (!this.hasAidItemAtAll(maid)) {
                return;
            }
            for (EntityMaid sister : level.getEntitiesOfClass(EntityMaid.class,
                    maid.getBoundingBox().inflate(16.0))) {
                if (sister == maid || !sister.isAlive() || sister.getOwner() != maid.getOwner()) {
                    continue; // 自己/死了/不是同主人的女仆
                }
                // R1455：已经打过天使的复仇/反叛女仆不算「姐妹」——她正在挨打，不能再喂她
                // R1457：敌对女仆（复仇女仆 RevengeMaidEntity implements Enemy）即使没打过她
                // 也不是姐妹；否则「同主人 = null」会让天使把野生复仇女仆当成自己人喂食。
                if (sister instanceof net.minecraft.world.entity.monster.Enemy) {
                    continue;
                }
                if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                        && angel.isThreat(sister)) {
                    continue;
                }
                double hpRatio2 = sister.getHealth() / Math.max(1.0f, sister.getMaxHealth());
                String action = null; // 早期内部三十二：本轮支援的具体动作描述（系统字幕用）
                // 【亡灵支援后门】诡厄亡灵系女仆（骷髅/僵尸仆从等 isInvertedHealAndHarm）同样
                //   适用"生死颠倒"规则——见 aidFriendlyUnits 同款判据与 HARMING_POTIONS。
                boolean undead = isInvertedHeal(sister);
                // 早期内部八百一十七：配置开关「支援亡灵单位」——关掉 = 支援链完全跳过亡灵目标
                // （两张支援分类表原样保留，只是不再对亡灵动手）。
                if (undead && !com.maidsmart.config.MaidSmartConfig.AID_UNDEAD_UNITS.get()) {
                    continue;
                }
                boolean aided = false;
                // 1. 着火 → 抗火药水（与主人链同顺序：情境保命最先）
                if (sister.isOnFire() && !this.hasEffectOn(sister, "minecraft:fire_resistance")) {
                    if (this.throwPotionTo(level, maid, sister, FIRE_RESIST_POTIONS, "抗火", false) >= 0) {
                        action = "扔了抗火药水";
                    }
                }
                // 2. 负面效果 → 牛奶（全解；有增益时改蜂蜜，同主人链规则）
                if (action == null && this.hasNegativeEffectOn(sister)) {
                    action = this.feedSisterMilkOrHoney(maid, sister);
                }
                // 3. 低血 → 治疗链（喷溅治疗 → 金苹果 → 再生 → 喂食），同主人链顺序
                boolean lowHp2 = action == null
                        && hpRatio2 < com.maidsmart.config.MaidSmartConfig.AID_HEALTH_THRESHOLD.get();
                if (lowHp2 && undead) {
                    // 【亡灵专属池】伤害药水(即时回血) → 后门金苹果 → 后门饮用型伤害药水
                    float hpBefore = sister.getHealth();
                    if (this.throwPotionTo(level, maid, sister, HARMING_POTIONS, "伤害", true) >= 0) {
                        action = "扔了伤害药水";
                        aided = true;
                    }
                    if (action == null) {
                        action = this.useGoldenAppleOnUndead(maid, sister);
                        aided = action != null; // 同上：缺这两处 aided
                    }
                    if (action == null) {
                        action = this.feedDrinkablePotionTo(maid, sister, HARMING_POTIONS, "伤害", true);
                        aided = action != null;
                    }
                    // 早期内部八百一十七续：同上——前后血量日志（瞬时效果不显示在效果栏）
                    if (action != null) {
                        com.maidsmart.tool.PromaidLog.log("亡灵支援",
                                com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + action
                                        + " → 姐妹血量 " + hpBefore + " → " + sister.getHealth());
                    }
                } else if (lowHp2) {
                    if (this.throwPotionTo(level, maid, sister, HEAL_POTIONS, "治疗", true) >= 0) {
                        action = "扔了治疗药水";
                    }
                    if (action == null) {
                        action = this.useGoldenAppleOn(maid, sister);
                    }
                    if (action == null
                            && this.throwPotionTo(level, maid, sister, REGEN_POTIONS, "再生", true) >= 0) {
                        action = "扔了再生药水";
                    }
                    // 早期内部二百四十二（反馈："女仆互助之间会传递喝的药水吗？不会的话
                    // 改一下"）：低血链补【饮用型药水直接喂】——喷溅/滞留扔完、金苹果/再生
                    // 都没有时，普通治疗药水直接喂给姐妹（强制饮用，效果即时生效）。
                    // 与主人链同口径：都是直接喂，效果即时生效。
                    if (action == null) {
                        action = this.feedDrinkablePotionTo(maid, sister, HEAL_POTIONS, "治疗", true);
                    }
                    if (action == null) {
                        action = this.feedSisterFood(maid, sister);
                    }
                }
                // 早期内部二百四十二（反馈："女仆战斗时也应该可以传递食物"）：
                // 战斗支援——姐妹正在战斗（脑内有攻击目标）且血不满时喂食（回血+饱食，
                // 战斗续航）。低血链已喂过则跳过（action != null 短路）；血满但战斗中
                // 也喂（战斗消耗大，提前补）。【亡灵不吃普通食物】——跳过这一段。
                if (action == null && !undead && sisterFighting(sister)
                        && sister.getHealth() < sister.getMaxHealth()) {
                    action = this.feedSisterFood(maid, sister);
                }
                if (action != null) {
                    // 早期内部三十二（反馈：消息不再固定"药水来了"——牛奶/蜂蜜/食物
                    // 也说药水不真实）：气泡改通用文案 + 绿色系统字幕记录具体支援
                    // 内容（与喂主人 [maid_smart] 绿色字幕同款显示方式）
                    // 【亡灵特殊语音】真的用了亡灵专属池时才播"我知道这在对你有用！"
                    maid.getChatBubbleManager().addTextChatBubble(undead && aided
                            ? "我知道这在对你有用！" : "姐妹挺住，我来帮你！");
                    String sisterName = sister.getDisplayName() != null
                            ? sister.getDisplayName().getString() : "姐妹女仆";
                    String maidName = maid.getDisplayName() != null
                            ? maid.getDisplayName().getString() : "女仆";
                    // 早期内部二百七十四：建造女仆静默非建造字幕（气泡已由 mixin 拦）
                    if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                        for (net.minecraft.server.level.ServerPlayer viewer :
                                level.players()) {
                            viewer.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                    "\u00a7a[maid_smart] " + maidName + " 支援了 " + sisterName
                                            + "：" + action));
                        }
                    }
                    this.setAidCooldown(maidId, 60); // 互助成功同样 3 秒间隔
                    return; // 每轮最多救一个
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /** 早期内部八：姐妹身上是否有需要解除的负面效果（清单同主人链） */
    private static boolean hasNegativeEffectOn(net.minecraft.world.entity.LivingEntity target) {
        try {
            for (net.minecraft.world.effect.MobEffectInstance eff : target.getActiveEffects()) {
                net.minecraft.resources.ResourceLocation key =
                        net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(eff.getEffect().value());
                if (key != null && NEGATIVE_EFFECTS.contains(key.toString())) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /**
     * 早期内部八：喂姐妹牛奶/蜂蜜——牛奶直接 clearAllEffects（女仆没有
     * "不想被清增益"的玩家心智，有增益也照喂——战场实用主义：负面掉血比增益
     * 更致命），空桶返还；没有牛奶退蜂蜜（只解中毒，但蜂蜜走喂食回饱食）。
     * 早期内部三十二：返回值从 boolean 改 String——null=没喂成，非 null=
     * 具体动作描述（系统字幕"女仆支援了姐妹：喂了牛奶"用）。
     */
    private String feedSisterMilkOrHoney(EntityMaid maid, EntityMaid sister) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：牛奶/蜂蜜
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.HONEY_BOTTLE
                        || "minecraft:milk_bucket".equals(String.valueOf(
                                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()))), -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.parse("minecraft:milk_bucket"));
            if (milk != null) {
                for (int i = 0; i < inv.getSlots(); i++) {
                    ItemStack stack = inv.getStackInSlot(i);
                    if (stack.isEmpty() || stack.getItem() != milk) {
                        continue;
                    }
                    // 早期内部八百一十七：支援物品分类表门禁（姐妹牛奶·对策类）
                    if (!MaidSupportPolicy.allow(stack, isInvertedHeal(sister), MaidSupportPolicy.Ctx.COUNTER)) {
                        continue;
                    }
                    ItemStack milkShow = stack.copy(); // 扣料前快照（副手举它）
                    inv.extractItem(i, 1, false);
                    sister.removeAllEffects(); // removeAllEffects（全解）
                    // 空桶返还喂食者背包
                    net.minecraft.world.item.Item bucket = net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .get(net.minecraft.resources.ResourceLocation.parse("minecraft:bucket"));
                    if (bucket != null) {
                        net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                                inv, new ItemStack(bucket), false);
                    }
                    maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    com.maidsmart.combat.BombPose.showGated(maid, milkShow); // 副手举一下这桶牛奶
                    // 早期内部三十二：喝牛奶音效（旧版静默——手搓效果路径没有
                    // 任何反馈，反馈："没有音效这一点很难受"）
                    playSoundAt(sister, "minecraft:entity.generic.drink");
                    return "喂了牛奶（负面全解）";
                }
            }
                // 蜂蜜：解中毒（removeEffect removeEffect）+ 真实进食回饱食
                net.minecraft.world.item.Item honey = net.minecraft.world.item.Items.HONEY_BOTTLE;
                for (int i = 0; i < inv.getSlots(); i++) {
                    ItemStack stack = inv.getStackInSlot(i);
                    if (stack.isEmpty() || stack.getItem() != honey) {
                        continue;
                    }
                    // 早期内部八百一十七：支援物品分类表门禁（姐妹蜂蜜·对策类）
                    if (!MaidSupportPolicy.allow(stack, isInvertedHeal(sister), MaidSupportPolicy.Ctx.COUNTER)) {
                        continue;
                    }
                    ItemStack taken = inv.extractItem(i, 1, false);
                    if (taken.isEmpty()) {
                        continue;
                    }
                    // eat = LivingEntity.eat(Level, ItemStack)——真实进食
                    //（女仆框架 女仆进食同款入口：食物效果+音效+粒子，比手搓 FoodData 通用）
                    // 那一记"吃食物回血"（与她自己喝蜂蜜瓶完全同口径）。
                    // 【必须传快照】eat() 末尾 shrink(1)，taken 之后就是空栈（同 feedSisterFood）。
                    // 食物，与旧版 eat() 完全等价；统一走这个入口后，"吃完不消失"的遗物类
                    // 食物就不会被手搓的消耗毁掉）。没被消耗就放回背包，别让它凭空消失。
                    ItemStack honeyFed = taken.copy(); // 给 女仆框架 回血桥的快照（进食会把栈吃空）
                    int honeyEaten = com.maidsmart.combat.MaidMealBridge.eatByItemLogic(sister, taken);
                    if (honeyEaten == 0) {
                        net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, taken, false);
                        continue;
                    }
                    com.maidsmart.combat.MaidMealBridge.applySelfEatingEffect(sister, honeyFed);
                    // 早期内部三十四修复（反馈："喂其他女仆蜂蜜没有效果，解不了
                    // 中毒；对主人的路径仍然生效"）：eat() 只加饱食/食物效果——
                    // 原版"喝蜂蜜解中毒"发生在 HoneyBottleItem.finishUsingItem
                    //（玩家喝完才触发），eat() 不经过它 → 姐妹中毒不解。主人链
                    // feedFoodDirect 里是手搓的 removeEffect(poison) 才生效的。这里
                    // 补同款解中毒（removeEffect = removeEffect）。
                    sister.removeEffect(net.minecraft.world.effect.MobEffects.POISON);
                    // 早期内部三十二：喝蜂蜜音效（eat() 对非玩家实体不出声）
                    playSoundAt(sister, "minecraft:entity.generic.drink");
                    // 早期内部十六（审查 P3）：蜂蜜玻璃瓶返还喂食者背包——
                    // 旧版吃完蜂蜜不返还瓶子（主人链 feedFoodDirect 有返还逻辑，
                    // 姐妹链漏了），物品凭空消失
                    net.minecraft.world.item.Item bottle = net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .get(net.minecraft.resources.ResourceLocation.parse("minecraft:glass_bottle"));
                    if (bottle != null) {
                        net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                                inv, new ItemStack(bottle), false);
                    }
                    maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    com.maidsmart.combat.BombPose.showGated(maid, honeyFed); // 副手举一下这瓶蜂蜜
                    return "喂了蜂蜜瓶（解中毒+回饱食）";
                }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return null;
    }

    /** 早期内部三十二：在目标位置播通用音效（姐妹链喝牛奶/吃金苹果等手搓
     *  效果路径的补声——只对服务端播，客户端按距离衰减正常听到） */
    private static void playSoundAt(net.minecraft.world.entity.Entity at, String soundId) {
        try {
            net.minecraft.sounds.SoundEvent snd = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT
                    .get(net.minecraft.resources.ResourceLocation.parse(soundId));
            if (snd != null) {
                at.level().playSound(null, at.blockPosition(), snd,
                        net.minecraft.sounds.SoundSource.NEUTRAL, 1.0f, 1.0f);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /** 早期内部八：金苹果给姐妹（附魔优先；效果同 useGoldenApple，目标换人）
     *  早期内部三十二：返回值 boolean → String（动作描述），补吃苹果音效 */
    private String useGoldenAppleOn(EntityMaid maid, EntityMaid sister) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：金苹果/附魔金苹果
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE
                        || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（喂姐妹金苹果·回复类）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(sister), MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) {
                    bestSlot = i;
                    enchanted = true;
                    break;
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) {
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return null;
            }
            ItemStack appleShow = inv.getStackInSlot(bestSlot).copy(); // 扣料前留快照
            inv.extractItem(bestSlot, 1, false);
            applyEffect(sister, "minecraft:absorption", 2400, enchanted ? 3 : 0);
            applyEffect(sister, "minecraft:regeneration", enchanted ? 600 : 100, enchanted ? 4 : 1);
            if (enchanted) {
                applyEffect(sister, "minecraft:damage_resistance", 6000, 0);
                applyEffect(sister, "minecraft:fire_resistance", 6000, 0);
            }
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.maidsmart.combat.BombPose.showGated(maid, appleShow); // 副手举一下这颗金苹果
            // 早期内部三十二：吃金苹果音效（旧版手搓效果路径无声）
            playSoundAt(sister, "minecraft:entity.generic.eat");
            return enchanted ? "喂了附魔金苹果" : "喂了金苹果";
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return null;
        }
    }

    /** 【亡灵专属池】金苹果给亡灵女仆——再生走强制后门，见 {@link #applyGoldenAppleForUndead}。 */
    private String useGoldenAppleOnUndead(EntityMaid maid, EntityMaid sister) {
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE
                        || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（亡灵姐妹专属池·回复类）
                if (!MaidSupportPolicy.allow(stack, true, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) {
                    bestSlot = i;
                    enchanted = true;
                    break;
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) {
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return null;
            }
            ItemStack appleShow = inv.getStackInSlot(bestSlot).copy();
            inv.extractItem(bestSlot, 1, false);
            applyGoldenAppleForUndead(sister, enchanted);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.maidsmart.combat.BombPose.showGated(maid, appleShow);
            playSoundAt(sister, "minecraft:entity.generic.eat");
            return enchanted ? "喂了附魔金苹果（亡灵专供）" : "喂了金苹果（亡灵专供）";
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return null;
        }
    }

    /** 早期内部八：喂姐妹治疗食物（按饱和度择优，手持也认——同主人链）
     *  早期内部三十二：返回值 boolean → String（动作描述，系统字幕用） */
    private String feedSisterFood(EntityMaid maid, EntityMaid sister) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：可投喂食物
        com.maidsmart.tool.MaidExtraContainer.pull(maid, com.maidsmart.action.EmotionalActionExecutor::isFeedableFood, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            int bestSlot = -1;
            double bestSat = -1.0;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                if (!com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(stack)) {
                    continue;
                }
                // 早期内部五百七十九：冷却中的食物跳过（见 MaidMealBridge.onFeedCooldown）
                if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(sister, stack)) {
                    continue;
                }
                double sat = com.maidsmart.action.EmotionalActionExecutor.foodSaturation(stack, sister);
                if (sat > bestSat) {
                    bestSat = sat;
                    bestSlot = i;
                }
            }
            // 手持食物（金苹果已在前面分支处理；这里拿普通食物）
            ItemStack handItem = null;
            double handSat = -1.0;
            int handIdx = -1;
            for (int h = 0; h < 2; h++) {
                ItemStack hs = h == 0 ? maid.getMainHandItem() : maid.getOffhandItem();
                if (hs.isEmpty()) {
                    continue;
                }
                if (!com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(hs)) {
                    continue;
                }
                // 早期内部五百七十九：冷却中的食物跳过（同背包扫描）
                if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(sister, hs)) {
                    continue;
                }
                double sat = com.maidsmart.action.EmotionalActionExecutor.foodSaturation(hs, sister);
                if (sat > handSat) {
                    handSat = sat;
                    // 早期内部一百二十六：存【快照】而非活引用——getMainHandItem/getOffhandItem
                    // 返回的是手上真实栈对象，同 tick 其他系统（隐藏物品槽/任务换手）
                    // 会原地清空它；活引用到消耗时已空 → 空栈当食物喂 → 系统播报
                    // "喂了空气"。快照在扫描时刻固定内容，消耗时再核对当前手。
                    handItem = hs.copy();
                    handIdx = h;
                }
            }
            if (bestSlot < 0 && handItem == null) {
                return null;
            }
            ItemStack toGive;
            String foodName;
            ItemStack live;
            if (handItem != null && handSat >= bestSat) {
                toGive = handItem;
                if (toGive.isEmpty()) {
                    return null; // 扫描后手上已被清空——不支援、不播报、不消耗
                }
                // 消耗前核对：当前手上还是同种食物才吃（防同 tick 手被换走，
                // 误把新物品当成旧食物吃掉）
                live = handIdx == 0 ? maid.getMainHandItem() : maid.getOffhandItem();
                if (live.isEmpty() || !live.is(toGive.getItem())) {
                    return null;
                }
            } else {
                // 早期内部五百七十九：**不再 extractItem** —— 直接拿槽位里的真栈，
                // 让物品自己的 finishUsingItem 原地决定消耗（extract 会把
                // "吃完不消失"的遗物提前从背包里摘走）
                live = inv.getStackInSlot(bestSlot);
                if (live.isEmpty()) {
                    return null;
                }
            }
            // 冷却中的食物不喂：遗物类食物自己不消耗（它自己的冷却多半只对玩家生效），
            // 不挡一下会被互助链每 3 秒反复触发（见 MaidMealBridge.eatByItemLogic）
            if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(sister, live)) {
                return null;
            }
            // 名字在进食前读（进食会把栈吃空，读晚了拿到的是"空气"）
            foodName = live.getHoverName().getString();
            // 真实进食（早期内部五百七十九换成**物品自己的 finishUsingItem**）：普通食物等价于
            // 原来的 eat()，而重写过 finishUsingItem 的物品（例：奇异饰品「永恒牛排」
            // artifacts:eternal_steak）才会走它自己的"吃副本 + 上冷却 + 原栈不消耗"逻辑。
            // 早期内部五百四十五【补上 女仆框架 那一记回血】：女仆框架 的"吃食物回血"不在 eat() 里，
            // 而在餐食系统（DefaultMaidHealSelfMeal.onMaidEat）——只有真的吃掉一份时才补调
            // HEAL_MEAL（没被消耗的遗物类不给回血，否则那件遗物就成了无限回血器）。
            // 【必须传快照】进食会把栈吃空，直接传 live 会被 Bridge 判空而整段跳过（静默失效）。
            ItemStack fed = live.copy();
            int consumed = com.maidsmart.combat.MaidMealBridge.eatByItemLogic(sister, live);
            if (consumed > 0) {
                com.maidsmart.combat.MaidMealBridge.applySelfEatingEffect(sister, fed);
            }
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.maidsmart.combat.BombPose.showGated(maid, fed); // 副手举一下这份食物
            return consumed > 0 ? "喂了" + foodName : "喂了" + foodName + "（遗物类食物，用完不消失）";
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return null;
    }

    /**
     * 早期内部二百四十二（反馈："女仆互助之间会传递喝的药水吗？不会的话改一下"）：
     * 普通（饮用型）药水【直接喂给姐妹】——旧版互助链只投喷溅/滞留型（throwPotionTo
     * 只认 Splash/Lingering），饮用型药水从不传递（旧版主人链也只塞背包，两条链都不直接喂）。
     * 强制饮用：item.finishUsingItem（finishUsingItem）对姐妹实体生效——治疗/抗火等效果
     * 直接加上，空玻璃瓶返还喂食者背包。useCd=true 时走同种药水 CD（与投掷共用
     * potionKey 种类 CD，防喷溅刚扔完又喂一瓶）。
     */
    private String feedDrinkablePotionTo(EntityMaid maid, EntityMaid sister,
                                         java.util.Set<String> potionNames, String label, boolean useCd) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：饮用型药水
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() instanceof net.minecraft.world.item.PotionItem, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.PotionItem)) {
                    continue;
                }
                if (!this.isPotionOf(stack, potionNames)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（喂姐妹喝药水·治疗/处境共用口）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(sister), MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                if (useCd && !this.potionReady(
                        potionCdKey(maid.getUUID(), potionKey(stack)), maid.level().getGameTime())) {
                    continue;
                }
                ItemStack taken = inv.extractItem(i, 1, false);
                if (taken.isEmpty()) {
                    continue;
                }
                ItemStack drinkShow = taken.copy(); // 快照（副手举它）
                // 强制饮用：finishUsingItem 对姐妹生效（效果直接加上）
                ItemStack result = taken.getItem().finishUsingItem(taken, sister.level(), sister);
                // 早期内部八百一十七·十三【根因·javap 实证，1.20.1/1.21.1 同构】：PotionItem 的消耗被
                // if (player != null) 包着——目标不是玩家时原栈**原样返回**。旧版把 result 又插回
                // 背包 ⇒ 净消耗 0（表现：喂了很多次，药水一瓶没少）。这里 taken 已从背包取出、
                // **不再插回** = 显式净消耗 1，容器按原版口径返还：物品自己交了别的容器就用它的，
                // 否则补一个空玻璃瓶。
                ItemStack back = (!result.isEmpty() && result.getItem() != drinkShow.getItem())
                        ? result // 物品自己交还了别的容器
                        : new ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE);
                net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, back, false);
                if (useCd) {
                    int maxDur = 0;
                    for (net.minecraft.world.effect.MobEffectInstance e :
                            potionEffectsOf(drinkShow)) {
                        maxDur = Math.max(maxDur, e.getDuration());
                    }
                    this.markPotionUsed(
                            potionCdKey(maid.getUUID(), potionKey(drinkShow)),
                            maid.level().getGameTime(), maxDur > 0 ? maxDur : 60);
                }
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                com.maidsmart.combat.BombPose.showGated(maid, drinkShow); // 副手举一下这瓶药水
                playSoundAt(sister, "minecraft:entity.generic.drink");
                return "喂了" + label + "药水";
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return null;
    }

    /** 早期内部二百四十二：姐妹是否正在战斗（脑内有攻击目标记忆）——战斗时喂食支援 */
    private static boolean sisterFighting(EntityMaid sister) {
        try {
            return sister.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isPresent();
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /**
     * 早期内部六：投掷药水给【任意 LivingEntity 目标】（女仆互助用）——
     * 与 throwPotionToOwner 同款择优+追踪弹，只是目标从主人换成姐妹女仆。
     */
    private int throwPotionTo(ServerLevel level, EntityMaid maid,
                              net.minecraft.world.entity.LivingEntity target,
                              java.util.Set<String> potionNames, String label, boolean useCd) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：投掷型药水
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() instanceof net.minecraft.world.item.SplashPotionItem
                        || s.getItem() instanceof net.minecraft.world.item.LingeringPotionItem, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            int bestScore = -1;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.SplashPotionItem
                        || stack.getItem() instanceof net.minecraft.world.item.LingeringPotionItem)) {
                    continue;
                }
                if (!this.isPotionOf(stack, potionNames)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（投掷给姐妹/友军·治疗/处境共用口）
                if (!MaidSupportPolicy.allow(stack, isInvertedHeal(target), MaidSupportPolicy.Ctx.TREAT)) {
                    continue;
                }
                if (useCd && !this.potionReady(
                        potionCdKey(maid.getUUID(), potionKey(stack)), level.getGameTime())) {
                    continue;
                }
                int score = potionStrength(stack);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return -1;
            }
            ItemStack stack = inv.getStackInSlot(bestSlot);
            ItemStack potionStack = stack.copy(); // 快照（extract 前复制，防槽位变动）
            // 早期内部二百五十（反馈："干脆就省去那些繁文缛节吧。只要触发扔药水
            // 这个事件，那就给予效果，滞留型则是在目标旁边生成对应的药水效果。然后
            // 会有一个药水抛出的动画就可以了"）：不再投掷实体——触发即生效。
            // ① 消耗药水 + 摆臂动画（抛药水动作）；② 滞留型（LingeringPotionItem）
            // → 目标旁边生成 AreaEffectCloud（半径 3，setPotion + addEffect，持续到
            // 效果结束）；③ 其他形态（喷溅/普通）→ 直接给目标施加所有效果。
            inv.extractItem(bestSlot, 1, false);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            // 早期内部二百五十一/二百五十四：抛药水动画（纯观感）——实际药水
            // 完整复制抛物线飞向目标（形态+效果与真实投掷视觉一致）
            this.throwPotionAnimate(level, maid, target, potionStack);
            int maxDur = 0;
            boolean lingering = potionStack.getItem() instanceof net.minecraft.world.item.LingeringPotionItem;
            if (lingering) {
                // 早期内部二百五十九（反馈："滞留药水药水效果云还是没做好"）：
                // 云参数全面对齐原版 ThrownPotion.makeAreaOfEffectCloud（字节码实证）。旧版
                // cloud.m_19714_(maxDur) 注释写"setDuration"——实际是 setColor（写
                // 颜色数据槽）！把时长当颜色写入 → 云永远是 maxDur/600 解析出的
                // 暗色怪云（看起来像无效云）。真正的 setDuration 是 setDuration。
                // 同时补 setWaitTime(10)/setRadiusOnFall(-0.5f)/setRadiusPerTick
                // (-r/dur)：waitTime 后云从 0 半径长到 3.0，与真实滞留云外观一致。
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(level,
                                target.getX(), target.getY(), target.getZ());
                cloud.setRadius(3.0f);  // setRadius
                cloud.setRadiusOnUse(-0.5f); // setRadiusOnFall（原版同款）
                cloud.setWaitTime(10);    // setWaitTime（0.5 秒后开始生效/成长）
                cloud.setPotionContents(new net.minecraft.world.item.alchemy.PotionContents(
                        com.maidsmart.brew.PotionCompat.holderOf(potionStack))); // setPotion（云颜色由 updateColor 按药水自动算出）
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(potionStack)) {
                    cloud.addEffect(new net.minecraft.world.effect.MobEffectInstance(e));
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                int cloudDur = maxDur > 0 ? maxDur : 600;
                cloud.setRadiusPerTick(-3.0f / cloudDur); // setRadiusPerTick（原版 = -radius/duration）
                cloud.setDuration(cloudDur);         // setDuration
                level.addFreshEntity(cloud);
            } else {
                // 早期内部二百五十二/二百五十三：forceAddEffect 强制施加（跳过同类
                // 拒绝规则）+ entity_effect 药水粒子 + 日志验证；效果读取用
                // potionEffectsOf（Potion 字段 + 自定义弹药效果 合并——旧版
                // m_43571_ 只读 自定义弹药效果，再生/治疗等标准药水效果在 Potion
                // 注册表里，读出来恒为空 → 效果从第一次就没加上）
                int applied = 0;
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(potionStack)) {
                    if (target.addEffect(new net.minecraft.world.effect.MobEffectInstance(e), maid)) {
                        applied++;
                    }
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                if (applied > 0) {
                    AngelVfx.send(level, net.minecraft.core.particles.ColorParticleOption.create(net.minecraft.core.particles.ParticleTypes.ENTITY_EFFECT, 0x385DC6),
                            target.getX(), target.getY(1.0), target.getZ(),
                            20, 0.4, 0.3, 0.4, 0.6);
                    LOGGER.info("aid-maid effect: potion={} applied={} target={}",
                            potionKey(potionStack), applied, target.getUUID());
                }
            }
            if (useCd) {
                this.markPotionUsed(
                        potionCdKey(maid.getUUID(), potionKey(potionStack)),
                        level.getGameTime(), maxDur > 0 ? maxDur : 60);
            }
            LOGGER.info("aid-maid cast: label={} potion={} target={} lingering={}",
                    label, potionKey(potionStack), target.getUUID(), lingering);
            return Math.max(60, Math.min(maxDur > 0 ? maxDur : 60, 12000));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return -1;
    }

    private void ownerBuffChain(ServerLevel level, EntityMaid maid, ServerPlayer owner,
                                boolean aided, java.util.UUID maidId) {
        if (!aided && this.ownerInDanger(level, owner)
                && !owner.hasEffect(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST) // strength
                && !owner.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED)) { // swiftness
            if (this.throwPotionToOwner(level, maid, owner, BUFF_POTIONS, "增益", true, MaidSupportPolicy.Ctx.BUFF) >= 0
                    || this.giveDrinkablePotion(maid, owner, BUFF_POTIONS, "增益", true, MaidSupportPolicy.Ctx.BUFF) >= 0) {
                aided = true;
            }
        }
        if (aided) {
            this.setAidCooldown(maidId, 60); // 3 秒投掷间隔（早期内部g12：按女仆记）
        }
    }

    /** 早期内部g：主人 16 格内是否有敌对生物（给增益药水助战的条件）
     *  早期内部三百四十六（反馈："只要是 target=主人/女仆的都会被额外列入
     *  威胁"）：并入行为化口径——锁定主人/主人任意女仆的 Mob（发狂的狼/魔改
     *  生物）也算危险，主人被狼追时女仆照常扔力量/迅捷助战。 */
    private boolean ownerInDanger(ServerLevel level, ServerPlayer owner) {
        try {
            if (!level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                    owner.getBoundingBox().inflate(16.0)).isEmpty()) {
                return true;
            }
            for (net.minecraft.world.entity.Mob mob : level.getEntitiesOfClass(
                    net.minecraft.world.entity.Mob.class, owner.getBoundingBox().inflate(16.0))) {
                if (mob instanceof EntityMaid || !mob.isAlive()) {
                    continue; // 女仆之间不打 / 死的不算
                }
                net.minecraft.world.entity.LivingEntity t = mob.getTarget(); // getTarget
                if (t == owner || (t instanceof EntityMaid tm && tm.getOwner() == owner)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", e); return false;
        }
    }

    /**
     * ① 择优：强效/长效优先（strong_healing > healing；long_regeneration >
     * strong_regeneration > regeneration；long_fire_resistance > fire_resistance），
     * 不再按槽位顺序取第一个；
     * ② 早期内部二百五十（反馈："干脆就省去那些繁文缛节吧。只要触发扔药水这个
     * 事件，那就给予效果，滞留型则是在目标旁边生成对应的药水效果。然后会有一个药水
     * 抛出的动画就可以了"）：触发即生效——不再投掷实体（历次投掷实体方案均被实测 否决：追踪乱飞/抛物线扔歪/落地不生效）。消耗 + 摆臂动画（抛药水动作）；滞留型 → 主人旁边生成 AreaEffectCloud；其他形态 → 直接给主人施加所有效果。
     */
    private int throwPotionToOwner(ServerLevel level, EntityMaid maid, ServerPlayer owner,
                                    java.util.Set<String> potionNames, String label, boolean useCd,
                                    MaidSupportPolicy.Ctx ctx) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：投掷型药水
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() instanceof net.minecraft.world.item.SplashPotionItem
                        || s.getItem() instanceof net.minecraft.world.item.LingeringPotionItem, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            int bestScore = -1;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                // 早期内部g4：投掷【只选喷溅/滞留型】——饮用型扔出去不施加效果
                //（原版 ThrownPotion 扔饮用型只是碎瓶子），饮用型走直接喂
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.SplashPotionItem
                        || stack.getItem() instanceof net.minecraft.world.item.LingeringPotionItem)) {
                    continue;
                }
                if (!this.isPotionOf(stack, potionNames)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（给主人投掷·治疗/处境共用口）
                if (!MaidSupportPolicy.allow(stack, false, ctx)) {
                    continue;
                }
                // 早期内部g13：useCd=false（着火/溺水情境）不走 CD——情境药水的
                // 正门是"主人身上效果判定"（调用处 hasEffectOn），效果没了立即
                // 重投；CD 只用于治疗/再生/增益（无"身上效果"概念的场景）
                if (useCd && !this.potionReady(
                        potionCdKey(maid.getUUID(), potionKey(stack)), level.getGameTime())) {
                    continue;
                }
                int score = potionStrength(stack);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return -1;
            }
            ItemStack stack = inv.getStackInSlot(bestSlot);
            ItemStack potionStack = stack.copy(); // 快照（extract 前复制，防槽位变动）
            // 早期内部二百五十：触发即生效（同 throwPotionTo 口径）——不再投掷
            // 实体。消耗 + 摆臂动画；滞留型 → 主人旁边生成 AreaEffectCloud（半径 3，
            // setPotion + addEffect，持续到效果结束）；其他形态 → 直接给主人施加所有
            // 效果。（原版"抛药水"的动作观感由摆臂动画保留。）
            inv.extractItem(bestSlot, 1, false);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            // 早期内部五百九十七【副手举一下这瓶药水】：她这一下真在用的是它
            com.maidsmart.combat.BombPose.showGated(maid, potionStack);
            // 早期内部二百五十一/二百五十四：抛药水动画（纯观感）——实际药水
            // 完整复制抛物线飞向主人（形态+效果与真实投掷视觉一致）
            this.throwPotionAnimate(level, maid, owner, potionStack);
            int maxDur = 0;
            boolean lingering = potionStack.getItem() instanceof net.minecraft.world.item.LingeringPotionItem;
            if (lingering) {
                // 早期内部二百五十九：同 throwPotionTo——m_19714_ 实际是 setColor 不是
                // setDuration（旧版把时长当颜色 → 暗色怪云）；setDuration 是 setDuration。
                // 参数对齐原版 ThrownPotion.makeAreaOfEffectCloud：waitTime 10、radiusOnFall -0.5、
                // radiusPerTick -3/dur、Potion 字段效果（自动算紫色）+ 自定义弹药效果。
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(level,
                                owner.getX(), owner.getY(), owner.getZ());
                cloud.setRadius(3.0f);  // setRadius
                cloud.setRadiusOnUse(-0.5f); // setRadiusOnFall（原版同款）
                cloud.setWaitTime(10);    // setWaitTime（0.5 秒后开始生效/成长）
                cloud.setPotionContents(new net.minecraft.world.item.alchemy.PotionContents(com.maidsmart.brew.PotionCompat.holderOf(potionStack))); // setPotion
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(potionStack)) {
                    cloud.addEffect(new net.minecraft.world.effect.MobEffectInstance(e));
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                int cloudDur = maxDur > 0 ? maxDur : 600;
                cloud.setRadiusPerTick(-3.0f / cloudDur); // setRadiusPerTick（原版 = -radius/duration）
                cloud.setDuration(cloudDur);         // setDuration
                level.addFreshEntity(cloud);
            } else {
                // 早期内部二百五十二/二百五十三：同 throwPotionTo——forceAddEffect
                // 强制施加 + entity_effect 药水粒子 + 日志验证；效果读取用
                // potionEffectsOf（Potion 字段 + 自定义弹药效果 合并）
                int applied = 0;
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(potionStack)) {
                    if (owner.addEffect(new net.minecraft.world.effect.MobEffectInstance(e), maid)) {
                        applied++;
                    }
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                if (applied > 0) {
                    AngelVfx.send(level, net.minecraft.core.particles.ColorParticleOption.create(net.minecraft.core.particles.ParticleTypes.ENTITY_EFFECT, 0x385DC6),
                            owner.getX(), owner.getY(1.0), owner.getZ(),
                            20, 0.4, 0.3, 0.4, 0.6);
                    LOGGER.info("aid-owner effect: potion={} applied={} owner={}",
                            potionKey(potionStack), applied, owner.getUUID());
                }
            }
            if (useCd) {
                this.markPotionUsed(
                        potionCdKey(maid.getUUID(), potionKey(potionStack)),
                        level.getGameTime(), maxDur > 0 ? maxDur : 60);
            }
            maid.getChatBubbleManager().addTextChatBubble("主人别怕，" + label + "药水来了！");
            LOGGER.info("aid-owner cast: label={} potion={} ownerDist={} lingering={}",
                    label, potionKey(potionStack),
                    String.format("%.1f", maid.position().distanceTo(owner.position())), lingering);
            com.maidsmart.action.EmotionalActionExecutor.notifyOwnerFed(maid, owner);
            return Math.max(60, Math.min(maxDur > 0 ? maxDur : 60, 12000));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return -1;
    }

    /**
     * 药水强度评分：按**效果等级**（amplifier）而不是注册名里的 {@code strong_}/{@code long_}
     * 前缀排序。整合包/模组的「瞬间治疗 II/III」「瞬间伤害 III」往往没有这些前缀，旧版会给
     * 它们和 I 级同分，于是背包里先扫到哪瓶就用哪瓶（玩家看到的"只会用 I 级"）。
     */
    private static int potionStrength(ItemStack stack) {
        try {
            int bestLevel = 0;
            int bestDuration = 0;
            for (net.minecraft.world.effect.MobEffectInstance e : potionEffectsOf(stack)) {
                bestLevel = Math.max(bestLevel, e.getAmplifier());
                bestDuration = Math.max(bestDuration, e.getDuration());
            }
            // 等级优先（每级 +10），同等级再看持续时间（最多 +9）；喷溅整体优先（+100）。
            int score = 10 + bestLevel * 10 + Math.min(bestDuration / 200, 9);
            if (stack.getItem() instanceof net.minecraft.world.item.SplashPotionItem) {
                score += 100;
            }
            return score;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return 0;
        }
    }

    /**
     * 早期内部g6：给主人的物品优先塞【快捷栏空位】（0-8，主人一眼能看到、马上能
     * 用），快捷栏没空位再走常规背包插入；都放不下返回剩余，空 = 全部放入。
     */
    private ItemStack giveToOwnerHotbarFirst(ServerPlayer owner, ItemStack toGive) {
        try {
            net.neoforged.neoforge.items.IItemHandler mainInv =
                    new net.neoforged.neoforge.items.wrapper.InvWrapper(owner.getInventory());
            // ① 快捷栏 0-8 优先（insertItem 自动堆叠同类 + 填空位）
            for (int s = 0; s < 9 && !toGive.isEmpty(); s++) {
                toGive = mainInv.insertItem(s, toGive, false);
            }
            // ② 快捷栏满 → 常规背包插入（主背包/已有堆叠）
            if (!toGive.isEmpty()) {
                toGive = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(mainInv, toGive, false);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return toGive;
    }

    /** 普通（饮用型）药水 → 直接喂给主人（效果立刻生效，和喂其它生物同一套语义；
     *  不再塞进主人物品栏让主人自己喝）。
     *  早期内部g3：返回该药水最长效果时长（CD），没喂成返回 -1
     *  早期内部g13：useCd=false（着火/溺水情境）不走 CD——效果判定在调用处 */
    private int giveDrinkablePotion(EntityMaid maid, ServerPlayer owner,
                                    java.util.Set<String> potionNames, String label, boolean useCd,
                                    MaidSupportPolicy.Ctx ctx) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：饮用型药水
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() instanceof net.minecraft.world.item.PotionItem, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.PotionItem)) {
                    continue;
                }
                if (!this.isPotionOf(stack, potionNames)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（直接喂主人喝药水·治疗/处境共用口）
                if (!MaidSupportPolicy.allow(stack, false, ctx)) {
                    continue;
                }
                // 早期内部g13：同种药水 CD 内跳过（仅 useCd=true 场景）
                if (useCd && !this.potionReady(
                        potionCdKey(maid.getUUID(), potionKey(stack)),
                        maid.level().getGameTime())) {
                    continue;
                }
                ItemStack taken = inv.extractItem(i, 1, false);
                if (taken.isEmpty()) {
                    continue;
                }
                ItemStack drinkShow = taken.copy(); // 快照：CD/举瓶/日志都用它
                // 直接喂：以主人为 target 走物品自己的完整饮用路径（效果、音效、统计都在原版里）。
                // 目标是玩家时 PotionItem 会自己把空瓶放进主人物品栏，这里绝不能再补一个。
                ItemStack result = taken.getItem().finishUsingItem(taken, owner.level(), owner);
                if (!result.isEmpty()) {
                    // 未消耗（创造模式原栈返回）或物品自带的容器：还回女仆背包，满了落地
                    ItemStack left = net.neoforged.neoforge.items.ItemHandlerHelper
                            .insertItemStacked(inv, result, false);
                    if (!left.isEmpty()) {
                        maid.spawnAtLocation(left, 0.5f);
                    }
                }
                // 早期内部g13：CD 记账【提前到气泡之前】（防气泡异常吞 CD）
                int maxDur2 = 0;
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(drinkShow)) {
                    maxDur2 = Math.max(maxDur2, e.getDuration());
                }
                if (useCd) {
                    this.markPotionUsed(
                            potionCdKey(maid.getUUID(), potionKey(drinkShow)),
                            maid.level().getGameTime(), maxDur2 > 0 ? maxDur2 : 60);
                }
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                com.maidsmart.combat.BombPose.showGated(maid, drinkShow); // 副手举一下这瓶药水
                playSoundAt(owner, "minecraft:entity.generic.drink");
                maid.getChatBubbleManager().addTextChatBubble("主人，药水我直接喂你喝啦～");
                // 早期内部二百七十四：建造女仆静默非建造字幕
                if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                    owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                            "\u00a7a[maid_smart] 女仆喂你喝了" + label + "药水"));
                }
                LOGGER.info("aid-owner drink: label={} potion={}",
                        label, potionKey(drinkShow));
                com.maidsmart.action.EmotionalActionExecutor.notifyOwnerFed(maid, owner);
                return Math.max(60, Math.min(maxDur2 > 0 ? maxDur2 : 60, 12000));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return -1;
    }

    /** 指定物品塞主人背包（牛奶/蜂蜜瓶等；背包满自动退回）。无则 false
     *  早期内部g6：优先塞快捷栏空位 */
    private boolean giveItemToOwner(EntityMaid maid, ServerPlayer owner, String itemId, String bubble) {
        try {
            net.minecraft.world.item.Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .get(net.minecraft.resources.ResourceLocation.parse(itemId));
            if (item == null) {
                return false;
            }
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || stack.getItem() != item) {
                    continue;
                }
                ItemStack toGive = inv.extractItem(i, 1, false);
                ItemStack remain = this.giveToOwnerHotbarFirst(owner, toGive);
                if (!remain.isEmpty()) {
                    net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, remain, false);
                    // 早期内部b：背包满提示
                    // 早期内部d：明确说"我给不了东西"
                    maid.getChatBubbleManager().addTextChatBubble("主人背包满了，我给不了东西（放不进去）……");
                    return false;
                }
                maid.getChatBubbleManager().addTextChatBubble(bubble);
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /**
     * 的动画。但那个仅仅是动画"）：抛药水【纯动画】——从女仆位置按弹道公式抛物线
     * 飞向目标位置。
     * 药水的动画效果吧？而在投掷再生药水的时候，地上的药水云仍然是无效果药水云就
     * 会显得很违和"）：动画药水改用【实际药水完整复制】（同样形态 + 实际 Potion
     * 效果）——旧版用空喷溅药水（setPotion empty）：瓶子是红色空瓶样式、落地只有
     * 白色水花粒子，与"投掷再生药水"的观感完全不符。现在飞出去的就是再生药水瓶 （紫色），落地自然呈现再生药水的碎裂粒子/效果云——与真实投掷视觉一致。 效果重复无害：触发逻辑已用 forceAddEffect 强制施加，动画落地溅射的 addEffect 只会与已有同种效果合并（时长取更长），不叠加。 注意：动画抛掷必须【远距离（>3 格）且目标仍存活】才做——近距离/目标已消失 时抛空药水没有意义（目标位置即女仆脚下/原地）。
     */
    private void throwPotionAnimate(ServerLevel level, EntityMaid maid,
                                    net.minecraft.world.entity.LivingEntity target,
                                    ItemStack potionStack) {
        try {
            if (target == null || !target.isAlive()) {
                return;
            }
            double dx = target.getX() - maid.getX();
            double dz = target.getZ() - maid.getZ();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len <= 3.0) {
                return; // 近距离不做动画（目标就在身边，抛出无观感意义）
            }
            // 动画药水 = 实际药水完整复制（形态 + Potion 效果与真实投掷一致）
            ItemStack anim = potionStack.copy();
            net.minecraft.world.entity.projectile.ThrownPotion potion =
                    new net.minecraft.world.entity.projectile.ThrownPotion(level, maid);
            potion.setItem(anim);
            // 早期内部二百五十五（反馈："动画偏移效果还是有点严重。导致效果虽然
            // 给到了，但是落点不同还是会有一些违和感。那么药水动画的最终落点就给到
            // 时刻追踪目标位置"）：落点时刻追踪——动画实体带目标 UUID 标签
            //（maid_smart_anim_target），由 HomingPotionMixin 的追踪逻辑每 tick
            // 用【当前实际位置】重算抛物线瞄准目标当前位置（既有弧线又跟目标移动），
            // 落点与目标几乎重合，消除偏移违和感。
            ((net.neoforged.neoforge.common.extensions.IEntityExtension) potion).getPersistentData().putString("maid_smart_anim_target",
                    target.getUUID().toString());
            // 弹道公式解仰角（与旧版二百四十九同款）：速度 4.0、无随机散布、
            // 按水平距离/高度差精确飞向目标位置；动画抛掷不设 homing 标签
            //（纯抛物线自然飞行，落地即消失——空药水无效果，安全）。
            // 早期内部二百六十四（反馈："效果给到之后药水动画立刻落地吧"）：
            // 速度 1.0 → 4.0——效果是触发即生效（瞬间给到），动画药水必须快速
            // 到达落地（2~3 tick），与效果施加几乎同步，不再"效果先到、瓶子还在
            // 天上飞半秒"的脱节观感。
            double v = 4.0;
            double g = 0.05;
            double h = target.getY() - maid.getY();
            double A = 2 * v * v / (g * len);
            double B = 2 * v * v * h / (g * len * len) + 1;
            double disc = A * A - 4 * B;
            double u;
            if (disc >= 0) {
                u = (A - Math.sqrt(disc)) / 2;
                if (u < 0) {
                    u = (A + Math.sqrt(disc)) / 2;
                }
            } else {
                u = 0.25;
            }
            double vh = v / Math.sqrt(1 + u * u);
            double vy = v * u / Math.sqrt(1 + u * u);
            potion.shoot(dx / len * vh, vy, dz / len * vh, 1.0f, 0.0f);
            level.addFreshEntity(potion);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /**
     * 早期内部二百五十三（反馈："女仆根本连效果都没吃到"）：药水效果读取修正——
     * 旧版用 PotionUtils.m_43571_（getMobEffects）只读 NBT 的 自定义弹药效果 列表，
     * 字节码实证它【完全不读 Potion 字段】——再生/治疗/抗火等标准药水的效果存在
     * Potion 注册表（Potion.getEffects），不在 自定义弹药效果 → 返回空列表 →
     * 效果从第一次就没加上（"连粒子都没有/一滴血没回"的真正根因，与同类拒绝无关）。
     * 修复：Potion 字段效果（getEffects）+ 自定义弹药效果 合并，两路都读。
     */
    private static java.util.List<net.minecraft.world.effect.MobEffectInstance>
    potionEffectsOf(ItemStack stack) {
        java.util.List<net.minecraft.world.effect.MobEffectInstance> out =
                new java.util.ArrayList<>();
        try {
            net.minecraft.world.item.alchemy.Potion p =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (p != null) {
                out.addAll(p.getEffects()); // Potion.getEffects（标准药水的效果所在）
            }
            out.addAll(com.maidsmart.brew.PotionCompat.customEffects(stack)); // 自定义弹药效果
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return out;
    }

    /**
     * 这条药水效果是否属于目标池。注册名匹配失败时用效果兜底——这样同效果的
     * I/II/III 级、模组自定义注册名都能被同一条支援链认出来。
     */
    private static boolean effectMatches(java.util.Set<String> potionNames, String effectId) {
        if (potionNames == HEAL_POTIONS) {
            return "minecraft:instant_health".equals(effectId);
        }
        if (potionNames == REGEN_POTIONS) {
            return "minecraft:regeneration".equals(effectId);
        }
        if (potionNames == FIRE_RESIST_POTIONS) {
            return "minecraft:fire_resistance".equals(effectId);
        }
        if (potionNames == WATER_BREATHING_POTIONS) {
            return "minecraft:water_breathing".equals(effectId);
        }
        if (potionNames == HARMING_POTIONS) {
            return "minecraft:instant_damage".equals(effectId);
        }
        if (potionNames == BUFF_POTIONS) {
            return "minecraft:speed".equals(effectId) || "minecraft:strength".equals(effectId);
        }
        return false;
    }

    /** 药水注册名是否在目标集合内（m_43579_=PotionUtils.getPotion） */
    private static boolean isPotionOf(ItemStack stack, java.util.Set<String> potionNames) {
        try {
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                return false;
            }
            net.minecraft.resources.ResourceLocation key =
                    net.minecraft.core.registries.BuiltInRegistries.POTION.getKey(potion);
            if (key != null && potionNames.contains(key.toString())) {
                return true;
            }
            // 再按**效果**认一次：整合包/模组的进阶药水注册名往往不是 vanilla 那几个 id
            // （例：瞬间治疗 II/III、瞬间伤害 III），只按注册名会把整条链漏掉。
            for (net.minecraft.world.effect.MobEffectInstance e : potionEffectsOf(stack)) {
                net.minecraft.resources.ResourceLocation eid =
                        net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                                .getKey(e.getEffect().value());
                if (eid != null && effectMatches(potionNames, eid.toString())) {
                    return true;
                }
            }
            return false;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /** 主人身上是否有需要解除的负面效果（中毒/凋零/缓慢/虚弱/失明/饥饿/反胃/黑暗/漂浮） */
    private static boolean hasNegativeEffect(ServerPlayer owner) {
        try {
            for (net.minecraft.world.effect.MobEffectInstance eff : owner.getActiveEffects()) { // getActiveEffects
                net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> e = eff.getEffect();
                net.minecraft.resources.ResourceLocation key =
                        net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(e.value());
                if (key != null && NEGATIVE_EFFECTS.contains(key.toString())) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /** 早期内部：诊断——女仆背包里治疗/再生药水数量（含喷溅/滞留形态） */
    private static int countHealPotions(EntityMaid maid) {
        int n = 0;
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (s.isEmpty()) {
                    continue;
                }
                if (s.getItem() instanceof net.minecraft.world.item.PotionItem
                        || s.getItem() instanceof net.minecraft.world.item.SplashPotionItem
                        || s.getItem() instanceof net.minecraft.world.item.LingeringPotionItem) {
                    if (isPotionOf(s, HEAL_POTIONS) || isPotionOf(s, REGEN_POTIONS)) {
                        n += s.getCount();
                    }
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return n;
    }

    /** 早期内部：诊断——女仆背包里可投喂的食物数量（早期内部五百一十九：改走通用判定） */
    private static int countFoods(EntityMaid maid) {
        int n = 0;
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(s)) {
                    n += s.getCount();
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return n;
    }

    /** 早期内部一百二十六：女仆身上是否有任何可用于支援的物品（背包+双手）——
     *  药水/金苹果/牛奶/蜂蜜/FOODS 食物任一即可。没有就整轮静默——防"没道具还说话/
     *  喂空气"（预检硬门槛，与各分支的"摸到才播报"构成双保险）。 */
    private static boolean hasAidItemAtAll(EntityMaid maid) {
        try {
            // 早期内部八百一十七：预检也要过支援物品分类表——两张表把她的支援道具全禁了就整轮静默。
            // includeDefault=true：与旧版"有道具就不静默"一致（未分类物品照常算可用）。
            if (com.maidsmart.combat.MaidSupportPolicy.anyUsable(maid, true)) {
                return true;
            }
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isAidItem(inv.getStackInSlot(i))) {
                    return true;
                }
            }
            return isAidItem(maid.getMainHandItem()) || isAidItem(maid.getOffhandItem())
                    // 早期内部六百三十九【先判背包，再判精妙背包】：背包/双手没有 → 再看精妙
                    // 背包/旅行者背包（只读探针）。这个预检是整轮的硬门槛，不放宽的话"物资全在
                    // 精妙背包里"的女仆会一声不吭（各分支里的 pull 根本没机会跑）。
                    || com.maidsmart.tool.MaidExtraContainer.contains(maid,
                            MaidAidOwnerBehavior::isAidItem);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    private static boolean isAidItem(ItemStack s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.Item it = s.getItem();
        if (it instanceof net.minecraft.world.item.PotionItem
                || it instanceof net.minecraft.world.item.SplashPotionItem
                || it instanceof net.minecraft.world.item.LingeringPotionItem) {
            return true;
        }
        // 附魔/普通金苹果
        if (it == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE || it == net.minecraft.world.item.Items.GOLDEN_APPLE) {
            return true;
        }
        // 牛奶桶
        net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:milk_bucket"));
        if (milk != null && it == milk) {
            return true;
        }
        // 蜂蜜瓶
        if (it == net.minecraft.world.item.Items.HONEY_BOTTLE) {
            return true;
        }
        // 早期内部五百一十九：食物判定改走通用判定（有食物属性且不在黑名单）
        return com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(s);
    }

    /**
     * 早期内部：金苹果/附魔金苹果——【不作为常规食物】处理（不进喂食/治疗食物队列，
     * 不进主人背包），而是像喷溅药水一样对主人【即时使用】：消耗 1 个，直接给主人
     * 施加原版金苹果效果（吸收+再生；附魔金苹果额外抗性/抗火）。附魔金苹果优先
     * （效果更强）。背包无则返回 false。
     */
    private boolean useGoldenApple(EntityMaid maid, ServerPlayer owner) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：金苹果/附魔金苹果
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE
                        || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.handsAndBackpack(maid);
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（给主人金苹果·回复类）
                if (!MaidSupportPolicy.allow(stack, false, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) { // enchanted_golden_apple
                    bestSlot = i;
                    enchanted = true;
                    break; // 附魔金苹果效果最强，直接选
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) { // golden_apple
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return false;
            }
            ItemStack appleShow = inv.getStackInSlot(bestSlot).copy(); // 扣料前留快照（早期内部五百九十七：副手举它）
            inv.extractItem(bestSlot, 1, false);
            // 原版金苹果效果（数值与原版食物一致；addEffect=addEffect）
            applyEffect(owner, "minecraft:absorption", 2400, enchanted ? 3 : 0);
            applyEffect(owner, "minecraft:regeneration", enchanted ? 600 : 100, enchanted ? 4 : 1);
            if (enchanted) {
                applyEffect(owner, "minecraft:damage_resistance", 6000, 0);
                applyEffect(owner, "minecraft:fire_resistance", 6000, 0);
            }
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND); // 使用动画
            com.maidsmart.combat.BombPose.showGated(maid, appleShow); // 早期内部五百九十七：副手举这颗苹果
            // 早期内部三十二（反馈："喂食金苹果的时候没有音效"）：吃苹果音效
            playSoundAt(owner, "minecraft:entity.generic.eat");
            maid.getChatBubbleManager().addTextChatBubble(
                    enchanted ? "主人，附魔金苹果给你！" : "主人，金苹果给你！");
            // 早期内部：金苹果路径补系统提示——反馈："喂了什么系统提示不生效"；
            // 排查：食物喂食的系统消息一直在（feedFoodDirect），但金苹果路径只有
            // 气泡没有系统消息（效果是直接加成的，玩家看不到"喂了什么"）
            // 早期内部二百七十四：建造女仆静默非建造字幕
            if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "\u00a7a[maid_smart] 女仆给你吃了" + (enchanted ? "附魔金苹果" : "金苹果")
                                + "（吸收/再生等效果已加成）"));
            }
            com.maidsmart.action.EmotionalActionExecutor.notifyOwnerFed(maid, owner);
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /** 给目标施加效果（注册表取效果，避开映射名） */
    private static void applyEffect(net.minecraft.world.entity.LivingEntity target,
                                    String effectId, int duration, int amplifier) {
        try {
            net.minecraft.world.effect.MobEffect effect = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(net.minecraft.resources.ResourceLocation.parse(effectId));
            if (effect != null) {
                target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect), duration, amplifier));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /**
     * 【亡灵支援后门】目标是不是"生死颠倒"的生物——亡灵。
     *
     * <p>字节码实证：{@code LivingEntity.isInvertedHealAndHarm()} 判定
     * {@code EntityTypeTags.INVERTED_HEALING_AND_HARM}（1.20.1 等价于 MobType UNDEAD）。
     * 这类生物的即时效果是反的：治疗药水→扣血、伤害药水→回血；且再生/中毒被
     * {@code canBeAffected} 直接拒收，需要 {@link #applyEffectForced} 走后门。
     */
    private static boolean isInvertedHeal(net.minecraft.world.entity.LivingEntity target) {
        try {
            return target.isInvertedHealAndHarm();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return false;
        }
    }

    /**
     * 【亡灵支援后门】绕过 canBeAffected 强制施加效果。
     * <p>{@code addEffect}/{@code forceAddEffect} 两个入口都先问
     * {@code canBeAffected(instance)}（字节码实证）——亡灵拒收 regeneration/poison。唯一
     * 真正的后门是**活跃效果表本体**：{@code getActiveEffectsMap()} 字节码实证返回的就是
     * {@code activeEffects} 字段本身（`aload_0; getfield; areturn`，不是副本）。
     * <p>本路径只用于**瞬时型**效果（instant_health/instant_damage），它们由实体 tick→效果 tick 结算，不依赖 onEffectAdded；直接 put 进去下一 tick 即正常生效。
     */
    private static void applyEffectForced(net.minecraft.world.entity.LivingEntity target,
                                          String effectId, int duration, int amplifier) {
        if (target == null) {
            return;
        }
        try {
            net.minecraft.world.effect.MobEffect effect = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(net.minecraft.resources.ResourceLocation.parse(effectId));
            if (effect == null) {
                return;
            }
            net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> holder =
                    net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect);
            net.minecraft.world.effect.MobEffectInstance inst =
                    new net.minecraft.world.effect.MobEffectInstance(holder, duration, amplifier);
            if (target.canBeAffected(inst)) {
                target.addEffect(inst); // 没被拒 → 走正门，保留完整回调
            } else {
                target.getActiveEffectsMap().put(holder, inst); // 被拒（亡灵拒再生/中毒）→ 走后门
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
    }

    /**
     * 【亡灵支援后门】亡灵专用金苹果：吸收恒生效，再生走
     * {@link #applyEffectForced} 后门；附魔款的伤害抗性/抗火对亡灵无害照给。
     * 数值与 {@code useGoldenAppleOn} 完全一致。
     */
    private static void applyGoldenAppleForUndead(net.minecraft.world.entity.LivingEntity undead,
                                                  boolean enchanted) {
        applyEffect(undead, "minecraft:absorption", 2400, enchanted ? 3 : 0);
        applyEffectForced(undead, "minecraft:regeneration", enchanted ? 600 : 100, enchanted ? 4 : 1);
        if (enchanted) {
            applyEffect(undead, "minecraft:damage_resistance", 6000, 0);
            applyEffect(undead, "minecraft:fire_resistance", 6000, 0);
        }
    }

    /** 喂治疗食物（早期内部：按饱和度恢复量选最优；早期内部：清单 = EmotionalActionExecutor.
     *  FOODS 全量安全食物——金胡萝卜/兔肉煲/南瓜派等全覆盖；金苹果/附魔金苹果已移出，
     *  走 useGoldenApple 即时增益路径）
     *  早期内部【满饱食不再喂食物】：主人饱食度满（=20）时直接返回——满饥饿低血时
     *  食物回血既慢又浪费，且原版满饥饿本就吃不下；药水/金苹果等给 buff 的不走这里。 */
    private boolean feedHealingFood(EntityMaid maid, ServerPlayer owner) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：可投喂食物
        com.maidsmart.tool.MaidExtraContainer.pull(maid, com.maidsmart.action.EmotionalActionExecutor::isFeedableFood, -1);
        if (owner.getFoodData().getFoodLevel() >= 20) {
            return false;
        }
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            int bestSlot = -1;
            double bestSat = -1.0;
            // 早期内部：手持食物参与选优（同 giveFoodToOwner——旧版只扫背包，
            // 女仆手上拿着肉排时治疗/饱食喂食都找不到）
            int handSlot = -1;
            ItemStack handItem = null;
            double handSat = -1.0;
            for (int h = 0; h < 2; h++) {
                ItemStack hs = h == 0 ? maid.getMainHandItem() : maid.getOffhandItem();
                if (hs.isEmpty()) {
                    continue;
                }
                if (!com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(hs)) {
                    continue;
                }
                // 早期内部五百七十九：冷却中的食物跳过（遗物类食物自己不消耗，见 MaidMealBridge）
                if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(owner, hs)) {
                    continue;
                }
                double sat = com.maidsmart.action.EmotionalActionExecutor.foodSaturation(hs, owner);
                if (sat > handSat) {
                    handSat = sat;
            // 早期内部十六（审查 P2-7）：副手哨兵值修复——旧版 h==0→-2 / h==1→-1，
            // 而 -1 同时是"没找到手持食物"的哨兵 → 副手食物（handSlot=-1）与"没有"
            // 无法区分：副手-only 时直接 return false（副手食物永远选不中）。改 -3
            // 表示副手，-1 仍表示"没有"，哨兵不再冲突
            handSlot = h == 0 ? -2 : -3;
                    // 早期内部一百二十六：存快照而非活引用（同 tick 隐藏槽/换手
                    // 清空活引用 → 后续喂空栈）
                    handItem = hs.copy();
                }
            }
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                if (!com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(stack)) {
                    continue;
                }
                // 早期内部五百七十九：冷却中的食物跳过（同手持扫描）
                if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(owner, stack)) {
                    continue;
                }
                double sat = com.maidsmart.action.EmotionalActionExecutor.foodSaturation(stack, owner);
                if (sat > bestSat) {
                    bestSat = sat;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0 && handSlot == -1) {
                return false;
            }
            ItemStack toGive;
            // 早期内部十六：副手哨兵修复后判定（handSlot != -1 即有手持食物）
            // 早期内部一百二十六：handItem 已是扫描时刻快照，消耗前核对当前手
            // 仍是同种食物才 shrink（防同 tick 手被换走/清空）
            if (handSlot != -1 && handSat >= bestSat) {
                toGive = handItem;
                if (toGive.isEmpty()) {
                    return false;
                }
                ItemStack liveHand = handSlot == -2 ? maid.getMainHandItem() : maid.getOffhandItem();
                if (liveHand.isEmpty() || !liveHand.is(toGive.getItem())) {
                    return false;
                }
                // 早期内部五百七十九：**不再手搓 shrink** —— 交给物品自己的
                // finishUsingItem 决定消耗几个（手搓扣一个会毁掉"吃完不消失"的遗物）
                toGive = liveHand;
            } else {
                // 同理不再 extractItem(1)：提前摘走会让遗物类食物凭空消失；取槽位真栈
                toGive = inv.getStackInSlot(bestSlot);
                if (toGive.isEmpty()) {
                    return false;
                }
            }
            // 早期内部：改为直接喂食（饱食度直接加到主人，不再塞背包/快捷栏）
            if (!com.maidsmart.action.EmotionalActionExecutor.feedFoodDirect(maid, owner, toGive)) {
                // 失败 = 物品根本不能吃（无食物属性）：它一直在原处，什么都不用放回
                return false;
            }
            maid.getChatBubbleManager().addTextChatBubble("主人快吃点东西补补！");
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /** 早期内部：负面效果【直接喂】——牛奶（清主人全部效果 + 空桶返还）优先，
     *  其次蜂蜜瓶（解中毒 + 饱食 + 玻璃瓶返还）。旧版是塞主人背包/手上（反馈：
     *  "投喂应该跟本来就有的喂食功能一样是直接喂给主人"）。
     *  早期内部：牛奶先查【正面状态】——主人身上有增益效果时不喂牛奶（牛奶清
     *  全部效果会把力量/再生/抗火等增益一起清掉，与女仆自己喝牛奶同款前提）；
     *  此时只喂蜂蜜（蜂蜜只解中毒+饱食，不清增益）。
     *  早期内部一百五十二：MISC_MILK_FEED_WITH_BUFF 开启时无视增益照喂——
     *  主人装备/饰品带永久增益时旧版永远不满足"无增益"，中毒/凋零也不解。 */
    private boolean feedMilkOrHoneyDirect(EntityMaid maid, ServerPlayer owner) {
        // 早期内部六百三十九【先判背包，再判精妙背包】：牛奶/蜂蜜
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> s.getItem() == net.minecraft.world.item.Items.HONEY_BOTTLE
                        || "minecraft:milk_bucket".equals(String.valueOf(
                                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()))), -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.parse("minecraft:milk_bucket"));
            net.minecraft.world.item.Item honey = net.minecraft.world.item.Items.HONEY_BOTTLE;
            // 牛奶优先（全解）——前提：主人身上没有增益效果（开关开启时无视增益）
            boolean ownerHasBuff = this.ownerHasBeneficialEffect(owner);
            if (milk != null && (!ownerHasBuff
                    || com.maidsmart.config.MaidSmartConfig.MISC_MILK_FEED_WITH_BUFF.get())) {
                // 早期内部：手持牛奶也认（主手→副手）——旧版只扫背包
                ItemStack handMilk = maid.getMainHandItem();
                boolean handIsMilk = !handMilk.isEmpty() && handMilk.getItem() == milk
                        && MaidSupportPolicy.allow(handMilk, false, MaidSupportPolicy.Ctx.COUNTER);
                if (!handIsMilk) {
                    handMilk = maid.getOffhandItem();
                    handIsMilk = !handMilk.isEmpty() && handMilk.getItem() == milk
                            && MaidSupportPolicy.allow(handMilk, false, MaidSupportPolicy.Ctx.COUNTER);
                }
                if (handIsMilk) {
                    handMilk.shrink(1); // 消耗手上的牛奶
                    this.applyMilkEffect(maid, owner, inv);
                    return true;
                }
                for (int i = 0; i < inv.getSlots(); i++) {
                    ItemStack stack = inv.getStackInSlot(i);
                    if (stack.isEmpty() || stack.getItem() != milk) {
                        continue;
                    }
                    // 早期内部八百一十七：支援物品分类表门禁（主人牛奶·对策类）
                    if (!MaidSupportPolicy.allow(stack, false, MaidSupportPolicy.Ctx.COUNTER)) {
                        continue;
                    }
                    // 早期内部五百九十七：副手举一下这桶牛奶（背包这条来源才举——手上的本来就看得见）
                    ItemStack milkShow = stack.copy();
                    inv.extractItem(i, 1, false);
                    com.maidsmart.combat.BombPose.showGated(maid, milkShow);
                    this.applyMilkEffect(maid, owner, inv);
                    return true;
                }
            }
            // 蜂蜜（解中毒 + 饱食，不清增益——有增益时这是唯一安全选择）
            // 早期内部：手持蜂蜜也认（主手→副手）
            ItemStack handHoney = maid.getMainHandItem();
            boolean handIsHoney = !handHoney.isEmpty() && handHoney.getItem() == honey
                    && MaidSupportPolicy.allow(handHoney, false, MaidSupportPolicy.Ctx.COUNTER);
            if (!handIsHoney) {
                handHoney = maid.getOffhandItem();
                handIsHoney = !handHoney.isEmpty() && handHoney.getItem() == honey
                        && MaidSupportPolicy.allow(handHoney, false, MaidSupportPolicy.Ctx.COUNTER);
            }
            if (handIsHoney) {
                // 早期内部三十二修复（反馈："喂食蜂蜜瓶似乎没有效果"）：
                // 旧版先 shrink(1) 消耗再把手上的【空瓶】传给 feedFoodDirect
                // ——蜂蜜瓶没有 FoodProperties（空瓶），feedFoodDirect 返回 false
                // → 把空瓶插回背包：蜂蜜凭空消失、无任何效果。
                // 修复：先复制一份喂给主人（feedFoodDirect 内部自行处理
                // 饱食/解中毒/返还玻璃瓶），成功后才消耗手上的蜂蜜。
                ItemStack honeyCopy = handHoney.copy();
                if (com.maidsmart.action.EmotionalActionExecutor.feedFoodDirect(maid, owner, honeyCopy)) {
                    handHoney.shrink(1);
                    maid.getChatBubbleManager().addTextChatBubble("主人，蜂蜜喝下，解一下中毒！");
                    return true;
                }
                return false;
            }
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || stack.getItem() != honey) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（主人蜂蜜·对策类）
                if (!MaidSupportPolicy.allow(stack, false, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                // 早期内部三十二修复：同手持分支——旧版先 extract 再把 extract 出来的
                // （被消耗语义弄混的）栈传 feedFoodDirect；extract 返回的是完整的 1 个
                // 蜂蜜瓶倒是没错，但失败路径 insertItemStacked(inv, stack) 插回的与
                // extract 的等价，本分支实际正常。统一改为复制传参 + 成功才 extract，
                // 与手持分支同口径（防未来 extract 语义变化再翻车）。
                ItemStack honeyCopy2 = stack.copy();
                if (com.maidsmart.action.EmotionalActionExecutor.feedFoodDirect(maid, owner, honeyCopy2)) {
                    inv.extractItem(i, 1, false);
                    // 早期内部五百九十七：副手举一下这瓶蜂蜜（背包这条来源才举）
                    com.maidsmart.combat.BombPose.showGated(maid, honeyCopy2);
                    maid.getChatBubbleManager().addTextChatBubble("主人，蜂蜜喝下，解一下中毒！");
                    return true;
                }
                return false;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /** 早期内部：牛奶喂食共同动作（清全部效果 + 空桶返还 + 摆臂动画 + 音效 + 提示）——
     *  背包牛奶与手持牛奶共用，防重复代码 */
    private void applyMilkEffect(EntityMaid maid, ServerPlayer owner,
                                 net.neoforged.neoforge.items.IItemHandler inv) {
        java.util.List<net.minecraft.world.effect.MobEffectInstance> effects =
                new java.util.ArrayList<>(owner.getActiveEffects());
        for (net.minecraft.world.effect.MobEffectInstance ei : effects) {
            owner.removeEffect(ei.getEffect());
        }
        net.minecraft.world.item.Item bucket = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:bucket"));
        if (bucket != null) {
            net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                    inv, new ItemStack(bucket), false);
        }
        // 早期内部：喂食动作（与投药水/金苹果同款摆臂动画）
        maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        // 早期内部：喝牛奶音效 + 系统提示（喂了什么）
        net.minecraft.sounds.SoundEvent snd = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT
                .get(net.minecraft.resources.ResourceLocation.parse("minecraft:entity.generic.drink"));
        if (snd != null) {
            owner.level().playSound(null, owner.blockPosition(), snd,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        }
        // 早期内部二百七十四：建造女仆静默非建造字幕（气泡已由 mixin 拦）
        if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
            owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "\u00a7a[maid_smart] 女仆给你喝了牛奶，负面状态全解！"));
        }
        maid.getChatBubbleManager().addTextChatBubble("主人，牛奶喝下，负面状态全解！");
        com.maidsmart.action.EmotionalActionExecutor.notifyOwnerFed(maid, owner);
    }

    /** 早期内部：主人身上是否有增益效果（牛奶全解的前提检查——有增益不喂牛奶） */
    private static boolean ownerHasBeneficialEffect(ServerPlayer owner) {
        for (net.minecraft.world.effect.MobEffectInstance ei : owner.getActiveEffects()) {
            if (ei.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.BENEFICIAL) {
                return true;
            }
        }
        return false;
    }

    /* ================= 早期内部五百七十一：喂水（软联动「口渴」口渴模组 Was Taken） ================= */

    /**
     * 喂水主流程——结构照搬喂食链（feedHealingFood）：手持（主手→副手）与背包同扫、
     * 按分选优、副本喂给主人、成功才消耗来源。
     * 【与喂食的差异（需求原文："把判定位点改为口渴值即可"）】
     * - 门禁：白名单（{@code AID_DRINK_WHITELIST}，留空 = 不喂）且「口渴」模组认识该物品
     *   （{@code itemRestores口渴模组}，能真的回口渴值才喂——白名单是玩家意愿，这一层是
     *   模组口径，喂了没效果的饮品只会浪费）； - 选优：口渴恢复量 ×100 + 解渴缓冲（口渴模组Helper.get口渴模组/getQuenched）， 替代食物链的饱和度评分； - 喝的语义：不调 {@code owner.eat}（那是吃的路径，饮品没有食物组件）——直接 {@code stack.finishUsingItem(level, owner)}，即"主人亲手喝完"：药水瓶效果 + TWT 口渴/纯度（MixinPotionItem / DrinkableItem 自结算）+ 音效 + 容器返还全走 原版路径；容器栈塞回女仆背包（与喂蜂蜜返还玻璃瓶同一口径，跟玩家自己喝一样）； - 其他 mod 的装水工具：finishUsingItem 不带口渴的，由 {@link 口渴模组Compat#applyHook口渴模组} 按钩子同口径兜底（绝不双重计数）。
     */
    private boolean feedDrinkToOwner(EntityMaid maid, ServerPlayer owner) {
        if (com.maidsmart.config.MaidSmartConfig.AID_DRINK_WHITELIST == null) {
            return false; // 配置未注册 = 口渴模组不在场（双保险，正常不会走到）
        }
        java.util.List<? extends String> whitelist =
                com.maidsmart.config.MaidSmartConfig.AID_DRINK_WHITELIST.get();
        if (whitelist == null || whitelist.isEmpty()) {
            return false; // 白名单留空 = 明确不喂水
        }
        // R1824：额外容器里的白名单饮品也先搬进背包；手部由下面的主手/副手扫描单独处理
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> drinkScore(s, whitelist) > 0.0, -1);
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            // 手持（主手 → 副手）与背包同扫，取评分最高的一杯（同喂食链的选优结构）
            int handPick = -1;    // -1 无 / -2 主手 / -3 副手（喂食链同款哨兵）
            double handScore = 0.0;
            for (int h = 0; h < 2; h++) {
                double sc = drinkScore(h == 0 ? maid.getMainHandItem() : maid.getOffhandItem(), whitelist);
                if (sc > handScore) {
                    handScore = sc;
                    handPick = h == 0 ? -2 : -3;
                }
            }
            int bestSlot = -1;
            double bestScore = 0.0;
            for (int i = 0; i < inv.getSlots(); i++) {
                double sc = drinkScore(inv.getStackInSlot(i), whitelist);
                if (sc > bestScore) {
                    bestScore = sc;
                    bestSlot = i;
                }
            }
            if (handPick == -1 && bestSlot < 0) {
                return false;
            }
            boolean fromHand = handPick != -1 && handScore >= bestScore;
            ItemStack src = fromHand
                    ? (handPick == -2 ? maid.getMainHandItem() : maid.getOffhandItem())
                    : inv.getStackInSlot(bestSlot);
            if (src.isEmpty()) {
                return false;
            }
            // 早期内部五百八十【对**真栈**结算，不再"喂副本 + 扣来源"】
            // 旧版：喂一个副本 → 成功后把来源 shrink/extract 一个。对"多次使用的容器"
            // （水壶那种，用完还剩 3/4 次）等于把整件容器当一次性扣掉；而且副本交还的
            // 残余栈塞不进背包就被静默丢弃（物品凭空消失）。现在由物品自己的
            // finishUsingItem 原地决定消耗几个，残余栈一定有着落。
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND); // 喂的动作（早期内部 同款）
            // 早期内部五百九十七【副手举一下这件喝的】：`src` 就是她这一下真正结算的那一件
            //（多次使用的容器就地改剩余次数，复制品只用于显示，用完 BombPose 原样还回去）
            com.maidsmart.combat.BombPose.showGated(maid, src);
            String drinkName = src.getHoverName().getString();
            ItemStack result = com.maidsmart.combat.MaidMealBridge.useByItemLogic(owner, src);
            if (result == null) {
                return false; // 物品自己抛异常 → 什么都没发生，来源没被碰过
            }
            // 其他 mod 的装水工具兜底（药水瓶/TWT 自家/可食用已由 finishUsingItem 覆盖，
            // 该方法内部会按钩子排除口径跳过它们，不会双重计数）
            com.maidsmart.action.ThirstCompat.applyHookThirst(src, owner);
            // 容器/残余归还：塞回女仆背包；**背包满就掉在她脚下**（旧版直接丢弃）。
            // `result == src` 表示物品原栈返回（多次使用的容器就地改了剩余次数）→ 没有残余要收。
            if (!result.isEmpty() && result != src) {
                ItemStack remain = net.neoforged.neoforge.items.ItemHandlerHelper
                        .insertItemStacked(inv, result, false);
                if (!remain.isEmpty()) {
                    try {
                        net.minecraft.world.entity.item.ItemEntity drop =
                                new net.minecraft.world.entity.item.ItemEntity(maid.level(),
                                        maid.getX(), maid.getY() + 0.5, maid.getZ(), remain);
                        maid.level().addFreshEntity(drop);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
                    }
                }
            }
            // 喝的音效（applyMilkEffect 同款取法——物品自己的 finishUsingItem 多数也播了，
            // 这里与牛奶分支保持一致的手感兜底）
            net.minecraft.sounds.SoundEvent snd = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT
                    .get(net.minecraft.resources.ResourceLocation.parse("minecraft:entity.generic.drink"));
            if (snd != null) {
                owner.level().playSound(null, owner.blockPosition(), snd,
                        net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
            }
            if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "\u00a7a[maid_smart] 女仆喂你喝了 " + drinkName));
            }
            com.maidsmart.action.EmotionalActionExecutor.notifyOwnerFed(maid, owner);
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
        }
        return false;
    }

    /**
     * 喂水候选评分：白名单命中 + 口渴模组认识 + 药水瓶只认水瓶（其它药水的效果不该由
     * 女仆替主人做主）→ 返回 口渴恢复量×100 + 解渴缓冲；不喂返回 0。
     */
    private static double drinkScore(ItemStack stack, java.util.List<? extends String> whitelist) {
        if (stack == null || stack.isEmpty()) {
            return 0.0;
        }
        try {
            net.minecraft.resources.ResourceLocation key =
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key == null) {
                return 0.0;
            }
            // 早期内部五百八十【剩余次数细分】：白名单条目可以是裸 id（= 该物品**任意剩余次数**
            // 都算命中，向后兼容）或 id#剩余次数（只认某一档，例如"只喂满的水壶"）。
            boolean listed = false;
            for (String s : whitelist) {
                if (com.maidsmart.action.ItemUses.matches(s, stack)) {
                    listed = true;
                    break;
                }
            }
            if (!listed) {
                return 0.0;
            }
            if (stack.getItem() instanceof net.minecraft.world.item.PotionItem
                    && !com.maidsmart.action.ThirstCompat.isWaterPotion(stack)) {
                return 0.0;
            }
            if (!com.maidsmart.action.ThirstCompat.itemRestoresThirst(stack)) {
                return 0.0;
            }
            // 早期内部五百七十六【水质分级】：装水容器还要过"最低水质"闸（反馈：喂脏水反而耽误主人）。
            // 非装水容器（果汁/牛奶等）返回 -1 → 不参与过滤。
            if (com.maidsmart.config.MaidSmartConfig.AID_DRINK_MIN_PURITY != null) {
                int purity = com.maidsmart.action.ThirstCompat.waterPurity(stack);
                if (purity >= 0
                        && purity < com.maidsmart.config.MaidSmartConfig.AID_DRINK_MIN_PURITY.get()) {
                    return 0.0;
                }
            }
            int hydration = com.maidsmart.action.ThirstCompat.drinkHydration(stack);
            if (hydration <= 0) {
                return 0.0;
            }
            int quenched = com.maidsmart.action.ThirstCompat.drinkQuenched(stack);
            return hydration * 100.0 + Math.max(0, quenched);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAidOwnerBehavior", ignored);
            return 0.0;
        }
    }
}
