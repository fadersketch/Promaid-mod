package com.maidsmart.diag;

import com.maidsmart.angel.AngelGuard;
import com.maidsmart.mixin.SynchedEntityDataItemsAccessor;
import com.maidsmart.tool.PromaidLog;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/**
 * R2102 诊断：只记录"谁改了同步血量/FLOAT"，不改任何游戏状态。
 *
 * <p>用于定位第三方技能（例如村改大贤者的巨型球体）如何把终末神·亚波伦的血条磨到零。
 * 通过 {@code SynchedEntityData.assignValues}、{@code set(FLOAT)}、{@code setHealth} 三个入口
 * 抓调用栈与被改的同步项，再由服务端扫描器每 10 tick 记录周围实体的出现/消失与血量变化。
 * 所有异常静默吞掉，绝不影响游戏逻辑；系统属性 {@code -Dpromaid.diag.sync=false} 可整体关闭。
 */
public final class SyncDiag {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("promaid.diag.sync", "false"));
    private static final double RADIUS = 96.0;
    private static final int SCAN_INTERVAL = 10;
    private static final int HEARTBEAT_INTERVAL = 40;
    private static final long EXPIRE_TICKS = 400L;
    private static final int MAX_STACK = 8;
    private static final int MAX_HEARTBEAT = 90;
    private static final Map<ServerLevel, Map<Integer, Snap>> LEVELS = new WeakHashMap<>();

    private SyncDiag() {
    }

    private static final class Snap {
        final String cls;
        final String name;
        final double x;
        final double y;
        final double z;
        final boolean living;
        final float hp;
        final float maxHp;
        final float raw;
        final Map<Integer, Float> floats;
        final long tick;

        Snap(String cls, String name, double x, double y, double z, boolean living,
                float hp, float maxHp, float raw, Map<Integer, Float> floats, long tick) {
            this.cls = cls;
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
            this.living = living;
            this.hp = hp;
            this.maxHp = maxHp;
            this.raw = raw;
            this.floats = floats;
            this.tick = tick;
        }
    }

    /** SynchedEntityData.assignValues 头部调用：批量写（含 village_mod 的 reduceAllFloatData*）。 */
    public static void onAssignValues(SynchedEntityData data, List<SynchedEntityData.DataValue<?>> values) {
        if (!ENABLED || data == null || values == null || values.isEmpty()) {
            return;
        }
        try {
            Object ownerObj = ((SynchedEntityDataItemsAccessor) (Object) data).promaid$getOwner();
            if (!(ownerObj instanceof Entity owner)) {
                return;
            }
            if (owner.m_9236_() == null || owner.m_9236_().m_5776_()) {
                return;
            }
            Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            List<String> changes = new ArrayList<>();
            for (SynchedEntityData.DataValue<?> dv : values) {
                if (dv == null || dv.f_252511_() != EntityDataSerializers.f_135029_) {
                    continue;
                }
                Object nv = dv.f_252525_();
                if (!(nv instanceof Number number)) {
                    continue;
                }
                int aid = dv.f_252469_();
                Object ov = null;
                SynchedEntityData.DataItem<?> item = items != null ? items.get(aid) : null;
                if (item != null) {
                    ov = item.m_135403_();
                }
                float oldF = ov instanceof Number on ? on.floatValue() : Float.NaN;
                float newF = number.floatValue();
                if (Float.compare(oldF, newF) == 0) {
                    continue;
                }
                changes.add(aid + ":" + fmt(oldF) + "->" + fmt(newF));
            }
            if (changes.isEmpty()) {
                return;
            }
            log("AS t=" + tickOf(owner) + " id=" + owner.m_19879_() + " cls=" + className(owner)
                    + " pos=" + posOf(owner) + " hp=" + hpOf(owner) + " raw=" + fmt(rawVal(owner))
                    + " floatChanges={" + String.join(",", changes) + "} name=[" + nameOf(owner)
                    + "] stack=" + stack());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.onAssignValues", t);
        }
    }

    /** SynchedEntityData.set(FLOAT) 头部调用：单字段写入（含直接写 DATA_HEALTH_ID）。 */
    public static void onSetData(SynchedEntityData data, EntityDataAccessor<?> key, Object value) {
        if (!ENABLED || data == null || key == null || !(value instanceof Number number)) {
            return;
        }
        try {
            if (key.m_135016_() != EntityDataSerializers.f_135029_) {
                return;
            }
            Object ownerObj = ((SynchedEntityDataItemsAccessor) (Object) data).promaid$getOwner();
            if (!(ownerObj instanceof Entity owner)) {
                return;
            }
            if (owner.m_9236_() == null || owner.m_9236_().m_5776_()) {
                return;
            }
            if (owner instanceof Player || owner.m_20148_() == null) {
                return;
            }
            Object oldObj = data.m_135370_(key);
            if (!(oldObj instanceof Number oldNum)) {
                return;
            }
            float oldF = oldNum.floatValue();
            float newF = number.floatValue();
            if (Float.compare(oldF, newF) == 0) {
                return;
            }
            if (Float.isFinite(oldF) && Float.isFinite(newF) && Math.abs(oldF - newF) < 0.00001F) {
                return;
            }
            log("SD t=" + tickOf(owner) + " id=" + owner.m_19879_() + " cls=" + className(owner)
                    + " acc=" + key.m_135015_() + " pos=" + posOf(owner) + " hp=" + fmt(oldF)
                    + "->" + fmt(newF) + " raw=" + fmt(rawVal(owner)) + " name=[" + nameOf(owner)
                    + "] stack=" + stack());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.onSetData", t);
        }
    }

    /** LivingEntity.setHealth 头部调用：抓第三方的 setHealth 路径（如圣风 0.5% 最大生命）。 */
    public static void onSetHealth(LivingEntity entity, float value) {
        if (!ENABLED || entity == null) {
            return;
        }
        try {
            if (entity.m_9236_() == null || entity.m_9236_().m_5776_()) {
                return;
            }
            if (entity instanceof Player || entity instanceof com.maidsmart.angel.EntityBulletAngel) {
                return;
            }
            float current = entity.m_21223_();
            if (Float.floatToIntBits(current) == Float.floatToIntBits(value)) {
                return;
            }
            if (Float.isFinite(current) && Float.isFinite(value) && Math.abs(current - value) < 0.00001F) {
                return;
            }
            log("SH t=" + tickOf(entity) + " id=" + entity.m_19879_() + " cls=" + className(entity)
                    + " pos=" + posOf(entity) + " hp=" + fmt(current) + "->" + fmt(value)
                    + " raw=" + fmt(rawVal(entity)) + " name=[" + nameOf(entity) + "] stack=" + stack());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.onSetHealth", t);
        }
    }

    /** 服务端每 10 tick 扫描玩家 96 格内实体；每 40 tick 输出一次邻近列表心跳。 */
    public static void tickServer(ServerLevel level) {
        if (!ENABLED || level == null) {
            return;
        }
        try {
            long now = level.m_46467_();
            if (now % SCAN_INTERVAL != 0L) {
                return;
            }
            List<ServerPlayer> players = level.m_6907_();
            if (players.isEmpty()) {
                return;
            }
            Map<Integer, Entity> seen = new LinkedHashMap<>();
            for (ServerPlayer player : players) {
                if (player == null || player.m_9236_() != level) {
                    continue;
                }
                AABB box = player.m_20191_().m_82400_(RADIUS);
                List<Entity> entities = level.m_6249_(null, box, e -> e != null && !(e instanceof Player));
                for (Entity e : entities) {
                    if (e.m_9236_() == level) {
                        seen.putIfAbsent(e.m_19879_(), e);
                    }
                }
            }
            Map<Integer, Snap> prev = LEVELS.computeIfAbsent(level, k -> new HashMap<>());
            for (Map.Entry<Integer, Entity> en : seen.entrySet()) {
                Entity e = en.getValue();
                Snap cur = snapshot(e, now);
                Snap old = prev.get(en.getKey());
                if (old == null) {
                    if (modded(e)) {
                        log("NEW t=" + now + " id=" + en.getKey() + " cls=" + cur.cls + " name=[" + cur.name
                                + "] pos=" + fmt3(cur.x, cur.y, cur.z) + " hp=" + fmt(cur.hp)
                                + " max=" + fmt(cur.maxHp) + " raw=" + fmt(cur.raw)
                                + " floats={" + floatMap(cur.floats) + "}");
                    }
                } else {
                    String fchg = diffFloats(old.floats, cur.floats);
                    boolean hpChanged = old.living && cur.living
                            && (Float.compare(old.hp, cur.hp) != 0 || Float.compare(old.raw, cur.raw) != 0
                                || Float.compare(old.maxHp, cur.maxHp) != 0);
                    if (hpChanged) {
                        log("HP t=" + now + " id=" + en.getKey() + " cls=" + cur.cls + " name=[" + cur.name
                                + "] pos=" + fmt3(cur.x, cur.y, cur.z) + " hp=" + fmt(old.hp) + "->" + fmt(cur.hp)
                                + " max=" + fmt(old.maxHp) + "->" + fmt(cur.maxHp) + " raw=" + fmt(old.raw)
                                + "->" + fmt(cur.raw) + " floatChanges={" + fchg + "} hash="
                                + Integer.toHexString(System.identityHashCode(e.m_20088_())));
                    } else if (!fchg.isEmpty() && modded(e)) {
                        log("FL t=" + now + " id=" + en.getKey() + " cls=" + cur.cls + " name=[" + cur.name
                                + "] pos=" + fmt3(cur.x, cur.y, cur.z) + " hp=" + fmt(cur.hp)
                                + " floatChanges={" + fchg + "}");
                    }
                }
                prev.put(en.getKey(), cur);
            }
            Iterator<Map.Entry<Integer, Snap>> it = prev.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Snap> en = it.next();
                if (seen.containsKey(en.getKey())) {
                    continue;
                }
                Snap old = en.getValue();
                if (now - old.tick <= EXPIRE_TICKS) {
                    log("GONE t=" + now + " id=" + en.getKey() + " cls=" + old.cls + " name=[" + old.name
                            + "] pos=" + fmt3(old.x, old.y, old.z) + " hp=" + fmt(old.hp));
                }
                it.remove();
            }
            if (now % HEARTBEAT_INTERVAL == 0L) {
                StringBuilder sb = new StringBuilder();
                int n = 0;
                for (Map.Entry<Integer, Entity> en : seen.entrySet()) {
                    Entity e = en.getValue();
                    if (sb.length() > 0) {
                        sb.append(',');
                    }
                    sb.append(en.getKey()).append(':').append(shortCls(e)).append(':').append(hpOf(e));
                    if (++n >= MAX_HEARTBEAT) {
                        sb.append(", ...");
                        break;
                    }
                }
                log("NEARBY t=" + now + " n=" + seen.size() + " list=[" + sb + "]");
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.tickServer", t);
        }
    }

    private static Snap snapshot(Entity e, long now) {
        String cls = className(e);
        String name = nameOf(e);
        double x = e.m_20185_();
        double y = e.m_20186_();
        double z = e.m_20189_();
        if (e instanceof LivingEntity le) {
            float hp = Float.NaN;
            float maxHp = Float.NaN;
            try {
                hp = le.m_21223_();
                maxHp = le.m_21233_();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("SyncDiag.snapshot.living", ignored);
            }
            return new Snap(cls, name, x, y, z, true, hp, maxHp, rawVal(le), floatsOf(le), now);
        }
        return new Snap(cls, name, x, y, z, false, Float.NaN, Float.NaN, Float.NaN, new HashMap<>(), now);
    }

    private static Map<Integer, Float> floatsOf(LivingEntity le) {
        Map<Integer, Float> out = new HashMap<>();
        try {
            SynchedEntityData data = le.m_20088_();
            if (data == null) {
                return out;
            }
            Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            if (items == null) {
                return out;
            }
            for (SynchedEntityData.DataItem<?> item : items.values()) {
                if (item == null) {
                    continue;
                }
                EntityDataAccessor<?> acc = item.m_135396_();
                if (acc == null || acc.m_135016_() != EntityDataSerializers.f_135029_) {
                    continue;
                }
                Object v = item.m_135403_();
                if (v instanceof Number num) {
                    out.put(acc.m_135015_(), num.floatValue());
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.floatsOf", t);
        }
        return out;
    }

    private static String diffFloats(Map<Integer, Float> oldMap, Map<Integer, Float> newMap) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, Float> en : newMap.entrySet()) {
            float oldV = oldMap.getOrDefault(en.getKey(), Float.NaN);
            float newV = en.getValue();
            if (Float.compare(oldV, newV) != 0) {
                out.add(en.getKey() + ":" + fmt(oldV) + "->" + fmt(newV));
            }
        }
        return String.join(",", out);
    }

    private static String floatMap(Map<Integer, Float> map) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, Float> en : map.entrySet()) {
            out.add(en.getKey() + ":" + fmt(en.getValue()));
        }
        return String.join(",", out);
    }

    private static String hpOf(Entity e) {
        if (e instanceof LivingEntity le) {
            try {
                return fmt(le.m_21223_()) + "/" + fmt(le.m_21233_());
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("SyncDiag.hpOf", ignored);
            }
        }
        return "-";
    }

    private static float rawVal(Entity e) {
        if (e instanceof LivingEntity le) {
            try {
                return AngelGuard.readRawHealth(le);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("SyncDiag.rawVal", ignored);
            }
        }
        return Float.NaN;
    }

    private static long tickOf(Entity e) {
        try {
            return e.m_9236_() != null ? e.m_9236_().m_46467_() : -1L;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.tickOf", ignored);
            return -1L;
        }
    }

    private static String posOf(Entity e) {
        return fmt3(e.m_20185_(), e.m_20186_(), e.m_20189_());
    }

    private static String fmt3(double x, double y, double z) {
        return String.format(Locale.ROOT, "%.2f/%.2f/%.2f", x, y, z);
    }

    private static String fmt(double v) {
        if (Double.isNaN(v)) {
            return "NaN";
        }
        if (Double.isInfinite(v)) {
            return v > 0 ? "Inf" : "-Inf";
        }
        return String.format(Locale.ROOT, "%.3f", v);
    }

    private static String className(Entity e) {
        return e.getClass().getName();
    }

    private static String shortCls(Entity e) {
        String s = e.getClass().getSimpleName();
        return s.isEmpty() ? e.getClass().getSimpleName() : s;
    }

    private static String nameOf(Entity e) {
        try {
            String s = e.m_7755_().getString();
            s = s.replace('\n', ' ').replace('\r', ' ');
            return s.length() > 80 ? s.substring(0, 80) : s;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SyncDiag.nameOf", ignored);
            return "?";
        }
    }

    private static boolean modded(Entity e) {
        String n = e.getClass().getName();
        return !n.startsWith("net.minecraft.") && !n.startsWith("com.maidsmart.");
    }

    private static String stack() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : frames) {
            String cn = f.getClassName();
            if (cn.equals("java.lang.Thread") || cn.startsWith("com.maidsmart.diag.SyncDiag")
                    || cn.equals("com.maidsmart.mixin.AngelSynchedDataGuardMixin")
                    || cn.equals("com.maidsmart.mixin.AngelSetHealthGuardMixin")) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" <- ");
            }
            sb.append(cn).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
            if (++n >= MAX_STACK) {
                break;
            }
        }
        return sb.toString();
    }

    private static void log(String message) {
        PromaidLog.log("诊断", message);
    }
}
