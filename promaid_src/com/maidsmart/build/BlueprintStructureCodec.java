package com.maidsmart.build;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 结构文件 → 统一 NBT 的格式解码（早期内部 从 BlueprintLib 拆出）。
 * 
 * litematic / .schem / .schematic 三种格式各自解成规范化的 CompoundTag，
 * 再由 BlueprintLib.parseStructure 走同一套步骤生成逻辑。
 */
public final class BlueprintStructureCodec {
    private BlueprintStructureCodec() {
    }

    static volatile int noItemCells = 0;

    /**
     * 「二次半块」= 门的上半扇：放置下半扇后由放置侧补全（{@code ensureDoorUpper}），蓝图里的上半扇
     * 步骤直接跳过——**一件门物品只对应两格**，两扇都从计划里放会吞两份料。
     * 床**不走这里**（旧版把 {@code part=head} 也当二次半块跳过，可床没有补全代码 → 只落下 foot 半扇，
     * 而原版床掉落表只在 {@code part=head} 时给物品 → "床只剩半张、挖了也不掉"）；床现在由
     * {@link BlueprintLib#parseStructure} 按"配对半扇在不在计划里"单独判（见 {@link #isRedundantBedHalf}）。
     */
    static boolean isSecondaryHalf(net.minecraft.nbt.CompoundTag stateTag) {
        try {
            if (stateTag.m_128425_("Properties", 10)) {
                return "upper".equals(stateTag.m_128469_("Properties").m_128461_("half"));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
        }
        return false;
    }

    /** 是不是床方块（注册名以 {@code _bed} 结尾）。 */
    static boolean isBedState(net.minecraft.nbt.CompoundTag stateTag) {
        try {
            return stateTag.m_128461_("Name").endsWith("_bed");
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
            return false;
        }
    }

    /** 床的 part 属性（{@code head} / {@code foot}；读不到返回空串）。 */
    static String bedPart(net.minecraft.nbt.CompoundTag stateTag) {
        try {
            return stateTag.m_128469_("Properties").m_128461_("part");
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
            return "";
        }
    }

    /** 床的朝向（facing 属性字符串；读不到返回空串）。头/脚配对关系：
     *  {@code foot.relative(facing) == head}（原版 {@code getNeighbourDirection} 字节码实证）。 */
    static String bedFacing(net.minecraft.nbt.CompoundTag stateTag) {
        try {
            return stateTag.m_128469_("Properties").m_128461_("facing");
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
            return "";
        }
    }

    /** 计划里所有「床脚」（{@code part=foot}）的位置键——**原始坐标**（旋转前）。
     *  用来判定某个床头的配对半扇在不在计划里（旋转是等距变换，配对关系不变）。 */
    static java.util.Set<Long> bedFootKeys(net.minecraft.nbt.ListTag blocks,
                                           java.util.List<net.minecraft.nbt.CompoundTag> palette) {
        java.util.Set<Long> out = new HashSet<>();
        try {
            for (int i = 0; i < blocks.size(); i++) {
                net.minecraft.nbt.CompoundTag cell = blocks.m_128728_(i);
                int si = cell.m_128451_("state");
                if (si < 0 || si >= palette.size()) {
                    continue;
                }
                net.minecraft.nbt.CompoundTag st = palette.get(si);
                if (!isBedState(st) || !"foot".equals(bedPart(st))) {
                    continue;
                }
                net.minecraft.nbt.ListTag pos = cell.m_128437_("pos", 3);
                out.add(key3(pos.m_128763_(0), pos.m_128763_(1), pos.m_128763_(2)));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
        }
        return out;
    }

    /**
     * 这一格床是不是「多余的半扇」——配对的另一半也在计划里，只该保留一格。
     *
     * <p>规则：**留 foot**（与玩家摆放同序——先落脚、{@code setPlacedBy} 补头），
     * {@code head} 只有在"配对 foot 不在计划里"时才保留。放置侧会为留下的那一格
     * 补全配对半扇（{@code ensureBedHalf}），所以一件床物品仍然只占一格计划。
     */
    static boolean isRedundantBedHalf(net.minecraft.nbt.CompoundTag stateTag, int x, int y, int z,
                                      java.util.Set<Long> footKeys) {
        try {
            if (!isBedState(stateTag) || !"head".equals(bedPart(stateTag))) {
                return false; // foot 一律保留
            }
            net.minecraft.core.Direction f = BlueprintLegacyIds.dirByName(bedFacing(stateTag));
            if (f == null) {
                return false; // 朝向读不到 → 保守保留（放置侧补全自会兜底）
            }
            // head 的配对 foot 在 facing 的反方向
            net.minecraft.core.BlockPos paired =
                    new net.minecraft.core.BlockPos(x, y, z).m_121945_(f.m_122424_());
            return footKeys.contains(key3(paired.m_123341_(), paired.m_123342_(), paired.m_123343_()));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("BlueprintStructureCodec", ignored);
            return false;
        }
    }

    public static net.minecraft.nbt.CompoundTag fromLitematic(net.minecraft.nbt.CompoundTag root) {
        net.minecraft.nbt.CompoundTag regions = root.m_128469_("Regions");
        if (regions.m_128456_()) {            throw new IllegalArgumentException("litematic has no regions");
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        net.minecraft.nbt.ListTag entities = new net.minecraft.nbt.ListTag();
        java.util.List<net.minecraft.nbt.CompoundTag> regionTags = new ArrayList<>();
        for (String key : regions.m_128431_()) {
            net.minecraft.nbt.CompoundTag region = regions.m_128469_(key);
            regionTags.add(region);
            int[] min = litematicRegionMin(region);
            int[] abs = litematicRegionAbsSize(region);
            minX = Math.min(minX, min[0]);
            minY = Math.min(minY, min[1]);
            minZ = Math.min(minZ, min[2]);
            maxX = Math.max(maxX, min[0] + abs[0] - 1);
            maxY = Math.max(maxY, min[1] + abs[1] - 1);
            maxZ = Math.max(maxZ, min[2] + abs[2] - 1);
        }
        net.minecraft.nbt.ListTag palette = new net.minecraft.nbt.ListTag();
        net.minecraft.nbt.ListTag blocks = new net.minecraft.nbt.ListTag();
        for (net.minecraft.nbt.CompoundTag region : regionTags) {
            int paletteBase = palette.size();
            net.minecraft.nbt.ListTag regionPalette = region.m_128437_("BlockStatePalette", 10);
            boolean[] isAir = new boolean[regionPalette.size()];
            for (int i = 0; i < regionPalette.size(); i++) {
                net.minecraft.nbt.CompoundTag entry = regionPalette.m_128728_(i);
                isAir[i] = entry.m_128461_("Name").endsWith("air");
                palette.add(entry.m_6426_());
            }
            int[] min = litematicRegionMin(region);
            int[] abs = litematicRegionAbsSize(region);
            long[] packed = region.m_128467_("BlockStates");
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, regionPalette.size() - 1)));
            java.util.Map<Long, net.minecraft.nbt.CompoundTag> regionData = new HashMap<>();
            for (net.minecraft.nbt.Tag t : region.m_128437_("TileEntities", 10)) {
                net.minecraft.nbt.CompoundTag be = ((net.minecraft.nbt.CompoundTag) t).m_6426_();
                long key = key3(be.m_128451_("x"), be.m_128451_("y"), be.m_128451_("z"));
                be.m_128473_("x");
                be.m_128473_("y");
                be.m_128473_("z");
                regionData.put(key, be);
            }
            long volume = (long) abs[0] * abs[1] * abs[2];
            if (volume > com.maidsmart.config.MaidSmartConfig.BUILD_STRUCTURE_MAX_VOLUME.get()) {
                throw new IllegalArgumentException("litematic region too large: " + abs[0] + "x" + abs[1] + "x" + abs[2]);
            }
            for (long i = 0L; i < volume; i++) {
                int idx = unpackPacked(packed, bits, i);
                if (idx >= regionPalette.size() || isAir[idx]) {
                    continue;
                }
                int x = (int) (i % abs[0]);
                int z = (int) (i / abs[0] % abs[2]);
                int y = (int) (i / ((long) abs[0] * abs[2]));
                blocks.add(litematicCell(min[0] + x - minX, min[1] + y - minY, min[2] + z - minZ,
                        paletteBase + idx, regionData.get(key3(x, y, z))));
            }
        }
        return assembleStructure(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1, palette, blocks, entities);
    }

    private static int[] litematicRegionMin(net.minecraft.nbt.CompoundTag region) {
        net.minecraft.nbt.CompoundTag pos = region.m_128469_("Position");
        net.minecraft.nbt.CompoundTag size = region.m_128469_("Size");
        return new int[]{pos.m_128451_("x") + Math.min(0, size.m_128451_("x") + 1),
                pos.m_128451_("y") + Math.min(0, size.m_128451_("y") + 1),
                pos.m_128451_("z") + Math.min(0, size.m_128451_("z") + 1)};
    }

    private static int[] litematicRegionAbsSize(net.minecraft.nbt.CompoundTag region) {
        net.minecraft.nbt.CompoundTag size = region.m_128469_("Size");
        return new int[]{Math.abs(size.m_128451_("x")), Math.abs(size.m_128451_("y")), Math.abs(size.m_128451_("z"))};
    }

    private static int unpackPacked(long[] longs, int bits, long index) {
        long mask = (1L << bits) - 1L;
        long startOffset = index * bits;
        int startArr = (int) (startOffset >> 6);
        int endArr = (int) ((startOffset + bits - 1) >> 6);
        int startBit = (int) (startOffset & 0x3FL);
        if (startArr >= longs.length) {
            return 0;
        }
        if (startArr == endArr) {
            return (int) (longs[startArr] >>> startBit & mask);
        }
        int endOffset = 64 - startBit;
        long high = endArr < longs.length ? longs[endArr] : 0L;
        return (int) ((longs[startArr] >>> startBit | high << endOffset) & mask);
    }

    static net.minecraft.nbt.CompoundTag fromSchem(net.minecraft.nbt.CompoundTag root) {
        if (root.m_128425_("Schematic", 10)) {
            root = root.m_128469_("Schematic");
        }
        net.minecraft.nbt.CompoundTag blocksHolder = root.m_128425_("Blocks", 10) ? root.m_128469_("Blocks") : root;
        int width = root.m_128448_("Width") & 0xFFFF;
        int height = root.m_128448_("Height") & 0xFFFF;
        int length = root.m_128448_("Length") & 0xFFFF;
        if (width == 0 || height == 0 || length == 0) {
            throw new IllegalArgumentException("schem has zero dimension");
        }
        if ((long) width * height * length > com.maidsmart.config.MaidSmartConfig.BUILD_STRUCTURE_MAX_VOLUME.get()) {
            throw new IllegalArgumentException("schem too large: " + width + "x" + height + "x" + length);
        }
        java.util.Map<Long, net.minecraft.nbt.CompoundTag> beData = new HashMap<>();
        net.minecraft.nbt.ListTag beList = blocksHolder.m_128425_("BlockEntities", 9)
                ? blocksHolder.m_128437_("BlockEntities", 10) : root.m_128437_("BlockEntities", 10);
        for (net.minecraft.nbt.Tag t : beList) {
            net.minecraft.nbt.CompoundTag be = (net.minecraft.nbt.CompoundTag) t;
            int[] at = be.m_128465_("Pos");
            if (at.length != 3) {
                continue;
            }
            net.minecraft.nbt.CompoundTag data = be.m_128425_("Data", 10) ? be.m_128469_("Data").m_6426_() : be.m_6426_();
            data.m_128473_("Pos");
            data.m_128473_("Id");
            if (be.m_128425_("Id", 8)) {
                data.m_128359_("id", be.m_128461_("Id"));
            }
            beData.put(key3(at[0], at[1], at[2]), data);
        }
        net.minecraft.nbt.ListTag entities = new net.minecraft.nbt.ListTag();
        net.minecraft.nbt.CompoundTag paletteMap = blocksHolder.m_128469_("Palette");
        int maxId = -1;
        for (String key : paletteMap.m_128431_()) {
            maxId = Math.max(maxId, paletteMap.m_128451_(key));
        }
        net.minecraft.nbt.CompoundTag[] byId = new net.minecraft.nbt.CompoundTag[maxId + 1];
        boolean[] isAir = new boolean[maxId + 1];
        for (String key : paletteMap.m_128431_()) {
            int id = paletteMap.m_128451_(key);
            byId[id] = BlueprintLegacyIds.parseStateString(key);
            isAir[id] = byId[id].m_128461_("Name").endsWith("air");
        }
        net.minecraft.nbt.ListTag palette = new net.minecraft.nbt.ListTag();
        int[] remap = new int[maxId + 1];
        for (int id = 0; id <= maxId; id++) {
            remap[id] = palette.size();
            if (byId[id] != null) {
                palette.add(byId[id]);
            }
        }
        byte[] data = blocksHolder.m_128425_("Data", 7) ? blocksHolder.m_128463_("Data") : blocksHolder.m_128463_("BlockData");
        net.minecraft.nbt.ListTag blocks = new net.minecraft.nbt.ListTag();
        int cursor = 0;
        long volume = (long) width * height * length;
        for (long i = 0L; i < volume && cursor < data.length; i++) {
            int id = 0;
            int shift = 0;
            while (true) {
                byte b = data[cursor++];
                id |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    break;
                }
                shift += 7;
            }
            if (id > maxId || byId[id] == null || isAir[id]) {
                continue;
            }
            int x = (int) (i % width);
            int z = (int) (i / width % length);
            int y = (int) (i / ((long) width * length));
            blocks.add(litematicCell(x, y, z, remap[id], beData.get(key3(x, y, z))));
        }
        return assembleStructure(width, height, length, palette, blocks, entities);
    }

    static net.minecraft.nbt.CompoundTag fromSchematic(net.minecraft.nbt.CompoundTag root) {
        int width = root.m_128448_("Width") & 0xFFFF;
        int height = root.m_128448_("Height") & 0xFFFF;
        int length = root.m_128448_("Length") & 0xFFFF;
        if (width == 0 || height == 0 || length == 0) {
            throw new IllegalArgumentException("schematic has zero dimension");
        }
        if ((long) width * height * length > com.maidsmart.config.MaidSmartConfig.BUILD_STRUCTURE_MAX_VOLUME.get()) {
            throw new IllegalArgumentException("schematic too large: " + width + "x" + height + "x" + length);
        }
        byte[] blocks = root.m_128463_("Blocks");
        byte[] data = root.m_128425_("Data", 7) ? root.m_128463_("Data") : new byte[0];
        // 【R1201】老 schematic（MCEdit）也有 TileEntities（箱子内容/告示牌）——旧版整表忽略，
        // 导入后容器一律是空的。按本地区块坐标取出来随 cell 带走。
        java.util.Map<Long, net.minecraft.nbt.CompoundTag> beData = new java.util.HashMap<>();
        for (net.minecraft.nbt.Tag t : root.m_128437_("TileEntities", 10)) {
            if (!(t instanceof net.minecraft.nbt.CompoundTag be)) {
                continue;
            }
            if (!be.m_128425_("x", 3) || !be.m_128425_("y", 3) || !be.m_128425_("z", 3)) {
                continue;
            }
            net.minecraft.nbt.CompoundTag copy = be.m_6426_();
            int bx = copy.m_128451_("x");
            int by = copy.m_128451_("y");
            int bz = copy.m_128451_("z");
            copy.m_128473_("x");
            copy.m_128473_("y");
            copy.m_128473_("z");
            copy.m_128473_("id");
            beData.put(key3(bx, by, bz), copy);
        }
        java.util.List<net.minecraft.nbt.CompoundTag> palette = new ArrayList<>();
        java.util.Map<String, Integer> palIdx = new HashMap<>();
        net.minecraft.nbt.ListTag cellList = new net.minecraft.nbt.ListTag();
        long volume = (long) width * height * length;
        for (long i = 0L; i < volume && i < blocks.length; i++) {
            int id = blocks[(int) i] & 0xFF;
            int dv = i < data.length ? (data[(int) i] & 0xFF) : 0;
            String name = BlueprintLegacyIds.mapSchematicBlock(id, dv);
            if (name == null) {
                continue; // 空气/液体/基岩/无物品等：跳过
            }
            Integer idx = palIdx.get(name + "|" + dv);
            if (idx == null) {
                net.minecraft.nbt.CompoundTag st = new net.minecraft.nbt.CompoundTag();
                st.m_128359_("Name", name);
                // 早期内部：旧版 data 值 → 1.13+ 方块状态（火把/按钮/拉杆朝向等）——
                // 旧版 mapSchematicBlock 丢弃 data → 全部默认朝上/朝北 → 悬空火把/拉杆
                BlueprintLegacyIds.applyLegacyData(id, dv, st);
                palette.add(st);
                idx = palette.size() - 1;
                palIdx.put(name + "|" + dv, idx);
            }
            int x = (int) (i % width);
            int z = (int) (i / width % length);
            int y = (int) (i / ((long) width * length));
            cellList.add(litematicCell(x, y, z, idx, beData.get(key3(x, y, z))));
        }
        net.minecraft.nbt.ListTag paletteList = new net.minecraft.nbt.ListTag();
        paletteList.addAll(palette);
        return assembleStructure(width, height, length, paletteList, cellList, new net.minecraft.nbt.ListTag());
    }

    private static long key3(int x, int y, int z) {
        return (long) (x & 0xFFFFF) << 42 | (long) (y & 0x1FFFFF) << 21 | (long) (z & 0x1FFFFF);
    }

    private static net.minecraft.nbt.CompoundTag litematicCell(int x, int y, int z, int stateIndex,
                                                               net.minecraft.nbt.CompoundTag data) {
        net.minecraft.nbt.CompoundTag cell = new net.minecraft.nbt.CompoundTag();
        net.minecraft.nbt.ListTag pos = new net.minecraft.nbt.ListTag();
        pos.add(net.minecraft.nbt.IntTag.m_128679_(x));
        pos.add(net.minecraft.nbt.IntTag.m_128679_(y));
        pos.add(net.minecraft.nbt.IntTag.m_128679_(z));
        cell.m_128365_("pos", pos);
        cell.m_128405_("state", stateIndex);
        if (data != null && !data.m_128456_()) {
            cell.m_128365_("nbt", data);
        }
        return cell;
    }

    private static net.minecraft.nbt.CompoundTag assembleStructure(int sx, int sy, int sz,
                                                                   net.minecraft.nbt.ListTag palette,
                                                                   net.minecraft.nbt.ListTag blocks,
                                                                   net.minecraft.nbt.ListTag entities) {
        net.minecraft.nbt.CompoundTag out = new net.minecraft.nbt.CompoundTag();
        net.minecraft.nbt.ListTag size = new net.minecraft.nbt.ListTag();
        size.add(net.minecraft.nbt.IntTag.m_128679_(sx));
        size.add(net.minecraft.nbt.IntTag.m_128679_(sy));
        size.add(net.minecraft.nbt.IntTag.m_128679_(sz));
        out.m_128365_("size", size);
        out.m_128365_("palette", palette);
        out.m_128365_("blocks", blocks);
        out.m_128365_("entities", entities);
        return out;
    }
}
