package com.maidsmart.angel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityTickList;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * R1423 / R2002 / R2003：女仆天使的「区块常载、登记与 tick 列表自愈」。
 *
 * <p>R2003 起每只存活天使所在区块常持实体 ticking 级区块票（距离 2）：
 * <ul>
 *   <li>票跟随天使所在维度/区块迁移；收尾、永久移除、真正卸载/换维度或关服时释放；</li>
 *   <li>存活登记表与票据表都使用自定义数组容器，外部按静态 Map/Collection 的清理扫不到；</li>
 *   <li>区块被常载后，玩家无法利用区块卸载窗口让旧天使从加载表消失再刷出第二只。</li>
 * </ul>
 *
 * <p>同时保留 R2002 的对象与登记自愈：外模绕过 {@code remove} 直接改 removed、清 Lookup/EntityTickList、
 * 改同步血量或把实体挪到哨兵坐标时，下一拍 {@code LevelTickEvent.Post} 会补回权柄血量、位置、
 * Lookup 登记与 tick 列表，并触发战斗态的外部代码反击。
 */
public final class AngelUnwindHeal {

    /**
     * R2003：服务端存活天使登记表。刻意使用自定义数组表而不是 Set，避免外部静态容器清理
     * 把天使从自愈名单里删掉。
     */
    private static final AngelTrackTable LIVE = new AngelTrackTable();
    /** R2003：每只天使独立持有的区块票（独立 TicketType，同区块多只不会互相撤票）。 */
    private static final TicketTable TICKETS = new TicketTable();

    /** 每只天使的自愈次数（日志节流：第一次 + 之后每 200 次） */
    private static final Map<UUID, Integer> HEAL_COUNT = new ConcurrentHashMap<>();
    /** R2002：tick 列表补回次数（单独计数，便于区分「登记被摘」与「列表被清」） */
    private static final Map<UUID, Integer> TICK_HEAL_COUNT = new ConcurrentHashMap<>();
    /** R1463：最后一次实体 tick 的 gameTime；按网络 id 记，避免旧实例与同 UUID 新实例互相覆盖 */
    private static final Map<Integer, Long> LAST_TICK = new ConcurrentHashMap<>();

    /** 区块票加载距离：2 = 实体正常 ticking（玩家同级）。 */
    private static final int ANGEL_TICKET_DISTANCE = 2;

    private AngelUnwindHeal() {
    }

    /** R1463/R2003：把实体 tick 心跳记下来并确保区块票；由 {@code EntityBulletAngel.tick()} 每拍调用。 */
    public static void track(EntityBulletAngel angel) {
        if (angel == null || angel.level() == null || angel.level().isClientSide()) {
            return;
        }
        // R1858/R2002：restore / 已移除 / 终局 / 自收尾——tick 末尾可能还会跑一次，绝不能重新登记。
        // R2086：leaving/farewell 演出期间仍保留在册，外模此时强删也要补回；真正收尾由 selfRemoving/restoreRemoved 退册。
        if (angel.guardRestoreRemovedFlag()
                || angel.guardSelfRemovingFlag()) {
            forget(angel);
            return;
        }
        LIVE.add(angel);
        LAST_TICK.put(angel.getId(), angel.level().getGameTime());
        ensureTicket(angel);
    }

    /** R1582/R2003：主动离场换新 / 永久移除时退册、释放区块票并清理权柄与异常记录。 */
    public static void forget(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        LIVE.remove(angel);
        angel.clearCodeAttackReflection();
        releaseTicket(angel);
        LAST_TICK.remove(angel.getId());
        HEAL_COUNT.remove(angel.getUUID());
        TICK_HEAL_COUNT.remove(angel.getUUID());
        AngelGuard.clearAngel(angel);
    }

    /** R2029：按网络 id 查存活登记（实体被外部摘出 level lookup 后仍能认回受保护天使）。 */
    public static EntityBulletAngel trackedById(ServerLevel level, int id) {
        for (EntityBulletAngel angel : LIVE.snapshot()) {
            if (angel.getId() == id && (level == null || angel.level() == level)) {
                return angel;
            }
        }
        return null;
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

    /**
     * 【R1425】J 键兜底查询：当前在册天使快照（含「还在 tick 但被永爱之刃摘出
     * 实体登记表」的窗口态）。getEntitiesOfClass 在该窗口里拿不到她们，投降链路
     * 改查这份登记表（服务端全量校验不变）。
     */
    public static List<EntityBulletAngel> trackedAngels() {
        return LIVE.snapshot();
    }

    /** Neo 侧经 {@code NeoForge.EVENT_BUS.register} 手动挂上（与 AngelRules 同款） */
    public static void register() {
        NeoForge.EVENT_BUS.register(AngelUnwindHeal.class);
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel server)) {
            return;
        }
        List<EntityBulletAngel> angels = LIVE.snapshot();
        if (angels.isEmpty()) {
            return;
        }
        for (EntityBulletAngel angel : angels) {
            if (angel.level() != server) {
                continue;
            }
            // R1858：已由 restore / 生成拦截清场——立即退册，禁止 addFreshEntity 复活。
            if (angel.guardRestoreRemovedFlag()) {
                forget(angel);
                continue;
            }
            // 真正的区块卸载/本模组放行的跨维度传送：旧对象已由引擎换出（新维度是新实例），
            // 不能在本拍 addFreshEntity 把旧对象复活成第二只。
            if (angel.isRemoved()
                    && AngelGuard.isGenuineUnload(angel, angel.getRemovalReason())) {
                forget(angel);
                continue;
            }
            // R2086：离场/送别演出期间不再退册——外模此时强删也要补回；真正 removeSelf 时由
            // selfRemoving/restoreRemoved 退册。死亡演出期间同样保持自愈（R2007）。
            // R1463：UUID 已归另一个实例（旧对象/重建副本）——只退册，绝不再登记第二只。
            Entity canonical = server.getEntity(angel.getUUID());
            if (canonical != null && canonical != angel) {
                forget(angel);
                com.maidsmart.tool.PromaidLog.log("天使替换", "旧实例退册 id=" + angel.getId()
                        + " 新id=" + canonical.getId() + " uuid=" + angel.getUUID()
                        + " phase=" + angel.getPhase().index()
                        + " rev=" + angel.isReviving());
                continue;
            }
            boolean wasRemoved = angel.isRemoved();
            boolean tampered = wasRemoved;
            if (wasRemoved) {
                AngelGuard.noteExternalRemovalTamper(angel, "removed=" + angel.getRemovalReason());
            }
            long now = server.getGameTime();
            boolean tickingChunk = server.isPositionEntityTicking(angel.blockPosition());
            EntityTickList tickList = ((com.maidsmart.mixin.ServerLevelEntityTickListAccessor)
                    (Object) server).promaid$getEntityTickList();
            boolean inTickList = tickList != null && tickList.contains(angel);

            // R1463：服务端仍在跑、她却不 tick → 直接打出停滞拍数与登记/tick 列表状态。
            if (now % 100 == 0) {
                Long last = LAST_TICK.get(angel.getId());
                long gap = now - (last == null ? now : last);
                if (gap >= 40) {
                    com.maidsmart.tool.PromaidLog.log("天使停滞", "实体 tick 停了 " + gap
                            + " 拍 id=" + angel.getId() + " uuid=" + angel.getUUID()
                            + " phase=" + angel.getPhase().index()
                            + " rev=" + angel.isReviving()
                            + " dying=" + angel.guardDyingFlag()
                            + " removed=" + angel.isRemoved()
                            + " reason=" + angel.getRemovalReason()
                            + " lookup=" + (server.getEntity(angel.getId()) == angel)
                            + " uuidLookup=" + (server.getEntity(angel.getUUID()) == angel)
                            + " tickingChunk=" + tickingChunk
                            + " tickList=" + inTickList);
                }
            }
            // R1428/R2003：抹平 removed / 0 血 / 死亡字段 / 隐身，补回权柄血量与位置锚点。
            angel.unwindHealState();
            angel.unwindRestore();
            // R2003：位置恢复后再确保所在区块有实体 ticking 票，避免被强搬到哨兵坐标时把票带偏。
            ensureTicket(angel);
            if (server.getEntity(angel.getId()) != angel) {
                tampered = true;
                angel.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalRemovalTamper(angel, "lookup");
                if (reattachAngel(server, angel)) {
                    LAST_TICK.put(angel.getId(), now);
                    logHealedLookup(angel);
                } else if (now % 100 == 0) {
                    com.maidsmart.tool.PromaidLog.log("天使救回失败", "id=" + angel.getId()
                            + " uuid=" + angel.getUUID() + " removed=" + angel.isRemoved()
                            + " reason=" + angel.getRemovalReason()
                            + " phase=" + angel.getPhase().index()
                            + " rev=" + angel.isReviving()
                            + " tickList=" + inTickList);
                }
            }
            // R2002/R2003：Lookup 还在、但 EntityTickList 被外模清掉 → 仅在区块 entity-ticking 时补回；
            // addFreshEntity 可能已顺手加过，所以补回前重新查 contains，保持幂等。
            boolean tickingNow = server.isPositionEntityTicking(angel.blockPosition());
            EntityTickList tickListNow = ((com.maidsmart.mixin.ServerLevelEntityTickListAccessor)
                    (Object) server).promaid$getEntityTickList();
            if (!angel.isRemoved() && tickingNow && tickListNow != null
                    && !tickListNow.contains(angel)) {
                tickListNow.add(angel);
                tampered = true;
                angel.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalRemovalTamper(angel, "tickList");
                logHealedTickList(angel);
            }
            // R2003：登记/列表/血量被外部改写后，战斗态立刻原路反击（0 态只回满）。
            if (tampered || AngelGuard.hasPendingRetaliation(angel)) {
                angel.processExternalRetaliation(server);
            }
        }
    }

    /** R2003：服务端拍首先把上一拍末尾被延迟清理摘出的存活天使补回世界（早于本拍指令/玩家交互）。 */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void onServerTickPre(ServerTickEvent.Pre event) {
        for (EntityBulletAngel angel : LIVE.snapshot()) {
            if (!(angel.level() instanceof ServerLevel server)) {
                continue;
            }
            if (angel.guardRestoreRemovedFlag()) {
                forget(angel);
                continue;
            }
            // R2086：仅本模组真正自收尾时跳过；dying/farewell/leaving 被外模摘除仍要补回。
            if (angel.guardSelfRemovingFlag()) {
                continue;
            }
            if (angel.isRemoved()
                    && AngelGuard.isGenuineUnload(angel, angel.getRemovalReason())) {
                forget(angel);
                continue;
            }
            Entity canonical = server.getEntity(angel.getUUID());
            if (canonical != null && canonical != angel) {
                forget(angel);
                continue;
            }
            angel.unwindHealState();
            angel.unwindRestore();
            ensureTicket(angel);
            boolean repaired = false;
            if (server.getEntity(angel.getId()) != angel) {
                angel.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalRemovalTamper(angel, "serverStartLookup");
                repaired = reattachAngel(server, angel);
                if (repaired) {
                    LAST_TICK.put(angel.getId(), server.getGameTime());
                    logHealedLookup(angel);
                }
            }
            EntityTickList tickList = ((com.maidsmart.mixin.ServerLevelEntityTickListAccessor)
                    (Object) server).promaid$getEntityTickList();
            if (!angel.isRemoved() && server.isPositionEntityTicking(angel.blockPosition())
                    && tickList != null && !tickList.contains(angel)) {
                tickList.add(angel);
                angel.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalRemovalTamper(angel, "serverStartTickList");
                logHealedTickList(angel);
                repaired = true;
            }
            if (repaired || AngelGuard.hasPendingRetaliation(angel)) {
                angel.processExternalRetaliation(server);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        List<AngelTicket> tickets = TICKETS.snapshot();
        for (AngelTicket ticket : tickets) {
            removeRegionTicket(ticket);
        }
        TICKETS.clear();
        LIVE.clear();
        HEAL_COUNT.clear();
        TICK_HEAL_COUNT.clear();
        LAST_TICK.clear();
        AngelGuard.clearAll();
    }

    /** R2006：登记/列表自愈日志（tick 开头修复也会留痕，便于实机确认保护生效）。 */
    private static void logHealedLookup(EntityBulletAngel angel) {
        int count = HEAL_COUNT.merge(angel.getUUID(), 1, Integer::sum);
        if (count <= 20 || count % 200 == 0) {
            com.maidsmart.tool.PromaidLog.log("天使自愈",
                    "实体登记被外模摘除 → 已重新登记回世界（第 " + count + " 次） id="
                            + angel.getId() + " uuid=" + angel.getUUID());
        }
    }

    private static void logHealedTickList(EntityBulletAngel angel) {
        int count = TICK_HEAL_COUNT.merge(angel.getUUID(), 1, Integer::sum);
        if (count <= 5 || count % 200 == 0) {
            com.maidsmart.tool.PromaidLog.log("天使自愈",
                    "tick 列表被外模摘除 → 已补回 tick 列表（第 " + count + " 次） id="
                            + angel.getId() + " uuid=" + angel.getUUID());
        }
    }

    /** R2003/R2024：把被外部摘出世界的存活天使直接补回实体管理器，绕开可被外部取消的入世界事件链。 */
    private static boolean reattachAngel(ServerLevel server, EntityBulletAngel angel) {
        if (server == null || angel == null) {
            return false;
        }
        // R2086：无条件清掉外模强写的 removed/死亡字段，再走无事件登记。
        angel.unwindHealState();
        try {
            com.maidsmart.mixin.ServerLevelEntityManagerAccessor levelAccess =
                    (com.maidsmart.mixin.ServerLevelEntityManagerAccessor) (Object) server;
            net.minecraft.world.level.entity.PersistentEntitySectionManager<Entity> manager =
                    levelAccess.promaid$getEntityManager();
            if (manager == null) {
                return false;
            }
            // R2024：外模直接 untrack 可能留下 knownUuids 占位，addNewEntity 会因 UUID 查重拒绝。
            java.util.Set<UUID> known = ((com.maidsmart.mixin.PersistentEntitySectionManagerKnownUuidsAccessor)
                    (Object) manager).promaid$getKnownUuids();
            if (known != null) {
                known.remove(angel.getUUID());
            }
            // R2024：外模也可能删掉 chunkVisibility 记录，导致新 Section 以 HIDDEN 登记、客户端收不到 spawn。
            ChunkPos chunk = new ChunkPos(angel.blockPosition().getX() >> 4,
                    angel.blockPosition().getZ() >> 4);
            net.minecraft.world.level.entity.Visibility visibility =
                    server.isPositionEntityTicking(angel.blockPosition())
                            ? net.minecraft.world.level.entity.Visibility.TICKING
                            : net.minecraft.world.level.entity.Visibility.TRACKED;
            manager.updateChunkStatus(chunk, visibility);
            // R2086：通过既有 PESM 访问器调用 addNewEntityWithoutEvent，绕开 EntityJoinLevelEvent 的取消/类型封禁。
            boolean added = ((com.maidsmart.mixin.PersistentEntitySectionManagerKnownUuidsAccessor)
                    (Object) manager).promaid$addNewEntityWithoutEvent(angel);
            if (added) {
                angel.onAddedToLevel();
                return true;
            }
            return false;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelUnwindHeal.reattach", t);
            return false;
        }
    }

    /** 确保这只天使当前维度/区块有一张独立的实体 ticking 级区块票；位置变化时迁移。 */
    private static void ensureTicket(EntityBulletAngel angel) {
        if (angel == null || !(angel.level() instanceof ServerLevel server)) {
            return;
        }
        BlockPos pos = angel.blockPosition();
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        AngelTicket existing = TICKETS.find(angel);
        if (existing != null && existing.level == server
                && existing.chunkX == chunkX && existing.chunkZ == chunkZ) {
            return;
        }
        if (existing != null) {
            releaseTicket(angel);
        }
        TicketType<Unit> type = TicketType.create("promaid_angel", (a, b) -> 0);
        try {
            server.getChunkSource().addRegionTicket(type,
                    new ChunkPos(chunkX, chunkZ), ANGEL_TICKET_DISTANCE, Unit.INSTANCE);
            TICKETS.put(new AngelTicket(angel, server, chunkX, chunkZ, type));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelUnwindHeal.ticket", t);
        }
    }

    private static void releaseTicket(EntityBulletAngel angel) {
        AngelTicket ticket = TICKETS.remove(angel);
        if (ticket != null) {
            removeRegionTicket(ticket);
        }
    }

    private static void removeRegionTicket(AngelTicket ticket) {
        if (ticket == null) {
            return;
        }
        try {
            ticket.level.getChunkSource().removeRegionTicket(ticket.type,
                    new ChunkPos(ticket.chunkX, ticket.chunkZ), ANGEL_TICKET_DISTANCE, Unit.INSTANCE);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelUnwindHeal.unticket", t);
        }
    }

    /** 自定义数组存活表（无 Map/Collection 字段）。 */
    private static final class AngelTrackTable {
        private EntityBulletAngel[] entries = new EntityBulletAngel[4];
        private int size;

        synchronized void add(EntityBulletAngel angel) {
            if (this.contains(angel)) {
                return;
            }
            if (this.size == this.entries.length) {
                EntityBulletAngel[] grown = new EntityBulletAngel[this.entries.length * 2];
                System.arraycopy(this.entries, 0, grown, 0, this.size);
                this.entries = grown;
            }
            this.entries[this.size++] = angel;
        }

        synchronized boolean contains(EntityBulletAngel angel) {
            for (int i = 0; i < this.size; i++) {
                if (this.entries[i] == angel) {
                    return true;
                }
            }
            return false;
        }

        synchronized void remove(EntityBulletAngel angel) {
            for (int i = 0; i < this.size; i++) {
                if (this.entries[i] == angel) {
                    this.size--;
                    this.entries[i] = this.entries[this.size];
                    this.entries[this.size] = null;
                    return;
                }
            }
        }

        synchronized List<EntityBulletAngel> snapshot() {
            List<EntityBulletAngel> copy = new ArrayList<>(this.size);
            for (int i = 0; i < this.size; i++) {
                copy.add(this.entries[i]);
            }
            return copy;
        }

        synchronized void clear() {
            for (int i = 0; i < this.size; i++) {
                this.entries[i] = null;
            }
            this.size = 0;
        }
    }

    private static final class AngelTicket {
        private final EntityBulletAngel angel;
        private final ServerLevel level;
        private final int chunkX;
        private final int chunkZ;
        private final TicketType<Unit> type;

        private AngelTicket(EntityBulletAngel angel, ServerLevel level,
                            int chunkX, int chunkZ, TicketType<Unit> type) {
            this.angel = angel;
            this.level = level;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.type = type;
        }
    }

    /** 自定义数组票据表（无 Map/Collection 字段）。 */
    private static final class TicketTable {
        private AngelTicket[] entries = new AngelTicket[4];
        private int size;

        synchronized AngelTicket find(EntityBulletAngel angel) {
            for (int i = 0; i < this.size; i++) {
                if (this.entries[i].angel == angel) {
                    return this.entries[i];
                }
            }
            return null;
        }

        synchronized void put(AngelTicket ticket) {
            if (ticket == null) {
                return;
            }
            this.remove(ticket.angel);
            if (this.size == this.entries.length) {
                AngelTicket[] grown = new AngelTicket[this.entries.length * 2];
                System.arraycopy(this.entries, 0, grown, 0, this.size);
                this.entries = grown;
            }
            this.entries[this.size++] = ticket;
        }

        synchronized AngelTicket remove(EntityBulletAngel angel) {
            for (int i = 0; i < this.size; i++) {
                if (this.entries[i].angel == angel) {
                    AngelTicket removed = this.entries[i];
                    this.size--;
                    this.entries[i] = this.entries[this.size];
                    this.entries[this.size] = null;
                    return removed;
                }
            }
            return null;
        }

        synchronized List<AngelTicket> snapshot() {
            List<AngelTicket> copy = new ArrayList<>(this.size);
            for (int i = 0; i < this.size; i++) {
                copy.add(this.entries[i]);
            }
            return copy;
        }

        synchronized void clear() {
            for (int i = 0; i < this.size; i++) {
                this.entries[i] = null;
            }
            this.size = 0;
        }
    }
}
