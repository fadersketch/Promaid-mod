package com.maidsmart.combat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * R1815：龙卷之护佑的「禁疗」——被龙卷炮弹 / 漏斗 / 小龙卷命中的目标 5 秒内
 * 无法获得正面效果，也无法治疗。
 *
 * <p>只处理服务端；到期时间用墙钟，换维度/换世界不会把 5 秒拖成永久。
 * 直接 {@code setHealth} 涨血的第三方模组不在本规则内（与原版 heal 路径不同）。
 */
public final class TornadoSuppression {

    /** 单次禁疗时长：5 秒。 */
    public static final long DURATION_MS = 5000L;

    private static final Map<UUID, Long> UNTIL = new HashMap<>();
    private static long lastSweep = 0L;

    private TornadoSuppression() {
    }

    /** 命中：清空目标当前全部正面效果，并刷新 5 秒禁疗。 */
    public static void apply(LivingEntity target) {
        if (target == null || target.level().isClientSide()) {
            return;
        }
        long now = System.currentTimeMillis();
        UNTIL.put(target.getUUID(), now + DURATION_MS);
        clearBeneficial(target);
        target.setAbsorptionAmount(0.0F);
    }

    public static boolean isSuppressed(LivingEntity target) {
        if (target == null) {
            return false;
        }
        UUID id = target.getUUID();
        Long until = UNTIL.get(id);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() >= until) {
            UNTIL.remove(id);
            return false;
        }
        return true;
    }

    /** 只清负面效果；天使进风净化用，不动禁疗状态本身。 */
    public static void clearHarmful(LivingEntity target) {
        if (target == null || target.level().isClientSide()) {
            return;
        }
        for (MobEffectInstance instance : java.util.List.copyOf(target.getActiveEffects())) {
            if (instance.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                target.removeEffect(instance.getEffect());
            }
        }
    }

    private static void clearBeneficial(LivingEntity target) {
        for (MobEffectInstance instance : java.util.List.copyOf(target.getActiveEffects())) {
            net.minecraft.core.Holder<MobEffect> effect = instance.getEffect();
            if (effect.value().getCategory() == MobEffectCategory.BENEFICIAL) {
                target.removeEffect(effect);
            }
        }
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (isSuppressed(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        UNTIL.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onEffectAdded(MobEffectEvent.Added event) {
        MobEffectInstance instance = event.getEffectInstance();
        if (instance != null && instance.getEffect().value().getCategory() == MobEffectCategory.BENEFICIAL
                && isSuppressed(event.getEntity())) {
            event.getEntity().removeEffect(instance.getEffect());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        long now = System.currentTimeMillis();
        if (now - lastSweep < 5000L) {
            return;
        }
        lastSweep = now;
        UNTIL.values().removeIf(until -> until <= now);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        UNTIL.clear();
        lastSweep = 0L;
    }
}
