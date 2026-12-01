package com.maidsmart.angel;

/**
 * R1780：天使恢复口径的纯规则。
 * <p>定身结束后的短暂禁自愈窗口，以及金苹果再生数值。原版金苹果为再生 II 5 秒，
 * 附魔金苹果为再生 II 20 秒；旧版把附魔写成了再生 V 30 秒，导致解控后几秒内血条大幅回弹。
 * <p>本类不依赖 Minecraft，供双树共用并由契约测试锁定。
 */
public final class AngelRecoveryRules {

    /** 风灵/夺器定身结束后的禁自愈窗口：60 tick（3 秒）。 */
    public static final int POST_STUN_HEAL_LOCK_TICKS = 60;

    /** 普通金苹果：再生 II 5 秒。 */
    public static final int GOLDEN_APPLE_REGEN_TICKS = 100;

    /** 附魔金苹果：再生 II 20 秒（原版口径，不是旧版的 V 级 30 秒）。 */
    public static final int ENCHANTED_GOLDEN_APPLE_REGEN_TICKS = 400;

    /** 两种金苹果的再生等级都是 II（amplifier 1）。 */
    public static final int GOLDEN_APPLE_REGEN_AMPLIFIER = 1;

    public static int regenTicks(boolean enchanted) {
        return enchanted ? ENCHANTED_GOLDEN_APPLE_REGEN_TICKS : GOLDEN_APPLE_REGEN_TICKS;
    }

    public static int regenAmplifier(boolean enchanted) {
        return GOLDEN_APPLE_REGEN_AMPLIFIER;
    }

    /** 当前 tick 是否仍处于定身结束后的禁自愈窗口内。 */
    public static boolean postStunHealLocked(int now, int lockedUntil) {
        return now < lockedUntil;
    }

    public static int postStunHealLockUntil(int now) {
        return now + POST_STUN_HEAL_LOCK_TICKS;
    }

    private AngelRecoveryRules() {
    }
}
