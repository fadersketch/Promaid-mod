package com.maidsmart.angel;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * R1423：永爱之刃的「登记自愈」。
 *
 * <p>反编译实证：她的处决不走 {@code Entity#remove}，而是把实体从
 * {@code PersistentEntitySectionManager} 的 EntityLookup（uuid 表 + id 表）、
 * EntitySectionStorage 的 section、以及区块跟踪里**逐个手工摘除**，再发一条自定义包
 * 让客户端把模型也删掉。整套手术完全绕开实体方法，{@code remove/kill/setPos/隐身} 的
 * 拦截全都够不着——这就是「建模被打掉、无法复原」的真正来路。
 *
 * <p>手术没有摘掉 {@code EntityTickList}：天使服务端仍在照常 tick。于是每逢
 * {@code LevelTickEvent} 的 END（此时本拍实体阶段的摘除已经做完、再晚也不会被覆盖），
 * 查一次实体登记表——发现「我还在 tick、但登记表里查不到我」就把她
 * {@code addFreshEntity} 重新登记回世界。重新登记会重走一遍 startTracking，
 * 客户端收到生成包，建模复原；伤害与换段结算从不经过这里。
 */
public final class AngelUnwindHeal {

    /** 服务端每拍由天使自己的 tick 报到；真正被移除的会在循环里被请出去 */
    private static final Set<EntityBulletAngel> LIVE = ConcurrentHashMap.newKeySet();
    /** 每只天使的自愈次数（日志节流：第一次 + 之后每 200 次） */
    private static final Map<UUID, Integer> HEAL_COUNT = new ConcurrentHashMap<>();
    /** R1463：最后一次实体 tick 的 gameTime；按网络 id 记，避免旧实例与同 UUID 新实例互相覆盖 */
    private static final Map<Integer, Long> LAST_TICK = new ConcurrentHashMap<>();

    private AngelUnwindHeal() {
    }

    /** R1463：把实体 tick 心跳记下来；由 {@code EntityBulletAngel.m_8119_} 每拍调用。 */
    public static void track(EntityBulletAngel angel) {
        // R1858：restore / 生成拦截已永久清场——tick 末尾可能还会跑一次，绝不能重新登记。
        if (angel.isRestoreRemoved()) {
            LIVE.remove(angel);
            LAST_TICK.remove(angel.m_19879_());
            return;
        }
        LIVE.add(angel);
        LAST_TICK.put(angel.m_19879_(), angel.m_9236_().m_46467_());
    }

    /** R1582：主动离场换新时把她从自愈登记里摘掉——否则下一拍会被 addFreshEntity 再救回来。 */
    public static void forget(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        LIVE.remove(angel);
        LAST_TICK.remove(angel.m_19879_());
    }

    /** R1463：外模移除/离场留栈用。 */
    public static String stack() {
        StackTraceElement[] st = new Throwable().getStackTrace();
        StringBuilder sb = new StringBuilder();
        for (int i = 2; i < st.length && i < 14; i++) {
            sb.append("\n    at ").append(st[i]);
        }
        return sb.toString();
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || LIVE.isEmpty()) {
            return;
        }
        if (!(event.level instanceof ServerLevel server)) {
            return;
        }
        for (EntityBulletAngel angel : LIVE) {
            if (angel.m_9236_() != server) {
                continue;
            }
            // R1858：已由 restore / 生成拦截清场——立即退册，禁止 addFreshEntity 复活。
            if (angel.isRestoreRemoved()) {
                LIVE.remove(angel);
                LAST_TICK.remove(angel.m_19879_());
                continue;
            }
            // 真正的收尾（升天 / 送别 / 强制离场）让它走完；0 态处决交给 forcedLeave
            if (angel.isDying() || angel.isLeaving() || angel.isFarewell()
                    || (!angel.getPhase().combat() && !angel.isReviving() && !angel.isIntro())) {
                LIVE.remove(angel);
                LAST_TICK.remove(angel.m_19879_());
                continue;
            }
            // R1463：UUID 已归另一个实例（旧对象/重建副本）——只退册，绝不再登记第二只。
            Entity canonical = server.m_8791_(angel.m_20148_());
            if (canonical != null && canonical != angel) {
                LIVE.remove(angel);
                LAST_TICK.remove(angel.m_19879_());
                com.maidsmart.tool.PromaidLog.log("天使替换", "旧实例退册 id=" + angel.m_19879_()
                        + " 新id=" + canonical.m_19879_() + " uuid=" + angel.m_20148_()
                        + " phase=" + angel.getPhase().index()
                        + " rev=" + angel.isReviving() + "/" + angel.serverReviveTicks());
                continue;
            }
            // R1464：她已停 tick——只退册，不再登记第二只不会动的副本
            long now = server.m_46467_();
            Long last = LAST_TICK.get(angel.m_19879_());
            long gap = last == null ? 0L : now - last;
            if (last != null && gap > 40L) {
                LIVE.remove(angel);
                LAST_TICK.remove(angel.m_19879_());
                HEAL_COUNT.remove(angel.m_20148_());
                com.maidsmart.tool.PromaidLog.log("天使停滞", "实体 tick 停了 " + gap
                        + " 拍 → 退出自愈登记 id=" + angel.m_19879_()
                        + " uuid=" + angel.m_20148_() + " phase=" + angel.getPhase().index()
                        + " rev=" + angel.isReviving() + "/" + angel.serverReviveTicks()
                        + " dying=" + angel.isDying()
                        + " removed=" + angel.m_213877_()
                        + " reason=" + angel.m_146911_());
                continue;
            }
            // R1428：外模把她标成 removed / 0 血 / 隐身也一起抹平，再查登记表
            angel.unwindHealState();
            if (server.m_142646_().m_142597_(angel.m_19879_()) == angel) {
                continue;
            }
            // R1424：处决还会用字段改写把她搬到 -999——重新登记前先把位置写回锚点，
            // 否则客户端会按 -999 生成一个看不见的副本。
            angel.unwindRestore();
            if (server.m_7967_(angel)) {
                LAST_TICK.put(angel.m_19879_(), now);
                UUID id = angel.m_20148_();
                int count = HEAL_COUNT.merge(id, 1, Integer::sum);
                if (count <= 20 || count % 200 == 0) {
                    com.maidsmart.tool.PromaidLog.log("天使自愈",
                            "实体登记被外模摘除 → 已重新登记回世界（第 " + count + " 次）");
                }
            } else if (now % 100 == 0) {
                com.maidsmart.tool.PromaidLog.log("天使救回失败", "id=" + angel.m_19879_()
                        + " uuid=" + angel.m_20148_() + " removed=" + angel.m_213877_()
                        + " reason=" + angel.m_146911_()
                        + " phase=" + angel.getPhase().index()
                        + " rev=" + angel.isReviving() + "/" + angel.serverReviveTicks());
            }
        }
    }
}
