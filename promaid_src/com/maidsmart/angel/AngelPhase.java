package com.maidsmart.angel;

/**
 * 枪弹天使的九段编排：0 = 闲逛，1..9 = 战斗段。
 *
 * <p>每一段对应一套装备与一句开场台词，名字走译文键 {@code boss.maid_smart.bullet_angel.name.N}。
 * 需要额外模组的段（6 加特林 / 7 法术外模 / 9 权威血量）在模组缺失时不再跳过，而是换用原版替代套
 * （多重弩 / 力量弓 / 多重弩），台词走 {@code phaseNalt}；终局仍会提到「行装不全」。
 */
public enum AngelPhase {
    IDLE(0, "idle"),
    SPEAR(1, "p1"),
    RIPTIDE(2, "p2"),
    MACE(3, "p3"),
    WINGS(4, "p4"),
    LANCE(5, "p5"),
    GUN(6, "p6"),
    SPELL(7, "p7"),
    TRINKET(8, "p8"),
    ALL(9, "p9");

    private final int index;
    private final String key;

    AngelPhase(int index, String key) {
        this.index = index;
        this.key = key;
    }

    public int index() {
        return this.index;
    }

    /** 战斗态（BossBar 只在战斗态显示） */
    public boolean combat() {
        return this.index > 0;
    }

    /** 这一段的显示名译文键 */
    public String nameKey() {
        return "boss.maid_smart.bullet_angel.name." + this.key;
    }

    public static AngelPhase of(int index) {
        for (AngelPhase phase : values()) {
            if (phase.index == index) {
                return phase;
            }
        }
        return IDLE;
    }
}
