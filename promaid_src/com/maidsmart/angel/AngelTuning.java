package com.maidsmart.angel;

import com.maidsmart.config.MaidSmartConfig;
import net.minecraftforge.common.ForgeConfigSpec;

/**
 * R1877：天使战斗数值的统一读取口。
 *
 * <p>所有值都在 {@code promaid-common.toml} 的 {@code [angel]} 段；配置未加载或读取异常时
 * 回退到 1.4.1 的旧常量，保证老存档/早加载路径行为不变。
 */
public final class AngelTuning {
    private AngelTuning() {
    }

    public static float health() {
        return f(MaidSmartConfig.ANGEL_HEALTH, 100.0D);
    }

    public static double armor() {
        return d(MaidSmartConfig.ANGEL_ARMOR, 30.0D);
    }

    public static float maxHitDamage() {
        return f(MaidSmartConfig.ANGEL_MAX_HIT_DAMAGE, 50.0D);
    }

    public static float dynamicReductionPerHit() {
        return f(MaidSmartConfig.ANGEL_DYNAMIC_REDUCTION_PER_HIT, 0.15D);
    }

    public static float dynamicReductionMax() {
        return f(MaidSmartConfig.ANGEL_DYNAMIC_REDUCTION_MAX, 0.99D);
    }

    public static int dynamicReductionWindowTicks() {
        return i(MaidSmartConfig.ANGEL_DYNAMIC_REDUCTION_WINDOW_TICKS, 60);
    }

    public static float dynamicReductionMinDamage() {
        return f(MaidSmartConfig.ANGEL_DYNAMIC_REDUCTION_MIN_DAMAGE, 0.5D);
    }

    public static double rangedProtectionRange() {
        return d(MaidSmartConfig.ANGEL_RANGED_PROTECTION_RANGE, 30.0D);
    }

    public static double rangedProtectionFullRange() {
        return d(MaidSmartConfig.ANGEL_RANGED_PROTECTION_FULL_RANGE, 20.0D);
    }





    public static float gunDamageTake() {
        return f(MaidSmartConfig.ANGEL_GUN_DAMAGE_TAKE, 0.20D);
    }






    public static boolean trueDamage() {
        return b(MaidSmartConfig.ANGEL_TRUE_DAMAGE, true);
    }

    public static float damageMultiplier() {
        return f(MaidSmartConfig.ANGEL_DAMAGE_MULTIPLIER, 1.0D);
    }

    public static float meleeDamageMultiplier() {
        return f(MaidSmartConfig.ANGEL_MELEE_DAMAGE_MULTIPLIER, 1.0D);
    }

    public static float skillDamageMultiplier() {
        return f(MaidSmartConfig.ANGEL_SKILL_DAMAGE_MULTIPLIER, 1.0D);
    }

    public static float meteorDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_METEOR_DAMAGE, 10.0D);
    }

    public static float shellDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_SHELL_DAMAGE, 10.0D);
    }

    public static float tornadoDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_TORNADO_DAMAGE, 10.0D);
    }

    public static float overdriveDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_OVERDRIVE_DAMAGE, 10.0D);
    }

    public static float foxfireDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_FOXFIRE_DAMAGE, 1.0D);
    }

    public static float orbDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_ORB_DAMAGE, 3.0D);
    }

    public static float wildOrbDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_WILD_ORB_DAMAGE, 6.0D);
    }

    public static float lightningDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_LIGHTNING_DAMAGE, 10.0D);
    }

    public static float counterDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_COUNTER_DAMAGE, 17.0D);
    }

    public static float orbSelfDamage() {
        return f(MaidSmartConfig.ANGEL_SKILL_ORB_SELF_DAMAGE, 15.0D);
    }

    public static float spellAngelTornadoDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_ANGEL_TORNADO_DAMAGE, 10.0D);
    }

    public static float spellPlayerTornadoDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_PLAYER_TORNADO_DAMAGE, 10.0D);
    }

    public static float spellAngelMeteorDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_ANGEL_METEOR_DAMAGE, 2.0D);
    }

    public static float spellPlayerMeteorDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_PLAYER_METEOR_DAMAGE, 2.0D);
    }

    public static float spellAngelLightningDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_ANGEL_LIGHTNING_DAMAGE, 14.0D);
    }

    public static float spellPlayerLightningDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_PLAYER_LIGHTNING_DAMAGE, 14.0D);
    }

    public static float spellAngelWindSpiritDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_ANGEL_WIND_SPIRIT_DAMAGE, 5.0D);
    }

    public static float spellPlayerWindSpiritDamage() {
        return f(MaidSmartConfig.ANGEL_SPELL_PLAYER_WIND_SPIRIT_DAMAGE, 5.0D);
    }

    public static boolean spellSchoolEnable() {
        return b(MaidSmartConfig.ANGEL_SPELL_SCHOOL_ENABLE, true);
    }

    public static boolean duelAbsorbEnable() {
        return b(MaidSmartConfig.ANGEL_DUEL_ABSORB_ENABLE, true);
    }

    public static float duelAbsorbPoints() {
        return f(MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS, 5.0);
    }

    public static float duelAbsorbPointsLate() {
        return f(MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS_LATE, 10.0);
    }

    public static int duelAbsorbLatePhase() {
        return i(MaidSmartConfig.ANGEL_DUEL_ABSORB_LATE_PHASE, 5);
    }

    public static int duelAbsorbIntervalTicks() {
        return i(MaidSmartConfig.ANGEL_DUEL_ABSORB_INTERVAL_TICKS, 200);
    }

    public static boolean shieldBreakEnable() {
        return b(MaidSmartConfig.ANGEL_SHIELD_BREAK_ENABLE, true);
    }

    public static int shieldBreakPhaseMin() {
        return i(MaidSmartConfig.ANGEL_SHIELD_BREAK_PHASE_MIN, 6);
    }

    public static int shieldBreakPhaseMax() {
        return i(MaidSmartConfig.ANGEL_SHIELD_BREAK_PHASE_MAX, 9);
    }

    public static int shieldBreakBlocks() {
        return i(MaidSmartConfig.ANGEL_SHIELD_BREAK_BLOCKS, 100);
    }

    public static int shieldBreakCooldownTicks() {
        return i(MaidSmartConfig.ANGEL_SHIELD_BREAK_COOLDOWN_TICKS, 600);
    }

    public static int unityFinaleTicks() {
        return i(MaidSmartConfig.ANGEL_UNITY_FINALE_TICKS, 1440);
    }





    /** 技能基础伤害 × 技能总倍率 × 全局输出倍率。 */
    public static float skill(float base) {
        return (float) (base * skillDamageMultiplier() * damageMultiplier());
    }

    private static float f(ForgeConfigSpec.DoubleValue value, double fallback) {
        try {
            return value.get().floatValue();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTuning", ignored);
            return (float) fallback;
        }
    }

    private static double d(ForgeConfigSpec.DoubleValue value, double fallback) {
        try {
            return value.get();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTuning", ignored);
            return fallback;
        }
    }

    private static int i(ForgeConfigSpec.IntValue value, int fallback) {
        try {
            return value.get();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTuning", ignored);
            return fallback;
        }
    }

    private static boolean b(ForgeConfigSpec.BooleanValue value, boolean fallback) {
        try {
            return value.get();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTuning", ignored);
            return fallback;
        }
    }
}
