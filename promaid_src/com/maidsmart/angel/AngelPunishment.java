package com.maidsmart.angel;

import com.maidsmart.mixin.PersistentEntitySectionManagerKnownUuidsAccessor;
import com.maidsmart.mixin.ServerLevelEntityManagerAccessor;
import com.maidsmart.mixin.ServerLevelEntityTickListAccessor;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R2089：天使反击的致死级处决阶梯（Forge 1.20.1 镜像）。
 *
 * <p>低层伤害由 {@code AngelSpellSchool.retaliateCodeAttack} 依次走完（原伤害源、
 * 自定义穿透法术、直接写血、深层强制写血）；本类接手后续的高端处决：
 * ① 把目标所有可见/隐藏血量存储（字段、同步项、持久 NBT、实体键映射）清零；
 * ② 补上死亡开关与直接 {@code die}/{@code kill}；
 * ③ 绕过被重写的 {@code remove}/{@code setRemoved}/{@code isRemoved}，直接写
 * 移除原因与层级回调，清理实体管理器/区块分区/实体 tick 列表/静态登记，
 * 再发客户端移除包，并在后续 2 分钟内持续复清，防止复活或重新入世。
 *
 * <p>所有机制均为通用反射/原版入口，不引用任何第三方模组类名或注册名。
 */
public final class AngelPunishment {

    private static final int MAX_ERASED = 16;
    private static final int ERASE_TTL_TICKS = 2400;
    private static final int MAX_ERASE_REPEATS = 64;
    private static final long LOG_INTERVAL_MS = 1000L;
    private static final int MAX_COLLECTION_SCAN = 4096;
    private static final long STATIC_PURGE_BUDGET_NS = 50_000_000L;

    private static final ErasedTarget[] ERASED = new ErasedTarget[MAX_ERASED];
    private static int erasedCount;
    private static long lastSummaryLogAt;

    private static final Map<Class<?>, List<Class<?>>> RELATED_CACHE = new ConcurrentHashMap<>();
    /** R2095：枪伤击破死亡守卫后复活的目标计数（窗口内二次复活才升级为完整处决）。 */
    private static final Map<UUID, GuardRevive> GUARD_REVIVES = new ConcurrentHashMap<>();
    private static final long GUARD_REVIVE_WINDOW_MS = 30_000L;

    private static final class GuardRevive {
        int count;
        long untilMs;
    }

    private static final String[] DEATH_FLAGS_ENABLE = {
            "setCanKill", "setCanDie", "setKillable", "setCanBeKilled",
            "setMortal", "setVulnerable", "setRemovable"
    };
    private static final String[] DEATH_FLAGS_DISABLE = {
            "setImmortal", "setInvincible", "setGodMode", "setDeathLocked"
    };

    private AngelPunishment() {
    }

    /**
     * R2095：枪伤把目标打到 0 并走原版 die 后，若目标因外部死亡守卫复活（仍存活且生命>0），
     * 首次按原设计放行；窗口期内再次守卫复活则升级为完整处决阶梯并阻止复活。纯通用判定。
     */
    public static boolean finishGuardedDeath(LivingEntity caster, LivingEntity target,
                                             DamageSource source, String why) {
        if (target == null || target instanceof Player || target instanceof EntityBulletAngel
                || EntityBulletAngel.isPlayerSide(target) || AngelHatmod.isSparedSource(target)) {
            return false;
        }
        UUID id = target.m_20148_();
        long now = System.currentTimeMillis();
        if (!GUARD_REVIVES.isEmpty()) {
            GUARD_REVIVES.entrySet().removeIf(entry -> entry.getValue().untilMs <= now);
            if (GUARD_REVIVES.size() >= 512 && !GUARD_REVIVES.containsKey(id)) {
                return false;
            }
        }
        GuardRevive revives = GUARD_REVIVES.computeIfAbsent(id, key -> new GuardRevive());
        if (now >= revives.untilMs) {
            revives.count = 0;
        }
        revives.count++;
        revives.untilMs = now + GUARD_REVIVE_WINDOW_MS;
        if (revives.count < 2) {
            PromaidLog.log("枪伤破防", "目标=" + safeName(target) + "#" + target.m_19879_()
                    + " 首次死亡守卫复活，窗口期内再次击破将强制收尾 原因="
                    + (why == null ? "-" : why));
            return false;
        }
        GUARD_REVIVES.remove(id, revives);
        execute(caster, target, source, why, 0.0F, new StringBuilder());
        return true;
    }

    /** 高阶段处决入口；低层伤害与 trace 由调用方先完成。 */
    public static void execute(LivingEntity caster, LivingEntity target, DamageSource source,
                               String why, float reflectAmount, StringBuilder trace) {
        if (target == null || !(target.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        if (target instanceof Player || target instanceof EntityBulletAngel
                || EntityBulletAngel.isPlayerSide(target) || AngelHatmod.isSparedSource(target)) {
            return;
        }
        DamageSource useSource = source != null ? source : target.m_269291_().m_269264_();
        String name = safeName(target);
        int id = target.m_19879_();

        // 高 1：所有血量存储清零（字段 / 同步血量项 / 持久 NBT / 实体键映射）。
        AngelForceHealth.purgeHealthStorage(target);
        zeroAbsorption(target);
        int evicted = evictStaticRegistries(target);
        logStage("深层清零", target, name, id, "hp=" + hpText(target));
        append(trace, "l5=" + hpText(target));

        // 高 2：直接 die（部分实体重写 hurt/remove，但 die 仍是正常死亡入口）。
        boolean dieCalled = false;
        if (!isRemoved(target) && alive(target)) {
            try {
                target.m_6667_(useSource);
                dieCalled = true;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.die", t);
            }
        }
        logStage("die", target, name, id, "called=" + dieCalled + " " + stateText(server, target));
        append(trace, "l6=" + stateShort(server, target));

        // 高 3：kill（原版 Entity.kill 路径，覆盖只拦 hurt 不拦 kill 的目标）。
        boolean killCalled = false;
        if (!isRemoved(target)) {
            try {
                target.m_6074_();
                killCalled = true;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.kill", t);
            }
        }
        logStage("kill", target, name, id, "called=" + killCalled + " " + stateText(server, target));
        append(trace, "l7=" + stateShort(server, target));

        // 高 4：破防式硬处决——死亡开关、再次清血、普通移除、直写移除字段与回调。
        int switches = unlockDeathSwitches(target);
        int flags = setDeathLikeFlags(target);
        AngelForceHealth.purgeHealthStorage(target);
        zeroAbsorption(target);
        int normalRemove = 0;
        try {
            target.m_142687_(Entity.RemovalReason.KILLED);
            normalRemove++;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.removeKilled", t);
        }
        try {
            target.m_146870_();
            normalRemove++;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.discard", t);
        }
        int forced = forceRemovalFields(target, Entity.RemovalReason.KILLED);
        int purged = purgeFromLevel(server, target);
        evicted += evictStaticRegistries(target);
        sendRemovePacket(server, target);
        boolean gone = isGone(server, target);
        if (!gone) {
            // 第二次用 DISCARDED 再清一遍，覆盖只放行特定 RemovalReason 的移除实现。
            forced += forceRemovalFields(target, Entity.RemovalReason.DISCARDED);
            purged += purgeFromLevel(server, target);
            evicted += evictStaticRegistries(target);
            sendRemovePacket(server, target);
            gone = isGone(server, target);
        }
        rememberErased(server, target);
        logStage("强删", target, name, id,
                "switches=" + switches + " flags=" + flags + " normal=" + normalRemove
                        + " forced=" + forced + " purged=" + purged + " evicted=" + evicted
                        + " gone=" + gone + " " + stateText(server, target));
        append(trace, "l8=" + stateShort(server, target) + (gone ? "/gone" : "/present"));

        long now = System.currentTimeMillis();
        if (now - lastSummaryLogAt >= LOG_INTERVAL_MS) {
            lastSummaryLogAt = now;
            PromaidLog.log("天使处决", "完成 目标=" + name + "#" + id
                    + " 原因=" + (why == null ? "外部代码改写" : why)
                    + " 反射=" + String.format(java.util.Locale.ROOT, "%.2f", reflectAmount)
                    + " 层=" + trace);
        }
    }

    /** 每拍复清：目标在 2 分钟内被复活/重新登记时继续强删，最多 64 次。 */
    public static void onLevelTick(ServerLevel server) {
        if (server == null || erasedCount <= 0) {
            return;
        }
        long gameTime = server.m_46467_();
        ResourceKey<Level> dim = server.m_46472_();
        synchronized (ERASED) {
            for (int i = 0; i < MAX_ERASED; i++) {
                ErasedTarget entry = ERASED[i];
                if (entry == null) {
                    continue;
                }
                if (gameTime >= entry.expireAt || entry.repeats >= MAX_ERASE_REPEATS) {
                    ERASED[i] = null;
                    erasedCount = Math.max(0, erasedCount - 1);
                    continue;
                }
                if (!dim.equals(entry.dimension)) {
                    continue;
                }
                Entity found = server.m_8791_(entry.uuid);
                if (!(found instanceof LivingEntity living) || !isValidEraseTarget(living)) {
                    continue;
                }
                entry.repeats++;
                entry.expireAt = gameTime + ERASE_TTL_TICKS;
                forceRemovalFields(living, Entity.RemovalReason.KILLED);
                purgeFromLevel(server, living);
                evictStaticRegistries(living);
                sendRemovePacket(server, living);
                if (entry.repeats == 1 || entry.repeats % 20 == 0) {
                    PromaidLog.log("天使处决", "复清 目标=" + entry.name + "#" + entry.entityId
                            + " 第=" + entry.repeats + " 拍=" + gameTime
                            + " gone=" + isGone(server, living));
                }
            }
        }
    }

    public static void clearErased() {
        synchronized (ERASED) {
            for (int i = 0; i < MAX_ERASED; i++) {
                ERASED[i] = null;
            }
            erasedCount = 0;
        }
        GUARD_REVIVES.clear();
    }

    private static void rememberErased(ServerLevel server, LivingEntity target) {
        long expire = server.m_46467_() + ERASE_TTL_TICKS;
        ResourceKey<Level> dim = server.m_46472_();
        UUID uuid = target.m_20148_();
        synchronized (ERASED) {
            for (int i = 0; i < MAX_ERASED; i++) {
                ErasedTarget entry = ERASED[i];
                if (entry != null && uuid.equals(entry.uuid)) {
                    entry.expireAt = expire;
                    return;
                }
            }
            int slot = -1;
            long oldest = Long.MAX_VALUE;
            for (int i = 0; i < MAX_ERASED; i++) {
                if (ERASED[i] == null) {
                    slot = i;
                    break;
                }
                if (ERASED[i].expireAt < oldest) {
                    oldest = ERASED[i].expireAt;
                    slot = i;
                }
            }
            if (slot < 0) {
                slot = 0;
            }
            if (ERASED[slot] == null) {
                erasedCount++;
            }
            ERASED[slot] = new ErasedTarget(uuid, dim, expire, target.m_19879_(), safeName(target));
        }
    }

    private static boolean isValidEraseTarget(LivingEntity living) {
        return living instanceof Entity
                && !(living instanceof Player)
                && !(living instanceof EntityBulletAngel)
                && !EntityBulletAngel.isPlayerSide(living)
                && !AngelHatmod.isSparedSource(living)
                && !isRemoved(living);
    }

    private static void zeroAbsorption(LivingEntity target) {
        try {
            if (target.m_6103_() != 0.0F) {
                target.m_7911_(0.0F);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.absorption", t);
        }
    }

    private static boolean isRemoved(LivingEntity target) {
        try {
            return target.m_213877_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.isRemoved", t);
            return false;
        }
    }

    private static boolean isGone(ServerLevel server, LivingEntity target) {
        if (target == null) {
            return true;
        }
        try {
            if (isRemoved(target)) {
                return true;
            }
            Entity found = server.m_6815_(target.m_19879_());
            return found != target;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.isGone", t);
            return false;
        }
    }

    private static int unlockDeathSwitches(LivingEntity target) {
        int count = 0;
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() != 1 || method.getParameterTypes()[0] != boolean.class) {
                    continue;
                }
                String name = method.getName();
                Boolean desired = null;
                for (String candidate : DEATH_FLAGS_ENABLE) {
                    if (candidate.equals(name)) {
                        desired = Boolean.TRUE;
                        break;
                    }
                }
                if (desired == null) {
                    for (String candidate : DEATH_FLAGS_DISABLE) {
                        if (candidate.equals(name)) {
                            desired = Boolean.FALSE;
                            break;
                        }
                    }
                }
                if (desired == null) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    method.invoke(target, desired);
                    count++;
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.deathSwitch", t);
                }
            }
        }
        return count;
    }

    private static int setDeathLikeFlags(LivingEntity target) {
        int count = 0;
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != boolean.class) {
                    continue;
                }
                String name = field.getName().toLowerCase(java.util.Locale.ROOT);
                if (!name.equals("dead") && !name.equals("isdead") && !name.equals("dying")
                        && !name.equals("killed") && !name.equals("isdying")) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    field.setBoolean(target, true);
                    count++;
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.deathFlag", t);
                }
            }
        }
        return count;
    }

    /** 直接写 removalReason 与 EntityInLevelCallback，绕过被目标重写的公开移除方法。 */
    private static int forceRemovalFields(LivingEntity target, Entity.RemovalReason reason) {
        int acted = 0;
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    if (field.getType() == Entity.RemovalReason.class) {
                        field.setAccessible(true);
                        field.set(target, reason);
                        acted++;
                    } else if (field.getType() == EntityInLevelCallback.class) {
                        field.setAccessible(true);
                        Object raw = field.get(target);
                        if (raw instanceof EntityInLevelCallback callback) {
                            try {
                                callback.m_142472_(reason);
                                acted++;
                            } catch (Throwable t) {
                                com.maidsmart.diag.Diag.swallow("AngelPunishment.callbackRemove", t);
                            }
                        }
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.removalField", t);
                }
            }
        }
        return acted;
    }

    private static int purgeFromLevel(ServerLevel server, LivingEntity target) {
        int removed = 0;
        try {
            ServerLevelEntityManagerAccessor access =
                    (ServerLevelEntityManagerAccessor) (Object) server;
            PersistentEntitySectionManager<Entity> manager = access.promaid$getEntityManager();
            if (manager != null) {
                removed += purgeManagerPart(manager, target, 0);
                try {
                    Set<UUID> known = ((PersistentEntitySectionManagerKnownUuidsAccessor)
                            (Object) manager).promaid$getKnownUuids();
                    if (known != null && known.remove(target.m_20148_())) {
                        removed++;
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.knownUuids", t);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.entityManager", t);
        }
        try {
            EntityTickList tickList = ((ServerLevelEntityTickListAccessor) (Object) server)
                    .promaid$getEntityTickList();
            if (tickList != null && tickList.m_156914_(target)) {
                tickList.m_156912_(target);
                removed++;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.tickList", t);
        }
        return removed;
    }

    private static int purgeManagerPart(Object owner, LivingEntity target, int depth) {
        if (owner == null || depth > 5) {
            return 0;
        }
        int removed = 0;
        for (Class<?> type = owner.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value == null) {
                        continue;
                    }
                    if (value instanceof Map<?, ?> map) {
                        removed += purgeMapTargets(map, target);
                        for (Object child : new ArrayList<>(map.values())) {
                            if (child != null && isManagerPart(child)) {
                                removed += purgeManagerPart(child, target, depth + 1);
                            }
                        }
                    } else if (value instanceof Collection<?> collection) {
                        removed += purgeCollectionTargets(collection, target);
                    } else if (isClassInstanceMultiMap(value)) {
                        if (removeFromMultiMap(value, target)) {
                            removed++;
                        }
                    } else if (isManagerPart(value)) {
                        removed += purgeManagerPart(value, target, depth + 1);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.managerField", t);
                }
            }
        }
        return removed;
    }

    private static boolean isManagerPart(Object value) {
        String name = value.getClass().getName();
        return name.startsWith("net.minecraft.world.level.entity.")
                || name.contains("ClassInstanceMultiMap");
    }

    private static boolean isClassInstanceMultiMap(Object value) {
        return value.getClass().getName().contains("ClassInstanceMultiMap");
    }

    private static boolean removeFromMultiMap(Object multiMap, LivingEntity target) {
        for (Method method : multiMap.getClass().getMethods()) {
            if (!method.getName().equals("remove") || method.getParameterCount() != 1
                    || method.getParameterTypes()[0] != Object.class) {
                continue;
            }
            try {
                Object result = method.invoke(multiMap, target);
                return Boolean.TRUE.equals(result);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.multiMapRemove", t);
            }
        }
        return false;
    }

    private static int purgeMapTargets(Map<?, ?> map, LivingEntity target) {
        if (map == null || map.isEmpty()) {
            return 0;
        }
        int removed = mapSize(map) > MAX_COLLECTION_SCAN ? purgeMapDirectKeys(map, target) : 0;
        int scanned = 0;
        try {
            Iterator<?> iterator = map.entrySet().iterator();
            while (iterator.hasNext() && scanned < MAX_COLLECTION_SCAN) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) iterator.next();
                scanned++;
                Object key = entry.getKey();
                Object value = entry.getValue();
                boolean direct = matchesMapKey(key, target) || matchesEntityObject(value, target);
                boolean holder = !direct && referencesTarget(value, target);
                if (!direct && !holder) {
                    continue;
                }
                if (value instanceof Number) {
                    Object zero = zeroOf(value.getClass());
                    try {
                        ((Map.Entry) entry).setValue(zero);
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow("AngelPunishment.mapSetValue", t);
                    }
                    if (entry.getValue() instanceof Number num && Math.abs(num.doubleValue()) <= 0.0001D) {
                        removed++;
                        continue;
                    }
                }
                int sizeBefore = mapSize(map);
                try {
                    iterator.remove();
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.mapIteratorRemove", t);
                }
                if (mapSize(map) < sizeBefore) {
                    removed++;
                    if (holder) {
                        onHolderRemoved(value, target);
                    }
                    continue;
                }
                try {
                    map.remove(key);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.mapRemove", t);
                }
                if (mapSize(map) < sizeBefore) {
                    removed++;
                    if (holder) {
                        onHolderRemoved(value, target);
                    }
                } else {
                    // 受保护/只读 Map 静默忽略 remove；停止本次扫描，避免重复命中同一项。
                    break;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.mapPurge", t);
        }
        return removed;
    }

    /** 先按目标自身/id/UUID/字符串键做 O(1) 查找，避免大 Map 因逐项扫描上限而漏掉目标。 */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int purgeMapDirectKeys(Map<?, ?> map, LivingEntity target) {
        int removed = 0;
        for (Object key : targetLookupKeys(target)) {
            try {
                if (!map.containsKey(key)) {
                    continue;
                }
                Object old = map.get(key);
                if (old instanceof Number) {
                    Object zero = zeroOf(old.getClass());
                    try {
                        ((Map) map).put(key, zero);
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow("AngelPunishment.mapDirectPut", t);
                    }
                    Object now = map.get(key);
                    if (now instanceof Number num && Math.abs(num.doubleValue()) <= 0.0001D) {
                        removed++;
                        continue;
                    }
                }
                map.remove(key);
                if (!map.containsKey(key)) {
                    removed++;
                    if (!(old instanceof Entity) && referencesTarget(old, target)) {
                        onHolderRemoved(old, target);
                    }
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.mapDirectKey", t);
            }
        }
        return removed;
    }

    private static Object[] targetLookupKeys(LivingEntity target) {
        try {
            int id = target.m_19879_();
            UUID uuid = target.m_20148_();
            if (uuid != null) {
                return new Object[]{target, Integer.valueOf(id), uuid,
                        String.valueOf(uuid), String.valueOf(id)};
            }
            return new Object[]{target, Integer.valueOf(id), String.valueOf(id)};
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.targetKeys", t);
            return new Object[]{target};
        }
    }

    private static int mapSize(Map<?, ?> map) {
        try {
            return map.size();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.mapSize", t);
            return -1;
        }
    }

    private static int purgeCollectionTargets(Collection<?> collection, LivingEntity target) {
        if (collection == null || collection.isEmpty()) {
            return 0;
        }
        int removed = 0;
        int size = collectionSize(collection);
        if (size >= 0 && size <= MAX_COLLECTION_SCAN) {
            // 优先用 retainAll 原地压缩：ArrayList.batchRemove 不经过被重写的 remove(int)，
            // 因此门控 ArrayList 也能安全移除目标且不会在迭代器 remove 上空转。
            removed += purgeCollectionByRetain(collection, target, size);
        }
        if (collection.isEmpty()) {
            return removed;
        }
        if (collection instanceof List<?> list && collection instanceof java.util.RandomAccess) {
            removed += purgeListByIndex(list, target);
        } else {
            removed += purgeCollectionByIterator(collection, target);
        }
        return removed;
    }

    private static int purgeCollectionByRetain(Collection<?> collection, LivingEntity target, int sizeBefore) {
        try {
            List<Object> keep = new ArrayList<>(Math.min(sizeBefore, MAX_COLLECTION_SCAN));
            List<Object> removedHolders = new ArrayList<>();
            int matched = 0;
            for (Object element : collection) {
                boolean direct = matchesEntityObject(element, target) || matchesMapKey(element, target);
                boolean holder = !direct && referencesTarget(element, target);
                if (direct || holder) {
                    matched++;
                    if (holder) {
                        removedHolders.add(element);
                    }
                } else {
                    keep.add(element);
                }
            }
            if (matched == 0) {
                return 0;
            }
            collection.retainAll(keep);
            int sizeAfter = collectionSize(collection);
            if (sizeAfter >= 0 && sizeAfter < sizeBefore) {
                for (Object holder : removedHolders) {
                    onHolderRemoved(holder, target);
                }
                return Math.min(matched, sizeBefore - sizeAfter);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.collectionRetain", t);
        }
        return 0;
    }

    private static int purgeListByIndex(List<?> list, LivingEntity target) {
        int removed = 0;
        int blocked = 0;
        int index = 0;
        int scanned = 0;
        while (index < list.size() && index < MAX_COLLECTION_SCAN
                && scanned < MAX_COLLECTION_SCAN) {
            Object element;
            try {
                element = list.get(index);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.listGet", t);
                break;
            }
            scanned++;
            boolean direct = matchesEntityObject(element, target) || matchesMapKey(element, target);
            boolean holder = !direct && referencesTarget(element, target);
            if (!direct && !holder) {
                index++;
                continue;
            }
            int sizeBefore = collectionSize(list);
            if (sizeBefore < 0) {
                break;
            }
            try {
                list.remove(index);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelPunishment.listRemove", t);
            }
            int sizeAfter = collectionSize(list);
            if (sizeAfter >= 0 && sizeAfter < sizeBefore) {
                removed++;
                if (holder) {
                    onHolderRemoved(element, target);
                }
                if (sizeAfter == 0) {
                    break;
                }
                // 保持同一 index：后面的元素已前移一位。
            } else {
                // remove(index) 是静默空操作（受保护/只读 List）：无条件前进，绝不在同一槽位空转。
                blocked++;
                index++;
                if (blocked >= 8) {
                    break;
                }
            }
        }
        if (blocked > 0) {
            logPurgeBlocked("列表", collectionClass(list), scanned, blocked);
        }
        return removed;
    }

    private static int purgeCollectionByIterator(Collection<?> collection, LivingEntity target) {
        int removed = 0;
        int scanned = 0;
        try {
            Iterator<?> iterator = collection.iterator();
            while (iterator.hasNext() && scanned < MAX_COLLECTION_SCAN) {
                Object element = iterator.next();
                scanned++;
                boolean direct = matchesEntityObject(element, target) || matchesMapKey(element, target);
                boolean holder = !direct && referencesTarget(element, target);
                if (!direct && !holder) {
                    continue;
                }
                int sizeBefore = collectionSize(collection);
                if (sizeBefore < 0) {
                    break;
                }
                try {
                    iterator.remove();
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.collectionRemove", t);
                }
                int sizeAfter = collectionSize(collection);
                if (sizeAfter >= 0 && sizeAfter < sizeBefore) {
                    removed++;
                    if (holder) {
                        onHolderRemoved(element, target);
                    }
                } else {
                    // iterator.remove 未生效：立即停止该集合，防止自定义迭代器把游标退回同一项。
                    logPurgeBlocked("集合", collectionClass(collection), scanned, 1);
                    break;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.collectionPurge", t);
        }
        return removed;
    }

    private static int collectionSize(Collection<?> collection) {
        try {
            return collection.size();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.collectionSize", t);
            return -1;
        }
    }

    private static String collectionClass(Collection<?> collection) {
        try {
            return collection.getClass().getName();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.collectionClass", t);
            return "?";
        }
    }

    private static void logPurgeBlocked(String kind, String type, int scanned, int blocked) {
        try {
            PromaidLog.log("天使处决", "静态清理 " + kind + "未能移除 类型=" + type
                    + " 已扫=" + scanned + " 忽略=" + blocked);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.purgeLog", t);
        }
    }

    private static void logPurgeNote(String note) {
        try {
            PromaidLog.log("天使处决", "静态清理 " + note);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.purgeNote", t);
        }
    }

    private static boolean matchesMapKey(Object key, LivingEntity target) {
        if (key == null) {
            return false;
        }
        if (key == target) {
            return true;
        }
        try {
            if (key instanceof Entity entity) {
                return entity == target
                        || entity.m_19879_() == target.m_19879_()
                        || (entity.m_20148_() != null && entity.m_20148_().equals(target.m_20148_()));
            }
            if (key instanceof UUID uuid) {
                return uuid.equals(target.m_20148_());
            }
            if (key instanceof Integer || key instanceof Short || key instanceof Byte) {
                return ((Number) key).intValue() == target.m_19879_();
            }
            if (key instanceof String text) {
                return text.equals(String.valueOf(target.m_20148_()))
                        || text.equals(String.valueOf(target.m_19879_()));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.matchKey", t);
        }
        return false;
    }

    private static boolean matchesEntityObject(Object candidate, LivingEntity target) {
        if (candidate == null) {
            return false;
        }
        if (candidate == target) {
            return true;
        }
        if (!(candidate instanceof Entity entity)) {
            return false;
        }
        try {
            return entity == target
                    || entity.m_19879_() == target.m_19879_()
                    || (entity.m_20148_() != null && entity.m_20148_().equals(target.m_20148_()));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.matchEntity", t);
            return false;
        }
    }

    /**
     * R2108：识别“直接或浅层持有目标实体引用的自定义宿主对象”。某些外模把真正 Boss 状态
     * 放在独立非实体对象里，实体表里的只是代理；只清代理会留下宿主继续驱动强制移除/伤害。
     * 仅扫描目标类引用到的自定义类，不匹配任何第三方类名或包名。
     */
    private static boolean referencesTarget(Object candidate, LivingEntity target) {
        if (candidate == null || target == null) {
            return false;
        }
        if (matchesEntityObject(candidate, target) || matchesMapKey(candidate, target)) {
            return true;
        }
        if (candidate instanceof Entity || candidate instanceof Map || candidate instanceof Collection
                || !isCustomClass(candidate.getClass())) {
            return false;
        }
        Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        return referencesTarget(candidate, target, 0, seen);
    }

    private static boolean referencesTarget(Object candidate, LivingEntity target, int depth,
                                            Set<Object> seen) {
        if (candidate == null || depth > 2) {
            return false;
        }
        if (matchesEntityObject(candidate, target) || matchesMapKey(candidate, target)) {
            return true;
        }
        if (candidate instanceof Entity) {
            return false;
        }
        Class<?> type = candidate.getClass();
        if (!isCustomClass(type) || !seen.add(candidate)) {
            return false;
        }
        int scanned = 0;
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            if (!isCustomClass(current) && current != type) {
                break;
            }
            for (Field field : current.getDeclaredFields()) {
                if (scanned++ >= 64) {
                    return false;
                }
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()
                        || field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(candidate);
                    if (value == null) {
                        continue;
                    }
                    if (value == target || matchesEntityObject(value, target)
                            || matchesMapKey(value, target)) {
                        return true;
                    }
                    if (isCustomClass(value.getClass())
                            && referencesTarget(value, target, depth + 1, seen)) {
                        return true;
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.relatedHolder", t);
                }
            }
        }
        return false;
    }

    private static void onHolderRemoved(Object holder, LivingEntity target) {
        if (holder == null || target == null
                || matchesEntityObject(holder, target) || matchesMapKey(holder, target)) {
            return;
        }
        hideBossBars(holder);
        try {
            PromaidLog.log("天使处决", "静态清理 移出关联宿主 类型="
                    + holder.getClass().getSimpleName() + " 目标=" + safeName(target)
                    + "#" + target.m_19879_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.removedHolderLog", t);
        }
    }

    /** 宿主对象若持有服务端 Boss 血条，一并隐藏，避免本体已移出列表后血条仍挂在客户端。 */
    private static void hideBossBars(Object holder) {
        for (Class<?> current = holder.getClass(); current != null && current != Object.class;
             current = current.getSuperclass()) {
            if (!isCustomClass(current) && current != holder.getClass()) {
                break;
            }
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(holder);
                    if (value instanceof net.minecraft.server.level.ServerBossEvent event) {
                        event.m_8321_(false);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.hideBossBar", t);
                }
            }
        }
    }

    private static Object zeroOf(Class<?> type) {
        if (type == Double.class || type == double.class) {
            return Double.valueOf(0.0D);
        }
        if (type == Integer.class || type == int.class) {
            return Integer.valueOf(0);
        }
        if (type == Long.class || type == long.class) {
            return Long.valueOf(0L);
        }
        if (type == Short.class || type == short.class) {
            return Short.valueOf((short) 0);
        }
        if (type == Byte.class || type == byte.class) {
            return Byte.valueOf((byte) 0);
        }
        return Float.valueOf(0.0F);
    }

    /** 清掉目标类引用到的自定义模组类静态 Map/Collection 中的目标键或目标引用（防复活/登记残留）。 */
    private static int evictStaticRegistries(LivingEntity target) {
        int removed = 0;
        Set<Class<?>> seen = new LinkedHashSet<>();
        List<Class<?>> candidates = new ArrayList<>();
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            addClassTree(type, candidates, seen);
        }
        candidates.addAll(relatedClasses(target.getClass()));
        long deadline = System.nanoTime() + STATIC_PURGE_BUDGET_NS;
        for (Class<?> type : candidates) {
            if (!isCustomClass(type)) {
                continue;
            }
            if (System.nanoTime() > deadline) {
                logPurgeNote("预算到 已清理=" + removed);
                break;
            }
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> ft = field.getType();
                if (!Map.class.isAssignableFrom(ft) && !Collection.class.isAssignableFrom(ft)
                        && !ft.getName().contains("ClassInstanceMultiMap")) {
                    continue;
                }
                if (System.nanoTime() > deadline) {
                    logPurgeNote("预算到 已清理=" + removed);
                    return removed;
                }
                try {
                    field.setAccessible(true);
                    Object raw = field.get(null);
                    if (raw instanceof Map<?, ?> map) {
                        removed += purgeMapTargets(map, target);
                    } else if (raw instanceof Collection<?> collection) {
                        removed += purgeCollectionTargets(collection, target);
                    } else if (raw != null && isClassInstanceMultiMap(raw)) {
                        if (removeFromMultiMap(raw, target)) {
                            removed++;
                        }
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.staticRegistry", t);
                }
            }
        }
        return removed;
    }

    private static void addClassTree(Class<?> type, List<Class<?>> out, Set<Class<?>> seen) {
        if (type == null || !seen.add(type)) {
            return;
        }
        out.add(type);
        for (Class<?> nested : type.getDeclaredClasses()) {
            addClassTree(nested, out, seen);
        }
        for (Class<?> iface : type.getInterfaces()) {
            addClassTree(iface, out, seen);
        }
    }

    private static List<Class<?>> relatedClasses(Class<?> entityClass) {
        return RELATED_CACHE.computeIfAbsent(entityClass, cls -> {
            LinkedHashSet<Class<?>> out = new LinkedHashSet<>();
            Set<String> visited = new HashSet<>();
            Deque<Class<?>> queue = new ArrayDeque<>();
            queue.add(cls);
            while (!queue.isEmpty() && out.size() < 96) {
                Class<?> type = queue.poll();
                if (type == null || !visited.add(type.getName())) {
                    continue;
                }
                if (type != cls && !isCustomClass(type)) {
                    continue;
                }
                out.add(type);
                for (Class<?> nested : type.getDeclaredClasses()) {
                    queue.add(nested);
                }
                Class<?> parent = type.getSuperclass();
                if (parent != null) {
                    queue.add(parent);
                }
                collectClassReferences(type, queue);
            }
            return new ArrayList<>(out);
        });
    }

    private static void collectClassReferences(Class<?> type, Deque<Class<?>> queue) {
        if (!isCustomClass(type)) {
            return;
        }
        try {
            String path = "/" + type.getName().replace('.', '/') + ".class";
            InputStream stream = type.getResourceAsStream(path);
            if (stream == null) {
                ClassLoader loader = type.getClassLoader();
                if (loader != null) {
                    stream = loader.getResourceAsStream(type.getName().replace('.', '/') + ".class");
                }
            }
            if (stream == null) {
                return;
            }
            ClassNode node = new ClassNode();
            try (InputStream in = stream) {
                new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
            for (FieldNode field : node.fields) {
                addTypeDescriptor(field.desc, type.getClassLoader(), queue);
            }
            for (MethodNode method : node.methods) {
                addTypeDescriptor(method.desc, type.getClassLoader(), queue);
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null;
                     insn = insn.getNext()) {
                    if (insn instanceof FieldInsnNode fieldInsn) {
                        addClass(fieldInsn.owner, type.getClassLoader(), queue);
                    } else if (insn instanceof MethodInsnNode methodInsn) {
                        addClass(methodInsn.owner, type.getClassLoader(), queue);
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.classReferences", t);
        }
    }

    private static void addTypeDescriptor(String desc, ClassLoader loader, Deque<Class<?>> queue) {
        if (desc == null) {
            return;
        }
        int start = 0;
        while (start < desc.length()) {
            int l = desc.indexOf('L', start);
            if (l < 0) {
                return;
            }
            int end = desc.indexOf(';', l + 1);
            if (end < 0) {
                return;
            }
            addClass(desc.substring(l + 1, end), loader, queue);
            start = end + 1;
        }
    }

    private static void addClass(String internalName, ClassLoader loader, Deque<Class<?>> queue) {
        if (internalName == null || internalName.isEmpty()) {
            return;
        }
        try {
            ClassLoader use = loader != null ? loader : AngelPunishment.class.getClassLoader();
            Class<?> loaded = use.loadClass(internalName.replace('/', '.'));
            if (isCustomClass(loaded)) {
                queue.add(loaded);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.loadClass", t);
        }
    }

    private static boolean isCustomClass(Class<?> type) {
        String name = type.getName();
        return !name.startsWith("java.") && !name.startsWith("javax.") && !name.startsWith("jdk.")
                && !name.startsWith("sun.") && !name.startsWith("net.minecraft.")
                && !name.startsWith("net.minecraftforge.") && !name.startsWith("net.neoforged.")
                && !name.startsWith("com.maidsmart.") && !name.startsWith("it.unimi.")
                && !name.startsWith("org.") && !name.startsWith("com.google.")
                && !name.startsWith("com.mojang.");
    }

    private static void sendRemovePacket(ServerLevel server, LivingEntity target) {
        try {
            ClientboundRemoveEntitiesPacket packet =
                    new ClientboundRemoveEntitiesPacket(new int[]{target.m_19879_()});
            for (ServerPlayer player : server.m_6907_()) {
                if (player == null || player.f_8906_ == null) {
                    continue;
                }
                try {
                    player.f_8906_.m_9829_(packet);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelPunishment.removePacketPlayer", t);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.removePacket", t);
        }
    }

    private static void logStage(String stage, LivingEntity target, String name, int id, String detail) {
        PromaidLog.log("天使处决", "层=" + stage + " 目标=" + name + "#" + id + " " + detail);
    }

    private static void append(StringBuilder trace, String text) {
        if (trace == null) {
            return;
        }
        if (trace.length() > 0) {
            trace.append(' ');
        }
        trace.append(text);
    }

    private static String stateText(ServerLevel server, LivingEntity target) {
        return "hp=" + hpText(target) + " alive=" + alive(target)
                + " removed=" + isRemoved(target) + " gone=" + isGone(server, target);
    }

    private static String stateShort(ServerLevel server, LivingEntity target) {
        return hpText(target) + (isGone(server, target) ? "/gone" : "/present");
    }

    private static boolean alive(LivingEntity target) {
        try {
            return target.m_6084_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.alive", t);
            return false;
        }
    }

    private static String hpText(LivingEntity target) {
        try {
            return String.format(java.util.Locale.ROOT, "%.2f", target.m_21223_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.hpText", t);
            return "?";
        }
    }

    private static String safeName(LivingEntity target) {
        try {
            return target.m_7755_().getString();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPunishment.name", t);
            return "?";
        }
    }

    private static final class ErasedTarget {
        final UUID uuid;
        final ResourceKey<Level> dimension;
        final int entityId;
        final String name;
        long expireAt;
        int repeats;

        ErasedTarget(UUID uuid, ResourceKey<Level> dimension, long expireAt,
                     int entityId, String name) {
            this.uuid = uuid;
            this.dimension = dimension;
            this.expireAt = expireAt;
            this.entityId = entityId;
            this.name = name;
        }
    }
}
