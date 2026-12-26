package com.maidsmart.combat;

import com.maidsmart.angel.AngelVfx;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 重锤猛击（1.20.1 移植版，适配「试炼密室」回移植的 {@code trials:mace} / {@code trials:wind_charge}）。
 * <p>
 * 行为口径与 1.21.1 版 {@code MaidMaceSmashBehavior} 一致：
 * 主手重锤 + 目标在起跳距离内 → 朝目标起跳（水平 0.15、垂直 1.2；带风弹 1.7 并消耗 1 枚），
 * 下落贴地时若目标仍在 4 格内 → 按下落距离结算猛击并清零坠落距离。
 * <p>
 * 1.20.1 没有原版 MaceItem，也没有 {@code Item#getAttackDamageBonus}：伤害在这里显式补，
 * 公式照 1.21.1 原版（4 / 12+2×(f-3) / 22+(f-8)），附魔与耐久走 1.20.1 的
 * {@link EnchantmentHelper} 那一套。物品/音效全部按注册名查，不硬依赖 Trials 的类，
 * 没装 Trials 时本行为永远不会启动。
 */
public class MaidMaceSmashBehavior extends Behavior<EntityMaid> {

    /** 起跳垂直初速（与 1.21.1 版一致） */
    private static final double JUMP_UP = 1.2;
    /** 有风弹时的自我起跳垂直初速 */
    private static final double JUMP_UP_WIND = 1.7;
    /** 落地命中判定距离平方（4 格） */
    private static final double HIT_DIST_SQR = 16.0;
    /** 起跳后至少这么多 tick 才允许判定落地 */
    private static final int MIN_AIR_TICKS = 3;
    /** 空中超时兜底（tick） */
    private static final int MAX_AIR_TICKS = 100;
    /**
     * R1841：天使第 3 段的起跳猛击距离（格）。
     * <p>普通女仆仍是 7 格手长；天使在锁敌范围内但没贴脸时，旧口径要等玩家进 7 格才起跳，
     * 期间只站在原地抽搐。20 格是这一跳（水平初速上限 1.10 × 约 30 拍滞空）物理上够得着
     * 的距离，再远就交给走路/空袭链路。
     */
    private static final double ANGEL_LEAP_RANGE = 20.0D;

    /** 每只女仆的冷却到期 gameTime */
    private static final Map<UUID, Long> NEXT_ALLOWED = new HashMap<>();
    /** R1465：重锤群体击飞每 tick 只放一次（同 tick 多目标不叠波）。 */
    private static final Map<UUID, Long> LAST_SMASH_AOE = new HashMap<>();
    /** R1465：自定义伤害已手算下落加成，事件层不要重复加。 */
    private static final Set<UUID> CUSTOM_BONUS = new HashSet<>();
    /** 跃起中的女仆 → 已滞空 tick 数 */
    private static final Map<UUID, Integer> AIR_TICKS = new HashMap<>();
    /** 正在猛击跃起的女仆 */
    private static final Set<UUID> LEAPING = new HashSet<>();
    /**
     * 【R1279/R1285】空中每拍朝目标补的水平速度：上限 0.85、增益 0.25。
     * 以前 0.55/0.20，对手稍远（或边打边退）就追不上，观感是"补正不生效"。
     * 近处由 hd × 增益自然收敛，不会在头顶来回摆。
     */
    private static final double LEAP_STEER_MAX = 0.85D;
    private static final double LEAP_STEER_GAIN = 0.25D;
    /**
     * 【早期内部一千〇六十】自上一次起跳以来，这一记猛击**真的打中了**。
     * 轰炸链路（TNT / 末地水晶 / 重生锚 / 床）在重锤+风弹档必须等这一步：
     * 起跳时清掉，落地 {@link #smashHit} 命中后写上——否则炸弹会在重锤落下之前
     * 把目标掀飞，砸个空。非重锤档 / 空袭档不受此限（见 {@link #bombingAllowed}）。
     */
    private static final Set<UUID> SMASH_HIT = new HashSet<>();
    /** 门禁诊断节流 */
    private static final Map<UUID, Long> LAST_GATE_LOG = new HashMap<>();
    /** 落地帧"强制放一格缓冲"请求 → 落地前真实落差（格）——由 WaterClutchBehavior 消费 */
    private static final Map<UUID, Float> FORCED_CLUTCH = new HashMap<>();
    /** R1462：每跳的所有权与最后心跳；脑重建后由实体 tick 回收，不再靠旧行为自醒。 */
    private static final Map<UUID, LeapLease> LEASES = new HashMap<>();
    /** 本跳见过的最大真实落差；细雪清零前的值也要留给猛击与风暴。 */
    private static final Map<UUID, Float> LEAP_FALL = new HashMap<>();
    private static long nextGeneration;

    private static final class LeapLease {
        final long generation;
        long lastBehaviorTick;
        /** R1462：同一拍只允许事件驱动或行为驱动执行一次落地结算。 */
        long lastTick;

        LeapLease(long generation, long lastBehaviorTick) {
            this.generation = generation;
            this.lastBehaviorTick = lastBehaviorTick;
            this.lastTick = lastBehaviorTick;
        }
    }

    public MaidMaceSmashBehavior() {
        super(Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /** 是否处于猛击跃起中（其他链路让位用） */
    public static boolean isLeaping(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        UUID id = maid.m_20148_();
        if (!LEAPING.contains(id)) {
            return false;
        }
        if (LEASES.containsKey(id)) {
            return true;
        }
        LEAPING.remove(id);
        AIR_TICKS.remove(id);
        return false;
    }

    /** R2061：客户端动画用——0 未跃起 / 1 上升 / 2 下落。 */
    public static int leapVisualState(EntityMaid maid) {
        if (!isLeaping(maid)) {
            return 0;
        }
        return maid.m_20184_().f_82480_ < 0.0D ? 2 : 1;
    }


    /** 跃起或空袭飞行中：两条链路都靠 fallDistance 吃加成，自动传送/搭方块一律让位 */
    public static boolean isAirborne(EntityMaid maid) {
        return isLeaping(maid) || MaidFlightKit.isFlightAirborne(maid);
    }

    /** 落地帧请求一次缓冲（由 WaterClutchBehavior 在同一 tick 消费）；fall = 落地前真实落差 */
    public static void requestForcedClutch(EntityMaid maid, float fall) {
        if (maid == null) {
            return;
        }
        if (FORCED_CLUTCH.size() > 256) {
            FORCED_CLUTCH.clear();
        }
        FORCED_CLUTCH.put(maid.m_20148_(), Math.max(0.0F, fall));
    }

    /** 消费一次缓冲请求：返回落地前落差（格），没有请求返回 null（只成功一次） */
    public static Float consumeForcedClutch(EntityMaid maid) {
        return maid == null ? null : FORCED_CLUTCH.remove(maid.m_20148_());
    }

    /** 女仆移除时清掉残留请求 */
    public static void forget(UUID maidId) {
        if (maidId == null) {
            return;
        }
        LEAPING.remove(maidId);
        AIR_TICKS.remove(maidId);
        NEXT_ALLOWED.remove(maidId);
        LAST_GATE_LOG.remove(maidId);
        FORCED_CLUTCH.remove(maidId);
        SMASH_HIT.remove(maidId);
        LEASES.remove(maidId);
        LEAP_FALL.remove(maidId);
        LAST_SMASH_AOE.remove(maidId);
        CUSTOM_BONUS.remove(maidId);
    }

    /** 服务端停止时清空全部静态表 */
    public static void clearAll() {
        LEAPING.clear();
        AIR_TICKS.clear();
        NEXT_ALLOWED.clear();
        LAST_GATE_LOG.clear();
        FORCED_CLUTCH.clear();
        SMASH_HIT.clear();
        LEASES.clear();
        LEAP_FALL.clear();
        LAST_SMASH_AOE.clear();
        CUSTOM_BONUS.clear();
    }

    private static long beginLeap(EntityMaid maid, long now) {
        UUID id = maid.m_20148_();
        long generation = ++nextGeneration;
        LEASES.put(id, new LeapLease(generation, now));
        LEAPING.add(id);
        AIR_TICKS.put(id, 0);
        LEAP_FALL.put(id, Math.max(0.0F, maid.f_19789_));
        return generation;
    }

    private static long leaseGeneration(UUID id) {
        LeapLease lease = LEASES.get(id);
        return lease == null ? 0L : lease.generation;
    }

    private static boolean leaseCurrent(UUID id, long generation) {
        LeapLease lease = LEASES.get(id);
        return generation != 0L && lease != null && lease.generation == generation;
    }

    private static void touchLease(UUID id, long now) {
        LeapLease lease = LEASES.get(id);
        if (lease != null) {
            lease.lastBehaviorTick = now;
        }
    }

    /** R1462：脑外心跳。旧行为超过 5 拍没有 tick 就是无主状态，绝不等到永久定身。 */
    public static void watchdog(EntityMaid maid, long now) {
        if (maid == null) {
            return;
        }
        UUID id = maid.m_20148_();
        LeapLease lease = LEASES.get(id);
        if (lease == null && !LEAPING.contains(id)) {
            return;
        }
        if (lease == null || now < lease.lastBehaviorTick || now - lease.lastBehaviorTick > 5L) {
            abortLeap(maid, now, lease == null ? "无所有权" : "旧行为心跳中断");
        }
    }

    /**
     * R1462：坠星之罚（phase 3）的外部驱动。Brain 不再咨询/调度 235 行为时，这里仍能
     * 把已起的跃起结算完，并在门禁通过时重新起跳——不再出现「站着不打也不跳」。
     */
    public static void tickAngelPhase3(EntityMaid maid, ServerLevel level, long gameTime) {
        try {
            tickAngelPhase3Unsafe(maid, level, gameTime);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
            if (gameTime % 20 == 0) {
                com.maidsmart.tool.PromaidLog.log("重锤异常",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + ignored);
            }
        }
    }

    private static final java.util.Map<UUID, Long> PHASE3_PROBE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void phase3Probe(EntityMaid maid, com.maidsmart.angel.EntityBulletAngel angel,
                                    long gameTime, boolean acting) {
        UUID id = maid.m_20148_();
        Long last = PHASE3_PROBE.get(id);
        if (last != null && gameTime - last < 20L) {
            return;
        }
        PHASE3_PROBE.put(id, gameTime);
        LeapLease lease = LEASES.get(id);
        LivingEntity target = currentTarget(maid);
        com.maidsmart.tool.PromaidLog.log("重锤探针", "phase3 acting=" + acting
                + " leaping=" + isLeaping(maid)
                + " gen=" + (lease == null ? 0L : lease.generation)
                + " 心跳=" + (lease == null ? -1L : lease.lastBehaviorTick)
                + " air=" + AIR_TICKS.getOrDefault(id, 0)
                + " clutch=" + FORCED_CLUTCH.containsKey(id)
                + " ground=" + maid.m_20096_()
                + " y=" + String.format(java.util.Locale.ROOT, "%.2f", maid.m_20186_())
                + " vy=" + String.format(java.util.Locale.ROOT, "%.3f", maid.m_20184_().f_82480_)
                + " fall=" + maid.f_19789_
                + " target=" + (target == null ? "无"
                : target.m_20078_() + "/" + String.format(java.util.Locale.ROOT, "%.1f",
                Math.sqrt(maid.m_20280_(target))))
                + " main=" + maid.m_21205_().m_41720_());
    }

    private static void tickAngelPhase3Unsafe(EntityMaid maid, ServerLevel level, long gameTime) {
        if (!(maid instanceof com.maidsmart.angel.EntityBulletAngel angel)
                || angel.getPhase().index() != 3) {
            return;
        }
        boolean acting = angel.isDying() || angel.isIntro() || angel.isReviving()
                || angel.isFarewell();
        phase3Probe(maid, angel, gameTime, acting);
        if (isLeaping(maid)) {
            if (acting || SelfPreservationBehavior.isSelfPreserving(maid)) {
                abortLeap(maid, gameTime, "演出/自保打断");
            } else {
                tickLeap(level, maid, gameTime);
            }
            return;
        }
        if (acting || SelfPreservationBehavior.isSelfPreserving(maid)
                || WaterClutchBehavior.isPending(maid)) {
            return;
        }
        if (!isMace(maid.m_21205_()) || currentTarget(maid) == null) {
            return;
        }
        if (canStart(level, maid) && tryStartLeap(level, maid, gameTime)) {
            com.maidsmart.tool.PromaidLog.log("重锤驱动", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " phase3 事件起跳");
        }
    }

    private static void abortLeap(EntityMaid maid, long now, String reason) {
        UUID id = maid.m_20148_();
        LeapLease lease = LEASES.remove(id);
        boolean flagged = LEAPING.remove(id);
        boolean counted = AIR_TICKS.remove(id) != null;
        if (lease == null && !flagged && !counted) {
            return;
        }
        FORCED_CLUTCH.remove(id);
        NEXT_ALLOWED.put(id, now + 5L);
        maid.m_183634_();
        com.maidsmart.tool.PromaidLog.log("重锤看门狗", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " " + reason + " → 收掉跃起 gen=" + (lease == null ? 0L : lease.generation)
                + " 心跳=" + (lease == null ? -1L : lease.lastBehaviorTick)
                + " brain=" + System.identityHashCode(maid.m_6274_())
                + " 地面=" + maid.m_20096_());
    }

    static boolean isTrialsItem(ItemStack stack, String path) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        String key = String.valueOf(ForgeRegistries.ITEMS.getKey(stack.m_41720_()));
        // R1460：1.20.1 的重锤回移植有两套命名——`trials:mace` 与部分整合包直接
        // 注册的 `minecraft:mace`。两棵树的「重锤口径」在这里对齐，否则天使拿着
        // minecraft:mace 时猛击链路整条不认。
        if (key.equals("trials:" + path) || key.equals("minecraft:" + path)) {
            return true;
        }
        // R2015：缺 Trials 时的内置标记替代品（标记斧头 = 重锤，标记雪球 = 风弹）。
        if ("mace".equals(path)) {
            return com.maidsmart.angel.AngelAddonSupport.isFallbackMace(stack)
                    || com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(stack);
        }
        if ("wind_charge".equals(path)) {
            return com.maidsmart.angel.AngelAddonSupport.isFallbackWindCharge(stack);
        }
        return false;
    }

    /** 【R1282】风暴附魔（1.21 原名 minecraft:wind_burst，1.20.1 回移植版叫 trials:wind_burst）。 */
    private static final String[] WIND_BURST_IDS = {"minecraft:wind_burst", "trials:wind_burst"};
    /** 风暴弹起的垂直初速（按等级小幅增加，封顶 1.8） */
    private static final double BOUNCE_UP = 1.0D;
    private static boolean windBurstProbed;
    private static net.minecraft.world.item.enchantment.Enchantment windBurstCache;

    /** 这把重锤上风暴附魔的等级（0 = 没有）。 */
    public static int windBurstLevel(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return 0;
        }
        try {
            if (!windBurstProbed) {
                windBurstProbed = true;
                for (String id : WIND_BURST_IDS) {
                    net.minecraft.world.item.enchantment.Enchantment e =
                            ForgeRegistries.ENCHANTMENTS.getValue(
                                    new net.minecraft.resources.ResourceLocation(id));
                    if (e != null) {
                        windBurstCache = e;
                        break;
                    }
                }
            }
            int actual = windBurstCache == null ? 0
                    : net.minecraft.world.item.enchantment.EnchantmentHelper
                    .m_44843_(windBurstCache, stack);
            return Math.max(actual, AngelWeaponEnchants.effectiveWindBurstLevel(stack));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
        return 0;
    }

    public static boolean isMace(ItemStack stack) {
        return isTrialsItem(stack, "mace");
    }

    /**
     * 【早期内部一千〇六十】这一拍是不是"重锤 + 风弹起跳猛击"档：主手重锤、猛击开着，
     * 且风弹条件满足（要求消耗风弹时身上至少有一枚）。
     * 单兵战术据此把绕圈半径压进猛击距离；轰炸链路据此等命中。
     */
    public static boolean maceLeapMode(EntityMaid maid) {
        if (maid == null || !com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_SMASH.get()) {
            return false;
        }
        if (!isMace(maid.m_21205_())) {
            return false;
        }
        // 【R1282】有风暴附魔时"弹起"由附魔给，不再要求背包里有风弹。
        return !com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                || hasWindCharge(maid) || windBurstLevel(maid.m_21205_()) > 0;
    }

    /**
     * 重锤档是否需要"先命中再放炸弹"。空袭任务（本行为让位给俯冲猛击）、骑乘、
     * 鞘翅、睡觉这些状态下猛击不会起跳，不能把轰炸链路一起锁死。
     */
    public static boolean waitsForMaceHit(EntityMaid maid) {
        if (!maceLeapMode(maid)) {
            return false;
        }
        if (maid.m_5803_() || maid.m_20159_() || maid.m_21255_()) {
            return false;
        }
        return !(MaidFlightKit.isFlightTask(maid) && MaidFlightKit.isModeActive(maid));
    }

    /**
     * 轰炸链路（TNT / 末地水晶 / 重生锚 / 床）现在能不能起手？
     * 非重锤档恒 true；重锤档只在上一次起跳**落地真的打中**之后放行——
     * 起跳那一 tick 清标记，{@link #smashHit} 命中后重新写上。
     */
    public static boolean bombingAllowed(EntityMaid maid) {
        if (!waitsForMaceHit(maid)) {
            return true;
        }
        return SMASH_HIT.contains(maid.m_20148_());
    }

    private static boolean isWindCharge(ItemStack stack) {
        return isTrialsItem(stack, "wind_charge");
    }

    /** Trials 的音效按注册名取；没装该模组时回退原版暴击音，绝不因缺音效崩 */
    static SoundEvent trialSound(String path, SoundEvent fallback) {
        SoundEvent sound = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("trials", path));
        return sound != null ? sound : fallback;
    }

    /** 当前攻击目标：优先 brain 的 ATTACK_TARGET，读不到再退回 Mob 原生目标 */
    private static LivingEntity currentTarget(EntityMaid maid) {
        Optional<LivingEntity> memory = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
        if (memory.isPresent() && memory.get().m_6084_()) {
            return memory.get();
        }
        LivingEntity target = maid.m_5448_();
        return target != null && target.m_6084_() ? target : null;
    }

    private static boolean hasMaceSomewhere(EntityMaid maid) {
        if (isMace(maid.m_21205_()) || isMace(maid.m_21206_())) {
            return true;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (isMace(inv.getStackInSlot(i))) {
                return true;
            }
        }
        return false;
    }

    private static int countWindCharges(EntityMaid maid) {
        int n = 0;
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.m_21205_())) {
            n++;
        }
        if (isWindCharge(maid.m_21205_())) {
            n++;
        }
        if (isWindCharge(maid.m_21206_())) {
            n++;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (isWindCharge(stack)) {
                n += stack.m_41613_();
            }
        }
        return n;
    }

    private static boolean hasWindCharge(EntityMaid maid) {
        // R2052：专武重锤视为自带风弹（不消耗自身）。
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.m_21205_())) {
            return true;
        }
        if (isWindCharge(maid.m_21206_())) {
            return true;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (isWindCharge(inv.getStackInSlot(i))) {
                return true;
            }
        }
        // 主手留给重锤，风弹只认副手/背包；额外容器（精妙背包/旅行者背包）也算。
        return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                MaidMaceSmashBehavior::isWindCharge);
    }

    private static boolean consumeWindCharge(EntityMaid maid) {
        // R2052：专武重锤视为自有风弹，不消耗物品。
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.m_21205_())) {
            return true;
        }
        // 真取物：先从额外容器搬一件到背包，下面的背包/副手扫描才拿得到。
        com.maidsmart.tool.MaidExtraContainer.pull(maid,
                MaidMaceSmashBehavior::isWindCharge, 1);
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (isWindCharge(inv.getStackInSlot(i))) {
                inv.extractItem(i, 1, false);
                return true;
            }
        }
        ItemStack off = maid.m_21206_();
        if (isWindCharge(off)) {
            off.m_41774_(1);
            return true;
        }
        return false;
    }

    private static void noteGate(EntityMaid maid, String reason, long gameTime) {
        try {
            if (!hasMaceSomewhere(maid)) {
                return;
            }
            long now = System.currentTimeMillis();
            Long last = LAST_GATE_LOG.get(maid.m_20148_());
            if (last != null && now - last < 5000L) {
                return;
            }
            LAST_GATE_LOG.put(maid.m_20148_(), now);
            LivingEntity target = currentTarget(maid);
            Long next = NEXT_ALLOWED.get(maid.m_20148_());
            com.maidsmart.tool.PromaidLog.log("重锤门", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 不触发: " + reason
                    + " | 主手=" + maid.m_21205_().m_41720_()
                    + " 风弹=" + countWindCharges(maid)
                    + " 目标=" + (target == null ? "无" : Math.round(maid.m_20270_(target)) + "格")
                    + " 地面=" + maid.m_20096_()
                    + " 冷却剩=" + (next == null ? 0 : Math.max(0, next - gameTime)) + "t");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
    }

    @Override
    protected boolean m_6114_(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        return canStart(level, maid);
    }

    /** R1464：天使复活/入场/退场——重锤链路整体让位。 */
    private static boolean angelBusy(EntityMaid maid) {
        return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.isReviving() || angel.isIntro()
                || angel.isDying() || angel.isFarewell());
    }

    /** R1462：门禁抽成静态，实体事件驱动与 Brain 行为共用同一套判据。 */
    private static boolean canStart(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_SMASH.get()) {
            return false;
        }
        if (angelBusy(maid)) {
            return false;
        }
        if (isLeaping(maid)) {
            return false;
        }
        if (!maid.m_20096_()) {
            return false; // R1465：起跳只从地面开始，空中让重力走完
        }
        if (!isMace(maid.m_21205_())) {
            noteGate(maid, "主手不是重锤", level.m_46467_());
            return false;
        }
        if (com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                && !hasWindCharge(maid) && windBurstLevel(maid.m_21205_()) <= 0) {
            noteGate(maid, "没有风弹（重锤+风弹缺一不可）", level.m_46467_());
            return false;
        }
        if (maid.m_5803_() || maid.m_20159_() || maid.m_21255_()) {
            noteGate(maid, "睡觉/骑乘/鞘翅中", level.m_46467_());
            return false;
        }
        if (MaidFlightKit.isFlightTask(maid) && MaidFlightKit.isModeActive(maid)) {
            noteGate(maid, "空袭任务进行中（让位给空袭起飞/俯冲猛击）", level.m_46467_());
            return false;
        }
        if (!maid.m_20096_() || maid.m_20069_()) {
            noteGate(maid, "不在实地（空中/水里）", level.m_46467_());
            return false;
        }
        LivingEntity target = currentTarget(maid);
        if (target == null) {
            noteGate(maid, "没有攻击目标（脑内记忆与 Mob 目标都为空）", level.m_46467_());
            return false;
        }
        if (target instanceof Player p && (p.m_5833_() || p.m_150110_().f_35937_)) {
            return false;
        }
        if (FriendlyFireGuard.isFriendly(maid, target)) {
            return false;
        }
        // R1841：天使的起跳上限随 ANGEL_LEAP_RANGE 放宽到 20 格（普通女仆仍是 16 格）。
        double maxLeap = maid instanceof com.maidsmart.angel.EntityBulletAngel
                ? ANGEL_LEAP_RANGE : 16.0D;
        if (maid.m_20280_(target) > maxLeap * maxLeap) {
            return false;
        }
        // 【R1279】起跳距离读她的基础手长（7 格）：怪进手长就该起手，不再等贴脸；
        // 配置只能在这个距离以内收紧（钳到 1~7），老 toml 里的大值小值都带不偏。
        // R1841：天使例外——锁敌范围内（50）但还没贴近时也要能起跳扑过去，
        // 阈值放到 {@link #ANGEL_LEAP_RANGE}（20，这一跳物理可达），避免原地抽搐。
        double range = Math.min(MaidReach.BASE, Math.max(1.0D,
                com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_TRIGGER_RANGE.get()));
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            range = Math.max(range, ANGEL_LEAP_RANGE);
        }
        if (maid.m_20270_(target) > range) {
            noteGate(maid, "超出她的手长（改用重锤平A）", level.m_46467_());
            return false;
        }
        Long next = NEXT_ALLOWED.get(maid.m_20148_());
        if (next != null && level.m_46467_() < next) {
            noteGate(maid, "冷却中", level.m_46467_());
            return false;
        }
        // 【R1279】只在引信快走完时让这一跳等几拍：以前是"炸弹没炸完就不跳"，
        // 一颗 TNT 4 秒引信 = 每跳白站几秒。没有炸弹时这条恒 false。
        if (MaidBombing.bombAboutToBlow(maid, level.m_46467_(), 15)) {
            noteGate(maid, "炸弹马上要炸（等这 15 拍，免得落地被掀飞）", level.m_46467_());
            return false;
        }
        return true;
    }

    @Override
    protected void m_6735_(ServerLevel level, EntityMaid maid, long gameTime) {
        tryStartLeap(level, maid, gameTime);
    }

    /** R1462：起跳抽成静态，事件驱动与 Brain 行为共用；已在跃起中不重复扣风弹。 */
    private static boolean tryStartLeap(ServerLevel level, EntityMaid maid, long gameTime) {
        if (isLeaping(maid)) {
            return false;
        }
        Long next = NEXT_ALLOWED.get(maid.m_20148_());
        if (next != null && gameTime < next) {
            return false; // R1465：任何入口都不得绕过落地冷却
        }
        LivingEntity target = currentTarget(maid);
        if (target == null) {
            return false;
        }
        // 【R1282】风暴附魔自带弹起：这一档不消耗背包里的风弹（"风暴弹起视为用过风弹"）。
        // R2052：专武重锤视为有风弹，使用 1.7 高跳且不消耗。
        boolean builtInWind = com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.m_21205_());
        boolean needWind = com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                && windBurstLevel(maid.m_21205_()) <= 0;
        boolean wind = builtInWind || (needWind && consumeWindCharge(maid));
        if (needWind && !wind) {
            return false;
        }
        double up = wind ? JUMP_UP_WIND : JUMP_UP;
        Vec3 mp = maid.m_20182_();
        // R1477：起跳给一次真正的抛物线初速——水平分量按「这一跳大概滞空多少拍」反推，
        // 之后只做弱修正（见 {@link #steerAirSoft}）。旧版竖直速度从 0 起步、水平每拍重写，
        // 看着就是「没有重力、直上直下」的原地弹跳。
        maid.m_20242_(false);
        double tx = target.m_20185_() - maid.m_20185_();
        double tz = target.m_20189_() - maid.m_20189_();
        double hd = Math.sqrt(tx * tx + tz * tz);
        double air = 2.0D * up / 0.08D;
        double hs = hd <= 0.30D ? 0.0D : Math.min(1.10D, hd / Math.max(6.0D, air) * 1.15D);
        double vx = hd <= 0.30D ? 0.0D : tx / hd * hs;
        double vz = hd <= 0.30D ? 0.0D : tz / hd * hs;
        maid.m_20256_(new Vec3(vx, up, vz));
        maid.f_19864_ = true; // 同步给客户端，否则本地看不到她起跳
        maid.m_21563_().m_24960_(target, 30.0f, 30.0f);
        BlockPos pos = maid.m_20183_();
        AngelVfx.send(level, ParticleTypes.f_123796_, mp.f_82479_, mp.f_82480_ + 1.0, mp.f_82481_,
                8, 1.5, 0.15, 1.5, 0.0);
        AngelVfx.send(level, ParticleTypes.f_123813_, mp.f_82479_, mp.f_82480_ + 1.0, mp.f_82481_,
                4, 1.8, 0.15, 1.8, 0.0);
        level.m_5594_(null, pos, trialSound("wind_charge", SoundEvents.f_12313_),
                SoundSource.NEUTRAL, wind ? 1.0f : 0.7f, 1.0f);
        UUID id = maid.m_20148_();
        beginLeap(maid, gameTime);
        // 新一跳开始：上一次的"已命中"到此作废。轰炸链路在重锤档必须等这一跳落地砸中，
        // 免得炸弹先落地把目标掀飞（反馈："重锤还没打到怪，怪先被炸飞了"）。
        SMASH_HIT.remove(id);
        com.maidsmart.tool.PromaidLog.log("重锤", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + (wind ? " 借风弹起跳猛击 " : " 起跳猛击 ")
                + (target.m_5446_() != null ? target.m_5446_().getString() : target.m_20148_().toString()));
        return true;
    }

    @Override
    protected boolean m_6737_(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        return isLeaping(maid);
    }

    @Override
    protected void m_6725_(ServerLevel level, EntityMaid maid, long gameTime) {
        tickLeap(level, maid, gameTime);
    }

    /** R1462：跃起结算抽成静态；事件与行为同一拍只执行一次。 */
    private static void tickLeap(ServerLevel level, EntityMaid maid, long gameTime) {
        UUID id = maid.m_20148_();
        if (!isLeaping(maid)) {
            return;
        }
        if (angelBusy(maid)) {
            abortLeap(maid, gameTime, "复活/演出打断");
            return;
        }
        LeapLease lease = LEASES.get(id);
        if (lease == null || lease.lastTick == gameTime) {
            return;
        }
        lease.lastTick = gameTime;
        long generation = lease.generation;
        touchLease(id, gameTime);
        LivingEntity target = currentTarget(maid);
        if (target != null) {
            maid.m_21563_().m_24960_(target, 30.0f, 30.0f);
        }
        int air = AIR_TICKS.getOrDefault(id, 0) + 1;
        AIR_TICKS.put(id, air);
        float peakFall = Math.max(LEAP_FALL.getOrDefault(id, 0.0F), Math.max(0.0F, maid.f_19789_));
        LEAP_FALL.put(id, peakFall);
        // 【R1279】空中补位移：起跳那一拍只有 0.15 的水平初速，几乎等于原地起跳，
        // 敌人一挪就砸空。现在每拍（含起跳当拍）把水平速度重写成"朝目标、按剩余
        // 水平距离给量"，越近越慢，最后几乎垂直落在它头上；竖直分量一律不动。
        // R1477：空中只做弱修正（15%），保留起跳给的动量与重力——不再每拍把水平速度整个重写。
        if (target != null) {
            steerAirSoft(maid, target);
        }
        if (air < MIN_AIR_TICKS) {
            return;
        }
        boolean aboutToLand = maid.m_20184_().f_82480_ < 0.0 && isNearGround(level, maid);
        if (!maid.m_20096_() && !aboutToLand && air < MAX_AIR_TICKS) {
            return;
        }
        LEAPING.remove(id);
        AIR_TICKS.remove(id);
        // R1460：先把落地前的真实落差记下来——smashHit 内部会 resetFallDistance，
        // 落地水/雪据此判断「这一跳到底值不值得垫」，普通风弹小跳不再铺桶。
        float landingFall = Math.max(maid.f_19789_, peakFall);
        // 【R1279】冷却从**落地**开始算：以前记在起跳那一拍，风弹一跳的滞空就把冷却
        // 吃掉大半，落地后还要再站几秒才有下一发（反馈："落地要等好几秒"）。
        // 现在落地即只等 cooldown（默认 20 拍 = 1 秒）。
        NEXT_ALLOWED.put(id, gameTime + Math.max(1,
                com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_COOLDOWN.get()));
        if (NEXT_ALLOWED.size() > 512) {
            NEXT_ALLOWED.values().removeIf(t -> t < gameTime);
        }
        // 【R1284】按"落点附近最近的活敌人"结算，而不是死咬起飞前锁定的那一个。
        int windBurst = windBurstLevel(maid.m_21205_());
        LivingEntity victim = nearestVictim(maid);
        boolean smashed = false;
        if (victim != null) {
            smashed = smashHit(level, maid, victim, landingFall);
            if (smashed) {
                lockTarget(maid, victim);
            }
        }
        // 【R1282】风暴附魔：这一记砸中了 → 把自己再弹起来接着砸（附魔就是这一发的"风弹"，
        // 不再消耗背包里的风弹）。没命中就不弹，免得白跳。
        com.maidsmart.tool.PromaidLog.log("重锤落地", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " gen=" + generation + " 拍=" + air
                + " 落差=" + String.format(java.util.Locale.ROOT, "%.1f", landingFall)
                + " 目标=" + (victim == null ? "无" : victim.m_5446_().getString())
                + " 命中=" + smashed + " 风暴=" + windBurst);
        if (smashed && windBurst > 0 && leaseCurrent(id, generation)) {
            bounceUp(level, id, maid, gameTime, generation, windBurst);
            return;
        }
        if (!leaseCurrent(id, generation)) {
            return; // 伤害事件重建了脑：旧调用栈不再写缓冲或任何后续状态
        }
        LEASES.remove(id);
        LEAP_FALL.remove(id);
        // 落地帧：先按此刻仍非零的坠落距离结算猛击，再请求落地缓冲，最后清坠落距离。
        // 1.20.1 没有 Neo 的强制通道兜底，这里无条件清一次——目标半空被打死/跑开时
        // 她不会按自起跳高度摔伤；有水桶时 WaterClutchBehavior 仍会在落点放一格水。
        requestForcedClutch(maid, landingFall);
        maid.m_183634_();
    }

    @Override
    protected void m_6732_(ServerLevel level, EntityMaid maid, long gameTime) {
        abortLeap(maid, gameTime, "行为停止");
    }

    /**
     * 基础攻击力 → 附魔修正 → 重锤下落加成 → 命中 → 附魔后效 → 耐久 + 清坠落。
     * 1.20.1 的生物路径没有“重锤加成”这一步，所以显式复刻。
     */
    private static boolean smashHit(ServerLevel level, EntityMaid maid, LivingEntity target,
                                    float forcedFall) {
        if (angelBusy(maid)) {
            maid.m_183634_();
            return false;
        }
        // R1798：格挡奖励停手窗口只停攻击——重锤下落这一记也不结算
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                && pauseAngel.duelAttackPaused()) {
            maid.m_183634_();
            return false;
        }
        maid.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
        // R1670：举盾正面挡下重锤——这一记整条不算（含后续强制结算）
        if (target instanceof net.minecraft.world.entity.player.Player shieldPlayer
                && com.maidsmart.angel.AngelRules.shieldBlocksFor(shieldPlayer, maid)) {
            com.maidsmart.angel.AngelRules.playDuelShieldBlock(shieldPlayer, maid);
            return false;
        }
        ItemStack weapon = maid.m_21205_();
        if (!isMace(weapon)) {
            maid.m_7327_(target);
            return false;
        }
        float fall = Math.max(maid.f_19789_, Math.max(0.0F, forcedFall));
        // 【R1233】激流推进时没有"自由下落"这个过程：推进剂每 tick 把整个速度矢量钉在视线方向上，
        // fallDistance 平飞时恒为 0，重锤那三段加成因此永远是 0——玩家看到的就是"软趴趴"。
        // 用撞击那一拍的合速度折算等效落差（1 格/tick ≈ 3.5 格），封顶 8 格（吃满最高一段）。
        if (com.maidsmart.combat.MaidRiptideBoost.isThrusting(maid)) {
            double speed = maid.m_20184_().m_82556_();
            fall = Math.max(fall, (float) Math.min(8.0, speed * 3.5));
        }
        float bonus = maceFallBonus(fall) + AngelWeaponEnchants.maceDensityBonus(weapon, fall);
        float damage = (float) maid.m_21133_(Attributes.f_22281_);
        DamageSource source = maid.m_269291_().m_269333_(maid);
        damage += EnchantmentHelper.m_44833_(weapon, target.m_6336_())
                + AngelWeaponEnchants.intrinsicDamageBonus(weapon, target);
        markCustomBonus(maid);
        boolean hit;
        float hpBefore = target.m_21223_();
        float absBefore = target.m_6103_();
        net.minecraft.world.entity.player.Player targetPlayer =
                target instanceof net.minecraft.world.entity.player.Player p ? p : null;
        com.maidsmart.angel.EntityBulletAngel duelAngel = maid
                instanceof com.maidsmart.angel.EntityBulletAngel a ? a : null;
        if (targetPlayer != null) {
            com.maidsmart.angel.AngelRules.clearPendingDuelDamage(targetPlayer);
            com.maidsmart.angel.AngelRules.planDuelDamage(duelAngel, targetPlayer, source,
                    damage + bonus);
        }
        try {
            hit = target.m_6469_(source, damage + bonus);
            // R1558：玩家吃她的伤害要有无敌帧——只对非玩家保留「清帧重打」的必中口径
            if (!hit && targetPlayer == null && target.f_19802_ > 0) {
                // 平A 刚打中时目标还在无敌帧里，猛击会被原版直接吞掉（hurt 返回 false）。
                // 与飞行作战 hitOne 同一口径：清掉无敌帧再结算一次——否则这一跳看起来砸中了，
                // 实际 0 伤害，也不会给轰炸链路放行。
                target.f_19802_ = 0;
                hit = target.m_6469_(source, damage + bonus);
            }
        } finally {
            unmarkCustomBonus(maid);
        }
        // R1654：1.20.1 的天使重锤打女仆——直接改血，绕过万法皆通的友伤还原
        if (duelAngel != null
                && target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid) {
            // R1655：玩家阵营的女仆只留 1 血——死亡交给 checkAllyDefeat 的定住链路
            float floor = (duelAngel.guardsInDuel(target)
                    || com.maidsmart.angel.AngelRules.isProtected(target))
                    ? com.maidsmart.angel.AngelRules.SURVIVAL_FLOOR : 0.0F;
            hit |= com.maidsmart.angel.AngelRules.forceMaidMaceDamage(
                    target, source, hpBefore, damage + bonus, floor);
        }
        // R1484：切磋专用强制结算——事件层被第三方吞掉时按缺口直接补写红心
        if (targetPlayer != null) {
            com.maidsmart.angel.AngelRules.settleDuelDamage(
                    duelAngel, targetPlayer, source, absBefore, hpBefore, hit);
        }
        // R1652：重锤打女仆留一条证据——命中值、血量变化、无敌帧一眼可查
        if (target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maidTarget) {
            com.maidsmart.tool.PromaidLog.log("重锤·女仆",
                    "target=" + com.maidsmart.tool.PromaidLog.nameOf(maidTarget)
                            + " 伤害=" + (damage + bonus) + " hp=" + hpBefore
                            + "->" + target.m_21223_() + " hit=" + hit
                            + " absorb=" + absBefore + " inv=" + target.f_19802_);
        }
        if (target instanceof net.minecraft.world.entity.player.Player) {
            float lastHurt = 0.0F;
            try {
                lastHurt = ((com.maidsmart.mixin.LivingEntitySpinAccessor) (Object) target)
                        .promaid$getLastHurt();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
            }
            com.maidsmart.tool.PromaidLog.log("天使打玩家", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " route=MACE base=" + damage + " bonus=" + bonus + " fall=" + fall
                    + " hp=" + hpBefore + "->" + target.m_21223_()
                    + " absorb=" + ((net.minecraft.world.entity.player.Player) target).m_6103_()
                    + " invuln=" + target.f_19802_ + " lastHurt=" + lastHurt + " hit=" + hit);
        }
        if (hit) {
            if (SMASH_HIT.size() > 512) {
                SMASH_HIT.clear();
            }
            SMASH_HIT.add(maid.m_20148_());
            // 【R1231】这一趟若拿激流三叉戟当推进物：同一砸再吃一记三叉戟伤害。
            if (com.maidsmart.combat.MaidRiptideBoost.isThrusting(maid)) {
                com.maidsmart.combat.MaidTridentSpinBehavior.propellantHit(maid, target);
            }
            int fireAspect = Math.max(EnchantmentHelper.m_44914_(maid),
                    AngelWeaponEnchants.missingFireAspect(weapon));
            if (fireAspect > 0 && !target.m_6060_()) {
                target.m_20254_(fireAspect * 4);
            }
            int knockback = EnchantmentHelper.m_44894_(maid)
                    + AngelWeaponEnchants.missingKnockback(weapon);
            if (knockback > 0) {
                double kx = net.minecraft.util.Mth.m_14031_(maid.m_146908_() * ((float) Math.PI / 180.0F));
                double kz = -net.minecraft.util.Mth.m_14089_(maid.m_146908_() * ((float) Math.PI / 180.0F));
                target.m_147240_(knockback * 0.5, kx, kz);
                maid.m_20256_(maid.m_20184_().m_82542_(0.6, 1.0, 0.6));
            }
            EnchantmentHelper.m_44823_(target, maid);
            // 【R1288】风暴的爆炸以**她**为圆心（wind_burst.json：affected=attacker、
            // radius 3.5、knockback 1.2~2.2），她落地时刚砸中的那个必然落在这 3.5 格里，
            // 会被整个推飞——下一跳锁着的人在几格外，链路直接断。被砸这一个只留小幅击退：
            // 竖直压到 0.30 以内、水平压到 0.45，人就留在她脚下。
            if (windBurstLevel(weapon) > 0) {
                Vec3 tv = target.m_20184_();
                double h2 = Math.sqrt(tv.f_82479_ * tv.f_82479_ + tv.f_82481_ * tv.f_82481_);
                double h = Math.min(h2, 0.45D);
                double ky = Math.min(tv.f_82480_, 0.30D);
                if (h2 > h || tv.f_82480_ > ky) {
                    double k = h2 > 1.0E-4D ? h / h2 : 0.0D;
                    target.m_20256_(new Vec3(tv.f_82479_ * k, ky, tv.f_82481_ * k));
                    target.f_19864_ = true;
                }
            }
            BlockPos pos = target.m_20097_();
            // R1483：1.21.1 同款重锤风暴——服务端只发 levelEvent 2013，客户端生成
            // 250 粒中心尘埃 + 500 粒半径 3.5 的尘环（贴图取落点方块）
            level.m_46796_(2013, pos, 750);
            level.m_5594_(null, pos, smashSound(maid, fall), SoundSource.PLAYERS, 1.0f, 1.0f);
            // R1655：事件层（LivingDamageEvent）在女仆目标上会被取消/还原，风爆群推在这里补一次；
            // beginSmashAoe 同 tick 只放一次，事件层已经推过时这里自动跳过。
            if (fall > 1.5F && beginSmashAoe(maid, level.m_46467_())) {
                applySmashKnockback(level, maid, target, fall);
            }
        }
        weapon.m_41622_(1, maid, e -> e.m_21166_(EquipmentSlot.MAINHAND));
        maid.m_183634_();
        return hit;
    }

    /** 猛击音效：贴地重砸 / 贴地砸 / 空中砸（音效按注册名查，缺 Trials 时回退原版） */
    static SoundEvent smashSound(EntityMaid maid, float fall) {
        if (maid.m_20096_()) {
            return fall > 5.0F
                    ? trialSound("mace_smash_ground_heavy", SoundEvents.f_12316_)
                    : trialSound("mace_smash_ground", SoundEvents.f_12316_);
        }
        return trialSound("mace_smash_air", SoundEvents.f_12313_);
    }

    /** 1.21.1 原版重锤下落加成（三段）。低于 1.5 格不触发猛击加伤。 */
    public static float maceFallBonus(float fall) {
        // R1728：落差封顶 8 格（原版重锤「三段吃满」的那一档）。
        // 她会从飞行高度俯冲几十格、且不吃坠落伤害——不封顶的话每一锤都按 40+ 格算，
        // 切磋保护（只留 70% 减伤、没有上限）反而比关掉保护（还有 90% 上限）更痛。
        fall = Math.min(fall, 8.0F);
        if (fall > 3.0F) {
            return 12.0F + 2.0F * (fall - 3.0F);
        }
        if (fall > 1.5F) {
            return 4.0F;
        }
        return 0.0F;
    }

    /** R1465：女仆/天使这一记重锤是否已由本类手算下落加成（事件层跳过）。 */
    public static void markCustomBonus(EntityMaid maid) {
        if (maid != null) {
            CUSTOM_BONUS.add(maid.m_20148_());
        }
    }

    public static void unmarkCustomBonus(EntityMaid maid) {
        if (maid != null) {
            CUSTOM_BONUS.remove(maid.m_20148_());
        }
    }

    public static boolean customBonus(EntityMaid maid) {
        return maid != null && CUSTOM_BONUS.contains(maid.m_20148_());
    }

    /** R1465：同 tick 只放一次群体击飞。 */
    public static boolean beginSmashAoe(EntityMaid maid, long gameTime) {
        UUID id = maid.m_20148_();
        Long last = LAST_SMASH_AOE.get(id);
        if (last != null && last == gameTime) {
            return false;
        }
        LAST_SMASH_AOE.put(id, gameTime);
        if (LAST_SMASH_AOE.size() > 512) {
            LAST_SMASH_AOE.values().removeIf(t -> t < gameTime);
        }
        return true;
    }

    /**
     * R1465：1.20.1 的 Trials 移植件没有 1.21.1 重锤的群体击飞。
     * 按原版公式补：命中点 3.5 格内、排除自己/主目标/友军，力度随落差和距离衰减。
     */
    public static void applySmashKnockback(ServerLevel level, EntityMaid maid,
                                           LivingEntity target, float fall) {
        if (fall <= 1.5F) {
            return;
        }
        double radius = 3.5D;
        double cx = target.m_20185_();
        double cy = target.m_20186_();
        double cz = target.m_20189_();
        boolean heavy = fall > 5.0F;
        for (LivingEntity other : level.m_6443_(LivingEntity.class,
                target.m_20191_().m_82400_(radius), e -> e != maid && e != target
                        && e.m_6084_() && !e.m_5833_() && smashable(maid, e))) {
            double dx = other.m_20185_() - cx;
            double dy = other.m_20186_() - cy;
            double dz = other.m_20189_() - cz;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > radius || dist < 1.0E-4D) {
                continue;
            }
            double power = (radius - dist) * 0.7D * (heavy ? 2.0D : 1.0D)
                    * (1.0D - other.m_21133_(Attributes.f_22278_));
            if (power <= 0.0D) {
                continue;
            }
            Vec3 v = other.m_20184_();
            // R1477：天使的冲击波只把人推开（水平），不再固定 +0.7 竖直——
            // 旧版一锤把一圈敌人全卷上天，下一跳永远追不到人。
            double up = maid instanceof com.maidsmart.angel.EntityBulletAngel
                    ? Math.min(0.25D, power * 0.35D) : 0.7D;
            other.m_20256_(new Vec3(v.f_82479_ + dx / dist * power,
                    v.f_82480_ + up, v.f_82481_ + dz / dist * power));
            other.f_19864_ = true;
            if (other instanceof net.minecraft.server.level.ServerPlayer sp) {
                sp.f_8906_.m_9829_(
                        new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
            }
        }
    }

    /**
     * R1517：空袭猛击命中后的风爆附魔表现。1.20.1 没有原版 wind_burst 的爆炸逻辑，
     * 而第 4 段起她整段在飞，地面重锤链路（bounceUp 的 GUST）不会启动——补一份同款：
     * 目标脚下一个 GUST 风团 + 周围非友军径向推开。不改她的飞行速度，避免和俯冲抢控制。
     */
    public static void angelWindBurst(ServerLevel level, EntityMaid maid, LivingEntity victim, int lv) {
        if (level == null || maid == null || victim == null || lv <= 0) {
            return;
        }
        try {
            BlockPos pos = victim.m_20183_();
            double cx = pos.m_123341_() + 0.5D;
            double cy = pos.m_123342_() + 0.3D;
            double cz = pos.m_123343_() + 0.5D;
            // R1517：只要一个风团——GUST 本身就是一整团风，叠环/云团会看成「很多朵云」
            AngelVfx.send(level, com.maidsmart.angel.AngelParticles.GUST.get(),
                    cx, cy, cz, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            level.m_5594_(null, pos, trialSound("wind_charge", SoundEvents.f_12313_),
                    SoundSource.NEUTRAL, 1.0f, 1.1f);
            com.maidsmart.tool.PromaidLog.log("重锤", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 空袭风爆 Lv" + lv + " @ " + pos.m_123341_() + "," + pos.m_123342_()
                    + "," + pos.m_123343_());
            double radius = 3.0D + 0.35D * lv;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    cx - radius, cy - 1.5D, cz - radius, cx + radius, cy + 2.5D, cz + radius);
            for (LivingEntity e : level.m_45976_(LivingEntity.class, box)) {
                if (e == maid || e == victim
                        || com.maidsmart.combat.FriendlyFireGuard.isFriendly(maid, e)) {
                    continue;
                }
                double dx = e.m_20185_() - cx;
                double dz = e.m_20189_() - cz;
                double len = Math.sqrt(dx * dx + dz * dz);
                if (len < 0.01D) {
                    continue;
                }
                e.m_147240_(0.45D + 0.12D * lv, dx / len, dz / len);
                e.m_20256_(e.m_20184_().m_82549_(new Vec3(0.0D, 0.32D, 0.0D)));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
    }

    /** 【R1282】风暴弹起：给一次竖直初速并重新进入"跃起"，空中继续下砸。 */
    private static void bounceUp(ServerLevel level, UUID id, EntityMaid maid, long gameTime,
                                 long generation, int lv) {
        if (!leaseCurrent(id, generation)) {
            com.maidsmart.tool.PromaidLog.log("重锤看门狗", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 旧调用栈试图复活跃起 gen=" + generation + " → 已丢弃");
            return;
        }
        Vec3 v = maid.m_20184_();
        // 【R1287】风暴只击飞**她自己**和旁边的生物，主目标不会被顶起来——
        // 所以不需要和对方比高度，也不需要读对方的竖直速度。
        double want = Math.min(1.8D, BOUNCE_UP + 0.2D * (lv - 1));
        // 【R1284】附魔/爆炸已经把她顶上去了就**不再叠一份**（以前是硬加 1.0，
        // 结果女仆和敌人一起飞天、"反复弹飞"根本接不上）。
        double up = Math.max(Math.max(0.0D, v.f_82480_), want);
        maid.m_20256_(new Vec3(v.f_82479_ * 0.3D, up, v.f_82481_ * 0.3D));
        maid.f_19864_ = true;
        // R1480：和 1.21.1 一致——风暴弹起后立刻重新进入跃起，下一拍继续追着目标下砸。
        // 旧版在这里退出跃起、等落地冷却，玩家一移动这一跳就断，表现为「只能对不会跑的怪连砸」。
        LEAPING.add(id);
        AIR_TICKS.put(id, 0);
        LEAP_FALL.put(id, 0.0F);
        touchLease(id, gameTime);
        NEXT_ALLOWED.put(id, gameTime + 1L);
        BlockPos pos = maid.m_20183_();
        // R1483：1.21.1 同款 GUST（gust_0..11 帧动画，满亮）
        AngelVfx.send(level, com.maidsmart.angel.AngelParticles.GUST.get(),
                pos.m_123341_() + 0.5, pos.m_123342_() + 0.2,
                pos.m_123343_() + 0.5, 10, 0.6, 0.2, 0.6, 0.0);
        level.m_5594_(null, pos, trialSound("wind_charge", SoundEvents.f_12313_),
                SoundSource.NEUTRAL, 1.0f, 1.2f);
        com.maidsmart.tool.PromaidLog.log("重锤", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " 风暴附魔弹起 Lv" + lv + "，继续空中下砸");
    }

    /**
     * 【R1284】落点附近"最近的活敌人"：她砸下去时旁边可能站着另一个怪，
     * 死咬起飞前锁定的那一个就会砸空（反馈："落地点是另一个敌人就不会触发攻击"）。
     * R1462：当前目标优先，判据只用此刻的 canAttack + 友军闸，不再要求近期交手。
     */
    private static LivingEntity nearestVictim(EntityMaid maid) {
        try {
            LivingEntity locked = currentTarget(maid);
            if (smashable(maid, locked) && maid.m_20280_(locked) < HIT_DIST_SQR) {
                return locked; // 起跳时已经合法的目标，落地不再过一遍索敌时间窗
            }
            LivingEntity best = null;
            double bestSq = HIT_DIST_SQR;
            java.util.List<LivingEntity> near = maid.m_9236_().m_6443_(LivingEntity.class,
                    maid.m_20191_().m_82400_(4.0D), e -> smashable(maid, e));
            for (LivingEntity e : near) {
                double d = maid.m_20280_(e);
                if (d < bestSq) {
                    bestSq = d;
                    best = e;
                }
            }
            return best;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
            return null;
        }
    }

    /** R1462：落地命中只看此刻是否合法可打，不要求五秒内已经见过血。 */
    private static boolean smashable(EntityMaid maid, LivingEntity target) {
        try {
            return target != null && target != maid && target.m_6084_()
                    && !FriendlyFireGuard.isFriendly(maid, target) && maid.m_6779_(target);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
            return false;
        }
    }

    /** 把她锁定的目标换成真正砸中的那个：弹起后的补位移与下一跳都朝它。 */
    private static void lockTarget(EntityMaid maid, LivingEntity victim) {
        try {
            maid.m_6274_().m_21879_(MemoryModuleType.f_26372_, victim);
            com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, victim);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
    }

    /**
     * R1480：空中每拍把水平速度重写成"朝目标、按剩余距离给量"（竖直分量不动）——
     * 与 1.21.1 的 steerAir 同口径。R1477 的 15% 弱修正追不上会走位的玩家，
     * 风暴连跳时第一跳之后就会越偏越远。
     */
    private static void steerAirSoft(EntityMaid maid, LivingEntity target) {
        Vec3 v = maid.m_20184_();
        double tx = target.m_20185_() - maid.m_20185_();
        double tz = target.m_20189_() - maid.m_20189_();
        double hd = Math.sqrt(tx * tx + tz * tz);
        if (hd <= 0.30D) {
            return;
        }
        double want = Math.min(LEAP_STEER_MAX, hd * LEAP_STEER_GAIN);
        maid.m_20256_(new Vec3(tx / hd * want, v.f_82480_, tz / hd * want));
        maid.f_19864_ = true;
    }

    /** R1462：落地只看真实碰撞支撑；细雪、花草等非实心格不再提前结束重锤。 */
    private static boolean isNearGround(ServerLevel level, EntityMaid maid) {
        BlockPos p = maid.m_20183_();
        for (int i = 0; i <= 1; i++) {
            BlockPos probe = p.m_6625_(-i);
            if (!level.m_8055_(probe).m_60742_(level, probe,
                    net.minecraft.world.phys.shapes.CollisionContext.m_82749_()).m_83281_()) {
                return true;
            }
        }
        return false;
    }
}
