package com.maidsmart.combat;

import com.maidsmart.angel.AngelVfx;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 机制（与原 mod 僵尸同款）：
 * - 女仆【主手持有重锤】且有存活敌对目标；
 * - 目标进入【起跳距离】（默认 3 格）→ 朝目标方向起跳（水平 0.15 + 垂直 1.2，
 *   原 mod 数值），带 GUST / GUST_EMITTER_SMALL 粒子与 WIND_CHARGE_BURST 音效；
 * - 下落途中贴地（或已落地）时若目标仍在 4 格内 → 出手猛砸，按原版
 *   MaceItem 的 fallDistance 加成结算（4f / 12+2(f-3) / 22+(f-8) 三段），
 *   然后清零坠落距离（同原版 postHurtEnemy：猛击免摔伤）。
 * 【为什么必须自己算加成】1.21.1 原版只有 Player.attack 会调
 * Item.getAttackDamageBonus（字节码实证：全 jar 仅 Player 引用），
 * Mob.doHurtTarget 走的是 ATTACK_DAMAGE 属性——所以生物拿重锤挥砍【没有】
 * 下落加成。这里显式复刻 Player.attack 的那一步：
 * EnchantmentHelper.modifyDamage → Item.getAttackDamageBonus → hurt。
 * 【与落地水的平衡】猛击跃起会坠落 8 格以上，若落地水/雪在落点放桶会清零 fallDistance（猛击加成全丢）。早期内部四百四十二改为【重锤专属落地水】： - 跃起全过程（LEAPING）通用落地水/雪【完全让位】——不再有"目标还在范围内就 抑制、跑出去就放开"的半吊子状态（旧版 suppressFallClutch 会让水在冲刺段 提前清零 fallDistance，或该放的时候来不及放）； - 落地帧（本行为结算完猛击之后）置位 FORCED_CLUTCH，由 WaterClutchBehavior 在 同一 tick 于落点【强制】放一格水（有水桶）/细雪（只有细雪桶）——落地摔不着， 而猛击加成已经在放水之前算完，两者不再互相干扰。 （顺序依赖 brain 优先级：本行为 235 先 tick，落地水 240 后 tick。） 【空中禁传送】跃起期间（isAirborne）禁止自动传送——跟随过远瞬移（女仆框架 teleportToOwner）、同维度远距拉回（含 Y 轴"搭太高"拉回）、跨维度跟随、 自保归位传送全部让位；否则她刚飞到高空就被拽回主人身边，猛击白跳、战位全乱。 玩家手动"一键集合/救援"与主人死亡传送不在此列（那是玩家/紧急意图）。 跃起最长 MAX_AIR_TICKS=100 tick（5 秒）自动收尾，不会长期禁传。 【重锤 + 风弹，缺一不可】要求（1.21.1）：只有同时持有重锤与风弹、并消耗 1 枚风弹时才起跳猛击；没有风弹就交还原版（女仆框架 正常持锤平砍）——旧版"不用 风弹也能直接起飞"太超标，已移除。起跳垂直初速 1.7。 （开关 combat.maceWindCharge 关掉 = 恢复旧的不消耗风弹自由起跳，不推荐。） 【附魔与玩家挥锤一致】伤害走 EnchantmentHelper.modifyDamage（锋利/亡灵杀手/ 节肢杀手）+ Item.getAttackDamageBonus（重锤下落三段 + 密度），火焰附加等走 doPostAttackEffects，耐久走 hurtAndBreak（含耐久附魔），【击退附魔】另行补算 modifyKnockback——原版这一步在 Mob.doHurtTarget 里，我们直接 hurt 会绕过它。
 */
public class MaidMaceSmashBehavior extends Behavior<EntityMaid> {

    /** 起跳垂直初速（参考 mod 的 jumpVector.y） */
    private static final double JUMP_UP = 1.2;
    /** 有风弹时的自我起跳垂直初速（更高的一跳） */
    private static final double JUMP_UP_WIND = 1.7;
    /** 落地命中判定距离平方（4 格 = 参考 mod 的 distanceToSqr <= 16） */
    private static final double HIT_DIST_SQR = 16.0;
    /** 起跳后至少这么多 tick 才允许判定落地（起跳当帧 onGround 可能仍为 true） */
    private static final int MIN_AIR_TICKS = 3;
    /** 空中超时兜底（tick）：卡住/被击退也要收尾，避免状态残留 */
    private static final int MAX_AIR_TICKS = 100;
    /**
     * R1841：天使第 3 段的起跳猛击距离（格）。
     * <p>普通女仆仍是 7 格手长；天使在锁敌范围内但没贴脸时，旧口径要等玩家进 7 格才起跳，
     * 期间只站在原地抽搐。20 格是这一跳（水平初速上限 1.10 × 约 30 拍滞空）物理上够得着
     * 的距离，再远就交给走路/空袭链路。
     */
    private static final double ANGEL_LEAP_RANGE = 20.0D;

    /** 每只女仆的冷却到期 gameTime；行为实例可能共享，统一按 UUID 存 */
    private static final Map<UUID, Long> NEXT_ALLOWED = new HashMap<>();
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
    /** 早期内部四百四十二：落地帧"强制放一格缓冲"请求 → 落地前真实落差（格）——由 WaterClutchBehavior 消费 */
    private static final Map<UUID, Float> FORCED_CLUTCH = new HashMap<>();
    /** R1462：每跳的所有权与最后心跳；脑重建后由实体 tick 回收，不再靠旧行为自醒。 */
    private static final Map<UUID, LeapLease> LEASES = new HashMap<>();
    /** 本跳见过的最大真实落差；细雪清零前的值也要留给猛击与风暴。 */
    private static final Map<UUID, Float> LEAP_FALL = new HashMap<>();
    private static long nextGeneration;

    private static final class LeapLease {
        final long generation;
        long lastBehaviorTick;

        LeapLease(long generation, long lastBehaviorTick) {
            this.generation = generation;
            this.lastBehaviorTick = lastBehaviorTick;
        }
    }
    /** 早期内部四百三十七：门禁诊断节流（每只女仆 5 秒最多一条，pro maid.log 搜「重锤门」） */
    private static final Map<UUID, Long> LAST_GATE_LOG = new HashMap<>();

    public MaidMaceSmashBehavior() {
        super(Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /** 是否处于猛击跃起中（单兵战术让位用） */
    public static boolean isLeaping(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        UUID id = maid.getUUID();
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
        return maid.getDeltaMovement().y < 0.0D ? 2 : 1;
    }


    /**
     * 早期内部四百四十二：是否处于"重锤空中状态"——跃起期间禁止自动传送 + 禁止通用
     * 落地缓冲（保住 fallDistance 给猛击）。与 isLeaping 同义，语义名更明确。
     * 早期内部：飞行作战（滑翔/俯冲）同属"空中且靠坠落距离吃加成"，一并算进来——
     * 否则突袭途中会被传送链拽走、或被落地水提前清零坠落距离。
     */
    public static boolean isAirborne(EntityMaid maid) {
        return isLeaping(maid) || MaidFlightKit.isFlightAirborne(maid);
    }

    /**
     * 早期内部：外部（飞行作战俯冲落地时）请求一次落地缓冲——语义与跃起落地帧
     * 完全相同，由 WaterClutchBehavior 在同一 tick 消费，在落点强放一格水/雪。
     */
    public static void requestForcedClutch(EntityMaid maid, float fall) {
        if (maid != null) {
            // 早期内部四百四十二 / 早期内部：兜底清理——落地缓冲开关全关时没人消费，
            // 残留 UUID 会在同 UUID 女仆下次落地时误触发。飞行作战（俯冲）也走本
            // 通道，所以上限判定不能只看 LEAPING。
            if (FORCED_CLUTCH.size() > 256) {
                FORCED_CLUTCH.clear();
            }
            FORCED_CLUTCH.put(maid.getUUID(), Math.max(0.0F, fall));
        }
    }

    /**
     * 死亡 / 收魂 / 区块卸载 / 重新入世：清掉按 UUID 残留的全部猛击状态。
     *
     * <p>空中或跃起中死亡时行为走不到 {@code stop()}，{@code LEAPING} 会留一条旧 UUID；
     * 女仆复活后 UUID 不变的话，{@code checkExtraStartConditions} 的第一道
     * {@code LEAPING.contains} 门永远返回 false——不消耗风弹、也不打「重锤门」诊断，
     * 表现为「突然再也不用风弹起跳了」。必须由转移事件主动清。
     */
    public static void forget(java.util.UUID maidId) {
        if (maidId == null) {
            return;
        }
        LEAPING.remove(maidId);
        AIR_TICKS.remove(maidId);
        NEXT_ALLOWED.remove(maidId);
        FORCED_CLUTCH.remove(maidId);
        LAST_GATE_LOG.remove(maidId);
        SMASH_HIT.remove(maidId);
        LEASES.remove(maidId);
        LEAP_FALL.remove(maidId);
    }

    /** 服务端启动/停止兜底：静态表不能跨会话残留。 */
    public static void clearAll() {
        LEAPING.clear();
        AIR_TICKS.clear();
        NEXT_ALLOWED.clear();
        FORCED_CLUTCH.clear();
        LAST_GATE_LOG.clear();
        SMASH_HIT.clear();
        LEASES.clear();
        LEAP_FALL.clear();
    }

    /**
     * 早期内部四百四十二：消费一次"落地帧强制缓冲"请求（WaterClutchBehavior 调用）。
     * 只在【本行为已结算完猛击、即将触地】的那一 tick 为 true——落地水据此在落点
     * 强制放一格水/雪，不看清零阈值、不看 suppress 条件。只成功一次。
     */
    public static Float consumeForcedClutch(EntityMaid maid) {
        return maid == null ? null : FORCED_CLUTCH.remove(maid.getUUID());
    }

    private static long beginLeap(EntityMaid maid, long now) {
        UUID id = maid.getUUID();
        long generation = ++nextGeneration;
        LEASES.put(id, new LeapLease(generation, now));
        LEAPING.add(id);
        AIR_TICKS.put(id, 0);
        LEAP_FALL.put(id, Math.max(0.0F, maid.fallDistance));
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
        UUID id = maid.getUUID();
        LeapLease lease = LEASES.get(id);
        if (lease == null && !LEAPING.contains(id)) {
            return;
        }
        if (lease == null || now < lease.lastBehaviorTick || now - lease.lastBehaviorTick > 5L) {
            abortLeap(maid, now, lease == null ? "无所有权" : "旧行为心跳中断");
        }
    }

    private static void abortLeap(EntityMaid maid, long now, String reason) {
        UUID id = maid.getUUID();
        LeapLease lease = LEASES.remove(id);
        boolean flagged = LEAPING.remove(id);
        boolean counted = AIR_TICKS.remove(id) != null;
        if (lease == null && !flagged && !counted) {
            return;
        }
        FORCED_CLUTCH.remove(id);
        NEXT_ALLOWED.put(id, now + 5L);
        maid.resetFallDistance();
        com.maidsmart.tool.PromaidLog.log("重锤看门狗", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " " + reason + " → 收掉跃起 gen=" + (lease == null ? 0L : lease.generation)
                + " 心跳=" + (lease == null ? -1L : lease.lastBehaviorTick)
                + " brain=" + System.identityHashCode(maid.getBrain())
                + " 地面=" + maid.onGround());
    }

    /**
     * 早期内部四百三十七：当前攻击目标——优先读脑内 ATTACK_TARGET，读不到就退回
     * `maid.getTarget()`（Mob 原生目标）。反馈"自主战斗能触发、女仆框架 原生攻击
     * 不能触发"，两种战斗模式写入目标的位置可能不同，两条都认，避免漏触发。
     */
    private static LivingEntity currentTarget(EntityMaid maid) {
        Optional<LivingEntity> ot = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET);
        if (ot.isPresent() && ot.get().isAlive()) {
            return ot.get();
        }
        LivingEntity t = maid.getTarget();
        return t != null && t.isAlive() ? t : null;
    }

    /** 诊断：记录一次"拿着重锤却没触发"的原因（每只女仆 5 秒最多一条） */
    private static void noteGate(EntityMaid maid, String reason, long gameTime) {
        try {
            if (!hasMaceSomewhere(maid)) {
                return; // 压根没重锤的女仆不记（避免刷屏）
            }
            long now = System.currentTimeMillis();
            Long last = LAST_GATE_LOG.get(maid.getUUID());
            if (last != null && now - last < 5000L) {
                return;
            }
            LAST_GATE_LOG.put(maid.getUUID(), now);
            LivingEntity t = currentTarget(maid);
            Long next = NEXT_ALLOWED.get(maid.getUUID());
            com.maidsmart.tool.PromaidLog.log("重锤门", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 不触发: " + reason
                    + " | 主手=" + maid.getMainHandItem().getItem()
                    + " 风弹=" + countWindCharges(maid)
                    + " 目标=" + (t == null ? "无" : Math.round(maid.distanceTo(t)) + "格")
                    + " 地面=" + maid.onGround()
                    + " 冷却剩=" + (next == null ? 0 : Math.max(0, next - gameTime)) + "t");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
    }

    private static boolean hasMaceSomewhere(EntityMaid maid) {
        if (isMace(maid.getMainHandItem()) || isMace(maid.getOffhandItem())) {
            return true;
        }
        net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (isMace(inv.getStackInSlot(i))) {
                return true;
            }
        }
        return false;
    }

    private static int countWindCharges(EntityMaid maid) {
        int n = 0;
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.getMainHandItem())) {
            n++;
        }
        if (maid.getMainHandItem().is(Items.WIND_CHARGE)) {
            n++;
        }
        if (maid.getOffhandItem().is(Items.WIND_CHARGE)) {
            n++;
        }
        net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (inv.getStackInSlot(i).is(Items.WIND_CHARGE)) {
                n += inv.getStackInSlot(i).getCount();
            }
        }
        return n;
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_SMASH.get()) {
            return false;
        }
        // R1463：天使复活/入场/退场期间不开始重锤跃起，避免和演出抢速度。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.isReviving() || angel.isIntro() || angel.isDying() || angel.isFarewell())) {
            return false;
        }
        if (isLeaping(maid)) {
            return false;
        }
        // 只认主手重锤（装备由 MaidToolAutoEquip 按任务选武器；重锤有攻击力属性，
        // 会被当作近战武器选中——只有它时才走本行为）
        if (!isMace(maid.getMainHandItem())) {
            noteGate(maid, "主手不是重锤", level.getGameTime());
            return false;
        }
        // 要求（1.21.1）：**必须同时持有重锤与风弹**才允许起跳猛击——没有风弹就
        // 交还原版（女仆框架 正常持锤平砍），不再出现"不用风弹也能直接起飞"的超标行为。
        if (com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                && !hasWindCharge(maid) && windBurstLevel(maid.getMainHandItem()) <= 0) {
            noteGate(maid, "没有风弹（重锤+风弹缺一不可）", level.getGameTime());
            return false;
        }
        if (maid.isSleeping() || maid.isPassenger() || maid.isFallFlying()) {
            noteGate(maid, "睡觉/骑乘/鞘翅中", level.getGameTime());
            return false;
        }
        // 早期内部六百四十一【空袭进行中：地面猛击让位给空袭起飞】。
        // 反馈原文："再配合三叉戟和重锤的时候女仆会在还没起飞的时候开始就打出一次风暴。"
        // 根因：本行为是**与空袭任务无关的全局 core 行为**（优先级 235，远高于空袭那一条），
        // 唯一空中门只有上面那句 isFallFlying——她站在地上、目标进 3 格时，它会在同一 tick
        // **抢在空袭起飞之前**起跳（GUST + WIND_CHARGE_BURST），贴地那一帧 smashHit 再甩出一发
        // 重锤风爆，于是"还没起飞就先炸一次
        // 风暴"，那一下的击退还会给她叠上竖直速度（① 的"配合重锤弹射起跳飞出 100 格"）。
        // 现在：**空袭任务 + 三件套齐**（= 她本来就要起飞）时本行为不抢跑，那一轮的重锤猛击交给 空袭自己的收翅俯冲（{@code MaidFlightCombatBehavior.hitOne} 会强制写 fallDistance， 风爆照炸、伤害照算）。三件套不齐（她飞不了）时一切照旧，猛击仍是她在地面上的战斗手段。
        if (MaidFlightKit.isFlightTask(maid) && MaidFlightKit.isModeActive(maid)) {
            noteGate(maid, "空袭任务进行中（让位给空袭起飞/俯冲猛击）", level.getGameTime());
            return false;
        }
        if (!maid.onGround() || maid.isInWater()) {
            noteGate(maid, "不在实地（空中/水里）", level.getGameTime());
            return false; // 必须站在实地才能起跳
        }
        LivingEntity target = currentTarget(maid);
        if (target == null) {
            noteGate(maid, "没有攻击目标（脑内记忆与 Mob 目标都为空）", level.getGameTime());
            return false;
        }
        if (target instanceof Player p && (p.isSpectator() || p.getAbilities().instabuild)) {
            return false;
        }
        if (FriendlyFireGuard.isFriendly(maid, target)) {
            return false;
        }
        // R1841：天使的起跳上限随 ANGEL_LEAP_RANGE 放宽到 20 格（普通女仆仍是 16 格）。
        double maxLeap = maid instanceof com.maidsmart.angel.EntityBulletAngel
                ? ANGEL_LEAP_RANGE : 16.0D;
        if (maid.distanceToSqr(target) > maxLeap * maxLeap) {
            return false; // 参考 mod：16 格内；天使按本轮 20 格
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
        if (maid.distanceTo(target) > range) {
            noteGate(maid, "超出她的手长（改用重锤平A）", level.getGameTime());
            return false;
        }
        Long next = NEXT_ALLOWED.get(maid.getUUID());
        if (next != null && level.getGameTime() < next) {
            noteGate(maid, "冷却中", level.getGameTime());
            return false;
        }
        // 【R1279】只在引信快走完时让这一跳等几拍：以前是"炸弹没炸完就不跳"，
        // 一颗 TNT 4 秒引信 = 每跳白站几秒。没有炸弹时这条恒 false。
        if (MaidBombing.bombAboutToBlow(maid, level.getGameTime(), 15)) {
            noteGate(maid, "炸弹马上要炸（等这 15 拍，免得落地被掀飞）", level.getGameTime());
            return false;
        }
        return true;
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long gameTime) {
        LivingEntity target = currentTarget(maid);
        if (target == null) {
            return;
        }
        // 【R1282】风暴附魔自带弹起：这一档不消耗背包里的风弹（"风暴弹起视为用过风弹"）。
        // R2052：专武重锤视为有风弹，使用 1.7 高跳且不消耗。
        boolean builtInWind = com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.getMainHandItem());
        boolean needWind = com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                && windBurstLevel(maid.getMainHandItem()) <= 0;
        boolean wind = builtInWind || (needWind && consumeWindCharge(maid));
        if (needWind && !wind) {
            return; // 保险：checkExtraStartConditions 已保证有风弹
        }
        double up = wind ? JUMP_UP_WIND : JUMP_UP;
        Vec3 mp = maid.position();
        // 【R1279】起跳这一拍就把水平速度交给 steerAir：以前只有 0.15 的水平初速，
        // 看着就是"原地起跳"，风弹那 1.7 的滞空全花在竖直方向上了。
        maid.setDeltaMovement(new Vec3(0.0D, up, 0.0D));
        maid.hurtMarked = true; // 同步给客户端，否则本地看不到她起跳
        steerAir(maid, target);
        maid.getLookControl().setLookAt(target, 30.0f, 30.0f);
        // 起跳特效（参考 mod：GUST + GUST_EMITTER_SMALL + WIND_CHARGE_BURST）
        AngelVfx.send(level, ParticleTypes.GUST, mp.x, mp.y + 1.0, mp.z, 5, 0.5, 0.5, 0.5, 0.1);
        AngelVfx.send(level, ParticleTypes.GUST_EMITTER_SMALL, mp.x, mp.y + 1.0, mp.z, 4, 0.4, 0.4, 0.4, 0.08);
        level.playSound(null, mp.x, mp.y, mp.z, SoundEvents.WIND_CHARGE_BURST.value(),
                SoundSource.NEUTRAL, wind ? 1.0f : 0.7f, 1.0f);
        UUID id = maid.getUUID();
        beginLeap(maid, gameTime);
        // 新一跳开始：上一次的"已命中"到此作废。轰炸链路在重锤档必须等这一跳落地砸中，
        // 免得炸弹先落地把目标掀飞（反馈："重锤还没打到怪，怪先被炸飞了"）。
        SMASH_HIT.remove(id);
        // 兜底清理：落地水开关全关时 FORCED_CLUTCH 没人消费，防止长期残留
        if (FORCED_CLUTCH.size() > 256) {
            FORCED_CLUTCH.keySet().removeIf(u -> !LEAPING.contains(u));
        }
        com.maidsmart.tool.PromaidLog.log("重锤", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + (wind ? " 借风弹起跳猛击 " : " 起跳猛击 ")
                + (target.getDisplayName() != null ? target.getDisplayName().getString() : target.getUUID().toString()));
    }

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        return isLeaping(maid);
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        UUID id = maid.getUUID();
        if (!isLeaping(maid)) {
            return;
        }
        long generation = leaseGeneration(id);
        touchLease(id, gameTime);
        LivingEntity target = currentTarget(maid);
        if (target != null) {
            maid.getLookControl().setLookAt(target, 30.0f, 30.0f);
        }
        int air = AIR_TICKS.getOrDefault(id, 0) + 1;
        AIR_TICKS.put(id, air);
        float peakFall = Math.max(LEAP_FALL.getOrDefault(id, 0.0F), Math.max(0.0F, maid.fallDistance));
        LEAP_FALL.put(id, peakFall);
        // 【R1279】空中补位移：起跳那一拍只有 0.15 的水平初速，几乎等于原地起跳，
        // 敌人一挪就砸空。现在每拍（含起跳当拍）把水平速度重写成"朝目标、按剩余
        // 水平距离给量"，越近越慢，最后几乎垂直落在它头上；竖直分量一律不动。
        if (target != null) {
            steerAir(maid, target);
        }
        if (air < MIN_AIR_TICKS) {
            return;
        }
        // 收尾时机（参考 mod）：下落中贴近地面（提前一 tick 落地——这样清零
        // fallDistance 能赶在原版落地摔伤判定之前）或已落地，或超时兜底
        boolean aboutToLand = maid.getDeltaMovement().y < 0.0 && isNearGround(level, maid);
        if (!maid.onGround() && !aboutToLand && air < MAX_AIR_TICKS) {
            return;
        }
        LEAPING.remove(id);
        AIR_TICKS.remove(id);
        // R1460：先把落地前的真实落差记下来——smashHit 内部会 resetFallDistance，
        // 落地水/雪据此判断「这一跳到底值不值得垫」，普通风弹小跳不再铺桶。
        float landingFall = Math.max(maid.fallDistance, peakFall);
        // 【R1279】冷却从**落地**开始算：以前记在起跳那一拍，风弹一跳的滞空就把冷却
        // 吃掉大半，落地后还要再站几秒才有下一发（反馈："落地要等好几秒"）。
        // 现在落地即只等 cooldown（默认 20 拍 = 1 秒）。
        NEXT_ALLOWED.put(id, gameTime + Math.max(1, com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_COOLDOWN.get()));
        if (NEXT_ALLOWED.size() > 512) {
            NEXT_ALLOWED.values().removeIf(t -> t < gameTime);
        }
        // 早期内部四百四十二：顺序不能反——先用【此刻仍非零的 fallDistance】结算猛击，
        // 再置位"落地帧强制缓冲"请求，让 WaterClutchBehavior（优先级 240，在本行为
        // 235 之后 tick）在同一 tick 于落点强放一格水/雪。反过来的话水会先清零
        // fallDistance，重锤下落加成全部丢失。
        // 【R1284】按"落点附近最近的活敌人"结算，而不是死咬起飞前锁定的那一个。
        int windBurst = windBurstLevel(maid.getMainHandItem());
        LivingEntity victim = nearestVictim(maid);
        boolean smashed = false;
        if (victim != null) {
            smashed = smashHit(level, maid, victim, landingFall);
            if (smashed) {
                lockTarget(maid, victim);
            }
        }
        // 【R1282】风暴附魔：这一记砸中了 → 把自己再弹起来接着砸（附魔就是这一发的"风弹"）。
        com.maidsmart.tool.PromaidLog.log("重锤落地", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " gen=" + generation + " 拍=" + air
                + " 落差=" + String.format(java.util.Locale.ROOT, "%.1f", landingFall)
                + " 目标=" + (victim == null ? "无" : victim.getDisplayName().getString())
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
        requestForcedClutch(maid, landingFall);
        // R1462：未命中/无风暴也必须收尾；否则下一拍会被当成普通坠落再铺一次雪。
        maid.resetFallDistance();
    }

    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long gameTime) {
        abortLeap(maid, gameTime, "行为停止");
    }

    /**
     * 复刻 Player.attack 对重锤的处理（原版生物路径不含这段，必须自己做）：
     * 基础攻击力 → 附魔修正 → 重锤下落加成 → 命中 → 附魔后效 → 耐久 + 清坠落。
     */
    private static boolean smashHit(ServerLevel level, EntityMaid maid, LivingEntity target,
                                    float forcedFall) {
        // R1798：格挡奖励停手窗口只停攻击——重锤下落这一记也不结算
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                && pauseAngel.duelAttackPaused()) {
            return false;
        }
        // 早期内部五百六十九：命中瞬间的挥臂动画。本方法全程直接 hurt 结算，旧版只播
        // 粒子音效不挥臂（反馈："下落攻击的时候没有攻击的动作，只有效果"）。挥在结算前，
        // 途中换武器走 doHurtTarget 的那条也一并有动作；纯视觉，不写任何伤害/记忆。
        maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        // R1670：举盾正面挡下重锤——这一记整条不算（含后续强制结算）
        if (target instanceof net.minecraft.world.entity.player.Player shieldPlayer
                && com.maidsmart.angel.AngelRules.shieldBlocksFor(shieldPlayer, maid)) {
            com.maidsmart.angel.AngelRules.playDuelShieldBlock(shieldPlayer, maid);
            return false;
        }
        ItemStack weapon = maid.getMainHandItem();
        if (!isMace(weapon)) {
            maid.doHurtTarget(target); // 途中换了武器 → 退回普通近战
            return false;
        }
        // R1462：细雪可能已清零实时 fallDistance；把本跳峰值保留到附魔后效结束。
        maid.fallDistance = Math.max(maid.fallDistance, Math.max(0.0F, forcedFall));
        float damage = (float) maid.getAttributeValue(Attributes.ATTACK_DAMAGE);
        DamageSource source = maid.damageSources().mobAttack(maid);
        damage = EnchantmentHelper.modifyDamage(level, weapon, target, source, damage)
                + AngelWeaponEnchants.intrinsicDamageBonus(weapon, target);
        float bonus = weapon.getItem().getAttackDamageBonus(target, damage, source);
        // 【R1233】激流推进时没有"自由下落"这个过程：推进剂每 tick 把整个速度矢量钉在视线方向上，
        // fallDistance 平飞时恒为 0，重锤那三段加成因此永远是 0——玩家看到的就是"软趴趴"。
        // 用撞击那一拍的合速度折算等效落差（1 格/tick ≈ 3.5 格），封顶 8 格（吃满最高一段）。
        if (com.maidsmart.combat.MaidRiptideBoost.isThrusting(maid)) {
            float eq = (float) Math.min(8.0, maid.getDeltaMovement().length() * 3.5);
            bonus += maceFallBonus(eq);
        }
        net.minecraft.world.entity.player.Player targetPlayer =
                target instanceof net.minecraft.world.entity.player.Player p ? p : null;
        com.maidsmart.angel.EntityBulletAngel duelAngel = maid
                instanceof com.maidsmart.angel.EntityBulletAngel a ? a : null;
        float hpBefore = target.getHealth();
        float absBefore = target.getAbsorptionAmount();
        if (targetPlayer != null) {
            com.maidsmart.angel.AngelRules.clearPendingDuelDamage(targetPlayer);
            com.maidsmart.angel.AngelRules.planDuelDamage(duelAngel, targetPlayer, source,
                    damage + bonus);
        }
        boolean hit = target.hurt(source, damage + bonus);
        // R1558：玩家吃她的伤害要有无敌帧——只对非玩家保留「清帧重打」的必中口径
        if (!hit && targetPlayer == null && target.invulnerableTime > 0) {
            // 平A 刚打中时目标还在无敌帧里，猛击会被原版直接吞掉（hurt 返回 false）。
            // 与飞行作战 hitOne 同一口径：清掉无敌帧再结算一次——否则这一跳看起来砸中了，
            // 实际 0 伤害，也不会给轰炸链路放行。
            target.invulnerableTime = 0;
            hit = target.hurt(source, damage + bonus);
        }
        // R1484：切磋专用强制结算——事件层被第三方吞掉时按缺口直接补写红心
        if (targetPlayer != null) {
            com.maidsmart.angel.AngelRules.settleDuelDamage(
                    duelAngel, targetPlayer, source, absBefore, hpBefore, hit);
        }
        if (hit) {
            if (SMASH_HIT.size() > 512) {
                SMASH_HIT.clear();
            }
            SMASH_HIT.add(maid.getUUID());
            // 【R1231】这一趟若拿激流三叉戟当推进物：同一砸再吃一记三叉戟伤害。
            if (com.maidsmart.combat.MaidRiptideBoost.isThrusting(maid)) {
                com.maidsmart.combat.MaidTridentSpinBehavior.propellantHit(maid, target);
            }
            // 附魔后效（火焰附加等 POST_ATTACK 组件）
            EnchantmentHelper.doPostAttackEffects(level, target, source);
            AngelWeaponEnchants.applyMissingFireAspect(target, weapon);
            // 附魔【击退】：原版由 Mob.doHurtTarget 计算并施加，我们直接 hurt 会绕过它
            // ——不补这一步，女仆重锤吃了击退附魔也不会击退（反馈："附魔对女仆操作重锤有用吗"）
            float knockback = EnchantmentHelper.modifyKnockback(level, weapon, target, source, 0.0f)
                    + AngelWeaponEnchants.missingKnockback(weapon);
            if (knockback > 0.0f) {
                double kx = net.minecraft.util.Mth.sin(maid.getYRot() * ((float) Math.PI / 180.0F));
                double kz = -net.minecraft.util.Mth.cos(maid.getYRot() * ((float) Math.PI / 180.0F));
                target.knockback(knockback * 0.5, kx, kz);
                maid.setDeltaMovement(maid.getDeltaMovement().multiply(0.6, 1.0, 0.6));
            }
            // 【R1288】风暴的爆炸以**她**为圆心（wind_burst.json：affected=attacker、
            // radius 3.5、knockback 1.2~2.2），她落地时刚砸中的那个必然落在这 3.5 格里，
            // 会被整个推飞——下一跳锁着的人在几格外，链路直接断。被砸这一个只留小幅击退：
            // 竖直压到 0.30 以内、水平压到 0.45，人就留在她脚下。
            if (windBurstLevel(weapon) > 0) {
                Vec3 tv = target.getDeltaMovement();
                double h2 = Math.sqrt(tv.x * tv.x + tv.z * tv.z);
                double h = Math.min(h2, 0.45D);
                double ky = Math.min(tv.y, 0.30D);
                if (h2 > h || tv.y > ky) {
                    double k = h2 > 1.0E-4D ? h / h2 : 0.0D;
                    target.setDeltaMovement(new Vec3(tv.x * k, ky, tv.z * k));
                    target.hurtMarked = true;
                }
            }
            // 原版猛砸【冲击表现】（即使无附魔也有）：在目标脚下喷砸击烟尘环
            // （LevelEvent.PARTICLES_SMASH_ATTACK = 2013，data 750——照 MaceItem.knockback 的原版数值）
            level.levelEvent(net.minecraft.world.level.block.LevelEvent.PARTICLES_SMASH_ATTACK,
                    target.getOnPos(), 750);
            // 音效按原版选择：贴地砸（落距 > 5 = 重砸音）/ 空中砸
            net.minecraft.sounds.SoundEvent smashSound = maid.onGround()
                    ? (maid.fallDistance > 5.0F
                            ? SoundEvents.MACE_SMASH_GROUND_HEAVY : SoundEvents.MACE_SMASH_GROUND)
                    : SoundEvents.MACE_SMASH_AIR;
            level.playSound(null, maid.getX(), maid.getY(), maid.getZ(), smashSound,
                    maid.getSoundSource(), 1.0f, 1.0f);
        }
        weapon.hurtAndBreak(1, maid, EquipmentSlot.MAINHAND);
        // 同原版 MaceItem.postHurtEnemy：猛击后清零坠落距离（免摔伤，
        // 也顺带避免落地水在她命中后多此一举）
        maid.resetFallDistance();
        return hit;
    }

    /** 1.21.1 原版重锤下落加成（三段）。低于 1.5 格不触发猛击加伤。 */
    public static float maceFallBonus(float fall) {
        // R1728：落差封顶 8 格（原版重锤「三段吃满」的那一档）。
        // 她会从飞行高度俯冲几十格、且不吃坠落伤害——不封顶的话每一锤都按 40+ 格算。
        fall = Math.min(fall, 8.0F);
        if (fall > 3.0F) {
            return 12.0F + 2.0F * (fall - 3.0F);
        }
        if (fall > 1.5F) {
            return 4.0F;
        }
        return 0.0F;
    }

    /** 【R1282】风暴弹起：给一次竖直初速并重新进入"跃起"，空中继续下砸。 */
    private static void bounceUp(ServerLevel level, UUID id, EntityMaid maid, long gameTime,
                                 long generation, int lv) {
        if (!leaseCurrent(id, generation)) {
            com.maidsmart.tool.PromaidLog.log("重锤看门狗", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 旧调用栈试图复活跃起 gen=" + generation + " → 已丢弃");
            return;
        }
        Vec3 v = maid.getDeltaMovement();
        // 【R1287】风暴只击飞**她自己**和旁边的生物，主目标不会被顶起来——
        // 所以不需要和对方比高度，也不需要读对方的竖直速度。
        double want = Math.min(1.8D, BOUNCE_UP + 0.2D * (lv - 1));
        // 【R1284】附魔/爆炸已经把她顶上去了就**不再叠一份**（以前是硬加 1.0，
        // 结果女仆和敌人一起飞天、"反复弹飞"根本接不上）。
        double up = Math.max(Math.max(0.0D, v.y), want);
        maid.setDeltaMovement(v.x * 0.3D, up, v.z * 0.3D);
        maid.hurtMarked = true;
        LEAPING.add(id);
        AIR_TICKS.put(id, 0);
        LEAP_FALL.put(id, 0.0F);
        touchLease(id, gameTime);
        NEXT_ALLOWED.put(id, gameTime + 1L);
        AngelVfx.send(level, ParticleTypes.GUST, maid.getX(), maid.getY() + 0.5, maid.getZ(),
                6, 0.4, 0.3, 0.4, 0.1);
        level.playSound(null, maid.getX(), maid.getY(), maid.getZ(),
                SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1.0f, 1.2f);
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
            if (smashable(maid, locked) && maid.distanceToSqr(locked) < HIT_DIST_SQR) {
                return locked; // 起跳时已经合法的目标，落地不再过一遍索敌时间窗
            }
            LivingEntity best = null;
            double bestSq = HIT_DIST_SQR;
            java.util.List<LivingEntity> near = maid.level().getEntitiesOfClass(LivingEntity.class,
                    maid.getBoundingBox().inflate(4.0D), e -> smashable(maid, e));
            for (LivingEntity e : near) {
                double d = maid.distanceToSqr(e);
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
            return target != null && target != maid && target.isAlive()
                    && !FriendlyFireGuard.isFriendly(maid, target) && maid.canAttack(target);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
            return false;
        }
    }

    /** 把她锁定的目标换成真正砸中的那个：弹起后的补位移与下一跳都朝它。 */
    private static void lockTarget(EntityMaid maid, LivingEntity victim) {
        try {
            maid.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, victim);
            com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, victim);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
    }

    /** 【R1279】空中每拍把水平速度重写成"朝目标、按剩余距离给量"（竖直分量不动）。 */
    private static void steerAir(EntityMaid maid, LivingEntity target) {
        Vec3 v = maid.getDeltaMovement();
        double tx = target.getX() - maid.getX();
        double tz = target.getZ() - maid.getZ();
        double hd = Math.sqrt(tx * tx + tz * tz);
        if (hd <= 0.30D) {
            return;
        }
        double want = Math.min(LEAP_STEER_MAX, hd * LEAP_STEER_GAIN);
        maid.setDeltaMovement(new Vec3(tx / hd * want, v.y, tz / hd * want));
        maid.hurtMarked = true;
    }

    /** R1462：落地只看真实碰撞支撑；细雪、花草等非实心格不再提前结束重锤。 */
    private static boolean isNearGround(ServerLevel level, EntityMaid maid) {
        BlockPos p = maid.blockPosition();
        for (int i = 0; i <= 1; i++) {
            BlockPos probe = p.below(i);
            if (!level.getBlockState(probe).getCollisionShape(level, probe).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 这把武器是不是重锤（单兵战术据此让开通用跳劈，把起跳交给本行为）。 */
    /** 【R1282】风暴附魔（1.21 原名 minecraft:wind_burst，1.20.1 回移植版叫 trials:wind_burst）：看注册名后缀。 */
    /** 风暴弹起的垂直初速（按等级小幅增加，封顶 1.8） */
    private static final double BOUNCE_UP = 1.0D;

    /** 这把重锤上风暴附魔的等级（0 = 没有）。 */
    public static int windBurstLevel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        int actual = 0;
        try {
            actual = AngelWeaponEnchants.level(stack, "wind_burst");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMaceSmashBehavior", ignored);
        }
        return Math.max(actual, AngelWeaponEnchants.effectiveWindBurstLevel(stack));
    }

    public static boolean isMace(ItemStack stack) {
        return stack != null && (stack.is(Items.MACE)
                || com.maidsmart.angel.AngelAddonSupport.isFallbackMace(stack)
                || com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(stack));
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
        if (!isMace(maid.getMainHandItem())) {
            return false;
        }
        // 【R1282】有风暴附魔时"弹起"由附魔给，不再要求背包里有风弹。
        return !com.maidsmart.config.MaidSmartConfig.COMBAT_MACE_WIND_CHARGE.get()
                || hasWindCharge(maid) || windBurstLevel(maid.getMainHandItem()) > 0;
    }

    /**
     * 重锤档是否需要"先命中再放炸弹"。空袭任务（本行为让位给俯冲猛击）、骑乘、
     * 鞘翅、睡觉这些状态下猛击不会起跳，不能把轰炸链路一起锁死。
     */
    public static boolean waitsForMaceHit(EntityMaid maid) {
        if (!maceLeapMode(maid)) {
            return false;
        }
        if (maid.isSleeping() || maid.isPassenger() || maid.isFallFlying()) {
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
        return SMASH_HIT.contains(maid.getUUID());
    }

    /** 身上是否有风弹（起跳前置条件：重锤 + 风弹缺一不可）——背包 + 副手都认 */
    public static boolean hasWindCharge(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        // R2052：专武重锤视为自带风弹（不消耗自身）。
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.getMainHandItem())) {
            return true;
        }
        if (maid.getOffhandItem().is(Items.WIND_CHARGE)) {
            return true;
        }
        net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (inv.getStackInSlot(i).is(Items.WIND_CHARGE)) {
                return true;
            }
        }
        // 主手留给重锤，风弹只认副手/背包；额外容器（精妙背包/旅行者背包）也算。
        return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                s -> !s.isEmpty() && s.is(Items.WIND_CHARGE));
    }

    /**
     * 取 1 枚风弹（找不到返回 false，不消耗）。
     * 早期内部四百三十七：背包 + 副手都认——旧版只扫背包，玩家把风弹放副手时
     * hasWindCharge=false（根本不触发）或消耗失败（白起跳），都是误判。
     */
    private static boolean consumeWindCharge(EntityMaid maid) {
        // R2052：专武重锤视为自有风弹，不消耗物品。
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelMace(maid.getMainHandItem())) {
            return true;
        }
        // 真取物：先从额外容器搬一件到背包，下面的背包/副手扫描才拿得到。
        com.maidsmart.tool.MaidExtraContainer.pull(maid,
                s -> !s.isEmpty() && s.is(Items.WIND_CHARGE), 1);
        net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            if (inv.getStackInSlot(i).is(Items.WIND_CHARGE)) {
                inv.extractItem(i, 1, false);
                return true;
            }
        }
        net.minecraft.world.item.ItemStack off = maid.getOffhandItem();
        if (off.is(Items.WIND_CHARGE)) {
            off.shrink(1);
            return true;
        }
        return false;
    }
}
