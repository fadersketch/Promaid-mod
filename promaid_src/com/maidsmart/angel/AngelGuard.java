package com.maidsmart.angel;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;

import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R1483 / R2002 / R2003：女仆天使的「赖皮手段」防火墙（只保护服务端实例，Forge 1.20.1 镜像）。
 *
 * <p>按 viberule 的分层防护口径，同时守住对象状态、独立权柄血量与后续登记自愈：
 * <ul>
 *   <li>外部 {@code remove/setRemoved(KILLED|DISCARDED)} 与未放行的换维度一律拦下；</li>
 *   <li>外部直接 {@code setHealth}/血量同步数据只允许「治疗/不变」，非正、NaN、Inf、
 *       以及任何降血写入都拒绝；本模组内部写血通过 {@link #beginInternalHealth()} 放行；</li>
 *   <li>R2003：独立权柄血量表放在非 Map/Collection 的静态数组容器里，外部静态容器清洗无法触碰；
 *       {@code getHealth()} 服务端返回权柄值，外部改写同步数据/实例字段只在每拍调和时被覆盖；</li>
 *   <li>R2003：外部代码攻击/改写登记到异常表，并保存最近攻击者供通用反击使用；节流与清理均在
 *       固定长度数组表内完成，不依赖按 UUID 索引的静态 Map。</li>
 *   <li>本模组自己的收尾（{@code selfRemoving}）、卸载（{@code UNLOADED_*}）与
 *       {@code teleportPermitted()} 窗口不拦，避免破坏既有演出与召唤。</li>
 * </ul>
 * 对象守卫只负责拦截；被绕过的登记/列表/血量清理由 {@link AngelUnwindHeal} 与
 * {@code EntityBulletAngel} 每拍调和修复。
 */
public final class AngelGuard {
    /** 线程本地的内部写血深度：正常伤害管线与阶段/复活/自愈写血都从这里放行。 */
    private static final ThreadLocal<Integer> INTERNAL_HEALTH = ThreadLocal.withInitial(() -> 0);
    /** R2029：原版追踪拆线 / 本模组 resync 主动发删除包的放行深度。 */
    private static final ThreadLocal<Integer> REMOVAL_PACKET_BYPASS = ThreadLocal.withInitial(() -> 0);
    /** R2084：本模组内部位置写入作用域（锚点恢复/演出/传送），外部 setPos 不得借道。 */
    private static final ThreadLocal<Integer> INTERNAL_POSITION = ThreadLocal.withInitial(() -> 0);
    private static final ConcurrentHashMap<String, Long> LOG_AT = new ConcurrentHashMap<>();
    private static final long LOG_INTERVAL_NS = 5_000_000_000L;
    private static final long TAMPER_WINDOW_NS = 2_500_000_000L;
    private static final long AGGRESSOR_WINDOW_NS = 6_000_000_000L;
    private static final long RETALIATE_INTERVAL_NS = 1_000_000_000L;
    /** R2109：接近 Float.MAX_VALUE 的极端致死伤害阈值；只作恶意写血/列表清理的归因线索。 */
    public static final float EXTREME_LETHAL_DAMAGE = 1.0E9F;
    private static final long LETHAL_ATTACKER_WINDOW_NS = 6_000_000_000L;

    /** R2003：权柄血量表与异常表；刻意使用自定义数组容器，避免被外部按静态 Map/Collection 清理。 */
    private static final VitalTable VITALS = new VitalTable();
    private static final TamperTable TAMPERS = new TamperTable();

    private static volatile Object healthAccessor;
    private static boolean healthFailed;
    /** R2006：外部核心模组注入到 getHealth() 返回值上的同步血量偏移访问器（首次非零时识别并缓存）。 */
    private static volatile Object externalDeltaAccessor;
    private static volatile Field dataOwnerField;
    private static boolean ownerFailed;

    private AngelGuard() {
    }

    /** 本模组内部写血作用域开始。 */
    public static void beginInternalHealth() {
        INTERNAL_HEALTH.set(INTERNAL_HEALTH.get() + 1);
    }

    /** 本模组内部写血作用域结束。 */
    public static void endInternalHealth() {
        int next = INTERNAL_HEALTH.get() - 1;
        if (next <= 0) {
            INTERNAL_HEALTH.remove();
        } else {
            INTERNAL_HEALTH.set(next);
        }
    }

    /** 当前线程是否处于本模组内部写血作用域。 */
    public static boolean isInternalHealthWrite() {
        return INTERNAL_HEALTH.get() > 0;
    }

    /** R2029：主动删除包（原版 ServerEntity.removePairing / 本模组 resync）旁路开始。 */
    public static void beginRemovalPacketBypass() {
        REMOVAL_PACKET_BYPASS.set(REMOVAL_PACKET_BYPASS.get() + 1);
    }

    /** R2029：主动删除包旁路结束。 */
    public static void endRemovalPacketBypass() {
        int next = REMOVAL_PACKET_BYPASS.get() - 1;
        if (next <= 0) {
            REMOVAL_PACKET_BYPASS.remove();
        } else {
            REMOVAL_PACKET_BYPASS.set(next);
        }
    }

    /** R2029：当前线程是否处于主动删除包旁路。 */
    public static boolean isRemovalPacketBypass() {
        return REMOVAL_PACKET_BYPASS.get() > 0;
    }

    /** R2084：本模组内部位置写入作用域开始。 */
    public static void beginInternalPosition() {
        INTERNAL_POSITION.set(INTERNAL_POSITION.get() + 1);
    }

    /** R2084：本模组内部位置写入作用域结束。 */
    public static void endInternalPosition() {
        int next = INTERNAL_POSITION.get() - 1;
        if (next <= 0) {
            INTERNAL_POSITION.remove();
        } else {
            INTERNAL_POSITION.set(next);
        }
    }

    /** R2084：当前线程是否处于内部位置写入作用域。 */
    public static boolean isInternalPositionWrite() {
        return INTERNAL_POSITION.get() > 0;
    }

    /** 受控内部写血：只包住本模组自己的 setHealth / 同步数据写入。 */
    public static void runInternalHealth(Runnable action) {
        if (action == null) {
            return;
        }
        beginInternalHealth();
        try {
            action.run();
        } finally {
            endInternalHealth();
        }
    }

    /**
     * R2003：`getHealth()` 服务端权威返回值（权柄值 + 外部返回偏移补偿）。
     * <p>只接受基础类型开头与 UUID 两个原始参数；外部字节码扫描器无法把它误认成
     * 「LivingEntity -> float」血量访问器。内部数组表遍历而不是 Map 查询。
     */
    public static float serverVital(int id, UUID uuid) {
        return VITALS.effective(id, uuid);
    }

    /** R2003：首次没有权柄记录时由同步血量/最大生命播种。 */
    public static void seedServerVital(int id, UUID uuid, float value) {
        VITALS.seed(id, uuid, value);
    }

    /** R2003：权威权柄血量（不含外部返回偏移补偿）。 */
    public static float coreHealth(EntityBulletAngel angel) {
        if (angel == null) {
            return Float.NaN;
        }
        return VITALS.core(angel.m_19879_(), angel.m_20148_());
    }

    /** R2003：写入权柄血量（内部写血/调和/阶段满血）。 */
    public static void setVital(EntityBulletAngel angel, float value) {
        if (angel == null || !Float.isFinite(value) || value < 0.0F) {
            return;
        }
        VITALS.set(angel.m_19879_(), angel.m_20148_(), value);
    }

    /** R2003：当前外部返回偏移补偿值（用于线性校准）。 */
    public static float returnBias(EntityBulletAngel angel) {
        return angel == null ? 0.0F : VITALS.bias(angel.m_19879_(), angel.m_20148_());
    }

    /** R2003：设置外部返回偏移补偿值；只接受有限值。 */
    public static void setReturnBias(EntityBulletAngel angel, float bias) {
        if (angel == null || !Float.isFinite(bias)) {
            return;
        }
        VITALS.setBias(angel.m_19879_(), angel.m_20148_(), bias);
    }

    /** R2003：永久移除/退场时清掉这只天使的权柄与异常记录。 */
    public static void clearAngel(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        VITALS.remove(angel.m_19879_(), angel.m_20148_());
        TAMPERS.remove(angel.m_20148_());
    }

    /** R2003：关服或世界切换时清空全部记录。 */
    public static void clearAll() {
        VITALS.clear();
        TAMPERS.clear();
        LOG_AT.clear();
    }

    /** 服务端女仆天使的「存活保护对象」判据（阶段/复活/开场/战斗都算；终局与自收尾不算）。 */
    public static boolean isProtected(Entity entity) {
        if (!(entity instanceof EntityBulletAngel angel)) {
            return false;
        }
        if (entity.m_9236_() == null || entity.m_9236_().f_46443_) {
            return false;
        }
        return !angel.guardRestoreRemovedFlag() && !angel.guardSelfRemovingFlag()
                && !angel.guardDyingFlag() && !angel.guardFarewellFlag()
                && !angel.guardLeavingFlag();
    }

    /** 外部移除守护判据：即使正在播死亡/送别动画，也不允许第三方提前把对象删掉。 */
    public static boolean isRemovalProtected(Entity entity) {
        if (!(entity instanceof EntityBulletAngel angel)) {
            return false;
        }
        if (entity.m_9236_() == null || entity.m_9236_().f_46443_) {
            return false;
        }
        return !angel.guardRestoreRemovedFlag() && !angel.guardSelfRemovingFlag();
    }

    /**
     * R2029：客户端删除包守护——受保护存活天使（或仅被外部伪标记为已移除的天使）的
     * 裸删除包不是原版追踪拆线，拦下它避免客户端实体与九层动画状态机被直接清掉。
     * 原版追踪拆线 / 本模组 resync 走 {@link #beginRemovalPacketBypass()} 放行；
     * 真实区块卸载、换维度与本模组自收尾照常放行。
     */
    public static boolean shouldSuppressRemovalPacket(Entity entity) {
        if (entity == null || isRemovalPacketBypass()) {
            return false;
        }
        if (!(entity instanceof EntityBulletAngel angel)) {
            return false;
        }
        if (angel.m_9236_() == null || angel.m_9236_().f_46443_) {
            return false;
        }
        if (angel.guardRestoreRemovedFlag() || angel.guardSelfRemovingFlag()) {
            return false;
        }
        if (angel.m_213877_()) {
            Entity.RemovalReason reason = angel.m_146911_();
            if (reason == Entity.RemovalReason.CHANGED_DIMENSION) {
                return false;
            }
            if (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK
                    || reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
                return !isGenuineUnload(angel, reason);
            }
            return true;
        }
        return true;
    }

    /** R2029：按网络 id 过滤；实体已从 level lookup 摘除时回查存活登记表。 */
    public static boolean shouldSuppressRemovalId(ServerLevel level, int entityId) {
        if (level == null || isRemovalPacketBypass()) {
            return false;
        }
        Entity entity = level.m_6815_(entityId);
        if (entity != null) {
            return shouldSuppressRemovalPacket(entity);
        }
        EntityBulletAngel tracked = AngelUnwindHeal.trackedById(level, entityId);
        return tracked != null && shouldSuppressRemovalPacket(tracked);
    }

    /** 外部 setHealth：对受保护天使拒绝非法与降血写入，正常治疗维持原行为。 */
    public static boolean blockHealth(LivingEntity entity, float value) {
        if (!(entity instanceof EntityBulletAngel angel) || !isRemovalProtected(angel)
                || isInternalHealthWrite()) {
            return false;
        }
        // R2084：5 秒硬防护窗口内拒绝一切外部写血（含玩家神器/外模直写）。
        if (angel.isCapGuarded()) {
            recordHealthAttack(angel, value);
            noteHealthTamper(angel, "capGuardHealth=" + value, value);
            angel.armCustomHitIFrame("healthWrite");
            logBlocked(angel, "写血", "capGuard=" + value + " current=" + currentForLog(angel));
            return true;
        }
        if (!isDangerousHealthWrite(angel, value)) {
            return false;
        }
        if (isLethalHealthWrite(value) && angel.handlePlayerArtifactLethalWrite()) {
            return true;
        }
        recordHealthAttack(angel, value);
        noteHealthTamper(angel, "setHealth=" + value, value);
        angel.armCustomHitIFrame("healthWrite");
        logBlocked(angel, "写血", "setHealth=" + value + " current=" + currentForLog(angel));
        return true;
    }

    /** 外部直接写血量同步数据：同样拒绝非法/降血写入。 */
    public static boolean blockHealthData(SynchedEntityData data, EntityDataAccessor<?> key,
                                          Object value) {
        if (data == null || key == null || key != healthAccessor()) {
            return false;
        }
        Entity owner = dataOwner(data);
        if (!(owner instanceof EntityBulletAngel angel) || !isRemovalProtected(angel)
                || isInternalHealthWrite()) {
            return false;
        }
        if (!hasSyncedItem(data, key)) {
            // R2007：同步血量项已被摘掉时继续 set 会触发 SynchedEntityData 空指针；先取消，
            // 下一拍由 reconcileVitalCore 重建该项并写回权柄血。
            // R2112：摘除同步血量数据项本身也是外部恶意清理，记为代码级攻击。
            angel.recordCodeAttackReflection(null, null, -1.0F);
            noteExternalCodeTamper(angel, "healthDataMissing", null);
            angel.armCustomHitIFrame("healthData");
            return true;
        }
        if (!(value instanceof Float number)) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
            noteExternalCodeTamper(angel, "healthData=" + value, null);
            angel.armCustomHitIFrame("healthData");
            logBlocked(angel, "写血", "healthData=" + value);
            return true;
        }
        // R2084：5 秒硬防护窗口内拒绝一切外部同步血量写入。
        if (angel.isCapGuarded()) {
            recordHealthAttack(angel, number);
            noteHealthTamper(angel, "capGuardHealthData=" + number, number);
            angel.armCustomHitIFrame("healthData");
            logBlocked(angel, "写血", "capGuardHealthData=" + number
                    + " current=" + currentForLog(angel));
            return true;
        }
        if (!isDangerousHealthWrite(angel, number)) {
            return false;
        }
        if (isLethalHealthWrite(number) && angel.handlePlayerArtifactLethalWrite()) {
            return true;
        }
        recordHealthAttack(angel, number);
        noteHealthTamper(angel, "healthData=" + number, number);
        angel.armCustomHitIFrame("healthData");
        logBlocked(angel, "写血", "healthData=" + number + " current=" + currentForLog(angel));
        return true;
    }

    /**
     * R2024：外部 remove / setRemoved / 直接 callback 的统一守卫。
     * KILLED、DISCARDED、未放行换维度、以及受保护存活天使的「伪卸载」全部拦下；
     * 真正的区块卸载（服务器停机或所在区块已不是 entity-ticking）仍照常放行。
     */
    public static boolean blockRemoval(Entity entity, Entity.RemovalReason reason) {
        if (reason == null || !isRemovalProtected(entity)) {
            return false;
        }
        EntityBulletAngel angel = (EntityBulletAngel) entity;
        if (reason == Entity.RemovalReason.CHANGED_DIMENSION && angel.teleportPermitted()) {
            return false;
        }
        if (reason == Entity.RemovalReason.KILLED
                || reason == Entity.RemovalReason.DISCARDED
                || reason == Entity.RemovalReason.CHANGED_DIMENSION) {
            if (reason != Entity.RemovalReason.CHANGED_DIMENSION
                    && angel.handlePlayerArtifactLethalWrite()) {
                angel.guardClearRemovalReason();
                return true;
            }
            return denyRemoval(angel, reason, reason.toString());
        }
        if (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK
                || reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
            if (isGenuineUnload(angel, reason)) {
                return false;
            }
            return denyRemoval(angel, reason, "伪卸载=" + reason);
        }
        return false;
    }

    /** R2024：真正的区块卸载/换维度放行判据；外模在常载区块里调 setRemoved(UNLOADED_*) 不算。 */
    public static boolean isGenuineUnload(EntityBulletAngel angel, Entity.RemovalReason reason) {
        if (angel == null || reason == null) {
            return false;
        }
        if (angel.guardSelfRemovingFlag() || angel.guardRestoreRemovedFlag()) {
            return true;
        }
        if (reason == Entity.RemovalReason.CHANGED_DIMENSION) {
            return angel.teleportPermitted();
        }
        if (reason != Entity.RemovalReason.UNLOADED_TO_CHUNK
                && reason != Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
            return false;
        }
        if (!(angel.m_9236_() instanceof ServerLevel server)) {
            return true;
        }
        if (isServerStopping(server)) {
            return true;
        }
        Entity.RemovalReason current = angel.m_146911_();
        if (current != null && current != reason) {
            return false;
        }
        return !server.m_183438_(ChunkPos.m_151388_(angel.m_20183_()));
    }

    /** R2024：拦住外模直接反射调用实体管理器 stopTicking / stopTracking 把受保护天使摘出世界。 */
    public static boolean blockStorageDetach(Entity entity) {
        if (!(entity instanceof EntityBulletAngel angel) || !isRemovalProtected(entity)) {
            return false;
        }
        if (angel.guardSelfRemovingFlag() || angel.guardRestoreRemovedFlag()) {
            return false;
        }
        if (!(angel.m_9236_() instanceof ServerLevel server)) {
            return false;
        }
        if (isServerStopping(server)) {
            return false;
        }
        if (!server.m_183438_(ChunkPos.m_151388_(angel.m_20183_()))) {
            return false;
        }
        angel.recordCodeAttackReflection(null, null, -1.0F);
        noteExternalRemovalTamper(angel, "storageDetach");
        angel.armCustomHitIFrame("storageDetach");
        logBlocked(angel, "摘除", "storageDetach");
        return true;
    }

    private static boolean denyRemoval(EntityBulletAngel angel, Entity.RemovalReason reason,
                                       String what) {
        angel.recordCodeAttackReflection(null, null, -1.0F);
        noteExternalRemovalTamper(angel, "remove=" + reason);
        // R2087：代码级攻击拦截也刷新战斗态自定义无敌帧。
        angel.armCustomHitIFrame("remove");
        logBlocked(angel, "移除", what);
        angel.guardClearRemovalReason();
        return true;
    }

    private static boolean isServerStopping(ServerLevel server) {
        return server == null || server.m_7654_() == null || server.m_7654_().m_6982_();
    }

    /** 外部传送：服务端存活天使没有传送放行窗口时，调用方应拦下。 */
    public static boolean blockTeleport(Entity entity, String what) {
        if (!(entity instanceof EntityBulletAngel angel) || !isRemovalProtected(angel)) {
            return false;
        }
        if (angel.teleportPermitted()) {
            return false;
        }
        angel.recordCodeAttackReflection(null, null, -1.0F);
        noteExternalTamper(angel, "teleport=" + what, null);
        angel.armCustomHitIFrame("teleport");
        logBlocked(angel, "传送", what);
        return true;
    }

    /** 供 EntityBulletAngel 的写血入口统一记录/判断。 */
    public static boolean shouldBlockExternalHealthWrite(EntityBulletAngel angel, float value) {
        if (angel == null || !isRemovalProtected(angel) || isInternalHealthWrite()) {
            return false;
        }
        if (angel.isCapGuarded()) {
            recordHealthAttack(angel, value);
            noteHealthTamper(angel, "capGuardHealth=" + value, value);
            angel.armCustomHitIFrame("healthWrite");
            logBlocked(angel, "写血", "capGuard=" + value + " current=" + currentForLog(angel));
            return true;
        }
        if (!isDangerousHealthWrite(angel, value)) {
            return false;
        }
        if (isLethalHealthWrite(value) && angel.handlePlayerArtifactLethalWrite()) {
            return true;
        }
        recordHealthAttack(angel, value);
        noteHealthTamper(angel, "setHealth=" + value, value);
        angel.armCustomHitIFrame("healthWrite");
        logBlocked(angel, "写血", "setHealth=" + value + " current=" + currentForLog(angel));
        return true;
    }

    /** 记录外部强制位移被位置锚点还原（节流）。 */
    public static void logPositionRestore(EntityBulletAngel angel, double x, double y, double z) {
        if (angel != null) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
        }
        noteExternalRemovalTamper(angel, String.format("pos=%.2f,%.2f,%.2f", x, y, z));
        if (angel != null) {
            angel.armCustomHitIFrame("positionRestore");
        }
        logBlocked(angel, "位置还原", String.format("%.2f,%.2f,%.2f", x, y, z));
    }

    /** R2084：记录外部恶意位置写入被直接拦截。 */
    public static void logPositionBlocked(EntityBulletAngel angel, double x, double y, double z) {
        if (angel != null) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
        }
        String what = String.format("pos=%.2f,%.2f,%.2f", x, y, z);
        noteExternalRemovalTamper(angel, what);
        if (angel != null) {
            angel.armCustomHitIFrame("position");
        }
        logBlocked(angel, "位置", what);
    }

    /** R2084：记录外部非有限/极端速度被直接拦截。 */
    public static void logVelocityBlocked(EntityBulletAngel angel, double x, double y, double z) {
        if (angel != null) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
        }
        String what = String.format("vel=%.2f,%.2f,%.2f", x, y, z);
        noteExternalRemovalTamper(angel, what);
        if (angel != null) {
            angel.armCustomHitIFrame("velocity");
        }
        logBlocked(angel, "速度", what);
    }

    /** R2086：记录外部直接 die()/处决被拦下（节流）。 */
    public static void logDeathBlocked(EntityBulletAngel angel, String what) {
        if (angel != null) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
        }
        noteExternalRemovalTamper(angel, "die=" + what);
        if (angel != null) {
            angel.armCustomHitIFrame("die");
        }
        logBlocked(angel, "死亡", "die=" + what);
    }

    /** 记录外部致死字段被看门狗还原（节流）。 */
    public static void logForcedDeathRestore(EntityBulletAngel angel, float restored) {
        noteExternalRemovalTamper(angel, "deathFields");
        if (angel != null) {
            angel.armCustomHitIFrame("deathFields");
        }
        logBlocked(angel, "死亡字段还原", "health=" + restored + " phase="
                + angel.getPhase().index());
    }

    /** R2108：只有非有限/致死级写血才升级为代码级攻击；普通掉血/治疗仍只走被动拦截。 */
    private static void noteHealthTamper(EntityBulletAngel angel, String what, float value) {
        if (!Float.isFinite(value) || value <= 0.0F) {
            noteExternalCodeTamper(angel, what, null);
        } else {
            noteExternalTamper(angel, what, null);
        }
    }

    /** R2003：登记一次外部代码改写/攻击；attacker 可空，随后在战斗阶段排队反击。 */
    public static void noteExternalTamper(EntityBulletAngel angel, String what, Entity attacker) {
        if (angel == null) {
            return;
        }
        TAMPERS.note(angel.m_20148_(), what, attacker);
    }

    /** R2108：登记真正代码级攻击（非有限/负伤害、致死级写血、非有限血量同步值），可触发致死反击。 */
    public static void noteExternalCodeTamper(EntityBulletAngel angel, String what, Entity attacker) {
        if (angel == null) {
            return;
        }
        TAMPERS.noteCodeAttack(angel.m_20148_(), what, attacker);
    }

    /**
     * R2029：记录被动外部偏移（仅血量显示偏移等）——刷新 recentTamper 窗口与原因，
     * 但不排入反击队列，避免每拍因显示偏移对附近 Boss 刷无意义反击。
     */
    public static void notePassiveTamper(EntityBulletAngel angel, String what) {
        if (angel == null) {
            return;
        }
        TAMPERS.notePassive(angel.m_20148_(), what);
    }

    /** R2003：只记录攻击者（普通伤害事件也调用，不单独构成篡改）。 */
    public static void noteAggressor(EntityBulletAngel angel, Entity attacker) {
        if (angel == null) {
            return;
        }
        TAMPERS.noteAggressor(angel.m_20148_(), attacker);
    }

    /** R2109：记录近期极端致死攻击者；只用于归因恶意写血/列表清理，不单独触发反击。 */
    public static void noteExtremeAggressor(EntityBulletAngel angel, Entity attacker) {
        if (angel == null || attacker == null) {
            return;
        }
        TAMPERS.noteExtremeAggressor(angel.m_20148_(), attacker);
    }

    /**
     * R2112：移除/死亡字段/位置与速度还原/存储与登记列表清理类恶意副作用，
     * 单独出现即按代码级攻击排队致死反击（不再要求近期已有极端致死攻击者）。
     */
    public static void noteExternalRemovalTamper(EntityBulletAngel angel, String what) {
        if (angel == null) {
            return;
        }
        noteExternalCodeTamper(angel, what, null);
    }

    /** R2003：近期是否发生过外部代码改写/攻击。 */
    public static boolean recentTamper(EntityBulletAngel angel, long windowNs) {
        return angel != null && TAMPERS.recent(angel.m_20148_(), windowNs);
    }

    /** R2003：是否还有待处理的反击。 */
    public static boolean hasPendingRetaliation(EntityBulletAngel angel) {
        return angel != null && TAMPERS.hasPending(angel.m_20148_());
    }

    /** R2108：待处理项是否来自真正的代码级攻击。 */
    public static boolean hasPendingCodeAttack(EntityBulletAngel angel) {
        return angel != null && TAMPERS.hasPendingCodeAttack(angel.m_20148_());
    }

    /** R2108：待处理代码级攻击的原因（日志用）。 */
    public static String codeAttackReason(EntityBulletAngel angel) {
        return angel == null ? "外部代码攻击" : TAMPERS.codeAttackReason(angel.m_20148_());
    }

    /** R2003：取出待反击的攻击者 UUID 并清除 pending；没有记录返回 null。 */
    public static UUID takePendingRetaliation(EntityBulletAngel angel) {
        return angel == null ? null : TAMPERS.takePending(angel.m_20148_());
    }

    /** R2003：丢弃 pending（0 态不反击，或目标已不存在）。 */
    public static void clearPendingRetaliation(EntityBulletAngel angel) {
        if (angel != null) {
            TAMPERS.clearPending(angel.m_20148_());
        }
    }

    /** R2003：同一只天使对同一目标的反击节流。 */
    public static boolean claimRetaliation(EntityBulletAngel angel, UUID target) {
        if (angel == null || target == null) {
            return false;
        }
        return TAMPERS.claimRetaliation(angel.m_20148_(), target);
    }

    /** R2003：最近一次篡改原因（日志用）。 */
    public static String tamperReason(EntityBulletAngel angel) {
        return angel == null ? "外部代码改写" : TAMPERS.reason(angel.m_20148_());
    }

    /** R2007：同步数据项是否仍在实体表中（外部模块可能直接摘掉血量同步项）。 */
    private static boolean hasSyncedItem(SynchedEntityData data, EntityDataAccessor<?> accessor) {
        if (data == null || accessor == null) {
            return false;
        }
        try {
            it.unimi.dsi.fastutil.ints.Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((com.maidsmart.mixin.SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            return items != null && items.containsKey(accessor.m_135015_());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.hasSyncedItem", ignored);
            return false;
        }
    }

    /**
     * R2007：确保同步血量数据项存在；若已被外部摘掉，用给定血量重建该 DataItem。
     * 返回 false 表示无法重建，调用方只能保留独立权柄血量，绝不能再走 super.setHealth。
     */
    public static boolean ensureHealthData(LivingEntity entity, float value) {
        if (entity == null) {
            return false;
        }
        try {
            Object resolved = healthAccessor();
            if (!(resolved instanceof EntityDataAccessor<?> accessor)) {
                return false;
            }
            SynchedEntityData data = entity.m_20088_();
            if (data == null) {
                return false;
            }
            if (hasSyncedItem(data, accessor)) {
                return true;
            }
            float safe = Float.isFinite(value) ? value : 1.0F;
            @SuppressWarnings("unchecked")
            EntityDataAccessor<Float> raw = (EntityDataAccessor<Float>) accessor;
            beginInternalHealth();
            try {
                data.m_135372_(raw, Float.valueOf(safe));
                // 重建项默认不脏：强制标脏一次，让客户端血条同步回正确值。
                data.m_276349_(raw, Float.valueOf(safe), true);
            } finally {
                endInternalHealth();
            }
            boolean repaired = hasSyncedItem(data, accessor);
            if (repaired) {
                logSyncRepair(entity, safe);
            }
            return repaired;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.ensureHealthData", ignored);
            try {
                Object resolved = healthAccessor();
                return resolved instanceof EntityDataAccessor<?> accessor
                        && hasSyncedItem(entity.m_20088_(), accessor);
            } catch (Throwable ignored2) {
                com.maidsmart.diag.Diag.swallow("AngelGuard.ensureHealthDataVerify", ignored2);
                return false;
            }
        }
    }

    private static void logSyncRepair(LivingEntity entity, float value) {
        if (!(entity instanceof EntityBulletAngel)) {
            return;
        }
        String key = "syncRepair:" + entity.m_19879_();
        long now = System.nanoTime();
        Long prev = LOG_AT.get(key);
        if (prev != null && now - prev < LOG_INTERVAL_NS) {
            return;
        }
        LOG_AT.put(key, now);
        com.maidsmart.tool.PromaidLog.log("天使守护", "同步血量项缺失 → 已重建 id="
                + entity.m_19879_() + " value=" + value);
    }

    /** R2003：读取同步血量原始值（绕过外部 getHealth 返回值改写）。 */
    public static float readRawHealth(LivingEntity entity) {
        if (entity == null) {
            return Float.NaN;
        }
        try {
            Object resolved = healthAccessor();
            if (!(resolved instanceof EntityDataAccessor<?> accessor)) {
                return Float.NaN;
            }
            @SuppressWarnings("rawtypes")
            EntityDataAccessor raw = accessor;
            SynchedEntityData data = entity.m_20088_();
            if (!hasSyncedItem(data, accessor)) {
                return Float.NaN;
            }
            Object value = data.m_135370_(raw);
            return value instanceof Number number ? number.floatValue() : Float.NaN;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.rawHealth", ignored);
            return Float.NaN;
        }
    }

    /** R2003：直接写同步血量原始值（禁疗逐拍兜底/权柄调和）；不经过目标可能被改写的 setter。 */
    public static void writeRawHealth(LivingEntity entity, float value) {
        if (entity == null || !Float.isFinite(value)) {
            return;
        }
        try {
            Object resolved = healthAccessor();
            if (!(resolved instanceof EntityDataAccessor<?> accessor)) {
                return;
            }
            if (!ensureHealthData(entity, value)) {
                return;
            }
            @SuppressWarnings("rawtypes")
            EntityDataAccessor raw = accessor;
            beginInternalHealth();
            try {
                entity.m_20088_().m_135381_(raw, Float.valueOf(value));
            } finally {
                endInternalHealth();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.writeRawHealth", ignored);
        }
    }

    /**
     * R2006：在 getHealth() 服务端分支开头把外部核心模组注入的同步血量偏移归零。
     * <p>这类核心模组常把偏移存进自己的同步浮点访问器，并在 getHealth() 的每个返回点后
     * 追加「返回值 + 偏移」。若偏移持续累积，不仅返回血会被拖到负数，外部字节码改写的
     * isAlive()/isDying() 也会把守护判定带偏。偏移访问器在首次测量到非零偏移后缓存，
     * 之后每次读取血量前直接归零，不改动任何第三方类。
     */
    public static void scrubExternalHealthOffset(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        Object resolved = externalDeltaAccessor;
        if (!(resolved instanceof EntityDataAccessor<?> accessor)) {
            return;
        }
        if (!isRemovalProtected(angel)) {
            return;
        }
        try {
            SynchedEntityData data = angel.m_20088_();
            if (!hasSyncedItem(data, accessor)) {
                return;
            }
            @SuppressWarnings("rawtypes")
            EntityDataAccessor raw = accessor;
            Object value = data.m_135370_(raw);
            if (!(value instanceof Float number)) {
                return;
            }
            if (number == 0.0F && Float.floatToIntBits(number) == 0) {
                return;
            }
            beginInternalHealth();
            try {
                data.m_135381_(raw, Float.valueOf(0.0F));
            } finally {
                endInternalHealth();
            }
            setReturnBias(angel, 0.0F);
            noteExternalTamper(angel, "healthOffset=" + number, null);
            if (number < 0.0F) {
                angel.armCustomHitIFrame("healthOffset");
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.scrubExternalOffset", ignored);
        }
    }

    /**
     * R2006：按实测偏移在天使的非血量同步浮点中识别外部偏移字段（只接受唯一匹配），缓存并归零。
     * 返回是否成功清掉；识别/清理失败时调用方仍可用线性返回偏移兜底。
     */
    public static boolean clearExternalSyncedDelta(EntityBulletAngel angel, float expected) {
        if (angel == null || !Float.isFinite(expected) || Math.abs(expected) <= 0.001F) {
            return false;
        }
        try {
            Object rawHealth = healthAccessor();
            if (!(rawHealth instanceof EntityDataAccessor<?>)) {
                return false;
            }
            SynchedEntityData data = angel.m_20088_();
            Object cached = externalDeltaAccessor;
            if (cached instanceof EntityDataAccessor<?> cachedAccessor && cachedAccessor != rawHealth
                    && clearSyncedFloatIfMatches(data, cachedAccessor, expected)) {
                setReturnBias(angel, 0.0F);
                return true;
            }
            it.unimi.dsi.fastutil.ints.Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((com.maidsmart.mixin.SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            if (items == null) {
                return false;
            }
            EntityDataAccessor<?> match = null;
            int matches = 0;
            for (SynchedEntityData.DataItem<?> item : items.values()) {
                if (item == null || item.m_135396_() == rawHealth) {
                    continue;
                }
                Object value = item.m_135403_();
                if (value instanceof Float number && Float.floatToIntBits(number) != 0
                        && matchesFloat(number, expected)) {
                    match = item.m_135396_();
                    matches++;
                    if (matches > 1) {
                        return false;
                    }
                }
            }
            if (matches != 1 || match == null) {
                return false;
            }
            externalDeltaAccessor = match;
            if (clearSyncedFloatIfMatches(data, match, expected)) {
                setReturnBias(angel, 0.0F);
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.clearExternalDelta", ignored);
            return false;
        }
    }

    private static boolean clearSyncedFloatIfMatches(SynchedEntityData data,
                                                     EntityDataAccessor<?> accessor,
                                                     float expected) {
        try {
            if (!hasSyncedItem(data, accessor)) {
                return false;
            }
            @SuppressWarnings("rawtypes")
            EntityDataAccessor raw = accessor;
            Object value = data.m_135370_(raw);
            if (!(value instanceof Float number) || !matchesFloat(number, expected)) {
                return false;
            }
            beginInternalHealth();
            try {
                data.m_135381_(raw, Float.valueOf(0.0F));
            } finally {
                endInternalHealth();
            }
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.clearSyncedDelta", ignored);
            return false;
        }
    }

    private static boolean matchesFloat(float actual, float expected) {
        float tolerance = Math.max(0.002F, Math.abs(expected) * 1.0E-4F);
        return Math.abs(actual - expected) <= tolerance;
    }

    /**
     * R2003：清理外部代码写入天使同步数据的非有限浮点值（NaN / 正负无穷）。
     * <p>权柄血量与同步血量都独立保存；即便外部把其它同步浮点（如 getHealth 偏移）写成
     * 非有限值，这里统一归零，下一拍再由 {@code reconcileVitalCore} 校准权威返回值。
     */
    public static boolean sanitizeNonFiniteSyncedData(EntityBulletAngel angel) {
        if (angel == null || angel.m_9236_() == null || angel.m_9236_().f_46443_) {
            return false;
        }
        try {
            Object rawHealth = healthAccessor();
            if (!(rawHealth instanceof EntityDataAccessor<?>)) {
                return false;
            }
            SynchedEntityData data = angel.m_20088_();
            it.unimi.dsi.fastutil.ints.Int2ObjectMap<SynchedEntityData.DataItem<?>> items =
                    ((com.maidsmart.mixin.SynchedEntityDataItemsAccessor) (Object) data).promaid$getItemsById();
            if (items == null) {
                return false;
            }
            boolean fixed = false;
            EntityDataAccessor<?> nonFiniteCandidate = null;
            int nonFiniteCount = 0;
            for (SynchedEntityData.DataItem<?> item : items.values()) {
                if (item == null || item.m_135396_() == rawHealth) {
                    continue;
                }
                Object value = item.m_135403_();
                if (value instanceof Float number && !Float.isFinite(number)) {
                    resetSyncedFloat(data, item.m_135396_());
                    fixed = true;
                    nonFiniteCandidate = item.m_135396_();
                    nonFiniteCount++;
                }
            }
            if (nonFiniteCount == 1 && nonFiniteCandidate != null) {
                externalDeltaAccessor = nonFiniteCandidate;
            }
            return fixed;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.sanitizeSynced", ignored);
            return false;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void resetSyncedFloat(SynchedEntityData data, EntityDataAccessor<?> accessor) {
        if (data == null || accessor == null) {
            return;
        }
        try {
            if (!hasSyncedItem(data, accessor)) {
                return;
            }
            data.m_135381_((EntityDataAccessor) accessor, Float.valueOf(0.0F));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelGuard.resetSyncedFloat", ignored);
        }
    }

    /** R2004：把有限写血折算为“本次试图扣掉的血量”，非有限/非正写法按致死反射登记。 */
    private static void recordHealthAttack(EntityBulletAngel angel, float requested) {
        if (angel == null) {
            return;
        }
        if (!Float.isFinite(requested) || requested <= 0.0F) {
            angel.recordCodeAttackReflection(null, null, -1.0F);
            return;
        }
        float current = coreHealth(angel);
        if (Float.isNaN(current) || !Float.isFinite(current) || current <= 0.0F) {
            current = angel.m_21223_();
        }
        float loss = Math.max(0.0F, current - requested);
        if (loss > 0.0F) {
            angel.recordCodeAttackReflection(null, null, loss);
        }
    }

    private static boolean isLethalHealthWrite(float value) {
        return !Float.isFinite(value) || value <= 0.0F;
    }

    private static boolean isDangerousHealthWrite(EntityBulletAngel angel, float value) {
        if (!Float.isFinite(value) || value <= 0.0F) {
            return true;
        }
        float current = coreHealth(angel);
        if (Float.isNaN(current) || !Float.isFinite(current) || current <= 0.0F) {
            current = angel.m_21223_();
        }
        return value < current - 1.0E-4F;
    }

    private static float currentForLog(EntityBulletAngel angel) {
        float core = coreHealth(angel);
        return Float.isNaN(core) ? angel.m_21223_() : core;
    }

    private static void logBlocked(Entity entity, String action, String what) {
        String key = entity.m_19879_() + ":" + action;
        long now = System.nanoTime();
        Long prev = LOG_AT.get(key);
        if (prev != null && now - prev < LOG_INTERVAL_NS) {
            return;
        }
        if (LOG_AT.size() > 512) {
            LOG_AT.clear();
        }
        LOG_AT.put(key, now);
        com.maidsmart.tool.PromaidLog.log("天使守护", "拦下外部" + action + " " + what
                + " id=" + entity.m_19879_());
    }

    public static Object healthAccessor() {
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

    /** 自定义数组权柄表；无 Map/Collection 字段，避免被外部静态容器清洗扫掉。 */
    private static final class VitalTable {
        private Entry[] entries = new Entry[4];
        private int size;

        synchronized Entry entry(int id, UUID uuid) {
            for (int i = 0; i < this.size; i++) {
                Entry entry = this.entries[i];
                if (uuid != null ? uuid.equals(entry.uuid) : entry.id == id) {
                    return entry;
                }
            }
            return null;
        }

        synchronized float effective(int id, UUID uuid) {
            Entry entry = this.entry(id, uuid);
            return entry == null ? Float.NaN : entry.core + entry.bias;
        }

        synchronized float core(int id, UUID uuid) {
            Entry entry = this.entry(id, uuid);
            return entry == null ? Float.NaN : entry.core;
        }

        synchronized float bias(int id, UUID uuid) {
            Entry entry = this.entry(id, uuid);
            return entry == null ? 0.0F : entry.bias;
        }

        synchronized void seed(int id, UUID uuid, float value) {
            if (!Float.isFinite(value) || value < 0.0F) {
                return;
            }
            Entry entry = this.entry(id, uuid);
            if (entry != null) {
                return;
            }
            entry = new Entry(id, uuid);
            entry.core = value;
            this.put(entry);
        }

        synchronized void set(int id, UUID uuid, float value) {
            if (!Float.isFinite(value) || value < 0.0F) {
                return;
            }
            Entry entry = this.entry(id, uuid);
            if (entry == null) {
                entry = new Entry(id, uuid);
                this.put(entry);
            }
            entry.id = id;
            entry.uuid = uuid;
            entry.core = value;
        }

        synchronized void setBias(int id, UUID uuid, float value) {
            if (!Float.isFinite(value)) {
                return;
            }
            Entry entry = this.entry(id, uuid);
            if (entry == null) {
                return;
            }
            entry.bias = value;
        }

        synchronized void remove(int id, UUID uuid) {
            for (int i = 0; i < this.size; i++) {
                Entry entry = this.entries[i];
                if (uuid != null ? uuid.equals(entry.uuid) : entry.id == id) {
                    this.size--;
                    this.entries[i] = this.entries[this.size];
                    this.entries[this.size] = null;
                    return;
                }
            }
        }

        synchronized void clear() {
            for (int i = 0; i < this.size; i++) {
                this.entries[i] = null;
            }
            this.size = 0;
        }

        private void put(Entry entry) {
            if (this.size == this.entries.length) {
                Entry[] grown = new Entry[this.entries.length * 2];
                System.arraycopy(this.entries, 0, grown, 0, this.size);
                this.entries = grown;
            }
            this.entries[this.size++] = entry;
        }

        private static final class Entry {
            private int id;
            private UUID uuid;
            private float core;
            private float bias;

            private Entry(int id, UUID uuid) {
                this.id = id;
                this.uuid = uuid;
            }
        }
    }

    /** 自定义数组异常表；与权柄表同样不放在 Map/Collection 里。 */
    private static final class TamperTable {
        private Entry[] entries = new Entry[4];
        private int size;

        synchronized Entry entry(UUID uuid) {
            if (uuid == null) {
                return null;
            }
            for (int i = 0; i < this.size; i++) {
                Entry entry = this.entries[i];
                if (uuid.equals(entry.uuid)) {
                    return entry;
                }
            }
            return null;
        }

        synchronized void note(UUID uuid, String what, Entity attacker) {
            if (uuid == null) {
                return;
            }
            Entry entry = this.entryOrCreate(uuid);
            long now = System.nanoTime();
            entry.tick = now;
            entry.what = what == null ? "外部代码改写" : what;
            entry.pending = true;
            this.rememberAttacker(entry, attacker, now);
        }

        synchronized void notePassive(UUID uuid, String what) {
            if (uuid == null) {
                return;
            }
            Entry entry = this.entryOrCreate(uuid);
            entry.tick = System.nanoTime();
            entry.what = what == null ? "外部代码改写" : what;
        }

        synchronized void noteAggressor(UUID uuid, Entity attacker) {
            if (uuid == null || attacker == null
                    || attacker instanceof net.minecraft.world.entity.player.Player) {
                return;
            }
            Entry entry = this.entryOrCreate(uuid);
            this.rememberAttacker(entry, attacker, System.nanoTime());
        }

        synchronized void noteExtremeAggressor(UUID uuid, Entity attacker) {
            if (uuid == null || attacker == null
                    || attacker instanceof net.minecraft.world.entity.player.Player) {
                return;
            }
            Entry entry = this.entryOrCreate(uuid);
            long now = System.nanoTime();
            entry.lethalAttacker = attacker.m_20148_();
            entry.lethalAttackerAt = now;
            this.rememberAttacker(entry, attacker, now);
        }

        synchronized boolean hasRecentLethalAttacker(UUID uuid) {
            Entry entry = this.entry(uuid);
            if (entry == null || entry.lethalAttacker == null) {
                return false;
            }
            long age = System.nanoTime() - entry.lethalAttackerAt;
            return age >= 0L && age <= LETHAL_ATTACKER_WINDOW_NS;
        }

        private void rememberAttacker(Entry entry, Entity attacker, long now) {
            if (attacker == null || attacker instanceof net.minecraft.world.entity.player.Player) {
                return;
            }
            entry.attacker = attacker.m_20148_();
            entry.attackerAt = now;
        }

        synchronized boolean recent(UUID uuid, long windowNs) {
            Entry entry = this.entry(uuid);
            if (entry == null || entry.tick <= 0L) {
                return false;
            }
            long age = System.nanoTime() - entry.tick;
            return age >= 0L && age <= (windowNs > 0L ? windowNs : TAMPER_WINDOW_NS);
        }

        synchronized void noteCodeAttack(UUID uuid, String what, Entity attacker) {
            if (uuid == null) {
                return;
            }
            Entry entry = this.entryOrCreate(uuid);
            long now = System.nanoTime();
            entry.tick = now;
            entry.what = what == null ? "外部代码攻击" : what;
            entry.codeReason = entry.what;
            entry.codeAttack = true;
            entry.pending = true;
            UUID direct = null;
            if (attacker != null && !(attacker instanceof net.minecraft.world.entity.player.Player)) {
                direct = attacker.m_20148_();
            } else if (entry.lethalAttacker != null
                    && now - entry.lethalAttackerAt >= 0L
                    && now - entry.lethalAttackerAt <= LETHAL_ATTACKER_WINDOW_NS) {
                // R2109：无直接攻击者的致死写血/恶意列表清理，优先回填 6 秒内的极端致死攻击者。
                direct = entry.lethalAttacker;
                entry.codeReason = entry.what + " 归因=近期极端致死攻击";
            } else if (entry.attacker != null
                    && now - entry.attackerAt >= 0L
                    && now - entry.attackerAt <= AGGRESSOR_WINDOW_NS) {
                // R2112：恶意副作用单独出现、没有直接攻击者时，回填 6 秒内最近的非玩家攻击者。
                // 纯有限伤害不会进入代码级分支，所以不会借这条去处决普通 Boss。
                direct = entry.attacker;
                entry.codeReason = entry.what + " 归因=近期攻击者";
            }
            this.rememberAttacker(entry, attacker, now);
            if (direct != null) {
                entry.codeAttacker = direct;
                entry.codeAttackerAt = now;
            }
        }

        synchronized boolean hasPending(UUID uuid) {
            Entry entry = this.entry(uuid);
            return entry != null && entry.pending;
        }

        synchronized boolean hasPendingCodeAttack(UUID uuid) {
            Entry entry = this.entry(uuid);
            return entry != null && entry.pending && entry.codeAttack;
        }

        synchronized String codeAttackReason(UUID uuid) {
            Entry entry = this.entry(uuid);
            if (entry == null) {
                return "外部代码攻击";
            }
            return entry.codeReason != null ? entry.codeReason
                    : (entry.what != null ? entry.what : "外部代码攻击");
        }

        synchronized UUID takePending(UUID uuid) {
            Entry entry = this.entry(uuid);
            if (entry == null || !entry.pending) {
                return null;
            }
            boolean wasCode = entry.codeAttack;
            entry.pending = false;
            entry.codeAttack = false;
            entry.codeReason = null;
            if (wasCode) {
                UUID codeAttacker = entry.codeAttacker;
                long codeAt = entry.codeAttackerAt;
                entry.codeAttacker = null;
                long now = System.nanoTime();
                if (codeAttacker != null && now - codeAt <= AGGRESSOR_WINDOW_NS) {
                    return codeAttacker;
                }
                // R2112：代码级副作用本身已经成立，缺少直接攻击者时回退 6 秒内最近攻击者。
                if (entry.attacker != null && now - entry.attackerAt <= AGGRESSOR_WINDOW_NS) {
                    return entry.attacker;
                }
                return null;
            }
            if (entry.attacker != null
                    && System.nanoTime() - entry.attackerAt <= AGGRESSOR_WINDOW_NS) {
                return entry.attacker;
            }
            return null;
        }

        synchronized void clearPending(UUID uuid) {
            Entry entry = this.entry(uuid);
            if (entry != null) {
                entry.pending = false;
                entry.codeAttack = false;
                entry.codeReason = null;
                entry.codeAttacker = null;
            }
        }

        synchronized boolean claimRetaliation(UUID uuid, UUID target) {
            Entry entry = this.entry(uuid);
            if (entry == null || target == null) {
                return false;
            }
            long now = System.nanoTime();
            int free = -1;
            int oldest = 0;
            long oldestAt = Long.MAX_VALUE;
            for (int i = 0; i < entry.retaliateTargets.length; i++) {
                UUID known = entry.retaliateTargets[i];
                long at = entry.retaliateAt[i];
                if (target.equals(known)) {
                    if (now - at <= RETALIATE_INTERVAL_NS) {
                        return false;
                    }
                    entry.retaliateAt[i] = now;
                    entry.lastRetaliateAt = now;
                    return true;
                }
                if (known == null) {
                    if (free < 0) {
                        free = i;
                    }
                } else if (at < oldestAt) {
                    oldestAt = at;
                    oldest = i;
                }
            }
            int slot = free >= 0 ? free : oldest;
            entry.retaliateTargets[slot] = target;
            entry.retaliateAt[slot] = now;
            entry.lastRetaliateAt = now;
            return true;
        }

        synchronized String reason(UUID uuid) {
            Entry entry = this.entry(uuid);
            return entry == null || entry.what == null ? "外部代码改写" : entry.what;
        }

        synchronized void remove(UUID uuid) {
            if (uuid == null) {
                return;
            }
            for (int i = 0; i < this.size; i++) {
                Entry entry = this.entries[i];
                if (uuid.equals(entry.uuid)) {
                    this.size--;
                    this.entries[i] = this.entries[this.size];
                    this.entries[this.size] = null;
                    return;
                }
            }
        }

        synchronized void clear() {
            for (int i = 0; i < this.size; i++) {
                this.entries[i] = null;
            }
            this.size = 0;
        }

        private Entry entryOrCreate(UUID uuid) {
            Entry entry = this.entry(uuid);
            if (entry != null) {
                return entry;
            }
            if (this.size >= 64) {
                int oldest = 0;
                long oldestAt = Long.MAX_VALUE;
                for (int i = 0; i < this.size; i++) {
                    long at = this.entries[i].lastRetaliateAt;
                    if (at < oldestAt) {
                        oldestAt = at;
                        oldest = i;
                    }
                }
                this.size--;
                this.entries[oldest] = this.entries[this.size];
                this.entries[this.size] = null;
            }
            entry = new Entry(uuid);
            if (this.size == this.entries.length) {
                Entry[] grown = new Entry[this.entries.length * 2];
                System.arraycopy(this.entries, 0, grown, 0, this.size);
                this.entries = grown;
            }
            this.entries[this.size++] = entry;
            return entry;
        }

        private static final class Entry {
            private final UUID uuid;
            private long tick;
            private String what;
            private boolean pending;
            private boolean codeAttack;
            private String codeReason;
            private UUID codeAttacker;
            private long codeAttackerAt;
            private UUID attacker;
            private long attackerAt;
            private UUID lethalAttacker;
            private long lethalAttackerAt;
            private final UUID[] retaliateTargets = new UUID[4];
            private final long[] retaliateAt = new long[4];
            private long lastRetaliateAt;

            private Entry(UUID uuid) {
                this.uuid = uuid;
            }
        }
    }
}
