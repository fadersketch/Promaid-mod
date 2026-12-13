package com.maidsmart.angel;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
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

    public static AngelPresence load(CompoundTag tag) {
        AngelPresence data = new AngelPresence();
        ListTag list = tag.m_128437_(LIST, 10);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.m_128728_(i);
            if (!e.m_128403_(UUID_TAG)) {
                continue;
            }
            data.entries.put(e.m_128342_(UUID_TAG), new Entry(
                    e.m_128461_(DIM_TAG), e.m_128459_(X_TAG),
                    e.m_128459_(Y_TAG), e.m_128459_(Z_TAG)));
        }
        return data;
    }

    @Override
    public CompoundTag m_7176_(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Entry> e : this.entries.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.m_128362_(UUID_TAG, e.getKey());
            c.m_128359_(DIM_TAG, e.getValue().dim());
            c.m_128347_(X_TAG, e.getValue().x());
            c.m_128347_(Y_TAG, e.getValue().y());
            c.m_128347_(Z_TAG, e.getValue().z());
            list.add(c);
        }
        tag.m_128365_(LIST, list);
        return tag;
    }

    public static AngelPresence get(MinecraftServer server) {
        ServerLevel overworld = server == null ? null : server.m_129783_();
        if (overworld == null) {
            return new AngelPresence();
        }
        return overworld.m_8895_().m_164861_(
                AngelPresence::load, AngelPresence::new, NAME);
    }

    /** 天使进入世界/每 100 拍刷新一次位置。 */
    public static void track(ServerLevel level, EntityBulletAngel angel) {
        if (level == null || angel == null || level.f_46443_) {
            return;
        }
        try {
            AngelPresence data = get(level.m_7654_());
            data.entries.put(angel.m_20148_(), new Entry(
                    level.m_46472_().m_135782_().toString(),
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_()));
            data.m_77762_();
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
                data.m_77762_();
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
        String dim = altar.m_46472_().m_135782_().toString();
        ArrayList<UUID> stale = new ArrayList<>();
        boolean found = false;
        for (Map.Entry<UUID, Entry> e : new ArrayList<>(data.entries.entrySet())) {
            if (!dim.equals(e.getValue().dim())) {
                continue;
            }
            Entity entity = resolve(server, e.getKey(), e.getValue());
            if (entity instanceof EntityBulletAngel angel
                    && angel.m_6084_() && !angel.m_213877_() && angel.isAltarAnchored()) {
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
            data.m_77762_();
        }
        return found;
    }

    /** R1882：坛维度里是否还有登记（不解析、不清理）——读档装载窗口内用来判断"她可能只是还没进世界"。 */
    public static boolean hasAltarEntry(MinecraftServer server, ServerLevel altar) {
        if (server == null || altar == null) {
            return false;
        }
        AngelPresence data = get(server);
        String dim = altar.m_46472_().m_135782_().toString();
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
        String dim = altar.m_46472_().m_135782_().toString();
        ArrayList<UUID> stale = new ArrayList<>();
        for (Map.Entry<UUID, Entry> e : new ArrayList<>(data.entries.entrySet())) {
            if (!dim.equals(e.getValue().dim())) {
                continue;
            }
            Entity entity = resolve(server, e.getKey(), e.getValue());
            if (!(entity instanceof EntityBulletAngel angel)
                    || !angel.m_6084_() || angel.m_213877_() || !angel.isAltarAnchored()) {
                stale.add(e.getKey());
            }
        }
        if (!stale.isEmpty()) {
            for (UUID id : stale) {
                data.entries.remove(id);
            }
            data.m_77762_();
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
            if (entity instanceof EntityBulletAngel angel && !angel.m_213877_()) {
                angel.forceRemoveForRestore();
                removed++;
            }
        }
        data.entries.clear();
        data.m_77762_();
        return removed;
    }

    private static Entity resolve(MinecraftServer server, UUID uuid, Entry entry) {
        try {
            ResourceLocation id = ResourceLocation.m_135820_(entry.dim());
            if (id == null) {
                return null;
            }
            ServerLevel level = server.m_129880_(ResourceKey.m_135785_(Registries.f_256858_, id));
            if (level == null) {
                return null;
            }
            level.m_6325_((int) Math.floor(entry.x()) >> 4, (int) Math.floor(entry.z()) >> 4);
            return level.m_8791_(uuid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelPresence.resolve", ignored);
            return null;
        }
    }
}
