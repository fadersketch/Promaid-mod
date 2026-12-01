package com.maidsmart.angel;

/** 战斗补给目标数量：按段位决定金苹果总数（2 段 10 / 3 段 20 / 其余 30）。 */
public final class AngelSupplyPolicy {
    private AngelSupplyPolicy() {
    }

    public static int appleTarget(int phase) {
        return switch (phase) {
            case 2 -> 10;
            case 3 -> 20;
            default -> 30;
        };
    }
}
