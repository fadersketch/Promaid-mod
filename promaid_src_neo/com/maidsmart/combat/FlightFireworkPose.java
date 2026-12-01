package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * ── 需求 ──
 * "女仆放烟花的瞬间副手拿一下烟花（只加了个动作和烟花模型在副手，不改运行逻辑，用完恢复）"
 * ── 为什么单独做这一层 ──
 * `MaidFlightCombatBehavior#launchFirework` 自己造弹体、根本不读手里的物品）。
 * 但完全看不到"她在放烟花"这件事观感上缺了一环——这个类只补**动作表现**：
 * 发射那一刻把一枚烟花火箭放进副手，几十 tick 后把**原副手物品原样还回去**。
 */
public final class FlightFireworkPose {

    /** 烟花在副手停留的 tick 数（0.5 秒——够看清"她掏了烟花"，又不至于像换了武器） */
    private static final int HOLD_TICKS = 10;

    /** maidId → [剩余 tick, 展示给客户端的那件]（第二项用于还原时判断客户端是否还看着我们的展示） */
    private static final Map<UUID, Object[]> ACTIVE = new HashMap<>();

    private FlightFireworkPose() {
    }

    /**
     * 在副手显示一下烟花（并记住原物）。
     *
     * @param maid       女仆
     * @param consumedFw 本次真正消耗掉的那枚烟花（`takeFirework` 已从背包/手上取出）——
     *                   直接拿它显示，模型与你实际用的那枚完全一致；为空时退化为朴素火箭兜底
     */
    public static void show(EntityMaid maid, ItemStack consumedFw) {
        if (maid == null) {
            return;
        }
        try {
            UUID id = maid.getUUID();
            ItemStack display = (consumedFw != null && !consumedFw.isEmpty())
                    ? consumedFw.copy()                     // 用实际那枚（模型与它完全一致）
                    : new ItemStack(Items.FIREWORK_ROCKET); // 兜底（理论上不会走到）
            display.setCount(1); // 只显示一枚
            // 已经在显示中 → 只续期并换新展示件，不重复动别的东西
            Object[] cur = ACTIVE.get(id);
            if (cur != null) {
                cur[0] = HOLD_TICKS;
                cur[1] = display;
                syncOffhand(maid, display);
                return;
            }
            // 早期内部七百九十九：**服务端副手槽一个字都不动**——只把烟花发给追踪她的客户端
            // （旧版这里是 setItemInHand(OFF_HAND, display)，那件复制品会被"搬副手进背包"
            //  的链路当真物品收走 → 净 +1，见类注释）
            ACTIVE.put(id, new Object[]{HOLD_TICKS, display});
            syncOffhand(maid, display);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FlightFireworkPose", ignored);
        }
    }

    /** 每 tick 递减（由飞行行为在 tick 里调用；无记录时零开销） */
    public static void tick(EntityMaid maid) {
        if (maid == null || ACTIVE.isEmpty()) {
            return;
        }
        try {
            UUID id = maid.getUUID();
            Object[] cur = ACTIVE.get(id);
            if (cur == null) {
                return;
            }
            int left = (Integer) cur[0] - 1;
            if (left > 0) {
                cur[0] = left;
                return;
            }
            restore(maid, cur);
            ACTIVE.remove(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FlightFireworkPose", ignored);
        }
    }

    /**
     * 早期内部五百九十一：这个女仆此刻是不是正举着烟花。
     *
     * 给 {@code BombPose} 让位用的只读查询——两套姿势都是"先快照副手、到点还原"，同时上会把
     * 对方的快照覆盖掉（盾牌/食物会丢）。炸弹姿势那边见到这里为 true 就不动手（或等这里还完）。
     */
    public static boolean isShowing(EntityMaid maid) {
        try {
            return maid != null && ACTIVE.containsKey(maid.getUUID());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FlightFireworkPose", ignored);
            return false;
        }
    }

    /**
     * <p>旧版这里返回被顶掉的原副手快照，供 {@link com.maidsmart.combat.MaidFlightKit#borrowedOffhand}
     * 把"借走的那件"算作仍在她身上。现在原物**一直在副手槽里**，那些就绪判定走槽位那一支
     * 本就看得见它，不需要本方法兜底。
     * @deprecated 展示不再借走副手槽，恒返回空栈（保留仅因 {@code MaidFlightKit} 仍引用）。
     */
    @Deprecated
    public static ItemStack savedOffhand(EntityMaid maid) {
        return ItemStack.EMPTY;
    }

    /** 立即归还并清记录（行为收尾 / 强杀兜底） */
    public static void restoreNow(EntityMaid maid) {
        if (maid == null) {
            return;
        }
        try {
            UUID id = maid.getUUID();
            Object[] cur = ACTIVE.remove(id);
            if (cur != null) {
                restore(maid, cur);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FlightFireworkPose", ignored);
        }
    }

    /** 用 UUID 版本（forget 只有 id，没有实体引用——此时无法归还，但必须清表防泄漏） */
    public static void forget(UUID maidId) {
        if (maidId != null) {
            ACTIVE.remove(maidId);
        }
    }

    public static void clearAll() {
        ACTIVE.clear();
    }

    /**
     * 归还：把**服务端真实副手**重新发给客户端。
     *
     * 早期内部七百九十九：本类不再改服务端槽位，所以"归还"只是把真东西发回去——不存在旧版
     * "覆盖玩家刚放进去的东西 / 原物走 MaidGiveBack"的问题（服务端槽里始终是玩家的真东西）。
     */
    private static void restore(EntityMaid maid, Object[] cur) {
        syncOffhand(maid, maid.getOffhandItem());
    }

    /**
     * 早期内部七百九十九：把要展示的那一栈**只发给正在追踪她的客户端**（服务端槽位不动）。
     *
     * {@code broadcastAndSend} 只发给正在追踪该实体的玩家；渲染女仆手部模型读的正是这包
     * 装备数据——观感与旧版一模一样，而服务端副手槽里始终是玩家的真东西。
     */
    private static void syncOffhand(EntityMaid maid, ItemStack toShow) {
        try {
            if (maid.level() instanceof net.minecraft.server.level.ServerLevel sl) {
                ItemStack send = toShow == null ? ItemStack.EMPTY : toShow.copy();
                sl.getChunkSource().broadcastAndSend(maid, new net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket(
                        maid.getId(),
                        java.util.List.of(com.mojang.datafixers.util.Pair.of(
                                net.minecraft.world.entity.EquipmentSlot.OFFHAND, send))));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("FlightFireworkPose", ignored);
        }
    }
}
