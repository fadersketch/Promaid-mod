package com.maidsmart.follow;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 背景（反馈两条）：
 * ① 跨维度跟随不是真传送——旧 MaidDimensionFollow 用
 *   setRemoved(CHANGED_DIMENSION)+setPos+addFreshEntity 手动搬家：实体不重新
 *   注册到新维度的实体存储（PersistentEntitySectionManager），客户端看不到
 *   真正的跨维度流程（无传送特效/可能与 changeDimension 的 Forge 事件链
 *   冲突），部分联动（魂符、追踪表）会把它当"已移除"。
 * ② 主人走远后女仆所在区块卸载 → 跨维度跟随扫描（遍历已加载实体）根本
 *   找不到她 → 永远不传送。
 * 方案：每 5 秒对所有【有主且处于活动状态】的女仆所在区块挂
 * "unknown" TicketType 强制加载票（2 级 = 实体正常 ticking，与玩家同等待遇），
 * 实体离开（传送走/收回魂符/死亡）自动撤票。区块保持加载 ⇒
 * - 跨维度跟随扫描每轮都能找到她（问题②根治）；
 * - 传送改用原版 Entity.teleportTo(teleportTo)，走完整跨维度流程（问题①根治）。 （同维度跟随女仆落后主人超过模拟距离时区块会卸载、AI 冻结，女仆框架 的过远传送 永远无法触发）。 女仆的区块同样保持 ticking（周边农场/熔炉照常运转，随时可被找到）。 票生命周期：以女仆 UUID 为 key 维护 当前持有的票，每轮刷新时对比—— 女仆跨区块 → 撤旧票挂新票；女仆消失/转入停放态 → 撤票。服务器停止清空。 跟随任务 照旧)，跨维度（玩家过 portal/传到他维度）一直传。 根源：早期内部七十给排班启用女仆自动 home，home 挡调 = 排班女仆不永远在 下界/任何地方。语义：玩家要她守家，在 女仆框架 GUI 主动点 home（SummonPacket 一键召集保留 home 拦停）。
 */
public final class MaidChunkLoadManager {
    private static final org.slf4j.Logger LOGGER =
            com.mojang.logging.LogUtils.getLogger();

    private MaidChunkLoadManager() {
    }

    /** 早期内部三百四十九：Forge 持久化强制区块的 modId（ForgeChunkManager
     *  内部校验 ModList.isLoaded——必须用本模组真实 modid "maid_smart"） */
    private static final String MOD_ID = "maid_smart";

    /** 自定义票（永不过期；名字带上 modid 便于 /forge tickets 排查） */
    private static final TicketType<Unit> MAID_TICKET =
            TicketType.create("promaid_maid", (a, b) -> 0);

    /** 加载等级：2 = 实体正常 ticking（玩家同级；4 只是区块加载不 tick 实体） */
    private static final int TICKET_LEVEL = 2;

    /** 当前持有的票（女仆的"意图表"）：maidUuid → (dimension, chunkX, chunkZ)。
     *  真实票不直接挂在这张表上——见 {@link #CHUNK_WANTERS} 的引用计数。 */
    private static final Map<UUID, TicketKey> ACTIVE_TICKETS = new ConcurrentHashMap<>();

    /**
     * <p>原版 {@code addRegionTicket} 对"同类型 + 同等级"的票会**去重**：{@code Ticket}
     * 的 {@code compareTo} 只比等级/类型/比较器，而 {@code MAID_TICKET} 的比较器恒为 0，
     * 于是两只女仆落在**同一区块**时，实际只有【一张】票。旧版撤票却是**按女仆逐个撤**
     * （{@code removeRegionTicket} → {@code remove}）：撤掉 A 的那张 = 撤掉共用的那张 →
     * **B 的区块当场卸载** → 下一轮 5 秒扫描里 B 已不在实体表 → B 也被判"不要票" →
     * 她从此没有任何东西在加载她：排班表看不见、一键集合召不回（玩家症状）。且症状 "时好时坏、找不到规律"正因为触发条件是"同区块的邻居先走一步"，不是距离。 <p>修法：票的**挂/撤全部过这一层引用计数**——只有【最后一个想要它的女仆】走了才真正 撤票。这同时就是"覆盖重叠不重复挂载"的优化：多只女仆的覆盖落在同一区块时自动合并成 一张票，开销是覆盖范围的**并集**，不是"每只女仆各开一片"。 <p>两个 {@code MAID_TICKET} 的消费者（女仆会话票 + 待召回强载票）共用同一张区块网格， 所以必须一起计数，否则又会互相撤票——持有者标识见 {@link #ownerKey}。
     */
    private static final Map<TicketKey, java.util.Set<String>> CHUNK_WANTERS = new ConcurrentHashMap<>();

    /**
     * **刚挂的票（<100 tick）不撤**。护栏来自复活落点那场事故——{@code addFreshEntity} 往
     * 未加载区块放实体时，她【不在实体表里】（PersistentEntitySectionManager 反编译实证：
     * 区块可见性不可达就不 startTracking），要等区块异步载完才现身；这 5 秒对账扫不到她就会
     * 把刚挂的票当"无人要"撤掉，区块放弃加载 → 她【永远】进不了实体表。
     * <p>早期内部七百〇八：护栏从"按女仆记"改成"按区块记"——票是**区块级**资源，撤不撤要看这张票
     * 自己挂了多久，而不是某个女仆挂了多久。
     */
    private static final Map<TicketKey, Long> CHUNK_TICKET_BORN = new ConcurrentHashMap<>();

    /** 早期内部三百四十九：排班女仆的持久化强制区块票表（会话内存账——
     *  真实票在 ForcedChunksSavedData 里，重启后由 Forge 自动重挂，这里只用来
     *  判断"要不要调 forceChunk 换票"，重启后第一次 tick 会与实际票对齐） */
    private static final Map<UUID, TicketKey> PERSISTENT_TICKETS = new ConcurrentHashMap<>();

    private record TicketKey(ResourceKey<net.minecraft.world.level.Level> dim, long chunk) {
    }

    /* ==================== 早期内部七百〇八：共享票池（引用计数） ====================
     *
     * 三个消费者共用同一张 MAID_TICKET 网络，全部走下面这一层，绝不直接 add/remove：
     *   ① 跟随女仆会话票   ownerKey = "m:" + maidUuid
     *   ② 待召回强载票     ownerKey = "s:" + maidUuid
     *   ③ （预留）范围票   同一 owner 可对多个区块各持一份
     * 只有某区块的最后一位持有者释放时才真正 removeRegionTicket。
     */

    /** 持有者标识：同一只女仆的会话票/强载票用不同前缀（避免互相抵消） */
    private static String ownerKey(String kind, UUID maidId) {
        return kind + ":" + maidId;
    }

    /**
     * 申请一张票（引用计数 +1）。**只有从 0 → 1 时才真正 {@code addRegionTicket}**，
     * 所以同区块的第二个申请者是零成本的（这正是"覆盖重叠不重复挂载"）。
     */
    private static void acquireTicket(MinecraftServer server, TicketKey key, String owner) {
        if (server == null || key == null || owner == null) {
            return;
        }
        java.util.Set<String> wanters = CHUNK_WANTERS.computeIfAbsent(key,
                k -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        boolean first = wanters.isEmpty();
        wanters.add(owner);
        if (!first) {
            return; // 已有人挂着这张票：什么都不做（共享）
        }
        ServerLevel level = server.getLevel(key.dim());
        if (level == null) {
            wanters.remove(owner); // 维度没了：回退这次申请，别留孤儿计数
            if (wanters.isEmpty()) {
                CHUNK_WANTERS.remove(key, wanters);
            }
            return;
        }
        try {
            level.getChunkSource().addRegionTicket(MAID_TICKET, new ChunkPos(key.chunk()),
                    TICKET_LEVEL, Unit.INSTANCE);
            CHUNK_TICKET_BORN.put(key, level.getGameTime());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /**
     * 释放一张票（引用计数 -1）。**只有最后一位持有者走时才真正
     * {@code removeRegionTicket}**——这就是"同区块邻居撤票不再误伤她"的修复。
     */
    private static void releaseTicket(MinecraftServer server, TicketKey key, String owner) {
        if (key == null || owner == null) {
            return;
        }
        java.util.Set<String> wanters = CHUNK_WANTERS.get(key);
        if (wanters == null) {
            return; // 这张票已经不在了（换维度/关服清场）
        }
        wanters.remove(owner);
        if (!wanters.isEmpty()) {
            return; // 还有人要它：票必须留下
        }
        CHUNK_WANTERS.remove(key, wanters);
        CHUNK_TICKET_BORN.remove(key);
        if (server == null) {
            return;
        }
        ServerLevel level = server.getLevel(key.dim());
        if (level != null) {
            try {
                level.getChunkSource().removeRegionTicket(MAID_TICKET, new ChunkPos(key.chunk()),
                        TICKET_LEVEL, Unit.INSTANCE);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
        }
    }

    /** 该区块的票是否"刚挂的"（<100 tick）——刚挂的票先不撤（异步加载窗口） */
    private static boolean ticketFresh(TicketKey key, long nowTick) {
        Long born = CHUNK_TICKET_BORN.get(key);
        return born != null && nowTick - born < 100L;
    }

    /** 持有者标识前缀：跟随女仆会话票 / 待召回强载票（两者共用票网格，必须分开计数） */
    private static final String OWNER_MAID = "m:";
    private static final String OWNER_SUMMON = "s:";

    /**
     * 唯一线索（卸载后实体不在任何列表里，只能靠最后见到的位置去强载区块）。
     * 每 5 秒覆盖写，天然最新；召回失败时丢弃该条（多半已被魂符收回/死亡）。
     *  读不到 persistentData，没有这份快照就无法在集合时跳过她们，导致白挂强载票 +
     *  静默收队（玩家视角="点了集合却石沉大海"）。
     * 【早期内部六百九十九：登记表升格为落盘 + 加名字】
     * （{@link MaidSeenStore}，存主世界）：重启/重进后，远处未加载的女仆依然有迹可循
     * ——排班表照常列她（「⚑ 未加载」行 + 最后出现位置），一键集合照常强载召回。
     * 名字也一并记下（列表行要用，不能等她加载出来再取）。
     */
    public record MaidSeen(ResourceKey<net.minecraft.world.level.Level> dim, BlockPos pos,
                           UUID ownerId, long seenAt, boolean stayPut, boolean homeOnly, String name) {
    }

    private static final Map<UUID, MaidSeen> LAST_SEEN = new ConcurrentHashMap<>();

    /** 早期内部六百九十九：本会话是否已从 SavedData 灌过水——integrated server 重启
     *  是同一个 JVM，静态表会带上个会话的残留：每次 server 启动都清空重灌 */
    private static volatile boolean SEEN_LOADED = false;

    /** 早期内部六百九十九：写穿——内存表与 SavedData 同步落（put 也顺手把 markDirty 落下） */
    private static void seenPut(UUID maidId, MaidSeen seen, MinecraftServer server) {
        LAST_SEEN.put(maidId, seen);
        try {
            ServerLevel ow = server.overworld();
            if (ow != null) {
                MaidSeenStore.get(ow).put(maidId, seen);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /** 早期内部六百九十九：删除（内存 + 落盘）——死亡/待召回超时都走这里 */
    private static void seenRemove(UUID maidId) {
        LAST_SEEN.remove(maidId);
        try {
            MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            ServerLevel ow = server == null ? null : server.overworld();
            if (ow != null) {
                MaidSeenStore.get(ow).remove(maidId);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /** 早期内部六百九十九：首次访问时把 SavedData 灌进内存（清空重灌，防跨会话残留） */
    private static void ensureSeenLoaded(MinecraftServer server) {
        if (SEEN_LOADED) {
            return;
        }
        SEEN_LOADED = true;
        try {
            ServerLevel ow = server.overworld();
            if (ow != null) {
                LAST_SEEN.clear();
                LAST_SEEN.putAll(MaidSeenStore.get(ow).snapshot());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /**
     * 早期内部六百九十九：死亡时清掉她的登记（MaidAutoResurrect.onMaidDeath 调用）——
     * 死了的女仆最后出现位置已经没有召回价值（她会在主人重生点复活，不是原地）；
     * 不清的话一键集合会对着死亡点白挂 15 秒强载票然后报「没能等到」。
     */
    public static void forgetMaid(UUID maidId) {
        if (maidId == null) {
            return;
        }
        seenRemove(maidId);
    }

    /** 早期内部六百九十九：排班表 openFor 用——某主人的全部登记（含上个会话落盘的）。
     *  顺手做一次懒灌水：排班表可能在开服 5 秒内被打开（tick 里那次灌水还没跑）。 */
    public static java.util.List<java.util.Map.Entry<UUID, MaidSeen>> seenForOwner(UUID ownerId) {
        if (!SEEN_LOADED) {
            MinecraftServer srv = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            if (srv != null) {
                ensureSeenLoaded(srv);
            }
        }
        java.util.List<java.util.Map.Entry<UUID, MaidSeen>> out = new java.util.ArrayList<>();
        if (ownerId == null) {
            return out;
        }
        for (java.util.Map.Entry<UUID, MaidSeen> en : LAST_SEEN.entrySet()) {
            if (ownerId.equals(en.getValue().ownerId())) {
                out.add(en);
            }
        }
        return out;
    }

    /** 早期内部六百九十九：单独召回的后备路径——她不在实体表里，按登记位置强载 + 进待召回队列。
     *  @return 0=没有登记/不是主人的；1=已入队；2=登记是停放态（home/坐/骑，召回豁免）；3=已在队列 */
    public static int queuePendingSummon(net.minecraft.server.level.ServerPlayer player, UUID maidId) {
        if (player == null || maidId == null
                || !(player.level() instanceof ServerLevel level)) {
            return 0;
        }
        ensureSeenLoaded(level.getServer());
        MaidSeen ls = LAST_SEEN.get(maidId);
        if (ls == null || !ls.ownerId().equals(player.getUUID())) {
            return 0;
        }
        if (ls.homeOnly()) {
            return 2; // 只有守家才顶回去；坐/骑的登记照样入队（登记里读不到载具，等她加载出来再决定）
        }
        if (PENDING_SUMMON.containsKey(maidId)) {
            return 3;
        }
        ServerLevel lvl = level.getServer().getLevel(ls.dim());
        if (lvl == null) {
            return 0;
        }
        net.minecraft.world.level.ChunkPos cp = new net.minecraft.world.level.ChunkPos(ls.pos());
        // 早期内部七百〇八：强载票也进共享池（owner 前缀 s:）——与跟随票共用票网格，
        // 必须分开计数，否则她"一边被强载、一边被会话票保载"时两边会互相撤票
        acquireTicket(level.getServer(), new TicketKey(ls.dim(), cp.toLong()),
                ownerKey(OWNER_SUMMON, maidId));
        PENDING_SUMMON.put(maidId, new PendingSummon(ls.dim(), cp, player,
                lvl.getGameTime() + 300L, true)); // 【七百九十·点2】点名单召：solo=true
        com.maidsmart.tool.PromaidLog.log("集合", "单独召回：登记表按最后出现位置强载区块 @"
                + cp.x + "," + cp.z + " dim=" + ls.dim().location().getPath());
        return 1;
    }

    /**
     * 早期内部六百九十九：登记表的 SavedData（存主世界，跨维度共享，跨重启存活）。
     * 结构与 {@code MaidAutoResurrect.AutoResurrectStore} 同款：内存为正本，
     * 写穿落盘，启动时灌回。
     */
    public static final class MaidSeenStore extends net.minecraft.world.level.saveddata.SavedData {
        private final ConcurrentHashMap<UUID, MaidSeen> seen = new ConcurrentHashMap<>();

        public MaidSeenStore() {
        }

        public MaidSeenStore(CompoundTag tag) {
            net.minecraft.nbt.ListTag list = tag.getList("seen", 10);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag c = list.getCompound(i);
                try {
                    UUID maidId = c.getUUID("maid");
                    ResourceKey<net.minecraft.world.level.Level> dim = net.minecraft.resources.ResourceKey.create(
                            net.minecraft.core.registries.Registries.DIMENSION,
                            net.minecraft.resources.ResourceLocation.parse(c.getString("dim")));
                    BlockPos pos = new BlockPos(c.getInt("x"), c.getInt("y"), c.getInt("z"));
                    UUID ownerId = c.getUUID("owner");
                    long at = c.getLong("at");
                    boolean stay = c.getBoolean("stay");
                    // 【早期内部七百九十·点2】homeOnly 是后加的字段：旧存档里没有它——
                    // 读不到就按 stay 兜底（旧档案里 stay 为真的只可能是 home/坐/骑，
                    // 当作 home 处理最多让"召她过来"多拽她一次，不会丢她）。
                    boolean homeOnly = c.contains("homeOnly") ? c.getBoolean("homeOnly") : stay;
                    String name = c.getString("name");
                    if (maidId != null && ownerId != null) {
                        seen.put(maidId, new MaidSeen(dim, pos, ownerId, at, stay, homeOnly, name));
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
        }

        public static MaidSeenStore get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            MaidSeenStore::new,
                            (t, registries) -> new MaidSeenStore(t),
                            net.minecraft.util.datafix.DataFixTypes.SAVED_DATA_RANDOM_SEQUENCES),
                    "maid_smart_maid_seen");
        }

        public void put(UUID maidId, MaidSeen s) {
            seen.put(maidId, s);
            setDirty();
        }

        public void remove(UUID maidId) {
            if (seen.remove(maidId) != null) {
                setDirty();
            }
        }

        public java.util.Map<UUID, MaidSeen> snapshot() {
            return new java.util.HashMap<>(seen);
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
            net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
            for (java.util.Map.Entry<UUID, MaidSeen> e : seen.entrySet()) {
                MaidSeen s = e.getValue();
                CompoundTag c = new CompoundTag();
                c.putUUID("maid", e.getKey());
                c.putString("dim", s.dim().location().toString());
                c.putInt("x", s.pos().getX());
                c.putInt("y", s.pos().getY());
                c.putInt("z", s.pos().getZ());
                c.putUUID("owner", s.ownerId());
                c.putLong("at", s.seenAt());
                c.putBoolean("stay", s.stayPut());
                c.putBoolean("homeOnly", s.homeOnly());
                c.putString("name", s.name() == null ? "" : s.name());
                list.add(c);
            }
            tag.put("seen", list);
            return tag;
        }
    }

    /** 早期内部七十：待召回队列（uuid → 状态）——持有强载票直到实体出现/超时
     *  【早期内部七百九十·点2】solo = 这条是玩家**指名道姓**点「召她过来」建的队（不是「一键集合」）。
     *  它决定她加载出来以后，坐姿/骑乘还算不算豁免：点名的那条不算（照拽），集合那条还按老口径。 */
    private record PendingSummon(ResourceKey<net.minecraft.world.level.Level> dim,
                                 net.minecraft.world.level.ChunkPos chunk,
                                 net.minecraft.server.level.ServerPlayer owner,
                                 long expireGameTime, boolean solo) {
    }

    private static final Map<UUID, PendingSummon> PENDING_SUMMON = new ConcurrentHashMap<>();

    /** 每 100 tick（5 秒）由 ProMaidExtension.onServerTick 调用 */
    /** 早期内部二百七十五（反馈："女仆会随时乱动导致落点不稳，但建造模式又没法
     *  一键召回，必须先解除建造——给建造模式特殊豁免，可被一键召回和单独召回"）：
     *  建造任务中的女仆召回豁免——建造行为强制 home 模式（防 女仆框架 跟随拉走），
     *  而召回链路全部豁免 home → 建造女仆恒被挡。建造女仆在召回判定中视为
     *  【可召回】：召回后她瞬移回工地继续建（teleportToWorkSite 每 tick 至多一次），
     *  落点不稳时先召回再让她自己回去，无需解除建造。 */
    private static boolean isBuildingMaid(EntityMaid maid) {
        return maid != null
                && com.maidsmart.build.BlueprintBuildExecutor.isBuildingTask(maid);
    }

    public static void tick(MinecraftServer server) {
        // 早期内部六百九十九：会话首拍把登记表从 SavedData 灌回来（排班表/召回跨重启可用）
        ensureSeenLoaded(server);
        // 早期内部七十：登记全部在场有主女仆的最后出现位置（不受下方开关限制
        // ——这是"一键集合召回未加载区块女仆"的唯一线索）
        // 早期内部六百九十：这一层同样必须先攒快照再遍历——循环体里的救援
        // teleportCore 会把女仆跨维度搬走（从本维度实体表里删实体），老版直接遍历
        // lvl.getAllEntities() 这个活视图就会把 fastutil 迭代器的槽位号读越界（同一颗雷）。
        // 早期内部八百三十九：快照来源改 MaidRoster（只攒女仆、按 20 tick 复用）——同样安全，
        // 且零女仆时不再白拷整张实体表（采样报告见 MaidRoster 类注释）。
        for (ServerLevel lvl : server.getAllLevels()) {
            for (EntityMaid maid : com.maidsmart.tool.MaidRoster.in(server, lvl)) {
                if (!maid.isAlive()) {
                    continue;
                }
                LivingEntity ow = maid.getOwner();
                if (ow != null) {
                    // 早期内部八十七c：同步快照三态豁免（home/坐姿/骑乘）
                    // 早期内部二百七十五：建造女仆豁免——建造强制 home 但可召回
                    // 【早期内部七百九十·点2】拆成两个标志：homeOnly = 只有"守家"才真的钉死
                    // （「召她过来」也不动她）；stayPut = 旧口径的"一键集合别拽"（含坐/骑）。
                    // 「召她过来」从此只认 homeOnly —— 坐着的、被我们/自己骑上载具的，
                    // 都要能被点名叫过来（详见 summonOne 里的口径说明）。
                    // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出
                    // 一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
                    boolean homeOnly = maid.isHomeModeEnable() && !isBuildingMaid(maid);
                    boolean stayPut = homeOnly
                            || maid.isMaidInSittingPose() || maid.isPassenger();
                    // 早期内部六百九十九：写穿落盘 + 记下名字（排班表「⚑ 未加载」行要用）
                    seenPut(maid.getUUID(), new MaidSeen(lvl.dimension(),
                            maid.blockPosition().immutable(), ow.getUUID(), lvl.getGameTime(),
                            stayPut, homeOnly, com.maidsmart.tool.PromaidLog.nameOf(maid)), server);
                    // 早期内部七十九：受困救援——下界基岩顶层/虚空中的女仆自动传回
                    // 存活主人身边（跨维度通用；已在主人 8 格内不触发，防屋顶住户循环）
                    // 拉开一点距离就不停传送声……蹲下、坐垫、home 模式全都固定会这样"）：
                    // 根因——救援判定只有 needsRescue（下界 y≥126 一刀切）+ 距离，没有
                    // home/坐垫/骑乘豁免（summon 系列都有，唯独救援漏了）。猪人塔女仆
                    // 故意放在基岩层（y≥126）→ 拉开距离后被每 tick 循环拽回主人身边，
                    // home 模式又把她送回基岩顶 → 无限循环。修复：坐垫/骑乘/在家模式 =
                    // 玩家明确停放，不救援（与 summonOne/summonMaidTo 同口径）。
                    if (com.maidsmart.config.MaidSmartConfig.MISC_MAID_RESCUE.get()
                            && ow.isAlive() && needsRescue(lvl, maid)
                            && !maid.isMaidInSittingPose()
                            && !maid.isPassenger()
                            && !(maid.isHomeModeEnable() && !isBuildingMaid(maid))
                            && maid.position().distanceTo(ow.position()) >= 64.0) {
                        double fromY = maid.getY();
                        if (teleportCore(maid, ow, false)) {
                            // 早期内部一百四十四：日志带上维度最低建筑高度（min=）——
                            // 救援触发即"真虚空"的现场证据，映射再错一眼可见
                            LOGGER.info("maid rescue: id={} dim={} y={} min={}->owner side",
                                    maid.getUUID(), lvl.dimension().location(), (int) fromY,
                                    lvl.getMinBuildHeight());
                        }
                    }
                }
            }
        }
        if (!com.maidsmart.config.MaidSmartConfig.MISC_MAID_CHUNK_LOAD.get()) {
            releaseAll(server);
            return;
        }
        // 1. 扫描所有维度已加载女仆，找需要挂票的。
        // 早期内部八十八【持续加载】：取消"仅异维度"限制——旧版只给跨维度女仆
        // 挂票，同维度跟随的女仆一旦落后主人超过模拟距离，所在区块卸载、AI 冻结，
        // 女仆框架 的"离主人过远自动传送"永远无法触发（反馈："无法再传送过来了；
        // 女仆所在区块应该持续加载，参考区块加载器"）。现在除三态豁免
        // （home/坐姿/骑乘 = 玩家明确停放，冻结无碍）外全部持续加载。
        Map<UUID, TicketKey> wanted = new java.util.HashMap<>();
        // 早期内部三百四十九【排班女仆跨区块加载根治】（反馈："排班女仆
        // 跨区块加载似乎没生效"）：旧票是【会话级】addRegionTicket——关服
        // releaseAll 清光，重进游戏后调度只扫【已加载】女仆，远处未加载区块
        // 里的排班女仆永远扫不到、永远没票 → 她的区块在她回家之前永远不加载。
        // 排班（home 锚定 = 玩家明确让她驻守）的女仆改走 Forge 持久化强制区块
        // （net.neoforged.neoforge.common.world.chunk.ForcedChunkManager.forceChunk：票写进维度 chunks.dat，重启自动恢复
        // —— Forge reinstatePersistentChunks 会在启动时重挂）。她守家守到玩家
        // 关掉她的排班为止；普通跟随女仆维持会话票（玩家在就加载，够用）。
        java.util.Map<UUID, TicketKey> wantedPersistent = new java.util.HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            // 早期内部八百三十九：来源改 MaidRoster（只攒女仆、按 20 tick 复用）——挂票只需女仆
            for (EntityMaid maid : com.maidsmart.tool.MaidRoster.in(server, level)) {
                if (!maid.isAlive()) {
                    continue;
                }
                try {
                    LivingEntity owner = maid.getOwner();
                    if (owner == null) {
                        continue; // 无主野女仆不保载
                    }
                    // 早期内部八十八b：home/坐姿/骑乘不豁免【区块加载】——三态豁免的
                    // 是传送，不是加载。停放的女仆所在区块同样保持 ticking（她只是不走动，
                    // 但周边农场/熔炉照常运转，也随时可被找到），确认的口径一致。
                    long chunk = new ChunkPos(maid.blockPosition()).toLong();
                    TicketKey key = new TicketKey(level.dimension(), chunk);
                    boolean scheduled = false;
                    try {
                        scheduled = com.maidsmart.schedule.ScheduleData.isOn(maid);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                    }
                    if (scheduled) {
                        wantedPersistent.put(maid.getUUID(), key);
                    } else {
                        wanted.put(maid.getUUID(), key);
                    }
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
        }
        // 2. 对比持票表：不再需要的撤票 / 位置变了的换票
        // 早期内部六百九十九：刚挂的票（<100 tick）先不撤——护栏见 CHUNK_TICKET_BORN 注释
        // 早期内部七百〇八：票龄护栏改判"这张【区块票】自己挂了多久"（票是区块级资源）；
        // 撤票走 releaseTicket —— 同区块还有别人要就【不撤】，这是邻居误伤那个 bug 的修复
        long nowTick = server.overworld() != null ? server.overworld().getGameTime() : 0L;
        for (Map.Entry<UUID, TicketKey> e : ACTIVE_TICKETS.entrySet()) {
            UUID id = e.getKey();
            TicketKey cur = e.getValue();
            TicketKey want = wanted.get(id);
            if (want != null && want.equals(cur)) {
                continue; // 票不变
            }
            if (want == null && ticketFresh(cur, nowTick)) {
                continue; // 这张区块票是刚挂的：实体可能还在异步加载的路上，这拍先不撤
            }
            releaseTicket(server, cur, ownerKey(OWNER_MAID, id));
            ACTIVE_TICKETS.remove(id);
        }
        // 3. 挂新票（addRegionTicket = addRegionTicket，withRadius=false 版本在 Forge 专有）
        for (Map.Entry<UUID, TicketKey> e : wanted.entrySet()) {
            TicketKey want = e.getValue();
            TicketKey cur = ACTIVE_TICKETS.get(e.getKey());
            if (want.equals(cur)) {
                continue;
            }
            // 早期内部七百〇八：先释放旧区块的持有（换区块/换维度），再申请新票
            if (cur != null) {
                releaseTicket(server, cur, ownerKey(OWNER_MAID, e.getKey()));
            }
            acquireTicket(server, want, ownerKey(OWNER_MAID, e.getKey()));
            ACTIVE_TICKETS.put(e.getKey(), want);
        }
        // 3b. 早期内部三百四十九：排班女仆的持久化强制区块（换区块/关排班自动撤；
        // forceChunk 幂等——同参数重复调用无害，区块没变就跳过）
        for (Map.Entry<UUID, TicketKey> e : wantedPersistent.entrySet()) {
            UUID id = e.getKey();
            TicketKey want = e.getValue();
            TicketKey cur = PERSISTENT_TICKETS.get(id);
            if (want.equals(cur)) {
                continue;
            }
            ServerLevel level = server.getLevel(want.dim());
            if (level == null) {
                continue;
            }
            net.minecraft.world.level.ChunkPos cp = new net.minecraft.world.level.ChunkPos(want.chunk());
            // 先撤旧票（跨区块搬家/换维度时旧票指向错误位置）
            TicketKey old = PERSISTENT_TICKETS.get(id);
            if (old != null) {
                ServerLevel oldLevel = server.getLevel(old.dim());
                if (oldLevel != null) {
                    net.minecraft.world.level.ChunkPos oldCp =
                            new net.minecraft.world.level.ChunkPos(old.chunk());
                    oldLevel.setChunkForced(oldCp.x, oldCp.z, false);
                }
            }
            // x = x / z = z（ChunkPos(long) 构造器字节码实证：低 32 位 → x）
            level.setChunkForced(cp.x, cp.z, true);
            PERSISTENT_TICKETS.put(id, want);
            com.maidsmart.tool.PromaidLog.log("跨维", "排班女仆持久化区块加载 @[" + cp.x
                    + "," + cp.z + "] dim=" + want.dim().location().getPath()
                    + "（跨重启保持，关排班自动撤）");
        }
        // 3c. 排班关掉的女仆：撤持久化票（wantedPersistent 里没有她 = 她已不在
        // 排班中——排班数据清了/开关关了/魂符收走（收走时实体 leave 事件清表））
        java.util.Iterator<Map.Entry<UUID, TicketKey>> pit = PERSISTENT_TICKETS.entrySet().iterator();
        while (pit.hasNext()) {
            Map.Entry<UUID, TicketKey> en = pit.next();
            UUID id = en.getKey();
            TicketKey cur = en.getValue();
            if (wantedPersistent.containsKey(id)) {
                continue;
            }
            ServerLevel level = server.getLevel(cur.dim());
            if (level != null) {
                net.minecraft.world.level.ChunkPos cp = new net.minecraft.world.level.ChunkPos(cur.chunk());
                level.setChunkForced(cp.x, cp.z, false);
            }
            pit.remove();
            com.maidsmart.tool.PromaidLog.log("跨维", "排班关闭/解除 → 撤持久化区块票："
                    + id);
        }
    }

    /**
     * {@link #tick} 里每 100 tick（5 秒）重新对账一次，于是她**飞着换了区块、或被复活/
     * 召回落到别的区块**之后，最长 5 秒里她的新区块是"没有票"的。落在那 5 秒里的区块只
     * 按玩家视距加载（{@code Visibility.TRACKED}，即"已加载但没在 entity-ticking"）：
     * <ul>
     *   <li>服务端这边她**不 tick** —— 客户端眼里她就是"骑在扫帚上定在空中不动"；</li>
     *   <li>一旦那一档继续掉到 {@code HIDDEN}（区块卸载），原版 {@code ChunkMap.removeEntity} 会给客户端发删包，而"新实体不补包"（早期内部五百九十六）又拦着我们自己补 —— 客户端永远没有她 = 。</li> </ul> 修法：每 tick 拿我们**自己持票表里的 UUID**（量很小）去 {@code level.getEntity(uuid)} 问一句"她现在还在不在这个区块"，换了就当场撤旧票、挂新票。全量扫描（LAST_SEEN/ 受困救援/持久票）仍然留在 {@link #tick} 的 5 秒节奏里，一个字节没动。 <p>空表直接返回，平时零成本。
     */
    public static void followTickets(MinecraftServer server) {
        if (ACTIVE_TICKETS.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, TicketKey> e : ACTIVE_TICKETS.entrySet()) {
            TicketKey cur = e.getValue();
            ServerLevel level = server.getLevel(cur.dim());
            if (level == null) {
                continue;
            }
            Entity en;
            try {
                en = level.getEntity(e.getKey());
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                continue;
            }
            if (!(en instanceof EntityMaid maid) || !maid.isAlive() || maid.isRemoved()) {
                continue;
            }
            long now = new ChunkPos(maid.blockPosition()).toLong();
            if (now == cur.chunk()) {
                continue; // 区块没变：什么都不做（绝大多数 tick 走这一支）
            }
            try {
                // 早期内部七百〇八：换区块 = 释放旧持有 + 申请新票（引用计数，不直接 add/remove）
                releaseTicket(server, cur, ownerKey(OWNER_MAID, e.getKey()));
                TicketKey next = new TicketKey(cur.dim(), now);
                acquireTicket(server, next, ownerKey(OWNER_MAID, e.getKey()));
                ACTIVE_TICKETS.put(e.getKey(), next);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
        }
    }

    /**
     * 【早期内部六百九十八】立刻把票挪到"她现在脚下这个区块"（不等 {@link #tick} 的 5 秒对账）。
     * 两个调用者：① 可见性自愈（她的区块没在 entity-ticking 时当场补票）；
     * ② 复活/召回/跨维把她**放到别处**之后立刻补票（那几处都是一次性事件，等下个 5 秒
     * 窗口的代价就是"她在外面那几秒是个没票的女仆"）。
     * <p>只动会话票（ACTIVE_TICKETS）；排班的持久票由 {@link #tick} 的 3b 段管。
     */
    public static void ensureTicketNow(EntityMaid maid) {
        try {
            if (maid == null || !maid.isAlive() || !(maid.level() instanceof ServerLevel level)) {
                return;
            }
            long now = new ChunkPos(maid.blockPosition()).toLong();
            TicketKey cur = ACTIVE_TICKETS.get(maid.getUUID());
            if (cur != null && cur.chunk() == now && cur.dim().equals(level.dimension())) {
                return; // 票已经指对地方了
            }
            // 早期内部七百〇八：换区块/换维度 = 释放旧持有 + 申请新票（引用计数）
            if (cur != null) {
                releaseTicket(level.getServer(), cur, ownerKey(OWNER_MAID, maid.getUUID()));
            }
            TicketKey next = new TicketKey(level.dimension(), now);
            acquireTicket(level.getServer(), next, ownerKey(OWNER_MAID, maid.getUUID()));
            ACTIVE_TICKETS.put(maid.getUUID(), next);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /**
     * 【早期内部六百九十八】可见性自愈的**入口**（由 {@code ChunkMap.tick} 尾巴上的 mixin 每 tick
     * 调一次）：只遍历"本维度持票的女仆"这一张小表，交给
     * {@link MaidVisibilityGuard#check} 判"主人客户端认不认得她"。
     * <p>为什么不遍历全实体：那一层是每 tick 的，必须零成本——持票表通常只有个位数条目；
     * 空表直接返回（没人被保载时一个字节都不做）。
     */
    public static void visibilitySweep(ServerLevel level,
                                       it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object> entityMap) {
        if (ACTIVE_TICKETS.isEmpty()) {
            return;
        }
        try {
            for (Map.Entry<UUID, TicketKey> e : ACTIVE_TICKETS.entrySet()) {
                if (!e.getValue().dim().equals(level.dimension())) {
                    continue;
                }
                net.minecraft.world.entity.Entity en = level.getEntity(e.getKey());
                if (en instanceof EntityMaid maid) {
                    MaidVisibilityGuard.check(level, entityMap, maid);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /** 服务器停止/开关关闭：撤掉全部票（ProMaidExtension ServerStoppingEvent 调用）
     *  早期内部三百四十九：持久化强制区块【不在这里撤】——它要的就是跨会话
     *  存活（关游戏重进她还在守家），Forge 会把 chunks.dat 里的票自动重挂；
     *  排班关闭时 3c 段会撤。开关关闭（MISC_MAID_CHUNK_LOAD）也只停会话票：
     *  持久化票的语义是"玩家排班让她驻守"，不是"区块加载器开关"。
     *  早期内部七百〇八：本方法只在**关服/关开关**时调用（整张票网格一律作废），所以
     *  直接清池即可；运行期的撤票一律走 {@link #releaseTicket}（引用计数）。 */
    public static void releaseAll(MinecraftServer server) {
        // 早期内部七十：待召回队列一并清场
        for (PendingSummon p : PENDING_SUMMON.values()) {
            ServerLevel lvl = server.getLevel(p.dim());
            if (lvl != null) {
                try {
                    lvl.getChunkSource().removeRegionTicket(MAID_TICKET, p.chunk(), TICKET_LEVEL, Unit.INSTANCE);
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
        }
        PENDING_SUMMON.clear();
        AIR_DEFER_SINCE.clear(); // 早期内部五百五十四：滞空计时一并清场
        CHUNK_WANTERS.clear();      // 早期内部七百〇八：共享票池一并清场（下同）
        CHUNK_TICKET_BORN.clear();
        for (Map.Entry<UUID, TicketKey> e : ACTIVE_TICKETS.entrySet()) {
            TicketKey key = e.getValue();
            ServerLevel level = server.getLevel(key.dim());
            if (level != null) {
                try {
                    level.getChunkSource().removeRegionTicket(MAID_TICKET,
                            new ChunkPos(key.chunk()), TICKET_LEVEL, Unit.INSTANCE);
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
        }
        ACTIVE_TICKETS.clear();
        PERSISTENT_TICKETS.clear(); // 内存账清空（持久票留在 chunks.dat，重启后 3b/3c 与实际对齐）
    }

    /**
     * 早期内部六百九十九：server 停止时的登记表会话复位（ProMaidExtension.onServerStopping
     * 调用）——内存表清空 + 灌水标记复位；【落盘的 SavedData 不动】：它就是为跨重启
     * 而落盘的，下次 server 启动第一拍 {@link #ensureSeenLoaded} 再灌回来。
     * （integrated server 重启是同一个 JVM，静态表不清会把上个会话的残留带过去。）
     */
    public static void resetSeenSession() {
        LAST_SEEN.clear();
        SEEN_LOADED = false;
    }

    /**
     * 每 5 秒扫描一次全服女仆——存活、未坐下、未骑乘、与主人不在同一维度 →
     * teleportTo(teleportTo) 原版跨维度传送
     * （替代旧版 setRemoved+addFreshEntity 手动搬家：不走 Forge 维度事件链、 实体不重新注册，属于"假传送"）。 落点取主人身边第一个"脚下实心、站立格空气"的位置（向下最多 16 格）； 找不到可站格（主人在高空/虚空飞行）→ 本次不传，等主人落地后再跟。 坐着的女仆不拉（建造模式强制坐下 = 玩家明确想让她留在原地，见 MaidBuildBehavior.tickBuildSit）。 响应跨维度传送"）：在家/排班模式【拦截】跨维度跟随——一百三十一"home 不拦" 的旧口径反转：home = 守家，主人过门/换维度也不跟（与同维度拉回、一键集合 的口径一致）；想召回先解除她的排班/在家模式（见 summonAll）。
     */
    /**
     * 键用实体本体，随女仆卸载自动回收；`releaseAll` 时整表清空。
     */
    private static final Map<EntityMaid, Long> AIR_DEFER_SINCE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** 空中让位窗口（tick，300 = 15 秒）：距离/维度已经超线、又持续空中这么久 → 放弃让位、强拉回来 */
    private static final long MAX_AIR_DEFER = 300L;

    /**
     * 让位的本意是"别打断这一轮攻击"，而空袭女仆整个作战期间都在空中；不设上限时，
     * 这道闸对"被卡在远处/别的维度"的女仆就是**永久禁传**（实测：连着 45 分钟每 60 秒
     * 一条「重锤跃起中…不传」，客户端那边连实体都没有）。这里给一个超时窗口，
     * 超过就作废这一轮让位并清干净空袭状态。
     * @return true = 已超时，调用方继续往下走（强拉）；false = 继续让位，调用方直接 return
     */
    private static boolean airDeferAllows(EntityMaid maid, String logKey, String logText) {
        String name = com.maidsmart.tool.PromaidLog.nameOf(maid);
        long now = maid.level().getGameTime();
        Long since = AIR_DEFER_SINCE.get(maid);
        if (since == null || now - since < MAX_AIR_DEFER) {
            if (since == null) {
                AIR_DEFER_SINCE.put(maid, now);
            }
            throttledSkipLog(maid, logKey, name + " " + logText);
            return false;
        }
        // ── 超时：距离/维度已经超线、又持续空中超过窗口 → 不再让位，强拉 ──
        // 先把空袭/跃起状态清干净：否则传送把她放到主人身边后，静态表里那套
        // "跃起中/滑翔中"还会继续拦住后续的传送链（同一个坑换到新维度重演）。
        AIR_DEFER_SINCE.remove(maid);
        try {
            com.maidsmart.combat.MaidFlightKit.setGliding(maid, false);
            com.maidsmart.combat.SpearCoreCompat.stopCharge(maid);
            com.maidsmart.combat.SpearAttackBehavior.forget(maid.getUUID());
            com.maidsmart.combat.MaidFlightCombatBehavior.pauseRound(maid.getUUID());
            com.maidsmart.combat.MaidFlightCombatBehavior.forget(maid.getUUID());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
        com.maidsmart.tool.PromaidLog.log("传送", name + " 持续空中让位超过 "
                + (MAX_AIR_DEFER / 20) + " 秒（距离/维度已超线）→ 放弃本轮让位，强制拉回");
        return true;
    }

    public static void followIfCrossDimension(EntityMaid maid) {
        try {
            if (maid.isRemoved() || maid.isDeadOrDying()) {
                return; // 已移除/死亡
            }
            // 【早期内部七百一十六·点4】先于"骑乘中豁免"：她骑的是**本模组棍子绑上的坐骑**
            //  → 连人带坐骑一起处理（她同样是乘客，但玩家明确要她能跟过来；与扫帚同口径）。
            //  跨维度与同维度分别走各自那条既有链路（都不与"乘客不单独拉"冲突）。
            //  特殊载具上的她既不跨维跟随、也不连载具搬——自动链路一个字节都不碰，交还原地。
            //  （玩家手动排班表传送仍可用，走 summonOne/summonMaidTo：只传人 + 解除绑定。）
            if (com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)) {
                throttledSkipLog(maid, "special-mount-cross", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 在特殊载具（卓越前线载具 / 冰火传说龙）上，自动跨维度跟随不生效"
                        + "（只有玩家手动排班表传送会传她，且只传人不传载具）");
                return;
            }
            if (com.maidsmart.combat.RideBindManager.isRideRider(maid)) {
                LivingEntity rideOwner = maid.getOwner();
                if (rideOwner == null || !rideOwner.isAlive()) {
                    return;
                }
                if (maid.level() != rideOwner.level()) {
                    recallRideRider(maid, rideOwner); // 跨维度
                } else {
                    trySameDimPull(maid, rideOwner);  // 同维度（含骑乘分支）
                }
                return;
            }
            if (maid.isPassenger()) {
                return; // 骑乘中（乘客跨维度跟随由载具负责，不单独拉）
            }
            if (maid.isMaidInSittingPose()) {
                return; // 坐着的女仆不拉（建造强制坐下 = 玩家要她留在原地）
            }
            // 早期内部四百四十二：重锤跃起中不跨维跟随——她正跳到半空，传送会把猛击
            // 直接打断（反馈："重锤空中状态要禁止传送，否则飞到高空又被传送回来"）
            // 这两道闸的语义是"**别打断这一轮攻击**"，不是"永远别传"。可空袭女仆
            // **整个作战期间都在空中**（isAirborne = 跃起 || 飞行作战滑翔/扑击），
            // 于是她一旦落在别的维度里，这道闸就变成**永久禁传**。
            // 不传」，而客户端那边**连实体都没有**——玩家看到的是"女仆凭空消失"，
            // 只能靠排班表「召她过来」人工救回来。
            // 现在的口径：确认她**确实与主人不在同一维度**后才开始计时，持续空中超过 MAX_AIR_DEFER 就把这一轮让位作废、强拉回来（先收翅 + 清空袭 静态状态，免得把"半空状态"带过去）。同维度完全不参与计时——同维度的 远距召回由 trySameDimPull 与空袭牵引绳负责，不在这里抢。
            boolean crossDimAir;
            try {
                net.minecraft.world.entity.LivingEntity airOwner = maid.getOwner();
                crossDimAir = airOwner != null && airOwner.isAlive()
                        && maid.level() != airOwner.level();
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                crossDimAir = false;
            }
            if (com.maidsmart.combat.MaidMaceSmashBehavior.isAirborne(maid)) {
                if (!crossDimAir || !airDeferAllows(maid, "mace-air-cross",
                        "重锤跃起中，跨维度跟随不传——猛击落地后自然恢复")) {
                    return;
                }
            } else if (com.maidsmart.combat.MaidFlightKit.isFlightAirborne(maid)
                    || com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)) {
                if (!crossDimAir || !airDeferAllows(maid, "flight-air-cross",
                        "飞行作战进行中（滑翔/扑击），跨维度跟随不传——本轮攻击结束后自然恢复")) {
                    return;
                }
            } else {
                AIR_DEFER_SINCE.remove(maid); // 落地了 → 计时清零
            }
            // 早期内部一百八十五：排班/在家模式 → 跨维度也不传（旧版漏判——
            // 一百三十一口径是"home 不拦跨维"；home 女仆被拉到主人新维度，
            // 守家/排班锚点全废）。本扫描每 5 秒跑全服，节流日志防刷屏。
            // 传送跟跨维度传送、跨区块传送，远距离传送会有矛盾吗？"）：PRESERVE 标记
            // PreserveMixin），我们自己的跨维度跟随与同维度拉回链路没读它——低血/逃跑
            // 中的女仆会被跨维或远距自动传送拉回主人身边（威胁点）送死 = 矛盾。
            // 自保中一律不被自动拉回；玩家【主动一键集合】不受影响（人工意图优先）。
            if (((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(
                    com.maidsmart.combat.SelfPreservationBehavior.PRESERVE_TAG)) {
                return;
            }
            boolean scheduled = false;
            try {
                scheduled = com.maidsmart.schedule.ScheduleData.isOn(maid);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
            // 早期内部八百零三：建造/指标石临时搭建中跨维度【自动跟随】同样不传——
            // 不再借 home 压制 女仆框架 之后，这道自动跟随会把她从工地跨维度拽走（建造就地白费）。
            if (maid.isHomeModeEnable() || scheduled
                    || com.maidsmart.task.MaidWorkTags.isStationLocked(maid)
                    || com.maidsmart.build.MaidBuildBehavior.homeInert(maid)) {
                throttledSkipLog(maid, "home-cross", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 排班/在家/酿造台绑定/建造中，跨维度不传（想召回先解除排班/在家模式或等完工）");
                return;
            }
            LivingEntity owner = maid.getOwner();
            // 早期内部七十八（bug：主人下界死亡后看家女仆被传到下界基岩层上）——
            // 主人死亡期间实体仍在原位置（血量 0 但未移除），跟随链路照常触发，
            // 女仆被传到死亡点附近；死亡点在高位时向下找站立格，下界直接落在基岩
            // 顶层上面。主人不在存活状态一律不追
            if (owner == null || owner.isDeadOrDying() || !owner.isAlive()) {
                return;
            }
if (maid.level() == owner.level()) {
            // 早期内部一百三十四：同一维度 → 远距拉回兜底（女仆框架 自带"过远自动
            // 传送"只对 非home+非工作+同维度 的跟随女仆触发，且 teleportToOwner 的
            // ±3 格随机试探可能静默失败；这里统一补一道可靠的同维度远距拉回）
            trySameDimPull(maid, owner);
            return;
        }
            if (!(owner.level() instanceof ServerLevel newLevel)
                    || !(maid.level() instanceof ServerLevel oldLevel)) {
                return;
            }
BlockPos stand = findStand(newLevel,
                    new BlockPos((int) Math.floor(owner.getX()),
                            (int) Math.floor(owner.getY()),
                            (int) Math.floor(owner.getZ())));
            if (stand == null) {
                // 早期内部一百三十四：失败路径落日志（旧版静默 return——"为什么不
                // 传"完全不可见；主人在高空/虚空时先等落地，落地点出现后自动再试）
                throttledSkipLog(maid, "nostand", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 跨维度跟随：主人身边 16 格内无可站立点（高空/虚空）——等落地后再传");
                return;
            }
            // 早期内部四十四：原版跨维度传送（teleportTo = teleportTo）——内部走完整的
            // changeDimension 流程（Forge 事件链 + 实体重新注册 + 客户端维度同步），
            // 是"真传送"；旧版手动 setRemoved+addFreshEntity 会被 PersistentEntitySectionManager
            // 当成"已移除实体"处理，属于假传送
            AIR_DEFER_SINCE.remove(maid); // 早期内部五百五十四：传送成功 → 计时清零
            maid.teleportTo(newLevel, stand.getX() + 0.5, stand.getY(),
                    stand.getZ() + 0.5, java.util.Collections.emptySet(),
                    owner.getYRot(), owner.getXRot());
            // 传送后清理：摔落距离归零 + 停止旧导航 + 清残留速度
            maid.fallDistance = 0.0f;
            maid.getNavigation().recomputePath();
            maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            // 末影人传送音效（提示玩家女仆跟过来了）
            newLevel.playSound(null, stand, net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
            // 早期内部九十四：运行日志——跨维跟随事件落盘
            com.maidsmart.tool.PromaidLog.log("跨维", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 跟随主人跨维传送至 "
                    + stand.getX() + "," + stand.getY() + "," + stand.getZ());
            // 早期内部七百一十七【issue #27】：跨维传送后补属性表包（治血上限掉回 20）
            com.maidsmart.command.MaidResyncCommand.scheduleAttributeResend(maid);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /**
     * 早期内部七十：一键集合入口（SummonPacket 调用）。① 扫描全部维度在场的女仆：
     * 坐着/骑乘/在家模式（含排班自动 home）保持原位——早期内部七十八起 home 女仆恢复"不
     * 响应传送"，想召回先解除她的排班/在家模式；其余走 summonMaidTo 真传送（跨维度通用）。
     * 早期内部一千〇四【去距离限制 + 直达坐标】旧口径"已在身边 5 格内不折腾"删除：
     * 距离再近也照传，落点直达主人坐标（见 teleportDirect）。② 不在场（未加载区块）的
     * 女仆：查 LAST_SEEN 挂强载票进待召回队列，tickPending 每 tick 推进——她一出场就自动传回。
     */
    public static SummonReport summonAll(net.minecraft.server.level.ServerPlayer player) {
        int summoned = 0;
        int kept = 0;
        int failStand = 0;
        int retired = 0;
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        java.util.UUID pid = player.getUUID();
        for (ServerLevel lvl : player.level().getServer().getAllLevels()) {
            for (Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(lvl)) {
                if (!(e instanceof EntityMaid md) || !md.isAlive() || !md.isOwnedBy(player)) {
                    continue;
                }
                seen.add(md.getUUID());
                // R1503：被天使定住的女仆不参与集合，避免把冻结中的她拽出锚点
                if (com.maidsmart.angel.AngelRules.isRetired(md.getUUID())) {
                    retired++;
                    continue;
                }
                // 早期内部七十八：home（在家）模式恢复豁免——看家的不该被一键
                // 集合拽走（排班自动 home 的同理：想召回先关排班）
                // 早期内部二百七十五：建造女仆豁免——建造强制 home 但可被召回
                //（召回后瞬移回工地继续建，见 isBuildingMaid 注释）
                // 早期内部六百六十一：骑扫帚的女仆**不再按"骑乘中"豁免**——她永远是乘客，
                // 旧口径会把她永远留在原地（）。
                // 她走连人带扫帚那条路（见 recallBroomRider）；其余豁免口径一字不改。
                boolean broomRider = com.maidsmart.combat.MaidBroomKit.isBroomAirborne(md);
                // 【早期内部七百一十六·点4】骑坐骑的女仆同理：走"连人带坐骑"那条路（她也是乘客）
                boolean rideRider = com.maidsmart.combat.RideBindManager.isRideRider(md);
                // 【早期内部七百二十六·点1】特殊载具（载具外模载具 / 龙类外模龙）：**一键集合是玩家手动
                //  操作**，要能把人传来（只传人 + 解除绑定），所以它不算"停放豁免"那一档——
                //  单独一个 flag 放行，落到下面 summonMaidTo 的 special 分支。
                boolean specialRider = com.maidsmart.combat.RideBindManager.isSpecialMountRider(md);
                // 【早期内部七百四十一·点4】她自己坐上模组载具（不是我们绑的）也**不算停放豁免**：
                //
                //
                // ——她是乘客、旧判据会把她当"玩家明确停放"留下来；这一档单独放行，
                // 落到下面 summonMaidTo 的"先请她下车再传人"那支。
                boolean selfBoarded = com.maidsmart.combat.RideBindManager.isSelfBoardedModMount(md);
                // 【早期内部七百六十六】在家模式（守家）优先于上面全部"骑乘例外"：扫帚 / 坐骑 /
                // 特殊载具 / 她自己坐上去的模组载具，哪一条都不该把守家中的她拽走。旧口径把
                // home 判据塞在 "!broomRider && ..." 的**后面**，于是"扫帚模式 + 在家模式"
                // 一起开时 broomRider 抢先放行 → 正在家中巡逻/盘旋的她照样被一键集合召回
                // （玩家实测）。建造女仆的老口径不变（建造强制 home，但可被召回）。
                // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
                if (md.isHomeModeEnable() && !isBuildingMaid(md)) {
                    kept++;
                    continue;
                }
                if (!broomRider && !rideRider && !specialRider && !selfBoarded
                        && (md.isMaidInSittingPose() || md.isPassenger())) {
                    kept++;
                    continue;
                }
                // 早期内部一千〇四【去距离限制】：原"已在身边 5 格内不折腾"闸已删——
                // 距离再近也照传（人工意图优先）；落点也改直达主人坐标（见 teleportDirect）
                boolean ok = broomRider ? recallBroomRider(md, player)
                        : rideRider ? recallRideRider(md, player)
                        : summonMaidTo(md, player);
                if (ok) {
                    summoned++;
                } else {
                    failStand++;
                }
            }
        }
        // 未加载区块里的：按最后出现位置挂强载票 + 进待召回队列
        // 早期内部六百九十九：登记表已落盘——重启/重进后远处的女仆这里依然找得到
        int pending = 0;
        int reviving = 0;
        MinecraftServer server = player.level().getServer();
        ensureSeenLoaded(server);
        long now = player.level().getGameTime();
        // 早期内部一千〇一十一【/集合 召不回：LAST_SEEN 在跨维度/区块卸载的瞬间可能过期】：
        // LAST_SEEN 是每 5 秒一张快照；主人在下界被命令瞬移走、女仆留在原地时，快照可能
        // 还指着上一个维度或旧坐标。一键集合按它强载区块，她当然不会出现在那里——实测
        // 15 秒后报「没能等到」，但存档里她明明还在（女仆框架 自己的 MaidWorldData 记着
        // 412,104,236 / the_nether）。女仆框架 在女仆离场时写最后位置，这里把它当第二来源：
        // 同一只女仆两处都有且位置不同时，用时间戳较新的 女仆框架 记录修正 LAST_SEEN。
        try {
            com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData mwd =
                    com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData.get(player.level());
            long nowWall = System.currentTimeMillis();
            // 女仆框架 同一只女仆可能有历史条目：先按 entityId 取时间戳最新的一条
            Map<UUID, com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo> latest =
                    new java.util.HashMap<>();
            for (com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo info
                    : mwd.getPlayerMaidInfos(player)) {
                if (info.getEntityId() == null) {
                    continue;
                }
                com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo old =
                        latest.get(info.getEntityId());
                if (old == null || info.getTimestamp() > old.getTimestamp()) {
                    latest.put(info.getEntityId(), info);
                }
            }
            for (com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo info : latest.values()) {
                UUID mid = info.getEntityId();
                if (mid == null || seen.contains(mid)
                        || com.maidsmart.combat.MaidAutoResurrect.isPendingResurrect(mid)) {
                    continue;
                }
                // 一天前的旧记录只当历史，不主动召回（避免每次集合都翻出早已收起的她）；
                // 一天内的一键集合仍按 女仆框架 最后位置找——她可能已经在未加载区块里待了很久，
                // LAST_SEEN 早被超时清掉，只有这里还留着坐标。
                if (nowWall - info.getTimestamp() > 86_400_000L) {
                    continue;
                }
                net.minecraft.resources.ResourceLocation dimId =
                        net.minecraft.resources.ResourceLocation.tryParse(info.getDimension());
                if (dimId == null) {
                    continue;
                }
                net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimKey =
                        net.minecraft.resources.ResourceKey.create(
                                net.minecraft.core.registries.Registries.DIMENSION, dimId);
                net.minecraft.server.level.ServerLevel dim = server.getLevel(dimKey);
                if (dim == null || info.getChunkPos() == null) {
                    continue;
                }
                net.minecraft.core.BlockPos tpos = info.getChunkPos();
                MaidSeen old = LAST_SEEN.get(mid);
                if (old != null && old.dim().equals(dimKey) && old.pos().equals(tpos)) {
                    continue; // 两处一致，不用改
                }
                // 保留旧的停放标记（home/坐/骑），只修正位置/维度；没有旧条目则按跟随中处理
                boolean stay = old != null && old.stayPut();
                boolean homeOnly = old != null && old.homeOnly();
                String nm = info.getName() == null ? "" : info.getName().getString();
                seenPut(mid, new MaidSeen(dimKey, tpos, pid, now, stay, homeOnly, nm), server);
                com.maidsmart.tool.PromaidLog.log("集合", "按 TLM 最后位置修正登记："
                        + (nm.isEmpty() ? mid.toString() : nm) + " @"
                        + tpos.getX() + "," + tpos.getY() + "," + tpos.getZ()
                        + " dim=" + dimId);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
        for (Map.Entry<UUID, MaidSeen> en : LAST_SEEN.entrySet()) {
            MaidSeen ls = en.getValue();
            if (!ls.ownerId().equals(pid) || seen.contains(en.getKey())) {
                continue;
            }
            // 早期内部六百九十九：她已阵亡（待自动复活）——死亡时登记已清，这里是护栏：
            // 不对死者挂强载票（她的下一站是主人重生点，不是最后出现的位置）
            if (com.maidsmart.combat.MaidAutoResurrect.isPendingResurrect(en.getKey())) {
                continue;
            }
            // 早期内部八十七c：快照为 home/坐/骑 → 不强载、不建队，计入保持原位
            //（旧版会白挂强载票把区块载进来才发现要豁免，然后静默收队）
            if (ls.stayPut()) {
                kept++;
                continue;
            }
            if (PENDING_SUMMON.containsKey(en.getKey())) {
                pending++; // 已在队列（重复点集合不叠票）
                continue;
            }
            ServerLevel lvl = server.getLevel(ls.dim());
            if (lvl == null) {
                continue;
            }
            net.minecraft.world.level.ChunkPos cp =
                    new net.minecraft.world.level.ChunkPos(ls.pos());
            // 早期内部七百〇八：强载票进共享池（owner 前缀 s:，与跟随票分开计数）
            acquireTicket(server, new TicketKey(ls.dim(), cp.toLong()),
                    ownerKey(OWNER_SUMMON, en.getKey()));
            PENDING_SUMMON.put(en.getKey(),
                    new PendingSummon(ls.dim(), cp, player, now + 300L, false)); // 一键集合：solo=false
            pending++;
        }
        // 早期内部六百九十九：已阵亡、正在等自动复活的女仆——照实报数（一键集合的
        // 播报把"无法召回"变成"她什么时候回来"）
        for (UUID rid : com.maidsmart.combat.MaidAutoResurrect.pendingIdsOwnedBy(pid)) {
            if (!seen.contains(rid)) {
                reviving++;
            }
        }
        return new SummonReport(summoned, kept, failStand, pending, reviving, retired);
    }

    /** 集合结果汇总（聊天栏播报用）；reviving = 早期内部六百九十九：已阵亡待复活数 */
    public record SummonReport(int summoned, int kept, int failStand, int pending, int reviving,
                               int retired) {
    }

    /**
     * 早期内部七十：每 tick 推进待召回队列（ProMaidExtension 每tick调用；
     * 空队列零开销）。区块加载完成后女仆实体出现 → 自动传回主人身边并聊天栏
     * 回报；300 tick（15 秒）还没等到（被收回/死亡/位置失效）→ 放弃、撤票、
     * 丢弃该位置记录。
     */
    public static void tickPending(MinecraftServer server) {
        if (PENDING_SUMMON.isEmpty()) {
            return;
        }
        java.util.Iterator<Map.Entry<UUID, PendingSummon>> it =
                PENDING_SUMMON.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PendingSummon> en = it.next();
            PendingSummon p = en.getValue();
            net.minecraft.server.level.ServerPlayer owner = p.owner();
            boolean ownerGone = owner == null || owner.isDeadOrDying() || !owner.isAlive()
                    || !(owner.level() instanceof ServerLevel);
            long now = ownerGone ? 0 : ((ServerLevel) owner.level()).getGameTime();
            if (ownerGone || now > p.expireGameTime()) {
                releasePendingTicket(server, p, en.getKey());
                if (!ownerGone && now > p.expireGameTime()) {
                    try {
                        owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                "§7【集合】有一名女仆没能等到（可能已被魂符收回或不在了）"));
                    } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                    }
                    seenRemove(en.getKey()); // 早期内部六百九十九：位置多半失效，别再拿它召回（写穿落盘）
                }
                it.remove();
                continue;
            }
            // 只扫目标维度（区块刚被我们强载，实体出现就在那里）
            ServerLevel lvl = server.getLevel(p.dim());
            if (lvl == null) {
                releasePendingTicket(server, p, en.getKey());
                it.remove();
                continue;
            }
            for (Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(lvl)) {
                if (e instanceof EntityMaid md && en.getKey().equals(md.getUUID())
                        && md.isOwnedBy(owner)) {
                    // 早期内部：骑扫帚的照传（连人带扫帚，见 recallBroomRider）——不能因为「她是乘客」就把她的强载票收掉
                    boolean broomRider = com.maidsmart.combat.MaidBroomKit.isBroomAirborne(md);
                    boolean rideRider = com.maidsmart.combat.RideBindManager.isRideRider(md);
                    // 【早期内部七百二十六·点1】特殊载具（载具外模载具 / 龙类外模龙）也算"玩家手动要能召回"
                    //  那一档——与 summonAll 同口径放行，落到 summonMaidTo 的 special 分支。
                    boolean specialRider = com.maidsmart.combat.RideBindManager.isSpecialMountRider(md);
                    // 【早期内部七百四十一·点4】"她自己坐上去的模组载具"同理放行（见 summonAll 那段注释）。
                    boolean selfBoarded = com.maidsmart.combat.RideBindManager.isSelfBoardedModMount(md);
                    // 【早期内部七百六十六】在家模式（守家）优先于全部"骑乘例外"（与 summonAll 同口径）：
                    // 扫帚/坐骑/特殊载具/自坐模组载具都不该把守家中的她拽走。建造女仆的老口径不变
                    // （强制 home 但可召回——她不再进这个"保持原位"分支，直接落到下面的召回）。
                    // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出
                    // 一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
                    boolean homeKept = md.isHomeModeEnable() && !isBuildingMaid(md);
                    // 【早期内部七百九十·点2】solo（点名单召）只认 home 豁免：坐姿/骑乘/特殊载具/
                    // 自坐载具在这一档全部放行——
                    //
                    //
                    if (homeKept || (!p.solo() && !broomRider && !rideRider && !specialRider
                            && !selfBoarded && (md.isMaidInSittingPose() || md.isPassenger()))) {
                        // 早期内部七十八：强载出来才发现是 home/坐着/骑乘 → 不拽，
                        // 撤票收队（强载票只为找到她，去留按同一套豁免判定）
                        // 早期内部二百七十五：建造女仆豁免——建造强制 home 但可召回
                        if (isBuildingMaid(md)) {
                            boolean ok = summonMaidTo(md, owner);
                            String name2 = md.getDisplayName() != null ? md.getDisplayName().getString() : "女仆";
                            try {
                                owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(ok
                                        ? "§a【集合】" + name2 + " 已从未加载的区块召回"
                                        : "§c【集合】" + name2 + " 召回了但身边没有可站立点"));
                            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                            }
                            releasePendingTicket(server, p, en.getKey());
                            it.remove();
                            break;
                        }
                        // 早期内部八十七c：补播报——旧版静默收队，玩家以为集合失败
                        try {
                            String name = md.getDisplayName() != null ? md.getDisplayName().getString() : "女仆";
                            owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                    "§7【集合】" + name + " 在家模式/坐姿中，保持原位（想召回先解除她的排班/在家模式）"));
                        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                        }
                        releasePendingTicket(server, p, en.getKey());
                        it.remove();
                        break;
                    }
                    boolean ok = broomRider ? recallBroomRider(md, owner)
                            : rideRider ? recallRideRider(md, owner)
                            : p.solo() ? summonNamed(md, owner) // 【七百九十·点2】点名单召：只拽人不拽载具
                            : summonMaidTo(md, owner);
                    String name = md.getDisplayName() != null ? md.getDisplayName().getString() : "女仆";
                    try {
                        owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(ok
                                ? "§a【集合】" + name + " 已从未加载的区块召回"
                                : "§c【集合】" + name + " 召回了但身边没有可站立点"));
                    } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                    }
                    releasePendingTicket(server, p, en.getKey());
                    it.remove();
                    break;
                }
            }
        }
    }

    /** 撤掉待召回条目持有的强载票（早期内部七百〇八起走引用计数：owner 前缀 s:） */
    private static void releasePendingTicket(MinecraftServer server, PendingSummon p, UUID maidId) {
        releaseTicket(server, new TicketKey(p.dim(), p.chunk().toLong()),
                ownerKey(OWNER_SUMMON, maidId));
    }

    /**
     * 主世界 y∈[-64,319]、下界 y∈[0,255]（y=127 整层基岩天花板，站面 y≥128）、
     * 末地 y∈[0,255]。旧版虚空判定硬编码 y<-60 会误伤超平坦世界——默认超平坦
     * 的草方块顶面恰好就是 y=-60（站在地表的女仆被当成"掉出世界"反复救援）。
     * 现在虚空判定改用维度自身 getMinBuildHeight（主世界 -64 / 下界与末地 0），
     * 只有真正掉出该维度最低建筑高度才触发。下界基岩顶阈值维持 ≥126（顶层
     * 方块占 127、站面 128，与 findSafeLanding 的落点上限 124 留一格缓冲）。
     */
    private static boolean needsRescue(ServerLevel level, EntityMaid maid) {
        String dim = level.dimension().location().getPath();
        double y = maid.getY();
        if ("the_nether".equals(dim) && y >= 126.0) {
            return true; // 下界基岩顶层上方滞留（顶层方块占 y=127）
        }
        // 早期内部一百四十四【排班女仆不断瞬移根治】：旧版误用 getHeight =
        // getHeight（主世界 384）当最低建筑高度——"y < 384"对所有站立女仆恒真，
        // 受困救援把每只距主人 >8 格的女仆（含守家/排班女仆）每 5 秒拽回主人身边
        // 一次（日志实证：排班锚点 (91,-60,139) 的女仆被当成"掉出世界"循环救援）。
        // 正确映射 getMinBuildHeight = getMinBuildHeight（主世界 -64 / 下界与末地 0，
        // javap Level.getHeight 实证：未加载兜底返回 getMinBuildHeight = getMinBuildHeight），
        // 只有真正掉出维度最低建筑高度以下才触发救援。
        return y < level.getMinBuildHeight(); // 掉出本维度最低建筑高度以下 = 真虚空
    }

    /**
     * 从主人所在格附近找"站立格空气 + 脚下实心不悬空"的位置。
     * 熔岩海高架/悬崖地形正下方常无地面（悬空 100 格），直接判"无可站立点"
     * → 一键集合报"N 名因身边无可站立点未动"、跨维度跟随也卡住。现在：
     * ①原点柱向下 16（保留旧语义，落点贴主人脚下）；②再向上 12
     * （主人站在屋檐下/洞口时旁边有台面）；③水平外环半径 1~3 逐列扫描
     * （沿桥面/平台横走一格就能落脚）。
     */
    private static BlockPos findStand(ServerLevel level, BlockPos from) {
        BlockPos hit = scanColumn(level, from);
        if (hit != null) {
            return hit;
        }
        for (int r = 1; r <= 3; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    // 只扫外环（r=1 九宫格边圈 → r=2 → r=3，由近及远）
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    BlockPos h = scanColumn(level, from.offset(dx, 0, dz));
                    if (h != null) {
                        return h;
                    }
                }
            }
        }
        // 早期内部一百四十：全失败落日志（60 秒限频）——脚格/下格/头顶方块 ID
        // 直接暴露是哪个判据误杀（下界的火/火把/台阶/窄道等）
        long now = level.getGameTime();
        if (LAST_STAND_FAIL_LOG == Long.MIN_VALUE || now - LAST_STAND_FAIL_LOG >= 1200L) {
            LAST_STAND_FAIL_LOG = now;
            com.maidsmart.tool.PromaidLog.log("跨维",
                    "findStand 全失败 @(" + from.getX() + "," + from.getY() + ","
                            + from.getZ() + ") 脚格=" + idAt(level, from)
                            + " 下格=" + idAt(level, from.below())
                            + " 头顶=" + idAt(level, from.offset(0, 1, 0))
                            + "（加载=" + level.isLoaded(from) + "）");
        }
        return null;
    }

    /** 早期内部二百零五：安全落点公共入口——自保传回（SelfPreservationBehavior
     *  teleportHome/teleportHomeOnExit）复用同一判定：主人身边 16 格内（下 16/上 12 +
     *  水平环 r≤3）有可站立格才返回，否则 null（主人飞行/悬空/虚空边缘——不传，
     *  宁可她走路归队也不冒半空坠落摔死风险）。 */
    public static BlockPos findStandNear(ServerLevel level, BlockPos from) {
        return findStand(level, from);
    }

    /** 单柱扫描：从起始高度先向下最多 16 格、再向上最多 12 格，找可站立的格子。
     *  早期内部一百四十（参考 tlm_beyond_space SafeTeleportService.canStandAt）：
     *  判定从"站立格 isAir + 脚下 isSolid 满方块"放宽为"站立格/头顶碰撞箱为空 +
     *  脚下有碰撞面 + 无流体"——旧判定在下界（脚下火/火把/台阶/栅栏/1 格窄道）几乎
     *  必挂，是"一传送到下界就提示无落脚点"的根因 */
    private static BlockPos scanColumn(ServerLevel level, BlockPos col) {
        BlockPos cur = col;
        for (int i = 0; i < 16; i++) {
            if (standableCell(level, cur)) {
                return cur;
            }
            cur = cur.below();
        }
        cur = col.offset(0, 1, 0);
        for (int i = 0; i < 12; i++) {
            if (standableCell(level, cur)) {
                return cur;
            }
            cur = cur.offset(0, 1, 0);
        }
        return null;
    }

    /**
     * 早期内部一百四十：站立格可靠判定（参考 tlm_beyond_space 的 canStandAt）——
     * ① 区块已加载（不触发加载）；② 脚下有碰撞面（不限满方块——台阶/栅栏可站）；
     * ③ 站立格与头顶碰撞箱为空（火/火把/草丛等无碰撞方块不挡）；④ 站立格与头顶无
     * 流体；⑤ 命中危险表（岩浆/火）不落；⑥ 目标格无存活实体占用（防传进玩家身体
     * 被碰撞挤走，与 DangerEscapeHandler 同口径）。
     */
    private static boolean standableCell(ServerLevel level, BlockPos c) {
        try {
            if (!level.isLoaded(c)) {
                return false;
            }
            BlockPos belowPos = c.below();
            if (level.getBlockState(belowPos).getCollisionShape(level, belowPos,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()).isEmpty()) {
                return false; // 脚下无碰撞面
            }
            if (!level.getBlockState(c).getCollisionShape(level, c,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()).isEmpty()) {
                return false; // 站立格有碰撞方块
            }
            BlockPos headPos = c.offset(0, 1, 0);
            if (!level.getBlockState(headPos).getCollisionShape(level, headPos,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()).isEmpty()) {
                return false; // 头顶有碰撞方块
            }
            if (!level.getBlockState(c).getFluidState().isEmpty()
                    || !level.getBlockState(headPos).getFluidState().isEmpty()) {
                return false; // 站立格/头顶有流体
            }
            if (com.maidsmart.tool.DangerBlocks.cellDangerous(level,
                    c.getX(), c.getY(), c.getZ())) {
                return false; // 危险格不落（岩浆/火等）
            }
            net.minecraft.world.phys.AABB box =
                    new net.minecraft.world.phys.AABB(c).inflate(-0.05);
            if (!level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box).isEmpty()) {
                return false; // 格被实体占用
            }
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            return false;
        }
    }

    /** findStand 全失败诊断日志限频（gameTime） */
    private static long LAST_STAND_FAIL_LOG = Long.MIN_VALUE;

    private static String idAt(ServerLevel level, BlockPos p) {
        try {
            net.minecraft.resources.ResourceLocation rl =
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock());
            return rl == null ? "?" : rl.toString();
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return "?";
        }
    }

    /**
     * 女仆（跨维度查找任意已加载世界）。豁免口径与一键集合一致：死亡/骑乘/坐着/
     * 在家模式（排班自动 home）保持原位——想强制召回先关闭她的排班；玩家主动操作
     * 不受"干活中不拉/搭路中不拉"等自动拉回限制（人工意图优先）。
     * @return 0=不在已加载区块且无登记/不是主人的女仆；1=已传回；2=主人身边无可站立点；
     *         3=状态豁免（坐/骑/家/死亡）；4=她已阵亡待自动复活（早期内部六百九十九）；
     *         5=已按登记位置强载区块进待召回队列（早期内部六百九十九）
     */
    public static int summonOne(ServerPlayer player, String uuid) {
        try {
            if (player == null || uuid == null || uuid.isEmpty()) {
                return 0;
            }
            java.util.UUID uid = java.util.UUID.fromString(uuid);
            EntityMaid maid = null;
            for (ServerLevel lvl : player.level().getServer().getAllLevels()) {
                net.minecraft.world.entity.Entity e = lvl.getEntity(uid);
                if (e instanceof EntityMaid m && m.isAlive()) {
                    maid = m;
                    break;
                }
            }
            if (maid == null) {
                // 早期内部六百九十九：她不在实体表里——①先问是不是"待复活"（死亡窗口照实报）；
                // ②再按登记的最后出现位置强载区块 + 进待召回队列（一键召回从此对"复活在
                // 重生点的远处女仆/重启后未加载的女仆"都真正可用）
                if (com.maidsmart.combat.MaidAutoResurrect.isPendingResurrect(uid)) {
                    return 4;
                }
                int q = queuePendingSummon(player, uid);
                if (q == 1 || q == 3) {
                    return 5;
                }
                if (q == 2) {
                    return 3; // 登记是停放态（home/坐/骑）——与在场女仆同口径
                }
                return 0;
            }
            if (!maid.isOwnedBy(player)) {
                return 0; // 非主人的女仆（安全兜底）
            }
            if (com.maidsmart.angel.AngelRules.isRetired(maid.getUUID())) {
                return 6; // R1503：被天使定住——冻结链接管，排班表不能拽她
            }
            if (maid.isRemoved() || maid.isDeadOrDying()) {
                return 3; // 死亡/已移除——与一键集合同口径
            }
            // 【早期内部七百六十六】在家模式（守家）→ 状态豁免，优于下面全部"骑乘例外"（扫帚 / 坐骑 /
            // 特殊载具 / 自坐模组载具）。旧口径把 home 判据放在那些例外**之后**，于是"扫帚模式 +
            // 在家模式"一起开时，正在家中巡逻/盘旋的她照样被"召她过来"拽走（玩家实测）。
            // 她从驾驶座上拽下来」（「一键集合则是连人带载具一起」）——守家只该钉住站在家里的她；
            // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
            // 人一旦上了载具，手动点名要她过来就放行（落到下面各支）。
            if (maid.isHomeModeEnable() && !isBuildingMaid(maid)) {
                return 3;
            }
            // 早期内部六百六十一：骑扫帚的女仆**不再被"骑乘中"顶回去**——她本来就是乘客，
            // 旧口径会让她永远召不回（）。
            // 走连人带扫帚那条路：能一起搬就一起搬，搬不动就"就地收工 → 传她 → 她自己骑上"。
            if (com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)) {
                return recallBroomRider(maid, player) ? 1 : 2;
            }
            // 【早期内部七百二十六·点1】特殊载具（载具外模载具 / 龙类外模龙）：**只传人、不传载具**，
            //  且传送前先**解除绑定 + 清除标记**（
            //
            if (com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)) {
                com.maidsmart.combat.RideBindManager.detachForSpecialTeleport(maid);
                return teleportDirect(maid, player) ? 1 : 2;
            }
            // 【早期内部七百四十一·点4】她**自己**坐上模组载具（不是我们绑的）：
            //
            //
            // 下来（只下鞍、不碰任何我们自己的标记），再走下面那条普通"传人"的链路。
            if (com.maidsmart.combat.RideBindManager.isSelfBoardedModMount(maid)) {
                com.maidsmart.combat.RideBindManager.dismountSelfBoarded(maid);
                return teleportDirect(maid, player) ? 1 : 2;
            }
            // 【早期内部七百一十六·点4】骑坐骑的女仆同理：连人带坐骑一起搬（"她们也可以被传送过来"）
            if (com.maidsmart.combat.RideBindManager.isRideRider(maid)) {
                return recallRideRider(maid, player) ? 1 : 2;
            }
            // 【早期内部七百九十·点2】「召她过来」从此**不再**按坐姿/普通骑乘顶回去：
            // 「召她过来应该要少几个豁免（指名道姓地要她过来），比如可以把骑乘/坐下来女仆
            // 直接拽过来（但是只拽人不拽载具），只有 home 模式不会」。
            // 上一行的 716 档（指挥棒绑的坐骑）仍然连人带坐骑搬——那是玩家自己绑的配对，
            // 与"她随手坐上去的船/矿车"不是一回事；这里兜的是**没有我们标记的普通载体 +
            // 坐姿**：请她下车（或直接起身）后只传她一个人。home（守家）已在最前面挡掉。
            return summonNamed(maid, player) ? 1 : 2;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return 0;
        }
    }

    /**
     * 【早期内部七百九十·点2】点名单召（「召她过来」）的完整阶梯：**只拽人、绝不搬走别人绑好的载具**。
     * <p>
     * <p>与 {@link #summonMaidTo}（一键集合同口径）的差别只有一处：**坐姿与普通载具乘客
     * 不再豁免**。优先级顺序与 {@code summonMaidTo} 逐条对齐，只有最后那一关换掉：
     * <ol>
     *   <li>home（守家）→ 不传（唯一保留的豁免）；</li> <li>骑扫帚 → 连人带扫帚（她永远是乘客，走 661 那一档）；</li> <li>特殊载具（载具外模载具 / 龙类外模龙）→ 先干净解绑、只传人（726）；</li> <li>她自己坐上去的模组载具 → 先请她下来、只传人（741）；</li> <li>指挥棒绑的坐骑 → 连人带坐骑（716，玩家自己绑的配对，不算"随手坐上去"）；</li> <li><b>坐姿 / 普通载具乘客（船、矿车、椅子这类没有我们标记的载体）→ 请她下来 后只传她一个人</b>，载体留在原地——这一关就是本批新增的"只拽人不拽载具"。</li> </ol> @return true = 她已落在主人身边
     */
    private static boolean summonNamed(EntityMaid maid, LivingEntity owner) {
        if (maid == null || owner == null || !owner.isAlive()) {
            return false;
        }
        if (maid.isRemoved() || maid.isDeadOrDying()) {
            return false;
        }
        // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
        if (maid.isHomeModeEnable() && !isBuildingMaid(maid)) {
            return false; // 守家：站在家里的她唯一保留的豁免
        }
        if (com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)) {
            return recallBroomRider(maid, owner);
        }
        if (com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)) {
            com.maidsmart.combat.RideBindManager.detachForSpecialTeleport(maid);
            return teleportDirect(maid, owner);
        }
        if (com.maidsmart.combat.RideBindManager.isSelfBoardedModMount(maid)) {
            com.maidsmart.combat.RideBindManager.dismountSelfBoarded(maid);
            return teleportDirect(maid, owner);
        }
        if (com.maidsmart.combat.RideBindManager.isRideRider(maid)) {
            return recallRideRider(maid, owner);
        }
        if (maid.isPassenger()) {
            try {
                maid.stopRiding(); // 只拽人：载体（船/矿车/椅子）留在原地
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
        }
        return teleportDirect(maid, owner);
    }

    /**
     * 排班表列表页「一键集合」按钮调用；复用真传送链路
     * （teleportTo 原版 teleportTo + 摔落/导航/速度清理 + 末影人音效）。
     * 早期内部五百四十六：人工传送强制落点（无视地块、可空中）；
     * 早期内部一千〇四【直达坐标】：落点改主人坐标本身（见 teleportDirect）。
     * @return true = 传送成功；false = 女仆状态异常 / 主人不可达
     */
    public static boolean summonMaidTo(EntityMaid maid, LivingEntity owner) {
        // 咽喉点判定（早期内部七十八）：home（在家）模式不被任何传送打扰——守家钉死；
        // 主人非存活不传（防传到死亡点/基岩顶）
        if (maid.isRemoved() || maid.isDeadOrDying()) {
            return false; // 已移除 / 死亡
        }
        // 【早期内部七百六十六】守家钉死：home（在家）模式优于下面全部"骑乘例外"——旧口径把
        // home 判据放在那些例外**之后**，"扫帚模式 + 在家模式"一起开时她照样被传走。
        // 早期内部九百二十五：守家（门禁）按玩家要求恢复钉死口径——九百二十四 给骑乘者的让位会牵连出一堆问题（家里那只被拖走、载具链路半路断掉），撤销；要召回骑在载具上的她请先解除在家模式。
        if (maid.isHomeModeEnable() && !isBuildingMaid(maid)) {
            return false;
        }
        // 早期内部六百六十一：骑扫帚的走"连人带扫帚"那条（她永远是乘客，旧口径 = 永久豁免）
        if (com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)) {
            return owner.isAlive() && recallBroomRider(maid, owner);
        }
        // "她自己坐上去的模组载具"：本方法服务**「一键集合」**，玩家定的口径是**连人带载具一起**
        // 收回来（「一键集合则是连人带载具一起」）。旧版这两档是"只传人、把载具留在原地"（726/741）
        // ——那是「召她过来」（summonNamed）该有的口径。这里改走 recallRideRider 那条"解开乘客
        // 关系 → 搬载具 → 搬她 → 重新落座"的连人带载具链路（与 716 档指挥棒坐骑同一段代码）。
        if (com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)
                || com.maidsmart.combat.RideBindManager.isSelfBoardedModMount(maid)) {
            return owner.isAlive() && recallRideRider(maid, owner);
        }
        // 【早期内部七百一十六·点4】骑坐骑的女仆同理：连人带坐骑一起搬
        if (com.maidsmart.combat.RideBindManager.isRideRider(maid)) {
            return owner.isAlive() && recallRideRider(maid, owner);
        }
        if (maid.isPassenger()) {
            return false; // 骑乘中（别的载具：船/矿车/椅子——玩家明确停放，不拉）
        }
        // 早期内部二百七十五：建造女仆可召回（建造强制 home 但召回豁免）
        // 【早期内部七百六十六】home 那一半已提到本方法最前面（守家优于骑乘例外），这里只剩主人存活。
        if (!owner.isAlive()) {
            return false;
        }
        return teleportDirect(maid, owner);
    }

    /**
     * （调用方 = {@code com.maidsmart.combat.MaidFlightRecall}，挂在 core 行为上每 tick 一次）。
     * 落点口径 = {@link #teleportCore} 的 {@code force = true}（强制 + 无视地块 + 可空中）；
     * 早期内部 起人工传送改走 teleportDirect 直达坐标、不再经这里，但同为"人必须回来"的强制语义。
     * 与 {@link #summonMaidTo} 的唯一差别是**不查 home（在家）模式**：本入口只在她"正在空中"
     * 时被调用（MaidFlightRecall 把关），停放的语义已被"她飞起来了"本身打破；而排班表会自动给
     * 女仆锚定 home，若照抄那道门，恰恰是"用了排班的那批女仆永远召不回"——正是用户报的场景。 @return true = 传送成功
     */
    public static boolean recallFromFlight(EntityMaid maid, LivingEntity owner) {
        if (maid == null || owner == null) {
            return false;
        }
        if (maid.isRemoved() || maid.isDeadOrDying() || maid.isPassenger()) {
            return false; // 已移除 / 死亡 / 骑乘中
        }
        if (!owner.isAlive()) {
            return false; // 主人非存活：没有可传的目标（防传到死亡点/基岩顶）
        }
        // 【早期内部七百二十四】悬空鞍位（龙）：她**不是乘客**，上面那道 isPassenger 拦不住她。
        // 空袭牵引绳/召回一旦把她传走，龙留在原地而她本该挂在鞍位上 → 与 followIfCrossDimension
        // 同口径：先干净解除（还原重力 / 龙的行动档），再单独传她一个人。
        if (com.maidsmart.combat.RideBindManager.isDragonChairRider(maid)) {
            com.maidsmart.combat.RideBindManager.releaseDragonChairForTravel(maid);
        }
        return teleportCore(maid, owner, true);
    }

    /**
     * <p>
     * 守家的语义是"待在家里"，所以守家期间这条绳的距离基准与落点都换成她的工作区圈心
     * （口径 = {@code com.maidsmart.follow.WorkAreaClamp.homeAnchor}），主人走多远都不再是
     * 把守家女仆拽走的理由。落点算法与 {@link #recallFromFlight} 完全同一支（{@link #standSpotAt}），
     * 只是锚点从"主人"换成"圈心"。
     * <p>在这里**不查主人存活性**：这一档根本不需要主人——圈心是实体数据里的坐标， 主人死了/下线了，守家的她也该回到岗位上（旧版那一句 {@code owner.isAlive()} 是给 "传到主人身边"把关的，对"传回岗位"没有意义）。
     */
    public static boolean recallFromFlightTo(EntityMaid maid, BlockPos anchor) {
        if (maid == null || anchor == null) {
            return false;
        }
        if (maid.isRemoved() || maid.isDeadOrDying() || maid.isPassenger()) {
            return false; // 已移除 / 死亡 / 骑乘中
        }
        // 【早期内部七百二十四】悬空鞍位（龙）：同 recallFromFlight——先干净解除再单独传她。
        if (com.maidsmart.combat.RideBindManager.isDragonChairRider(maid)) {
            com.maidsmart.combat.RideBindManager.releaseDragonChairForTravel(maid);
        }
        if (!(maid.level() instanceof ServerLevel dest)) {
            return false;
        }
        BlockPos stand = standSpotAt(dest, anchor, true);
        if (stand == null) {
            return false;
        }
        return teleportCoreTo(maid, dest, stand, maid.getYRot(), maid.getXRot());
    }

    /**
     * <p>
     * 不能一起传送，就用上面这个来。而不是直接反馈，没有办法传送。」
     * <p>── 为什么不能"直接传送她" ──
     * {@code Entity.teleportTo(ServerLevel, …)}（{@link #teleportCore} 用的那一支）内部第一件事就是
     * {@code unRide()}：她当场被从扫帚上踹下来，扫帚留在原地漂着、人落到主人身边——玩家看到的是
     * "传送一下扫帚就没了"（那把扫帚还记在 {@code MaidBroomDrive} 的欠账表里，要等收工才回背包）。 所以顺序必须是四步：**解开乘客关系 → 搬扫帚 → 搬她 → 重新落座**，四步在同一个 tick 内做完 （中间不 tick，客户端只看到一次瞬移）。 <p>── 一起搬不动时（跨维度 / 落座失败）── 玩家给的那条兜底正好派上用场：**就地收工**（{@code MaidBroomDrive.dismount(maid)} 把扫帚精确 还回她背包）→ 只传送她一个人 → 下一 tick 扫帚模式自己再从背包里取出来骑上。任务**始终不换** （所以玩家设想的"先切空闲、搬完再切回来"并不需要：换任务会重建 brain、还会把扫帚收进背包， 而这条兜底路径已经天然做出了那件事的结果）。这一段与「一键集合」对普通女仆的口径一致： 先尽力，实在不行也要把人弄回来——绝不回一句"没办法传送"。 @return true = 她已经（连扫帚或收工后）落在主人身边
     */
    public static boolean recallBroomRider(EntityMaid maid, LivingEntity owner) {
        if (maid == null || owner == null || !owner.isAlive()) {
            return false;
        }
        try {
            if (!(owner.level() instanceof ServerLevel dest)) {
                return false;
            }
            // 早期内部一千〇四【直达坐标】：载具落点 = 主人所在格（不再 findStand 向下找）
            BlockPos stand = ownerBlock(owner);
            if (stand == null) {
                return false;
            }
            return broomRiderTo(maid, dest, stand, owner.getYRot(), owner.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * <p>
     * 与 {@link #recallFromFlightTo} 同一取舍：守家的语义是"待在家里"，所以守家期间这条绳
     * 的距离基准与落点都换成她的工作区圈心。四步搬运（解开乘客关系 → 搬扫帚 → 搬她 →
     * 重新落座）与 {@link #recallBroomRider} **同一段代码**（{@link #broomRiderTo}），
     * 只有落点算的锚点不同。
     * @return true = 她已经（连扫帚）落在工作区里
     */
    public static boolean recallBroomRiderTo(EntityMaid maid, BlockPos anchor) {
        if (maid == null || anchor == null) {
            return false;
        }
        try {
            if (!(maid.level() instanceof ServerLevel dest)) {
                return false;
            }
            BlockPos stand = standSpotAt(dest, anchor, true);
            if (stand == null) {
                return false;
            }
            return broomRiderTo(maid, dest, stand, maid.getYRot(), maid.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 【早期内部七百一十一】把（连人带扫帚）搬到**指定格**——烫伤脱困用。
     *
     * <p>与 {@link #recallBroomRiderTo} 的唯一区别：落点**已由调用方算好**（"最近的空气格"），
     * 不再走 {@code standSpotAt → findStand}——那会从锚点向下扫最多 16 格、把她拽到更远的
     * 地面上去，而不是"最近的那一格"。四步搬运复用 {@link #broomRiderTo}，不另抄一份。
     */
    public static boolean relocateBroomRiderToCell(EntityMaid maid, BlockPos cell) {
        if (maid == null || cell == null) {
            return false;
        }
        try {
            if (!(maid.level() instanceof ServerLevel dest)) {
                return false;
            }
            return broomRiderTo(maid, dest, cell, maid.getYRot(), maid.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 搬运本体（落点已定）：「解开乘客关系 → 搬扫帚 → 搬她 → 重新落座」，四步在同一个 tick 内做完。
     * 两条扫帚牵引绳（主人 / 工作区）共用这一份——别处不要再抄第二份。
     */
    private static boolean broomRiderTo(EntityMaid maid, ServerLevel dest, BlockPos stand,
                                        float yRot, float xRot) {
        try {
            com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom broom =
                    com.maidsmart.combat.MaidBroomKit.ridingBroom(maid);
            if (broom != null) {
                try {
                    // 先解开乘客关系：teleportTo 内部也会 unRide，但"先搬扫帚"这一步做完时
                    // 她已经不是乘客了，才轮得到"重新落座"那一步有一个干净的前提
                    maid.stopRiding();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
                try {
                    // 扫帚先走。跨维度这一下会让旧实体退场、新实体入场（同 UUID）——
                    // 下面按 UUID 重新取回，所以同维度/跨维度走的是同一段代码
                    broom.teleportTo(dest, stand.getX() + 0.5, stand.getY(),
                            stand.getZ() + 0.5, java.util.Collections.emptySet(),
                            broom.getYRot(), broom.getXRot());
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
            if (!teleportCoreTo(maid, dest, stand, yRot, xRot)) {
                return false;
            }
            if (broom != null) {
                com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom at =
                        broomAt(dest, broom.getUUID());
                if (at != null) {
                    try {
                        at.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO); // 落点静止：别带着旧速度飞出去
                        com.maidsmart.combat.MaidBroomDrive.clearIntent(at);
                        // force 落座：与 MaidBroomDrive.ensureMounted 同一支（跳过 canRide 判定）
                        // R1386：本模组自己的传送还原，给天使开放行条
                        com.maidsmart.angel.AngelRidePermit.begin();
                        try {
                            maid.startRiding(at, true);
                        } finally {
                            com.maidsmart.angel.AngelRidePermit.end();
                        }
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                    }
                }
            }
            return true;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 扫帚传送后按 UUID 把它取回来：同维度就是原来那个实体；跨维度是 {@code changeDimension}
     * 造出来的新实例（同 UUID、新对象），所以一律按 UUID 查——不缓存旧引用。
     */
    private static com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom
    broomAt(ServerLevel dest, java.util.UUID id) {
        try {
            net.minecraft.world.entity.Entity e = dest.getEntity(id);
            if (e instanceof com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom b
                    && b.isAlive()) {
                return b;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
        return null;
    }

    /**
     * <p>结构照搬 {@link #broomRiderTo}（四步在同一个 tick 内做完）：**解开乘客关系 → 搬坐骑 →
     * 搬她 → 重新落座**。原因与扫帚完全同一条：{@code Entity.teleportTo} 内部第一件事是
     * {@code unRide()}——直接传她 = 她当场被从坐骑上踹下来，坐骑留在原地成孤儿。
     * <p>与扫帚版的唯一差别：这里的坐骑就是**世界里一只普通生物**——搬完按 UUID 重新取回它、
     * 清速度、再 {@code startRiding(force)} 落座。跨维度会走 {@code changeDimension}（同 UUID
     * 新实例），所以一律按 UUID 取回，不缓存旧引用。
     */
    public static boolean recallRideRider(EntityMaid maid, LivingEntity owner) {
        if (maid == null || owner == null || !owner.isAlive()) {
            return false;
        }
        try {
            if (!(owner.level() instanceof ServerLevel dest)) {
                return false;
            }
            // 早期内部一千〇四【直达坐标】：载具落点 = 主人所在格（不再 findStand 向下找）
            BlockPos stand = ownerBlock(owner);
            if (stand == null) {
                return false;
            }
            return rideRiderTo(maid, dest, stand, owner.getYRot(), owner.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /** 【早期内部七百一十六·点4】"连人带坐骑送回**她的工作区**"那一档（守家骑乘牵引绳），落点锚点不同 */
    public static boolean recallRideRiderTo(EntityMaid maid, BlockPos anchor) {
        if (maid == null || anchor == null) {
            return false;
        }
        try {
            if (!(maid.level() instanceof ServerLevel dest)) {
                return false;
            }
            BlockPos stand = standSpotAt(dest, anchor, true);
            if (stand == null) {
                return false;
            }
            return rideRiderTo(maid, dest, stand, maid.getYRot(), maid.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 搬运本体（落点已定）：「解开乘客关系 → 搬坐骑 → 搬她 → 重新落座」，四步同一个 tick。
     * 与 {@link #broomRiderTo} 同构——别处不要再抄第二份。
     */
    private static boolean rideRiderTo(EntityMaid maid, ServerLevel dest, BlockPos stand,
                                       float yRot, float xRot) {
        try {
            net.minecraft.world.entity.Entity mount = maid.getVehicle();
            if (mount == null || mount instanceof EntityMaid) {
                return false;
            }
            boolean sameDim = mount.level() == dest;
            java.util.UUID mountId = mount.getUUID();
            try {
                maid.stopRiding(); // 先解开乘客关系（teleportTo 内部也会 unRide，这里给后续一个干净前提）
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
            try {
                mount.teleportTo(dest, stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5,
                        java.util.Collections.emptySet(), mount.getYRot(), mount.getXRot());
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            }
            if (!teleportCoreTo(maid, dest, stand, yRot, xRot)) {
                return false;
            }
            net.minecraft.world.entity.Entity at = sameDim ? mount : entityAt(dest, mountId);
            if (at != null && at.isAlive()) {
                try {
                    at.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    // R1386：本模组自己的携载传送，给天使开放行条
                    com.maidsmart.angel.AngelRidePermit.begin();
                    try {
                        maid.startRiding(at, true); // force 落座：与 RideBindManager.bind 同一支
                    } finally {
                        com.maidsmart.angel.AngelRidePermit.end();
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
                }
            }
            return true;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /** 传送后按 UUID 取回一只普通实体（跨维度是 changeDimension 造出的新实例） */
    private static net.minecraft.world.entity.Entity entityAt(ServerLevel dest, java.util.UUID id) {
        try {
            return dest.getEntity(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
            return null;
        }
    }

    /**
     * home 模式也要能被捞回来（基岩顶不是家）；主人存活性由调用方保证。早期内部一千〇四
     * 起排班表人工传送不再走这里（改 teleportDirect 直达坐标）。
     * @param force 早期内部五百四十六【强制 + 无视地块】：主人身边找不到可站立格时，
     *              不再拒绝，而是把女仆直接放在**主人当前所在格**（主人飞在高空 / 悬在虚空 /
     *              站在岩浆边也照传）；force=true 现由"她正在空中"的自动召回
     *              （{@link #recallFromFlight}）使用；受困救援 / 远距拉回走 false，保持"宁可她走路归队也不冒半空坠落风险"的老口径。
     */
    private static boolean teleportCore(EntityMaid maid, LivingEntity owner, boolean force) {
        try {
            if (!(owner.level() instanceof ServerLevel dest)) {
                return false;
            }
            BlockPos stand = standSpot(dest, owner, force);
            if (stand == null) {
                return false; // 非强制路径：主人身边 16 格内无可站立点 → 宁可不传
            }
            return teleportCoreTo(maid, dest, stand, owner.getYRot(), owner.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 落点：主人身边 16 格内找可站立的格子；找不到时 {@code force=true} 退到「主人所在格」，
     * {@code force=false} 返回 null（宁可不传）。
     *
     * <p>【为什么从 teleportCore 里抽出来】早期内部 的「连人带扫帚」那条路（{@link #recallBroomRider}）
     * 必须把**扫帚和她放在同一个落点**上——各算各的会出现"人在主人脚边、扫帚在 3 格外"，
     * 落座后那一下瞬移比不传还难看。落点口径只有一处，两条路共用。
     */
    private static BlockPos standSpot(ServerLevel dest, LivingEntity owner, boolean force) {
        return standSpotAt(dest, ownerBlock(owner), force);
    }

    /** 早期内部一千〇四【直达坐标】：主人所在格——人工传送（含扫帚/坐骑的载具落点）
     *  一律落这里；旧口径经 findStand 在他身边 16 格内找可站立格，会偏出去几格。 */
    private static BlockPos ownerBlock(LivingEntity owner) {
        return new net.minecraft.core.BlockPos(
                (int) Math.floor(owner.getX()),
                (int) Math.floor(owner.getY()),
                (int) Math.floor(owner.getZ()));
    }

    /**
     * 【早期内部六百九十二】落点口径的"按坐标"版本：主人身边那一条（{@link #standSpot}）现在直接委托到这里。
     * <p>为什么需要它：守家女仆的两条牵引绳（空袭 / 扫帚）拉回来的**不是她主人、是她的工作区**
     * （见 {@code MaidBroomRecall.tick} / {@code MaidFlightRecall.tick} 里那段因果），而工作区圈心
     * 是个 {@code BlockPos}、没有实体可以问。落点算法一个字没变（{@link #findStand} 找一个可站立的
     * 格子，找不到且允许强制时就落在锚点本身那一格），只是把"锚点从哪来"这一层抽出来——
     * 免得为工作区再抄第二份落点判定。
     */
    private static BlockPos standSpotAt(ServerLevel dest, BlockPos anchor, boolean force) {
        if (anchor == null) {
            return null;
        }
        BlockPos stand = findStand(dest, anchor);
        if (stand == null && force) {
            // 强制落点 = 锚点所在格。可能悬空（主人在飞 / 圈心在虚空边），这正是
            // "无视地块、可以空中传送"的意思：她要出现在锚点旁边，而不是被留在原地。
            stand = anchor;
        }
        return stand;
    }

    /**
     * 传送本体（按格落点）：扫帚/坐骑的四步搬运落点都是 BlockPos，走这里委托到格心；
     * 人工"直达坐标"走 {@link #teleportDirect}。清场+到达校验只留 teleportToExact 一份。
     */
    private static boolean teleportCoreTo(EntityMaid maid, ServerLevel dest, BlockPos stand,
                                          float yRot, float xRot) {
        return teleportToExact(maid, dest, stand.getX() + 0.5, stand.getY(),
                stand.getZ() + 0.5, yRot, xRot);
    }

    /**
     * 早期内部一千〇四【直达坐标】：人工传送落点 = /tp 到目标坐标本身——不加格心
     * 修正、不再 findStand 找可站立格（主人飞在空中也照传）。集合 / 召她过来 / 去她
     * 身边都走这一支；主人存活性由调用方保证。
     */
    private static boolean teleportDirect(EntityMaid maid, LivingEntity owner) {
        try {
            if (!(owner.level() instanceof ServerLevel dest)) {
                return false;
            }
            return teleportToExact(maid, dest, owner.getX(), owner.getY(),
                    owner.getZ(), owner.getYRot(), owner.getXRot());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /**
     * 传送本体（落点 = 精确坐标）：清摔落 / 停导航 / 清速度 + 末影人音效。
     * 人工"直达坐标"与扫帚/坐骑"按格落点"共用——别处不要再抄第四份。
     */
    private static boolean teleportToExact(EntityMaid maid, ServerLevel dest, double x, double y,
                                           double z, float yRot, float xRot) {
        try {
            maid.teleportTo(dest, x, y, z, java.util.Collections.emptySet(), yRot, xRot);
            maid.fallDistance = 0.0f;
            // R1827：传送落点后立刻清掉挖矿/伐木的 brain 走位目标；实例 targetPos 由
            // MaidWorkBehavior 的位置跳变探针在下一拍清空并按新位置重扫。
            com.maidsmart.task.MaidWorkBehavior.clearAfterTeleport(maid);
            maid.getNavigation().recomputePath();
            maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            net.minecraft.core.BlockPos sound = new net.minecraft.core.BlockPos(
                    (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
            dest.playSound(null, sound, net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
            // 早期内部七百一十七【issue #27：远距/跨维传送后血上限掉回 20】：
            // 客户端可见的 MAX_HEALTH 只来自 ClientboundUpdateAttributesPacket，而传送
            // 这条路（同维 = 纯 moveTo 不重追踪；跨维 = 删+生成但新实体在未载区块里追踪
            // 起不来）都可能一包都不发，客户端就一直显示 女仆框架 默认的 20。这里登记下一 tick
            // 补一枪属性表（不重建实体，只补那一包）。见 MaidResyncCommand.scheduleAttributeResend。
            com.maidsmart.command.MaidResyncCommand.scheduleAttributeResend(maid);
            // ===== 早期内部八百三十三：到达校验 + 主动登记客户端重建（治「说召回来了，其实没有」）=====
            // ① 到达校验：原版 teleportTo 的返回值只代表"没被拒"，跨维度那条路还会造新实体；
            //    这里按 UUID 在目标维度早期内部一次"她在不在、离落点多远"。不达标就如实返回 false，
            //    调用方照实播报"没传到位"——旧版无条件 return true，于是"点了没反应却报成功"。
            // ② 客户端重建：同维度远距传送走的是纯 moveTo（不重新追踪），客户端插值可能冻在
            //    半路未加载区块里（早期内部七百九十九·issue #36：她能打怪能搭路、就是看不见）。
            //    那条修法原本只靠"位移跳变 > 64 格"的自动嗅探；短距离召唤（20~60 格）嗅不到
            //    → 玩家看到「已集合」却看不见她。这里**主动**登记一次延迟重建，与距离无关。
            net.minecraft.world.entity.Entity arrived = entityAt(dest, maid.getUUID());
            EntityMaid live = arrived instanceof EntityMaid am ? am : null;
            if (live == null) {
                if (maid.level() == dest) {
                    live = maid; // 同维度：取不到就量她自己的位置（UUID 索引在未可见区块里可能查不到）
                } else {
                    // 跨维度那条路造的是新实体：取不到就不能断言失败（原版已经登记了新实体）
                    return true;
                }
            }
            double dist = live.distanceToSqr(new net.minecraft.world.phys.Vec3(x, y, z));
            if (dist > 64.0) {
                return false; // 她还在老地方（原封不动）→ 传送没生效
            }
            com.maidsmart.follow.MaidTeleportRebuild.schedule(live);
            return true;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", e); return false;
        }
    }

    /** 早期内部一百三十四：跳过/失败原因落日志限频（女仆|原因 → 上次记录 gameTime，
     *  60 秒一条防刷屏——只对"本该拉但没拉"的场景留痕，正常近距离全静默） */
    private static final Map<String, Long> SKIP_LOG_SINCE = new java.util.concurrent.ConcurrentHashMap<>();

    private static void throttledSkipLog(EntityMaid maid, String reason, String msg) {
        try {
            String key = maid.getUUID() + "|" + reason;
            long now = maid.level().getGameTime();
            Long last = SKIP_LOG_SINCE.get(key);
            if (last != null && now - last < 1200L) {
                return;
            }
            if (SKIP_LOG_SINCE.size() > 4096) {
                SKIP_LOG_SINCE.clear();
            }
            SKIP_LOG_SINCE.put(key, now);
            com.maidsmart.tool.PromaidLog.log("跨维", msg);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }

    /**
     * 背景：跨区块（同维度距离过远）的自动传送此前【完全依赖 女仆框架 自带机制】——
     * 跟随任务 的 teleportToOwner 只对 非 home + 可脑动 + 主人同维度 的
     * 跟随女仆触发，且 10 次 ±3 随机试探可能全部落空（悬崖/窄道/主人飞行）而静默
     * 失败；排班自动 home 的女仆同维度更是永远不被 女仆框架 拉。这就是"修了五六次
     * 修不好"的实质：每次修的都是跨维度或区块保载，同维度远距拉回要么不存在、
     * 要么是 女仆框架 的随机静默失败。 本方法用与跨维度同款的可靠链路（findStand + teleportTo 真传送）补同维度兜底： 距离超过阈值、非守家、非坐/骑、没在干重活（挖矿/伐木/建造未暂停/烹饪酿造站桩） 就拉回主人身边。守家/干活中不拉，但会落日志说明原因（60 秒限频）——"为什么不 传"从此可见。
     */
    private static void trySameDimPull(EntityMaid maid, LivingEntity owner) {
        try {
            if (!com.maidsmart.config.MaidSmartConfig.MISC_MAID_SAME_DIM_PULL.get()) {
                return;
            }
            // 【R1118】显式「飞过去」/ 玩家正吊在她下面：不拉回。
            // teleportTo 的 unRide() 会把绳子上的玩家甩下去（= 绳子当场断），
            // 而「飞过去」本来就是一趟远行，拉到 48 格内等于永远飞不到目标。
            if (com.maidsmart.patrol.MaidTravelTarget.active(maid)
                    || com.maidsmart.combat.GunnerTetherManager.isHanging(maid)) {
                return;
            }
            // 早期内部四百四十二：重锤跃起中一律不拉回——含下面 Y 轴"搭太高"分支，
            // 都会把她从高空/冲刺路径上拽回主人身边（反馈："飞到高空又传送回来，
            // 造成战术上的失误"）。跃起 ≤5 秒自动收尾，随后自然恢复拉回。
            //
            // 早期内部五百五十四【滞空超时兜底】：与跨维度那两处同源——让位必须**有界**。
            // 先把距离算出来：她**确实该被拉回**（水平超线或竖直搭太高）才启动计时，
            // 近处的空袭让位不参与计时；超过窗口（默认 15 秒）就强拉，免得
            // "空袭女仆长期在空中"把这条链路也变成永久禁传。
            int dist0 = com.maidsmart.config.MaidSmartConfig.MISC_MAID_SAME_DIM_DIST.get();
            double dSq0 = maid.distanceToSqr(owner.getX(), owner.getY(), owner.getZ());
            boolean shouldPull = dSq0 >= (double) dist0 * dist0
                    || Math.abs(maid.getY() - owner.getY())
                        >= com.maidsmart.config.MaidSmartConfig.MISC_MAID_SAME_DIM_VERTICAL.get();
            if (com.maidsmart.combat.MaidMaceSmashBehavior.isAirborne(maid)) {
                String deferText = "重锤跃起中，不拉回——猛击落地后自然恢复";
                if (!shouldPull) {
                    throttledSkipLog(maid, "mace-air-samedim",
                            com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + deferText);
                    return; // 没到该拉的距离：纯让位，不计时
                }
                if (!airDeferAllows(maid, "mace-air-samedim", deferText)) {
                    return; // 确实该拉，但这一轮让位还没超时
                }
            } else {
                AIR_DEFER_SINCE.remove(maid); // 落地了 → 计时清零
            }
            int dist = com.maidsmart.config.MaidSmartConfig.MISC_MAID_SAME_DIM_DIST.get();
            double dSq = maid.distanceToSqr(owner.getX(), owner.getY(), owner.getZ());
            if (dSq < (double) dist * dist) {
                // 早期内部一百八十八（反馈："传送机制不检测 Y 轴。女仆搭得太高不会
                // 自己传送下来"）：3D 距离未过线但【垂直高度差】超阈值 → 按 Y 轴拉回
                // 判定继续（水平贴身、竖直搭高 30 格时 3D 距离 900 < 48²，旧版永远不触发）
                double dyAbs = Math.abs(maid.getY() - owner.getY());
                if (dyAbs < com.maidsmart.config.MaidSmartConfig.MISC_MAID_SAME_DIM_VERTICAL.get()) {
                    return; // 水平不远、垂直也不远——走路/跟随正常处理，不打扰
                }
            }
            int blocks = (int) Math.sqrt(dSq);
            // 早期内部一百八十八：Y 轴分支标记（日志措辞区分——同一条链路，同一个安全落点判定）
            boolean yPull = dSq < (double) dist * dist;
            String name = com.maidsmart.tool.PromaidLog.nameOf(maid);
            // 早期内部【早期内部四百八十七】：飞行作战进行中不拉回——含下面 Y 轴"搭太高"分支。
            // 只认滑翔位是不够的：收翅猛击会主动清滑翔位，而"飞向敌人、贴近地面"正是
            // 那一刻（
            // 等待再放烟花），一轮打完即 restore，不会永久禁传。
            // 进行中"的闸本来也会生效——但那条闸有 15 秒超时（超时就强拉，还顺带清掉滑翔位），
            // 而飞行跟随一趟最长 60 秒（MaidFlightFollowBehavior.MAX_TICKS），飞到一半被拉走
            // 就等于"一起飞"这件事当场结束。所以这里单独让位，**不计时、不设超时**：本行为自带
            // 收手（追上/超时/燃料耗尽/威胁出现），到点她自然落地，之后照常规规则处理。 （跨维度不在此列：本行为的 canStillUse 一见目标与自己不同维度就收手，不会跨维飞。）
            if (com.maidsmart.combat.MaidFlightFollowBehavior.isFollowing(maid)) {
                throttledSkipLog(maid, "flight-follow-samedim", name
                        + " 正在背鞘翅追主人（飞行跟随），不拉回——追上/超时后自然结束");
                return;
            }
            if (com.maidsmart.combat.MaidFlightKit.isFlightAirborne(maid)
                    || com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)) {
                // 早期内部五百五十四：这里距离已经确认"确实该拉"（上面两道距离判定
                // 都过了），所以让位必须有界——超时即强拉，理由与跨维度那两处同源。
                if (!airDeferAllows(maid, "flight-air-samedim",
                        "飞行作战进行中（滑翔/扑击），不拉回——本轮攻击结束后自然恢复")) {
                    return;
                }
            } else {
                AIR_DEFER_SINCE.remove(maid); // 落地了 → 计时清零
            }
            // 早期内部一百九十六：自保中不拉回（与跨维跟随同口径——低血/逃跑中拉
            // 回主人身边=送死；PRESERVE 期间由自保行为自己决定去向）
            if (((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(
                    com.maidsmart.combat.SelfPreservationBehavior.PRESERVE_TAG)) {
                throttledSkipLog(maid, "sam-dim-preserve", name
                        + " 自保中（低血/逃跑/垫高），不拉回——自保行为自己应变");
                return;
            }
            // 守家/干活中不拉，但落日志（限频）——这正是"她不回来"的可见原因
            // 早期内部八百零三：建造/指标石临时搭建中同样不拉——不再借 home 压制 女仆框架
            // 跟随之后，这道同维远距拉回会对建造女仆重新生效（她会当场离开工地）。
            if (maid.isHomeModeEnable()
                    || com.maidsmart.task.MaidWorkTags.isStationLocked(maid)
                    || com.maidsmart.build.MaidBuildBehavior.homeInert(maid)) {
                throttledSkipLog(maid, "sam-dim-home", name + " 同维度距离 " + blocks
                        + " 格但守家/酿造台绑定/建造中，不拉（想召回先解除排班/在家模式或等完工）");
                return;
            }
            // 早期内部三百一十五（反馈："怀疑是老代码作祟"——基岩层传送问题复查）：
            // 坐垫/骑乘豁免——旧版同维度拉回只有 home/干活/搭路豁免，漏了坐垫/骑乘。
            // 反馈"坐垫+跟随模式至少会在大世界传到我身边"正是这条路径：坐垫女仆在
            // 基岩层（同维度）距主人远 → 被拉回主人身边。坐垫/骑乘 = 玩家明确停放，
            // 不拉（与救援/一键集合同口径）。
            // 【早期内部七百二十六·点1】特殊载具（载具外模载具 / 龙类外模龙）上的她**一切自动传送
            //  都不生效**：同维远距拉回照旧让位（
            //
            if (com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)) {
                throttledSkipLog(maid, "special-mount-samedim", name
                        + " 在特殊载具（卓越前线载具 / 冰火传说龙）上，自动拉回不生效"
                        + "（只有玩家手动排班表传送会传她，且只传人不传载具）");
                return;
            }
            // 【早期内部七百一十六·点4】骑坐骑的女仆：距离超线时连人带坐骑拉回（她同样是乘客，
            //  旧口径"骑乘中不拉"会让她永远留在远处——与扫帚同一条理由）。放在坐/骑豁免之前。
            if (com.maidsmart.combat.RideBindManager.isRideRider(maid)) {
                if (!shouldPull) {
                    return; // 没到该拉的距离：正常跟着
                }
                if (recallRideRider(maid, owner)) {
                    com.maidsmart.tool.PromaidLog.log("骑乘指挥棒", name
                            + " 同维度距离 " + blocks + " 格（> " + dist + " 格），已连人带坐骑传送回主人身边");
                } else {
                    throttledSkipLog(maid, "ride-samedim-nostand", name
                            + " 同维度距离 " + blocks + " 格需拉回，但主人身边 16 格内无安全落点——不传（有落点后再试）");
                }
                return;
            }
            if (maid.isMaidInSittingPose() || maid.isPassenger()) {
                throttledSkipLog(maid, "sam-dim-sit", name + " 同维度距离 " + blocks
                        + " 格但坐着/骑乘中，不拉（坐垫/骑乘 = 玩家明确停放）");
                return;
            }
            if (com.maidsmart.task.BridgeUpBehavior.isTaskOccupied(maid)) {
                throttledSkipLog(maid, "sam-dim-work", name + " 同维度距离 " + blocks
                        + " 格但干活中（挖矿/伐木/建造/站桩），不打断——任务结束或空闲后再拉");
                return;
            }
            // 早期内部二百零七：搭路中的女仆【水平拉回】不执行——她正踩在自己铺的
            // 半空桥上，拉走=抽掉她脚下的桥；但 早期内部二百一十六 反馈「高度差过大
            // 强制传送没生效」——根因正是这条闸门把一百八十八的 Y 轴拉回连带拦掉：
            // "搭太高"恰恰发生在她自己垫的高柱/桥上。Y 轴分支（yPull）是把她往主人
            // 旁边【已验证的安全落点】传下来（不是拉离），且二百零七②的近距刷新保证
            // 她脚下桥块不会立刻回收——所以 Y 轴拉回在搭路中【放行】。
            if (!yPull && ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(
                    com.maidsmart.task.BridgeUpBehavior.BRIDGING_TAG)) {
                throttledSkipLog(maid, "sam-dim-bridging", name + " 正在搭路（半空结构上），"
                        + "不拉回——搭路自己会铺到主人脚边，拉走会抽掉她脚下的桥（Y 轴搭太高拉回不受此限）");
                return;
            }
            if (teleportCore(maid, owner, false)) {
                // 早期内部一百八十八：Y 轴成功路径留痕（找得到安全落点才传）
                com.maidsmart.tool.PromaidLog.log("跨维", name + (yPull
                        ? " Y 轴距离 " + (int) Math.abs(maid.getY() - owner.getY())
                        + " 格（搭太高），主人旁有安全落点 → 传送下来"
                        : " 同维度远距拉回至主人身边（原距 " + blocks + " 格）"));
            } else {
                // 早期内部一百八十八：Y 轴失败路径（无安全落点）明确"不传"，60 秒限频
                throttledSkipLog(maid, yPull ? "y-nostand" : "sam-dim-nostand", name + (yPull
                        ? " Y 轴距离 " + (int) Math.abs(maid.getY() - owner.getY())
                        + " 格需拉回，但主人身边 16 格内无安全落点——不传（有落点后再试）"
                        : " 同维度距离 " + blocks + " 格需拉回，但主人身边 16 格内无可站立点（高空/虚空）——等落地后再拉"));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidChunkLoadManager", ignored);
        }
    }
}
