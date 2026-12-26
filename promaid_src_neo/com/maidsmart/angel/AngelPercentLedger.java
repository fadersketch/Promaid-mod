package com.maidsmart.angel;

import com.maidsmart.combat.AngelWeaponHitEffects;
import com.maidsmart.diag.Diag;
import com.maidsmart.tool.PromaidLog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * R2105：枪伤“百分比账本”跨拍补送（大贤者尾砂式连续脉冲）。
 *
 * <p>原有深写/受击管线补足之后仍有缺口时，记下目标当前血量百分比和目标百分比；之后每 2 tick
 * 清一次受击帧，以不超过 2% 最大生命为一笔脉冲投送（先通用伤害源，被拒或无进展再换原伤害源）。
 * 每笔都按 {@code getHealth()} 与 BossEvent 血条的累计净下降实测，达到目标百分比就结束；
 * 超时/死亡/连续无进展如实记录，不伪造伤害。不取消原受击事件，也不在事件里改血。</p>
 *
 * <p>账本按目标 UUID 存在静态表里，tick 遍历用快照后再移除，避免边遍历边改表。</p>
 */
public final class AngelPercentLedger {

    private static final String LOG_TAG = "百分比账本";
    private static final Map<UUID, Entry> LEDGER = new ConcurrentHashMap<>();
    private static final int PULSE_INTERVAL_TICKS = 2;
    private static final float MAX_PULSE_PERCENT = 0.02F;
    private static final float MIN_PULSE = 0.25F;
    private static final int LEDGER_TTL_TICKS = 120;
    private static final int MAX_IDLE_PULSES = 12;
    private static final int MAX_WALL_TICKS = 2400;
    private static final float DONE_EPS = 0.05F;

    private static final class Entry {
        final LivingEntity target;
        final UUID id;
        float maxHealth;
        final long createdNs;
        float startReported;
        float startBar;
        float startPercent;
        float targetPercent;
        DamageSource source;
        long expireTick;
        long nextPulseTick;
        int pulses;
        int idlePulses;
        boolean preferOriginal;
        float deliveredBest;
        boolean eventSeen;
        float lastEventAmount = Float.NaN;

        Entry(LivingEntity target, UUID id, float maxHealth, long now) {
            this.target = target;
            this.id = id;
            this.maxHealth = maxHealth;
            this.expireTick = now + LEDGER_TTL_TICKS;
            this.nextPulseTick = now;
            this.createdNs = System.nanoTime();
        }
    }

    private AngelPercentLedger() {
    }

    /**
     * R2105：登记/追加一笔账本缺口并立即发出第一笔脉冲。
     * 返回本次调用前后三通道实测掉血（报告值/血条最大下降；未掉记 0）。
     */
    public static float strike(LivingEntity target, DamageSource source, float damage) {
        if (target == null || source == null || !Float.isFinite(damage) || damage <= 0.01F
                || target instanceof Player) {
            return 0.0F;
        }
        try {
            if (target.level() == null || target.level().isClientSide()) {
                return 0.0F;
            }
        } catch (Throwable t) {
            Diag.swallow("AngelPercentLedger.side", t);
            return 0.0F;
        }
        AngelForceHealth.Reading before = AngelForceHealth.read(target);
        float max = before.max;
        if (!Float.isFinite(max) || max <= 0.0F) {
            max = Math.max(1.0F, baseline(before));
        }
        float base = baseline(before);
        if (!Float.isFinite(base) || base <= 0.0F) {
            return 0.0F;
        }
        UUID id = target.getUUID();
        long now = gameTimeOf(target);
        Entry entry = LEDGER.get(id);
        if (entry != null && entry.target != target) {
            LEDGER.remove(id, entry);
            entry = null;
        }
        if (entry == null) {
            entry = new Entry(target, id, max, now);
            entry.startReported = before.reported;
            entry.startBar = before.bar;
            entry.startPercent = clampPercent(base / max);
            entry.targetPercent = Math.max(0.0F, entry.startPercent - damage / max);
            entry.source = source;
            LEDGER.put(id, entry);
            PromaidLog.log(LOG_TAG, "账本登记 target=" + target.getName().getString()
                    + " cls=" + target.getClass().getName()
                    + " max=" + fmt(max) + " start=" + fmt(base)
                    + " startPercent=" + fmt(entry.startPercent)
                    + " damage=" + fmt(damage)
                    + " targetPercent=" + fmt(entry.targetPercent)
                    + " startReported=" + fmt(entry.startReported)
                    + " startBar=" + fmt(entry.startBar));
        } else {
            float currentPercent = clampPercent(base / max);
            if (Math.abs(entry.maxHealth - max) > 0.01F
                    || currentPercent > entry.startPercent + 0.05F) {
                // 目标回血/上限变化：按当前读数重新立账，不拿旧基线虚报进度。
                entry.startReported = before.reported;
                entry.startBar = before.bar;
                entry.startPercent = currentPercent;
                entry.targetPercent = Math.max(0.0F, currentPercent - damage / max);
                entry.deliveredBest = 0.0F;
                entry.pulses = 0;
                entry.idlePulses = 0;
                entry.preferOriginal = false;
                entry.maxHealth = max;
            } else {
                entry.targetPercent = Math.max(0.0F, entry.targetPercent - damage / max);
            }
            entry.source = source;
            entry.expireTick = Math.max(entry.expireTick, now + LEDGER_TTL_TICKS);
            entry.idlePulses = 0;
            PromaidLog.log(LOG_TAG, "账本追加 target=" + target.getName().getString()
                    + " cls=" + target.getClass().getName()
                    + " damage=" + fmt(damage)
                    + " targetPercent=" + fmt(entry.targetPercent)
                    + " startPercent=" + fmt(entry.startPercent)
                    + " max=" + fmt(entry.maxHealth));
        }
        try {
            pulse(entry, now);
        } catch (Throwable t) {
            Diag.swallow("AngelPercentLedger.strikePulse", t);
        }
        AngelForceHealth.Reading after = AngelForceHealth.read(target);
        float immediate = immediateDrop(before, after);
        if (!Float.isFinite(immediate) || immediate <= 0.001F) {
            return 0.0F;
        }
        return Math.min(immediate, damage + 0.01F);
    }

    /** R2105：该目标是否还有账面缺口在跨拍补送。调用方据此避免再挂旧分期队列。 */
    public static boolean hasPending(LivingEntity target) {
        if (target == null) {
            return false;
        }
        Entry entry = LEDGER.get(target.getUUID());
        return entry != null && entry.target == target;
    }

    /** R2105：服务器每 tick 调用；每 2 tick 对未完成账目发一笔 ≤2% 最大生命的脉冲。 */
    public static void tickServer(ServerLevel level) {
        if (level == null || LEDGER.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        long wall = System.nanoTime();
        List<Entry> snapshot = new ArrayList<>(LEDGER.values());
        for (Entry entry : snapshot) {
            if (entry == null || entry.target == null) {
                continue;
            }
            try {
                LivingEntity target = entry.target;
                if (target.level() == null || target.level().isClientSide()
                        || target.isRemoved() || !target.isAlive()) {
                    finish(entry, "账本结束", AngelForceHealth.read(target));
                    continue;
                }
                if ((wall - entry.createdNs) / 50_000_000L > MAX_WALL_TICKS) {
                    finish(entry, "账本超时", AngelForceHealth.read(target));
                    continue;
                }
                if (target.level() != level) {
                    continue;
                }
                pulse(entry, now);
            } catch (Throwable t) {
                Diag.swallow("AngelPercentLedger.tick", t);
            }
        }
    }

    /**
     * R2105：被动观察受击事件金额，只做记录；不取消事件、不改血，避免阻断目标自身的伤害管线。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingIncomingDamage(LivingIncomingDamageEvent event) {
        try {
            LivingEntity entity = event.getEntity();
            if (entity == null) {
                return;
            }
            if (entity.level() == null || entity.level().isClientSide()) {
                return;
            }
            Entry entry = LEDGER.get(entity.getUUID());
            if (entry == null || entry.target != entity) {
                return;
            }
            entry.eventSeen = true;
            entry.lastEventAmount = event.getAmount();
        } catch (Throwable t) {
            Diag.swallow("AngelPercentLedger.onLivingIncomingDamage", t);
        }
    }

    private static void pulse(Entry entry, long now) {
        if (entry == null || entry.target == null || !LEDGER.containsKey(entry.id)) {
            return;
        }
        LivingEntity target = entry.target;
        AngelForceHealth.Reading before = AngelForceHealth.read(target);
        float delivered = deliveredSinceStart(entry, before);
        if (delivered > entry.deliveredBest + 0.001F) {
            entry.idlePulses = 0;
        }
        if (delivered > entry.deliveredBest) {
            entry.deliveredBest = delivered;
        }
        float totalTarget = Math.max(0.0F, (entry.startPercent - entry.targetPercent) * entry.maxHealth);
        float remaining = totalTarget - entry.deliveredBest;
        if (remaining <= DONE_EPS) {
            finish(entry, "账本完成", before);
            return;
        }
        if (now > entry.expireTick || entry.idlePulses >= MAX_IDLE_PULSES) {
            finish(entry, "账本超时", before);
            return;
        }
        if (now < entry.nextPulseTick) {
            return;
        }
        float maxPulse = Math.max(MIN_PULSE, entry.maxHealth * MAX_PULSE_PERCENT);
        float amount = Math.min(remaining, maxPulse);
        if (amount <= 0.01F) {
            finish(entry, "账本完成", before);
            return;
        }
        boolean hurt;
        boolean usedGeneric = !entry.preferOriginal;
        if (usedGeneric) {
            hurt = tryHurt(target, entry, true, amount);
            float afterGeneric = deliveredSinceStart(entry, AngelForceHealth.read(target));
            boolean genericProgress = afterGeneric > entry.deliveredBest + 0.001F;
            if (!genericProgress) {
                // 通用源被拒（如要求必须有攻击者的自定义受击管线）或没进展：同拍换原伤害源再试一次。
                boolean hurtOriginal = tryHurt(target, entry, false, amount);
                float afterOriginal = deliveredSinceStart(entry, AngelForceHealth.read(target));
                if (afterOriginal > entry.deliveredBest + 0.001F) {
                    entry.preferOriginal = true;
                    hurt = hurtOriginal;
                } else if (!hurt && !hurtOriginal) {
                    entry.preferOriginal = true;
                }
            }
        } else {
            hurt = tryHurt(target, entry, false, amount);
            usedGeneric = false;
        }
        entry.pulses++;
        entry.nextPulseTick = now + PULSE_INTERVAL_TICKS;
        AngelForceHealth.Reading after = AngelForceHealth.read(target);
        float afterDelivered = deliveredSinceStart(entry, after);
        boolean progressed = afterDelivered > entry.deliveredBest + 0.001F;
        if (afterDelivered > entry.deliveredBest) {
            entry.deliveredBest = afterDelivered;
        }
        if (progressed) {
            entry.idlePulses = 0;
        } else {
            entry.idlePulses++;
            if (entry.idlePulses >= 2 && !entry.preferOriginal) {
                entry.preferOriginal = true;
            }
            if (hurt) {
                // 目标接受了受击但血量读数延迟更新：多等 2 tick 再投下一笔，避免同一笔被重复扣。
                entry.nextPulseTick = now + PULSE_INTERVAL_TICKS + 2;
            }
        }
        if (entry.pulses <= 3 || entry.pulses % 5 == 0 || progressed || entry.idlePulses > 0) {
            PromaidLog.log(LOG_TAG, "账本脉冲 target=" + target.getName().getString()
                    + " cls=" + target.getClass().getName()
                    + " pulse=" + entry.pulses
                    + " amount=" + fmt(amount)
                    + " hurt=" + hurt
                    + " source=" + (usedGeneric ? "generic" : "original")
                    + " delivered=" + fmt(entry.deliveredBest)
                    + " target=" + fmt(totalTarget)
                    + " remaining=" + fmt(Math.max(0.0F, totalTarget - entry.deliveredBest))
                    + " hp=" + fmt(after.reported) + " bar=" + fmt(after.bar)
                    + " lastEvent=" + fmt(entry.lastEventAmount));
        }
        if (totalTarget - entry.deliveredBest <= DONE_EPS) {
            finish(entry, "账本完成", after);
        }
    }

    private static boolean tryHurt(LivingEntity target, Entry entry, boolean generic, float amount) {
        DamageSource src;
        if (generic) {
            src = target.level().damageSources().generic();
        } else {
            src = entry.source;
        }
        if (src == null) {
            return false;
        }
        final boolean[] result = {false};
        try {
            AngelForceHealth.clearDamageFrames(target);
            AngelWeaponHitEffects.withSuppressed(() -> {
                try {
                    result[0] = target.hurt(src, amount);
                } catch (Throwable t) {
                    Diag.swallow("AngelPercentLedger.pulseHurt", t);
                }
            });
        } catch (Throwable t) {
            Diag.swallow("AngelPercentLedger.pulse", t);
        }
        return result[0];
    }

    private static void finish(Entry entry, String tag, AngelForceHealth.Reading reading) {
        if (entry == null || !LEDGER.remove(entry.id, entry)) {
            return;
        }
        float total = Math.max(0.0F, (entry.startPercent - entry.targetPercent) * entry.maxHealth);
        LivingEntity target = entry.target;
        PromaidLog.log(LOG_TAG, tag + " target="
                + (target == null ? "null" : target.getName().getString())
                + " cls=" + (target == null ? "null" : target.getClass().getName())
                + " max=" + fmt(entry.maxHealth)
                + " startPercent=" + fmt(entry.startPercent)
                + " targetPercent=" + fmt(entry.targetPercent)
                + " total=" + fmt(total)
                + " delivered=" + fmt(entry.deliveredBest)
                + " pulses=" + entry.pulses
                + " idle=" + entry.idlePulses
                + " preferOriginal=" + entry.preferOriginal
                + " hp=" + fmt(reading == null ? Float.NaN : reading.reported)
                + " bar=" + fmt(reading == null ? Float.NaN : reading.bar)
                + " lastEvent=" + fmt(entry.lastEventAmount));
    }

    private static float baseline(AngelForceHealth.Reading reading) {
        if (reading == null) {
            return 0.0F;
        }
        if (Float.isFinite(reading.reported) && reading.reported > 0.0F) {
            return reading.reported;
        }
        if (Float.isFinite(reading.bar) && reading.bar > 0.0F) {
            return reading.bar;
        }
        if (Float.isFinite(reading.raw) && reading.raw > 0.0F) {
            return reading.raw;
        }
        return Float.isFinite(reading.max) && reading.max > 0.0F ? reading.max : 0.0F;
    }

    private static float deliveredSinceStart(Entry entry, AngelForceHealth.Reading reading) {
        if (entry == null || reading == null) {
            return 0.0F;
        }
        float best = 0.0F;
        if (Float.isFinite(entry.startReported) && Float.isFinite(reading.reported)) {
            best = Math.max(best, entry.startReported - reading.reported);
        }
        if (Float.isFinite(entry.startBar) && Float.isFinite(reading.bar)) {
            best = Math.max(best, entry.startBar - reading.bar);
        }
        return Math.max(0.0F, best);
    }

    private static float immediateDrop(AngelForceHealth.Reading before, AngelForceHealth.Reading after) {
        if (before == null || after == null) {
            return 0.0F;
        }
        float best = 0.0F;
        if (Float.isFinite(before.reported) && Float.isFinite(after.reported)) {
            best = Math.max(best, before.reported - after.reported);
        }
        if (Float.isFinite(before.bar) && Float.isFinite(after.bar)) {
            best = Math.max(best, before.bar - after.bar);
        }
        return Math.max(0.0F, best);
    }

    private static long gameTimeOf(LivingEntity target) {
        try {
            return target.level() == null ? 0L : target.level().getGameTime();
        } catch (Throwable t) {
            Diag.swallow("AngelPercentLedger.gameTime", t);
            return 0L;
        }
    }

    private static float clampPercent(float value) {
        if (!Float.isFinite(value)) {
            return 0.0F;
        }
        return Math.max(0.0F, Math.min(1.0F, value));
    }

    private static String fmt(float value) {
        if (!Float.isFinite(value)) {
            return "NaN";
        }
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
