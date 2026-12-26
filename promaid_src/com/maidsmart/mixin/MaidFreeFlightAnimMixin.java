package com.maidsmart.mixin;

import com.maidsmart.flight.MaidFreeFlightAnimState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 【仿创造飞行 · 1.20.1 精简版 · 注册 fly 状态】——让模型包自己的 {@code fly} 动画能在女仆身上播放。
 *
 * 注入 女仆框架 客户端初始化时的 {@code registerAnimationState()} 尾部，把我们自己的状态挂上去：
 * 名字用 {@code fly}（与 YSM 玩家侧、模型包动画名**同名**，模型包不用改一行）；priority 取 **1**（女仆框架 从 0
 * 往下取第一个命中，0 是死亡/睡觉/游泳，1 排在 {@code jump}(2) 之前——她悬停时"离地且不在水里"，不抢就被
 * jump 顶掉）；条件只用**客户端可见的同步数据**（在场物品 / 身上效果 + 不在落地/水里/骑乘）。
 * 冲突面很小：priority 1 同档还有 boat/chair/sit（那几档她都是乘客或坐姿，被条件排除）与 YSM 的 ride/sit；
 * 真正的取舍只有 {@code attacked}(2)（挨打时优先播受击而非飞行）。
 * 【1.20.1 说明】{@code registerAnimationState()} 是 public static、名字两版一致（javap 实证），故注入点与
 * 1.21.1 树逐字相同。
 */
@Mixin(com.github.tartaricacid.touhoulittlemaid.client.animation.gecko.AnimationRegister.class)
public abstract class MaidFreeFlightAnimMixin {

    @Inject(method = "registerAnimationState", at = @At("TAIL"))
    private static void promaid$registerFreeFlightState(CallbackInfo ci) {
        try {
            // R2056：Boss 7 段飞行射箭两档（winefox / 枪弹天使皮肤 + 远程空袭弓）。
            // 普通射箭：shot 上升沿播一次 flight_bow_fire，随后回 draw；机枪箭只播 draw。
            MaidFreeFlightAnimInvoker.promaid$registerStateLoop(
                    com.maidsmart.flight.MaidCombatAnimState.ANIM_FLIGHT_BOW_FIRE,
                    com.github.tartaricacid.touhoulittlemaid.geckolib3.core.builder.ILoopType
                            .EDefaultLoopTypes.PLAY_ONCE,
                    1, (maid, event) -> com.maidsmart.flight.MaidCombatAnimState
                            .shouldPlayFlightBowFire(maid));
            MaidFreeFlightAnimInvoker.promaid$registerState(
                    com.maidsmart.flight.MaidCombatAnimState.ANIM_FLIGHT_BOW_DRAW, 1,
                    (maid, event) -> com.maidsmart.flight.MaidCombatAnimState
                            .shouldPlayFlightBowDraw(maid));
            // 【R1212】战斗动作两档：模型包里做出 chongci / fuchong 的女仆才会播。先注册 =
            // 同优先级 1 里先命中，压过 elytra_fly / fly；模型没这两条动画时谓词恒 false，不占位。
            MaidFreeFlightAnimInvoker.promaid$registerState(
                    com.maidsmart.flight.MaidCombatAnimState.ANIM_DIVE, 1,
                    (maid, event) -> com.maidsmart.flight.MaidCombatAnimState.shouldPlayDive(maid));
            MaidFreeFlightAnimInvoker.promaid$registerState(
                    com.maidsmart.flight.MaidCombatAnimState.ANIM_CHARGE, 1,
                    (maid, event) -> com.maidsmart.flight.MaidCombatAnimState.shouldPlayCharge(maid));
            // 先注册 elytra_fly：滑翔档（配置打开时）——与 fly 同为 priority 1，
            // 同优先级内取先注册者，所以它排在前面（滑翔与自由飞行两种状态互斥，不会打架）
            MaidFreeFlightAnimInvoker.promaid$registerState("elytra_fly", 1,
                    (maid, event) -> MaidFreeFlightAnimState.shouldPlayElytraFly(maid));
            MaidFreeFlightAnimInvoker.promaid$registerState("fly", 1,
                    (maid, event) -> MaidFreeFlightAnimState.shouldPlayFly(maid));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFreeFlightAnimMixin", ignored);
        }
    }
}
