package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.api.entity.IMaid;
import com.github.tartaricacid.touhoulittlemaid.client.animation.gecko.AnimationManager;
import com.github.tartaricacid.touhoulittlemaid.client.entity.GeckoMaidEntity;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.PlayState;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.event.predicate.AnimationEvent;
import com.maidsmart.flight.MaidCombatAnimState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 【R1220】长矛冲锋时让出三路手臂动作，让 main 控制器的 {@code chongci} 完整可见。
 *
 * <p>女仆框架 的 {@code GeckoMaidEntity} 依次注册 pre_parallel×8 → main → hold_offhand →
 * hold_mainhand → swing → use → …，**后注册的控制器覆盖先注册的**。蓄力期间
 * {@code use_mainhand:spear} 与 {@code hold_mainhand:spear} 正好压在 main 上面，
 * 于是 chongci 只剩身体和腿、手臂还是举矛姿态——玩家看到的仍是"普通持矛"。
 *
 * <p>这里只在 {@link MaidCombatAnimState#chargeAnimActive} 成立时返回 STOP（其余时刻
 * 原样返回），所以吃东西、喝药、举盾这些 use 动画完全不受影响。
 */
@Mixin(AnimationManager.class)
public abstract class MaidCombatAnimControllerMixin {

    @Inject(method = "predicateUse", at = @At("HEAD"), cancellable = true, require = 0)
    private void promaid$yieldUse(AnimationEvent<?> event, CallbackInfoReturnable<PlayState> cir) {
        boolean charging = promaid$charging(event);
        if (charging) {
            promaid$noteUse(event, "拦(蓄力)");
            cir.setReturnValue(PlayState.STOP);
            return;
        }
        if (!promaid$rideSpear(event)) {
            promaid$noteUse(event, "放行");
            return;
        }
        // 【R1300】骑乘持矛：原版与模型包都没有长矛动作，直接播我们自己的上半身姿势
        if (promaid$ridePose(event)) {
            promaid$noteUse(event, "自绘(骑乘举矛)");
            cir.setReturnValue(AnimationManager.playLoopAnimation(
                    event, MaidCombatAnimState.ANIM_CHARGE_RIDE));
        } else {
            promaid$noteUse(event, "拦(骑乘持矛)");
            cir.setReturnValue(PlayState.STOP);
        }
    }

    /** 这只女仆此刻能不能播我们自己的骑乘持矛姿势（模型有那条动画 + 配置开着）。 */
    private static boolean promaid$ridePose(AnimationEvent<?> event) {
        try {
            if (!(event.getAnimatableEntity() instanceof GeckoMaidEntity<?> gecko)) {
                return false;
            }
            IMaid maid = gecko.getMaid();
            return maid != null && maid.asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid m
                    && MaidCombatAnimState.chargeRideActive(m);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
            return false;
        }
    }

    private static void promaid$noteUse(AnimationEvent<?> event, String verdict) {
        try {
            if (event.getAnimatableEntity() instanceof GeckoMaidEntity<?> gecko
                    && gecko.getMaid() != null
                    && gecko.getMaid().asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid m) {
                promaid$probeAnim(m, "use", verdict);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
        }
    }

    @Inject(method = "predicateMainhandHold", at = @At("HEAD"), cancellable = true, require = 0)
    private void promaid$yieldMainhandHold(AnimationEvent<?> event,
                                           CallbackInfoReturnable<PlayState> cir) {
        if (promaid$charging(event)) {
            cir.setReturnValue(PlayState.STOP);
        }
    }

    @Inject(method = "predicateSwing", at = @At("HEAD"), cancellable = true, require = 0)
    private void promaid$yieldSwing(AnimationEvent<?> event, CallbackInfoReturnable<PlayState> cir) {
        boolean charging = promaid$charging(event);
        boolean rideSpear = promaid$rideSpear(event);
        if (charging || rideSpear) {
            promaid$noteSwing(event, charging ? "拦(蓄力)" : "拦(骑乘持矛)");
            cir.setReturnValue(PlayState.STOP);
        } else {
            promaid$noteSwing(event, "放行");
        }
    }

    private static void promaid$noteSwing(AnimationEvent<?> event, String verdict) {
        try {
            if (event.getAnimatableEntity() instanceof GeckoMaidEntity<?> gecko
                    && gecko.getMaid() != null
                    && gecko.getMaid().asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid m) {
                promaid$probeAnim(m, "swing", verdict);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
        }
    }

    /**
     * 【R1296】骑乘持矛：女仆框架 的 swing 层判据是"swinging 那一手 **或** 正在用那一手"
     * （{@code AnimationManager#checkSwingAndUse}，javap 实证）——举矛蓄力恒为
     * {@code isUsingItem()}，于是 swing 层每一拍都被点亮，模型里那条 {@code swing:spear}
     * 就是玩家看到的"还在挥臂"。让 swing 层让位后，use 的 {@code use_mainhand:spear}
     * 才露得出来（它只动胳膊，鞍位那套照旧管腿）。
     */
    private static boolean promaid$rideSpear(AnimationEvent<?> event) {
        try {
            if (!(event.getAnimatableEntity() instanceof GeckoMaidEntity<?> gecko)) {
                return false;
            }
            IMaid maid = gecko.getMaid();
            if (maid == null || !(maid.asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid m)) {
                return false;
            }
            return m.isPassenger() && com.maidsmart.combat.SpearCoreCompat.isSpear(m.getMainHandItem());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
            return false;
        }
    }

    /** 【R1297】动画层探针：每只女仆每 20 拍一条，记 swing/use 两层的判定与原始状态。 */
    private static final java.util.Map<String, Long> PROBE_ANIM =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void promaid$probeAnim(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m,
                                          String layer, String verdict) {
        try {
            long now = m.level().getGameTime();
            String id = m.getUUID() + "|" + layer;
            Long last = PROBE_ANIM.get(id);
            if (last != null && now - last < 20L) {
                return;
            }
            PROBE_ANIM.put(id, now);
            com.maidsmart.tool.PromaidLog.log("动画探针", com.maidsmart.tool.PromaidLog.nameOf(m)
                    + " " + layer + "=" + verdict
                    + "｜坐骑=" + m.isPassenger() + " 主手=" + m.getMainHandItem()
                    + " 是矛=" + com.maidsmart.combat.SpearCoreCompat.isSpear(m.getMainHandItem())
                    + " 使用中=" + m.isUsingItem());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
        }
    }

    private static boolean promaid$charging(AnimationEvent<?> event) {
        try {
            if (!(event.getAnimatableEntity() instanceof GeckoMaidEntity<?> gecko)) {
                return false;
            }
            IMaid maid = gecko.getMaid();
            if (maid != null && MaidCombatAnimState.chargeAnimActive(maid)) {
                return true;
            }
            if (maid != null && maid.asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid flightMaid
                    && MaidCombatAnimState.flightBowPoseActive(flightMaid)) {
                return true; // R2056：飞行射箭主层已含手臂动作，挡住 use/hold/swing 覆盖层
            }
            // 【R1612】幻翼态解除后的下落窗：地面口径的长矛姿势（举矛/持矛/挥矛）一并拦下
            return maid != null
                    && maid.asEntity() instanceof com.github.tartaricacid
                    .touhoulittlemaid.entity.passive.EntityMaid m
                    && MaidCombatAnimState.airSpearFallActive(m);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimControllerMixin", ignored);
            return false;
        }
    }
}
