package com.maidsmart.combat;

/**
 * R2063：铁砧重算期间（仅当槽位含专武）临时放开附魔上限查询。
 * 用 ThreadLocal 记录，避免影响其他界面/实体的附魔等级计算。
 */
public final class AngelAnvilContext {

    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

    private AngelAnvilContext() {
    }

    public static void begin(boolean active) {
        if (active) {
            ACTIVE.set(Boolean.TRUE);
        } else {
            ACTIVE.remove();
        }
    }

    public static boolean isActive() {
        return Boolean.TRUE.equals(ACTIVE.get());
    }

    public static void end() {
        ACTIVE.remove();
    }
}
