package com.maidsmart.build;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 【R1214/R1217】图纸里的实体（矿车、船、盔甲架……）落位。
 *
 * <p>结构格式的方块表里没有实体：它们在 litematic/schem 的 Entities 里，旧版解析只读方块
 * 与方块实体，于是「图纸里画着的车/盔甲架」永远建不出来。这里在导入图纸时单独采一份
 * （id + 相对坐标 + 完整 NBT），完工时按图补上——材料照收，创造模式主人免料。
 *
 * <p>白名单只放「有对应物品形态、不会自主行动」的实体：矿车族 / 船族 / 盔甲架。敌对生物、
 * 点燃的 TNT、掉落物、命令方块矿车一律不放，避免蓝图变成刷怪笼或刷物品机。
 *
 * <p>坐标表按图纸 id 挂在内存里；目录每次重扫会重新采集（蓝图文件还在就能跨重启）。
 */
public final class BlueprintEntities {
    private BlueprintEntities() {
    }

    /** 一个待落位实体：id + 相对建造原点的坐标 + 原始 NBT（保留装备/容器内容/姿势）。 */
    public static final class Spawn {
        public final String id;
        public final double x;
        public final double y;
        public final double z;
        public final CompoundTag nbt;

        public Spawn(String id, double x, double y, double z, CompoundTag nbt) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.nbt = nbt;
        }
    }

    private static final Map<String, List<Spawn>> BY_KEY = new ConcurrentHashMap<>();

    /** 世界存档提取的一次性结果（extractFromWorldZip → loadExternalFile 取走）。 */
    private static volatile List<Spawn> PENDING_WORLD = null;

    /** 导入图纸时采集实体（按图纸 id 存着，完工时用）。 */
    public static void capture(String key, CompoundTag tag, String ext) {
        if (key == null || tag == null) {
            return;
        }
        List<Spawn> out = new ArrayList<>();
        if (".litematic".equals(ext)) {
            captureLitematic(tag, out);
        } else if (".schem".equals(ext) || ".schematic".equals(ext) || ".nbt".equals(ext)) {
            captureFlat(tag, out);
        }
        put(key, out);
    }

    /** 世界存档提取路径的结果（坐标已是相对值）。 */
    public static void captureExtracted(String key, List<Spawn> out) {
        if (key != null) {
            put(key, out);
        }
    }

    private static void put(String key, List<Spawn> out) {
        if (out == null || out.isEmpty()) {
            return;
        }
        int cap = Math.max(0, com.maidsmart.config.MaidSmartConfig.BUILD_MAX_ENTITIES.get());
        if (out.size() > cap) {
            out = new ArrayList<>(out.subList(0, cap));
        }
        BY_KEY.put(key, out);
        BlueprintLib.LOGGER.info("blueprint entities: {} 记下 {} 个实体，完工时按图落位", key, out.size());
    }

    /** 世界存档提取侧：交出本次采集的实体（调用后清空）。 */
    public static void stashWorld(List<Spawn> out) {
        PENDING_WORLD = out;
    }

    public static List<Spawn> takeWorld() {
        List<Spawn> out = PENDING_WORLD;
        PENDING_WORLD = null;
        return out;
    }

    /**
     * 按图纸 id 把实体放进已经建好的场地。
     *
     * @return 实际落位个数（缺料/已存在/位置被占/未知实体跳过）
     */
    public static int spawnFor(ServerLevel level, BlockPos origin, String blueprintId,
                               EntityMaid maid, BuildPlan.Progress prog) {
        if (prog != null && prog.entitiesSpawned) {
            return 0; // 同一计划只放一次；补建/重复下达不重复刷
        }
        List<Spawn> list = blueprintId == null ? null : BY_KEY.get(blueprintId);
        if (list == null || list.isEmpty()) {
            if (prog != null) {
                prog.entitiesSpawned = true;
            }
            return 0;
        }
        int cap = Math.max(0, com.maidsmart.config.MaidSmartConfig.BUILD_MAX_ENTITIES.get());
        int spawned = 0;
        int missing = 0;
        int exists = 0;
        int skipped = 0;
        for (Spawn s : list) {
            if (spawned >= cap) {
                skipped += list.size() - spawned - missing - exists;
                break;
            }
            if (itemIdFor(s.id) == null) {
                skipped++;
                continue;
            }
            double wx = origin.m_123341_() + s.x;
            double wy = origin.m_123342_() + s.y;
            double wz = origin.m_123343_() + s.z;
            BlockPos pos = new BlockPos((int) Math.floor(wx), (int) Math.floor(wy), (int) Math.floor(wz));
            if (!level.m_46749_(pos)) {
                skipped++;
                continue;
            }
            if (!(level.m_8055_(pos).m_60812_(level, pos).m_83281_())) {
                skipped++; // 目标格被实体方块占着：不放，免得卡进墙里
                continue;
            }
            if (existsNear(level, s.id, wx, wy, wz)) {
                exists++;
                continue;
            }
            Entity e = buildEntity(level, s, wx, wy, wz);
            if (e == null) {
                skipped++;
                continue;
            }
            Item item = ITEM_FOR(itemIdFor(s.id));
            if (item != null && !take(maid, item)) {
                missing++;
                continue;
            }
            level.m_7967_(e);
            spawned++;
        }
        if (prog != null) {
            prog.entitiesSpawned = true;
        }
        if (missing > 0) {
            BlueprintLib.LOGGER.info("blueprint entities: 缺料跳过 {} 个实体（车/盔甲架要放进女仆背包或手里）", missing);
        }
        if (exists > 0) {
            BlueprintLib.LOGGER.info("blueprint entities: {} 个实体已存在，跳过（补建不重复刷）", exists);
        }
        if (skipped > 0) {
            BlueprintLib.LOGGER.info("blueprint entities: 跳过 {} 个实体（位置被占/超出上限/不支持的类型）", skipped);
        }
        return spawned;
    }

    /** 读 NBT 创建实体：保留装备/内容/姿势，清掉会串档或拽人的字段。 */
    private static Entity buildEntity(ServerLevel level, Spawn s, double wx, double wy, double wz) {
        CompoundTag tag = sanitize(s.nbt.m_6426_(), true);
        tag.m_128473_("UUID");
        tag.m_128473_("Pos");
        tag.m_128473_("Motion");
        tag.m_128473_("Passengers");
        tag.m_128473_("Leash");
        tag.m_128473_("Vehicle");
        tag.m_128473_("Riding");
        tag.m_128473_("PortalCooldown");
        tag.m_128473_("TileX");
        tag.m_128473_("TileY");
        tag.m_128473_("TileZ");
        Entity e = EntityType.m_20645_(tag, level, x -> x);
        if (e == null) {
            return null;
        }
        e.m_6034_(wx, wy, wz);
        return e;
    }

    /** 内容开关：关掉时只放空容器/空手盔甲架（防「图纸白送资源」）。 */
    public static CompoundTag sanitize(CompoundTag tag, boolean entity) {
        if (tag == null || com.maidsmart.config.MaidSmartConfig.BUILD_KEEP_BLUEPRINT_CONTENTS.get()) {
            return tag;
        }
        CompoundTag c = tag.m_6426_();
        c.m_128473_("Items");
        if (entity) {
            c.m_128473_("ArmorItems");
            c.m_128473_("HandItems");
            c.m_128473_("Item");
            c.m_128473_("Inventory");
        }
        return c;
    }

    private static boolean existsNear(ServerLevel level, String id, double x, double y, double z) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                x - 1.0, y - 1.0, z - 1.0, x + 1.0, y + 1.0, z + 1.0);
        for (Entity e : level.m_45976_(Entity.class, box)) {
            net.minecraft.resources.ResourceLocation key = net.minecraft.world.entity.EntityType.m_20613_(e.m_6095_());
            if (key != null && key.toString().equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static boolean take(EntityMaid maid, Item item) {
        if (maid == null) {
            return false;
        }
        if (maid.m_269323_() instanceof net.minecraft.world.entity.player.Player owner
                && BlueprintMaterials.isCreative(owner)) {
            return true;
        }
        return !BlueprintMaterials.extractExact(maid.getAvailableInv(true), item, 1).m_41619_();
    }

    /** 实体 id → 物品 id；不在白名单返回 null（没有物品形态的一律不放）。 */
    private static String itemIdFor(String id) {
        if (id == null) {
            return null;
        }
        switch (id) {
            case "minecraft:minecart":
            case "minecraft:chest_minecart":
            case "minecraft:hopper_minecart":
            case "minecraft:furnace_minecart":
            case "minecraft:tnt_minecart":
            case "minecraft:armor_stand":
                return id;
            case "minecraft:boat":
                return "minecraft:oak_boat";
            case "minecraft:chest_boat":
                return "minecraft:oak_chest_boat";
            default:
                return id.endsWith("_boat") ? id : null;
        }
    }

    private static Item ITEM_FOR(String id) {
        return net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(new net.minecraft.resources.ResourceLocation(id));
    }

    private static void captureFlat(CompoundTag tag, List<Spawn> out) {
        ListTag list = tag.m_128437_("entities", 10);
        if (list.isEmpty()) {
            list = tag.m_128437_("Entities", 10);
        }
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.m_128728_(i);
            double[] pos = readPos(e, "pos");
            if (pos == null) {
                pos = readPos(e, "Pos");
            }
            if (pos == null) {
                continue;
            }
            CompoundTag data = e.m_128425_("nbt", 10) ? e.m_128469_("nbt").m_6426_() : e.m_6426_();
            String id = data.m_128461_("id");
            if (id.isEmpty()) {
                id = data.m_128461_("Id");
            }
            if (id.isEmpty()) {
                continue;
            }
            out.add(new Spawn(id, pos[0], pos[1], pos[2], data));
        }
    }

    private static void captureLitematic(CompoundTag tag, List<Spawn> out) {
        CompoundTag regions = tag.m_128469_("Regions");
        if (regions.m_128456_()) {
            return;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        for (String k : regions.m_128431_()) {
            CompoundTag region = regions.m_128469_(k);
            int[] min = regionMin(region);
            minX = Math.min(minX, min[0]);
            minY = Math.min(minY, min[1]);
            minZ = Math.min(minZ, min[2]);
        }
        for (String k : regions.m_128431_()) {
            CompoundTag region = regions.m_128469_(k);
            int[] min = regionMin(region);
            ListTag list = region.m_128437_("Entities", 10);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag e = list.m_128728_(i);
                CompoundTag data = e.m_128425_("Entity", 10) ? e.m_128469_("Entity").m_6426_() : e.m_6426_();
                String id = data.m_128461_("id");
                double[] pos = readPos(e, "Pos");
                if (id.isEmpty() || pos == null) {
                    continue;
                }
                // litematic 的实体 Pos 相对区域原点，方块循环也是这么归一
                out.add(new Spawn(id,
                        min[0] + pos[0] - minX,
                        min[1] + pos[1] - minY,
                        min[2] + pos[2] - minZ,
                        data));
            }
        }
    }

    private static double[] readPos(CompoundTag e, String key) {
        ListTag d = e.m_128437_(key, 6);
        if (d.size() == 3) {
            return new double[]{d.m_128772_(0), d.m_128772_(1), d.m_128772_(2)};
        }
        ListTag i = e.m_128437_(key, 3);
        if (i.size() == 3) {
            return new double[]{i.m_128763_(0), i.m_128763_(1), i.m_128763_(2)};
        }
        int[] arr = e.m_128465_(key);
        if (arr.length == 3) {
            return new double[]{arr[0], arr[1], arr[2]};
        }
        return null;
    }

    private static int[] regionMin(CompoundTag region) {
        CompoundTag pos = region.m_128469_("Position");
        CompoundTag size = region.m_128469_("Size");
        return new int[]{pos.m_128451_("x") + Math.min(0, size.m_128451_("x") + 1),
                pos.m_128451_("y") + Math.min(0, size.m_128451_("y") + 1),
                pos.m_128451_("z") + Math.min(0, size.m_128451_("z") + 1)};
    }
}
