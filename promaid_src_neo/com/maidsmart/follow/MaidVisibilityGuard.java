package com.maidsmart.follow;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.command.MaidResyncCommand;
import com.maidsmart.schedule.RemoteTrackBridge;
import com.maidsmart.tool.PromaidLog;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可见性自愈——把"服务端还活着、客户端却没有她"这件事**每 tick 查一次、当场补回来**。
 *
 * 【机制（原版字节码实证）】Forge/NeoForge 的 {@code EntityLeaveLevelEvent} 只在区块视线档位降到
 * {@code HIDDEN}（区块卸载/掉出 entity-ticking）时发，那时 {@code setRemoved} 还没执行，所以离场那行
 * 一直是 {@code reason=null}（与死亡无关）；它的副作用是 {@code ChunkMap.removeEntity}——把
 * {@code TrackedEntity} 从实体表摘掉，并给**所有看过她的玩家**发一次移除包，客户端当场删掉她。区块
 * 重新 ticking 时原版会重新同步，但"新实体不补包"拦掉了我们自己的补包，而复活后那三枪只覆盖头 10 秒
 * ——幽灵就是这么留下的。
 * 【这里做什么】挂在 {@code ChunkMap.tick} 尾巴上（与远程界面同步泵同一注入点），只扫我们自己持票的
 * 女仆：① 她在实体表里但主人没配对 = 典型幽灵 → 立刻重建一次（5 秒冷却）；② 她根本不在实体表里 =
 * 区块没在 entity-ticking → 立刻把票挪到她脚下。"主人不在 96 格内"一律不管（更远是"正常看不见"）。
 */
public final class MaidVisibilityGuard {

    /** 只在这个距离内判定"原版本该已经同步过她"：女仆的客户端同步距离是 10 区块 = 160 格，
     *  常见低视距也有 8 区块 = 128 格；96 格留足余量。 */
    private static final double NEAR = 96.0;
    private static final double NEAR_SQR = NEAR * NEAR;
    /** 同一只女仆两次"重建"的最短间隔（tick）= 5 秒 */
    private static final int RESYNC_COOLDOWN = 100;
    /** 同一只女仆两次日志的最短间隔（tick）= 10 秒 */
    private static final int LOG_COOLDOWN = 200;

    private static final Map<UUID, Long> LAST_FIX = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_LOG = new ConcurrentHashMap<>();

    private MaidVisibilityGuard() {
    }

    /** 由 {@link MaidChunkLoadManager#visibilitySweep} 每 tick 对"本维度持票的每只女仆"调一次 */
    public static void check(ServerLevel level, Int2ObjectMap<Object> entityMap, EntityMaid maid) {
        try {
            if (maid == null || !maid.isAlive() || maid.isRemoved()) {
                return;
            }
            if (!(maid.getOwner() instanceof ServerPlayer owner) || owner.level() != maid.level()) {
                return; // 无主 / 主人不在这一维度：没有"该看得见她的人"，不插手
            }
            if (owner.distanceToSqr(maid) > NEAR_SQR) {
                return; // 太远：原版本来就不同步她（走近了原版自己会同步）
            }
            long now = level.getGameTime();
            UUID id = maid.getUUID();
            Object tracked = entityMap.get(maid.getId());
            if (tracked == null) {
                // 她的区块没在 entity-ticking：票立刻挪到她脚下（旧票每 5 秒才对账一次，
                // 中间这段她就是"没票区块里的女仆"——服务端不 tick、原版也不同步她）
                MaidChunkLoadManager.ensureTicketNow(maid);
                log(now, id, maid, "她的区块没在 ticking → 已立刻补票（原版会自己把她同步过去）");
                return;
            }
            if (!(tracked instanceof RemoteTrackBridge bridge)) {
                return; // 混入没被我们的 mixin 实现过（理论上不会）：不猜，不插手
            }
            if (bridge.promaid$isPaired(owner)) {
                return; // 主人客户端认她：一切正常
            }
            Long last = LAST_FIX.get(id);
            if (last != null && now - last < RESYNC_COOLDOWN) {
                return;
            }
            if (!MaidResyncCommand.resyncToOwner(owner, maid)) {
                return; // 她的界面开着（重建会让 女仆框架 容器槽位抓着一只已删实体）→ 下一轮再试
            }
            LAST_FIX.put(id, now);
            log(now, id, maid, "主人客户端没有她 → 已当场重建（防「建模卡掉、幽灵状态」）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidVisibilityGuard", ignored);
            // 自愈是兜底：这里出任何问题都不该影响区块 tick
        }
    }

    private static void log(long now, UUID id, EntityMaid maid, String text) {
        Long last = LAST_LOG.get(id);
        if (last != null && now - last < LOG_COOLDOWN) {
            return;
        }
        LAST_LOG.put(id, now);
        PromaidLog.log("重同步", PromaidLog.nameOf(maid) + " 可见性自愈：" + text);
    }
}
