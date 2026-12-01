package com.maidsmart.tool;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * 亮度与所持光源一致——套用雪傀儡套南瓜灯产生亮度的逻辑；此亮度不影响插火把"）：
 * 【诚实实现说明】1.20.1 原版【没有】实体发光机制（javap 字节码实证：SnowGolem 无
 * 任何亮度方法、Entity 无 getLightLevelDependentMagicValue、LightEngine 无实体分支——
 * "雪傀儡戴南瓜灯发光"是基岩版特性）；女仆框架 本体也无此工程。本特性用【隐藏的
 * minecraft:light 光块跟随女仆】产出真实方块光——1.20.1 上唯一可靠的动态光路径：
 * - 每 10 tick（0.5 秒）检测：主手→副手读物品方块自己的 getLightEmission（m_60739_）
 *   ——火把 14 / 灯笼 15 / 萤石 15 / 菌光体 15 / 海晶灯 15 / 灵魂火把 10 / 灵魂灯笼 10 /
 *   岩浆块 3 / 模组发光方块自动同值（0 = 无光物品直接跳过）；
 * - 有光：在女仆脚底格放 level=亮度 的隐藏光块（不可见、无碰撞、可含水），
 *   她走动时自动搬移（旧位置若仍是光块才移除——玩家自己放的光块不会被误删）；
 * - 无光：移除她的光块；进服/退服清理路径齐全（不残留）。
 * 【不影响插火把】（早期内部八百五十一口径）光块是**真实**放进世界的方块光（照明效果与
 * 炉子/篝火同源，玩家看得见），但**插火把的"够不够暗"判定不再直接读世界亮度**——被动插火把 改走 {@link #ownLightUpperBound}（她自己的贡献只按上界排除；上界以内的读数用 {@link #realSourcesAround} 盘点真实光源定夺），防刷怪的去重改走 {@link #isOwnLightBlock}。 于是她举着火把照样会在环境暗的地方顺手补一根，而环境自己就亮的房间（炉子/灯笼/玩家放的 火把）依旧不插——兑现需求里那句「此亮度不影响插火把」。 总开关：misc.heldLightMaid（默认开）。
 */
public final class MaidHeldLight {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** minecraft:light 光块——【懒解析】：类加载期（mod 启动）注册表未冻结，静态取
     *  值为 null 会让整个模块静默死亡（早期内部二百三十五根因）；改为首次 tick 时取并缓存。 */
    private static net.minecraft.world.level.block.Block lightBlock = null;
    private static boolean lightBlockTried = false;

    private static Block lightBlock() {
        if (!lightBlockTried) {
            lightBlockTried = true;
            try {
                lightBlock = ForgeRegistries.BLOCKS.getValue(
                        new net.minecraft.resources.ResourceLocation("minecraft", "light"));
            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
            }
        }
        return lightBlock;
    }

    /** LightBlock.LEVEL 属性（javap：f_153657_） */
    private static final net.minecraft.world.level.block.state.properties.IntegerProperty LEVEL_PROP =
            net.minecraft.world.level.block.LightBlock.f_153657_;

    /** 女仆 uuid → 她名下的光块位置（含维度引用；服务端 Level 对象稳定可长存） */
    private static final java.util.Map<java.util.UUID, Entry> TRACKED = new java.util.concurrent.ConcurrentHashMap<>();

    private record Entry(ServerLevel level, net.minecraft.core.BlockPos pos) {
    }

    private static boolean registered = false;
    private static int tickCounter = 0;
    private static boolean driverLoggedAlive = false;
    private static boolean driverLoggedNoBlock = false;

    private MaidHeldLight() {
    }

    /** ProMaidExtension 构造器调用（幂等） */
    public static void ensureRegistered() {
        if (registered) {
            return;
        }
        registered = true;
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(MaidHeldLight.class);
    }

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerTick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) {
            return;
        }
        if (!com.maidsmart.config.MaidSmartConfig.MISC_HELD_LIGHT_ENABLED.get()) {
            return;
        }
        if (++tickCounter % 10 != 0) {
            return; // 0.5 秒一轮
        }
        if (!driverLoggedAlive) {
            driverLoggedAlive = true;
            LOGGER.info("held-light driver: alive (ServerTick driver registered)");
        }
        if (lightBlock() == null) {
            if (!driverLoggedNoBlock) {
                driverLoggedNoBlock = true;
                LOGGER.error("held light: minecraft:light block unavailable (registry not ready?)");
            }
            return; // 光块未解析到（极早期/注册表异常）：静默跳过
        }
        net.minecraft.server.MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        try {
            java.util.Set<java.util.UUID> seen = new java.util.HashSet<>();
            for (ServerLevel level : server.m_129785_()) {
                if (level == null) {
                    continue;
                }
                for (net.minecraft.world.entity.Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(level)) {
                    if (!(e instanceof EntityMaid maid) || !maid.m_6084_()) {
                        continue;
                    }
                    int light = heldLightOf(maid, level);
                    if (light <= 0) {
                        clear(maid.m_20148_());
                        continue;
                    }
                    seen.add(maid.m_20148_());
                    net.minecraft.core.BlockPos pos = maid.m_20183_().m_7949_();
                    Entry prev = TRACKED.get(maid.m_20148_());
                    if (prev == null || prev.level() != level || !prev.pos().equals(pos)) {
                        if (prev != null) {
                            clearBlock(prev.level(), prev.pos()); // 搬移/换维：旧位先撤
                        }
                        placeBlock(level, pos, light);
                        if (LIT_LOGGED.add(maid.m_20148_())) {
                            LOGGER.info("held light: maid={} level={} pos={} (first lit)",
                                    maid.m_20148_(), light, pos);
                        }
                    } else if (level.m_8055_(pos).m_60734_() != lightBlock()) {
                        placeBlock(level, pos, light); // 被替换了（罕见）：补回
                    } else {
                        placeBlock(level, pos, light); // 光强更新（placeBlock 内部只写空气/光块格）
                    }
                    TRACKED.put(maid.m_20148_(), new Entry(level, pos));
                }
            }
            // 离线/卸载女仆（本轮没见到）→ 撤她的光块
            for (java.util.Iterator<java.util.Map.Entry<java.util.UUID, Entry>> it = TRACKED.entrySet().iterator(); it.hasNext(); ) {
                java.util.Map.Entry<java.util.UUID, Entry> te = it.next();
                if (!seen.contains(te.getKey())) {
                    clearBlock(te.getValue().level(), te.getValue().pos());
                    it.remove();
                }
            }
        } catch (Throwable t) {
            LOGGER.error("held light tick failed", t);
        }
    }

    /** 特殊光源白名单（注册名 → 光强）。早期内部二百三十九（反馈："其他光源都验证成功
     *  了，仅仅是火把/灵魂火把/红石火把这些特殊方块不行——为什么不能加个白名单"）：
     *  火把系（StandingAndWallBlockItem）与普通发光方块（标准 BlockItem）的解析
     *  路径确实有差异，白名单【优先于】通用 BlockItem 光强路径——命中即用登记值，
     *  无法解析/被换手的不干净路径全被绕过。 */
    private static final java.util.Map<String, Integer> LIGHT_WHITELIST = new java.util.HashMap<>();

    static {
        LIGHT_WHITELIST.put("minecraft:torch", 14);
        LIGHT_WHITELIST.put("minecraft:soul_torch", 10);
        LIGHT_WHITELIST.put("minecraft:redstone_torch", 7);
        LIGHT_WHITELIST.put("minecraft:lantern", 15);
        LIGHT_WHITELIST.put("minecraft:soul_lantern", 10);
        LIGHT_WHITELIST.put("minecraft:campfire", 15);
        LIGHT_WHITELIST.put("minecraft:soul_campfire", 10);
        LIGHT_WHITELIST.put("minecraft:jack_o_lantern", 15);
        LIGHT_WHITELIST.put("minecraft:glowstone", 15);
        LIGHT_WHITELIST.put("minecraft:sea_lantern", 15);
        LIGHT_WHITELIST.put("minecraft:shroomlight", 15);
        LIGHT_WHITELIST.put("minecraft:magma_block", 3);
    }

    /** 主手 → 副手：① 白名单命中直接用登记亮度（火把系等特殊光源——实测
     *  通用路径只对标准 BlockItem 成立）；② 通用路径：物品方块自身发光
     *  （m_60791_ = getLightEmission，字节码实证：BlockStateBase 构造器把
     *  Properties.lightEmission（m_60953_ 设置的 ToIntFunction）算进 f_60594_，
     *  m_60791_ 直接返回该字段——蜡烛 lit?3×数量:0、火把 14、萤石 15、岩浆块 3
     *  都走这里；木头等无发光方块 = 0）。
     *  实心返回 0、否则 1），木头是完整方块恒返回 15 → 手持任何完整方块都
     *  被当成 15 级光源。改用 m_60791_（getLightEmission）后木头 = 0 不发光。 */
    private static int heldLightOf(EntityMaid maid, ServerLevel level) {
        try {
            ItemStack main = maid.m_21205_();
            ItemStack off = maid.m_21206_();
            for (ItemStack stack : new ItemStack[]{main, off}) {
                if (stack.m_41619_()) {
                    continue;
                }
                // ① 白名单（优先）
                net.minecraft.resources.ResourceLocation key =
                        ForgeRegistries.ITEMS.getKey(stack.m_41720_());
                if (key != null) {
                    Integer w = LIGHT_WHITELIST.get(key.toString());
                    if (w != null) {
                        return Math.min(15, Math.max(1, w));
                    }
                }
                // ② 通用 BlockItem 光强（getLightEmission）
                if (!(stack.m_41720_() instanceof net.minecraft.world.item.BlockItem bi)) {
                    continue;
                }
                Block b = bi.m_40614_();
                if (b == null || b == lightBlock()) {
                    continue; // 手持光块本身不做（防止套娃自校验）
                }
                BlockState st = b.m_49966_();
                int l = st.m_60791_(); // getLightEmission（自身发光，与光照引擎同源）
                if (l > 0) {
                    return Math.min(15, Math.max(1, l));
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
        }
        return 0;
    }

    /** 她自己的隐藏光块在某一格能留下的**光度上界**（0 = 没举光源 / 已超出她的照射范围）。只读、
     *  零写入。扣"她自己那一份"这件事由调用方配合 {@link #realSourcesAround} 定夺——上界以内的
     *  读数**可能**全是她自己照的，也可能只是把真实光源盖住了（早期内部八百五十一：旧版在这里直接
     *  `raw <= 上界 → 按 0 算`，于是她刚插下的那根真火把也被当成"她自己照的"抹掉，她就在火把
     *  旁边接着插）。 */
    public static int ownLightUpperBound(EntityMaid maid, ServerLevel level, net.minecraft.core.BlockPos p) {
        try {
            Entry e = TRACKED.get(maid.m_20148_());
            if (e == null || e.level() != level) {
                return 0;
            }
            net.minecraft.world.level.block.state.BlockState st = level.m_8055_(e.pos());
            if (st.m_60734_() != lightBlock()) {
                return 0; // 她的光块已被换掉（罕见）→ 她自己没在发光
            }
            int own = st.m_61143_(LEVEL_PROP);
            int d = Math.abs(p.m_123341_() - e.pos().m_123341_())
                    + Math.abs(p.m_123342_() - e.pos().m_123342_())
                    + Math.abs(p.m_123343_() - e.pos().m_123343_());
            return Math.max(0, own - d);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
            return 0;
        }
    }

    /** 一颗**真实**光源：世界里真会发光的方块（位置 + 自身发光值）。{@link #covers} 判"它在
     *  **曼哈顿距离**口径下还能不能给某格留下 ≥ need 的方块光"——忽略遮挡的近似：隔着墙也可能
     *  算"照到"，偏保守（宁可少插一根，也不挨着已有火把再插）。 */
    public record RealSource(net.minecraft.core.BlockPos pos, int emission) {
        /** 这颗光源还能给 p 留下 ≥ need 的光吗？（发光值 − 曼哈顿距离 ≥ need） */
        public boolean covers(net.minecraft.core.BlockPos p, int need) {
            int d = Math.abs(p.m_123341_() - pos.m_123341_())
                    + Math.abs(p.m_123342_() - pos.m_123342_())
                    + Math.abs(p.m_123343_() - pos.m_123343_());
            return emission - d >= need;
        }
    }

    /** 盘点 centre 周围 reach 格（三轴 ±reach）内的**真实**发光方块——**跳过 maid 自己那颗隐藏
     *  光块**（她举着的临时照明不算"这里已经有灯了"），其余一律算数：玩家插的火把、别处女仆的光块、
     *  炉子/萤石/岩浆…。只读；一次盘点供多个格子复用（调用方每轮只盘一次）。 */
    public static java.util.List<RealSource> realSourcesAround(EntityMaid maid, ServerLevel level,
            net.minecraft.core.BlockPos centre, int reach) {
        java.util.List<RealSource> out = new java.util.ArrayList<>();
        try {
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dy = -reach; dy <= reach; dy++) {
                    for (int dz = -reach; dz <= reach; dz++) {
                        net.minecraft.core.BlockPos q = centre.m_7918_(dx, dy, dz);
                        if (isOwnLightBlock(maid, level, q)) {
                            continue; // 她自己脚底那颗：她走到哪亮到哪，不算"这里已经有灯"
                        }
                        int e = level.m_8055_(q).m_60791_(); // getLightEmission（与光照引擎同源）
                        if (e > 0) {
                            out.add(new RealSource(q, e));
                        }
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
        }
        return out;
    }

    /** 这一格是不是**她自己**那个隐藏光块？（早期内部八百四十七）
     *  <p>【谁在用】防刷怪"这只笼点过没有"的去重（{@code stillNeedsTorch}）：她站在刷怪笼旁时
     *  脚底那格会落进候选位，旧版把它当成"已经有够亮的东西守着它了" → 那只笼永远轮不到插火把。
     *  只排除她自己那一个（玩家放的光块、别的女仆的光块照旧算数）。 */
    public static boolean isOwnLightBlock(EntityMaid maid, ServerLevel level, net.minecraft.core.BlockPos p) {
        try {
            Entry e = TRACKED.get(maid.m_20148_());
            if (e == null || e.level() != level || !e.pos().equals(p)) {
                return false;
            }
            return level.m_8055_(p).m_60734_() == lightBlock();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
            return false;
        }
    }

    /** 记录每个女仆首次点亮位置（探针日志：一次/女仆，验证"照亮"确已发生） */
    private static final java.util.Set<java.util.UUID> LIT_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * R1379：给**非女仆**实体（枪弹天使）借用同一套光块写法。
     * <p>天使不在 {@link MaidRoster} 里，也不该进这张"手持光源"表，所以只把
     * {@link #placeBlock} / {@link #clearBlock} 的"只写空气或本光块、绝不覆盖"口径暴露出去，
     * 由调用方自己记位置、自己撤。{@code light} 会被钳到 1~15。
     *
     * @return 是否真的写入了（目标格被别的方块占着时返回 false）
     */
    public static boolean placeExternal(ServerLevel level, net.minecraft.core.BlockPos pos, int light) {
        if (level == null || pos == null || lightBlock() == null) {
            return false;
        }
        placeBlock(level, pos, light);
        return level.m_8055_(pos).m_60734_() == lightBlock();
    }

    /** 撤掉 {@link #placeExternal} 写的那一格（仍是光块才清） */
    public static void clearExternal(ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        clearBlock(level, pos);
    }

    private static void placeBlock(ServerLevel level, net.minecraft.core.BlockPos pos, int light) {
        try {
            // 早期内部二百七十一（反馈："女仆直接把女仆床拆掉"）：旧版 level.m_7731_
            // 【直接替换】目标格方块——女仆睡觉时身体与床方块重叠，光块位置 = 床格，
            // 床被光块顶掉；女仆离开后光块又被清成空气，床彻底消失。放置前检查：目标
            // 格是空气或本光块才可写入，被床等任何方块占据 → 跳过（绝不覆盖）。
            net.minecraft.world.level.block.state.BlockState cur = level.m_8055_(pos);
            if (!cur.m_60795_() && cur.m_60734_() != lightBlock()) {
                return;
            }
            int l = Math.min(15, Math.max(1, light));
            if (cur.m_60734_() != lightBlock()) {
                level.m_7731_(pos, lightBlock().m_49966_().m_61124_(LEVEL_PROP, l), 3);
            } else {
                int c = cur.m_61143_(LEVEL_PROP);
                if (c != l) {
                    level.m_7731_(pos, lightBlock().m_49966_().m_61124_(LEVEL_PROP, l), 3);
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
        }
    }

    /** 撤块：只有【仍在原位的光块】才移除（玩家自己放的光块不误删） */
    private static void clearBlock(ServerLevel level, net.minecraft.core.BlockPos pos) {
        try {
            if (level.m_8055_(pos).m_60734_() == lightBlock()) {
                level.m_7731_(pos, net.minecraft.world.level.block.Blocks.f_50016_.m_49966_(), 3);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidHeldLight", ignored);
        }
    }

    /** 清某女仆的光块（无光物品/脱离时） */
    public static void clear(java.util.UUID maidUuid) {
        Entry prev = TRACKED.remove(maidUuid);
        if (prev != null) {
            clearBlock(prev.level(), prev.pos());
        }
    }

    /** 退服清理：全部光块撤除 */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerStopping(net.minecraftforge.event.server.ServerStoppingEvent event) {
        for (java.util.Iterator<java.util.Map.Entry<java.util.UUID, Entry>> it = TRACKED.entrySet().iterator(); it.hasNext(); ) {
            Entry e = it.next().getValue();
            clearBlock(e.level(), e.pos());
            it.remove();
        }
    }

    /** 进服重置跟踪表 */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerStarted(net.minecraftforge.event.server.ServerStartedEvent event) {
        TRACKED.clear();
    }
}
