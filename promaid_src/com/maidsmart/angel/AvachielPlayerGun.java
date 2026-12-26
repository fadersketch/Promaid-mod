package com.maidsmart.angel;

import com.maidsmart.combat.AngelWeaponHitEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R2078：玩家手持阿瓦契尔（TaCZ 枪包 avachiel:avachiel）。
 *
 * <p>枪包只负责把阿瓦契尔注册成 TaCZ 狙击枪，提供 TaCZ 的持枪姿势 / 动作 / 开镜。
 * 真正的枪身模型渲染由客户端 {@code AvachielPlayerGunClient} 换成 Promaid 原版
 * {@code frostwing_mesh.bin}，服务端命中与伤害沿用 {@link AngelFrostwing} 同一套
 * 19.2% 生命、1024 格、贯穿 4 人、最高档 avachiel 伤害源、深层写血与白莲特效包；
 * 对女仆跳过护甲/抗性/保护折算（玩家枪 R2091 起），与霜翼枪 R2092 统一。
 * TaCZ 自己的弹丸在入世界时被取消，不会造成第二份伤害。
 */
public final class AvachielPlayerGun {
    public static final String GUN_ID = "avachiel:avachiel";

    /** 按射手 UUID 暂存的权威血量目标分期队列，与 R2079 霜翼枪同口径。 */
    private static final Map<UUID, List<PlayerBurst>> BURSTS = new ConcurrentHashMap<>();
    /** R2083：同一拍多枚 TaCZ 弹丸只结算一次（创造模式不扣弹时靠弹丸入世界触发）。 */
    private static final Map<UUID, Long> LAST_BULLET_FIRE = new ConcurrentHashMap<>();

    private AvachielPlayerGun() {
    }

    private static final class PlayerBurst {
        final LivingEntity target;
        final UUID targetId;
        float remaining;
        final float probe;
        long expireTick;
        long lastProgressTick;

        PlayerBurst(LivingEntity target, float remaining, float probe,
                    long gameTime, long expireTick) {
            this.target = target;
            this.targetId = target.m_20148_();
            this.remaining = remaining;
            this.probe = probe;
            this.expireTick = expireTick;
            this.lastProgressTick = gameTime;
        }
    }

    /** 枪物品 NBT 的 GunId 是否为 avachiel:avachiel。 */
    public static boolean isAvachiel(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        try {
            CompoundTag tag = stack.m_41783_();
            return tag != null && GUN_ID.equals(tag.m_128461_("GunId"));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.isAvachiel", t);
            return false;
        }
    }

    /** 由 TaCZ 弹丸入世界（{@link #onEntityJoin}）触发，生存/创造都只结算一次。 */
    public static void onTaczShot(LivingEntity shooter, ItemStack stack) {
        try {
            if (shooter instanceof ServerPlayer player && isAvachiel(stack)) {
                fire(player, stack);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.onTaczShot", t);
        }
    }

    /** 玩家开火命中判定：准星射线选主目标，再沿准星方向贯穿至多 4 个目标（先被方块挡住则止于方块）。 */
    public static boolean fire(ServerPlayer player, ItemStack gun) {
        if (player == null || !(player.m_9236_() instanceof ServerLevel level) || !isAvachiel(gun)) {
            return false;
        }
        Vec3 eye = player.m_146892_();
        Vec3 look = player.m_20154_();
        if (look.m_82557_(Vec3.f_82478_) < 1.0E-8D) {
            return false;
        }
        look = look.m_82541_();
        double maxDist = AngelFrostwing.RANGE;
        BlockHitResult wall = level.m_45547_(new ClipContext(eye,
                eye.m_82549_(look.m_82490_(maxDist)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (wall.m_6662_() != HitResult.Type.MISS && wall.m_6662_() != HitResult.Type.ENTITY) {
            maxDist = Math.max(0.0D, Math.sqrt(wall.m_82450_().m_82557_(eye)));
        }
        LivingEntity primary = findPrimaryTarget(player, level, eye, look, maxDist);
        Vec3 dir = look;
        Vec3 primaryCenter = null;
        if (primary != null) {
            primaryCenter = new Vec3(primary.m_20185_(),
                    primary.m_20186_() + primary.m_20206_() * 0.5D, primary.m_20189_());
        }
        DamageSource source = playerOverloadSource(player);
        long gameTime = serverTicks(level);
        boolean hit = primary != null && applyPlayerDamage(player, primary, source, gameTime);
        List<double[]> impacts = new ArrayList<>();
        if (hit && primaryCenter != null) {
            impacts.add(new double[]{primaryCenter.f_82479_, primaryCenter.f_82480_,
                    primaryCenter.f_82481_});
        }
        int pierced = 0;
        if (primary != null) {
            List<LivingEntity> others = collectPierceTargets(level, player, primary, eye, dir,
                    maxDist);
            for (LivingEntity other : others) {
                if (pierced >= AngelFrostwing.PIERCE) {
                    break;
                }
                if (applyPlayerDamage(player, other, source, gameTime)) {
                    impacts.add(new double[]{other.m_20185_(),
                            other.m_20186_() + other.m_20206_() * 0.5D, other.m_20189_()});
                    pierced++;
                }
            }
        }
        if (impacts.isEmpty()) {
            // 空枪也要有枪口焰/弹道；命中点取准星撞墙点或前方 64 格。
            Vec3 end = eye.m_82549_(dir.m_82490_(Math.min(64.0D, Math.max(0.1D, maxDist))));
            BlockHitResult blockHit = level.m_45547_(new ClipContext(eye, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            Vec3 point = blockHit.m_6662_() == HitResult.Type.MISS
                    ? end : blockHit.m_82450_();
            impacts.add(new double[]{point.f_82479_, point.f_82480_, point.f_82481_});
        }
        if (hit && primary != null) {
            try {
                BlockPos hitPos = new BlockPos((int) primary.m_20185_(),
                        (int) primary.m_20186_(), (int) primary.m_20189_());
                level.m_5594_(null, hitPos, SoundEvents.f_11913_, SoundSource.PLAYERS,
                        0.45F, 1.65F);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.hitSfx", t);
            }
        }
        AngelStateNetworking.sendShot(player, impacts, dir.f_82479_, dir.f_82480_, dir.f_82481_);
        com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家开火 target="
                + (primary == null ? "-" : primary.m_20149_())
                + " hit=" + hit + " pierce=" + pierced);
        return true;
    }

    private static long serverTicks(ServerLevel level) {
        try {
            MinecraftServer server = level.m_7654_();
            return server == null ? level.m_46467_() : server.m_129921_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.serverTicks", t);
            return level.m_46467_();
        }
    }

    private static LivingEntity findPrimaryTarget(Player player, ServerLevel level,
                                                  Vec3 eye, Vec3 look, double maxDist) {
        if (maxDist <= 0.01D) {
            return null;
        }
        Vec3 end = eye.m_82549_(look.m_82490_(maxDist));
        AABB search = new AABB(
                Math.min(eye.f_82479_, end.f_82479_) - 1.5D,
                Math.min(eye.f_82480_, end.f_82480_) - 1.5D,
                Math.min(eye.f_82481_, end.f_82481_) - 1.5D,
                Math.max(eye.f_82479_, end.f_82479_) + 1.5D,
                Math.max(eye.f_82480_, end.f_82480_) + 1.5D,
                Math.max(eye.f_82481_, end.f_82481_) + 1.5D);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        try {
            for (LivingEntity e : level.m_45976_(LivingEntity.class, search)) {
                if (!validTarget(player, e)) {
                    continue;
                }
                Optional<Vec3> hit = e.m_20191_().m_82400_(0.30D).m_82371_(eye, end);
                double dist;
                if (hit.isPresent()) {
                    dist = hit.get().m_82557_(eye);
                } else {
                    // R2095：大体积/瞬时位移目标的碰撞箱擦边兜底——准星射线到实体中心在体宽容差内也算命中。
                    double rx = e.m_20185_() - eye.f_82479_;
                    double ry = e.m_20186_() + e.m_20206_() * 0.5D - eye.f_82480_;
                    double rz = e.m_20189_() - eye.f_82481_;
                    double along = rx * look.f_82479_ + ry * look.f_82480_ + rz * look.f_82481_;
                    if (along <= 0.0D || along > maxDist) {
                        continue;
                    }
                    double cx = eye.f_82479_ + look.f_82479_ * along;
                    double cy = eye.f_82480_ + look.f_82480_ * along;
                    double cz = eye.f_82481_ + look.f_82481_ * along;
                    double dx = e.m_20185_() - cx;
                    double dy = e.m_20186_() + e.m_20206_() * 0.5D - cy;
                    double dz = e.m_20189_() - cz;
                    double radius = Math.max(0.45D, Math.min(2.5D,
                            Math.max(e.m_20205_(), 0.6D) * 0.5D + 0.25D));
                    if (dx * dx + dy * dy + dz * dz > radius * radius) {
                        continue;
                    }
                    dist = along * along;
                }
                if (dist < bestDist) {
                    bestDist = dist;
                    best = e;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.findPrimaryTarget", t);
        }
        return best;
    }

    private static List<LivingEntity> collectPierceTargets(ServerLevel level, Player player,
                                                           LivingEntity primary,
                                                           Vec3 origin, Vec3 dir,
                                                           double maxDist) {
        List<LivingEntity> found = new ArrayList<>();
        try {
            double ox = origin.f_82479_;
            double oy = origin.f_82480_;
            double oz = origin.f_82481_;
            double ex = ox + dir.f_82479_ * maxDist;
            double ey = oy + dir.f_82480_ * maxDist;
            double ez = oz + dir.f_82481_ * maxDist;
            AABB box = new AABB(
                    Math.min(ox, ex) - 2.0D, Math.min(oy, ey) - 2.0D, Math.min(oz, ez) - 2.0D,
                    Math.max(ox, ex) + 2.0D, Math.max(oy, ey) + 2.0D, Math.max(oz, ez) + 2.0D);
            List<LivingEntity> candidates = new ArrayList<>();
            for (LivingEntity e : level.m_45976_(LivingEntity.class, box)) {
                if (e == primary || !validTarget(player, e)) {
                    continue;
                }
                double rx = e.m_20185_() - ox;
                double ry = e.m_20186_() + e.m_20206_() * 0.5D - oy;
                double rz = e.m_20189_() - oz;
                double along = rx * dir.f_82479_ + ry * dir.f_82480_ + rz * dir.f_82481_;
                if (along <= 2.0D || along > maxDist) {
                    continue;
                }
                double px = rx - dir.f_82479_ * along;
                double py = ry - dir.f_82480_ * along;
                double pz = rz - dir.f_82481_ * along;
                double radius = Math.max(1.0D, Math.min(3.0D,
                        e.m_20205_() * 0.5D + 0.35D));
                if (Math.sqrt(px * px + py * py + pz * pz) <= radius) {
                    candidates.add(e);
                }
            }
            candidates.sort(Comparator.comparingDouble(e -> {
                double rx = e.m_20185_() - ox;
                double ry = e.m_20186_() + e.m_20206_() * 0.5D - oy;
                double rz = e.m_20189_() - oz;
                return rx * dir.f_82479_ + ry * dir.f_82480_ + rz * dir.f_82481_;
            }));
            found.addAll(candidates);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.collectPierceTargets", t);
        }
        return found;
    }

    private static boolean validTarget(Player player, LivingEntity e) {
        if (e == null || e == player || !e.m_6084_() || e.m_5833_()) {
            return false;
        }
        if (e instanceof Player p && (p.m_7500_() || p.m_5833_())) {
            return false;
        }
        return player.m_6779_(e);
    }

    private static boolean applyPlayerDamage(ServerPlayer shooter, LivingEntity target,
                                             DamageSource source, long gameTime) {
        if (target == null || target == shooter || !target.m_6084_() || target.m_5833_()
                || AngelRules.SILENT) {
            return false;
        }
        if (target instanceof Player player && (player.m_7500_() || player.m_5833_())) {
            return false;
        }
        float before = target.m_21223_();
        // R2105：取消反作弊/锁定目标的特殊跳过，所有非玩家目标走同一套写血与账本流程。
        if (before <= 0.0F) {
            // R2099：读数 ≤0 但仍存活的非玩家目标（血量被接管的 Boss）不再静默返回，改取替代基线。
            before = AngelFrostwing.fallbackBase(target);
            if (!(before > 0.0F)) {
                if (!(target instanceof Player)) {
                    com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家枪伤放弃 target="
                            + target.m_20149_() + " reason=no-health-base max=" + target.m_21233_());
                }
                return false;
            }
        }
        float rawDamage = (target instanceof Player ? before : target.m_21233_())
                * AngelFrostwing.MAX_HEALTH_RATIO;
        float damage = AngelFrostwing.effectiveDamage(target, source, rawDamage);
        if (damage <= 0.0F) {
            return false;
        }
        // R2093：枪伤对星之魔女等权威目标优先走深层写血，不再被白名单提前拦下。
        boolean authoritative = !(target instanceof Player)
                && AngelFrostwing.authoritativeHealthTarget(target);
        boolean guarded = !(target instanceof Player) && AngelFrostwing.guardedHealthTarget(target);
        float absorption = target.m_6103_();
        if (absorption > 0.0F) {
            float absorbed = Math.min(absorption, damage);
            target.m_7911_(Math.max(0.0F, absorption - absorbed));
            damage -= absorbed;
            if (damage <= 0.0F) {
                return true;
            }
        }
        float after = Math.max(0.0F, before - damage);
        if (after >= before - 0.001F) {
            return false;
        }
        AngelForceHealth.Trace trace = AngelForceHealth.beginTrace();
        boolean wrote;
        try {
            wrote = AngelFrostwing.writeHealth(target, before, after, source);
        } finally {
            AngelForceHealth.endTrace();
        }
        float actual = target.m_21223_();
        if (!wrote && actual >= before - 0.001F) {
            if (authoritative) {
                // R2103：先走通用受击管线（含百分比账本第二次尝试），仍有缺口才退回分期队列。
                final float pipelineAmount = damage;
                StringBuilder pipeTrace = new StringBuilder();
                float delivered = AngelFrostwing.topUpPipeline(target,
                        AngelRules.avachielProjectileSource(shooter, target), pipelineAmount, pipeTrace);
                if (delivered > 0.001F) {
                    AngelForceHealth.Reading now = AngelForceHealth.read(target);
                    float remain = Math.max(0.0F, pipelineAmount - delivered);
                    boolean ledgerPending = AngelPercentLedger.hasPending(target);
                    PlayerBurst rest = remain > 0.01F && !ledgerPending
                            ? queueBurst(shooter, target, remain, gameTime) : null;
                    com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家直伤 target="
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
                    com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家直伤 target="
                            + target.m_20149_() + " before=" + before
                            + " planned=" + damage + " damage=0.0"
                            + " after=" + now.reported + " v1=" + now.reported
                            + " raw=" + now.raw + " bar=" + now.bar
                            + " queued=0 ledger=pending path=authoritative_ledger");
                    return true;
                }
                PlayerBurst burst = queueBurst(shooter, target, damage, gameTime);
                if (burst == null) {
                    return false;
                }
                float immediate = deliverBurst(shooter, target, burst, gameTime, false);
                actual = target.m_21223_();
                com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家直伤 target="
                        + target.m_20149_() + " before=" + before + " after=" + actual
                        + " planned=" + damage + " damage=" + immediate
                        + " queued=" + burst.remaining + " probe=" + burst.probe
                        + " path=authoritative_paced");
                AngelFrostwing.logDeepWrite("玩家深写分期", target, before, damage, immediate,
                        "path=authoritative_paced", trace);
                return true;
            }
            // R2095：深层写血无法改变真实血条时，走通用受击管线补足实际伤害。
            // R2099：按三通道读数的真实下降计量，测不到就是 0，不再用探针最大值伪造。
            final float pipelineAmount = damage;
            StringBuilder pipeTrace = new StringBuilder();
            float delivered = AngelFrostwing.topUpPipeline(target,
                    AngelRules.avachielProjectileSource(shooter, target), pipelineAmount, pipeTrace);
            boolean ledgerPending = AngelPercentLedger.hasPending(target);
            if (delivered > 0.001F) {
                AngelForceHealth.Reading now = AngelForceHealth.read(target);
                com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家直伤 target="
                        + target.m_20149_() + " before=" + before
                        + " planned=" + pipelineAmount + " damage=" + delivered
                        + " after=" + now.reported + " v1=" + now.reported
                        + " raw=" + now.raw + " bar=" + now.bar
                        + (ledgerPending ? " ledger=pending" : "")
                        + " path=pipeline");
                return true;
            }
            AngelFrostwing.logDeepWrite("玩家深写未落地", target, before, pipelineAmount, 0.0F,
                    "path=pipeline" + pipeTrace + (ledgerPending ? " ledger=pending" : ""), trace);
            return ledgerPending;
        }
        // R2099：部分落地不放过——报告值只掉了一部分时，缺口走受击管线补足，仍不足则挂入分期队列。
        float landed = before - actual;
        float gap = damage - landed;
        StringBuilder extra = new StringBuilder();
        if (gap > 0.01F && !(target instanceof Player)) {
            float delivered = AngelFrostwing.topUpPipeline(target,
                    AngelRules.avachielProjectileSource(shooter, target), gap, extra);
            if (delivered > 0.001F) {
                landed += delivered;
                gap -= delivered;
                actual = target.m_21223_();
            }
            if (gap > 0.01F) {
                if (AngelPercentLedger.hasPending(target)) {
                    extra.append(" ledger=pending");
                } else {
                    PlayerBurst burst = queueBurst(shooter, target, gap, gameTime);
                    if (burst != null) {
                        extra.append(" queued=").append(burst.remaining);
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
                com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.defeatTrigger", t);
            }
            if (!target.m_213877_() && target.m_21224_()) {
                try {
                    target.m_6667_(source);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.die", t);
                }
            }
            if (!target.m_213877_() && target.m_6084_() && target.m_21223_() > 0.0F
                    && !(target instanceof Player)) {
                // R2095：死亡被外部守卫取消并复活——首次放行，窗口内二次击破强制收尾。
                AngelPunishment.finishGuardedDeath(shooter, target, source, "枪伤破防");
            }
        }
        // R2099：防改血目标或出现缺口时多输出一行诊断，说明三通道读数与各层结果。
        if (guarded || extra.length() > 0) {
            AngelFrostwing.logDeepWrite("玩家深写", target, before, damage, landed,
                    extra.toString(), trace);
        }
        com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "玩家直伤 target="
                + target.m_20149_() + " before=" + before + " after=" + actual
                + " damage=" + (before - actual) + extra);
        return true;
    }

    /** R2092：阿瓦契尔枪统一使用最高档 avachiel 伤害源。 */
    private static DamageSource playerOverloadSource(ServerPlayer player) {
        return AngelRules.avachielSource(player);
    }

    private static PlayerBurst queueBurst(ServerPlayer shooter, LivingEntity target,
                                         float amount, long gameTime) {
        if (amount <= 0.01F || target == null || !target.m_6084_()) {
            return null;
        }
        List<PlayerBurst> list = BURSTS.computeIfAbsent(shooter.m_20148_(),
                k -> new ArrayList<>());
        long expire = gameTime + AngelFrostwing.BURST_TTL_TICKS;
        for (PlayerBurst burst : list) {
            if (burst.targetId.equals(target.m_20148_())) {
                burst.remaining += amount;
                burst.expireTick = Math.max(burst.expireTick, expire);
                burst.lastProgressTick = Math.max(burst.lastProgressTick, gameTime);
                return burst;
            }
        }
        float maxHealth = Math.max(1.0F, target.m_21233_());
        float probe = Math.max(AngelFrostwing.BURST_MIN_PROBE,
                maxHealth * AngelFrostwing.BURST_PROBE_RATIO);
        PlayerBurst burst = new PlayerBurst(target, amount, probe, gameTime, expire);
        list.add(burst);
        return burst;
    }

    private static float deliverBurst(ServerPlayer shooter, LivingEntity target,
                                      PlayerBurst burst, long gameTime, boolean log) {
        if (burst == null || burst.remaining <= 0.01F || target == null
                || !target.m_6084_() || target.m_5833_()
                || target.m_9236_() != shooter.m_9236_()) {
            return 0.0F;
        }
        float attempt = Math.min(burst.remaining, burst.probe);
        if (attempt <= 0.01F) {
            return 0.0F;
        }
        final DamageSource source = playerOverloadSource(shooter);
        final float[] beforeHolder = {0.0F};
        final float[] lostHolder = {0.0F};
        AngelWeaponHitEffects.withSuppressed(() -> {
            beforeHolder[0] = target.m_21223_();
            try {
                target.m_6469_(source, attempt);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.burstHurt", t);
            }
            lostHolder[0] = Math.max(0.0F, beforeHolder[0] - target.m_21223_());
        });
        float lost = lostHolder[0];
        if (lost > 0.001F) {
            burst.remaining = Math.max(0.0F, burst.remaining - lost);
            burst.lastProgressTick = gameTime;
            if (log) {
                com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME, "破限补发 target="
                        + target.m_20149_()
                        + " before=" + beforeHolder[0]
                        + " after=" + target.m_21223_()
                        + " lost=" + lost
                        + " remaining=" + burst.remaining
                        + " attempt=" + attempt
                        + " probe=" + burst.probe);
            }
        }
        return lost;
    }

    /** 每拍补发被权威血量 Boss 单次限伤削减掉的余伤（3% 最大生命小步，与 R2079 霜翼枪同口径）。 */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        if (BURSTS.isEmpty() && LAST_BULLET_FIRE.isEmpty()) {
            return;
        }
        long gameTime = server.m_129921_();
        HashSet<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.m_6846_().m_11314_()) {
            online.add(player.m_20148_());
            List<PlayerBurst> list = BURSTS.get(player.m_20148_());
            if (list == null) {
                continue;
            }
            if (list.isEmpty()) {
                BURSTS.remove(player.m_20148_(), list);
                continue;
            }
            Iterator<PlayerBurst> it = list.iterator();
            while (it.hasNext()) {
                PlayerBurst burst = it.next();
                LivingEntity target = burst.target;
                if (target == null || !target.m_6084_() || target.m_5833_()
                        || target.m_9236_() != player.m_9236_()) {
                    it.remove();
                    continue;
                }
                if (burst.remaining <= 0.01F) {
                    it.remove();
                    continue;
                }
                if (gameTime > burst.expireTick
                        || gameTime - burst.lastProgressTick > AngelFrostwing.BURST_IDLE_TICKS) {
                    com.maidsmart.tool.PromaidLog.log(AngelFrostwing.WEAPON_NAME,
                            "破限超时 target=" + target.m_20149_()
                                    + " remaining=" + burst.remaining
                                    + " probe=" + burst.probe);
                    it.remove();
                    continue;
                }
                if (target.m_21223_() <= 0.0F) {
                    it.remove();
                    continue;
                }
                deliverBurst(player, target, burst, gameTime, true);
            }
            if (list.isEmpty()) {
                BURSTS.remove(player.m_20148_(), list);
            }
        }
        if (!BURSTS.isEmpty()) {
            BURSTS.keySet().removeIf(id -> !online.contains(id));
        }
        if (!LAST_BULLET_FIRE.isEmpty()) {
            LAST_BULLET_FIRE.keySet().removeIf(id -> !online.contains(id));
        }
    }

    /** 取消 TaCZ 弹丸并在真实出膛时触发 Promaid 结算；创造模式不扣弹也同样生效。 */
    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity == null || !"com.tacz.guns.entity.EntityKineticBullet"
                .equals(entity.getClass().getName())) {
            return;
        }
        if (!(entity instanceof Projectile projectile)) {
            return;
        }
        Entity owner = projectile.m_19749_();
        if (owner instanceof Player player && isAvachiel(player.m_21205_())) {
            event.setCanceled(true);
            if (player instanceof ServerPlayer serverPlayer) {
                fireFromTaczBullet(serverPlayer, level);
            }
        }
    }

    /**
     * R2083：以 TaCZ 弹丸真实入世界作为开火信号。创造模式 consumesAmmoOrNot() 为 false
     * 时不会走 reduceAmmoOnce，旧混入因此漏触发；弹丸入世界在生存/创造都会发生。
     */
    private static void fireFromTaczBullet(ServerPlayer player, ServerLevel level) {
        try {
            long now = serverTicks(level);
            Long last = LAST_BULLET_FIRE.put(player.m_20148_(), now);
            if (last != null && last == now) {
                return;
            }
            onTaczShot(player, player.m_21205_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGun.fireFromTaczBullet", t);
        }
    }
}
