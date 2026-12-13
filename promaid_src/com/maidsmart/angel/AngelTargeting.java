package com.maidsmart.angel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;

/**
 * 枪弹天使的索敌（R1383 起，R1388 定稿）：口径照女仆那一套（发现 64 = FOLLOW_RANGE /
 * 维持 192 / 每 0.5 秒扫一次）。
 * <p>① 敌人 = 原版 {@link Enemy}、**打过她的人**（30 秒）、或本场切磋的挑战者一方；
 * 玩家阵营只在三次右击触发的那一场进名单，Teto / Khragg 永不是目标。
 * <p>② 不读 女仆框架 的 home 活动范围（女仆的 isWithinHomeRange 只有几十格，追出去就丢）。
 * <p>③ 换段时把触发者记进 {@code phaseTarget}，目标丢了先回落她再重新扫。
 */
public final class AngelTargeting {

    /** 新锁定半径（格）——R1388 与女仆同一档：女仆框架 的 FOLLOW_RANGE 默认 64 */
    public static final double DISCOVER = 64.0D;
    private static final double DISCOVER_SQR = DISCOVER * DISCOVER;
    /** 新锁定限频（拍）= 0.5 秒，与女仆索敌同档 */
    private static final int SCAN_GAP = 10;

    private static final Map<UUID, Integer> NEXT_SCAN = new ConcurrentHashMap<>();
    /** R1561：击杀过玩家的生物（UUID）——只要还活着就无条件进她的名单 */
    private static final java.util.Set<UUID> PLAYER_KILLERS = ConcurrentHashMap.newKeySet();
    private static final String TAG_PLAYER_KILLER = "PromaidPlayerKiller";

    private AngelTargeting() {
    }

    /** R1561：记下这个生物击杀过玩家；写进它的持久数据，重启后还在。 */
    public static void notePlayerKiller(LivingEntity killer) {
        PLAYER_KILLERS.add(killer.m_20148_());
        ((Entity) killer).getPersistentData().m_128379_(TAG_PLAYER_KILLER, true);
    }

    /** R1561：读档时把持久标记补回内存表（由实体入世界钩子调用）。 */
    static void restorePlayerKiller(LivingEntity entity) {
        if (((Entity) entity).getPersistentData().m_128471_(TAG_PLAYER_KILLER)) {
            PLAYER_KILLERS.add(entity.m_20148_());
        }
    }

    /** 这一只能不能继续当目标（活着 / 同维度 / 仍是敌人 / 被定住 / 在维持半径内） */
    public static boolean keepable(EntityBulletAngel angel, LivingEntity target) {
        if (target == null || !target.m_6084_() || target.m_9236_() != angel.m_9236_()) {
            return false;
        }
        if (AngelHatmod.isSpared(target) || !hostile(angel, target)) {
            return false;
        }
        // R1602：领域只留渲染与音乐——索敌恢复旧口径（维持半径），不再当牢笼
        return angel.m_20280_(target) <= limitSqr(angel);
    }

    /** R1589：战斗段按段位的领域半径，0 态按女仆的发现半径。 */
    private static double limitSqr(EntityBulletAngel angel) {
        int phase = angel.getPhase().index();
        double r = phase > 0 ? EntityBulletAngel.arenaRadius(phase) : DISCOVER;
        return r * r;
    }

    /**
     * 敌人判据：敌对生物、**打过她的人**，或本场切磋的对手（挑战者 / 挑战者名下单位）。
     * <p>玩家阵营（有主的单位）绝不主动接（R1384：玩家召唤的敌对 Boss 曾被锁上 → 整场冻住）。
     * <p>R1388：0 态与非玩家触发里，任何对她造成过实伤害的生物都算敌人
     * （{@link EntityBulletAngel#isThreat}，30 秒）；没打过她的玩家阵营照旧被挡掉。
     */
    public static boolean hostile(EntityBulletAngel angel, LivingEntity target) {
        if (target == null || target == angel || AngelHatmod.isSpared(target) || target.m_5833_()) {
            return false;
        }
        // R1821：切磋里的无敌单位（替身地藏等）不索敌——不浪费输出，也不被它拖住
        if (angel.isPlayerDuel() && AngelRules.isDuelInvincible(target)) {
            return false;
        }
        // R1713：切磋期间创造模式玩家当作空气——不索敌、也不接管锁敌（切回生存立刻恢复）
        if (angel.isPlayerDuel() && target instanceof net.minecraft.world.entity.player.Player p
                && p.m_7500_()) {
            return false;
        }
        // R1692：非切磋场次对玩家阵营绝对免战——玩家与玩家名下的女仆/宠物/召唤物
        // 即使在威胁表里，也永远不进索敌名单。
        if (!angel.isPlayerDuel() && EntityBulletAngel.isPlayerSide(target)) {
            return false;
        }
        // R1528：权威血量 Boss 本体不进索敌——她不主动招惹这位
        if (isStarWitch(target)) {
            return false;
        }
        // R1544：恐怖生物走「定住 + 台词」链路，不进入普通索敌
        if (isHorrorMob(target)) {
            return false;
        }
        // R1644：家具类物品实体不是敌人——切磋里它们在挑战者名下，别锁。
        if (isFurnitureEntity(target)) {
            return false;
        }
        // R1644：弓弩组的隐形骷髅（浮游炮）是自己人，不进任何索敌名单。
        if (((Entity) target).getPersistentData().m_128471_("PromaidAngelFunnel")) {
            return false;
        }
        // R1521：已经被她定住 / 留一血的友方永远不是目标——威胁表会把她重新捡回来，
        // 表现为「锁住友方后追着打不动的人」，玩家反而从索敌里消失。
        if (angel.isSpentTarget(target)) {
            return false;
        }
        // R1498：天使之间永远不互相索敌——其它天使、幻影、友方天使都不算目标
        if (target instanceof EntityBulletAngel) {
            return false;
        }
        if (angel.isBattleTarget(target)) {
            return true;
        }
        // R1389：打了我的人优先于「玩家阵营不接」——反叛女仆 / 被策反的单位有主也一样算
        if (angel.isThreat(target)) {
            return true;
        }
        // R1543：附属标记的叛军 / 暴动女仆即使还挂着主人，也不能再按玩家阵营放过
        if (isRebelMaid(target)) {
            return true;
        }
        // R1561：击杀过玩家的生物无条件算敌人（挂着主人也一样）
        if (PLAYER_KILLERS.contains(target.m_20148_())) {
            return true;
        }
        if (EntityBulletAngel.isPlayerSide(target)) {
            return false;
        }
        return target instanceof Enemy;
    }

    /** 现在该打谁：柱子 → 打我的人 → 玩家 → 维持 → 阶段目标 → 限频新扫；都没有返回 null */
    public static LivingEntity resolve(EntityBulletAngel angel) {
        // R1798：格挡奖励停手窗口仍然照常索敌/维持目标——只停攻击，不停移动与找目标。
        // R1713：切磋里挑战者永远是第一优先——她正打着别人，一发现玩家就立刻改锁；
        // 创造 / 旁观玩家在 hostile 里已经被判成空气，duelTarget 对他们只给替补单位。
        if (angel.isPlayerDuel() && AngelRules.duelProtectionFor(angel)) {
            LivingEntity duelFirst = angel.duelTarget();
            if (duelFirst instanceof net.minecraft.world.entity.player.Player
                    && keepable(angel, duelFirst)) {
                record(angel, duelFirst);
                write(angel, duelFirst);
                return duelFirst;
            }
        }
        // R1454：真的打过她的人（复仇女仆 / 反叛女仆）优先——否则玩家挑战场次里
        // 本体永远锁挑战者，只有龙卷风在还手，观感割裂
        LivingEntity threat = angel.nearestThreat(limitSqr(angel));
        if (keepable(angel, threat)) {
            record(angel, threat);
            write(angel, threat);
            return threat;
        }
        // R1457：野生的敌对女仆（Love & Loathe 的复仇女仆：女仆基类 + Enemy）优先于
        // 挑战者。否则玩家一开打，她永远只盯着玩家，复仇女仆贴脸也不还手。
        LivingEntity foeMaid = AngelHatmod.nearest(angel, DISCOVER, AngelTargeting::isHostileMaid);
        if (keepable(angel, foeMaid)) {
            record(angel, foeMaid);
            write(angel, foeMaid);
            return foeMaid;
        }
        // R1388：玩家挑战这一场里玩家优先级最高——他在维持半径内就先打他
        LivingEntity duel = angel.duelTarget();
        if (keepable(angel, duel)) {
            record(angel, duel);
            write(angel, duel);
            return duel;
        }
        LivingEntity current = angel.m_5448_();
        if (keepable(angel, current)) {
            record(angel, current);
            // R1785：原版 StopAttackingIfTargetInvalid 只擦脑内 ATTACK_TARGET、不清
            // Mob.getTarget；维持分支若只 record 不回写，行为层会读到空目标而站桩。
            // 每 10 拍的这次对齐必须把两份状态一起写回。
            write(angel, current);
            return current;
        }
        LivingEntity phase = angel.phaseTarget();
        if (keepable(angel, phase)) {
            write(angel, phase);
            return phase;
        }
        LivingEntity found = scan(angel);
        // R1394：旧目标已经维持不住、又找不到新的——必须清掉，否则 brain 会抱着一个
        // 空目标站桩（实机就是「二阶段丢了锁，挨打也不动」）
        if (found == null && current != null) {
            clear(angel);
        }
        return found;
    }

    /** R1394：立刻允许下一次扫描（脱目标 / 挨打时用，不等 0.5 秒节流） */
    public static void hurry(EntityBulletAngel angel) {
        NEXT_SCAN.remove(angel.m_20148_());
    }

    /** 只做一次新锁定扫描（0 态主动开战用；结果不落 phaseTarget） */
    public static LivingEntity discover(EntityBulletAngel angel) {
        return scan(angel);
    }

    /** R1457：野生的敌对女仆——复仇女仆（Love & Loathe）是 女仆基类 且 implements Enemy。 */
    public static boolean isHostileMaid(Entity entity) {
        return entity instanceof EntityMaid
                && (entity instanceof Enemy || isRebelMaid(entity));
    }

    /**
     * R1543：女仆附属的叛军 / 暴动单位——仍是女仆基类，但用持久化标记表明敌对，
     * 不一定实现 Enemy；旧判据只认 Enemy，于是被当成友方女仆放过。
     * <p>R1626：md_* 附属写的是 **Int**（putInt/getInt，javap 实证），旧版误用
     * getShort 恒读 0，整条判据从来没生效过；自由女仆（md_farmed）也纳入——
     * 附属的「有主女仆打姐妹」闸吞天使伤害，必须当成可攻击目标 + 免伤豁免。
     */
    public static boolean isRebelMaid(Entity entity) {
        if (!(entity instanceof EntityMaid)) {
            return false;
        }
        CompoundTag tag = entity.getPersistentData();
        return tag.m_128451_("md_army") == 1
                || tag.m_128451_("md_riot") == 1
                || tag.m_128451_("md_farmed") == 1
                // R1642：附属自己的「自由女仆」是 md_farmed || md_wild_born，只认一半
                // 会让野生自由女仆时打时不打（索敌与 R1626 的免伤豁免都只认这个判据）。
                || tag.m_128451_("md_wild_born") == 1;
    }

    /** R1528：权威血量 Boss 的本体（判类名，跨版本注册名也不怕）。R1841：与 AngelHatmod 同源。 */
    public static boolean isStarWitch(Entity entity) {
        return AngelHatmod.isStarWitch(entity);
    }

    /**
     * R1615：「天使魔女决斗补丁」（angel_witch_duel）在不在——在就由补丁接管两人的关系，
     * 我们的星之魔女白名单让位（补丁自己决定什么时候真打）。
     */
    private static Boolean DUEL_PATCH;

    public static boolean duelPatchLoaded() {
        if (DUEL_PATCH == null) {
            try {
                DUEL_PATCH = net.minecraftforge.fml.ModList.get().isLoaded("angel_witch_duel");
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelTargeting.duelPatch", ignored);
                DUEL_PATCH = Boolean.FALSE;
            }
        }
        return DUEL_PATCH;
    }

    /** R1544：幽灵 / 窥视者这类恐怖生物——按类名识别，不依赖外部类加载。 */
    public static boolean isHorrorMob(Entity entity) {
        if (entity == null) {
            return false;
        }
        String name = entity.getClass().getSimpleName();
        return name.contains("KitsuneGhost") || name.contains("KitsuneWatcher")
                || name.contains("GhostEntity");
    }

    /**
     * R1644：扫帚 / 椅子 / 箱子这类「物品实体」不是战斗单位——它们挂在挑战者名下，
     * 切磋判据会把它们当挑战者阵营锁上，实战就是天使追着家具打。
     */
    public static boolean isFurnitureEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity instanceof com.github.tartaricacid.touhoulittlemaid.entity.item.AbstractEntityFromItem) {
            return true;
        }
        String name = entity.getClass().getSimpleName();
        return name.contains("Cushion") || name.contains("SeatEntity");
    }

    /** 刚进这一段时把触发它的敌人记下来 */
    public static void record(EntityBulletAngel angel, LivingEntity target) {
        if (target != null && target.m_6084_() && target != angel && !AngelHatmod.isSpared(target)) {
            angel.setPhaseTarget(target);
        }
    }

    /** 把目标写回她自己（brain 的两个记忆一起写，行为层与注视层都跟上） */
    public static void write(EntityBulletAngel angel, LivingEntity target) {
        angel.setTargetInternal(target);
        try {
            angel.m_6274_().m_21886_(MemoryModuleType.f_26372_,
                    java.util.Optional.of(target));
            angel.m_6274_().m_21886_(MemoryModuleType.f_26371_,
                    java.util.Optional.of(new EntityTracker(target, true)));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTargeting", ignored);
        }
    }

    /** 清掉目标（含 brain） */
    public static void clear(EntityBulletAngel angel) {
        angel.setTargetInternal(null);
        angel.m_6703_(null);
        try {
            angel.m_6274_().m_21936_(MemoryModuleType.f_26372_);
            angel.m_6274_().m_21936_(MemoryModuleType.f_26371_);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelTargeting", ignored);
        }
        angel.m_21573_().m_26573_();
    }

    private static LivingEntity scan(EntityBulletAngel angel) {
        UUID id = angel.m_20148_();
        int now = angel.f_19797_;
        Integer next = NEXT_SCAN.get(id);
        if (next != null && now < next) {
            return null;
        }
        NEXT_SCAN.put(id, now + SCAN_GAP);
        // R1394：战斗段按「维持半径」扫（外模 Boss会传送，64 格太窄）；0 态仍按女仆的发现半径
        boolean combat = angel.getPhase().combat();
        double range = combat
                ? EntityBulletAngel.arenaRadius(angel.getPhase().index()) : DISCOVER;
        AABB box = angel.m_20191_().m_82400_(range);
        LivingEntity best = null;
        double bestSqr = range * range;
        for (LivingEntity candidate : angel.m_9236_().m_6443_(LivingEntity.class, box, c -> true)) {
            if (!keepable(angel, candidate)) {
                continue;
            }
            // 新锁定要过视线门（隔墙不出手）；但「打过她的人」不看视线——
            // 隔着柱子/雾也要追过去，否则又是站着挨打
            boolean known = angel.isThreat(candidate);
            if (!known && !com.maidsmart.combat.SelfPreservationBehavior.hasSight(angel, candidate)) {
                continue;
            }
            double sqr = angel.m_20280_(candidate);
            if (sqr <= bestSqr) {
                bestSqr = sqr;
                best = candidate;
            }
        }
        if (best != null) {
            write(angel, best);
        }
        return best;
    }

    /** 她死了 / 回 0 态时清掉扫描节流表，避免 UUID 表无限长 */
    public static void forget(UUID id) {
        NEXT_SCAN.remove(id);
    }

    /** 供调试日志用：是不是 {@link Mob}（几乎是，但别在日志里抛 ClassCast） */
    public static boolean isMob(LivingEntity entity) {
        return entity instanceof Mob;
    }
}
