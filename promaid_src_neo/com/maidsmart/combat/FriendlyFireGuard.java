package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * 主人/友方免伤总闸——女仆绝不伤害主人与同主女仆（三层防护）。根因（反馈：带女仆到雪地，空闲模式
 * 打雪仗后冲主人跳劈，脱甲约 4 心）：女仆框架 空闲模式在雪地有打雪仗行为，会把【主人】写进女仆 brain 的
 * ATTACK_TARGET；promaid 的单兵战术行为读到 ATTACK_TARGET 就接管走位 + 跳劈，对主人打出真实暴击。
 *
 * 三层防护：① 事件总闸（最终保险）：女仆造成的主人/友方伤害，在攻击事件与结算事件两处直接取消；
 * ② 注入点过滤：战术 isActive/跳劈/横扫、中立威胁反击、自保反击（含弹幕/射箭）、LLM 攻击工具——
 * 目标为主人/友方时一律不执行；③ 定期清除仇恨：每 2 秒把主人/友方从女仆的 ATTACK_TARGET、实体
 * 目标、复仇目标里清掉（女仆框架 打雪仗等娱乐行为写入的目标不会残留成"敌对状态"）。
 */
@EventBusSubscriber(modid = "promaid")
public final class FriendlyFireGuard {
    /** 仇恨清除扫描节流（tick；40 = 2 秒） */
    private static int scanCounter = 0;
    /** 仇恨清除日志限频（10 秒/女仆） */
    private static final java.util.Map<java.util.UUID, Long> HATE_LOG = new java.util.HashMap<>();
    // 早期内部（2026-09-18）【Sable 兼容】：删掉"全世界 AABB"常量——改用
    // level.getAllEntities()（不传 AABB）。超大 AABB 会被 Sable 直接拒绝查询
    //（"Aborting entity get for abnormally large AABB"，返回空 + 刷堆栈日志）。

    private FriendlyFireGuard() {
    }

    /** ① 最终保险（攻击事件，受伤链最上游）：女仆 → 主人/友方 直接取消 */
    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        // 【早期内部一千〇六十】放炸弹的她本人：无论有没有主人、伤害源归不归到她头上，
        // 自己放的这一炸都不伤她。旧版只靠 isFriendly(maid, maid)，而无主女仆会被
        // MaidScope.owned 直接放行 —— 实测日志里第一枚水晶就把她炸死，剩下四枚随之作废。
        if (BombExplosion.isSelfImmuneBlastFor(event.getEntity())) {
            event.setCanceled(true);
            return;
        }
        EntityMaid maid = maidOfDamage(event.getSource());
        if (maid != null && isFriendly(maid, event.getEntity())) {
            event.setCanceled(true);
        }
    }

    /**
     * 这一记伤害**算谁头上**——主人/友军免伤的唯一入口。三级归因（越靠前越可靠）：① 造成者是女仆
     * （{@code getEntity}：近战/横扫/法术/本模组炸弹）；② 直接实体是女仆（弹射物）；③ 直接实体是她放的
     * TNT（{@link MaidTntBlastGuard#maidOfTnt}：引信 TNT 记的点火者 → 我们登记过的那一枚）。补 ③ 是因为
     * 模组的爆炸未必把点火者写进伤害源，那时造成者是空的、谁也认不出这一炸，按登记表把账算回她头上。
     * 让位：「轰炸伤到主人/友军」开着时（{@code hurtFriendly=true}）③ 整段让位——那是玩家要的原版口径。
     */
    public static EntityMaid maidOfDamage(net.minecraft.world.damagesource.DamageSource source) {
        try {
            if (source == null) {
                return null;
            }
            Entity cause = source.getEntity();         // 造成者
            if (cause instanceof EntityMaid m) {
                return m;
            }
            Entity direct = source.getDirectEntity();  // 直接实体（箭矢 / 那一枚 TNT）
            if (direct instanceof EntityMaid m) {
                return m;
            }
            // 【早期内部一千〇一十四】弹射物归属：枪械子弹/火箭常把"造成者"写成弹丸本身，
            // 只有 getOwner 记得是谁开的枪——按它把账算回女仆，PvP 关闭/队友免伤才拦得住。
            if (direct instanceof net.minecraft.world.entity.projectile.Projectile pr
                    && pr.getOwner() instanceof EntityMaid pm) {
                return pm;
            }
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_HURT_FRIENDLY.get()) {
                return null; // 玩家要原版口径 → 这一层让位
            }
            return MaidTntBlastGuard.maidOfTnt(direct != null ? direct : cause);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FriendlyFireGuard", ignored);
            return null;
        }
    }

    /** ③ 清除仇恨：定期把主人/友方从攻击目标、实体目标、复仇目标里清掉 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (++scanCounter < 40) {
            return;
        }
        scanCounter = 0;
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) {
                return;
            }
            for (ServerLevel lvl : server.getAllLevels()) {
                for (Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(lvl)) {
                    if (!(e instanceof EntityMaid maid) || !maid.isAlive()) {
                        continue;
                    }
                    LivingEntity at = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
                    boolean cleared = false;
                    if (at != null && isFriendly(maid, at)) {
                        maid.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                        cleared = true;
                    }
                    // 空目标时 isFriendly 恒 true（"空"在伤害闸那边算友方），所以这两处必须先看非空：
                    // 否则每个当前没目标的女仆每 2 秒都被记一次"清仇恨"，日志里全是假的 clear
                    //（早期内部九百八十六：排查滞留时被这条噪音反复干扰）。
                    LivingEntity gt = maid.getTarget();
                    if (gt != null && isFriendly(maid, gt)) {
                        com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
                        cleared = true;
                    }
                    LivingEntity hate = maid.getLastHurtByMob();
                    if (hate != null && isFriendly(maid, hate)) {
                        maid.setLastHurtByMob(null);
                    }
                    if (cleared) {
                        long now = System.currentTimeMillis();
                        Long last = HATE_LOG.get(maid.getUUID());
                        if (last == null || now - last > 10000L) {
                            HATE_LOG.put(maid.getUUID(), now);
                            com.mojang.logging.LogUtils.getLogger().info(
                                    "friendly-fire hate-clear: maid={}", com.maidsmart.tool.PromaidLog.nameOf(maid));
                        }
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FriendlyFireGuard", ignored);
        }
    }

    /** 女仆是否不该伤害该目标：自身 / 主人 / 同主人女仆 / 友军（同队等） */
    public static boolean isFriendly(EntityMaid maid, Entity target) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            // 枪弹天使是切磋 Boss：挑战者就是「敌人」，PvP 关与主人免伤都不适用
            return target == maid;
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_FRIENDLY_FIRE_GUARD.get()) {
            return false; // 早期内部八百五十九：关 = 回原版（主人/友军照常可能被她打到）
        }
        if (!com.maidsmart.tool.MaidScope.owned(maid)) {
            return false; // 早期内部六百：无主女仆的伤害关系一律按原版走，本模组不介入
        }
        if (target == null || target == maid) {
            return true;
        }
        LivingEntity owner = maid.getOwner();
        if (owner != null && (target == owner || owner.getUUID().equals(target.getUUID()))) {
            return true;
        }
        // 【早期内部一千〇一十四】别的玩家：跟随「玩家间伤害」(PvP gamerule) 同步开关。
        // ① PvP 关着 → 女仆也不能打任何玩家：枪械流弹 / 爆炸命中队友时在这里整条取消；
        // ② PvP 开着 → 与主人同队的队友仍免伤（原版队友免伤口径）。
        // 主人本人不受 PvP 开关影响（上面已判）。
        if (target instanceof net.minecraft.world.entity.player.Player other) {
            if (!pvpAllowed(maid)) {
                return true;
            }
            if (owner instanceof net.minecraft.world.entity.player.Player op && op.isAlliedTo(other)) {
                return true;
            }
        }
        if (target instanceof EntityMaid other) {
            LivingEntity otherOwner = other.getOwner();
            if (owner != null && otherOwner != null
                    && owner.getUUID().equals(otherOwner.getUUID())) {
                return true;
            }
        }
        try {
            return maid.isAlliedTo(target);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FriendlyFireGuard", ignored);
            return false;
        }
    }

    /**
     * 早期内部八百五十八：她此刻是否"正在交战"——有活着的、非友方的攻击目标。
     *
     * <p>自保退出归位传送（{@code teleportHomeOnExit}）据此**交战中不把她拽回主人身边**——
     * 反馈"跳到一半还没出刀就被传回身边"。目标消失/脱战后下一次退出照常归位。
     * 两处都查：{@code getTarget()}（近战/战术写）与 {@code ATTACK_TARGET} 记忆（女仆框架 也写）；
     * 友方目标用 {@link #isFriendly} 过滤（主人/同主女仆/友军不算"交战"）。
     */
    public static boolean isEngaged(EntityMaid maid) {
        try {
            if (isHostileTarget(maid, maid.getTarget())) {
                return true;
            }
            LivingEntity mem = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            return isHostileTarget(maid, mem);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FriendlyFireGuard", ignored);
            return false;
        }
    }

    private static boolean isHostileTarget(EntityMaid maid, LivingEntity t) {
        return t != null && t != maid && t.isAlive() && !isFriendly(maid, t);
    }

    /** 世界是否允许玩家间伤害（1.21.1 的 PvP 是服务端属性）。取不到按"允许"。 */
    static boolean pvpAllowed(EntityMaid maid) {
        try {
            net.minecraft.server.MinecraftServer s = maid.level().getServer();
            return s == null || s.isPvpAllowed();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FriendlyFireGuard", ignored);
            return true;
        }
    }
}
