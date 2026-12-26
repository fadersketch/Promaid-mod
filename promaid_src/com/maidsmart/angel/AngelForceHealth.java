package com.maidsmart.angel;

import com.maidsmart.mixin.SynchedEntityDataItemsAccessor;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * R2036：霜翼枪击的强制血量写入。
 *
 * <p>按分层顺序尝试：常规 setter → 反射 setter → 原版同步血量项 → 类层次内的同步数据项、
 * 实例数值字段、实体键映射。每一层都先记录旧值，只有目标 {@code getHealth()} 真正落到目标值
 * 才保留写入，否则回滚，避免影响目标的其他数值状态。
 */
public final class AngelForceHealth {
    private static final float EPS = 0.05F;
    private static final long REPORTED_OVERRIDE_TTL_MS = 10_000L;
    private static final Map<UUID, ReportedOverride> REPORTED_OVERRIDES = new ConcurrentHashMap<>();
    private static final String[] GET_HEALTH_NAMES = {"getHealth", "m_21223_", "func_110143_aJ"};

    private static final class ReportedOverride {
        final WeakReference<LivingEntity> ref;
        final float health;
        final long untilMs;

        ReportedOverride(LivingEntity target, float health, long untilMs) {
            this.ref = new WeakReference<>(target);
            this.health = health;
            this.untilMs = untilMs;
        }
    }
    private static final Map<Class<?>, List<Field>> NUMERIC_FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Field>> ACCESSOR_FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Class<?>>> RELATED_CLASS_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Field>> INSTANCE_FIELD_CACHE = new ConcurrentHashMap<>();
    /** R2095：通用受击管线测量计划（零参生命读取器 + 数值字段，不写第三方类名）。 */
    private static final Map<Class<?>, ProbePlan> PROBE_PLAN_CACHE = new ConcurrentHashMap<>();
    /** R2099：实体字段里原版 BossEvent 的访问器，按类缓存。 */
    private static final Map<Class<?>, List<Field>> BAR_EVENT_FIELDS = new ConcurrentHashMap<>();
    /** R2099：目标自身反作弊/锁定状态的零参布尔读取器，按类缓存（只读）。 */
    private static final Map<Class<?>, Method[]> LOCK_GETTERS = new ConcurrentHashMap<>();
    /** R2099：单次 setHealth 只让掉一部分时，同一枪内继续步进的步数上限。 */
    private static final int SETHEALTH_STEP_LIMIT = 64;
    /** R2099：线程内的写血留痕；未开启时不拼接任何字符串。 */
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();
    private static final int CLASS_CACHE_LIMIT = 4096;

    private static volatile Field dataItemValueField;
    private static volatile Field dataItemDirtyField;
    private static volatile Field syncedDirtyField;
    private static volatile boolean itemFieldsResolved;

    private AngelForceHealth() {
    }

    /** R2099：单次写血的分层留痕；只在调用方开启留痕时拼接，供枪伤诊断行输出。 */
    public static final class Trace {
        private final StringBuilder text = new StringBuilder(96);

        void mark(String token) {
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append(token);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    /** R2099：开启本线程的写血留痕；返回的对象在 {@link #endTrace()} 之后仍可读取。 */
    public static Trace beginTrace() {
        Trace trace = new Trace();
        TRACE.set(trace);
        return trace;
    }

    public static void endTrace() {
        TRACE.remove();
    }

    private static void mark(String token) {
        Trace trace = TRACE.get();
        if (trace != null) {
            trace.mark(token);
        }
    }

    private static String fmt(float value) {
        return Float.isFinite(value) ? String.format(Locale.ROOT, "%.2f", value) : "NaN";
    }

    /** R2099：同一时刻三条独立的血量读数；不可用的通道记 NaN。 */
    public static final class Reading {
        /** 目标自己报告的 getHealth()。 */
        public final float reported;
        /** 原版血量同步项 DATA_HEALTH_ID 的原始值。 */
        public final float raw;
        /** 实体字段里原版 BossEvent 的进度 × 最大生命。 */
        public final float bar;
        /** 最大生命。 */
        public final float max;

        Reading(float reported, float raw, float bar, float max) {
            this.reported = reported;
            this.raw = raw;
            this.bar = bar;
            this.max = max;
        }

        public boolean hasBar() {
            return Float.isFinite(bar);
        }
    }

    /** R2099：读取目标当前的三通道血量。读取失败记 NaN，不当作 0 或成功。 */
    public static Reading read(LivingEntity target) {
        if (target == null) {
            return new Reading(Float.NaN, Float.NaN, Float.NaN, Float.NaN);
        }
        float max = maxHealth(target);
        return new Reading(readHealth(target), AngelGuard.readRawHealth(target), barHealth(target, max), max);
    }

    /** R2099：实体字段里原版 BossEvent 显示的血量（进度 × 最大生命）；没有或读不到记 NaN。 */
    public static float barHealth(LivingEntity target) {
        if (target == null) {
            return Float.NaN;
        }
        return barHealth(target, maxHealth(target));
    }

    private static float barHealth(LivingEntity target, float max) {
        try {
            for (Field field : barEventFields(target.getClass())) {
                Object value = field.get(target);
                if (value instanceof net.minecraft.world.BossEvent event) {
                    float progress = event.m_142717_();
                    if (Float.isFinite(progress) && progress >= 0.0F) {
                        return progress * (Float.isFinite(max) && max > 0.0F ? max : 1.0F);
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.barHealth", t);
        }
        return Float.NaN;
    }

    private static List<Field> barEventFields(Class<?> entityClass) {
        if (BAR_EVENT_FIELDS.size() > CLASS_CACHE_LIMIT) {
            BAR_EVENT_FIELDS.clear();
        }
        return BAR_EVENT_FIELDS.computeIfAbsent(entityClass, cls -> {
            List<Field> out = new ArrayList<>();
            for (Class<?> type = cls; type != null && type != Object.class; type = type.getSuperclass()) {
                try {
                    for (Field field : type.getDeclaredFields()) {
                        int mod = field.getModifiers();
                        if (Modifier.isStatic(mod) || field.isSynthetic()
                                || !net.minecraft.world.BossEvent.class.isAssignableFrom(field.getType())) {
                            continue;
                        }
                        field.setAccessible(true);
                        out.add(field);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.barFieldScan", ignored);
                }
            }
            return out;
        });
    }

    /** R2099：两次读数之间的真实下降量。报告值没动时看血条；都没有下降记 0，不伪造伤害。 */
    public static float landed(Reading before, Reading after) {
        if (before == null || after == null) {
            return 0.0F;
        }
        return Math.max(drop(before.reported, after.reported), drop(before.bar, after.bar));
    }

    private static float drop(float before, float after) {
        if (!Float.isFinite(before) || !Float.isFinite(after)) {
            return 0.0F;
        }
        return Math.max(0.0F, before - after);
    }

    /**
     * R2099：报告读数 ≤0 但目标仍存活时的替代基线。血条优先；目标接管了血量访问器时按满血
     * （它的原版同步项只是镜像，不代表真实血量）；其余看原始同步项，再没有按满血。都取不到记 NaN。
     */
    public static float fallbackBase(Reading reading, boolean guarded) {
        if (reading == null) {
            return Float.NaN;
        }
        if (reading.bar > 0.0F) {
            return reading.bar;
        }
        if (guarded) {
            return reading.max > 0.0F ? reading.max : Float.NaN;
        }
        if (reading.raw > 0.0F) {
            return reading.raw;
        }
        return reading.max > 0.0F ? reading.max : Float.NaN;
    }

    /**
     * R2099：只读识别目标自身的反作弊/锁定状态（零参布尔读取器，名字含 anti-cheat / cheat）。
     * 处于该状态时返回读取器名字，否则返回 null。本方法不调用任何 setter、不写任何字段。
     */
    public static String readLockState(LivingEntity target) {
        if (target == null || target instanceof net.minecraft.world.entity.player.Player) {
            return null;
        }
        try {
            for (Method getter : lockGetters(target.getClass())) {
                if (getter.invoke(target) instanceof Boolean flag && flag) {
                    return getter.getName();
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.lockState", t);
        }
        return null;
    }

    private static Method[] lockGetters(Class<?> entityClass) {
        if (LOCK_GETTERS.size() > CLASS_CACHE_LIMIT) {
            LOCK_GETTERS.clear();
        }
        return LOCK_GETTERS.computeIfAbsent(entityClass, cls -> {
            List<Method> out = new ArrayList<>();
            for (Class<?> type = cls; type != null && type != Object.class; type = type.getSuperclass()) {
                if (isPlatformClass(type)) {
                    continue;
                }
                try {
                    for (Method method : type.getDeclaredMethods()) {
                        if (Modifier.isStatic(method.getModifiers()) || method.isSynthetic()
                                || method.getParameterCount() != 0
                                || method.getReturnType() != boolean.class) {
                            continue;
                        }
                        String lower = method.getName().toLowerCase(Locale.ROOT);
                        if (!lower.contains("anticheat") && !lower.contains("cheat")) {
                            continue;
                        }
                        method.setAccessible(true);
                        out.add(method);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.lockGetterScan", ignored);
                }
            }
            return out.toArray(new Method[0]);
        });
    }

    public static boolean reached(LivingEntity target, float expected) {
        if (target == null || !Float.isFinite(expected)) {
            return false;
        }
        float actual = readHealth(target);
        return Float.isFinite(actual) && Math.abs(actual - expected) <= EPS;
    }

    /** R2091：所有写血层都未能让 getHealth 落地时，用返回值级强锁兜底（仅女仆目标使用）。 */
    public static void forceReportedHealth(LivingEntity target, float health) {
        if (target == null || !Float.isFinite(health)) {
            return;
        }
        if (health < 0.0F) {
            health = 0.0F;
        }
        long now = System.currentTimeMillis();
        if (REPORTED_OVERRIDES.size() > 256) {
            REPORTED_OVERRIDES.entrySet().removeIf(entry -> entry.getValue().untilMs <= now
                    || entry.getValue().ref.get() == null);
        }
        REPORTED_OVERRIDES.put(target.m_20148_(), new ReportedOverride(target, health,
                now + REPORTED_OVERRIDE_TTL_MS));
    }

    /** R2099：强锁夹取的线程内重入保护。 */
    private static final ThreadLocal<Boolean> REPORTED_OVERRIDE_ACTIVE = new ThreadLocal<>();

    /** R2091：LivingEntity.getHealth() 返回处的强锁夹取；未登记目标原样返回。 */
    public static float applyReportedOverride(LivingEntity target, float value) {
        if (target == null || REPORTED_OVERRIDES.isEmpty()) {
            return value;
        }
        UUID id = target.m_20148_();
        ReportedOverride state = REPORTED_OVERRIDES.get(id);
        if (state == null) {
            return value;
        }
        if (Boolean.TRUE.equals(REPORTED_OVERRIDE_ACTIVE.get())) {
            return value;
        }
        REPORTED_OVERRIDE_ACTIVE.set(Boolean.TRUE);
        try {
            long now = System.currentTimeMillis();
            // R2099：只用 isRemoved() 判定。原版 isAlive() = !isRemoved() && getHealth() > 0，
            // getHealth() 又回到本方法；只要登记了强锁就会无限递归到栈溢出，并被 Diag 静默吞掉。
            if (now >= state.untilMs || state.ref.get() != target || target.m_5833_()) {
                REPORTED_OVERRIDES.remove(id, state);
                return value;
            }
            return (!Float.isFinite(value) || value > state.health) ? state.health : value;
        } finally {
            REPORTED_OVERRIDE_ACTIVE.remove();
        }
    }

    public static boolean forceWrite(LivingEntity target, float before, float after) {
        if (target == null || !Float.isFinite(after)) {
            return false;
        }
        if (after < 0.0F) {
            after = 0.0F;
        }
        if (reached(target, after)) {
            return true;
        }
        float maxHealth = maxHealth(target);
        if (!Float.isFinite(maxHealth) || maxHealth <= 0.0F) {
            maxHealth = Math.max(1.0F, before);
        }
        // R2097：非玩家目标先直写原版血量同步项并回读校验，绕过只拦 setHealth 的第三方钳制。
        boolean written = false;
        try {
            mark("in:v1=" + fmt(readHealth(target)) + ",raw=" + fmt(AngelGuard.readRawHealth(target)));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.traceIn", ignored);
        }
        if (!(target instanceof net.minecraft.world.entity.player.Player)
                && !(target instanceof EntityBulletAngel)) {
            try {
                written = writeRawHealthDataVerified(target, before, after);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.rawHealthDataWrite", ignored);
            }
        }
        // 1) 常规 setHealth。
        if (!written) {
            try {
                setHealthNormal(target, after);
                written = reached(target, after);
                if (!written) {
                    mark("L1:v1=" + fmt(readHealth(target)));
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.setHealth", ignored);
            }
        }
        // 1b) R2099：单次 setHealth 被限幅、只让掉一部分时继续步进，直到到位或这一步不再下降。
        if (!written) {
            try {
                written = stepSetHealth(target, before, after);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.stepSetHealth", ignored);
            }
        }
        // 2) 反射调用名称含血量语义的 setter。
        if (!written) {
            try {
                written = writeThroughSetters(target, before, after, maxHealth);
                if (written) {
                    mark("L2:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeThroughSetters", ignored);
            }
        }
        // 3) 原版血量同步项：先常规写，再直接改 DataItem。
        if (!written) {
            try {
                written = writeVanillaHealthData(target, after);
                if (written) {
                    mark("L3:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeVanillaHealthData", ignored);
            }
        }
        // 4) 同步数据项（含派生血量存储）。
        if (!written) {
            try {
                written = writeSyncedAccessors(target, before, after, maxHealth);
                if (written) {
                    mark("L4:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeSyncedAccessors", ignored);
            }
        }
        // 5) 实例数值字段（含派生血量存储）。
        if (!written) {
            try {
                written = writePlainFields(target, before, after, maxHealth);
                if (written) {
                    mark("L5:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writePlainFields", ignored);
            }
        }
        // 6) 嵌套血量容器（Atomic 引用 / 嵌套对象字段 / 嵌套映射）。
        if (!written) {
            try {
                written = writeNestedHealth(target, before, after, maxHealth);
                if (written) {
                    mark("L6:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeNestedHealth", ignored);
            }
        }
        // 7) 实体键映射（静态表 / 实例容器）。
        if (!written) {
            try {
                written = writeEntityMaps(target, before, after, maxHealth);
                if (written) {
                    mark("L7:hit");
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeEntityMaps", ignored);
            }
        }
        if (!written) {
            written = reached(target, after);
        }
        if (written) {
            try {
                syncStringHealthMirrors(target, before, after, maxHealth);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow(
                        "AngelForceHealth.syncStringHealthMirrors", ignored);
            }
        }
        try {
            mark("out:v1=" + fmt(readHealth(target)) + ",raw=" + fmt(AngelGuard.readRawHealth(target)));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.traceOut", ignored);
        }
        return written;
    }

    /**
     * R2099：第 1 层 setHealth 已经让血量下降但没到位（被单次限幅），继续以目标值调用 setHealth，
     * 每步先清受击帧，直到到位或某一步不再下降。第 1 层毫无进展时不进入，避免对完全拒绝的目标多打一次。
     */
    private static boolean stepSetHealth(LivingEntity target, float before, float after) {
        float current = readHealth(target);
        if (!Float.isFinite(current) || current >= before - 0.001F || current <= after + EPS) {
            return false;
        }
        for (int steps = 1; steps <= SETHEALTH_STEP_LIMIT; steps++) {
            float previous = current;
            clearDamageFrames(target);
            setHealthNormal(target, after);
            current = readHealth(target);
            if (!Float.isFinite(current)) {
                mark("L1b:steps=" + steps + ",read=NaN");
                return false;
            }
            if (Math.abs(current - after) <= EPS) {
                mark("L1b:steps=" + steps + ",v1=" + fmt(current));
                return true;
            }
            if (current >= previous - 0.001F) {
                // 这一步没有再下降：除了单次限幅还有别的拦截，停在这里交给后续层与补足。
                mark("L1b:steps=" + steps + ",v1=" + fmt(current) + ",stalled");
                return false;
            }
        }
        mark("L1b:steps=" + SETHEALTH_STEP_LIMIT + ",v1=" + fmt(current) + ",limit");
        return false;
    }

    private static float readHealth(LivingEntity target) {
        try {
            return target.m_21223_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.readHealth", t);
            return Float.NaN;
        }
    }

    private static float maxHealth(LivingEntity target) {
        try {
            return target.m_21233_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.maxHealth", t);
            return target.m_21223_();
        }
    }

    private static void setHealthNormal(LivingEntity target, float value) {
        target.m_21153_(value);
    }

    /**
     * R2097：直接写原版血量同步项 DATA_HEALTH_ID 并立刻回读 getHealth 校验；未达标时恢复原值。
     * 用于绕过只拦截 setHealth 的第三方血量钳制，失败后仍交给原有分层继续尝试。
     */
    private static boolean writeRawHealthDataVerified(LivingEntity target, float before, float after) {
        Object key = AngelGuard.healthAccessor();
        if (!(key instanceof EntityDataAccessor<?> accessor)) {
            mark("raw:no-accessor");
            return false;
        }
        try {
            SynchedEntityData data = target.m_20088_();
            Object oldRaw = readData(data, accessor);
            // R2099：直写前留痕访问器/数据项/字段是否就绪，静默失败时诊断行能说出卡在哪一步。
            try {
                resolveItemFields();
                mark("raw:prep=" + (dataItem(data, accessor) == null ? "no-item" : "item")
                        + "," + (dataItemValueField == null ? "no-field" : dataItemValueField.getName())
                        + ",old=" + (oldRaw instanceof Number number ? fmt(number.floatValue()) : "non-numeric"));
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.rawTrace", ignored);
            }
            if (writeDataDirect(target, accessor, after, false) && reached(target, after)) {
                writeDataDirect(target, accessor, after, true);
                if (reached(target, after)) {
                    mark("raw:ok");
                    return true;
                }
                writeDataDirect(target, accessor, after, false);
                if (reached(target, after)) {
                    mark("raw:ok-quiet");
                    return true;
                }
            }
            mark("raw:miss:v1=" + fmt(readHealth(target))
                    + ",data=" + fmt(AngelGuard.readRawHealth(target)));
            if (oldRaw instanceof Number old) {
                writeDataDirect(target, accessor, old.floatValue(), false);
                if (!reached(target, before)) {
                    writeDataNormal(data, accessor, old.floatValue());
                }
            } else {
                writeDataDirect(target, accessor, before, false);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.rawHealthData", t);
        }
        return false;
    }

    private static boolean writeVanillaHealthData(LivingEntity target, float value) {
        Object key = AngelGuard.healthAccessor();
        if (!(key instanceof EntityDataAccessor<?> accessor)) {
            return false;
        }
        SynchedEntityData data = target.m_20088_();
        if (writeDataNormal(data, accessor, value)) {
            if (reached(target, value)) {
                return true;
            }
        }
        if (writeDataDirect(target, accessor, value, true)) {
            return reached(target, value);
        }
        return false;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean writeDataNormal(SynchedEntityData data, EntityDataAccessor<?> accessor, float value) {
        try {
            data.m_135381_((EntityDataAccessor) accessor, Float.valueOf(value));
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeDataNormal", t);
            return false;
        }
    }

    private static boolean writeDataDirect(LivingEntity target, EntityDataAccessor<?> accessor,
                                           float value, boolean notify) {
        try {
            SynchedEntityData data = target.m_20088_();
            SynchedEntityData.DataItem<?> item = dataItem(data, accessor);
            if (item == null) {
                return false;
            }
            resolveItemFields();
            Field valueField = dataItemValueField;
            if (valueField == null) {
                return false;
            }
            valueField.set(item, Float.valueOf(value));
            Field dirtyField = dataItemDirtyField;
            if (dirtyField != null) {
                dirtyField.setBoolean(item, true);
            }
            Field syncedDirty = syncedDirtyField;
            if (syncedDirty != null) {
                syncedDirty.setBoolean(data, true);
            }
            if (notify) {
                notifySyncedUpdated(target, accessor);
            }
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeDataDirect", t);
            return false;
        }
    }

    private static SynchedEntityData.DataItem<?> dataItem(SynchedEntityData data,
                                                          EntityDataAccessor<?> accessor) {
        try {
            Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            if (items == null) {
                return null;
            }
            return items.get(accessor.m_135015_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.dataItem", t);
            return null;
        }
    }

    private static void resolveItemFields() {
        if (itemFieldsResolved) {
            return;
        }
        synchronized (AngelForceHealth.class) {
            if (itemFieldsResolved) {
                return;
            }
            try {
                for (Field field : SynchedEntityData.DataItem.class.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    if (EntityDataAccessor.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    if (field.getType() == boolean.class) {
                        if (dataItemDirtyField == null) {
                            field.setAccessible(true);
                            dataItemDirtyField = field;
                        }
                    } else if (dataItemValueField == null) {
                        field.setAccessible(true);
                        dataItemValueField = field;
                    }
                }
                for (Field field : SynchedEntityData.class.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType() != boolean.class) {
                        continue;
                    }
                    field.setAccessible(true);
                    syncedDirtyField = field;
                    break;
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.resolveItemFields", t);
            }
            itemFieldsResolved = true;
        }
    }

    private static void notifySyncedUpdated(LivingEntity target, EntityDataAccessor<?> accessor) {
        try {
            for (Class<?> type = target.getClass(); type != null && type != Object.class;
                 type = type.getSuperclass()) {
                for (Method method : type.getDeclaredMethods()) {
                    if (method.getParameterCount() != 1) {
                        continue;
                    }
                    String name = method.getName();
                    if (!"m_7350_".equals(name) && !"onSyncedDataUpdated".equals(name)) {
                        continue;
                    }
                    if (!method.getParameterTypes()[0].isAssignableFrom(EntityDataAccessor.class)) {
                        continue;
                    }
                    method.setAccessible(true);
                    method.invoke(target, accessor);
                    return;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.notifySyncedUpdated", t);
        }
    }

    private static boolean writeThroughSetters(LivingEntity target, float before, float after, float maxHealth) {
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            Method[] methods;
            try {
                methods = type.getDeclaredMethods();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.setterScan", ignored);
                continue;
            }
            for (Method method : methods) {
                try {
                    if (method.getParameterCount() != 1) {
                        continue;
                    }
                    String rawName = method.getName();
                    if ("setHealth".equals(rawName) || "m_21153_".equals(rawName)
                            || "func_110143_aJ".equals(rawName)) {
                        continue;
                    }
                    String name = rawName.toLowerCase(Locale.ROOT);
                    if (!name.contains("set") || !looksHealthName(name)) {
                        continue;
                    }
                    Class<?> param = method.getParameterTypes()[0];
                    if (param != float.class && param != double.class && param != int.class
                            && param != long.class && param != short.class && param != byte.class) {
                        continue;
                    }
                    method.setAccessible(true);
                    invokeNumericSetter(method, target, param, after);
                    if (reached(target, after)) {
                        return true;
                    }
                    invokeNumericSetter(method, target, param, before);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.setter", ignored);
                }
            }
        }
        return false;
    }

    private static void invokeNumericSetter(Method method, LivingEntity target,
                                            Class<?> param, float value) throws Exception {
        if (param == float.class) {
            method.invoke(target, value);
        } else if (param == double.class) {
            method.invoke(target, (double) value);
        } else if (param == int.class) {
            method.invoke(target, (int) value);
        } else if (param == long.class) {
            method.invoke(target, (long) value);
        } else if (param == short.class) {
            method.invoke(target, (short) value);
        } else {
            method.invoke(target, (byte) value);
        }
    }

    private static boolean writeSyncedAccessors(LivingEntity target, float before,
                                                float after, float maxHealth) {
        List<Field> fields = accessorFields(target.getClass());
        if (fields.isEmpty()) {
            return false;
        }
        SynchedEntityData data;
        try {
            data = target.m_20088_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.syncData", t);
            return false;
        }
        for (Field field : fields) {
            Object rawAccessor;
            try {
                rawAccessor = field.get(null);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.accessorField", t);
                continue;
            }
            if (!(rawAccessor instanceof EntityDataAccessor<?> accessor)) {
                continue;
            }
            SynchedEntityData.DataItem<?> item = dataItem(data, accessor);
            if (item == null) {
                continue;
            }
            Object oldRaw = readData(data, accessor);
            if (!(oldRaw instanceof Float || oldRaw instanceof Double)) {
                continue;
            }
            float old = ((Number) oldRaw).floatValue();
            if (!looksHealthName(field.getName().toLowerCase()) && !valueRelated(old, before, maxHealth)) {
                continue;
            }
            LinkedHashSet<Float> tries = new LinkedHashSet<>();
            if (looksHealthName(field.getName().toLowerCase())) {
                tries.add(after);
            } else {
                tries.add(mapHealthValue(old, before, after, maxHealth));
            }
            tries.addAll(boxedCandidates(before, after, maxHealth));
            for (float candidate : tries) {
                if (!Float.isFinite(candidate)) {
                    continue;
                }
                if (!writeDataDirect(target, accessor, candidate, false)) {
                    continue;
                }
                if (reached(target, after)) {
                    writeDataDirect(target, accessor, candidate, true);
                    if (reached(target, after)) {
                        return true;
                    }
                    writeDataDirect(target, accessor, candidate, false);
                    if (reached(target, after)) {
                        return true;
                    }
                }
                writeDataDirect(target, accessor, old, false);
            }
        }
        return false;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object readData(SynchedEntityData data, EntityDataAccessor<?> accessor) {
        try {
            return data.m_135370_((EntityDataAccessor) accessor);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.readData", t);
            return null;
        }
    }

    private static boolean writePlainFields(LivingEntity target, float before, float after, float maxHealth) {
        List<Field> fields = numericFields(target.getClass());
        if (fields.isEmpty()) {
            return false;
        }
        List<Field> changed = new ArrayList<>();
        List<Object> oldValues = new ArrayList<>();
        for (Field field : fields) {
            Object oldRaw;
            try {
                oldRaw = field.get(target);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.fieldRead", t);
                continue;
            }
            if (!(oldRaw instanceof Number)) {
                continue;
            }
            double old = ((Number) oldRaw).doubleValue();
            if (!looksHealthName(field.getName().toLowerCase()) && !valueRelated((float) old, before, maxHealth)) {
                continue;
            }
            double mapped = mapHealthValue((float) old, before, after, maxHealth);
            if (Math.abs(mapped - old) <= EPS * 0.1D) {
                continue;
            }
            try {
                setNumericField(field, target, mapped);
                changed.add(field);
                oldValues.add(oldRaw);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.field", ignored);
            }
        }
        if (!changed.isEmpty()) {
            if (reached(target, after)) {
                return true;
            }
            restoreFields(target, changed, oldValues);
        }
        // 单字段试探：部分自定义存储不按线性比例映射，逐个候选值验证。
        for (Field field : fields) {
            if (!looksHealthName(field.getName().toLowerCase())) {
                continue;
            }
            Object oldRaw;
            try {
                oldRaw = field.get(target);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.fieldTrialRead", t);
                continue;
            }
            if (!(oldRaw instanceof Number)) {
                continue;
            }
            for (float candidate : boxedCandidates(before, after, maxHealth)) {
                try {
                    setNumericField(field, target, candidate);
                    if (reached(target, after)) {
                        return true;
                    }
                    setNumericField(field, target, ((Number) oldRaw).doubleValue());
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.fieldTrial", ignored);
                    break;
                }
            }
        }
        return false;
    }

    private static void restoreFields(LivingEntity target, List<Field> fields, List<Object> oldValues) {
        for (int i = 0; i < fields.size(); i++) {
            Object old = oldValues.get(i);
            if (old instanceof Number number) {
                try {
                    setNumericField(fields.get(i), target, number.doubleValue());
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.restoreField", ignored);
                }
            }
        }
    }

    private static void setNumericField(Field field, Object target, double value) throws Exception {
        Class<?> type = field.getType();
        if (type == float.class) {
            field.setFloat(target, (float) value);
        } else if (type == double.class) {
            field.setDouble(target, value);
        } else if (type == int.class) {
            field.setInt(target, (int) value);
        } else if (type == long.class) {
            field.setLong(target, (long) value);
        } else if (type == short.class) {
            field.setShort(target, (short) value);
        } else if (type == byte.class) {
            field.setByte(target, (byte) value);
        } else {
            field.set(target, boxLike(type, value));
        }
    }

    private static Object boxLike(Class<?> type, double value) {
        if (type == float.class || type == Float.class) {
            return Float.valueOf((float) value);
        }
        if (type == double.class || type == Double.class) {
            return Double.valueOf(value);
        }
        if (type == int.class || type == Integer.class) {
            return Integer.valueOf((int) value);
        }
        if (type == long.class || type == Long.class) {
            return Long.valueOf((long) value);
        }
        if (type == short.class || type == Short.class) {
            return Short.valueOf((short) value);
        }
        if (type == byte.class || type == Byte.class) {
            return Byte.valueOf((byte) value);
        }
        return Float.valueOf((float) value);
    }

    private static List<Field> numericFields(Class<?> entityClass) {
        return NUMERIC_FIELD_CACHE.computeIfAbsent(entityClass, cls -> {
            List<Field> out = new ArrayList<>();
            for (Class<?> type = cls; type != null && type != Object.class; type = type.getSuperclass()) {
                if (isPlatformClass(type)) {
                    continue;
                }
                Field[] declared;
                try {
                    declared = type.getDeclaredFields();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.numericFieldScan", ignored);
                    continue;
                }
                for (Field field : declared) {
                    int mod = field.getModifiers();
                    if (Modifier.isStatic(mod) || Modifier.isFinal(mod) || field.isSynthetic()) {
                        continue;
                    }
                    Class<?> ft = field.getType();
                    if (!isNumericType(ft)) {
                        continue;
                    }
                    if (looksUtilityName(field.getName().toLowerCase())) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        out.add(field);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelForceHealth.numericFields", ignored);
                    }
                }
            }
            return out;
        });
    }

    private static boolean isNumericType(Class<?> type) {
        return type == float.class || type == double.class || type == int.class || type == long.class
                || type == short.class || type == byte.class
                || type == Float.class || type == Double.class || type == Integer.class
                || type == Long.class || type == Short.class || type == Byte.class;
    }

    private static boolean isPlatformClass(Class<?> type) {
        String name = type.getName();
        return name.startsWith("net.minecraft.") || name.startsWith("net.neoforged.")
                || name.startsWith("net.minecraftforge.") || name.startsWith("com.maidsmart.");
    }

    private static List<Field> accessorFields(Class<?> entityClass) {
        return ACCESSOR_FIELD_CACHE.computeIfAbsent(entityClass, cls -> {
            Set<Class<?>> owners = new LinkedHashSet<>();
            for (Class<?> type = cls; type != null && type != Object.class; type = type.getSuperclass()) {
                owners.add(type);
            }
            owners.addAll(relatedClasses(cls));
            List<Field> out = new ArrayList<>();
            for (Class<?> owner : owners) {
                Field[] declared;
                try {
                    declared = owner.getDeclaredFields();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.accessorFieldScan", ignored);
                    continue;
                }
                for (Field field : declared) {
                    if (!Modifier.isStatic(field.getModifiers())
                            || !EntityDataAccessor.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        out.add(field);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelForceHealth.accessorFields", ignored);
                    }
                }
            }
            return out;
        });
    }

    private static List<Class<?>> relatedClasses(Class<?> entityClass) {
        return RELATED_CLASS_CACHE.computeIfAbsent(entityClass, cls -> {
            Class<?> owner = healthOwner(cls);
            LinkedHashSet<Class<?>> out = new LinkedHashSet<>();
            Set<String> visited = new HashSet<>();
            Deque<String> queue = new ArrayDeque<>();
            for (Class<?> type = cls; type != null && type != Object.class;
                 type = type.getSuperclass()) {
                if (isPlatformClass(type)) {
                    continue;
                }
                collectReferences(type, queue);
                collectFieldTypeReferences(type, queue);
            }
            if (owner != null) {
                collectReferences(owner, queue);
            }
            ClassLoader loader = owner != null ? owner.getClassLoader() : cls.getClassLoader();
            int limit = 48;
            while (!queue.isEmpty() && out.size() < limit) {
                String internal = queue.poll();
                if (!visited.add(internal) || !isCustomInternal(internal)) {
                    continue;
                }
                Class<?> type = loadClass(internal, loader);
                if (type == null || out.contains(type)) {
                    continue;
                }
                out.add(type);
                collectReferences(type, queue);
                collectFieldTypeReferences(type, queue);
            }
            return new ArrayList<>(out);
        });
    }

    private static Class<?> healthOwner(Class<?> entityClass) {
        for (Class<?> type = entityClass; type != null && type != Object.class; type = type.getSuperclass()) {
            Method[] methods;
            try {
                methods = type.getDeclaredMethods();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.healthOwnerScan", ignored);
                continue;
            }
            for (Method method : methods) {
                try {
                    if (method.getParameterCount() != 0 || method.getReturnType() != float.class) {
                        continue;
                    }
                    String name = method.getName();
                    for (String candidate : GET_HEALTH_NAMES) {
                        if (candidate.equals(name)) {
                            return type;
                        }
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.healthOwnerMethod", ignored);
                }
            }
        }
        return null;
    }

    private static boolean isCustomInternal(String internal) {
        return internal != null && !internal.startsWith("java/") && !internal.startsWith("javax/")
                && !internal.startsWith("jdk/") && !internal.startsWith("sun/")
                && !internal.startsWith("net/minecraft/") && !internal.startsWith("net/neoforged/")
                && !internal.startsWith("net/minecraftforge/") && !internal.startsWith("com/maidsmart/")
                && !internal.startsWith("it/unimi/") && !internal.startsWith("org/")
                && !internal.startsWith("com/google/") && !internal.startsWith("com/mojang/");
    }

    private static Class<?> loadClass(String internalName, ClassLoader loader) {
        try {
            ClassLoader use = loader != null ? loader : AngelForceHealth.class.getClassLoader();
            return use.loadClass(internalName.replace('/', '.'));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.loadClass", ignored);
            return null;
        }
    }

    private static void collectReferences(Class<?> type, Deque<String> queue) {
        try {
            InputStream stream = type.getResourceAsStream(
                    "/" + type.getName().replace('.', '/') + ".class");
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
            boolean getterFound = false;
            for (MethodNode method : node.methods) {
                if (methodDescIsHealthGetter(method)) {
                    getterFound = true;
                    collectMethodReferences(method, queue);
                }
            }
            if (!getterFound) {
                for (MethodNode method : node.methods) {
                    if (isHealthRelatedMethod(method)) {
                        collectMethodReferences(method, queue);
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.collectReferences", t);
        }
    }

    private static void collectMethodReferences(MethodNode method, Deque<String> queue) {
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null;
             insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fieldInsn) {
                queue.add(fieldInsn.owner);
            } else if (insn instanceof MethodInsnNode methodInsn) {
                queue.add(methodInsn.owner);
            }
        }
    }

    private static boolean isHealthRelatedMethod(MethodNode method) {
        String name = method.name == null ? "" : method.name.toLowerCase(Locale.ROOT);
        return name.contains("health") || name.contains("alive") || name.contains("dead")
                || name.contains("hurt") || name.contains("heal")
                || "m_21223_".equals(name) || "m_21153_".equals(name)
                || "m_6084_".equals(name) || "m_21224_".equals(name)
                || "m_6469_".equals(name) || "m_5634_".equals(name);
    }

    private static void collectFieldTypeReferences(Class<?> type, Deque<String> queue) {
        try {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> ft = field.getType();
                if (ft.isPrimitive() || ft.isArray() || isPlatformClass(ft)) {
                    continue;
                }
                queue.add(ft.getName().replace('.', '/'));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.collectFieldTypes", t);
        }
    }

    private static boolean methodDescIsHealthGetter(MethodNode method) {
        if (!"()F".equals(method.desc)) {
            return false;
        }
        for (String name : GET_HEALTH_NAMES) {
            if (name.equals(method.name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean writeEntityMaps(LivingEntity target, float before, float after, float maxHealth) {
        List<Runnable> rollback = new ArrayList<>();
        boolean touched = false;
        for (Class<?> type : relatedClasses(target.getClass())) {
            touched |= writeStaticMaps(type, target, before, after, maxHealth, rollback, 0);
        }
        Class<?> healthOwner = healthOwner(target.getClass());
        if (healthOwner != null) {
            touched |= writeStaticMaps(healthOwner, target, before, after, maxHealth, rollback, 0);
        }
        touched |= writeStaticMaps(target.getClass(), target, before, after, maxHealth, rollback, 0);
        touched |= writeInstanceMaps(target, before, after, maxHealth, rollback, 0,
                new HashSet<>());
        if (touched && reached(target, after)) {
            return true;
        }
        for (Runnable action : rollback) {
            try {
                action.run();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.mapRollback", ignored);
            }
        }
        return false;
    }

    private static boolean writeStaticMaps(Class<?> type, LivingEntity target, float before,
                                           float after, float maxHealth, List<Runnable> rollback,
                                           int depth) {
        if (type == null || depth > 3) {
            return false;
        }
        boolean touched = false;
        try {
            for (Class<?> nested : type.getDeclaredClasses()) {
                touched |= writeStaticMaps(nested, target, before, after, maxHealth, rollback, depth + 1);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.staticMapScan", ignored);
        }
        Field[] fields;
        try {
            fields = type.getDeclaredFields();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.staticMapScan", ignored);
            fields = new Field[0];
        }
        for (Field field : fields) {
            try {
                if (!Modifier.isStatic(field.getModifiers())
                        || !Map.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                field.setAccessible(true);
                Object raw = field.get(null);
                if (raw instanceof Map<?, ?> map) {
                    touched |= updateEntityMap(map, target, before, after, maxHealth,
                            field.getName().toLowerCase(), rollback);
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.staticMap", ignored);
            }
        }
        return touched;
    }

    private static boolean writeInstanceMaps(LivingEntity target, float before, float after,
                                             float maxHealth, List<Runnable> rollback,
                                             int depth, Set<Object> visited) {
        if (depth > 2 || !visited.add(target)) {
            return false;
        }
        boolean touched = false;
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (isPlatformClass(type)) {
                continue;
            }
            Field[] fields;
            try {
                fields = type.getDeclaredFields();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.instanceMapScan", ignored);
                continue;
            }
            for (Field field : fields) {
                try {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object raw = field.get(target);
                    if (raw instanceof Map<?, ?> map) {
                        touched |= updateEntityMap(map, target, before, after, maxHealth,
                                field.getName().toLowerCase(), rollback);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.instanceMap", ignored);
                }
            }
        }
        return touched;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean updateEntityMap(Map<?, ?> map, LivingEntity target, float before,
                                           float after, float maxHealth, String fieldName,
                                           List<Runnable> rollback) {
        if (map == null) {
            return false;
        }
        boolean touched = false;
        boolean healthField = looksHealthName(fieldName);
        try {
            List<Map.Entry<?, ?>> entries = new ArrayList<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entityKeyMatches(entry.getKey(), target)) {
                    entries.add(entry);
                }
            }
            if (entries.isEmpty()) {
                return false;
            }
            for (Map.Entry<?, ?> entry : entries) {
                Object oldValue = entry.getValue();
                if (!(oldValue instanceof Number number)) {
                    continue;
                }
                float old = number.floatValue();
                if (!healthField && !valueRelated(old, before, maxHealth)) {
                    continue;
                }
                float mapped = mapHealthValue(old, before, after, maxHealth);
                if (Math.abs(mapped - old) <= EPS * 0.1F) {
                    continue;
                }
                Object boxed = boxLike(oldValue.getClass(), mapped);
                boolean written = false;
                try {
                    ((Map.Entry) entry).setValue(boxed);
                    written = numbersEqual(entry.getValue(), mapped);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.mapEntry", ignored);
                }
                if (!written) {
                    try {
                        ((Map) map).put(entry.getKey(), boxed);
                        written = numbersEqual(map.get(entry.getKey()), mapped);
                    } catch (Throwable ignored2) {
                        com.maidsmart.diag.Diag.swallow("AngelForceHealth.mapPut", ignored2);
                    }
                }
                if (written) {
                    touched = true;
                    Object restore = oldValue;
                    rollback.add(() -> {
                        try {
                            ((Map.Entry) entry).setValue(restore);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.mapEntryRestore", ignored);
                            try {
                                ((Map) map).put(entry.getKey(), restore);
                            } catch (Throwable ignored2) {
                                com.maidsmart.diag.Diag.swallow("AngelForceHealth.mapRestore", ignored2);
                            }
                        }
                    });
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.updateEntityMap", t);
        }
        return touched;
    }

    private static boolean entityKeyMatches(Object key, LivingEntity target) {
        if (key == null) {
            return false;
        }
        if (key == target) {
            return true;
        }
        try {
            if (key instanceof Entity entity) {
                return entity.m_19879_() == target.m_19879_()
                        || (entity.m_20148_() != null && entity.m_20148_().equals(target.m_20148_()));
            }
            if (key instanceof UUID uuid) {
                return uuid.equals(target.m_20148_());
            }
            if (key instanceof Number number) {
                return number.intValue() == target.m_19879_();
            }
            if (key instanceof String text) {
                return text.equals(String.valueOf(target.m_20148_()))
                        || text.equals(String.valueOf(target.m_19879_()));
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.entityKey", ignored);
        }
        return false;
    }

    private static boolean numbersEqual(Object raw, float expected) {
        return raw instanceof Number number && Math.abs(number.floatValue() - expected) <= EPS;
    }

    private static List<Float> boxedCandidates(float before, float after, float maxHealth) {
        LinkedHashSet<Float> out = new LinkedHashSet<>();
        out.add(after);
        if (maxHealth > 0.0F) {
            out.add(maxHealth - after);
            out.add(after - maxHealth);
            out.add(after / maxHealth);
            out.add(1.0F - after / maxHealth);
        }
        out.add(after + maxHealth);
        out.add(-after);
        out.add(after * 100.0F);
        return new ArrayList<>(out);
    }

    private static List<Float> candidates(float before, float after, float maxHealth) {
        return boxedCandidates(before, after, maxHealth);
    }

    private static boolean valueRelated(float value, float before, float maxHealth) {
        if (!Float.isFinite(value)) {
            return false;
        }
        if (Math.abs(value - before) <= 0.1F) {
            return true;
        }
        if (maxHealth <= 0.0F) {
            return false;
        }
        return Math.abs(value - (maxHealth - before)) <= 0.1F
                || Math.abs(value - (before - maxHealth)) <= 0.1F
                || Math.abs(value - (before + maxHealth)) <= 0.1F
                || Math.abs(value - (maxHealth + before)) <= 0.1F
                || Math.abs(value + before) <= 0.1F
                || Math.abs(value - before / maxHealth) <= 0.01F
                || Math.abs(value - (1.0F - before / maxHealth)) <= 0.01F
                || Math.abs(value - before * 100.0F) <= 0.5F;
    }

    private static float mapHealthValue(float old, float before, float after, float maxHealth) {
        if (Math.abs(old - before) <= EPS) {
            return after;
        }
        if (maxHealth > 0.0F) {
            if (Math.abs(old - (maxHealth - before)) <= EPS) {
                return maxHealth - after;
            }
            if (Math.abs(old - (before - maxHealth)) <= EPS) {
                return after - maxHealth;
            }
            if (Math.abs(old - (before + maxHealth)) <= EPS) {
                return after + maxHealth;
            }
            if (Math.abs(old - (maxHealth + before)) <= EPS) {
                return maxHealth + after;
            }
            if (Math.abs(old - before / maxHealth) <= 0.01F) {
                return after / maxHealth;
            }
            if (Math.abs(old - (1.0F - before / maxHealth)) <= 0.01F) {
                return 1.0F - after / maxHealth;
            }
            if (Math.abs(old - before * 100.0F) <= 0.5F) {
                return after * 100.0F;
            }
        }
        if (Math.abs(old + before) <= EPS) {
            return -after;
        }
        return after;
    }

    private static final class ProbePlan {
        final Method[] getters;
        final Field[] fields;

        ProbePlan(Method[] getters, Field[] fields) {
            this.getters = getters;
            this.fields = fields;
        }
    }

    /** R2095：收集目标自定义层级中名称带生命语义的零参读取器与数值字段，用来观测与 getHealth 脱钩的真实扣血。 */
    private static ProbePlan probePlan(Class<?> entityClass) {
        return PROBE_PLAN_CACHE.computeIfAbsent(entityClass, cls -> {
            List<Method> getters = new ArrayList<>();
            List<Field> fields = new ArrayList<>();
            for (Class<?> type = cls; type != null && type != Object.class; type = type.getSuperclass()) {
                if (isPlatformClass(type)) {
                    continue;
                }
                try {
                    for (Method method : type.getDeclaredMethods()) {
                        try {
                            if (Modifier.isStatic(method.getModifiers())
                                    || method.getParameterCount() != 0) {
                                continue;
                            }
                            Class<?> rt = method.getReturnType();
                            if (rt != float.class && rt != double.class
                                    && rt != int.class && rt != long.class) {
                                continue;
                            }
                            if (!looksProbeName(method.getName().toLowerCase(Locale.ROOT))) {
                                continue;
                            }
                            method.setAccessible(true);
                            getters.add(method);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow(
                                    "AngelForceHealth.probeGetterPlan", ignored);
                        }
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.probeGetterScan", ignored);
                }
                try {
                    for (Field field : type.getDeclaredFields()) {
                        try {
                            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()
                                    || !isNumericType(field.getType())) {
                                continue;
                            }
                            if (!looksProbeName(field.getName().toLowerCase(Locale.ROOT))) {
                                continue;
                            }
                            field.setAccessible(true);
                            fields.add(field);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow(
                                    "AngelForceHealth.probeFieldPlan", ignored);
                        }
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.probeFieldScan", ignored);
                }
            }
            return new ProbePlan(getters.toArray(new Method[0]), fields.toArray(new Field[0]));
        });
    }

    private static boolean looksProbeName(String lower) {
        if (!looksHealthName(lower) || looksUtilityName(lower)) {
            return false;
        }
        return !lower.contains("percent") && !lower.contains("ratio")
                && !lower.contains("fraction") && !lower.contains("scale")
                && !lower.contains("multiplier") && !lower.contains("chance")
                && !lower.contains("probability");
    }

    private static float[] snapshotProbe(LivingEntity target) {
        ProbePlan plan = probePlan(target.getClass());
        float[] values = new float[1 + plan.getters.length + plan.fields.length];
        values[0] = readHealth(target);
        int i = 1;
        for (Method getter : plan.getters) {
            try {
                Object raw = getter.invoke(target);
                values[i++] = raw instanceof Number n ? n.floatValue() : Float.NaN;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.probeGetter", t);
                values[i++] = Float.NaN;
            }
        }
        for (Field field : plan.fields) {
            try {
                Object raw = field.get(target);
                values[i++] = raw instanceof Number n ? n.floatValue() : Float.NaN;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.probeField", t);
                values[i++] = Float.NaN;
            }
        }
        return values;
    }

    /** R2095：受击前快照（不透明对象，仅交给 {@link #pipelineProbeLoss} 比较）。 */
    public static Object pipelineProbe(LivingEntity target) {
        if (target == null) {
            return null;
        }
        try {
            return snapshotProbe(target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.probe", t);
            return null;
        }
    }

    /** R2095：比较快照与当前生命读取器/字段，返回本次实际扣血（读取失败按 0 处理，不伪造伤害）。 */
    public static float pipelineProbeLoss(LivingEntity target, Object beforeProbe) {
        if (target == null || !(beforeProbe instanceof float[] before)) {
            return 0.0F;
        }
        float[] after;
        try {
            after = snapshotProbe(target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.probeLoss", t);
            return 0.0F;
        }
        if (after.length != before.length) {
            return 0.0F;
        }
        float maxHp;
        try {
            maxHp = maxHealth(target);
        } catch (Throwable t) {
            maxHp = 1.0F;
        }
        if (!Float.isFinite(maxHp) || maxHp <= 0.0F) {
            maxHp = 1.0F;
        }
        float limit = maxHp * 4.0F + 100.0F;
        float maxDelta = 0.0F;
        for (int i = 0; i < before.length; i++) {
            float oldValue = before[i];
            float newValue = after[i];
            if (!Float.isFinite(oldValue) || !Float.isFinite(newValue)) {
                continue;
            }
            if (i > 0 && (Math.abs(oldValue) > limit || Math.abs(newValue) > limit)) {
                continue;
            }
            float delta = Math.abs(oldValue - newValue);
            if (Float.isFinite(delta) && delta > maxDelta) {
                maxDelta = delta;
            }
        }
        return maxDelta;
    }

    /**
     * R2095：深层写血无法让 getHealth 落地时的通用受击管线兜底。用带直接弹体来源的 hurt 逐次投送，
     * 每次投送量不超过剩余值，避免目标自带单次上限/倍率时过量。调用方负责构造与伤害类型匹配的来源。
     * R2099 起计量口径见 {@link #pipeline}。
     */
    public static float pipelineDamage(LivingEntity target, DamageSource source, float desiredDamage) {
        return pipeline(target, source, desiredDamage).delivered;
    }

    /** R2099：受击管线补足结果。 */
    public static final class PipelineOutcome {
        /** 三通道确认的真实扣血合计。 */
        public float delivered;
        /** R2105 起恒为 false（保留字段兼容旧调用）：不再按反作弊/锁定状态跳过。 */
        public boolean locked;
        /** 目标拒绝了受击（hurt 返回 false 且没有任何通道下降）。 */
        public boolean refused;
        /** 目标接受了受击，但没有任何通道能确认扣血。 */
        public boolean unmeasured;
    }

    /**
     * R2099：通用受击管线补足。每次投送前后用 {@link #read} 取三通道读数，按真实下降计量；
     * 报告值与血条都没动时，只有恰好一个探针读数变化才采信，无法判定的一律按 0 处理，不伪造伤害。
     */
    public static PipelineOutcome pipeline(LivingEntity target, DamageSource source, float desiredDamage) {
        PipelineOutcome outcome = new PipelineOutcome();
        if (target == null || source == null || !Float.isFinite(desiredDamage)
                || desiredDamage <= 0.01F
                || target instanceof net.minecraft.world.entity.player.Player) {
            return outcome;
        }
        // R2105：不再按反作弊/锁定状态跳过；所有非玩家生物按普通目标走同一套写血与账本流程。
        try {
            if (target.m_9236_() == null || target.m_9236_().f_46443_) {
                return outcome;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.pipelineSide", t);
            return outcome;
        }
        float remaining = desiredDamage;
        for (int attempt = 0; attempt < 48 && remaining > 0.01F; attempt++) {
            try {
                if (target.m_213877_()) {
                    break;
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.pipelineRemoved", ignored);
            }
            Reading before = read(target);
            float[] beforeProbe = snapshotProbe(target);
            boolean hurt;
            clearDamageFrames(target);
            try {
                hurt = target.m_6469_(source, remaining);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.pipelineHurt", t);
                break;
            }
            float lost = landed(before, read(target));
            if (lost <= 0.001F) {
                lost = uniqueProbeLoss(target, beforeProbe);
            }
            if (!Float.isFinite(lost) || lost <= 0.001F) {
                outcome.refused = !hurt;
                outcome.unmeasured = hurt;
                break;
            }
            if (lost > remaining) {
                lost = remaining;
            }
            outcome.delivered += lost;
            remaining -= lost;
        }
        // R2105：原有受击管线没补足时登记“百分比账本”，由 AngelPercentLedger 跨拍按 ≤2% 最大生命
        // 脉冲补送（清受击帧、通用源优先、报告值/血条计量），不再在事件里取消或同步改血。
        if (remaining > 0.01F) {
            try {
                if (!target.m_213877_()) {
                    float ledger = AngelPercentLedger.strike(target, source, remaining);
                    if (Float.isFinite(ledger) && ledger > 0.001F) {
                        if (ledger > remaining) {
                            ledger = remaining;
                        }
                        outcome.delivered += ledger;
                        remaining -= ledger;
                        if (ledger > 0.001F) {
                            outcome.refused = false;
                            outcome.unmeasured = false;
                        }
                    }
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.ledgerStrike", t);
            }
        }
        return outcome;
    }

    /**
     * R2099：探针只看快照里报告值以外的读数，且只在「恰好一个读数变化」时采信；
     * 多个读数同时变化时无法判定哪个才是血量，按 0 处理。
     */
    private static float uniqueProbeLoss(LivingEntity target, float[] before) {
        float[] after = snapshotProbe(target);
        if (after.length != before.length) {
            return 0.0F;
        }
        float maxHp = maxHealth(target);
        if (!Float.isFinite(maxHp) || maxHp <= 0.0F) {
            maxHp = 1.0F;
        }
        float limit = maxHp * 4.0F + 100.0F;
        float loss = 0.0F;
        int changed = 0;
        for (int i = 1; i < before.length; i++) {
            float oldValue = before[i];
            float newValue = after[i];
            if (!Float.isFinite(oldValue) || !Float.isFinite(newValue)) {
                continue;
            }
            if (Math.abs(oldValue) > limit || Math.abs(newValue) > limit) {
                continue;
            }
            float delta = Math.abs(oldValue - newValue);
            if (delta <= 0.001F) {
                continue;
            }
            changed++;
            loss = delta;
        }
        return changed == 1 ? loss : 0.0F;
    }

    private static boolean looksHealthName(String lower) {
        if (lower == null || lower.isEmpty()) {
            return false;
        }
        return lower.contains("health") || lower.contains("hp") || lower.contains("life")
                || lower.contains("vital") || lower.contains("existence") || lower.contains("exist")
                || lower.contains("soul");
    }

    private static boolean looksUtilityName(String lower) {
        return lower.contains("max") || lower.contains("regen") || lower.contains("cooldown")
                || lower.contains("timer") || lower.contains("delay") || lower.contains("tick")
                || lower.contains("time") || lower.contains("last") || lower.contains("prev")
                || lower.contains("damage") || lower.contains("hurt") || lower.contains("rate")
                || lower.contains("speed") || lower.contains("width") || lower.contains("height")
                || lower.contains("count") || lower.contains("id") || lower.contains("index");
    }

    private static SynchedEntityData syncedData(LivingEntity target) {
        return target.m_20088_();
    }

    private static long gameTimeOf(LivingEntity target) {
        return target.m_9236_().m_46467_();
    }

    private static List<Field> instanceFields(Class<?> cls) {
        return INSTANCE_FIELD_CACHE.computeIfAbsent(cls, c -> {
            List<Field> out = new ArrayList<>();
            for (Class<?> type = c; type != null && type != Object.class; type = type.getSuperclass()) {
                if (isPlatformClass(type)) {
                    continue;
                }
                Field[] declared;
                try {
                    declared = type.getDeclaredFields();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.instanceFieldScan", ignored);
                    continue;
                }
                for (Field field : declared) {
                    int mod = field.getModifiers();
                    if (Modifier.isStatic(mod) || field.isSynthetic()) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        out.add(field);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelForceHealth.instanceFields", ignored);
                    }
                }
            }
            return out;
        });
    }

    private static void collectNestedObjects(Object owner, List<Object> out, Set<Object> visited,
                                             int depth, List<Class<?>> related) {
        if (owner == null || depth > 3 || out.size() >= 64) {
            return;
        }
        for (Field field : instanceFields(owner.getClass())) {
            Class<?> ft = field.getType();
            if (ft.isPrimitive() || isNumericType(ft) || ft == String.class
                    || AtomicReference.class.isAssignableFrom(ft)
                    || AtomicInteger.class.isAssignableFrom(ft)
                    || AtomicLong.class.isAssignableFrom(ft)
                    || Map.class.isAssignableFrom(ft)
                    || java.util.Collection.class.isAssignableFrom(ft)
                    || ft.isArray() || ft.isEnum() || isPlatformClass(ft)) {
                continue;
            }
            String lower = field.getName().toLowerCase(Locale.ROOT);
            boolean likely = looksHealthName(lower) || related.contains(ft)
                    || looksHealthName(ft.getSimpleName().toLowerCase(Locale.ROOT));
            if (!likely) {
                continue;
            }
            Object value;
            try {
                value = field.get(owner);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedRead", ignored);
                continue;
            }
            if (value == null || !visited.add(value)) {
                continue;
            }
            out.add(value);
            collectNestedObjects(value, out, visited, depth + 1, related);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean writeNestedHealth(LivingEntity target, float before, float after,
                                             float maxHealth) {
        List<Object> owners = new ArrayList<>();
        owners.add(target);
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(target);
        collectNestedObjects(target, owners, visited, 0, relatedClasses(target.getClass()));
        List<Runnable> rollback = new ArrayList<>();
        boolean touched = false;
        for (Object owner : owners) {
            for (Field field : instanceFields(owner.getClass())) {
                String lower = field.getName().toLowerCase(Locale.ROOT);
                boolean healthName = looksHealthName(lower) && !looksUtilityName(lower);
                Object value;
                try {
                    value = field.get(owner);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedFieldRead", ignored);
                    continue;
                }
                if (value instanceof AtomicReference ref) {
                    Object old = ref.get();
                    if (old != null && !(old instanceof Number)) {
                        continue;
                    }
                    if (!healthName && (old == null
                            || !valueRelated(((Number) old).floatValue(), before, maxHealth))) {
                        continue;
                    }
                    float oldVal = old instanceof Number n ? n.floatValue() : before;
                    Class<?> boxType = old instanceof Number ? old.getClass() : Float.class;
                    LinkedHashSet<Float> tries = new LinkedHashSet<>();
                    tries.add(mapHealthValue(oldVal, before, after, maxHealth));
                    if (healthName) {
                        tries.add(after);
                    }
                    tries.addAll(boxedCandidates(before, after, maxHealth));
                    for (float candidate : tries) {
                        if (!Float.isFinite(candidate)) {
                            continue;
                        }
                        try {
                            ref.set(boxLike(boxType, candidate));
                            if (reached(target, after)) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedAtomic", ignored);
                        }
                        try {
                            ref.set(old);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedAtomicRestore", ignored);
                        }
                    }
                } else if (value instanceof AtomicInteger atomicInt) {
                    if (!healthName) {
                        continue;
                    }
                    int old = atomicInt.get();
                    LinkedHashSet<Integer> tries = new LinkedHashSet<>();
                    tries.add((int) mapHealthValue(old, before, after, maxHealth));
                    tries.add((int) after);
                    for (int candidate : tries) {
                        try {
                            atomicInt.set(candidate);
                            if (reached(target, after)) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedAtomicInt", ignored);
                        }
                        atomicInt.set(old);
                    }
                } else if (value instanceof AtomicLong atomicLong) {
                    if (!healthName) {
                        continue;
                    }
                    long old = atomicLong.get();
                    LinkedHashSet<Long> tries = new LinkedHashSet<>();
                    tries.add((long) mapHealthValue(old, before, after, maxHealth));
                    tries.add((long) after);
                    for (long candidate : tries) {
                        try {
                            atomicLong.set(candidate);
                            if (reached(target, after)) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedAtomicLong", ignored);
                        }
                        atomicLong.set(old);
                    }
                } else if (value instanceof Map<?, ?> map && healthName) {
                    touched |= updateEntityMap(map, target, before, after, maxHealth, lower, rollback);
                } else if (healthName && isNumericType(field.getType())
                        && value instanceof Number number) {
                    double old = number.doubleValue();
                    LinkedHashSet<Float> tries = new LinkedHashSet<>();
                    tries.add(mapHealthValue((float) old, before, after, maxHealth));
                    tries.add(after);
                    tries.addAll(boxedCandidates(before, after, maxHealth));
                    for (float candidate : tries) {
                        if (!Float.isFinite(candidate)) {
                            continue;
                        }
                        try {
                            setNumericField(field, owner, candidate);
                            if (reached(target, after)) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedNumber", ignored);
                        }
                        try {
                            setNumericField(field, owner, old);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedNumberRestore", ignored);
                        }
                    }
                }
            }
        }
        if (touched && reached(target, after)) {
            return true;
        }
        for (Runnable action : rollback) {
            try {
                action.run();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.nestedMapRollback", ignored);
            }
        }
        return false;
    }

    private static boolean writeDataRaw(LivingEntity target, EntityDataAccessor<?> accessor,
                                        Object value, boolean notify) {
        try {
            SynchedEntityData data = syncedData(target);
            SynchedEntityData.DataItem<?> item = dataItem(data, accessor);
            if (item == null || value == null) {
                return false;
            }
            resolveItemFields();
            Field valueField = dataItemValueField;
            if (valueField == null) {
                return false;
            }
            valueField.set(item, value);
            if (dataItemDirtyField != null) {
                dataItemDirtyField.setBoolean(item, true);
            }
            if (syncedDirtyField != null) {
                syncedDirtyField.setBoolean(data, true);
            }
            if (notify) {
                notifySyncedUpdated(target, accessor);
            }
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.writeDataRaw", t);
            return false;
        }
    }

    /**
     * R2093：血量被写进嵌套容器后，把同名的字符串血量镜像同步项一起更新，
     * 让客户端血条/界面能看到新值；仅更新当前数值等于旧血量的健康语义字符串项。
     */
    private static void syncStringHealthMirrors(LivingEntity target, float before, float after,
                                                float maxHealth) {
        try {
            SynchedEntityData data = syncedData(target);
            for (Field field : accessorFields(target.getClass())) {
                String lower = field.getName().toLowerCase(Locale.ROOT);
                if (!looksHealthName(lower) || looksUtilityName(lower)) {
                    continue;
                }
                Object rawAccessor;
                try {
                    rawAccessor = field.get(null);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.mirrorAccessor", ignored);
                    continue;
                }
                if (!(rawAccessor instanceof EntityDataAccessor<?> accessor)) {
                    continue;
                }
                Object oldRaw = readData(data, accessor);
                if (!(oldRaw instanceof String oldText)) {
                    continue;
                }
                float old;
                try {
                    old = Float.parseFloat(oldText.trim());
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.mirrorParse", ignored);
                    continue;
                }
                if (!Float.isFinite(old)) {
                    continue;
                }
                float mirrorLow = Math.min(before, after) - 1.0F;
                float mirrorHigh = Math.max(before, after) + 1.0F;
                if ((old < mirrorLow || old > mirrorHigh)
                        && Math.abs(old - maxHealth) > 0.5F) {
                    continue;
                }
                String candidate = after <= 0.0F || !Float.isFinite(after)
                        ? "0" : Float.toString(after);
                if (!writeDataRaw(target, accessor, candidate, false)) {
                    continue;
                }
                Object check = readData(data, accessor);
                if (!(check instanceof String text) || !candidate.equals(text)) {
                    writeDataRaw(target, accessor, oldText, false);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.syncStringMirrors", t);
        }
    }

    private static boolean looksInvulnerabilityName(String lower) {
        if (lower == null || lower.isEmpty()) {
            return false;
        }
        // R2105：字段/访问器可能带下划线（如 HIT_COOLDOWN），统一去掉下划线再匹配。
        String key = lower.replace("_", "");
        return key.contains("invul") || key.contains("iframe")
                || key.contains("hurtcooldown") || key.contains("damagecooldown")
                || key.contains("hitcooldown") || key.contains("hitinterval")
                || key.contains("hittick") || key.contains("hittime");
    }

    /**
     * R2093：过载伤害无视非玩家目标的受击无敌帧：清原版无敌时间、同名同步计数，
     * 以及目标自定义的无敌/受击冷却字段与单参数清零 setter；玩家目标不改。
     */
    public static void clearDamageFrames(LivingEntity target) {
        if (target == null || target instanceof net.minecraft.world.entity.player.Player) {
            return;
        }
        try {
            target.f_19802_ = 0;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearVanillaFrames", t);
        }
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (isPlatformClass(type)) {
                continue;
            }
            Method[] methods;
            try {
                methods = type.getDeclaredMethods();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameScan", ignored);
                methods = new Method[0];
            }
            for (Method method : methods) {
                try {
                    if (method.getParameterCount() != 1 || Modifier.isStatic(method.getModifiers())) {
                        continue;
                    }
                    String name = method.getName().toLowerCase(Locale.ROOT);
                    if (!name.startsWith("set") || !looksInvulnerabilityName(name)) {
                        continue;
                    }
                    Class<?> param = method.getParameterTypes()[0];
                    method.setAccessible(true);
                    if (param == int.class) {
                        method.invoke(target, 0);
                    } else if (param == float.class) {
                        method.invoke(target, 0.0F);
                    } else if (param == double.class) {
                        method.invoke(target, 0.0D);
                    } else if (param == long.class) {
                        method.invoke(target, 0L);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameSetter", ignored);
                }
            }
            Field[] fields;
            try {
                fields = type.getDeclaredFields();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameScan", ignored);
                fields = new Field[0];
            }
            for (Field field : fields) {
                try {
                    int mod = field.getModifiers();
                    if (Modifier.isStatic(mod) || field.isSynthetic()) {
                        continue;
                    }
                    String lower = field.getName().toLowerCase(Locale.ROOT);
                    if (!looksInvulnerabilityName(lower) || !isNumericType(field.getType())) {
                        continue;
                    }
                    field.setAccessible(true);
                    if (field.getType() == long.class
                            && (lower.contains("hittick") || lower.contains("last"))) {
                        field.setLong(target, Long.MIN_VALUE);
                    } else {
                        setNumericField(field, target, 0.0D);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameField", ignored);
                }
            }
        }
        try {
            SynchedEntityData data = syncedData(target);
            long now = gameTimeOf(target);
            int nowInt = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, now));
            for (Field field : accessorFields(target.getClass())) {
                String lower = field.getName().toLowerCase(Locale.ROOT);
                if (!looksInvulnerabilityName(lower)) {
                    continue;
                }
                Object rawAccessor;
                try {
                    rawAccessor = field.get(null);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameAccessor", ignored);
                    continue;
                }
                if (!(rawAccessor instanceof EntityDataAccessor<?> accessor)) {
                    continue;
                }
                Object raw = readData(data, accessor);
                if (!(raw instanceof Number)) {
                    continue;
                }
                // R2105：只有“上次受击 tick/时间”才是时间戳；cooldown 类计数按倒计时清零。
                boolean timestamp = lower.contains("hittick") || lower.contains("hittime")
                        || lower.contains("last");
                Object replacement = timestamp
                        ? boxLike(raw.getClass(), nowInt) : boxLike(raw.getClass(), 0.0D);
                if (!replacement.equals(raw)) {
                    writeDataRaw(target, accessor, replacement, false);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.clearFrameData", t);
        }
    }

    /**
     * R2089：处决用破坏性清零——把目标所有可见/隐藏血量通道（常规写血、同步数据项、
     * 实例数值字段、持久 NBT、实体键映射）都压到 0；失败不回滚，供反击致死阶梯使用。
     * 正常法术仍走 {@link #forceWrite}。
     */
    public static boolean purgeHealthStorage(LivingEntity target) {
        if (target == null) {
            return false;
        }
        float before = readHealth(target);
        float max = maxHealth(target);
        if (!Float.isFinite(before) || before <= 0.0F) {
            before = Float.isFinite(max) && max > 0.0F ? max : 1.0F;
        }
        if (!Float.isFinite(max) || max <= 0.0F) {
            max = Math.max(1.0F, before);
        }
        boolean any = false;
        try {
            forceWrite(target, before, 0.0F);
            any = true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeWrite", t);
        }
        any |= zeroLikelyFields(target, before, max);
        any |= zeroSyncedHealthItems(target, before, max);
        any |= clearPersistentHealth(target, before, max);
        any |= zeroMaps(target);
        return any;
    }

    private static boolean zeroLikelyFields(LivingEntity target, float before, float max) {
        boolean any = false;
        for (Field field : numericFields(target.getClass())) {
            String lower = field.getName().toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("max") || lower.contains("regen") || lower.contains("rate")
                    || lower.contains("cooldown") || lower.contains("timer")
                    || lower.contains("delay") || lower.contains("tick")) {
                continue;
            }
            try {
                Object raw = field.get(target);
                if (!(raw instanceof Number number)) {
                    continue;
                }
                float old = number.floatValue();
                if (!looksHealthName(lower) && !valueRelated(old, before, max)) {
                    continue;
                }
                setNumericField(field, target, 0.0D);
                any = true;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeField", t);
            }
        }
        return any;
    }

    private static boolean zeroSyncedHealthItems(LivingEntity target, float before, float max) {
        boolean any = false;
        SynchedEntityData data;
        try {
            data = target.m_20088_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeSyncData", t);
            return false;
        }
        for (Field field : accessorFields(target.getClass())) {
            Object rawAccessor;
            try {
                rawAccessor = field.get(null);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeAccessorField", t);
                continue;
            }
            if (!(rawAccessor instanceof EntityDataAccessor<?> accessor)) {
                continue;
            }
            Object oldRaw = readData(data, accessor);
            if (!(oldRaw instanceof Float oldValue)) {
                continue;
            }
            String lower = field.getName().toLowerCase(java.util.Locale.ROOT);
            if (!looksHealthName(lower) && !valueRelated(oldValue, before, max)) {
                continue;
            }
            if (writeDataDirect(target, accessor, 0.0F, true)) {
                any = true;
            }
        }
        return any;
    }

    private static boolean clearPersistentHealth(LivingEntity target, float before, float max) {
        boolean any = false;
        try {
            CompoundTag data = ((Entity) target).getPersistentData();
            if (data == null || data.m_128456_()) {
                return false;
            }
            for (String key : new ArrayList<>(data.m_128431_())) {
                String lower = key.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("max") || lower.contains("regen") || lower.contains("rate")) {
                    continue;
                }
                Tag tag = data.m_128423_(key);
                if (!(tag instanceof NumericTag numeric)) {
                    continue;
                }
                float old = numeric.m_7057_();
                if (!looksHealthName(lower) && !Float.isNaN(old)
                        && Math.abs(old - before) > 0.01F && Math.abs(old - max) > 0.01F) {
                    continue;
                }
                byte id = numeric.m_7060_();
                if (id == 5) {
                    data.m_128350_(key, 0.0F);
                    any = true;
                } else if (id == 6) {
                    data.m_128347_(key, 0.0D);
                    any = true;
                } else if (id == 3) {
                    data.m_128405_(key, 0);
                    any = true;
                } else if (id == 4) {
                    data.m_128356_(key, 0L);
                    any = true;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeNbt", t);
        }
        return any;
    }

    private static boolean zeroMaps(LivingEntity target) {
        boolean touched = false;
        for (Class<?> type : relatedClasses(target.getClass())) {
            touched |= zeroStaticMaps(type, target, 0);
        }
        Class<?> owner = healthOwner(target.getClass());
        if (owner != null) {
            touched |= zeroStaticMaps(owner, target, 0);
        }
        touched |= zeroStaticMaps(target.getClass(), target, 0);
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (isPlatformClass(type)) {
                continue;
            }
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object raw = field.get(target);
                    if (raw instanceof Map<?, ?> map) {
                        touched |= zeroMapHealth(map, target);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeInstanceMap", t);
                }
            }
        }
        return touched;
    }

    private static boolean zeroStaticMaps(Class<?> type, LivingEntity target, int depth) {
        if (type == null || depth > 3) {
            return false;
        }
        boolean touched = false;
        for (Class<?> nested : type.getDeclaredClasses()) {
            touched |= zeroStaticMaps(nested, target, depth + 1);
        }
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object raw = field.get(null);
                if (raw instanceof Map<?, ?> map) {
                    touched |= zeroMapHealth(map, target);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeStaticMap", t);
            }
        }
        return touched;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean zeroMapHealth(Map<?, ?> map, LivingEntity target) {
        if (map == null || map.isEmpty()) {
            return false;
        }
        boolean touched = false;
        try {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!entityKeyMatches(entry.getKey(), target)) {
                    continue;
                }
                Object old = entry.getValue();
                if (!(old instanceof Number)) {
                    continue;
                }
                try {
                    ((Map.Entry) entry).setValue(boxLike(old.getClass(), 0.0D));
                    touched = true;
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeMapEntry", t);
                    try {
                        ((Map) map).put(entry.getKey(), boxLike(old.getClass(), 0.0D));
                        touched = true;
                    } catch (Throwable ignored2) {
                        com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeMapPut", ignored2);
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelForceHealth.purgeMap", t);
        }
        return touched;
    }
}
