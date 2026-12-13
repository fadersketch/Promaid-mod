package com.maidsmart.combat;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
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
 *
 * <p>R1859：原版 {@link LivingHealEvent} 只覆盖 {@code LivingEntity.heal}。实测「新生心智」
 * （phgirl）等脚本 Boss 直接用 {@code setHealth(getMaxHealth())} 回血，事件根本不会触发，
 * 所以「禁疗」看起来完全没生效。这里加一层服务端逐拍兜底：禁疗期间记录血量下限，
 * 任何上涨（含 {@code setHealth} 写入）当场拍回；同时每拍清一次正面效果，防止脚本
 * 每拍重新挂回再生 / 抗性。只压制「上涨」，正常掉血不拦。
 */
public final class TornadoSuppression {

    /** 单次禁疗时长：5 秒。 */
    public static final long DURATION_MS = 5000L;

    /** 被禁疗的目标 + 血量下限。用弱引用，实体卸载后下一次清扫自然丢弃。 */
    private static final Map<UUID, Suppressed> SUPPRESSED = new HashMap<>();

    private TornadoSuppression() {
    }

    private static final class Suppressed {
        private final WeakReference<LivingEntity> ref;
        private long until;
        private float health;
        private float maxHealth;

        private Suppressed(LivingEntity entity, long until) {
            this.ref = new WeakReference<>(entity);
            this.until = until;
            this.health = entity.getHealth();
            this.maxHealth = entity.getMaxHealth();
        }
    }

    /** 命中：清空目标当前全部正面效果，并刷新 5 秒禁疗。 */
    public static void apply(LivingEntity target) {
        if (target == null || target.level().isClientSide()) {
            return;
        }
        UUID id = target.getUUID();
        long now = System.currentTimeMillis();
        Suppressed state = SUPPRESSED.get(id);
        if (state == null || state.until <= now || state.ref.get() != target) {
            SUPPRESSED.put(id, new Suppressed(target, now + DURATION_MS));
        } else {
            state.until = now + DURATION_MS;
            state.health = Math.min(state.health, target.getHealth());
            state.maxHealth = target.getMaxHealth();
        }
        clearBeneficial(target);
        target.setAbsorptionAmount(0.0F);
    }

    public static boolean isSuppressed(LivingEntity target) {
        if (target == null) {
            return false;
        }
        UUID id = target.getUUID();
        Suppressed state = SUPPRESSED.get(id);
        if (state == null) {
            return false;
        }
        if (System.currentTimeMillis() >= state.until) {
            SUPPRESSED.remove(id);
            return false;
        }
        return true;
    }

    /** R1884：切磋收场——直接摘掉禁疗状态（不恢复血量），不再逐拍拍回。 */
    public static void clear(LivingEntity target) {
        if (target != null) {
            SUPPRESSED.remove(target.getUUID());
        }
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
        SUPPRESSED.remove(event.getEntity().getUUID());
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
        if (SUPPRESSED.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Suppressed>> it = SUPPRESSED.entrySet().iterator();
        while (it.hasNext()) {
            Suppressed state = it.next().getValue();
            if (now >= state.until) {
                it.remove();
                continue;
            }
            LivingEntity entity = state.ref.get();
            if (entity == null || !entity.isAlive() || entity.isRemoved()) {
                it.remove();
                continue;
            }
            // 脚本每拍重新挂回再生 / 抗性：逐拍再清一次，保证「无法获得正面效果」。
            clearBeneficial(entity);
            float maxHealth = entity.getMaxHealth();
            float health = entity.getHealth();
            if (maxHealth > state.maxHealth + 0.01F) {
                // 最大血量本身涨了（换阶段 / 变身）——这一口不算治疗，放行并重置下限。
                state.maxHealth = maxHealth;
                state.health = health;
                continue;
            }
            if (health > state.health + 0.01F) {
                entity.setHealth(state.health);
            } else {
                state.health = health;
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SUPPRESSED.clear();
    }
}
