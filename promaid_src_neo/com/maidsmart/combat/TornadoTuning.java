package com.maidsmart.combat;

/** R1816：龙卷之护佑的等级数值——纯规则，无 Minecraft 依赖，便于双树契约测试。 */
public final class TornadoTuning {

    /** 1 级持续时间：240 拍（12 秒）。 */
    public static final int BASE_LIFE_TICKS = 240;

    /** 每高 1 级增加的持续时间：60 拍（3 秒）。 */
    public static final int LIFE_TICKS_PER_LEVEL = 60;

    /** 法术书配置的最大等级。 */
    public static final int MAX_SPELL_LEVEL = 5;

    private TornadoTuning() {
    }

    /** 1 级 240 拍（12 秒），每升 1 级 +60 拍（3 秒），5 级 480 拍（24 秒）。 */
    public static int tornadoLifeTicks(int spellLevel) {
        int level = Math.max(1, Math.min(MAX_SPELL_LEVEL, spellLevel));
        return BASE_LIFE_TICKS + (level - 1) * LIFE_TICKS_PER_LEVEL;
    }
}
