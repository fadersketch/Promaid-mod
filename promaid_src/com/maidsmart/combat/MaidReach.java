package com.maidsmart.combat;

/**
 * 女仆的「手长」口径（R1279）。
 * <p>
 * 她的基础攻击距离是 7 格（原版女仆的判定距离，也是本模组战斗走位实际停住的距离）。
 * 长矛的伤害窗口、重锤 + 风弹的起跳触发距离都读这同一个值：以前各写一个数（3.2 / 2），
 * 玩家看到的差距就是"明明够得着却不起手"。
 * <p>
 * 刻意**不随武器浮动**：换一把矛、换一把锤都一样读 7。配置只能在此距离以内收紧。
 */
public final class MaidReach {

    /** 基础手长（格） */
    public static final double BASE = 7.0D;

    private MaidReach() {
    }
}
