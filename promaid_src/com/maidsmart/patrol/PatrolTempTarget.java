package com.maidsmart.patrol;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 巡逻航图里的「临时目标点」——金色、全服每人最多一个、到点即消失。
 *
 * <p>与 {@link PatrolTarget}（写进书里、可改名可删除）不同：它只是一趟**当前指令**的锚点，
 * 不落盘、不进书籍 NBT，玩家换了目标或这一趟结束就没了。坐标与所属女仆都记在这里，
 * 客户端只收 S2C 镜像（渲染蓝菱形），不自己算。
 */
public final class PatrolTempTarget {

    /** 玩家 UUID → 这一个临时目标。每人一个，新的直接顶掉旧的。 */
    private static final Map<UUID, Req> BY_PLAYER = new HashMap<>();

    private record Req(UUID maidId, double x, double y, double z, String dimension) {
    }

    private PatrolTempTarget() {
    }

    /** 记下这个玩家的临时目标并立刻同步给客户端（{@code active=true}）。 */
    public static void set(ServerPlayer player, EntityMaid maid, Vec3 pos, String dimension) {
        try {
            if (player == null || maid == null || pos == null) {
                return;
            }
            // 多人的最后一道闸：下单者必须是她主人本人（同乘副驾的玩家一律不认）
            if (maid.m_269323_() != player) {
                com.maidsmart.tool.PromaidLog.log("临时目标", "拒绝：下单者不是她的主人");
                return;
            }
            BY_PLAYER.put(player.m_20148_(), new Req(maid.m_20148_(),
                    pos.f_82479_, pos.f_82480_, pos.f_82481_,
                    dimension == null ? "" : dimension));
            PatrolNetworking.sendTempTargetState(player);
            com.maidsmart.tool.PromaidLog.log("临时目标",
                    com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + String.format(" 接受临时目标 (%.1f, %.1f, %.1f)",
                    pos.f_82479_, pos.f_82480_, pos.f_82481_));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTarget", ignored);
        }
    }

    /** 这个玩家现在有没有临时目标（界面/命令查询用）。 */
    public static boolean activeFor(ServerPlayer player) {
        return player != null && BY_PLAYER.containsKey(player.m_20148_());
    }

    /** 临时目标坐标；没有就返回 null（S2C 下发用）。 */
    public static Vec3 posFor(ServerPlayer player) {
        Req r = player == null ? null : BY_PLAYER.get(player.m_20148_());
        return r == null ? null : new Vec3(r.x(), r.y(), r.z());
    }

    /** 临时目标所在维度 id；没有就返回空串（S2C 下发用）。 */
    public static String dimFor(ServerPlayer player) {
        Req r = player == null ? null : BY_PLAYER.get(player.m_20148_());
        return r == null ? "" : r.dimension();
    }

    /** 清掉这个玩家的临时目标并通知客户端（{@code active=false}）。 */
    public static void clearForPlayer(ServerPlayer player, String why) {
        try {
            if (player == null) {
                return;
            }
            if (BY_PLAYER.remove(player.m_20148_()) != null) {
                PatrolNetworking.sendTempTargetState(player);
                com.maidsmart.tool.PromaidLog.log("临时目标", "清除（" + why + "）");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTarget", ignored);
        }
    }

    /**
     * 这一趟「飞过去」结束了（到达 / 取消 / 换维度）：把绑在**这只女仆**身上的临时目标一并清掉。
     *
     * <p>按女仆找而不是按玩家找，是因为到达回调只拿得到女仆（{@link MaidTravelTarget} 本来就只
     * 按女仆记账）；顺带也就覆盖了"玩家下线后她还在飞"的情形。到达时给主人留一句到点播报。
     */
    public static void clearForMaid(EntityMaid maid, String why, boolean arrived) {
        try {
            if (maid == null) {
                return;
            }
            List<UUID> owners = new ArrayList<>(1);
            for (Map.Entry<UUID, Req> e : BY_PLAYER.entrySet()) {
                if (e.getValue().maidId().equals(maid.m_20148_())) {
                    owners.add(e.getKey());
                }
            }
            for (UUID pid : owners) {
                BY_PLAYER.remove(pid);
                ServerPlayer player = playerOf(maid, pid);
                if (player != null) {
                    PatrolNetworking.sendTempTargetState(player);
                    if (arrived) {
                        player.m_213846_(net.minecraft.network.chat.Component.m_237113_(
                                "§9✦ 已到达临时目标点，金色标记已消失"));
                    }
                }
            }
            if (!owners.isEmpty()) {
                com.maidsmart.tool.PromaidLog.log("临时目标", "清除（" + why + "）");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTarget", ignored);
        }
    }

    private static ServerPlayer playerOf(EntityMaid maid, UUID id) {
        try {
            net.minecraft.server.MinecraftServer server = maid.m_9236_().m_7654_();
            return server == null ? null : server.m_6846_().m_11259_(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTarget", ignored);
            return null;
        }
    }
}
