package com.maidsmart.angel;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * R1874：所有天使的轻量在场档案——进入世界时登记 UUID + 维度 + 坐标，离场时删除。
 *
 * <p>寻回档案 {@code promaid_angel_locator} 只记「档案主」一只，无法表达坛内重复；
 * 坛心又可能有没加载的区块，{@code getEntities} 扫不到。于是用这张表做两件事：
 * ① {@code ensureAltarAngel} 先在表里找坛天使，找到就加载她的区块，不再补生成；
 * ② {@code restore} 按表逐条加载区块并摘除，连未加载区块里的重复也清得掉。
 */
public final class AngelPresence extends SavedData {

    public static final String NAME = "promaid_angel_presence";
    private static final String LIST = "angels";
    private static final String UUID_TAG = "uuid";
    private static final String DIM_TAG = "dim";
    private static final String X_TAG = "x";
    private static final String Y_TAG = "y";
    private static final String Z_TAG = "z";

    public record Entry(String dim, double x, double y, double z) {
    }

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    public static AngelPresence load(CompoundTag tag, HolderLookup.Provider provider) {
        AngelPresence data = new AngelPresence();
        ListTag list = tag.getList(LIST, 10);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.getCompound(i);
            if (!e.hasUUID(UUID_TAG)) {
                continue;
            }
            data.entries.put(e.getUUID(UUID_TAG), new Entry(
                    e.getString(DIM_TAG), e.getDouble(X_TAG),
                    e.getDouble(Y_TAG), e.getDouble(Z_TAG)));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Entry> e : this.entries.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putUUID(UUID_TAG, e.getKey());
            c.putString(DIM_TAG, e.getValue().dim());
            c.putDouble(X_TAG, e.getValue().x());
            c.putDouble(Y_TAG, e.getValue().y());
            c.putDouble(Z_TAG, e.getValue().z());
            list.add(c);
        }
        tag.put(LIST, list);
        return tag;
    }

    public static AngelPresence get(MinecraftServer server) {
        ServerLevel overworld = server == null ? null : server.overworld();
        if (overworld == null) {
            return new AngelPresence();
        }
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(AngelPresence::new, AngelPresence::load, null), NAME);
    }

    /** 天使进入世界/每 100 拍刷新一次位置。 */
    public static void track(ServerLevel level, EntityBulletAngel angel) {
        if (level == null || angel == null || level.isClientSide()) {
            return;
        }
        try {
            AngelPresence data = get(level.getServer());
            data.entries.put(angel.getUUID(), new Entry(
                    level.dimension().location().toString(),
                    angel.getX(), angel.getY(), angel.getZ()));
            data.setDirty();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelPresence.track", ignored);
        }
    }

    public static void forget(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) {
            return;
        }
        try {
            AngelPresence data = get(server);
            if (data.entries.remove(uuid) != null) {
                data.setDirty();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelPresence.forget", ignored);
        }
    }

    /** 坛维度里是否已经有一只登记在案的天使（会同步加载她所在区块）。 */
    public static boolean hasAltarAngel(MinecraftServer server, ServerLevel altar) {
        if (server == null || altar == null) {
            return false;
        }
        AngelPresence data = get(server);
        String dim = altar.dimension().location().toString();
        ArrayList<UUID> stale = new ArrayList<>();
        boolean found = false;
        for (Map.Entry<UUID, Entry> e : new ArrayList<>(data.entries.entrySet())) {
            if (!dim.equals(e.getValue().dim())) {
                continue;
            }
            Entity entity = resolve(server, e.getKey(), e.getValue());
            if (entity instanceof EntityBulletAngel angel
                    && angel.isAlive() && !angel.isRemoved() && angel.isAltarAnchored()) {
                found = true;
                break;
            }
            // R1882：resolve 为空不等于她没了——区块这一拍刚拉起时，读档实体要下一拍才进世界。
            // 旧版在这里直接当失效删档，ensureAltarAngel 随后判定「没有她」补生成第二只。
            // 只有实体确实存在但已死/已移除/不再锚定坛时才算失效；空结果留给等待窗口处理。
            if (entity != null) {
                stale.add(e.getKey());
            }
        }
        if (!stale.isEmpty()) {
            for (UUID id : stale) {
                data.entries.remove(id);
            }
            data.setDirty();
        }
        return found;
    }

    /** R1882：坛维度里是否还有登记（不解析、不清理）——读档装载窗口内用来判断"她可能只是还没进世界"。 */
    public static boolean hasAltarEntry(MinecraftServer server, ServerLevel altar) {
        if (server == null || altar == null) {
            return false;
        }
        AngelPresence data = get(server);
        String dim = altar.dimension().location().toString();
        for (Entry entry : data.entries.values()) {
            if (dim.equals(entry.dim())) {
                return true;
            }
        }
        return false;
    }

    /** R1882：等待窗口结束后清掉坛维度里确实找不到实体的登记（空结果不再按失效提前删）。 */
    public static void pruneAltarEntries(MinecraftServer server, ServerLevel altar) {
        if (server == null || altar == null) {
            return;
        }
        AngelPresence data = get(server);
        String dim = altar.dimension().location().toString();
        ArrayList<UUID> stale = new ArrayList<>();
        for (Map.Entry<UUID, Entry> e : new ArrayList<>(data.entries.entrySet())) {
            if (!dim.equals(e.getValue().dim())) {
                continue;
            }
            Entity entity = resolve(server, e.getKey(), e.getValue());
            if (!(entity instanceof EntityBulletAngel angel)
                    || !angel.isAlive() || angel.isRemoved() || !angel.isAltarAnchored()) {
                stale.add(e.getKey());
            }
        }
        if (!stale.isEmpty()) {
            for (UUID id : stale) {
                data.entries.remove(id);
            }
            data.setDirty();
        }
    }

    /** 按档案逐条加载区块并强制摘除；返回清掉的实体数。 */
    public static int removeAll(MinecraftServer server) {
        if (server == null) {
            return 0;
        }
        AngelPresence data = get(server);
        int removed = 0;
        for (Map.Entry<UUID, Entry> e : new ArrayList<>(data.entries.entrySet())) {
            Entity entity = resolve(server, e.getKey(), e.getValue());
            if (entity instanceof EntityBulletAngel angel && !angel.isRemoved()) {
                angel.forceRemoveForRestore();
                removed++;
            }
        }
        data.entries.clear();
        data.setDirty();
        return removed;
    }

    private static Entity resolve(MinecraftServer server, UUID uuid, Entry entry) {
        try {
            ResourceLocation id = ResourceLocation.tryParse(entry.dim());
            if (id == null) {
                return null;
            }
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
            if (level == null) {
                return null;
            }
            level.getChunk((int) Math.floor(entry.x()) >> 4, (int) Math.floor(entry.z()) >> 4);
            return level.getEntity(uuid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelPresence.resolve", ignored);
            return null;
        }
    }
}
