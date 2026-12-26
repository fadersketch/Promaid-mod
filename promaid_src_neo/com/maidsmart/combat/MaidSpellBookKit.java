package com.maidsmart.combat;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * R1364：把法术铭刻进法术书（法术外模 API，反射，软依赖）。
 *
 * <p>后段空袭的施法层靠 {@link MaidSpellCastCompat#castSpell} 随机挑书里的法术；空白的
 * netherite_spell_book 一条法术都没有，实机表现就是「只会拿枪」。这里按需求方给的十二式
 * 逐条写入：末影闪避 5 / 猩红刺狱 10 / 七星引路 10 / 星海落瀑 10 / 雷暴 8 / 连锁闪电 10 /
 * 念力 5 / 邪术冲击波 5 / 幽匿之触 4 / 深渊庇佑 3 / 位面视觉 3 / 音爆 3（末段之书 12 格正好）。
 *
 * <p>「七星引路」是权威血量注册进法术外模法术表的 女仆框架_spell:seven_star_guidance，
 * 所以一律用完整 id，不能只拼 法术外模: 前缀。写法照法术外模自己：getOrCreate →
 * mutableCopy → addSpell(spell, level, locked) → toImmutable → set；书格满了 addSpell 返回
 * false，跳过即可。两树 API 同名同签名（3.16.3），整套反射，不硬依赖。
 */
public final class MaidSpellBookKit {

    /**
     * R1939：天使圣咏十二式（完整 id；等级见 {@link #ANGELIC_LEVELS}）。
     * 旧版借用的十二式保留为关闭「天使圣咏流派」开关时的回退表。
     */
    public static final String[] ANGELIC_SPELLS = {
            "maid_smart:lotus_bloom",
            "maid_smart:lens_volley",
            "maid_smart:lotus_pillar",
            "maid_smart:starlens_rain",
            "maid_smart:mirror_orbit",
            "maid_smart:lens_lance",
            "maid_smart:star_lotus_verdict",
            "maid_smart:lotus_sea"
    };

    /** 与 {@link #ANGELIC_SPELLS} 一一对应的铭刻等级 */
    public static final int[] ANGELIC_LEVELS = {5, 5, 5, 5, 5, 5, 5, 5};

    public static final String[] LEGACY_SPELLS = {
            "irons_spellbooks:evasion",
            "irons_spellbooks:acupuncture",
            "touhou_little_maid_spell:seven_star_guidance",
            "irons_spellbooks:starfall",
            "irons_spellbooks:thunderstorm",
            "irons_spellbooks:chain_lightning",
            "irons_spellbooks:telekinesis",
            "irons_spellbooks:eldritch_blast",
            "irons_spellbooks:sculk_tentacles",
            "irons_spellbooks:abyssal_shroud",
            "irons_spellbooks:planar_sight",
            "irons_spellbooks:sonic_boom"
    };

    public static final int[] LEGACY_LEVELS = {5, 10, 10, 10, 8, 10, 5, 5, 4, 3, 3, 3};

    /** 后段空袭的十二式（完整 id；等级见 {@link #LATE_LEVELS}，一一对应） */
    public static final String[] LATE_SPELLS = ANGELIC_SPELLS;

    /** 与 {@link #LATE_SPELLS} 一一对应的铭刻等级 */
    public static final int[] LATE_LEVELS = ANGELIC_LEVELS;

    private MaidSpellBookKit() {
    }

    /**
     * 给法术书写入后段该有的十二式。
     *
     * @return 实际写入的条数；没装法术外模 / 反射失败 / 空书返回 0
     */
    public static int inscribe(ItemStack book, int phase) {
        if (book == null || book.isEmpty() || phase < 7) {
            return 0;
        }
        try {
            Class<?> cContainer = Class.forName("io.redspace.ironsspellbooks.api.spells.ISpellContainer");
            Object container = cContainer.getMethod("getOrCreate", ItemStack.class).invoke(null, book);
            if (container == null) {
                return 0;
            }
            Object mutable = container.getClass().getMethod("mutableCopy").invoke(container);
            if (mutable == null) {
                return 0;
            }
            Class<?> cSpell = Class.forName("io.redspace.ironsspellbooks.api.spells.AbstractSpell");
            Class<?> cMutable = Class.forName("io.redspace.ironsspellbooks.api.spells.ISpellContainerMutable");
            java.lang.reflect.Method addSpell = cMutable.getMethod("addSpell", cSpell, int.class, boolean.class);
            Class<?> cRegistry = Class.forName("io.redspace.ironsspellbooks.api.registry.SpellRegistry");
            java.lang.reflect.Method getSpell = cRegistry.getMethod("getSpell", ResourceLocation.class);
            java.lang.reflect.Method getSpellId = cSpell.getMethod("getSpellId");
            boolean angelic = com.maidsmart.angel.AngelTuning.spellSchoolEnable();
            String[] ids = angelic ? ANGELIC_SPELLS : LEGACY_SPELLS;
            int[] levels = angelic ? ANGELIC_LEVELS : LEGACY_LEVELS;
            int added = 0;
            int count = Math.min(ids.length, levels.length);
            for (int i = 0; i < count; i++) {
                String id = ids[i];
                Object spell = getSpell.invoke(null, ResourceLocation.parse(id));
                if (spell == null) {
                    continue;
                }
                // 未知 id 不会返回 null，而是共享的 noneSpell——必须比对完整 id
                if (!id.equals(getSpellId.invoke(spell))) {
                    continue;
                }
                if (Boolean.TRUE.equals(addSpell.invoke(mutable, spell, levels[i], false))) {
                    added++;
                }
            }
            Object immutable = cMutable.getMethod("toImmutable").invoke(mutable);
            cContainer.getMethod("set", ItemStack.class, cContainer).invoke(null, book, immutable);
            return added;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellBookKit", t);
            return 0;
        }
    }
}
