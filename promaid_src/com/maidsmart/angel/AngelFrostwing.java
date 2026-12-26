package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.AngelWeaponHitEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AngelFrostwing {
    /** R1925：专武名称——阿瓦契尔（Avachiel）。 */
    public static final String WEAPON_NAME = "阿瓦契尔";
    public static final String WEAPON_NAME_EN = "Avachiel";
    public static final int MAGAZINE_SIZE = 5;
    public static final int BOLT_TICKS = 18;
    public static final int CYCLE_TICKS = 18;
    public static final int RELOAD_TICKS = 57;
    /** R1919：对齐 R1917 aim_fire 2.8s 开火循环。 */
    public static final int FIRE_ANIM_TICKS = 56;
    public static final double RANGE = 1024.0;
    public static final int PIERCE = 4;
    /** R2036/R2037：枪击基础伤害：玩家按当前生命、其余按最大生命 × 19.2%，再经护甲/抗性/保护附魔二次折算。 */
    public static final float MAX_HEALTH_RATIO = 0.192F;
    /** R2079：权威血量目标分期破限队列期限与单步投送比例。 */
    static final long BURST_TTL_TICKS = 600L;
    static final long BURST_IDLE_TICKS = 200L;
    static final float BURST_PROBE_RATIO = 0.03F;
    static final float BURST_MIN_PROBE = 0.5F;

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    private AngelFrostwing() {
    }

    private static final class State {
        int ammo = MAGAZINE_SIZE;
        int bolt;
        int reload;
        int fireAnim;
        int shotCd;
        long lastTick = Long.MIN_VALUE;
        final java.util.List<BurstHit> bursts = new java.util.ArrayList<>();
    }

    /** R2079：权威血量目标的分期破限队列；小步投送并跨过受击间隔/限伤。 */
    private static final class BurstHit {
        final LivingEntity target;
        final java.util.UUID targetId;
        float remaining;
        final float probe;
        long expireTick;
        long lastProgressTick;

        BurstHit(LivingEntity target, float remaining, float probe,
                 long gameTime, long expireTick) {
            this.target = target;
            this.targetId = target.m_20148_();
            this.remaining = remaining;
            this.probe = probe;
            this.expireTick = expireTick;
            this.lastProgressTick = gameTime;
        }
    }

    private static final class ShotPoint {
        final LivingEntity entity;
        final double along;

        ShotPoint(LivingEntity entity, double along) {
            this.entity = entity;
            this.along = along;
        }
    }

    public static boolean isActive(EntityMaid maid) {
        return maid instanceof EntityBulletAngel angel && angel.isFrostwingActive();
    }

    public static boolean isFiring(EntityMaid maid) {
        if (!(maid instanceof EntityBulletAngel angel)) {
            return false;
        }
        if (angel.m_9236_().f_46443_) {
            return AngelStateNetworking.frostwingFiringOf(angel.m_19879_());
        }
        State state = STATES.get(angel.m_20148_());
        return state != null && state.fireAnim > 0;
    }

    public static boolean serverFiring(EntityBulletAngel angel) {
        if (angel == null) {
            return false;
        }
        State state = STATES.get(angel.m_20148_());
        return state != null && state.fireAnim > 0;
    }

    /** R1927：换弹窗口（弹匣打空后的 57 拍）——客户端只在此时显示红外线。 */
    public static boolean serverReloading(EntityBulletAngel angel) {
        if (angel == null) {
            return false;
        }
        State state = STATES.get(angel.m_20148_());
        return state != null && state.reload > 0;
    }

    /** R2044：换弹剩余拍数（0 = 不在换弹）；客户端按 57 拍总长对齐换弹动作。 */
    public static int serverReloadTicks(EntityBulletAngel angel) {
        if (angel == null) {
            return 0;
        }
        State state = STATES.get(angel.m_20148_());
        return state == null ? 0 : Math.max(0, state.reload);
    }

    public static void setActive(EntityBulletAngel angel, boolean active) {
        if (angel == null) {
            return;
        }
        boolean was = angel.isFrostwingActive();
        angel.setFrostwingActive(active);
        if (active) {
            STATES.computeIfAbsent(angel.m_20148_(), k -> new State());
        } else {
            STATES.remove(angel.m_20148_());
        }
        if (was != active && !angel.m_9236_().f_46443_) {
            AngelStateNetworking.send(angel);
        }
    }

    public static void clear(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        STATES.remove(angel.m_20148_());
    }

    private static State state(EntityBulletAngel angel) {
        return STATES.computeIfAbsent(angel.m_20148_(), k -> new State());
    }

    public static void tick(EntityBulletAngel angel, long gameTime) {
        if (angel == null || angel.m_9236_().f_46443_) {
            return;
        }
        State state = state(angel);
        if (state.lastTick == gameTime) {
            return;
        }
        state.lastTick = gameTime;
        if (state.fireAnim > 0) {
            state.fireAnim--;
            if (state.fireAnim > 0) {
                playBoltSfx(angel, FIRE_ANIM_TICKS - state.fireAnim);
            } else {
                AngelStateNetworking.send(angel);
            }
        }
        if (state.bolt > 0) {
            state.bolt--;
        }
        if (state.shotCd > 0) {
            state.shotCd--;
        }
        if (state.reload > 0) {
            state.reload--;
            if (state.reload == 0) {
                state.ammo = MAGAZINE_SIZE;
                AngelStateNetworking.send(angel);
            }
        }
        processBursts(angel, state, gameTime);
    }

    /** R1922：按拉栓动画阶段播放音效（0.95s 离开握把 → 1.10s 摸枪机 → 1.20s 抬栓 → 1.40s 后拉 → 1.65s 前推 → 1.75s 压栓 → 2.05s 回握把）。 */
    private static void playBoltSfx(EntityBulletAngel angel, int elapsed) {
        if (elapsed == 10) {
            boltSfx(angel, AngelSounds.frostwingBoltLeave(), 0.55F, 1.08F);
        } else if (elapsed == 13) {
            boltSfx(angel, AngelSounds.frostwingBoltTouch(), 0.55F, 1.0F);
        } else if (elapsed == 15) {
            boltSfx(angel, AngelSounds.frostwingBoltLift(), 0.70F, 1.0F);
        } else if (elapsed == 19) {
            boltSfx(angel, AngelSounds.frostwingBoltBack(), 0.75F, 0.96F);
        } else if (elapsed == 24) {
            boltSfx(angel, AngelSounds.frostwingBoltPush(), 0.75F, 1.02F);
        } else if (elapsed == 26) {
            boltSfx(angel, AngelSounds.frostwingBoltLock(), 0.85F, 0.96F);
        } else if (elapsed == 32) {
            boltSfx(angel, AngelSounds.frostwingBoltReturn(), 0.50F, 1.05F);
        }
    }

    private static void boltSfx(EntityBulletAngel angel, SoundEvent sound, float volume, float pitch) {
        if (angel == null || sound == null) {
            return;
        }
        try {
            if (angel.m_9236_() instanceof ServerLevel level) {
                BlockPos pos = new BlockPos((int) Math.floor(angel.m_20185_()),
                        (int) Math.floor(angel.m_20186_() + 1.0D),
                        (int) Math.floor(angel.m_20189_()));
                level.m_5594_(null, pos, sound, SoundSource.PLAYERS, volume, pitch);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.boltSfx", t);
        }
    }

    public static boolean tryFire(EntityMaid maid, LivingEntity target, long gameTime) {
        if (!(maid instanceof EntityBulletAngel angel) || !angel.isFrostwingActive()) {
            return false;
        }
        if (angel.m_9236_().f_46443_) {
            return false;
        }
        tick(angel, gameTime);
        State state = state(angel);
        if (state.reload > 0 || state.bolt > 0 || state.shotCd > 0) {
            return false;
        }
        if (state.ammo <= 0) {
            state.reload = RELOAD_TICKS;
            AngelStateNetworking.send(angel);
            return false;
        }
        if (target == null || target == angel || !target.m_6084_() || target.m_5833_()) {
            return false;
        }
        if (target instanceof Player player && (player.m_7500_() || player.m_5833_())) {
            return false;
        }
        double originX = angel.m_20185_();
        double originY = angel.m_20186_() + angel.m_20206_() * 0.82D;
        double originZ = angel.m_20189_();
        double centerX = target.m_20185_();
        double centerY = target.m_20186_() + target.m_20206_() * 0.5D;
        double centerZ = target.m_20189_();
        double dx = centerX - originX;
        double dy = centerY - originY;
        double dz = centerZ - originZ;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1.0E-4D) {
            return false;
        }
        double dirX = dx / length;
        double dirY = dy / length;
        double dirZ = dz / length;
        DamageSource source = AngelRules.avachielSource(angel);
        ServerLevel level = (ServerLevel) angel.m_9236_();
        state.ammo--;
        state.bolt = BOLT_TICKS;
        state.shotCd = CYCLE_TICKS;
        state.fireAnim = FIRE_ANIM_TICKS;
        if (state.ammo <= 0) {
            state.reload = RELOAD_TICKS;
        }
        boolean hit = applyDamage(angel, target, source, gameTime);
        int pierced = 0;
        java.util.List<double[]> fxImpacts = new java.util.ArrayList<>();
        // R1923：白莲/命中反馈只对真正受伤的敌人生成，不把未命中的目标点当作命中。
        if (hit) {
            fxImpacts.add(new double[] {centerX, centerY, centerZ});
        }
        List<LivingEntity> others = collectPierceTargets(level, angel, target,
                originX, originY, originZ, dirX, dirY, dirZ);
        for (LivingEntity other : others) {
            if (pierced >= PIERCE) {
                break;
            }
            if (applyDamage(angel, other, source, gameTime)) {
                pierceFx(level, other);
                fxImpacts.add(new double[] {other.m_20185_(),
                        other.m_20186_() + other.m_20206_() * 0.5D, other.m_20189_()});
                pierced++;
            }
        }
        shotFx(level, angel, originX, originY, originZ, dirX, dirY, dirZ,
                Math.min(length, RANGE), hit ? target : null);
        angel.bumpRangedShotSeq();
        AngelStateNetworking.sendShot(angel, fxImpacts, dirX, dirY, dirZ);
        AngelStateNetworking.send(angel);
        com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "开火 target="
                + target.m_20149_()
                + " ammo=" + state.ammo + "/" + MAGAZINE_SIZE
                + " hit=" + hit + " pierce=" + pierced);
        return true;
    }

    private static List<LivingEntity> collectPierceTargets(ServerLevel level, EntityBulletAngel angel,
                                                          LivingEntity primary,
                                                          double originX, double originY,
                                                          double originZ,
                                                          double dirX, double dirY, double dirZ) {
        List<ShotPoint> found = new ArrayList<>();
        try {
            double endX = originX + dirX * RANGE;
            double endY = originY + dirY * RANGE;
            double endZ = originZ + dirZ * RANGE;
            AABB box = new AABB(
                    Math.min(originX, endX) - 2.0D, Math.min(originY, endY) - 2.0D,
                    Math.min(originZ, endZ) - 2.0D,
                    Math.max(originX, endX) + 2.0D, Math.max(originY, endY) + 2.0D,
                    Math.max(originZ, endZ) + 2.0D);
            for (LivingEntity e : level.m_45976_(LivingEntity.class, box)) {
                if (e == angel || e == primary || !e.m_6084_() || e.m_5833_()
                        || e instanceof EntityBulletAngel) {
                    continue;
                }
                if (e instanceof Player p && (p.m_7500_() || p.m_5833_())) {
                    continue;
                }
                if (!angel.m_6779_(e)) {
                    continue;
                }
                double rx = e.m_20185_() - originX;
                double ry = e.m_20186_() + e.m_20206_() * 0.5D - originY;
                double rz = e.m_20189_() - originZ;
                double along = rx * dirX + ry * dirY + rz * dirZ;
                if (along <= 2.0D || along > RANGE) {
                    continue;
                }
                double px = rx - dirX * along;
                double py = ry - dirY * along;
                double pz = rz - dirZ * along;
                double perp = Math.sqrt(px * px + py * py + pz * pz);
                if (perp <= 1.0D) {
                    found.add(new ShotPoint(e, along));
                }
            }
            found.sort(Comparator.comparingDouble(point -> point.along));
            List<LivingEntity> out = new ArrayList<>(found.size());
            for (ShotPoint point : found) {
                out.add(point.entity);
            }
            return out;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.collectPierceTargets", t);
            List<LivingEntity> out = new ArrayList<>(found.size());
            for (ShotPoint point : found) {
                out.add(point.entity);
            }
            return out;
        }
    }

    private static boolean applyDamage(EntityBulletAngel angel, LivingEntity target, DamageSource source, long gameTime) {
        if (target == null || target == angel || !target.m_6084_() || target.m_5833_()
                || target instanceof EntityBulletAngel || AngelRules.SILENT) {
            return false;
        }
        if (target instanceof Player player && (player.m_7500_() || player.m_5833_())) {
            return false;
        }
        // R1969：隐藏机制——高速玩家躲掉霜翼枪子弹。
        if (target instanceof Player player && AngelRules.bulletDodged(player)) {
            AngelRules.bulletDodgeFx(player);
            com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "高速闪避 target=" + player.m_20149_());
            return false;
        }
        float before = target.m_21223_();
        // R2105：取消反作弊/锁定目标的特殊跳过，所有非玩家目标走同一套写血与账本流程。
        if (before <= 0.0F) {
            // R2099：读数 ≤0 但仍存活的非玩家目标（血量被接管的 Boss）不再静默返回，改取替代基线。
            before = fallbackBase(target);
            if (!(before > 0.0F)) {
                if (!(target instanceof Player)) {
                    com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "枪伤放弃 target="
                            + target.m_20149_() + " reason=no-health-base max=" + target.m_21233_());
                }
                return false;
            }
        }
        boolean duelProtected = AngelRules.duelProtectionFor(angel)
                && EntityBulletAngel.isPlayerSide(target);
        if (duelProtected && target instanceof Player player
                && AngelRules.directDuelZoneBlocks(angel, player)) {
            return false;
        }
        float floor = duelProtected ? AngelRules.SURVIVAL_FLOOR : 0.0F;
        float rawDamage = (target instanceof Player ? before : target.m_21233_()) * MAX_HEALTH_RATIO;
        float damage = effectiveDamage(target, source, rawDamage);
        if (damage <= 0.0F) {
            return false;
        }
        // R2093：枪伤对星之魔女等权威目标优先走深层写血，不再被白名单提前拦下。
        // R1931：霜翼直伤走 setHealth，绕过原版受击事件——这里补盾牌/白心后门，
        // 按真实切磋场次（isPlayerDuel）判定，不依赖 angelDuelProtection 开关。
        if (target instanceof Player player && angel.isPlayerDuel()
                && AngelRules.blockFrostwingWithShield(player, angel, damage)) {
            com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "枪击盾牌格挡 target="
                    + target.m_20149_() + " hp=" + player.m_21223_());
            return true;
        }
        // R1941：枪击扣除优先级 白心 > 黄心（伤害吸收） > 红心。
        if (target instanceof Player player && angel.isPlayerDuel()
                && DuelWhiteHearts.absorbOneHeart(player)) {
            // R1925：白心次数盾——枪击仍命中、仍走天使伤害口径与防护判定，但只扣 1 颗白心。
            com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "枪击白心次数盾 target="
                    + target.m_20149_() + " white=" + DuelWhiteHearts.amount(player));
            return true;
        }
        // R2093：先记录权威目标标记；深层写血失败时才退回 R2079 分期破限。
        boolean authoritative = !(target instanceof Player) && authoritativeHealthTarget(target);
        float absorption = target.m_6103_();
        if (absorption > 0.0F) {
            float absorbed = Math.min(absorption, damage);
            target.m_7911_(Math.max(0.0F, absorption - absorbed));
            damage -= absorbed;
            if (damage <= 0.0F) {
                com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "枪击伤害吸收 target="
                        + target.m_20149_() + " absorbed=" + absorbed
                        + " absorptionLeft=" + target.m_6103_());
                return true;
            }
        }
        float after = Math.max(floor, before - damage);
        if (after >= before - 0.001F) {
            return false;
        }
        boolean guarded = !(target instanceof Player) && guardedHealthTarget(target);
        AngelForceHealth.Trace trace = AngelForceHealth.beginTrace();
        boolean wrote;
        try {
            wrote = writeHealth(target, before, after, source);
        } finally {
            AngelForceHealth.endTrace();
        }
        float actual = target.m_21223_();
        if (!wrote && actual >= before - 0.001F) {
            if (authoritative) {
                // R2103：先走通用受击管线（含百分比账本第二次尝试），仍有缺口才退回分期队列。
                final float pipelineAmount = damage;
                StringBuilder pipeTrace = new StringBuilder();
                float delivered = topUpPipeline(target, AngelRules.avachielProjectileSource(angel, target),
                        pipelineAmount, pipeTrace);
                if (delivered > 0.001F) {
                    AngelForceHealth.Reading now = AngelForceHealth.read(target);
                    float remain = Math.max(0.0F, pipelineAmount - delivered);
                    boolean ledgerPending = AngelPercentLedger.hasPending(target);
                    BurstHit rest = remain > 0.01F && !ledgerPending
                            ? queueBurst(angel, target, remain, gameTime) : null;
                    com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "直伤 target="
                            + target.m_20149_() + " before=" + before
                            + " planned=" + pipelineAmount + " damage=" + delivered
                            + " after=" + now.reported + " v1=" + now.reported
                            + " raw=" + now.raw + " bar=" + now.bar
                            + " queued=" + (rest == null ? 0.0F : rest.remaining)
                            + (ledgerPending ? " ledger=pending" : "")
                            + " path=pipeline");
                    return true;
                }
                // R2105：账本已登记剩余缺口时不再挂旧分期队列，由跨拍脉冲补足。
                if (AngelPercentLedger.hasPending(target)) {
                    AngelForceHealth.Reading now = AngelForceHealth.read(target);
                    com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "直伤 target="
                            + target.m_20149_() + " before=" + before
                            + " planned=" + damage + " damage=0.0"
                            + " after=" + now.reported + " v1=" + now.reported
                            + " raw=" + now.raw + " bar=" + now.bar
                            + " queued=0 ledger=pending path=authoritative_ledger");
                    return true;
                }
                // R2093：深层写血未落地时退回 R2079 分期破限队列。
                float planned = damage;
                BurstHit hit = queueBurst(angel, target, planned, gameTime);
                if (hit == null) {
                    return false;
                }
                float immediate = deliverBurst(angel, target, hit, gameTime, false);
                actual = target.m_21223_();
                com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "直伤 target="
                        + target.m_20149_()
                        + " before=" + before + " after=" + actual
                        + " planned=" + planned + " damage=" + immediate
                        + " queued=" + hit.remaining + " probe=" + hit.probe
                        + " path=authoritative_paced");
                if (guarded) {
                    logDeepWrite("深写分期", target, before, planned, immediate,
                            "path=authoritative_paced", trace);
                }
                return true;
            }
            // R2095：深层写血无法改变真实血条时，走通用受击管线补足实际伤害。
            // R2099：按三通道读数的真实下降计量，测不到就是 0，不再用探针最大值伪造。
            final float pipelineAmount = damage;
            StringBuilder pipeTrace = new StringBuilder();
            float delivered = topUpPipeline(target, AngelRules.avachielProjectileSource(angel, target),
                    pipelineAmount, pipeTrace);
            boolean ledgerPending = AngelPercentLedger.hasPending(target);
            if (delivered > 0.001F) {
                AngelForceHealth.Reading now = AngelForceHealth.read(target);
                com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "直伤 target="
                        + target.m_20149_() + " before=" + before
                        + " planned=" + pipelineAmount + " damage=" + delivered
                        + " after=" + now.reported + " v1=" + now.reported
                        + " raw=" + now.raw + " bar=" + now.bar
                        + (ledgerPending ? " ledger=pending" : "")
                        + " path=pipeline");
                return true;
            }
            logDeepWrite("深写未落地", target, before, pipelineAmount, 0.0F,
                    "path=pipeline" + pipeTrace + (ledgerPending ? " ledger=pending" : ""), trace);
            return ledgerPending;
        }
        // R2099：部分落地不放过——报告值只掉了一部分时，缺口走受击管线补足，仍不足则挂入分期队列。
        float landed = before - actual;
        float gap = damage - landed;
        StringBuilder extra = new StringBuilder();
        if (gap > 0.01F && !(target instanceof Player)) {
            float delivered = topUpPipeline(target, AngelRules.avachielProjectileSource(angel, target),
                    gap, extra);
            if (delivered > 0.001F) {
                landed += delivered;
                gap -= delivered;
                actual = target.m_21223_();
            }
            if (gap > 0.01F) {
                if (AngelPercentLedger.hasPending(target)) {
                    extra.append(" ledger=pending");
                } else {
                    BurstHit hit = queueBurst(angel, target, gap, gameTime);
                    if (hit != null) {
                        extra.append(" queued=").append(hit.remaining);
                    }
                }
            }
            extra.insert(0, " path=topup");
        }
        if (actual <= 0.0F) {
            try {
                // R2095：直写血归零后 isAlive() 已是 false，仍必须先补受击再走 die；
                // R2093：先清无敌帧再补一次极小受击，让自定义倒下流程接管。
                AngelForceHealth.clearDamageFrames(target);
                if (!target.m_213877_()) {
                    target.m_6469_(source, 0.01F);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelFrostwing.defeatTrigger", t);
            }
            if (!target.m_213877_() && target.m_21224_()) {
                try {
                    target.m_6667_(source);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelFrostwing.die", t);
                }
            }
            if (!target.m_213877_() && target.m_6084_() && target.m_21223_() > 0.0F
                    && !(target instanceof Player)) {
                // R2095：死亡被外部守卫取消并复活——首次放行，窗口内二次击破强制收尾。
                AngelPunishment.finishGuardedDeath(angel, target, source, "枪伤破防");
            }
        }
        if (duelProtected && target instanceof Player player
                && target.m_21223_() <= AngelRules.SURVIVAL_FLOOR + 0.05F) {
            AngelRules.directDuelFloor(angel, player, before);
        }
        // R2099：防改血目标或出现缺口时多输出一行诊断，说明三通道读数与各层结果。
        if (guarded || extra.length() > 0) {
            logDeepWrite("深写", target, before, damage, landed, extra.toString(), trace);
        }
        com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "直伤 target="
                + target.m_20149_()
                + " before=" + before + " after=" + actual
                + " damage=" + (before - actual)
                + extra);
        return true;
    }


    /** R2079：把权威血量目标整枪伤害挂入分期破限队列；同一目标合并并刷新期限。 */
    private static BurstHit queueBurst(EntityBulletAngel angel, LivingEntity target,
                                       float amount, long gameTime) {
        if (amount <= 0.01F || target == null || !target.m_6084_()) {
            return null;
        }
        State state = state(angel);
        long expire = gameTime + BURST_TTL_TICKS;
        for (BurstHit hit : state.bursts) {
            if (hit.targetId.equals(target.m_20148_())) {
                hit.remaining += amount;
                hit.expireTick = Math.max(hit.expireTick, expire);
                hit.lastProgressTick = Math.max(hit.lastProgressTick, gameTime);
                return hit;
            }
        }
        float maxHealth = Math.max(1.0F, target.m_21233_());
        float probe = Math.max(BURST_MIN_PROBE, maxHealth * BURST_PROBE_RATIO);
        BurstHit hit = new BurstHit(target, amount, probe, gameTime, expire);
        state.bursts.add(hit);
        return hit;
    }

    /** R2079：逐拍重试分期破限；小步投送避开限伤/自适应减伤，直到补完或超时。 */
    private static void processBursts(EntityBulletAngel angel, State state, long gameTime) {
        if (state.bursts.isEmpty()) {
            return;
        }
        java.util.Iterator<BurstHit> it = state.bursts.iterator();
        while (it.hasNext()) {
            BurstHit hit = it.next();
            LivingEntity target = hit.target;
            if (target == null || !target.m_6084_() || target.m_5833_()
                    || target.m_9236_() != angel.m_9236_()) {
                it.remove();
                continue;
            }
            if (hit.remaining <= 0.01F) {
                it.remove();
                continue;
            }
            if (gameTime > hit.expireTick
                    || gameTime - hit.lastProgressTick > BURST_IDLE_TICKS) {
                com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "破限超时 target="
                        + target.m_20149_() + " remaining=" + hit.remaining
                        + " probe=" + hit.probe);
                it.remove();
                continue;
            }
            if (target.m_21223_() <= 0.0F) {
                it.remove();
                continue;
            }
            deliverBurst(angel, target, hit, gameTime, true);
        }
    }

    /** R2079：投送一小步破限伤害并返回实际掉血；受击间隔/无敌帧挡住时返回 0。 */
    private static float deliverBurst(EntityBulletAngel angel, LivingEntity target,
                                      BurstHit hit, long gameTime, boolean log) {
        if (hit == null || hit.remaining <= 0.01F || target == null
                || !target.m_6084_() || target.m_5833_()
                || target.m_9236_() != angel.m_9236_()) {
            return 0.0F;
        }
        float attempt = Math.min(hit.remaining, hit.probe);
        if (attempt <= 0.01F) {
            return 0.0F;
        }
        final DamageSource source = AngelRules.avachielSource(angel);
        final float[] beforeHolder = {0.0F};
        final float[] lostHolder = {0.0F};
        AngelWeaponHitEffects.withSuppressed(() -> {
            beforeHolder[0] = target.m_21223_();
            try {
                target.m_6469_(source, attempt);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelFrostwing.burstHurt", t);
            }
            lostHolder[0] = Math.max(0.0F, beforeHolder[0] - target.m_21223_());
        });
        float lost = lostHolder[0];
        if (lost > 0.001F) {
            hit.remaining = Math.max(0.0F, hit.remaining - lost);
            hit.lastProgressTick = gameTime;
            if (log) {
                com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "破限补发 target="
                        + target.m_20149_()
                        + " before=" + beforeHolder[0]
                        + " after=" + target.m_21223_()
                        + " lost=" + lost
                        + " remaining=" + hit.remaining
                        + " attempt=" + attempt
                        + " probe=" + hit.probe);
            }
        }
        return lost;
    }

    /** R2071：识别会接管 setHealth/限伤的权威血量 Boss（星之魔女及同类承伤守卫）。 */
    static boolean authoritativeHealthTarget(LivingEntity target) {
        if (target == null) {
            return false;
        }
        if (AngelTargeting.isStarWitch(target)) {
            return true;
        }
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (hasGuardedHealthInterface(type)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasGuardedHealthInterface(Class<?> type) {
        for (Class<?> iface : type.getInterfaces()) {
            String name = iface.getSimpleName();
            if ("IAuthoritativeHealth".equals(name)
                    || "IBossDamageClamp".equals(name)
                    || "ITrueDamageRedirect".equals(name)) {
                return true;
            }
            if (hasGuardedHealthInterface(iface)) {
                return true;
            }
        }
        return false;
    }

    /** R2097：识别接管 getHealth/setHealth 或权威写血的防改血目标；枪伤按完整 19.2% 最大生命写入。 */
    static boolean guardedHealthTarget(LivingEntity target) {
        if (target == null || target instanceof Player || target instanceof EntityBulletAngel) {
            return false;
        }
        if (authoritativeHealthTarget(target)) {
            return true;
        }
        for (Class<?> type = target.getClass(); type != null && type != Object.class
                && type != LivingEntity.class; type = type.getSuperclass()) {
            if (declaresHealthOverride(type)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declaresHealthOverride(Class<?> type) {
        try {
            for (Method method : type.getDeclaredMethods()) {
                if (isHealthAccessorMethod(method)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.healthOverrideScan", t);
        }
        try {
            for (Method method : type.getMethods()) {
                if (method.getDeclaringClass() != LivingEntity.class
                        && isHealthAccessorMethod(method)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.healthOverrideScan", t);
        }
        return false;
    }

    private static boolean isHealthAccessorMethod(Method method) {
        if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
            return false;
        }
        int params = method.getParameterCount();
        String name = method.getName();
        if (params == 0 && ("getHealth".equals(name) || "m_21223_".equals(name)
                || "func_110143_aJ".equals(name))) {
            return true;
        }
        return params == 1 && ("setHealth".equals(name) || "m_21153_".equals(name));
    }

    /** R2091/R2092：阿瓦契尔/霜翼枪对女仆目标跳过护甲/韧性、抗性、保护附魔折算，保证固定 19.2% 最大生命直伤；玩家/普通生物走护甲/抗性/保护二次折算。 */
    static float effectiveDamage(LivingEntity target, DamageSource source, float raw) {
        if (target instanceof EntityMaid && !(target instanceof EntityBulletAngel)) {
            return Math.max(0.0F, raw);
        }
        // R2097：接管血量访问器或权威写血的防改血目标跳过减伤折算，保证 19.2% 最大生命真实落地。
        if (guardedHealthTarget(target)) {
            return Math.max(0.0F, raw);
        }
        return mitigatedDamage(target, source, raw);
    }

    /** R2036：护甲/韧性、抗性效果、保护附魔依次二次折算。 */
    static float mitigatedDamage(LivingEntity target, DamageSource source, float raw) {
        if (raw <= 0.0F) {
            return 0.0F;
        }
        try {
            float armor = target.m_21230_();
            float toughness = 0.0F;
            var toughnessAttr = target.m_21051_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22285_);
            if (toughnessAttr != null) {
                toughness = (float) toughnessAttr.m_22115_();
            }
            float result = net.minecraft.world.damagesource.CombatRules.m_19272_(
                    raw, armor, toughness);
            if (result <= 0.0F) {
                return 0.0F;
            }
            net.minecraft.world.effect.MobEffectInstance resistance = target.m_21124_(
                    net.minecraft.world.effect.MobEffects.f_19606_);
            if (resistance != null) {
                int percent = (resistance.m_19564_() + 1) * 5;
                result = Math.max(result * (25 - percent) / 25.0F, 0.0F);
            }
            if (result > 0.0F && source != null) {
                int protection = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44856_(
                        target.m_6168_(), source);
                if (protection > 0) {
                    result = net.minecraft.world.damagesource.CombatRules.m_19269_(
                            result, (float) protection);
                }
            }
            return Math.max(0.0F, result);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.mitigatedDamage", t);
            return raw;
        }
    }

    static boolean writeHealth(LivingEntity target, float before, float after,
                               DamageSource source) {
        try {
            if (target instanceof EntityMaid maid) {
                AngelRules.forceMaidDamage(maid, source, before, before - after, 0.0F,
                        true, WEAPON_NAME);
                if (AngelForceHealth.reached(target, after)) {
                    return true;
                }
            }
            if (AngelForceHealth.forceWrite(target, before, after)) {
                return true;
            }
            // R2099：返回值强锁只给女仆目标（与 R2091 注释一致）。非女仆目标不再用报告值伪造落地，
            // 缺口交给 applyDamage 的补足与诊断行。
            if (target instanceof EntityMaid && !(target instanceof EntityBulletAngel)
                    && after < before - 0.001F) {
                AngelForceHealth.forceReportedHealth(target, after);
                if (AngelForceHealth.reached(target, after)) {
                    com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, "血量强锁 target="
                            + target.m_20149_() + " before=" + before + " after=" + after);
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.writeHealth", t);
            return false;
        }
    }

    /**
     * R2099：写血后仍有缺口时的补足。走通用受击管线，按三通道读数的真实下降计量并返回补足量；
     * 目标处于自身反作弊状态、拒绝受击或无法测量时返回 0，并把原因追加到 trace。
     */
    static float topUpPipeline(LivingEntity target, DamageSource pipelineSource, float gap,
                               StringBuilder trace) {
        if (target == null || pipelineSource == null || !(gap > 0.01F)) {
            return 0.0F;
        }
        final AngelForceHealth.PipelineOutcome[] holder = {null};
        try {
            AngelWeaponHitEffects.withSuppressed(() -> holder[0] =
                    AngelForceHealth.pipeline(target, pipelineSource, gap));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.topUpPipeline", t);
        }
        AngelForceHealth.PipelineOutcome outcome = holder[0];
        if (outcome == null) {
            if (trace != null) {
                trace.append(" pipe=error");
            }
            return 0.0F;
        }
        if (trace != null) {
            if (outcome.locked) {
                trace.append(" pipe=locked");
            } else if (outcome.refused) {
                trace.append(" pipe=refused");
            } else if (outcome.unmeasured) {
                trace.append(" pipe=unmeasured");
            } else if (outcome.delivered < gap - 0.01F) {
                trace.append(" pipe=partial");
            }
        }
        return outcome.delivered;
    }

    /**
     * R2099：读数 ≤0 但仍存活的非玩家目标取替代基线（血条 → 满血/原始同步项）。
     * 取不到正数返回 NaN；调用方据此决定是否放弃本枪。
     */
    static float fallbackBase(LivingEntity target) {
        if (target == null || target instanceof Player) {
            return Float.NaN;
        }
        return AngelForceHealth.fallbackBase(AngelForceHealth.read(target), guardedHealthTarget(target));
    }

    /** R2099：一枪结束时的诊断行，只在防改血目标或出现缺口时输出。 */
    static void logDeepWrite(String tag, LivingEntity target, float before, float planned,
                             float landed, String extra, AngelForceHealth.Trace trace) {
        try {
            AngelForceHealth.Reading now = AngelForceHealth.read(target);
            com.maidsmart.tool.PromaidLog.log(WEAPON_NAME, tag + " target=" + target.m_20149_()
                    + " type=" + target.m_5446_().getString()
                    + " cls=" + target.getClass().getSimpleName()
                    + " base=" + before + " max=" + now.max
                    + " planned=" + planned + " landed=" + landed
                    + " v1=" + now.reported + " raw=" + now.raw + " bar=" + now.bar
                    + (extra.isEmpty() ? "" : " " + extra)
                    + " trace=[" + trace + "]");
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.deepWriteLog", t);
        }
    }

    private static void shotFx(ServerLevel level, EntityBulletAngel angel,
                               double originX, double originY, double originZ,
                               double dirX, double dirY, double dirZ,
                               double distance, LivingEntity hit) {
        try {
            // R1921：开火向周围播放内置 AWM 枪声；命中点追加短促爆响反馈。
            // 弹道/命中特效仍由客户端 AngelFrostwingFxClient 按特效包渲染。
            BlockPos pos = new BlockPos((int) angel.m_20185_(), (int) angel.m_20186_(),
                    (int) angel.m_20189_());
            level.m_5594_(null, pos, AngelSounds.frostwingShot(), SoundSource.PLAYERS, 1.35F, 1.0F);
            if (hit != null) {
                BlockPos hitPos = new BlockPos((int) hit.m_20185_(), (int) hit.m_20186_(),
                        (int) hit.m_20189_());
                level.m_5594_(null, hitPos, SoundEvents.f_11913_, SoundSource.PLAYERS, 0.45F, 1.65F);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwing.shotFx", t);
        }
    }

    private static void pierceFx(ServerLevel level, LivingEntity target) {
        // R1920：贯穿命中特效由客户端莲花渲染负责。

    }
}
