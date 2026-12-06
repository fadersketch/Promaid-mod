package com.maidsmart.angel;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Field;

/**
 * R1483：复活阶段的「破防同款」守护——只保护正在复活的天使，且只在服务端生效。
 * 拦三条绕过 hurt/setHealth 的致命路径：直接写血量同步数据、直接 setRemoved/remove、
 * 以及把血写成 NaN/负数/0。正常治疗与演出自收场照常放行。
 */
public final class AngelGuard {
    private static volatile Object healthAccessor;
    private static boolean healthFailed;
    private static volatile Field dataOwnerField;
    private static boolean ownerFailed;
    private static int logged;

    private AngelGuard() {
    }

    /** 守护对象：服务端、正在复活、仍然存活的天使。 */
    private static boolean guarded(Entity entity) {
        return entity instanceof EntityBulletAngel angel && angel.isReviving()
                && !entity.m_9236_().f_46443_ && entity.m_6084_();
    }

    public static boolean blockHealth(LivingEntity entity, float value) {
        if (entity == null || !guarded(entity)) {
            return false;
        }
        boolean blocked = Float.isNaN(value) || value < 0.0F
                || (value <= 0.0F && entity.m_21223_() > 0.0F);
        if (blocked) {
            log(entity, "setHealth " + value);
        }
        return blocked;
    }

    public static boolean blockHealthData(SynchedEntityData data, EntityDataAccessor<?> key,
                                          Object value) {
        if (data == null || key == null || key != healthAccessor()) {
            return false;
        }
        Entity owner = dataOwner(data);
        if (!(owner instanceof LivingEntity living) || !guarded(living)) {
            return false;
        }
        boolean blocked = Float.isNaN(value instanceof Float number ? number : Float.NaN)
                || (value instanceof Float number && (number < 0.0F
                || (number <= 0.0F && living.m_21223_() > 0.0F)));
        if (blocked) {
            log(living, "血量同步数据 " + value);
        }
        return blocked;
    }

    public static boolean blockRemoval(Entity entity, Entity.RemovalReason reason) {
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) {
            return false;
        }
        if (!guarded(entity)) {
            return false;
        }
        log(entity, "remove " + reason);
        return true;
    }

    private static void log(Entity entity, String what) {
        if (logged++ < 5) {
            com.maidsmart.tool.PromaidLog.log("天使守护", "复活期间拦下 " + what
                    + " id=" + entity.m_19879_());
        }
    }

    /** 血量同步数据访问器（R1785：重锤对女仆的注入写血复用同一份已核对字段）。 */
    static Object healthAccessor() {
        Object resolved = healthAccessor;
        if (resolved != null || healthFailed) {
            return resolved;
        }
        synchronized (AngelGuard.class) {
            if (healthAccessor != null || healthFailed) {
                return healthAccessor;
            }
            for (String name : new String[]{"DATA_HEALTH_ID", "f_20961_"}) {
                try {
                    Field field = LivingEntity.class.getDeclaredField(name);
                    field.setAccessible(true);
                    healthAccessor = field.get(null);
                    return healthAccessor;
                } catch (NoSuchFieldException ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelGuard", ignored);
                } catch (Throwable throwable) {
                    break;
                }
            }
            healthFailed = true;
            return null;
        }
    }

    private static Entity dataOwner(SynchedEntityData data) {
        Field field = dataOwnerField;
        if (field != null) {
            try {
                return (Entity) field.get(data);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelGuard", ignored);
                return null;
            }
        }
        if (ownerFailed) {
            return null;
        }
        synchronized (AngelGuard.class) {
            if (dataOwnerField != null) {
                try {
                    return (Entity) dataOwnerField.get(data);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelGuard", ignored);
                    return null;
                }
            }
            if (ownerFailed) {
                return null;
            }
            for (String name : new String[]{"entity", "f_135344_"}) {
                try {
                    Field candidate = SynchedEntityData.class.getDeclaredField(name);
                    if (candidate.getType() != Entity.class) {
                        continue;
                    }
                    candidate.setAccessible(true);
                    dataOwnerField = candidate;
                    return (Entity) candidate.get(data);
                } catch (NoSuchFieldException ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelGuard", ignored);
                } catch (Throwable throwable) {
                    break;
                }
            }
            ownerFailed = true;
            return null;
        }
    }
}
