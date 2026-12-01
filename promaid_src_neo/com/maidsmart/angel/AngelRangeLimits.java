package com.maidsmart.angel;

import com.maidsmart.combat.MaidReach;

/**
 * R1778：天使风爆与重生锚放置的口径——纯规则，无 Minecraft 依赖，两树逐字节一致。
 *
 * <p>风爆对齐原版重锤：{@code MaceItem.canSmashAttack} 只在 {@code fallDistance > 1.5}
 * 时成立，低于这个落差既不算猛击、也不弹跳/铺风爆；重锤落差加成本身在 1.5 以下也为 0。
 *
 * <p>重生锚放置读女仆基础手长 {@link MaidReach#BASE}（7 格）：落点必须在她自己的手长内，
 * 不再按目标固定包线，也不再允许“正下方 16 格”隔空放。
 */
public final class AngelRangeLimits {
    /** 原版猛击/风爆的落差门槛（{@code MaceItem.canSmashAttack}：fallDistance > 1.5）。 */
    public static final float SMASH_MIN_FALL = 1.5F;
    /** 女仆基础手长（格），重生锚落点上限。 */
    public static final double MAID_REACH = MaidReach.BASE;

    private AngelRangeLimits() {
    }

    /** 本次实际落差是否达到原版猛击门槛（严格大于 1.5 格）。 */
    public static boolean canSmash(float fall) {
        return fall > SMASH_MIN_FALL;
    }

    /** 落点是否在女仆手长内（三维欧氏距离，与 MaidReach 的战斗距离同口径）。 */
    public static boolean withinReach(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz <= MAID_REACH * MAID_REACH;
    }
}
