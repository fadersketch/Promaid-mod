package com.maidsmart.follow;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.command.MaidResyncCommand;
import com.maidsmart.schedule.RemoteTrackBridge;
import com.maidsmart.tool.PromaidLog;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 【早期内部七百九十九·issue #36 根因重定位】远距离传送后「女仆在服务端活着、客户端却没有她」的
 * 真正机制，**不是**追踪关系（{@code seenBy}）掉了，而是**客户端插值被冻住**。
 * ── 报告
 * 「经过远距离传送（同维度内）后，文本里说女仆传送到身边了，但看不见……怪物会被攻击、
 * 也会有搭路方块在身边放置，唯一的问题是看不见女仆，无法对其进行右键点击操作。」（MingDeee）
 */
public final class MaidTeleportRebuild {

    /** 位置基线跳变超过这个幅度（格）= 一次传送。上游默认 64：正常高速移动约 1.5 格/tick，留足余量。 */
    public static final double REBUILD_DISTANCE = 64.0D;

    /** 延迟补包的延迟（tick）：等传送真正生效后再重建，生成包才会带玩家身边的新坐标。 */
    public static final int DEFERRED_DELAY_TICKS = 20;

    /** 同一只女仆两次重建之间的最小间隔（tick）：挡"每 tick 重建一次"的风暴。 */
    public static final int COOLDOWN_TICKS = 40;

    /** 传送嗅探点（{@code Entity.moveTo} 大跳变）打下的标记，key = 实体网络 id。 */
    private static final Set<Integer> MARKED = ConcurrentHashMap.newKeySet();

    /** 延迟补包队列：女仆 UUID → 到期 gameTime。 */
    private static final java.util.Map<UUID, Long> DEFERRED = new ConcurrentHashMap<>();

    /**
     * 【R1264】平台搬运判定：同一只女仆在这么短的窗口里再次出现大跳变，说明她不是被传送，
     * 而是**脚下那块东西在动**（Sable / 机械动力航空学的子关卡每 tick 把她从 plot 坐标系
     * 踢回世界坐标系，位移是两套坐标系的间距）。这种情况下重建客户端实体只会在她身上
     * 每 2 秒删一次再生成一次 —— 玩家看到的就是"来回偏移 + 模型延迟"。
     * <p>窗口取 45 tick（比重建冷却的 40 tick 略宽）：平台上的大跳变可能是每 tick 一次，
     * 也可能只在基线被重置后每 40 tick 冒一次，两种节奏都要能判成"搬运"。
     */
    private static final int CARRY_WINDOW_TICKS = 45;

    /** 连续搬运的静默期：判成搬运后这么多 tick 内一律不重建（平台停了也先等一会儿）。 */
    private static final int CARRY_SUPPRESS_TICKS = 200;

    /** 女仆 UUID → 上一次大跳变的 gameTime。 */
    private static final java.util.Map<UUID, Long> LAST_JUMP = new ConcurrentHashMap<>();

    /** 女仆 UUID → 搬运豁免截止的 gameTime。 */
    private static final java.util.Map<UUID, Long> CARRY_UNTIL = new ConcurrentHashMap<>();

    /** 冷却表：女仆 UUID → 上次重建的 gameTime。 */
    private static final java.util.Map<UUID, Long> LAST_REBUILD = new ConcurrentHashMap<>();

    /** Sable 子关卡豁免的反射句柄：只解析一次，别每 tick 再 Class.forName/getMethod（TD-15）。 */
    private static volatile boolean sableInited = false;
    private static volatile Object sableHelper = null;
    private static volatile java.lang.reflect.Method mSableGetContaining = null;

    private MaidTeleportRebuild() {
    }

    // ─────────────────────────── 标记 / 冷却（mixin 调用） ───────────────────────────

    /** {@code Entity.moveTo} 大跳变时打标记（"她被真正传送过"的凭证）。 */
    public static void mark(int entityId) {
        if (MARKED.size() > 4096) {
            MARKED.clear();
        }
        MARKED.add(entityId);
    }

    /** 取走标记；返回 true = 这个实体被远距离挪动过。 */
    public static boolean consume(int entityId) {
        return MARKED.remove(entityId);
    }

    /** 把标记原样还回去（冷却跳过时用：它是凭证，冷却结束了还得靠它）。 */
    public static void restoreMark(int entityId) {
        mark(entityId);
    }

    public static boolean coolingDown(EntityMaid maid, long now) {
        Long last = LAST_REBUILD.get(maid.getUUID());
        return last != null && now - last < COOLDOWN_TICKS;
    }

    public static void markRebuilt(EntityMaid maid, long now) {
        if (LAST_REBUILD.size() > 4096) {
            LAST_REBUILD.clear();
        }
        LAST_REBUILD.put(maid.getUUID(), now);
    }

    // ─────────────────────────── 延迟补包队列 ───────────────────────────

    /** 由 {@code ServerEntityRebuildMixin} 在检测到大跳变时登记；由 pump 到点执行。 */
    public static void schedule(EntityMaid maid) {
        try {
            long now = maid.level().getGameTime();
            Long existing = DEFERRED.get(maid.getUUID());
            if (existing != null && existing > now) {
                return; // 已经排了一个更晚的，别插队
            }
            if (DEFERRED.size() > 256) {
                DEFERRED.clear();
            }
            DEFERRED.put(maid.getUUID(), now + DEFERRED_DELAY_TICKS);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
        }
    }

    /**
     * 延迟补包的执行口（由 {@code ChunkMapRemotePumpMixin} 在 {@code ChunkMap.tick} 尾巴上每 tick
     * 调一次——那个注入点本来就在扫 {@code entityMap}，这里顺手把到期的补包做掉，空队列零成本）。
     * <p>收件人必须**正在追踪她**（{@code seenBy} 里有他）。补包走的是裸包序列，
     * 服务端不会因此登记追踪关系：给一个没在追踪她的客户端补包，只会在他的客户端上凭空造出一个
     * 服务端再也不管的幽灵实体。判定直接借 {@code entityMap} 里的 {@link RemoteTrackBridge}
     * （编译期核对过），不写反射。
     */
    public static void pump(ServerLevel level, Int2ObjectMap<Object> entityMap) {
        if (DEFERRED.isEmpty()) {
            return;
        }
        try {
            long now = level.getGameTime();
            java.util.Iterator<java.util.Map.Entry<UUID, Long>> it = DEFERRED.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<UUID, Long> e = it.next();
                if (now < e.getValue()) {
                    continue;
                }
                it.remove();
                Entity en = level.getEntity(e.getKey());
                if (!(en instanceof EntityMaid maid) || !maid.isAlive() || maid.isRemoved()) {
                    continue;
                }
                // 她的界面开着时不重建（删+生成会让 女仆框架 容器槽位抓着一只已删实体）——与既有多条链路同口径
                if (maid.guiOpening) {
                    schedule(maid);
                    continue;
                }
                Object tracked = entityMap.get(maid.getId());
                if (!(tracked instanceof RemoteTrackBridge bridge)) {
                    continue; // 她不在追踪表里：没有任何人追踪她，谁都别发
                }
                int sent = 0;
                for (ServerPlayer player : level.players()) {
                    if (player.level() != level || player.isRemoved()) {
                        continue;
                    }
                    if (!bridge.promaid$isPaired(player)) {
                        continue; // 没在追踪她的客户端：补包只会造幽灵实体
                    }
                    try {
                        MaidResyncCommand.resyncToViewer(player, maid);
                        sent++;
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
                    }
                }
                if (sent > 0) {
                    PromaidLog.log("重同步", PromaidLog.nameOf(maid)
                            + " 传送后延迟重建客户端实体（删+生成，治「客户端插值冻在未加载区块 → 看不见她」）："
                            + sent + " 个客户端");
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
        }
    }

    // ─────────────────────────── 立即重建的收件人判定 ───────────────────────────

    /**
     * 立即重建（{@code sendChanges} 那一枪）该不该配这个玩家。
     *
     * <p>用的是原版 {@code TrackedEntity.updatePlayer} 的同一口径**减去** 1.21.1 多出来的那道
     * {@code isChunkTracked} 门——那道门正是本 bug 的成因之一（传送落点区块客户端还没收到，
     * 原版因此把她从 {@code seenBy} 拆掉、发 {@code RemoveEntities}），所以这里必须绕开它。
     */
    public static boolean shouldPairTo(Entity entity, ServerPlayer player) {
        try {
            if (player == null || player.isRemoved() || player.level() != entity.level()) {
                return false;
            }
            if (player == entity) {
                return false;
            }
            int view = player.level().getServer() == null ? 10
                    : player.level().getServer().getPlayerList().getViewDistance();
            int range = Math.min(view * 16, entity.getType().clientTrackingRange() * 16);
            if (player.distanceToSqr(entity) > (double) range * (double) range) {
                return false;
            }
            return entity.broadcastToPlayer(player);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
            return false;
        }
    }

    /**
     * 上游的 Sable 物理子关卡豁免（软兼容，反射全程 try/catch，**读不到就当"不在子关卡"**——
     * 宁可偶尔多重建一次，也不能因为反射失败让修复整个失效）。
     * <p>为什么需要：女仆不在 Sable 的 {@code retain_in_sub_level} 标签里，站在子关卡上时
     * Sable 会在每 tick 的碰撞解算里把她从 plot 坐标系**踢**回世界坐标系——那是一次
     * {@code Entity.moveTo}，位移是两套坐标系的间距（几百到上千格），正好落在本类的阈值判定上。
     * 不豁免就会每 tick 重建一次，表现为女仆持续抖动抽搐。
     */
    public static boolean inSubLevel(Entity entity) {
        if (!initSable()) {
            return false;
        }
        try {
            Object sub = mSableGetContaining.invoke(sableHelper, entity.level(), entity.position());
            return sub != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
            return false;
        }
    }

    /** 解析 Sable 反射句柄（只做一次）。Sable 不在场 / 版本不符 → false，inSubLevel 恒 false。 */
    private static synchronized boolean initSable() {
        if (sableInited) {
            return sableHelper != null && mSableGetContaining != null;
        }
        sableInited = true;
        try {
            if (!net.neoforged.fml.ModList.get().isLoaded("sable")) {
                return false;
            }
            Class<?> sableCls = Class.forName("dev.ryanhcode.sable.Sable");
            sableHelper = sableCls.getField("HELPER").get(null);
            if (sableHelper != null) {
                mSableGetContaining = sableHelper.getClass().getMethod("getContaining",
                        net.minecraft.world.level.Level.class, net.minecraft.core.Position.class);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
        }
        return sableHelper != null && mSableGetContaining != null;
    }

    /**
     * 【R1264】记一次大跳变，并回答"这是不是被平台搬运"。
     * <p>判据只用一个事实：**大跳变会不会连着来**。真传送是一次性的（跳完就静下来），
     * 而站在物理方块/子关卡上的女仆每 tick 都在跳。第一次见到放行（照旧重建，保住 issue #36
     * 的修复），窗口内第二次起判成搬运，并静默 {@link #CARRY_SUPPRESS_TICKS} 拍。
     */
    public static boolean noteJumpAndCheckCarried(EntityMaid maid, long now) {
        if (maid == null) {
            return false;
        }
        try {
            UUID id = maid.getUUID();
            if (LAST_JUMP.size() > 4096) {
                LAST_JUMP.clear();
            }
            if (CARRY_UNTIL.size() > 4096) {
                CARRY_UNTIL.clear();
            }
            Long until = CARRY_UNTIL.get(id);
            if (until != null && now < until) {
                LAST_JUMP.put(id, now);
                return true;
            }
            Long last = LAST_JUMP.put(id, now);
            if (last != null && now - last <= CARRY_WINDOW_TICKS) {
                CARRY_UNTIL.put(id, now + CARRY_SUPPRESS_TICKS);
                return true;
            }
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
            return false;
        }
    }

    /** 供 {@code EntityMoveToMarkMixin} 算位移（避免在 mixin 里再写一遍世界坐标相减）。 */
    public static double movedDistance(Entity entity, double x, double y, double z) {
        try {
            Vec3 p = entity.position();
            return Math.sqrt(p.distanceToSqr(x, y, z));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTeleportRebuild", ignored);
            return 0.0D;
        }
    }
}
