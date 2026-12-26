package com.maidsmart.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.github.tartaricacid.touhoulittlemaid.api.animation.IMagicCastingState;

public final class AngelBossAnimations {
    private static final Map<String, String> SPELL_CLIPS = new HashMap<>();
    private static final Set<String> INSTANT_CLIPS = Set.of(
            "boss_spell_evasion", "boss_spell_acupuncture", "boss_spell_chain_lightning",
            "boss_spell_eldritch_blast", "boss_spell_abyssal_shroud", "boss_spell_planar_sight");

    static {
        SPELL_CLIPS.put("irons_spellbooks:evasion", "boss_spell_evasion");
        SPELL_CLIPS.put("irons_spellbooks:acupuncture", "boss_spell_acupuncture");
        SPELL_CLIPS.put("touhou_little_maid_spell:seven_star_guidance", "boss_spell_seven_star_guidance");
        SPELL_CLIPS.put("irons_spellbooks:starfall", "boss_spell_starfall");
        SPELL_CLIPS.put("irons_spellbooks:thunderstorm", "boss_spell_thunderstorm");
        SPELL_CLIPS.put("irons_spellbooks:chain_lightning", "boss_spell_chain_lightning");
        SPELL_CLIPS.put("irons_spellbooks:telekinesis", "boss_spell_telekinesis");
        SPELL_CLIPS.put("irons_spellbooks:eldritch_blast", "boss_spell_eldritch_blast");
        SPELL_CLIPS.put("irons_spellbooks:sculk_tentacles", "boss_spell_sculk_tentacles");
        SPELL_CLIPS.put("irons_spellbooks:abyssal_shroud", "boss_spell_abyssal_shroud");
        SPELL_CLIPS.put("irons_spellbooks:planar_sight", "boss_spell_planar_sight");
        SPELL_CLIPS.put("irons_spellbooks:sonic_boom", "boss_spell_sonic_boom");
        // R1939：天使圣咏十二式复用现有施法动作片段（按法术气质对应）
        SPELL_CLIPS.put("maid_smart:lotus_bloom", "boss_spell_abyssal_shroud");
        SPELL_CLIPS.put("maid_smart:lens_volley", "boss_spell_chain_lightning");
        SPELL_CLIPS.put("maid_smart:lotus_pillar", "boss_spell_sonic_boom");
        SPELL_CLIPS.put("maid_smart:starlens_rain", "boss_spell_thunderstorm");
        SPELL_CLIPS.put("maid_smart:mirror_orbit", "boss_spell_telekinesis");
        SPELL_CLIPS.put("maid_smart:lens_lance", "boss_spell_acupuncture");
        SPELL_CLIPS.put("maid_smart:star_lotus_verdict", "boss_spell_starfall");
        SPELL_CLIPS.put("maid_smart:lotus_sea", "boss_spell_thunderstorm");
    }

    private AngelBossAnimations() {
    }

    public static String spellClip(IMagicCastingState state) {
        if (state == null) {
            return null;
        }
        Object spellData = call(state, "getCastingSpell");
        String id = spellId(call(spellData, "getSpell"));
        if (id != null) {
            String clip = SPELL_CLIPS.get(id);
            if (clip != null) {
                return clip;
            }
        }
        id = spellId(call(state, "getInstantCastSpellType"));
        return id == null ? null : SPELL_CLIPS.get(id);
    }

    public static boolean instantClip(String clip) {
        return clip != null && INSTANT_CLIPS.contains(clip);
    }

    private static Object call(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelBossAnimations.call", t);
            return null;
        }
    }

    private static String spellId(Object spell) {
        Object id = call(spell, "getSpellId");
        return id == null ? null : id.toString();
    }
}
