package com.maidsmart.compat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 第三方「玩法模式」名单——自带一整套战斗玩法（自己的索敌、自己的位移、自己的出手节奏）的模组任务。
 * 目前五条：傀儡装配"傀儡师"、女仆框架·真正的力量"拔刀剑模式"、战斗动画外模联动"战斗模式"、
 * 权威血量"法术近战 / 法术远程"。
 *
 * 【为什么拉黑】它们对 女仆框架 而言都是攻击类任务，本模组的战斗口径（单兵战术、投弹与轰炸、威胁驱动、
 * 走位独占）会把她们变成突击兵；两套位移机制叠在一起不是"更强"，而是互相抵消——她每 tick 都在重新
 * 权衡怎么接近，只盯着第一个目标不动，怪不过来、路又不好走时彻底卡在原地。
 *
 * 两条口径：① 处在名单里的她，本模组战术与行动全体让位（{@link #isPuppetMode}），只保留"切进去"与
 * "敌人清除后还原"；保命动作不在让位之列。② 只有"傀儡师"自主切换永不切入，其余四条可被切进去，
 * 切进去之后同样全体让位。
 *
 * 检测：UID 硬编码 + 玩家自填 {@code compat.yieldTasks}（支持 {@code some_mod:*} 通配）；没装对应模组时为空。
 */
public final class MaidModeCompat {
    /** 让位名单（UID → 人类可读名）：她处在其中任一条里时本模组战术与行动全体让位 */
    private static final Map<String, String> BLACKLIST = Map.of(
            "modulargolems:summon_golems", "傀儡师（傀儡装配 Modular Golems）",
            "true_power_of_maid:slashblade_attack", "拔刀剑模式（车万女仆：真正的力量）",
            "ef_tlm:fight_mode_task", "战斗模式（史诗战斗联动）",
            "maidspell:spell_combat_melee", "法术近战（万法皆通）",
            "maidspell:spell_combat_far", "法术远程（万法皆通）");

    /** 「自主切换永不切入」的 UID（傀儡师——它不在战斗候选的语义里）；其余四条
     *  允许被自主参战与 LLM 自主切换切进去，切进去之后同样全体让位 */
    private static final java.util.Set<String> NO_AUTO = java.util.Set.of("modulargolems:summon_golems");

    /** 玩家自填名单的缓存（键 = 配置表内容；面板/toml 一改就自动重建，不需要失效逻辑） */
    private static volatile List<? extends String> cachedRaw = null;
    private static volatile List<String[]> cachedExtra = List.of();

    /** 让位状态（女仆 → 当前让她让位的模式名）：只在**进出名单**那一拍写一行日志，不刷屏 */
    private static final Map<UUID, String> YIELDED = new HashMap<>();

    private MaidModeCompat() {
    }

    /** 总开关（兼容段；默认开） */
    public static boolean enabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMPAT_PUPPET_BLACKLIST.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidModeCompat", ignored);
            return true;
        }
    }

    /**
     * 玩家自填的让位名单：一行一条，{@code uid} 或 {@code uid=显示名}；UID 以 {@code :*} 结尾时按
     * **命名空间前缀**匹配（例如 {@code 权威血量模组:*} 表示权威血量的全部任务）。
     * 缓存键是配置表本身的内容，改一次重建一次。
     */
    private static List<String[]> extra() {
        List<? extends String> raw;
        try {
            raw = com.maidsmart.config.MaidSmartConfig.COMPAT_YIELD_TASKS.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidModeCompat", ignored);
            return List.of(); // 配置还没建好（极早期调用）：按空表处理
        }
        if (raw != null && raw.equals(cachedRaw)) {
            return cachedExtra;
        }
        List<String[]> out = new ArrayList<>();
        if (raw != null) {
            for (String line : raw) {
                if (line == null) {
                    continue;
                }
                for (String part : line.split("[,，、\\n]")) {
                    String entry = part.trim();
                    if (entry.isEmpty()) {
                        continue;
                    }
                    String uid = entry;
                    String name = null;
                    int eq = entry.indexOf('=');
                    if (eq > 0 && eq < entry.length() - 1) {
                        uid = entry.substring(0, eq).trim();
                        name = entry.substring(eq + 1).trim();
                    }
                    if (!uid.contains(":")) {
                        continue; // 不带命名空间：对不上任何任务，忽略
                    }
                    out.add(new String[]{uid, name == null || name.isEmpty() ? uid : name});
                }
            }
        }
        cachedRaw = raw;
        cachedExtra = out;
        return out;
    }

    /** 自填名单命中了吗：返回人类可读名，没命中返回 null */
    private static String matchExtra(String uid) {
        if (uid == null || uid.isEmpty()) {
            return null;
        }
        for (String[] e : extra()) {
            String key = e[0];
            if (key.endsWith(":*")) {
                // 命名空间通配：权威血量模组:* 命中 权威血量模组:spell_combat_melee
                String ns = key.substring(0, key.length() - 1);
                if (uid.startsWith(ns)) {
                    return e[1];
                }
            } else if (key.equals(uid)) {
                return e[1];
            }
        }
        return null;
    }

    /** UID 是否在让位名单里（内置五条 + 自填）；命中返回人类可读名，否则 null */
    public static String yieldNameOf(String uid) {
        if (uid == null || uid.isEmpty()) {
            return null;
        }
        String builtin = BLACKLIST.get(uid);
        return builtin != null ? builtin : matchExtra(uid);
    }

    /** 该 UID 是否禁止自主切入（名单里只有傀儡师；LLM 工具闸与候选池过滤用） */
    public static boolean isBlacklistedUid(String uid) {
        return uid != null && NO_AUTO.contains(uid);
    }

    /** 该任务是否禁止自主切入（只有傀儡师；自主切换/候选池过滤用；null 安全） */
    public static boolean isBlacklisted(IMaidTask task) {
        if (!enabled() || task == null) {
            return false;
        }
        try {
            return isBlacklistedUid(String.valueOf(task.getUid()));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidModeCompat", ignored);
            return false;
        }
    }

    /** 黑名单条目的人类可读名（给 LLM 工具回话时说清楚理由） */
    public static String descriptionOf(IMaidTask task) {
        try {
            String name = task == null ? null : yieldNameOf(String.valueOf(task.getUid()));
            return name == null ? "第三方玩法模式" : name;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidModeCompat", ignored);
            return "第三方玩法模式";
        }
    }

    /** 黑名单 UID 的人类可读名（LLM 工具回话用；非黑名单返回兜底文案） */
    public static String descriptionOfUid(String uid) {
        String name = yieldNameOf(uid);
        return name == null ? "第三方玩法模式" : name;
    }

    /**
     * 她当前是不是正处在让位名单的模式里（内置五条 + 玩家自填）。是的话本模组的
     * 战术与行动全体让位，只保留那个模组自己的玩法（不管谁切进去的，见类注释口径 ①）。
     * <p>
     * 进出名单各留一行日志（分类「兼容让位」），下次"她怎么突然不打了 / 不走了"能直接对上号。
     */
    public static boolean isPuppetMode(EntityMaid maid) {
        if (!enabled() || maid == null) {
            YIELDED.remove(maid.getUUID());
            return false;
        }
        try {
            IMaidTask t = maid.getTask();
            String uid = t == null ? null : String.valueOf(t.getUid());
            String name = yieldNameOf(uid);
            if (name == null) {
                if (YIELDED.remove(maid.getUUID()) != null && !maid.level().isClientSide()) {
                    com.maidsmart.tool.PromaidLog.log("兼容让位",
                            com.maidsmart.tool.PromaidLog.nameOf(maid)
                                    + " 离开第三方玩法模式 → 本模组战术恢复");
                }
                return false;
            }
            if (YIELDED.put(maid.getUUID(), name) == null && !maid.level().isClientSide()) {
                com.maidsmart.tool.PromaidLog.log("兼容让位",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " 在「" + name
                                + "」里 → 本模组战术全体让位（走位/索敌/举盾/换装/排班都停手，"
                                + "只留那个模组自己的玩法；保命动作不受影响）");
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidModeCompat", ignored);
            return false;
        }
    }

    /** 战术闸的语义化别名（与 {@link #isPuppetMode} 同义） */
    public static boolean isSuspended(EntityMaid maid) {
        return isPuppetMode(maid);
    }

    /** 清场（女仆移除 / 服务器停止）：别让静态表拖着女仆对象 */
    public static void forget(UUID maidId) {
        if (maidId != null) {
            YIELDED.remove(maidId);
        }
    }

    public static void clearAll() {
        YIELDED.clear();
    }

    /** 内置 + 自填的条目数（诊断/文档用） */
    public static int size() {
        return BLACKLIST.size() + extra().size();
    }

    /** 面板显示用的一整串（自填名单；空表 = "（空）"） */
    public static String prettyExtra() {
        StringBuilder sb = new StringBuilder();
        for (String[] e : extra()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(e[0]);
            if (!e[0].equals(e[1])) {
                sb.append('=').append(e[1]);
            }
        }
        return sb.toString();
    }

    /**
     * 面板输入的一整串 → 规范表项；任一行非法返回 null（整串拒收，保留旧值）。
     * 合法 = 带命名空间（{@code a:b} 或 {@code a:*}）。
     */
    public static List<String> normalizeExtra(String text) {
        if (text == null || text.isBlank()) {
            return new ArrayList<>(); // 留空 = 清空自填名单（只剩内置五条）
        }
        List<String> out = new ArrayList<>();
        for (String part : text.split("[,，、\\n]")) {
            String piece = part.trim();
            if (piece.isEmpty()) {
                continue;
            }
            String uid = piece;
            String name = null;
            int eq = piece.indexOf('=');
            if (eq > 0 && eq < piece.length() - 1) {
                uid = piece.substring(0, eq).trim();
                name = piece.substring(eq + 1).trim();
            }
            if (!uid.contains(":") || uid.isEmpty()) {
                return null;
            }
            String norm = name == null || name.isEmpty() ? uid : uid + "=" + name;
            if (!out.contains(norm)) {
                out.add(norm);
            }
        }
        return out;
    }
}
