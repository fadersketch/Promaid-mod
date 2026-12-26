package com.maidsmart.combat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.maidsmart.angel.AngelGuard;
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
 * R1815/R1859/R2003：龙卷之护佑的「禁疗」——被龙卷炮弹 / 漏斗 / 小龙卷命中的目标 5 秒内
 * 无法获得正面效果，也无法治疗。
 *
 * <p>R2003 把禁疗提升到 `getHealth()` 返回值级：LivingEntity 混入在 `getHealth()` RETURN 处
 * 调用 {@link #clampReportedHealth(LivingEntity, float)}，禁疗期间任何高于血量下限的返回值都会
 * 被夹回下限（含外部 getHealth 偏移/脚本改写）；同时在 `setHealth` HEAD 拦截治疗写入，
 * 逐拍再用同步血量原始值兜底写回，三层同时生效。
 *
 * <p>只处理服务端；到期时间用墙钟，换维度/换世界不会把 5 秒拖成永久。
 */
public final class TornadoSuppression {

    /** 单次禁疗时长：5 秒。 */
    public static final long DURATION_MS = 5000L;

    /**
     * 被禁疗的目标 + 血量下限。用弱引用，实体卸载后下一次清扫自然丢弃。
     * R2033：改用 ConcurrentHashMap，并在 tick 中按快照遍历——清扫/写血/移除效果可能
     * 触发其他事件回查 map，直接迭代 HashMap 会在回合中途抛 ConcurrentModificationException。
     */
    private static final Map<UUID, Suppressed> SUPPRESSED = new ConcurrentHashMap<>();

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
            this.health = rawOrReported(entity);
            this.maxHealth = entity.getMaxHealth();
        }
    }

    private static float rawOrReported(LivingEntity entity) {
        float raw = AngelGuard.readRawHealth(entity);
        if (Float.isFinite(raw) && raw > 0.0F) {
            return raw;
        }
        float reported = entity.getHealth();
        if (Float.isFinite(reported) && reported > 0.0F) {
            return reported;
        }
        return Math.max(1.0F, entity.getMaxHealth());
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
            state.health = Math.min(state.health, rawOrReported(target));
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
        if (state.ref.get() != null && state.ref.get() != target) {
            SUPPRESSED.remove(id, state);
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

    /**
     * R2003：`getHealth()` 返回值级禁疗。禁疗期间把返回值夹到血量下限，并跟随自然掉血降低下限；
     * 非有限值也夹回下限，避免外部脚本用 NaN/Inf 绕过。
     */
    public static float clampReportedHealth(LivingEntity target, float value) {
        if (target == null) {
            return value;
        }
        UUID id = target.getUUID();
        Suppressed state = SUPPRESSED.get(id);
        if (state == null) {
            return value;
        }
        long now = System.currentTimeMillis();
        if (now >= state.until) {
            SUPPRESSED.remove(id, state);
            return value;
        }
        if (state.ref.get() != target) {
            SUPPRESSED.remove(id, state);
            return value;
        }
        // R2003：只按同步原始血量的真实下降来降低禁疗下限；外部改写 getHealth 返回值
        // 无法把下限拖低，也无法把返回值抬到下限之上。禁疗期间统一返回当前下限。
        float raw = AngelGuard.readRawHealth(target);
        if (Float.isFinite(raw) && raw < state.health - 0.01F) {
            state.health = Math.max(0.0F, raw);
        }
        return state.health;
    }

    /** R2003：`setHealth` 入口拦截治疗写入；正常掉血/等于下限的写入放行。 */
    public static boolean shouldBlockHealWrite(LivingEntity target, float value) {
        if (target == null) {
            return false;
        }
        UUID id = target.getUUID();
        Suppressed state = SUPPRESSED.get(id);
        if (state == null) {
            return false;
        }
        if (System.currentTimeMillis() >= state.until) {
            SUPPRESSED.remove(id, state);
            return false;
        }
        if (state.ref.get() != target) {
            SUPPRESSED.remove(id, state);
            return false;
        }
        if (!Float.isFinite(value)) {
            return true;
        }
        return value > state.health + 0.01F;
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
        // R2033：先复制快照再遍历，避免 clearBeneficial / setHealth 引发的回调修改 map。
        List<Map.Entry<UUID, Suppressed>> snapshot = new ArrayList<>(SUPPRESSED.entrySet());
        for (Map.Entry<UUID, Suppressed> entry : snapshot) {
            UUID id = entry.getKey();
            Suppressed state = entry.getValue();
            if (SUPPRESSED.get(id) != state) {
                continue;
            }
            if (now >= state.until) {
                SUPPRESSED.remove(id, state);
                continue;
            }
            LivingEntity entity = state.ref.get();
            if (entity == null || !entity.isAlive() || entity.isRemoved()) {
                SUPPRESSED.remove(id, state);
                continue;
            }
            // 脚本每拍重新挂回再生 / 抗性：逐拍再清一次，保证「无法获得正面效果」。
            clearBeneficial(entity);
            float maxHealth = entity.getMaxHealth();
            if (maxHealth > state.maxHealth + 0.01F) {
                // 最大血量本身涨了（换阶段 / 变身）——这一口不算治疗，放行并重置下限。
                state.maxHealth = maxHealth;
                state.health = rawOrReported(entity);
                continue;
            }
            float health = AngelGuard.readRawHealth(entity);
            if (!Float.isFinite(health)) {
                // 外部把同步血量写成 NaN/Inf：先按禁疗下限修回有限值，免得禁疗结束后暴露非法血量。
                AngelGuard.writeRawHealth(entity, state.health);
                continue;
            }
            if (health > state.health + 0.01F) {
                entity.setHealth(state.health);
                float after = AngelGuard.readRawHealth(entity);
                if (!Float.isFinite(after) || after > state.health + 0.01F) {
                    AngelGuard.writeRawHealth(entity, state.health);
                }
            } else if (health < state.health - 0.01F) {
                state.health = Math.max(0.0F, health);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SUPPRESSED.clear();
    }
}
