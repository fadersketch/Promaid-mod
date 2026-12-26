package com.maidsmart.angel;

import com.maidsmart.combat.AngelSpellSchool;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * R2017：天使圣咏八式的零依赖原生施法入口。
 *
 * <p>万法皆通缺失时，{@link com.maidsmart.combat.MaidSpellCastCompat#castSpell}
 * 不再直接返回 false，而是交给这里挑一个不在冷却的天使圣咏法术，直接调用
 * {@link AngelSpellSchool#castNative} 走同一套伤害/特效/音效结算。铁魔法与万法
 * 皆通都在场时仍走原有法术书链路；这里只在万法皆通不可用时兜底。
 */
public final class AngelNativeSpells {

    /** 施法者 UUID → 法术 id → 下次可施放游戏刻。 */
    private static final Map<UUID, Map<String, Long>> NEXT_CAST = new ConcurrentHashMap<>();
    /** 大招长蓄力期间视为施法中（与法术书链路 isCasting 同口径）。 */
    private static final Map<UUID, Long> BUSY_UNTIL = new ConcurrentHashMap<>();

    private AngelNativeSpells() {
    }

    public static boolean castRandom(ServerLevel server, EntityBulletAngel angel,
                                     LivingEntity target) {
        if (server == null || angel == null || target == null
                || !AngelTuning.spellSchoolEnable()) {
            return false;
        }
        if (angel.isSilenced() || angel.duelAttackPaused()
                || AngelRules.isWitchImmune(target)) {
            return false;
        }
        try {
            long now = server.m_46467_();
            if (now < BUSY_UNTIL.getOrDefault(angel.m_20148_(), 0L)) {
                return false;
            }
            Map<String, Long> cooldowns = NEXT_CAST.computeIfAbsent(
                    angel.m_20148_(), key -> new ConcurrentHashMap<>());
            String[] ids = AngelSpellSchool.spellIds();
            List<String> ready = new ArrayList<>(ids.length);
            for (String id : ids) {
                if (now >= cooldowns.getOrDefault(id, 0L)) {
                    ready.add(id);
                }
            }
            if (ready.isEmpty()) {
                return false;
            }
            String picked = ready.get(ThreadLocalRandom.current().nextInt(ready.size()));
            int level = 5;
            if (!AngelSpellSchool.castNative(server, angel, picked, level, target)) {
                return false;
            }
            int charge = Math.max(0, AngelSpellSchool.castTimeTicks(picked));
            int lock = Math.max(20, charge);
            BUSY_UNTIL.put(angel.m_20148_(), now + lock);
            int cd = Math.max(20, AngelSpellSchool.cooldownTicks(picked));
            cooldowns.put(picked, now + cd);
            PromaidLog.log("法术", "内置原生施法 " + picked + " Lv" + level
                    + "（万法皆通缺失兜底，冷却 " + cd + "t）");
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelNativeSpells.castRandom", t);
            return false;
        }
    }

    public static boolean isCasting(EntityBulletAngel angel) {
        if (angel == null) {
            return false;
        }
        try {
            long now = angel.m_9236_().m_46467_();
            return now < BUSY_UNTIL.getOrDefault(angel.m_20148_(), 0L);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelNativeSpells.isCasting", ignored);
            return false;
        }
    }

    /** R2065：切磋 6~8 段进入时把内置原生施法冷却表全部推入冷却（不再满额开场）。 */
    public static void forceAllOnCooldown(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        try {
            long now = angel.m_9236_().m_46467_();
            Map<String, Long> cooldowns = NEXT_CAST.computeIfAbsent(
                    angel.m_20148_(), key -> new ConcurrentHashMap<>());
            for (String id : AngelSpellSchool.spellIds()) {
                int cd = Math.max(20, AngelSpellSchool.cooldownTicks(id));
                cooldowns.merge(id, now + cd, Math::max);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelNativeSpells.forceAllOnCooldown", ignored);
        }
    }

    public static void clearCasting(UUID caster) {
        if (caster != null) {
            BUSY_UNTIL.remove(caster);
            AngelSpellAnimations.clear(caster);
        }
    }

    public static void clear(UUID caster) {
        if (caster != null) {
            NEXT_CAST.remove(caster);
            BUSY_UNTIL.remove(caster);
            AngelSpellAnimations.clear(caster);
        }
    }

    public static void clearAll() {
        NEXT_CAST.clear();
        BUSY_UNTIL.clear();
        AngelSpellAnimations.clearAll();
    }
}
