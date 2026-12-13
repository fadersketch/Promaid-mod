package com.maidsmart.angel;

import com.maidsmart.config.MaidSmartConfig;

import com.maidsmart.build.BlueprintStructureCodec;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * R1790：殉道坛——配置开启后，新世界首次加载时在随机高空生成一次。
 *
 * <p>建筑来自随模组打包的 {@code martyr_altar.litematic}（317×108×251，作者 Wuye996）；
 * 这里直接按方块表放置，不经过原版结构模板的 128 格边长限制。放置分帧进行，避免首个
 * tick 卡住服务端。结构中心生成一只 0 态天使，并在结构范围内禁止自然刷怪、补隐形光源。
 */
public final class AngelAltar {

    /** R1842：坛体搬到独立维度后使用独立 marker；旧主世界的 marker 只用于保留历史结构信息。 */
    private static final String MARKER = "promaid_altar_dim.dat";
    private static final String LEGACY_MARKER = "promaid_altar.dat";
    /** R1849：旧版存档级选择文件——首次判定后写 on/off，之后配置/规则再改也不影响本存档。 */
    private static final String CHOICE = "promaid_altar.choice";
    private static final String TMP = "promaid_altar_dim.generating";
    private static final String RESOURCE = "/data/maid_smart/altar/martyr_altar.litematic";
    private static final int BATCH = 1500;
    /** R1795：清场只扫坛心圆盘，避免开战/收场扫 860 万格造成卡顿。 */
    private static final int SWEEP_RADIUS = 48;
    private static final int SWEEP_DOWN = 6;
    private static final int SWEEP_UP = 24;
    /** R1795：光源等级 10；R1797 恢复通体贴面布灯，只降低亮度，不再按现有光照跳过。 */
    private static final int LIGHT_LEVEL = 10;
    private static final int DEWATER_BATCH = 2048;
    private static final int LIGHT_MIGRATE_BATCH = 8192;
    /** R1799：底光迁移 / 切磋补光清理的分帧批量。 */
    private static final int LIGHT_BASE_BATCH = 32768;
    private static final int LIGHT_CLEANUP_BATCH = 4096;
    /** R1801：每段补 1/4，第 5 段铺满表面。 */
    private static final int DUEL_STAGE_REVIVES = 4;
    private static final String MARKER_DEWATER = "dewater=1";
    private static final String MARKER_LIGHT10 = "light10=1";
    private static final String MARKER_LIGHTBASE = "lightbase=1";
    private static final String MARKER_DUELLIGHTS = "duellights=1";

    private static boolean attempted;
    /**
     * R1882：读档实体要等区块加载完的下一拍才进世界。marker 加载时先记一个等待窗口，
     * 窗口内每拍重查；查到就取消，窗口结束仍没有才补生成——避免中途退游戏后
     * {@code ensureAltarAngel} 把「还没装载的她」误判成缺失，在坛心再生成一只。
     * <p>有寻回档案/在场登记时不能按时间硬判：坛维度没有玩家时区块本来就不装载，
     * 只要档案还在就静默等；等玩家进了坛、连续一个较长的窗口仍找不到，才判档案过期。
     */
    private static final int ANGEL_ENSURE_CHECK_INTERVAL = 20;
    private static final int ANGEL_ENSURE_GRACE_TICKS = 40;
    private static final int ANGEL_ENSURE_STALE_TICKS = 200;
    private static boolean angelEnsurePending;
    private static long angelEnsureDeadline;
    private static int angelEnsureWaited;
    private static boolean ready;
    private static int minX, minY, minZ, maxX, maxY, maxZ;
    /** R1791：结构基准点（中心 X/Z + 0.5、落脚 Y）；生成点/传送点由配置偏移派生。 */
    private static double baseX, baseY, baseZ;
    private static double spawnX, spawnY, spawnZ;
    private static double teleX, teleY, teleZ;
    /** R1794：原生方块索引（局部坐标 → 蓝图调色板），用于开战/收场清掉玩家新增方块。 */
    private static short[] nativeIndex;
    private static BlockState[] nativePalette;
    private static int nativeSX, nativeSY, nativeSZ;
    /** R1801：蓝图里的花草索引——每拍单独巡一遍，液体一冲掉就补回。 */
    private static List<Integer> nativePlants;
    private static int plantGuardCursor;
    private static final int PLANT_GUARD_BATCH = 4096;
    private static boolean nativeReady;

    /** R1795：旧存档一次迁移——去水与旧 15 级灯降为 10 级。 */
    private static List<BlockPos> dewaterTargets;
    private static int dewaterCursor;
    private static boolean dewaterPending;
    private static boolean lightMigratePending;
    private static long lightMigrateCursor;
    private static int dewaterFixed;
    private static int lightsLowered;
    private static boolean markerDewater;
    private static boolean markerLight10;
    /** R1799：正常状态只保留 8 格稀疏底光；旧存档的贴面灯一次性迁回底光。 */
    private static boolean lightBasePending;
    private static long lightBaseCursor;
    private static int lightBaseRemoved;
    private static int lightBaseAdded;
    private static boolean markerLightBase;
    /** R1799：切磋补光进行中（崩溃后靠 marker 的 duellights=1 回滚）。 */
    private static boolean markerDuelLights;
    private static boolean duelLightsActive;
    private static long duelScanned;
    private static long duelStageTarget;
    private static int duelTotal;
    private static int duelStep;
    private static List<BlockPos> duelPlaced;
    private static List<BlockPos> duelCleanup;
    private static int duelCleanupCursor;
    /** R1797：当前静态状态绑定的坛维度；换存档/换服务器时整体复位。 */
    private static ServerLevel boundLevel;
    /** R1849：存档级生成选择的缓存与旧版世界规则。 */
    private static ServerLevel choiceLevel;
    private static Boolean choiceValue;
    private static net.minecraft.world.level.GameRules.Key<
            net.minecraft.world.level.GameRules.BooleanValue> altarRule;

    /**
     * R1813：玩家用 {@code /maid_smart altar pos1|pos2|fill} 框选的「封闭空腔」。
     * 填进去的玻璃同时写进原生索引，因此清场/周期扫描会把它当坛体恢复，不会被当成玩家方块铲掉。
     */
    private static final String SEALED = "promaid_altar_sealed.txt";
    private static final List<int[]> SEALED_BOXES = new ArrayList<>();
    private static boolean sealedLoaded;
    /** 玻璃在原生调色板里的下标；-1 = 还没追加。 */
    private static int sealedPalette = -1;
    /** R1814：中央场地屏障带的屏障下标；-1 = 还没追加。 */
    private static int barrierPalette = -1;
    private static boolean barrierApplied;
    /** 屏障带生成时区块还没加载的格，后续每 20 拍补放。 */
    private static final List<BlockPos> barrierPending = new ArrayList<>();
    private static int barrierPendingPlaced;
    /** 单次框选上限，防止手滑选中整座坛把服务端写崩。 */
    private static final int SEAL_MAX_CELLS = 65536;

    private static ServerLevel genLevel;
    private static ListTag genBlocks;
    private static BlockState[] genStates;
    private static List<BlockPos> genLights;
    private static int genCursor, genLightCursor;
    private static boolean genLighting;
    /** R1795：本次生成清掉的含水方块数量（日志核对用）。 */
    private static int genWaterloggedCleared;
    private static int genOX, genOY, genOZ, genSX, genSY, genSZ;

    /** R1842：殉道坛独立虚空维度（数据包 dimension/angel_altar.json）。 */
    public static final net.minecraft.resources.ResourceLocation DIMENSION_ID =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_altar");
    public static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> DIMENSION =
            net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION, DIMENSION_ID);

    /** R1868：坛维度的黄昏时刻（独立钟的默认值，不跟主世界走）。 */
    public static final long ALTAR_DUSK = 12500L;

    private AngelAltar() {
    }

    /**
     * R1849：配置项只决定**新建世界**的默认值（默认关）；世界一旦首次判定，
     * 结果写进 {@code promaid_altar.choice}，之后改配置/规则都不再影响该存档。
     */
    public static boolean enabled() {
        return MaidSmartConfig.MISC_ANGEL_ALTAR.get();
    }

    /** R1849：旧版世界规则 promaidAltar；1.21.1 的 create/register 都是包内/私有，只能探针。 */
    @SuppressWarnings("unchecked")
    public static synchronized void registerGameRule() {
        if (altarRule != null) {
            return;
        }
        try {
            java.lang.reflect.Method create = net.minecraft.world.level.GameRules.BooleanValue.class
                    .getDeclaredMethod("create", boolean.class);
            create.setAccessible(true);
            net.minecraft.world.level.GameRules.Type<net.minecraft.world.level.GameRules.BooleanValue> type =
                    (net.minecraft.world.level.GameRules.Type<net.minecraft.world.level.GameRules.BooleanValue>)
                            create.invoke(null, enabled());
            java.lang.reflect.Method register = net.minecraft.world.level.GameRules.class
                    .getDeclaredMethod("register", String.class,
                            net.minecraft.world.level.GameRules.Category.class,
                            net.minecraft.world.level.GameRules.Type.class);
            register.setAccessible(true);
            altarRule = (net.minecraft.world.level.GameRules.Key<net.minecraft.world.level.GameRules.BooleanValue>)
                    register.invoke(null, "promaidAltar",
                            net.minecraft.world.level.GameRules.Category.SPAWNING, type);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.registerGameRule", t);
        }
    }

    public static net.minecraft.world.level.GameRules.Key<
            net.minecraft.world.level.GameRules.BooleanValue> ruleKey() {
        return altarRule;
    }

    /** 存档级判定：已有坛 marker → 开；否则读 choice 文件，再退回世界规则/配置并锁定。 */
    public static boolean enabledFor(ServerLevel level) {
        if (level == null) {
            return enabled();
        }
        ServerLevel world = isAltarDimension(level)
                ? (level.getServer() == null ? null : level.getServer().overworld())
                : level;
        if (world == null) {
            return enabled();
        }
        if (world == choiceLevel && choiceValue != null) {
            return choiceValue;
        }
        boolean value;
        if (Files.isRegularFile(markerPath(world))
                || Files.isRegularFile(legacyMarkerPath(world))) {
            value = true;
        } else {
            Boolean choice = readChoice(world);
            if (choice != null) {
                value = choice;
            } else if (world.getServer() != null && world.getServer().isDemo()) {
                value = enabled();
                writeChoice(world, value);
            } else if (altarRule == null) {
                value = enabled();
                writeChoice(world, value);
            } else {
                value = world.getGameRules().getBoolean(altarRule);
                writeChoice(world, value);
            }
        }
        choiceLevel = world;
        choiceValue = value;
        return value;
    }

    /** R1842：这个世界实例是不是殉道坛维度。 */
    public static boolean isAltarDimension(ServerLevel level) {
        return level != null && level.dimension().equals(DIMENSION);
    }

    /** R1842：殉道坛维度本身；该存档选择关闭或维度 JSON 缺失时返回 null。 */
    public static ServerLevel altarLevel(net.minecraft.server.MinecraftServer server) {
        if (server == null) {
            return null;
        }
        ServerLevel overworld = server.overworld();
        if (overworld == null || !enabledFor(overworld)) {
            return null;
        }
        return server.getLevel(DIMENSION);
    }

    /** R1842：坛体已经载入 marker 且完成原生索引，可接客。 */
    public static boolean isReady() {
        return ready;
    }

    /** R1842：服务端启动时确认数据包维度已注册（缺数据包时明确留痕，而不是静默没反应）。 */
    public static void ensureDimension(net.minecraft.server.MinecraftServer server) {
        if (server == null || server.overworld() == null
                || !enabledFor(server.overworld())) {
            return;
        }
        try {
            ServerLevel altar = altarLevel(server);
            if (altar == null) {
                PromaidLog.log("殉道坛", "维度 maid_smart:angel_altar 未注册——检查数据包 dimension/dimension_type");
                return;
            }
            PromaidLog.log("殉道坛", "维度已加载 " + DIMENSION_ID + " 时间=" + altar.getDayTime());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.ensureDimension", t);
        }
    }

    /** R1797：换主世界/换服务器时清空所有世界内状态，避免旧存档的 attempted/ready 污染新存档。 */
    private static void resetState() {
        attempted = false;
        angelEnsurePending = false;
        angelEnsureDeadline = 0L;
        angelEnsureWaited = 0;
        ready = false;
        minX = minY = minZ = maxX = maxY = maxZ = 0;
        baseX = baseY = baseZ = 0.0D;
        spawnX = spawnY = spawnZ = 0.0D;
        teleX = teleY = teleZ = 0.0D;
        nativeReady = false;
        nativeIndex = null;
        nativePalette = null;
        nativePlants = null;
        sealedLoaded = false;
        sealedPalette = -1;
        barrierPalette = -1;
        barrierApplied = false;
        barrierPending.clear();
        barrierPendingPlaced = 0;
        SEALED_BOXES.clear();
        foreignCursor = 0L;
        FOREIGN.clear();
        plantGuardCursor = 0;
        nativeSX = nativeSY = nativeSZ = 0;
        dewaterTargets = null;
        dewaterCursor = 0;
        dewaterPending = false;
        dewaterFixed = 0;
        lightMigratePending = false;
        lightMigrateCursor = 0L;
        lightsLowered = 0;
        markerDewater = false;
        markerLight10 = false;
        lightBasePending = false;
        lightBaseCursor = 0L;
        lightBaseRemoved = 0;
        lightBaseAdded = 0;
        markerLightBase = false;
        markerDuelLights = false;
        duelLightsActive = false;
        duelScanned = 0L;
        duelStageTarget = 0L;
        duelTotal = 0;
        duelStep = 0;
        duelPlaced = null;
        duelCleanup = null;
        duelCleanupCursor = 0;
        genLevel = null;
        genBlocks = null;
        genStates = null;
        genLights = null;
        genCursor = 0;
        genLightCursor = 0;
        genLighting = false;
        genWaterloggedCleared = 0;
        genOX = genOY = genOZ = genSX = genSY = genSZ = 0;
    }

    public static void onLevelTick(ServerLevel level) {
        // R1842/R1843：坛体只在独立维度里生成/维护；主世界旧坛不再加载。
        if (!isAltarDimension(level)) {
            return;
        }
        if (!enabledFor(level)) {
            return;
        }
        // R1797：同一客户端进程从旧存档退回标题再开新存档时，所有静态字段仍然活着；
        // 旧逻辑 attempted=true 会让新存档直接跳过生成，ready/spawn 坐标还会把刷怪蛋
        // 送到旧存档的空中坐标。维度对象一变就整体复位。
        if (boundLevel != level) {
            resetState();
            boundLevel = level;
        }
        if (!attempted) {
            attempted = true;
            Path marker = markerPath(level);
            if (Files.isRegularFile(marker)) {
                loadMarker(level, marker);
                ensureAltarAngel(level);
                return;
            }
            Path tmp = tmpPath(level);
            if (Files.isRegularFile(tmp)) {
                int[] origin = readOrigin(tmp);
                if (origin != null) {
                    beginFromBlueprint(level, origin[0], origin[1], origin[2]);
                    return;
                }
            }
            // R1843：独立维度恒常存在，不再受世界结构生成开关 / 创建界面选项影响。
            beginNew(level, tmp);
        }
        // R1882：读档天使还在装载窗口里——按固定间隔重查（别每拍强载她所在区块）。
        if (ready && angelEnsurePending
                && level.getGameTime() % ANGEL_ENSURE_CHECK_INTERVAL == 0L) {
            ensureAltarAngel(level);
        }
        if (genLevel == level && genBlocks != null) {
            tickGeneration();
        }
        // R1795：旧存档首次加载补做去水与旧灯降亮，都分帧执行
        if (ready && dewaterPending) {
            tickDewater(level);
        }
        if (ready && lightMigratePending) {
            tickLightMigrate(level);
        }
        if (ready && lightBasePending) {
            tickLightBaseMigrate(level);
        }
        if (duelCleanup != null) {
            tickDuelLightCleanup(level);
        }
        // R1801：每 10 拍推一段结构扫描——标记外来方块/液体，顺手恢复被液体冲掉的花草
        if (ready && nativePlants != null) {
            tickPlantGuard(level);
        }
        if (ready && nativeIndex != null && level.getGameTime() % 10L == 0L) {
            tickForeignScan(level);
        }
        if (!barrierPending.isEmpty() && level.getGameTime() % 20L == 0L) {
            tickBarrierPending(level);
        }
        holdAltarDusk(level);
    }

    /**
     * R1868：坛维度的独立昼时。非切磋固定黄昏 {@link #ALTAR_DUSK}；切磋期间由在场天使的
     * 拨钟（{@code duelTimeCurrent}）接管。整个值只由这个维度和天使决定，不读主世界时间。
     */
    private static void holdAltarDusk(ServerLevel level) {
        if (level.getServer() == null) {
            return;
        }
        long time = altarDayTime(level);
        // R1869：levelData 已被换成 AngelAltarLevelData，这一写只动坛自己的昼时。
        level.setDayTime(time);
        AltarTimeNetworking.send(level, time);
    }

    /**
     * R1869：把坛维度的 {@code levelData} 换成 {@link AngelAltarLevelData}（同 The Aether 做法）。
     *
     * <p>原版非主世界维度的昼时一直代理到主世界，原版每 20 拍的时间包因此会夹带主世界时间，
     * 客户端偶尔闪 1~2 帧黑夜。换成自己的数据后，原版时间包本身就携带坛的昼时；
     * 逐拍专用包只负责平滑与渲染前兜底。
     */
    public static void installIndependentTime(ServerLevel level) {
        if (level == null || !isAltarDimension(level) || level.getServer() == null) {
            return;
        }
        if (level.getLevelData() instanceof AngelAltarLevelData) {
            return;
        }
        try {
            net.minecraft.world.level.storage.WorldData worldData = level.getServer().getWorldData();
            AngelAltarLevelData data = new AngelAltarLevelData(
                    worldData, worldData.overworldData(), ALTAR_DUSK);
            // levelData 与 serverLevelData 在构造时指向同一个对象，必须一起换，读写才一致。
            ((com.maidsmart.mixin.AltarLevelDataAccessor) (Object) level)
                    .promaid$setLevelData(data);
            ((com.maidsmart.mixin.AltarServerLevelDataAccessor) (Object) level)
                    .promaid$setServerLevelData(data);
            com.maidsmart.tool.PromaidLog.log("殉道坛",
                    "独立昼时已接管 " + DIMENSION_ID + " dayTime=" + ALTAR_DUSK);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.installIndependentTime", t);
        }
    }

    /** R1868：坛当前该显示的昼时——切磋天使优先，否则固定黄昏。 */
    public static long altarDayTime(ServerLevel level) {
        EntityBulletAngel dueling = duelingAngel(level);
        return dueling != null ? dueling.duelTimeValue() : ALTAR_DUSK;
    }

    /** R1868：坛内正在拨钟的天使（切磋/复活/收场的时间演出）；没有返回 null。 */
    private static EntityBulletAngel duelingAngel(ServerLevel level) {
        if (level == null) {
            return null;
        }
        double pad = 64.0D;
        net.minecraft.world.phys.AABB area = new net.minecraft.world.phys.AABB(
                minX - pad, minY - pad, minZ - pad,
                maxX + pad, maxY + pad, maxZ + pad);
        for (EntityBulletAngel angel : level.getEntitiesOfClass(EntityBulletAngel.class, area)) {
            if (angel.isDuelTimeActive()) {
                return angel;
            }
        }
        return null;
    }

    private static boolean duelTimeActive(ServerLevel level) {
        return duelingAngel(level) != null;
    }

    /**
     * 非主世界 ServerLevel 的 dayTime 由 DerivedLevelData 代理到主世界，{@code setDayTime}
     * 是空操作；只有时间包能改客户端天空。
     *
     * <p>R1868：原版 20 拍一次、带主世界时间的那条包仍可能后到，逐拍补包压不住。
     * 改用 {@link AltarTimeNetworking} 的专用包，客户端在 tick 末尾统一写回；
     * 入场仍补一条原版包，让 {@code gameTime}/昼时先对齐。
     */
    private static void broadcastAltarTime(ServerLevel level, ServerPlayer only) {
        long dayTime = altarDayTime(level);
        net.minecraft.network.protocol.game.ClientboundSetTimePacket packet =
                new net.minecraft.network.protocol.game.ClientboundSetTimePacket(
                        level.getGameTime(), dayTime,
                        level.getGameRules().getBoolean(
                                net.minecraft.world.level.GameRules.RULE_DAYLIGHT));
        if (only != null && only.level() == level) {
            only.connection.send(packet);
            AltarTimeNetworking.sendTo(only, dayTime);
        } else {
            level.getServer().getPlayerList().broadcastAll(packet, level.dimension());
            AltarTimeNetworking.send(level, dayTime);
        }
    }

    /**
     * R1813：坛内敌对生物直接移除（discard）——不走 die()，因此**不掉任何战利品/经验**，
     * 玩家不能把怪带进来刷掉落。移除失败（外模实体拒绝 remove）就传送到坛外 64 格再移除一次。
     *
     * <p>执行时机改到实体 tick 之前（Forge LevelTick START / Neo LevelTick Pre），
     * 保证她这一拍索敌时坛内已经没有可打的目标。
     */
    public static void purgeHostiles(net.minecraft.server.level.ServerLevel level) {
        if (!ready || level != boundLevel || nativeIndex == null) {
            return;
        }
        try {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    minX, minY, minZ, maxX + 1.0D, maxY + 1.0D, maxZ + 1.0D);
            for (net.minecraft.world.entity.LivingEntity entity
                    : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box)) {
                if (entity == null || entity.isRemoved() || entity.level() != level) {
                    continue;
                }
                // R1841：星之魔女（万法皆通）即使免疫 discard，也绝不能进这张注销清单——
                // 反复 discard 会让她的 Boss 状态机异常。这一条放在所有敌我判据之前，
                // 不依赖 isAltarFriendly / isWitchImmune 是否被别的白名单分支绕过。
                if (AngelHatmod.isStarWitch(entity) || AngelTargeting.isStarWitch(entity)) {
                    continue;
                }
                if (isAltarFriendly(entity)) {
                    continue;
                }
                if (!(entity instanceof net.minecraft.world.entity.monster.Enemy)
                        && !AngelTargeting.isHostileMaid(entity)) {
                    continue;
                }
                entity.discard();
                if (!entity.isRemoved()) {
                    teleportOut(level, entity);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.purge", t);
        }
    }

    /** 移除失败时把敌对生物送到坛外 64 格的地表；送不掉也不能留下掉落物。 */
    private static void teleportOut(net.minecraft.server.level.ServerLevel level,
                                    net.minecraft.world.entity.LivingEntity entity) {
        // R1841：星之魔女的兜底——任何路径都不许把她送出去再注销。
        if (AngelHatmod.isStarWitch(entity) || AngelTargeting.isStarWitch(entity)) {
            return;
        }
        double cx = (minX + maxX) * 0.5D;
        double cz = (minZ + maxZ) * 0.5D;
        double dx = cx - entity.getX();
        double dz = cz - entity.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4D) {
            dx = 1.0D;
            dz = 0.0D;
            len = 1.0D;
        }
        double tx = cx + dx / len * 64.0D;
        double tz = cz + dz / len * 64.0D;
        int ty = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                net.minecraft.util.Mth.floor(tx), net.minecraft.util.Mth.floor(tz)) + 2;
        entity.teleportTo(tx, ty, tz);
        entity.discard();
    }

    /** 玩家、玩家阵营、玩家仆从及其仆从、天使与受保护单位；叛军女仆不算友军。 */
    private static boolean isAltarFriendly(net.minecraft.world.entity.LivingEntity entity) {
        if (entity instanceof net.minecraft.world.entity.player.Player
                || entity instanceof EntityBulletAngel) {
            return true;
        }
        if (AngelHatmod.isSpared(entity) || AngelHatmod.isSparedSource(entity)
                || AngelRules.isWitchImmune(entity)
                || AngelTargeting.isFurnitureEntity(entity)
                || AngelTargeting.isHorrorMob(entity)) {
            return true;
        }
        if (AngelTargeting.isRebelMaid(entity)) {
            return false;
        }
        if (AngelRules.isProtected(entity) || EntityBulletAngel.isPlayerSide(entity)) {
            return true;
        }
        // 主人离线时 getOwner() 为空，isPlayerSide 会漏判；女仆按 owner UUID、宠物按已驯服兜底
        if (entity instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && com.maidsmart.tool.MaidScope.owned(maid)) {
            return true;
        }
        return entity instanceof net.minecraft.world.entity.TamableAnimal pet && pet.isTame();
    }

    private static Path markerPath(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve(MARKER);
    }

    /** R1842：旧主世界坛的 marker——只用于让旧存档继续认作「已开启」。 */
    private static Path legacyMarkerPath(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve(LEGACY_MARKER);
    }

    /** R1849：旧版存档级选择文件；首次判定后写 on/off。 */
    private static Path choicePath(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve(CHOICE);
    }

    private static Boolean readChoice(ServerLevel level) {
        try {
            Path path = choicePath(level);
            if (!Files.isRegularFile(path)) {
                return null;
            }
            List<String> lines = Files.readAllLines(path);
            if (lines.isEmpty()) {
                return null;
            }
            return "on".equalsIgnoreCase(lines.get(0).trim());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.choice", t);
            return null;
        }
    }

    private static void writeChoice(ServerLevel level, boolean value) {
        try {
            Path path = choicePath(level);
            Files.createDirectories(path.getParent());
            Files.write(path, List.of(value ? "on" : "off"));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.choice", t);
        }
    }

    private static Path tmpPath(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve(TMP);
    }

    private static void loadMarker(ServerLevel level, Path marker) {
        nativeReady = false;
        nativeIndex = null;
        nativePalette = null;
        nativePlants = null;
        foreignCursor = 0L;
        FOREIGN.clear();
        plantGuardCursor = 0;
        dewaterTargets = null;
        dewaterCursor = 0;
        dewaterFixed = 0;
        dewaterPending = false;
        lightMigratePending = false;
        lightMigrateCursor = 0L;
        lightsLowered = 0;
        lightBasePending = false;
        lightBaseCursor = 0L;
        lightBaseRemoved = 0;
        lightBaseAdded = 0;
        markerLightBase = false;
        markerDuelLights = false;
        markerDewater = false;
        markerLight10 = false;
        try {
            List<String> lines = Files.readAllLines(marker);
            if (lines.size() < 7) {
                return;
            }
            minX = Integer.parseInt(lines.get(0).trim());
            minY = Integer.parseInt(lines.get(1).trim());
            minZ = Integer.parseInt(lines.get(2).trim());
            maxX = Integer.parseInt(lines.get(3).trim());
            maxY = Integer.parseInt(lines.get(4).trim());
            maxZ = Integer.parseInt(lines.get(5).trim());
            String[] center = lines.get(6).trim().split("\s+");
            baseX = Double.parseDouble(center[0]);
            baseY = Double.parseDouble(center[1]);
            baseZ = Double.parseDouble(center[2]);
            markerDewater = lines.size() > 7 && MARKER_DEWATER.equals(lines.get(7).trim());
            markerLight10 = lines.size() > 8 && MARKER_LIGHT10.equals(lines.get(8).trim());
            markerLightBase = lines.size() > 10 && MARKER_LIGHTBASE.equals(lines.get(10).trim());
            markerDuelLights = lines.size() > 11 && MARKER_DUELLIGHTS.equals(lines.get(11).trim());
            // R1795：旧 marker 的中心落脚点可能把隐形光源当成了地面（高 1 格）。
            double standY = findStandY(level, (int) Math.floor(baseX), minY,
                    (int) Math.floor(baseZ), maxY - minY + 1);
            if (standY >= minY && standY <= maxY && Math.abs(standY - baseY) <= 4.0D) {
                if (Math.abs(baseY - standY) > 0.01D) {
                    PromaidLog.log("殉道坛", "落脚点修正 " + baseY + " -> " + standY);
                }
                baseY = standY;
            }
            recomputePositions();
            ready = true;
            // R1795：原生索引提前在这里建好，别把首次 8.6M 索引分配留到开战第一拍
            ensureNative(level);
            dewaterPending = !markerDewater;
            // R1799：旧世界（含 R1797 的全贴面灯）迁回稀疏 8 格底光；切磋补光残留也在这里回滚。
            lightMigratePending = false;
            lightBasePending = !markerLightBase || markerDuelLights;
            writeMarker(marker);
            PromaidLog.log("殉道坛", "标记已载入 基准=" + (int) baseX + "/" + (int) baseY
                    + "/" + (int) baseZ);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.load", t);
        }
    }

    private static int[] readOrigin(Path tmp) {
        try {
            List<String> lines = Files.readAllLines(tmp);
            if (lines.size() < 3) {
                return null;
            }
            return new int[]{Integer.parseInt(lines.get(0).trim()),
                    Integer.parseInt(lines.get(1).trim()),
                    Integer.parseInt(lines.get(2).trim())};
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.originRead", t);
            return null;
        }
    }

    private static void beginNew(ServerLevel level, Path tmp) {
        try {
            CompoundTag structure = readStructure();
            if (structure == null) {
                PromaidLog.log("殉道坛", "蓝图资源缺失，跳过生成");
                return;
            }
            ListTag sizeTag = structure.getList("size", 3);
            int sx = sizeTag.getInt(0);
            int sy = sizeTag.getInt(1);
            int sz = sizeTag.getInt(2);
            if (sx <= 0 || sy <= 0 || sz <= 0) {
                return;
            }
            // R1842：独立虚空维度只有这一座建筑——固定原点，X/Z 居中、baseY=64；
            // 坛下 64 格虚空用于「掉下去就送回主世界」的回收线。
            int baseY = 64;
            int ox = -(sx / 2);
            int oz = -(sz / 2);
            writeOrigin(tmp, ox, baseY, oz);
            begin(level, structure, sx, sy, sz, ox, baseY, oz);
        } catch (Throwable t) {
            PromaidLog.log("殉道坛", "生成失败：" + t);
            com.maidsmart.diag.Diag.swallow("AngelAltar.new", t);
        }
    }

    private static void beginFromBlueprint(ServerLevel level, int ox, int oy, int oz) {
        try {
            CompoundTag structure = readStructure();
            if (structure == null) {
                return;
            }
            ListTag sizeTag = structure.getList("size", 3);
            int sx = sizeTag.getInt(0);
            int sy = sizeTag.getInt(1);
            int sz = sizeTag.getInt(2);
            if (sx > 0 && sy > 0 && sz > 0) {
                begin(level, structure, sx, sy, sz, ox, oy, oz);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.resume", t);
        }
    }

    private static void begin(ServerLevel level, CompoundTag structure,
                              int sx, int sy, int sz, int ox, int oy, int oz) {
        nativeReady = false;
        nativeIndex = null;
        nativePalette = null;
        nativePlants = null;
        foreignCursor = 0L;
        FOREIGN.clear();
        plantGuardCursor = 0;
        genLevel = level;
        genOX = ox;
        genOY = oy;
        genOZ = oz;
        genSX = sx;
        genSY = sy;
        genSZ = sz;
        genCursor = 0;
        genLightCursor = 0;
        genLighting = false;
        genWaterloggedCleared = 0;
        genBlocks = structure.getList("blocks", 10);
        ListTag palette = structure.getList("palette", 10);
        HolderGetter<Block> lookup = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        genStates = new BlockState[palette.size()];
        for (int i = 0; i < genStates.length; i++) {
            genStates[i] = NbtUtils.readBlockState(lookup, palette.getCompound(i));
        }
        genLights = new ArrayList<>();
        PromaidLog.log("殉道坛", "开始分帧生成 " + sx + "x" + sy + "x" + sz
                + " 原点=" + ox + "/" + oy + "/" + oz + " 方块=" + genBlocks.size());
    }

    private static void tickGeneration() {
        try {
            if (!genLighting) {
                int end = Math.min(genCursor + BATCH, genBlocks.size());
                for (; genCursor < end; genCursor++) {
                    CompoundTag cell = genBlocks.getCompound(genCursor);
                    int state = cell.getInt("state");
                    if (state < 0 || state >= genStates.length) {
                        continue;
                    }
                    BlockState place = genStates[state];
                    // R1791：蓝图把导出时周围的海水也带进来了；自然生成时跳过全部液体
                    if (place.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
                        continue;
                    }
                    // R1795：蓝图里 7,022 个石英台阶/楼梯是 waterlogged=true，放置前必须关掉含水
                    if (place.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)
                            && place.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)) {
                        place = place.setValue(
                                net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, false);
                        genWaterloggedCleared++;
                    }
                    ListTag p = cell.getList("pos", 3);
                    BlockPos pos = new BlockPos(genOX + p.getInt(0),
                            genOY + p.getInt(1), genOZ + p.getInt(2));
                    genLevel.setBlock(pos, place, 2);
                }
                if (genCursor >= genBlocks.size()) {
                    genLighting = true;
                    buildLights();
                }
                return;
            }
            int end = Math.min(genLightCursor + BATCH, genLights.size());
            Block light = BuiltInRegistries.BLOCK.get(
                    ResourceLocation.fromNamespaceAndPath("minecraft", "light"));
            BlockState lightState = light == null ? null : light.defaultBlockState();
            if (lightState != null
                    && lightState.hasProperty(net.minecraft.world.level.block.LightBlock.LEVEL)) {
                lightState = lightState.setValue(
                        net.minecraft.world.level.block.LightBlock.LEVEL, LIGHT_LEVEL);
            }
            for (; genLightCursor < end && lightState != null; genLightCursor++) {
                BlockPos pos = genLights.get(genLightCursor);
                if (genLevel.getBlockState(pos).isAir()) {
                    genLevel.setBlock(pos, lightState, 2);
                }
            }
            if (genLightCursor >= genLights.size()) {
                finishGeneration();
            }
        } catch (Throwable t) {
            PromaidLog.log("殉道坛", "分帧生成异常：" + t);
            com.maidsmart.diag.Diag.swallow("AngelAltar.tick", t);
            genBlocks = null;
        }
    }

    /**
     * R1799：正常状态只布置稀疏底光——每 8 格一个空气位放灯，覆盖大空间中心；
     * 贴面灯不再常驻，改由切磋期间按复活次数逐步补满（{@link #tickDuelLights}）。
     */
    private static void buildLights() {
        genLights.clear();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        for (int x = genOX; x <= genOX + genSX - 1; x += 8) {
            for (int z = genOZ; z <= genOZ + genSZ - 1; z += 8) {
                for (int y = genOY; y <= genOY + genSY - 1; y += 8) {
                    addLight(seen, x, y, z);
                }
            }
        }
        PromaidLog.log("殉道坛", "底光布置 灯=" + genLights.size());
    }

    private static void addLight(java.util.Set<BlockPos> seen, int x, int y, int z) {
        if (x < genOX || x > genOX + genSX - 1 || y < genOY || y > genOY + genSY - 1
                || z < genOZ || z > genOZ + genSZ - 1) {
            return;
        }
        BlockPos pos = new BlockPos(x, y, z);
        if (!genLevel.getBlockState(pos).isAir()) {
            return;
        }
        if (!seen.add(pos)) {
            return;
        }
        // R1797：用户要求“通体明亮，只是亮度降低”——不再按现有光照跳过；
        // 每个贴面空气格都补一盏 10 级隐形灯，暗斑由布灯覆盖而不是靠天光。
        genLights.add(pos);
    }

    private static void finishGeneration() {
        minX = genOX;
        minY = genOY;
        minZ = genOZ;
        maxX = genOX + genSX - 1;
        maxY = genOY + genSY - 1;
        maxZ = genOZ + genSZ - 1;
        double cy = findStandY(genLevel, genOX + genSX / 2, genOY, genOZ + genSZ / 2, genSY);
        baseX = genOX + genSX / 2 + 0.5D;
        baseY = cy;
        baseZ = genOZ + genSZ / 2 + 0.5D;
        recomputePositions();
        spawnAngel(genLevel);
        // R1795：新生成已在放置时清掉含水方块并只补暗处 10 级灯，不需要再迁移
        markerDewater = true;
        markerLight10 = true;
        markerLightBase = true;
        markerDuelLights = false;
        dewaterPending = false;
        lightMigratePending = false;
        lightBasePending = false;
        writeMarker(markerPath(genLevel));
        try {
            Files.deleteIfExists(tmpPath(genLevel));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.tmp", ignored);
        }
        ready = true;
        ensureNative(genLevel);
        PromaidLog.log("殉道坛", "生成完成 基准=" + (int) baseX + "/" + (int) baseY
                + "/" + (int) baseZ + " 天使=" + (int) spawnX + "/" + (int) spawnY
                + "/" + (int) spawnZ + " 含水清除=" + genWaterloggedCleared);
        genBlocks = null;
        genStates = null;
        genLights = null;
        genLevel = null;
    }

    /** R1842：marker 已在但坛天使缺失（旧版本生成时被一世界一只拦掉）→ 补一只。 */
    private static void ensureAltarAngel(ServerLevel level) {
        try {
            if (!ready) {
                return;
            }
            // R1857：先拉起坛心区块再查——区块没加载时 findAnyAngel 看不到存档里的旧天使，
            // 会误判缺失并补生成一只，坛心随后加载出旧的那只就变成两只。
            level.getChunk(((int) Math.floor(spawnX)) >> 4, ((int) Math.floor(spawnZ)) >> 4);
            // R1874：先查在场档案（会同步加载她所在区块）——即使她走到未加载区块里，
            // 也不会因为 findAnyAngel 看不到而补生成第二只。
            if (AngelPresence.hasAltarAngel(level.getServer(), level)) {
                if (angelEnsurePending) {
                    PromaidLog.log("殉道坛", "读档天使已装载 → 取消补生成");
                }
                angelEnsurePending = false;
                angelEnsureDeadline = 0L;
                angelEnsureWaited = 0;
                return;
            }
            EntityBulletAngel existing = EntityBulletAngel.findAnyAngel(level);
            if (existing != null && existing.isAltarAnchored() && existing.isAlive()) {
                angelEnsurePending = false;
                angelEnsureDeadline = 0L;
                angelEnsureWaited = 0;
                return;
            }
            // R1882：getChunk 拉起的读档实体要下一拍才进世界（recordedAngel 同拍也取不到）。
            // 中途退游戏后重进时若立刻 spawn，就会在坛心多出一只 0 态天使。
            boolean recorded = AngelPresence.hasAltarEntry(level.getServer(), level)
                    || EntityBulletAngel.recordedAngelInAltar(level.getServer());
            if (recorded) {
                // 有档案：她只是还没装载。坛维度没玩家时区块本来就不装载，静默等；
                // 玩家已在坛内仍连续找不到，才判档案过期（防止真丢档后永远空坛）。
                if (level.players().isEmpty()) {
                    if (!angelEnsurePending) {
                        angelEnsurePending = true;
                        angelEnsureWaited = 0;
                        PromaidLog.log("殉道坛",
                                "读档档案里仍有坛天使 → 等她随玩家进入装载，暂不补生成");
                    }
                    return;
                }
                if (!angelEnsurePending) {
                    angelEnsurePending = true;
                    angelEnsureWaited = 0;
                    PromaidLog.log("殉道坛", "读档档案里仍有坛天使 → 等待装载，暂不补生成");
                }
                angelEnsureWaited += ANGEL_ENSURE_CHECK_INTERVAL;
                if (angelEnsureWaited < ANGEL_ENSURE_STALE_TICKS) {
                    return;
                }
                PromaidLog.log("殉道坛", "玩家在坛内 " + angelEnsureWaited
                        + " 拍仍找不到读档天使 → 判定档案过期，补生成一只");
                AngelPresence.pruneAltarEntries(level.getServer(), level);
                EntityBulletAngel.clearRecordedAngelIfAltar(level.getServer());
                angelEnsurePending = false;
                angelEnsureDeadline = 0L;
                angelEnsureWaited = 0;
                spawnAngel(level);
                return;
            }
            // 没有任何档案：给可能未登记的读档实体一个短窗口，过了再补生成。
            long now = level.getGameTime();
            if (!angelEnsurePending) {
                angelEnsurePending = true;
                angelEnsureWaited = 0;
                angelEnsureDeadline = now + ANGEL_ENSURE_GRACE_TICKS;
                PromaidLog.log("殉道坛", "坛天使暂未装载 → 等待 " + ANGEL_ENSURE_GRACE_TICKS
                        + " 拍后再判定，暂不补生成");
                return;
            }
            if (now < angelEnsureDeadline) {
                return;
            }
            // 最后一拍再确认一次：档案里的她可能刚好在窗口末尾进世界。
            EntityBulletAngel last = EntityBulletAngel.findAnyAngel(level);
            if (last != null && last.isAltarAnchored() && last.isAlive()) {
                angelEnsurePending = false;
                angelEnsureDeadline = 0L;
                angelEnsureWaited = 0;
                return;
            }
            PromaidLog.log("殉道坛", "等待窗口结束仍无坛天使 → 判定缺失，补生成一只");
            AngelPresence.pruneAltarEntries(level.getServer(), level);
            EntityBulletAngel.clearRecordedAngelIfAltar(level.getServer());
            angelEnsurePending = false;
            angelEnsureDeadline = 0L;
            angelEnsureWaited = 0;
            spawnAngel(level);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.ensureAngel", t);
        }
    }

    private static CompoundTag readStructure() {
        try (InputStream in = AngelAltar.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return null;
            }
            return BlueprintStructureCodec.fromLitematic(
                    NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap()));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.read", t);
            return null;
        }
    }

    private static double findStandY(ServerLevel level, int x, int baseY, int z, int sy) {
        for (int y = baseY + sy - 3; y >= baseY; y--) {
            BlockPos p = new BlockPos(x, y, z);
            BlockState state = level.getBlockState(p);
            if (state.isAir()) {
                continue;
            }
            net.minecraft.world.phys.shapes.VoxelShape shape = state.getCollisionShape(level, p);
            if (shape.isEmpty()) {
                continue;
            }
            // R1797：不能简单返回 y+1。台阶/楼梯/玻璃板等碰撞箱顶面不是整格，
            // 返回 y+1 会把天使放到离地 0.5 格，锚点每拍再钉住她，看起来永远悬空。
            double top = y + shape.max(net.minecraft.core.Direction.Axis.Y);
            int headY = (int) Math.ceil(top);
            if (level.getBlockState(new BlockPos(x, headY, z)).isAir()
                    && level.getBlockState(new BlockPos(x, headY + 1, z)).isAir()) {
                return top;
            }
        }
        return baseY + Math.max(1, Math.min(8, sy - 3));
    }

    private static void spawnAngel(ServerLevel level) {
        EntityBulletAngel angel = AngelRegistry.BULLET_ANGEL.get().create(level);
        if (angel == null) {
            return;
        }
        angel.setPos(spawnX, spawnY, spawnZ);
        angel.setYRot(180.0F);
        angel.setHealth(angel.getMaxHealth());
        AngelLoadout.ensureBigBackpack(angel);
        angel.prepareAltarSpawn();
        CompoundTag tag = angel.getPersistentData();
        tag.putBoolean("PromaidAltarAngel", true);
        tag.putDouble("PromaidAltarX", spawnX);
        tag.putDouble("PromaidAltarY", spawnY);
        tag.putDouble("PromaidAltarZ", spawnZ);
        level.addFreshEntity(angel);
    }

    private static void writeOrigin(Path tmp, int ox, int oy, int oz) {
        try {
            Files.createDirectories(tmp.getParent());
            Files.write(tmp, List.of(String.valueOf(ox), String.valueOf(oy), String.valueOf(oz)));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.origin", t);
        }
    }

    private static void writeMarker(Path marker) {
        try {
            Files.createDirectories(marker.getParent());
            Files.write(marker, List.of(
                    String.valueOf(minX), String.valueOf(minY), String.valueOf(minZ),
                    String.valueOf(maxX), String.valueOf(maxY), String.valueOf(maxZ),
                    baseX + " " + baseY + " " + baseZ,
                    markerDewater ? MARKER_DEWATER : "dewater=0",
                    markerLight10 ? MARKER_LIGHT10 : "light10=0",
                    "lightfull=0",
                    markerLightBase ? MARKER_LIGHTBASE : "lightbase=0",
                    markerDuelLights ? MARKER_DUELLIGHTS : "duellights=0"));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.marker", t);
        }
    }

    /** R1844：回退旧版落点——结构基准点 + 配置偏移，玩家传送点再相对天使生成点偏移。 */
    private static void recomputePositions() {
        spawnX = baseX + MaidSmartConfig.MISC_ALTAR_SPAWN_X.get();
        spawnY = baseY + MaidSmartConfig.MISC_ALTAR_SPAWN_Y.get();
        spawnZ = baseZ + MaidSmartConfig.MISC_ALTAR_SPAWN_Z.get();
        teleX = spawnX + MaidSmartConfig.MISC_ALTAR_TELEPORT_X.get();
        teleY = spawnY + MaidSmartConfig.MISC_ALTAR_TELEPORT_Y.get();
        teleZ = spawnZ + MaidSmartConfig.MISC_ALTAR_TELEPORT_Z.get();
    }

    /** R1829：保险指令——殉道坛天使意外死亡/丢失后，按存档标记在原坛心恢复。 */
    public static boolean restoreAngel(ServerLevel level) {
        if (level == null) {
            return false;
        }
        // R1842：无论调用方从主世界还是坛维度来，坛天使只在坛维度重建。
        ServerLevel altar = altarLevel(level.getServer());
        if (altar == null || !enabledFor(level.getServer().overworld())) {
            return false;
        }
        level = altar;
        if (!ready) {
            Path marker = markerPath(level);
            if (!Files.isRegularFile(marker)) {
                return false;
            }
            loadMarker(level, marker);
        }
        if (!ready) {
            return false;
        }
        // R1830：坛心坐标异常（NaN/越界）时拒绝生成——否则强载区块会在世界生成里炸 Aquifer。
        if (!Double.isFinite(spawnX) || !Double.isFinite(spawnY) || !Double.isFinite(spawnZ)
                || Math.abs(spawnX) > 30_000_000.0D || Math.abs(spawnZ) > 30_000_000.0D
                || spawnY < -128.0D || spawnY > 512.0D) {
            PromaidLog.log("殉道坛", "恢复中止：坛心坐标异常 " + spawnX + "/" + spawnY + "/" + spawnZ);
            return false;
        }
        // 坛体多半在 1000 格外未加载；先把目标区块拉起来，避免实体加进空气区块后立刻丢掉。
        level.getChunk(((int) Math.floor(spawnX)) >> 4, ((int) Math.floor(spawnZ)) >> 4);
        // R1830：保险口径——无论原来那只在不在、是不是退场中，先全清再在坛心重造。
        // 这样不会留下半死/幽灵/重复天使；没有坛时本方法在上面已经返回 false。
        EntityBulletAngel.removeAll(level);
        spawnAngel(level);
        return true;
    }

    /** R1791：0 态锚点坐标（配置偏移后的生成点）；未加载/未生成时返回 null。 */
    public static double[] anchor() {
        if (!ready || !Double.isFinite(spawnX) || !Double.isFinite(spawnY)
                || !Double.isFinite(spawnZ)
                || Math.abs(spawnX) > 30_000_000.0D || Math.abs(spawnZ) > 30_000_000.0D
                || spawnY < -128.0D || spawnY > 512.0D) {
            return null;
        }
        return new double[]{spawnX, spawnY, spawnZ};
    }

    /** R1803：结构顶面高度（最高方块之上）；未加载/未生成时返回 NaN，调用方必须跳过。 */
    public static double ceilingY() {
        return ready ? maxY + 1.0D : Double.NaN;
    }

    /**
     * R1801：持续监听结构内的外来方块/液体，标记后在开战/收场统一清掉。
     * 原生花草被液体冲掉时立刻按蓝图恢复，避免水/岩浆把坛内植被洗空。
     */
    private static final int FOREIGN_BATCH = 32768;
    private static final java.util.Set<BlockPos> FOREIGN = new java.util.LinkedHashSet<>();
    private static long foreignCursor;

    public static void markForeign(BlockPos pos) {
        if (pos != null) {
            FOREIGN.add(pos.immutable());
        }
    }

    public static void unmarkForeign(BlockPos pos) {
        if (pos != null) {
            FOREIGN.remove(pos);
        }
    }

    public static boolean isNativePlant(ServerLevel level, BlockPos pos) {
        if (!ready || !ensureNative(level) || !inside(level, pos)) {
            return false;
        }
        int lx = pos.getX() - minX;
        int ly = pos.getY() - minY;
        int lz = pos.getZ() - minZ;
        if (lx < 0 || ly < 0 || lz < 0 || lx >= nativeSX || ly >= nativeSY || lz >= nativeSZ) {
            return false;
        }
        int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
        int expected = idx < nativeIndex.length ? nativeIndex[idx] : -1;
        return expected >= 0 && expected < nativePalette.length
                && isPlantState(nativePalette[expected]);
    }

    private static boolean isPlantState(BlockState state) {
        return state.getBlock() instanceof net.minecraft.world.level.block.BushBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock;
    }

    /** R1801：花草单独高频巡检——被液体冲掉/替换的，直接按蓝图补回。 */
    public static void tickPlantGuard(ServerLevel level) {
        if (!ready || nativePlants == null || nativePlants.isEmpty() || !ensureNative(level)) {
            return;
        }
        int count = Math.min(PLANT_GUARD_BATCH, nativePlants.size());
        for (int n = 0; n < count; n++) {
            if (plantGuardCursor >= nativePlants.size()) {
                plantGuardCursor = 0;
            }
            int idx = nativePlants.get(plantGuardCursor++);
            short expected = idx < nativeIndex.length ? nativeIndex[idx] : -1;
            if (expected < 0 || expected >= nativePalette.length) {
                continue;
            }
            BlockState want = nativePalette[expected];
            int x = idx % nativeSX;
            int z = (idx / nativeSX) % nativeSZ;
            int y = idx / (nativeSX * nativeSZ);
            BlockPos pos = new BlockPos(minX + x, minY + y, minZ + z);
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockState now = level.getBlockState(pos);
            if (now.getBlock() == want.getBlock()) {
                continue;
            }
            if (now.isAir() || now.getBlock()
                    instanceof net.minecraft.world.level.block.LiquidBlock) {
                level.setBlock(pos, want, 3);
            }
        }
    }

    public static void tickForeignScan(ServerLevel level) {
        if (!ready || !isAltarDimension(level) || !ensureNative(level) || nativeIndex == null) {
            return;
        }
        long total = (long) nativeSX * nativeSY * nativeSZ;
        if (total <= 0L) {
            return;
        }
        for (int i = 0; i < FOREIGN_BATCH; i++) {
            long cursor = foreignCursor++;
            if (foreignCursor >= total) {
                foreignCursor = 0L;
            }
            if (cursor >= total) {
                continue;
            }
            int idx = (int) cursor;
            int x = idx % nativeSX;
            int z = (idx / nativeSX) % nativeSZ;
            int y = idx / (nativeSX * nativeSZ);
            BlockPos pos = new BlockPos(minX + x, minY + y, minZ + z);
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockState now = level.getBlockState(pos);
            if (now.getBlock() instanceof net.minecraft.world.level.block.LightBlock) {
                continue;
            }
            short expected = idx < nativeIndex.length ? nativeIndex[idx] : -1;
            if (expected >= 0 && expected < nativePalette.length) {
                BlockState want = nativePalette[expected];
                if (want.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
                    continue;
                }
                if (now.getBlock() == want.getBlock()) {
                    continue;
                }
                // 液体把原生花草冲掉：立刻按蓝图恢复（恢复动作本身会把该格液体顶掉）
                if (isPlantState(want) && (now.isAir()
                        || now.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock)) {
                    level.setBlock(pos, want, 3);
                    continue;
                }
                if (!now.isAir() || !want.isAir()) {
                    markForeign(pos);
                }
            } else if (!now.isAir()) {
                markForeign(pos);
            }
        }
    }

    /** 开战/收场：只处理持续扫描标记过的位置，原生格恢复蓝图，其余清成空气。 */
    public static int flushForeignMarked(ServerLevel level) {
        if (!ready || FOREIGN.isEmpty()) {
            return 0;
        }
        int removed = 0;
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        java.util.Iterator<BlockPos> it = FOREIGN.iterator();
        while (it.hasNext()) {
            BlockPos pos = it.next();
            it.remove();
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockState now = level.getBlockState(pos);
            if (now.getBlock() instanceof net.minecraft.world.level.block.LightBlock) {
                continue;
            }
            BlockState target = air;
            int lx = pos.getX() - minX;
            int ly = pos.getY() - minY;
            int lz = pos.getZ() - minZ;
            if (lx >= 0 && ly >= 0 && lz >= 0 && lx < nativeSX && ly < nativeSY
                    && lz < nativeSZ) {
                int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
                int expected = idx < nativeIndex.length ? nativeIndex[idx] : -1;
                if (expected >= 0 && expected < nativePalette.length
                        && !nativePalette[expected].isAir()
                        && !(nativePalette[expected].getBlock()
                        instanceof net.minecraft.world.level.block.LiquidBlock)) {
                    target = nativePalette[expected];
                }
            }
            if (now.getBlock() != target.getBlock()) {
                // R1822：玩家的外来方块按正常破坏结算掉物品，不再直接蒸发；
                // 女仆自己搭的工作方块仍静默清除，避免把她的建材复制成掉落物。
                if (now.isAir()) {
                    level.setBlock(pos, target, 3);
                } else {
                    boolean technical = now.getBlock()
                            instanceof net.minecraft.world.level.block.TntBlock
                            || now.getBlock()
                            instanceof net.minecraft.world.level.block.BarrierBlock
                            // R1832：旧版误把灯换成凋零玫瑰；读档后的首次清场按技术方块静默清掉，
                            // 不走掉落物，避免旧存档一次性喷出成百上千个玫瑰物品。
                            || now.getBlock()
                            instanceof net.minecraft.world.level.block.WitherRoseBlock;
                    if (!technical
                            && !com.maidsmart.task.PlacedBlockTracker.isAnyPlaced(level, pos)) {
                        level.destroyBlock(pos, true);
                    }
                    if (level.getBlockState(pos).getBlock() != target.getBlock()) {
                        level.setBlock(pos, target, 3);
                    }
                }
                removed++;
            }
        }
        if (removed > 0) {
            PromaidLog.log("殉道坛", "清场 removed=" + removed);
        }
        return removed;
    }

    /** R1801：兼容旧调用名——现在只清理持续扫描标记的位置。 */
    public static int sweepNonNative(ServerLevel level) {
        return flushForeignMarked(level);
    }

    /** R1795：旧存档一次性去水——只访问蓝图里本来含水/液体的位置，分帧执行。 */
    private static void tickDewater(ServerLevel level) {
        if (dewaterTargets == null) {
            dewaterTargets = collectDewaterTargets(level);
            dewaterCursor = 0;
            PromaidLog.log("殉道坛", "去水目标 " + dewaterTargets.size());
        }
        int end = Math.min(dewaterCursor + DEWATER_BATCH, dewaterTargets.size());
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var waterlogged = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
        for (; dewaterCursor < end; dewaterCursor++) {
            BlockPos pos = dewaterTargets.get(dewaterCursor);
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
                level.setBlock(pos, air, 3);
                dewaterFixed++;
            } else if (state.hasProperty(waterlogged) && state.getValue(waterlogged)) {
                level.setBlock(pos, state.setValue(waterlogged, false), 3);
                dewaterFixed++;
            }
        }
        if (dewaterCursor >= dewaterTargets.size()) {
            dewaterPending = false;
            markerDewater = true;
            dewaterTargets = null;
            writeMarker(markerPath(level));
            PromaidLog.log("殉道坛", "去水完成 fixed=" + dewaterFixed);
        }
    }

    private static List<BlockPos> collectDewaterTargets(ServerLevel level) {
        List<BlockPos> out = new ArrayList<>();
        try {
            CompoundTag structure = readStructure();
            if (structure == null) {
                return out;
            }
            ListTag palette = structure.getList("palette", 10);
            BlockState[] states = new BlockState[palette.size()];
            var lookup = level.registryAccess().lookupOrThrow(Registries.BLOCK);
            for (int i = 0; i < states.length; i++) {
                states[i] = NbtUtils.readBlockState(lookup, palette.getCompound(i));
            }
            ListTag blocks = structure.getList("blocks", 10);
            for (int i = 0; i < blocks.size(); i++) {
                CompoundTag cell = blocks.getCompound(i);
                int state = cell.getInt("state");
                if (state < 0 || state >= states.length) {
                    continue;
                }
                BlockState st = states[state];
                boolean wet = st.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock;
                if (!wet && st.hasProperty(
                        net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)) {
                    wet = st.getValue(
                            net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED);
                }
                if (!wet) {
                    continue;
                }
                ListTag pos = cell.getList("pos", 3);
                out.add(new BlockPos(minX + pos.getInt(0), minY + pos.getInt(1),
                        minZ + pos.getInt(2)));
            }
        } catch (Throwable t) {
            PromaidLog.log("殉道坛", "去水索引异常：" + t);
            com.maidsmart.diag.Diag.swallow("AngelAltar.dewaterCollect", t);
        }
        return out;
    }

    /** R1795：旧存档里 R1793 的 15 级隐形灯统一降为 10 级；分帧扫结构包围盒。 */
    private static void tickLightMigrate(ServerLevel level) {
        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        long volume = (long) sx * sy * sz;
        long end = Math.min(volume, lightMigrateCursor + LIGHT_MIGRATE_BATCH);
        for (; lightMigrateCursor < end; lightMigrateCursor++) {
            int idx = (int) lightMigrateCursor;
            int x = idx % sx;
            int z = (idx / sx) % sz;
            int y = idx / (sx * sz);
            BlockPos pos = new BlockPos(minX + x, minY + y, minZ + z);
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof net.minecraft.world.level.block.LightBlock
                    && state.hasProperty(net.minecraft.world.level.block.LightBlock.LEVEL)
                    && state.getValue(net.minecraft.world.level.block.LightBlock.LEVEL) != LIGHT_LEVEL) {
                level.setBlock(pos, state.setValue(
                        net.minecraft.world.level.block.LightBlock.LEVEL, LIGHT_LEVEL), 2);
                lightsLowered++;
            }
        }
        if (lightMigrateCursor >= volume) {
            lightMigratePending = false;
            markerLight10 = true;
            writeMarker(markerPath(level));
            PromaidLog.log("殉道坛", "旧光源降亮 灯=" + lightsLowered);
        }
    }

    /** R1799：把旧存档的贴面灯迁回稀疏 8 格底光；顺带把底光等级统一到 10。 */
    private static void tickLightBaseMigrate(ServerLevel level) {
        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        long volume = (long) sx * sy * sz;
        long end = Math.min(volume, lightBaseCursor + LIGHT_BASE_BATCH);
        BlockState lightState = lightState(level);
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (; lightBaseCursor < end; lightBaseCursor++) {
            int idx = (int) lightBaseCursor;
            int x = idx % sx;
            int z = (idx / sx) % sz;
            int y = idx / (sx * sz);
            BlockPos pos = new BlockPos(minX + x, minY + y, minZ + z);
            BlockState state = level.getBlockState(pos);
            boolean grid = x % 8 == 0 && y % 8 == 0 && z % 8 == 0;
            if (state.getBlock() instanceof net.minecraft.world.level.block.LightBlock) {
                if (!grid) {
                    level.setBlock(pos, air, 2);
                    lightBaseRemoved++;
                } else if (state.hasProperty(net.minecraft.world.level.block.LightBlock.LEVEL)
                        && state.getValue(net.minecraft.world.level.block.LightBlock.LEVEL)
                        != LIGHT_LEVEL) {
                    level.setBlock(pos, state.setValue(
                            net.minecraft.world.level.block.LightBlock.LEVEL, LIGHT_LEVEL), 2);
                    lightBaseAdded++;
                }
            } else if (grid && state.isAir() && lightState != null) {
                level.setBlock(pos, lightState, 2);
                lightBaseAdded++;
            }
        }
        if (lightBaseCursor >= volume) {
            lightBasePending = false;
            markerLightBase = true;
            markerLight10 = true;
            markerDuelLights = duelLightsActive;
            writeMarker(markerPath(level));
            PromaidLog.log("殉道坛", "底光迁移完成 新增=" + lightBaseAdded
                    + " 移除=" + lightBaseRemoved);
        }
    }

    private static BlockState lightState(ServerLevel level) {
        Block light = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("minecraft", "light"));
        BlockState state = light == null ? null : light.defaultBlockState();
        if (state != null && state.hasProperty(net.minecraft.world.level.block.LightBlock.LEVEL)) {
            state = state.setValue(
                    net.minecraft.world.level.block.LightBlock.LEVEL, LIGHT_LEVEL);
        }
        return state;
    }

    /** R1799：切磋开始——开一场补光会话，清掉上一场可能残留的队列。 */
    public static void beginDuelLights(ServerLevel level) {
        if (level == null || !ready || !ensureNative(level)) {
            return;
        }
        duelLightsActive = true;
        duelScanned = 0L;
        duelStageTarget = 0L;
        duelTotal = nativeSX * nativeSY * nativeSZ;
        duelStep = 1; // R1801：按扁平索引从下往上扫，不再用互质步长打散
        if (duelPlaced == null) {
            duelPlaced = new ArrayList<>();
        } else {
            duelPlaced.clear();
        }
        markerDuelLights = true;
        writeMarker(markerPath(level));
    }

    /** R1801：本次复活补到第几段——每段补 1/4，进第 5 段铺满表面。 */
    public static void beginReviveLights(int nextPhase) {
        if (!duelLightsActive || duelTotal <= 0) {
            return;
        }
        double fraction = Math.min(1.0D,
                Math.max(0.0D, (nextPhase - 1) / (double) DUEL_STAGE_REVIVES));
        duelStageTarget = (long) Math.floor(duelTotal * fraction);
    }

    /** R1799：复活期间把剩余目标均匀摊到剩下的每一拍。 */
    public static void tickDuelLights(ServerLevel level, int reviveTicksLeft, int reviveTicksTotal) {
        if (!duelLightsActive || nativeIndex == null || duelTotal <= 0) {
            return;
        }
        long remain = duelStageTarget - duelScanned;
        if (remain <= 0) {
            return;
        }
        BlockState lightState = lightState(level);
        if (lightState == null) {
            return;
        }
        int ticks = Math.max(1, Math.min(reviveTicksLeft, reviveTicksTotal));
        long budget = Math.max(1L, (remain + ticks - 1) / ticks);
        for (long i = 0; i < budget && duelScanned < duelStageTarget; i++) {
            long k = duelScanned++;
            int idx = (int) k; // R1801：x→z→y 的扁平索引，天然从下往上
            short palette = nativeIndex[idx];
            if (palette < 0 || palette >= nativePalette.length) {
                continue;
            }
            if (nativePalette[palette].getBlock()
                    instanceof net.minecraft.world.level.block.LiquidBlock) {
                continue;
            }
            int x = idx % nativeSX;
            int z = (idx / nativeSX) % nativeSZ;
            int y = idx / (nativeSX * nativeSZ);
            int wx = minX + x;
            int wy = minY + y;
            int wz = minZ + z;
            addDuelLight(level, lightState, wx + 1, wy, wz);
            addDuelLight(level, lightState, wx - 1, wy, wz);
            addDuelLight(level, lightState, wx, wy + 1, wz);
            addDuelLight(level, lightState, wx, wy - 1, wz);
            addDuelLight(level, lightState, wx, wy, wz + 1);
            addDuelLight(level, lightState, wx, wy, wz - 1);
        }
    }

    private static void addDuelLight(ServerLevel level, BlockState lightState,
                                     int x, int y, int z) {
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) {
            return;
        }
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.getBlockState(pos).isAir()) {
            return;
        }
        level.setBlock(pos, lightState, 2);
        if (duelPlaced != null) {
            duelPlaced.add(pos);
        }
    }

    /** R1799：切磋结束——补的灯交给清理队列，失败退出时下次加载按 marker 回滚。 */
    public static void endDuelLights(ServerLevel level) {
        duelLightsActive = false;
        duelScanned = 0L;
        duelStageTarget = 0L;
        if (duelPlaced != null && !duelPlaced.isEmpty()) {
            duelCleanup = duelPlaced;
            duelPlaced = null;
            duelCleanupCursor = 0;
        } else {
            duelPlaced = null;
            if (level != null && duelCleanup == null) {
                markerDuelLights = duelLightsActive;
                writeMarker(markerPath(level));
            }
        }
    }

    private static void tickDuelLightCleanup(ServerLevel level) {
        if (duelCleanup == null) {
            return;
        }
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        int end = Math.min(duelCleanup.size(), duelCleanupCursor + LIGHT_CLEANUP_BATCH);
        for (; duelCleanupCursor < end; duelCleanupCursor++) {
            BlockPos pos = duelCleanup.get(duelCleanupCursor);
            if (level.getBlockState(pos).getBlock()
                    instanceof net.minecraft.world.level.block.LightBlock) {
                level.setBlock(pos, air, 2);
            }
        }
        if (duelCleanupCursor >= duelCleanup.size()) {
            int removed = duelCleanup.size();
            duelCleanup = null;
            duelCleanupCursor = 0;
            markerDuelLights = duelLightsActive;
            writeMarker(markerPath(level));
            PromaidLog.log("殉道坛", "切磋补光清理 灯=" + removed);
        }
    }

    /** 与体量互质的步长：让每次复活新增的灯在坛内分散开，而不是从下往上一层层堆。 */
    private static int pickDuelStep(int total) {
        if (total <= 1) {
            return 1;
        }
        int step = Math.min(1000003, total - 1);
        while (step > 1 && gcd(step, total) != 1) {
            step--;
        }
        return Math.max(1, step);
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return Math.abs(a);
    }

    /** R1794：从蓝图建原生索引（每座坛只建一次）；水方块也保留在索引里，但清场时按液体优先处理。 */
    private static boolean ensureNative(ServerLevel level) {
        if (nativeReady) {
            return true;
        }
        try {
            CompoundTag structure = readStructure();
            if (structure == null) {
                return false;
            }
            ListTag size = structure.getList("size", 3);
            int sx = size.getInt(0);
            int sy = size.getInt(1);
            int sz = size.getInt(2);
            if (sx <= 0 || sy <= 0 || sz <= 0) {
                return false;
            }
            ListTag palette = structure.getList("palette", 10);
            BlockState[] states = new BlockState[palette.size()];
            var lookup = level.registryAccess().lookupOrThrow(Registries.BLOCK);
            for (int i = 0; i < states.length; i++) {
                states[i] = NbtUtils.readBlockState(lookup, palette.getCompound(i));
            }
            short[] index = new short[sx * sy * sz];
            java.util.Arrays.fill(index, (short) -1);
            ListTag blocks = structure.getList("blocks", 10);
            for (int i = 0; i < blocks.size(); i++) {
                CompoundTag cell = blocks.getCompound(i);
                int state = cell.getInt("state");
                if (state < 0 || state >= states.length) {
                    continue;
                }
                ListTag p = cell.getList("pos", 3);
                int x = p.getInt(0);
                int y = p.getInt(1);
                int z = p.getInt(2);
                if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) {
                    continue;
                }
                index[((y * sz) + z) * sx + x] = (short) state;
            }
            nativePalette = states;
            nativeIndex = index;
            nativeSX = sx;
            nativeSY = sy;
            nativeSZ = sz;
            nativeReady = true;
            nativePlants = new ArrayList<>();
            for (int i = 0; i < index.length; i++) {
                int pal = index[i];
                if (pal >= 0 && pal < states.length && isPlantState(states[pal])) {
                    nativePlants.add(i);
                }
            }
            if (!sealedLoaded) {
                loadSealed(level);
            }
            // R1814：先按蓝图原始 y=7 玻璃取凸包，再 applySealed。反过来的话，
            // 封闭空腔补的玻璃会在地板层多出玻璃列，凸包被撑大，屏障带跟着超界。
            applyBarrierBand(level);
            applySealed(level);
            PromaidLog.log("殉道坛", "原生索引 " + sx + "x" + sy + "x" + sz
                    + " 方块=" + blocks.size());
            return true;
        } catch (Throwable t) {
            PromaidLog.log("殉道坛", "原生索引异常：" + t);
            com.maidsmart.diag.Diag.swallow("AngelAltar.native", t);
            return false;
        }
    }


    private static Path sealedPath(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve(SEALED);
    }

    private static void loadSealed(ServerLevel level) {
        SEALED_BOXES.clear();
        sealedPalette = -1;
        sealedLoaded = true;
        Path path = sealedPath(level);
        if (!Files.isRegularFile(path)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(path)) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                String[] parts = text.split("\\s+");
                if (parts.length < 6) {
                    continue;
                }
                int[] box = new int[6];
                for (int i = 0; i < 6; i++) {
                    box[i] = Integer.parseInt(parts[i]);
                }
                SEALED_BOXES.add(box);
            }
            PromaidLog.log("殉道坛", "封闭空腔记录 " + SEALED_BOXES.size() + " 个");
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.sealedLoad", t);
        }
    }

    private static void saveSealed(ServerLevel level) {
        try {
            List<String> lines = new ArrayList<>();
            lines.add("# R1813 sealed air pockets: x1 y1 z1 x2 y2 z2");
            for (int[] box : SEALED_BOXES) {
                lines.add(box[0] + " " + box[1] + " " + box[2] + " "
                        + box[3] + " " + box[4] + " " + box[5]);
            }
            Path path = sealedPath(level);
            Files.createDirectories(path.getParent());
            Files.write(path, lines);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltar.sealedSave", t);
        }
    }

    /** 玻璃下标：原生调色板里没有就追加一条，供 index 引用。 */
    private static int glassPalette() {
        if (sealedPalette >= 0 && sealedPalette < nativePalette.length) {
            return sealedPalette;
        }
        net.minecraft.world.level.block.state.BlockState glass = net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState();
        for (int i = 0; i < nativePalette.length; i++) {
            if (nativePalette[i].getBlock() == glass.getBlock()) {
                sealedPalette = i;
                return i;
            }
        }
        BlockState[] grown = java.util.Arrays.copyOf(nativePalette, nativePalette.length + 1);
        grown[grown.length - 1] = glass;
        nativePalette = grown;
        sealedPalette = grown.length - 1;
        return sealedPalette;
    }

    private static int applySealed(ServerLevel level) {
        if (!ready || nativeIndex == null || nativePalette == null || SEALED_BOXES.isEmpty()) {
            return 0;
        }
        int pal = glassPalette();
        if (pal < 0) {
            return 0;
        }
        BlockState glass = nativePalette[pal];
        int changed = 0;
        for (int[] box : SEALED_BOXES) {
            int x1 = Math.max(minX, Math.min(box[0], box[3]));
            int t1 = Math.max(minY, Math.min(box[1], box[4]));
            int z1 = Math.max(minZ, Math.min(box[2], box[5]));
            int x2 = Math.min(maxX, Math.max(box[0], box[3]));
            int t2 = Math.min(maxY, Math.max(box[1], box[4]));
            int z2 = Math.min(maxZ, Math.max(box[2], box[5]));
            for (int y = t1; y <= t2; y++) {
                for (int z = z1; z <= z2; z++) {
                    for (int x = x1; x <= x2; x++) {
                        int lx = x - minX;
                        int ly = y - minY;
                        int lz = z - minZ;
                        if (lx < 0 || ly < 0 || lz < 0 || lx >= nativeSX || ly >= nativeSY
                                || lz >= nativeSZ) {
                            continue;
                        }
                        int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
                        if (nativeIndex[idx] != -1) {
                            continue;
                        }
                        nativeIndex[idx] = (short) pal;
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.isLoaded(pos)) {
                            level.setBlock(pos, glass, 3);
                            changed++;
                        }
                    }
                }
            }
        }
        return changed;
    }

    /**
     * R1814：中央玻璃场地下方 y=3..6 的屏障带。
     *
     * <p>只处理蓝图空气格；屏障写进原生索引，既参与落脚扫描，也不会被清场扫掉。
     */
    private static BlockState barrierState() {
        Block block = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", "barrier"));
        if (block == null || block == net.minecraft.world.level.block.Blocks.AIR) {
            return null;
        }
        return block.defaultBlockState();
    }

    private static int barrierPaletteIndex() {
        if (barrierPalette >= 0 && barrierPalette < nativePalette.length) {
            return barrierPalette;
        }
        BlockState barrier = barrierState();
        if (barrier == null) {
            return -1;
        }
        for (int i = 0; i < nativePalette.length; i++) {
            if (nativePalette[i].getBlock() == barrier.getBlock()) {
                barrierPalette = i;
                return i;
            }
        }
        BlockState[] grown = java.util.Arrays.copyOf(nativePalette, nativePalette.length + 1);
        grown[grown.length - 1] = barrier;
        nativePalette = grown;
        barrierPalette = grown.length - 1;
        return barrierPalette;
    }

    private static boolean isArenaGlass(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return path.contains("glass") && !path.contains("pane");
    }

    private static int applyBarrierBand(ServerLevel level) {
        if (!ready || barrierApplied || nativeIndex == null || nativePalette == null
                || nativeSX <= 0 || nativeSZ <= 0 || nativeSY <= 7) {
            return 0;
        }
        int pal = barrierPaletteIndex();
        if (pal < 0) {
            PromaidLog.log("殉道坛", "屏障带跳过：取不到 minecraft:barrier");
            barrierApplied = true;
            return 0;
        }
        BlockState barrier = nativePalette[pal];
        boolean[] glass = new boolean[nativeSX * nativeSZ];
        int yGlass = 7;
        for (int z = 0; z < nativeSZ; z++) {
            for (int x = 0; x < nativeSX; x++) {
                int idx = ((yGlass * nativeSZ) + z) * nativeSX + x;
                int state = nativeIndex[idx];
                if (state >= 0 && state < nativePalette.length
                        && isArenaGlass(nativePalette[state])) {
                    glass[z * nativeSX + x] = true;
                }
            }
        }
        AltarBarrierPlan.Plan plan = AltarBarrierPlan.plan(nativeSX, nativeSZ, glass);
        int changed = 0;
        int unloaded = 0;
        for (int y = 3; y <= 6; y++) {
            for (int z = 0; z < nativeSZ; z++) {
                for (int x = 0; x < nativeSX; x++) {
                    if (!plan.mask[z * nativeSX + x]) {
                        continue;
                    }
                    int idx = ((y * nativeSZ) + z) * nativeSX + x;
                    int state = nativeIndex[idx];
                    if (state != -1 && (state < 0 || state >= nativePalette.length
                            || !nativePalette[state].isAir())) {
                        continue;
                    }
                    nativeIndex[idx] = (short) pal;
                    BlockPos pos = new BlockPos(minX + x, minY + y, minZ + z);
                    if (!level.isLoaded(pos)) {
                        barrierPending.add(pos);
                        unloaded++;
                        continue;
                    }
                    level.setBlock(pos, barrier, 3);
                    changed++;
                }
            }
        }
        barrierApplied = true;
        PromaidLog.log("殉道坛", "中央场地屏障带 " + changed + " 格，玻璃列 "
                + plan.glassColumns + "，凸包 " + plan.hullVertices
                + (unloaded > 0 ? "，未加载 " + unloaded : ""));
        return changed;
    }

    /** R1814：区块加载后补放屏障带；每 20 拍最多处理 512 格。 */
    private static void tickBarrierPending(ServerLevel level) {
        if (!ready || barrierPending.isEmpty() || nativeIndex == null || nativePalette == null
                || barrierPalette < 0 || barrierPalette >= nativePalette.length) {
            return;
        }
        BlockState barrier = nativePalette[barrierPalette];
        int budget = 512;
        for (int i = barrierPending.size() - 1; i >= 0 && budget > 0; i--) {
            BlockPos pos = barrierPending.get(i);
            if (!level.isLoaded(pos)) {
                continue;
            }
            int lx = pos.getX() - minX;
            int ly = pos.getY() - minY;
            int lz = pos.getZ() - minZ;
            if (lx < 0 || ly < 0 || lz < 0 || lx >= nativeSX || ly >= nativeSY || lz >= nativeSZ) {
                barrierPending.remove(i);
                continue;
            }
            int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
            if (nativeIndex[idx] == (short) barrierPalette
                    && level.getBlockState(pos).getBlock() != barrier.getBlock()) {
                level.setBlock(pos, barrier, 3);
                barrierPendingPlaced++;
            }
            barrierPending.remove(i);
            budget--;
        }
        if (barrierPending.isEmpty()) {
            PromaidLog.log("殉道坛", "屏障带补放完成 共 " + barrierPendingPlaced + " 格");
        }
    }


    /**
     * R1813：扫一遍坛体蓝图空气格，报告与外界不相通的「封闭空腔」。
     *
     * <p>从包围盒六个面上的空气格做洪水，能到达的都算开放区域；剩下的空气格就是被实体方块包住的腔体。
     * 只读，不改世界；返回可直接打印的文本行（按体积从大到小，最多 24 个）。
     */
    public static List<String> sealScan(ServerLevel level) {
        List<String> lines = new ArrayList<>();
        if (!ready || !ensureNative(level) || level != boundLevel || nativeIndex == null) {
            return lines;
        }
        int sx = nativeSX;
        int sy = nativeSY;
        int sz = nativeSZ;
        int total = sx * sy * sz;
        boolean[] seen = new boolean[total];
        int[] queue = new int[total];
        int head = 0;
        int tail = 0;
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                int row = ((y * sz) + z) * sx;
                if (nativeIndex[row] == -1 && !seen[row]) {
                    seen[row] = true;
                    queue[tail++] = row;
                }
                int last = row + sx - 1;
                if (nativeIndex[last] == -1 && !seen[last]) {
                    seen[last] = true;
                    queue[tail++] = last;
                }
            }
        }
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                int lo = (z * sx) + x;
                if (nativeIndex[lo] == -1 && !seen[lo]) {
                    seen[lo] = true;
                    queue[tail++] = lo;
                }
                int hi = (((sy - 1) * sz) + z) * sx + x;
                if (nativeIndex[hi] == -1 && !seen[hi]) {
                    seen[hi] = true;
                    queue[tail++] = hi;
                }
            }
        }
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                int lo = ((y * sz) * sx) + x;
                if (nativeIndex[lo] == -1 && !seen[lo]) {
                    seen[lo] = true;
                    queue[tail++] = lo;
                }
                int hi = (((y * sz) + sz - 1) * sx) + x;
                if (nativeIndex[hi] == -1 && !seen[hi]) {
                    seen[hi] = true;
                    queue[tail++] = hi;
                }
            }
        }
        int plane = sx * sz;
        while (head < tail) {
            int idx = queue[head++];
            int lx = idx % sx;
            int lz = (idx / sx) % sz;
            int ly = idx / plane;
            if (lx > 0 && nativeIndex[idx - 1] == -1 && !seen[idx - 1]) {
                seen[idx - 1] = true;
                queue[tail++] = idx - 1;
            }
            if (lx < sx - 1 && nativeIndex[idx + 1] == -1 && !seen[idx + 1]) {
                seen[idx + 1] = true;
                queue[tail++] = idx + 1;
            }
            if (lz > 0 && nativeIndex[idx - sx] == -1 && !seen[idx - sx]) {
                seen[idx - sx] = true;
                queue[tail++] = idx - sx;
            }
            if (lz < sz - 1 && nativeIndex[idx + sx] == -1 && !seen[idx + sx]) {
                seen[idx + sx] = true;
                queue[tail++] = idx + sx;
            }
            if (ly > 0 && nativeIndex[idx - plane] == -1 && !seen[idx - plane]) {
                seen[idx - plane] = true;
                queue[tail++] = idx - plane;
            }
            if (ly < sy - 1 && nativeIndex[idx + plane] == -1 && !seen[idx + plane]) {
                seen[idx + plane] = true;
                queue[tail++] = idx + plane;
            }
        }
        int pockets = 0;
        int small = 0;
        List<int[]> big = new ArrayList<>();
        for (int start = 0; start < total; start++) {
            if (seen[start] || nativeIndex[start] != -1) {
                continue;
            }
            pockets++;
            head = 0;
            tail = 0;
            queue[tail++] = start;
            seen[start] = true;
            int minLx = sx;
            int minLy = sy;
            int minLz = sz;
            int maxLx = 0;
            int maxLy = 0;
            int maxLz = 0;
            int size = 0;
            while (head < tail) {
                int idx = queue[head++];
                int lx = idx % sx;
                int lz = (idx / sx) % sz;
                int ly = idx / plane;
                size++;
                if (lx < minLx) {
                    minLx = lx;
                }
                if (ly < minLy) {
                    minLy = ly;
                }
                if (lz < minLz) {
                    minLz = lz;
                }
                if (lx > maxLx) {
                    maxLx = lx;
                }
                if (ly > maxLy) {
                    maxLy = ly;
                }
                if (lz > maxLz) {
                    maxLz = lz;
                }
                if (lx > 0 && !seen[idx - 1] && nativeIndex[idx - 1] == -1) {
                    seen[idx - 1] = true;
                    queue[tail++] = idx - 1;
                }
                if (lx < sx - 1 && !seen[idx + 1] && nativeIndex[idx + 1] == -1) {
                    seen[idx + 1] = true;
                    queue[tail++] = idx + 1;
                }
                if (lz > 0 && !seen[idx - sx] && nativeIndex[idx - sx] == -1) {
                    seen[idx - sx] = true;
                    queue[tail++] = idx - sx;
                }
                if (lz < sz - 1 && !seen[idx + sx] && nativeIndex[idx + sx] == -1) {
                    seen[idx + sx] = true;
                    queue[tail++] = idx + sx;
                }
                if (ly > 0 && !seen[idx - plane] && nativeIndex[idx - plane] == -1) {
                    seen[idx - plane] = true;
                    queue[tail++] = idx - plane;
                }
                if (ly < sy - 1 && !seen[idx + plane] && nativeIndex[idx + plane] == -1) {
                    seen[idx + plane] = true;
                    queue[tail++] = idx + plane;
                }
            }
            if (size < 8) {
                small++;
                continue;
            }
            big.add(new int[]{size, minX + minLx, minY + minLy, minZ + minLz,
                    minX + maxLx, minY + maxLy, minZ + maxLz});
        }
        big.sort((a, b) -> Integer.compare(b[0], a[0]));
        lines.add("封闭空腔 " + pockets + " 个（>=8 格的 " + big.size()
                + " 个，<8 格的 " + small + " 个）");
        int listed = Math.min(24, big.size());
        for (int i = 0; i < listed; i++) {
            int[] c = big.get(i);
            lines.add("#" + (i + 1) + " 体积 " + c[0]
                    + " 范围 [" + c[1] + " " + c[2] + " " + c[3]
                    + "] ~ [" + c[4] + " " + c[5] + " " + c[6] + "]");
        }
        if (big.size() > listed) {
            lines.add("… 其余 " + (big.size() - listed) + " 个略");
        }
        lines.add("用 /maid_smart altar pos1 x y z 与 pos2 x y z 标范围，再 fill。");
        return lines;
    }

    /**
     * R1813：把玩家框选的一个长方体里的「蓝图空气格」全部改成玻璃。
     * 返回实际填了几格；超过 {@link #SEAL_MAX_CELLS} 直接拒绝（防手滑选中整座坛）。
     */
    public static int sealFill(ServerLevel level, int x1, int y1, int z1,
                               int x2, int y2, int z2) {
        if (!ready || !ensureNative(level) || level != boundLevel || nativeIndex == null) {
            return -1;
        }
        long volume = (long) (Math.abs(x2 - x1) + 1) * (Math.abs(y2 - y1) + 1)
                * (Math.abs(z2 - z1) + 1);
        if (volume > SEAL_MAX_CELLS) {
            return -2;
        }
        net.minecraft.world.phys.AABB safe = new net.minecraft.world.phys.AABB(
                Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2) + 1.0D, Math.max(y1, y2) + 1.0D, Math.max(z1, z2) + 1.0D);
        if (!level.getEntitiesOfClass(net.minecraft.world.entity.player.Player.class, safe).isEmpty()
                || !level.getEntitiesOfClass(EntityBulletAngel.class, safe).isEmpty()) {
            return -3;
        }
        SEALED_BOXES.add(new int[]{x1, y1, z1, x2, y2, z2});
        int placed = applySealed(level);
        saveSealed(level);
        PromaidLog.log("殉道坛", "封闭空腔填充 " + volume + " 格，落玻璃 " + placed);
        return placed;
    }

    /** R1813：撤销全部框选——玻璃格还原成空气，索引还原成 -1。 */
    public static int sealClear(ServerLevel level) {
        if (!ready || !ensureNative(level) || level != boundLevel || nativeIndex == null) {
            return -1;
        }
        int removed = 0;
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (int[] box : SEALED_BOXES) {
            int x1 = Math.max(minX, Math.min(box[0], box[3]));
            int y1 = Math.max(minY, Math.min(box[1], box[4]));
            int z1 = Math.max(minZ, Math.min(box[2], box[5]));
            int x2 = Math.min(maxX, Math.max(box[0], box[3]));
            int y2 = Math.min(maxY, Math.max(box[1], box[4]));
            int z2 = Math.min(maxZ, Math.max(box[2], box[5]));
            for (int y = y1; y <= y2; y++) {
                for (int z = z1; z <= z2; z++) {
                    for (int x = x1; x <= x2; x++) {
                        int lx = x - minX;
                        int ly = y - minY;
                        int lz = z - minZ;
                        if (lx < 0 || ly < 0 || lz < 0 || lx >= nativeSX || ly >= nativeSY
                                || lz >= nativeSZ) {
                            continue;
                        }
                        int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
                        if (nativeIndex[idx] != sealedPalette) {
                            continue;
                        }
                        nativeIndex[idx] = -1;
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.isLoaded(pos) && level.getBlockState(pos).getBlock() == net.minecraft.world.level.block.Blocks.GLASS) {
                            level.setBlock(pos, air, 3);
                            removed++;
                        }
                    }
                }
            }
        }
        SEALED_BOXES.clear();
        sealedPalette = -1;
        saveSealed(level);
        PromaidLog.log("殉道坛", "封闭空腔撤销，还原 " + removed);
        return removed;
    }

    /** R1813：把 3D 预览里的局部坐标（x 0..sx-1）换成世界坐标；坛未就位返回 null。 */
    public static BlockPos localToWorld(int lx, int ly, int lz) {
        if (!ready || nativeIndex == null) {
            return null;
        }
        return new BlockPos(minX + lx, minY + ly, minZ + lz);
    }

    /** R1813：框选/填玻璃用的可读状态。 */
    public static String sealStatus() {
        return "封闭空腔框选 " + SEALED_BOXES.size() + " 个，玻璃下标 " + sealedPalette;
    }

    public static boolean inside(ServerLevel level, double x, double y, double z) {
        return ready && isAltarDimension(level)
                && x >= minX - 2 && x <= maxX + 2
                && y >= minY - 2 && y <= maxY + 2
                && z >= minZ - 2 && z <= maxZ + 2;
    }

    public static boolean inside(ServerLevel level, BlockPos pos) {
        return inside(level, pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * R1836：切磋离场判定的三维状态。水平走出结构仍算立即离场；
     * 被重锤/风暴垂直击飞到坛顶以上只给宽限，由调用方计时 3 秒内是否返回；
     * 掉到坛底以下算真正离场。
     */
    public static final int DUEL_OUT_LEFT = 0;
    public static final int DUEL_IN = 1;
    public static final int DUEL_ABOVE = 2;
    public static final int DUEL_BELOW = 3;

    public static int duelArenaState(ServerLevel level, double x, double y, double z) {
        // R1844：R1842 迁到独立维度时只改了 Forge，Neo 这里仍拿主世界判定，
        // 导致坛内刚开战就被当成「跑出结构」。统一改认坛维度。
        if (!ready || !isAltarDimension(level)) {
            return DUEL_OUT_LEFT;
        }
        if (x < minX - 2 || x > maxX + 2 || z < minZ - 2 || z > maxZ + 2) {
            return DUEL_OUT_LEFT;
        }
        if (y > maxY + 2) {
            return DUEL_ABOVE;
        }
        if (y < minY - 2) {
            return DUEL_BELOW;
        }
        return DUEL_IN;
    }

    /**
     * R1794：该位置是否为蓝图原生方块（按方块类型比对，容忍楼梯朝向等状态变化）。
     * 只有原生坛体受不可破坏保护；玩家新增方块仍可被破坏，并在开战/收场时由天使清场。
     */
    public static boolean isNative(ServerLevel level, BlockPos pos) {
        if (!ready || !ensureNative(level)) {
            return false;
        }
        if (!isAltarDimension(level)) {
            return false;
        }
        int lx = pos.getX() - minX;
        int ly = pos.getY() - minY;
        int lz = pos.getZ() - minZ;
        if (lx < 0 || ly < 0 || lz < 0 || lx >= nativeSX || ly >= nativeSY || lz >= nativeSZ) {
            return false;
        }
        int idx = ((ly * nativeSZ) + lz) * nativeSX + lx;
        int expected = idx < nativeIndex.length ? nativeIndex[idx] : -1;
        return expected >= 0 && expected < nativePalette.length
                && nativePalette[expected].getBlock() == level.getBlockState(pos).getBlock();
    }

    /**
     * R1805：写入级保护——命令 / 第三方 setBlock / 发射器流体都从 Level.setBlock 走到这里。
     * <p>拦两类：把液体（含含水方块）放进坛内；替换当前的原生非空气方块。
     * 同方块换状态（去水、朝向）放行，清掉液体放行，原生空气格仍允许普通外来方块。
     */
    public static boolean protectsBlock(net.minecraft.world.level.Level level, BlockPos pos,
                                        net.minecraft.world.level.block.state.BlockState state) {
        if (!(level instanceof ServerLevel server) || state == null || !enabledFor(server)
                || !inside(server, pos)) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState current = server.getBlockState(pos);
        // 清除液体永远放行（旧存档去水/清场）
        if (current.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock
                && state.isAir()) {
            return false;
        }
        // 源水/流水/岩浆都不允许进入坛内
        if (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
            return true;
        }
        // 含水方块也算把液体带进来
        if (!state.getFluidState().isEmpty() && current.getFluidState().isEmpty()
                && state.getBlock() != current.getBlock()) {
            return true;
        }
        // 只保护原生非空气方块；同方块换状态放行
        return !current.isAir() && isNative(server, pos)
                && state.getBlock() != current.getBlock();
    }

    /** R1805：破坏级保护——在掉落结算前拦下，避免 destroyBlock 先掉物品。 */
    public static boolean protectsBreak(net.minecraft.world.level.Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server) || !enabledFor(server)
                || !inside(server, pos)) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState current = server.getBlockState(pos);
        return !current.isAir() && isNative(server, pos);
    }

    public static boolean teleport(ServerPlayer player) {
        if (!ready || player.getServer() == null) {
            return false;
        }
        // R1842：刷怪蛋 / 指令路径也要记返回点；升空路径已经记过就不覆盖高空坐标。
        if (!AngelAltarPortal.hasReturn(player)) {
            AngelAltarPortal.rememberReturn(player);
        }
        return teleportToAltar(player);
    }

    /** R1842：只负责把人送进坛维度并收尾，不碰返回点（升空流程由 portal 自己记）。 */
    public static boolean teleportToAltar(ServerPlayer player) {
        if (!ready || player == null) {
            return false;
        }
        ServerLevel target = altarLevel(player.getServer());
        if (target == null) {
            return false;
        }
        target.getChunk(((int) Math.floor(teleX)) >> 4, ((int) Math.floor(teleZ)) >> 4);
        player.teleportTo(target, teleX, teleY, teleZ, player.getYRot(), player.getXRot());
        AngelAltarPortal.onArrive(player);
        // R1848：入场立刻补一包黄昏，避免客户端先闪一帧主世界夜晚。
        if (!duelTimeActive(target)) {
            broadcastAltarTime(target, player);
        }
        return true;
    }
}
