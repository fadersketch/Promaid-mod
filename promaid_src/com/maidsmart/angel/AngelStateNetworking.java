package com.maidsmart.angel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * R1342b：天使的相位 / 演出状态同步（S2C）。
 *
 * <p>不走 {@code SynchedEntityData}：1.21 的同步槽号是整条 {@code 女仆基类} 继承树共用一套计数器，
 * 往女仆树上加两个槽会和整合包里别的模组抢号（{@code Duplicate id value}）；挂到 {@code 女仆基类}
 * 名下又会让所有普通女仆的槽位表多出两格空位（{@code has not defined synched data value}）。
 * 所以状态改成一条独立的小包：服务端每 20 拍推一次，客户端按实体 id 缓存。
 *
 * <p>R1345：状态从「是否复活」扩成一个小枚举：0 常态 / 1 复活 / 2 开场 / 3 退场 / 4 送别。
 * 客户端的动画与 HUD 都只读这一份缓存。
 */
public final class AngelStateNetworking {

    /** R1776：状态包去掉 genesis 位，协议版本 1 → 2（旧客户端必须一起更新）。 */
    private static final String PROTOCOL = "2";

    public static final int STATE_NONE = 0;
    public static final int STATE_REVIVING = 1;
    public static final int STATE_INTRO = 2;
    public static final int STATE_DYING = 3;
    /** R1419：玩家主动送别（鞠躬、说话、粒子消失；不算死亡） */
    public static final int STATE_FAREWELL = 4;

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "angel_state"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    /** 客户端缓存：实体 id → 相位序号 */
    private static final Map<Integer, Integer> CLIENT_PHASE = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_STATE = new ConcurrentHashMap<>();
    /** R1731：演出态首次出现的时刻（毫秒）——只在值变化时刷新，服务端卡死时客户端按上限自行解除 */
    private static final Map<Integer, Long> CLIENT_STATE_SEEN = new ConcurrentHashMap<>();
    /** R1731：演出态看门狗上限——复活 12 秒 / 亮相 10 秒 / 倒地 20 秒 / 送别 8 秒
     *  （正常演出时长 8 秒 / 3 秒 / 5.4 秒 / 2.5 秒，留足余量） */
    public static final long SHOW_REVIVING_MAX_MS = 12000L;
    public static final long SHOW_INTRO_MAX_MS = 10000L;
    public static final long SHOW_DYING_MAX_MS = 20000L;
    public static final long SHOW_FAREWELL_MAX_MS = 8000L;
    /** R1463：客户端缓存：实体 id → 复活剩余刻（BGM 提前淡出原版音乐） */
    private static final Map<Integer, Integer> CLIENT_REVIVE_TICKS = new ConcurrentHashMap<>();
    /** R1512：是否玩家挑战（红色描边只认这一档；被怪触发是白描边） */
    private static final Map<Integer, Boolean> CLIENT_DUEL = new ConcurrentHashMap<>();
    /** R1663：动作重建序号（传送后客户端整体复位动画用） */
    private static final Map<Integer, Integer> CLIENT_ANIM_RESET = new ConcurrentHashMap<>();
    /** R1514：浮游炮红外弹道线——有目标且百器共鸣段时，服务端随包下发瞄准点 */
    private static final Map<Integer, Boolean> CLIENT_LASER = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> CLIENT_LASER_POS = new ConcurrentHashMap<>();
    /** R1523：切磋领域中心（客户端画球面用）。 */
    private static final java.util.Map<Integer, int[]> CLIENT_DOMAIN =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1586：领域数据最后一次刷新的时刻——关领域的包漏收时，客户端 3 秒后自己丢掉，
     * 不再一直画着旧位置的球（否则她走开时看起来就像「跑出了领域」）。 */
    private static final java.util.Map<Integer, Long> CLIENT_DOMAIN_SEEN =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1707：安全区 / 雨水圈中心（x,y,z,半径）——客户端把它们登记成「满亮体积」。 */
    private static final java.util.Map<Integer, double[][]> CLIENT_ZONES =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Integer, Long> CLIENT_ZONES_SEEN =
            new java.util.concurrent.ConcurrentHashMap<>();


    /** R1765：战斗冷却剩余刻（客户端画冷却条）。 */
    private static final Map<Integer, Integer> CLIENT_REST =
            new ConcurrentHashMap<>();
    /** R1766：第 9 段扣血链数据 + 安全区状态（耐久 / 刷新倒计时）。 */
    private static final Map<Integer, Integer> CLIENT_UNITY =
            new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> CLIENT_ZONE_STATUS =
            new ConcurrentHashMap<>();

    private AngelStateNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, StatePacket.class,
                StatePacket::encode, StatePacket::decode, StatePacket::handle);
    }

    /** 服务端推给所有正在跟踪她的玩家 */
    public static void send(EntityBulletAngel angel) {
        if (angel.m_9236_().f_46443_) {
            return;
        }
        net.minecraft.world.entity.LivingEntity aim = angel.m_5448_();
        boolean laser = aim != null && aim.m_6084_() && !aim.m_213877_()
                && angel.getPhase().combat()
                && angel.getPhase().index() >= AngelRules.HALO_PHASE
                && !angel.isReviving() && !angel.isDying()
                && !angel.isIntro() && !angel.isFarewell();
        int ax = 0;
        int ay = 0;
        int az = 0;
        if (laser) {
            // 1/16 格定点，varint 编码——浮点编解码在 SRG 里名字不同，定点更稳
            ax = (int) Math.round(aim.m_20185_() * 16.0D);
            ay = (int) Math.round((aim.m_20186_() + aim.m_20206_() * 0.55D) * 16.0D);
            az = (int) Math.round(aim.m_20189_() * 16.0D);
        }
        boolean domain = angel.hasDomain();
        int dx = 0;
        int dy = 0;
        int dz = 0;
        int dr = 0;
        if (domain) {
            dx = (int) Math.round(angel.domainCenterX() * 16.0D);
            dy = (int) Math.round(angel.domainCenterY() * 16.0D);
            dz = (int) Math.round(angel.domainCenterZ() * 16.0D);
            dr = (int) Math.round(angel.domainRadius() * 16.0D);
        }
        // R1707：安全区 / 雨水圈的中心一起带下去——客户端按这些中心给区域粒子打满亮
        java.util.List<double[]> areas = AngelRules.glowAreaCenters(angel);
        int[] zoneData = new int[areas.size() * 4];
        for (int i = 0; i < areas.size(); i++) {
            double[] a = areas.get(i);
            zoneData[i * 4] = (int) Math.round(a[1] * 16.0D);
            zoneData[i * 4 + 1] = (int) Math.round(a[2] * 16.0D);
            zoneData[i * 4 + 2] = (int) Math.round(a[3] * 16.0D);
            zoneData[i * 4 + 3] = (int) Math.round((a[0] == 1.0D
                    ? AngelRules.rainGlowRadius() : AngelRules.zoneGlowRadius()) * 16.0D);
        }
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> angel),
                new StatePacket(angel.m_19879_(), angel.serverPhaseIndex(), angel.serverState(),
                        angel.serverReviveTicks(), angel.isPlayerDuel(),
                        laser, ax, ay, az, domain, dx, dy, dz, dr, angel.animResetSeq(),
                        areas.size(), zoneData, angel.serverRestTicks(),
                        angel.serverUnityData(), AngelRules.zoneStatusData(angel)));
    }

    /** R1514：客户端是否该画红外弹道线。 */
    public static boolean laserOf(int entityId) {
        return CLIENT_LASER.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R1514：客户端读瞄准点（1/16 格定点还原）；没有则 null。 */
    public static net.minecraft.world.phys.Vec3 laserTargetOf(int entityId) {
        int[] p = CLIENT_LASER_POS.get(entityId);
        if (p == null) {
            return null;
        }
        return new net.minecraft.world.phys.Vec3(p[0] / 16.0D, p[1] / 16.0D, p[2] / 16.0D);
    }

    /** R1512：这只天使当前是不是玩家挑战（客户端描边颜色用）。 */
    public static boolean duelOf(int entityId) {
        return CLIENT_DUEL.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R1663：客户端读动作重建序号（传送后复位动画）。 */
    public static int animResetOf(int entityId, int fallback) {
        return CLIENT_ANIM_RESET.getOrDefault(entityId, fallback);
    }

    public static int phaseOf(int entityId, int fallback) {
        return CLIENT_PHASE.getOrDefault(entityId, fallback);
    }

    /** R1463：复活剩余刻（0 = 没在复活 / 还没收到包）。 */
    public static int reviveTicksOf(int entityId, int fallback) {
        return CLIENT_REVIVE_TICKS.getOrDefault(entityId, fallback);
    }

    /** R1765：战斗冷却剩余刻（0 = 没在冷却）。 */
    public static int restTicksOf(int entityId) {
        return CLIENT_REST.getOrDefault(entityId, 0);
    }

    /** R1766：第 9 段扣血链数据（0 = 没在链上）。 */
    public static int unityDataOf(int entityId) {
        return CLIENT_UNITY.getOrDefault(entityId, 0);
    }

    /** R1766：安全区状态（[0]=刷新倒计时拍数，其后每圈剩余耐久；null = 没有）。 */
    public static int[] zoneStatusOf(int entityId) {
        return CLIENT_ZONE_STATUS.get(entityId);
    }




    public static int stateOf(int entityId) {
        return CLIENT_STATE.getOrDefault(entityId, STATE_NONE);
    }

    public static boolean revivingOf(int entityId, boolean fallback) {
        // R1731：复活态超时（12 秒）→ 客户端自行解除，不再永远 LOOP
        return showPlaying(entityId, STATE_REVIVING, SHOW_REVIVING_MAX_MS);
    }

    /** R1731：该演出态是否已超时（服务端卡死 / 状态包滞留）——客户端读状态时自行解除 */
    public static boolean stateExpired(int entityId, long maxMs) {
        Long seen = CLIENT_STATE_SEEN.get(entityId);
        return seen != null && System.currentTimeMillis() - seen > maxMs;
    }

    /** R1731：演出态是否在播——超时的演出态客户端一律视为已结束 */
    public static boolean showPlaying(int entityId, int state, long maxMs) {
        return stateOf(entityId) == state && !stateExpired(entityId, maxMs);
    }

    private static void apply(int entityId, int phase, int state, int reviveTicks, boolean duel,
                              boolean laser, int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus) {
        if (CLIENT_PHASE.size() > 1024) {
            CLIENT_PHASE.clear();
            CLIENT_STATE.clear();
            CLIENT_STATE_SEEN.clear();
            CLIENT_REVIVE_TICKS.clear();
            CLIENT_DUEL.clear();
            CLIENT_ANIM_RESET.clear();
            CLIENT_LASER.clear();
            CLIENT_LASER_POS.clear();
            CLIENT_DOMAIN.clear();
            CLIENT_DOMAIN_SEEN.clear();
            CLIENT_ZONES.clear();
            CLIENT_ZONES_SEEN.clear();
            CLIENT_REST.clear();
            CLIENT_UNITY.clear();
            CLIENT_ZONE_STATUS.clear();
        }
        CLIENT_PHASE.put(entityId, phase);
        // R1731：只在值变化时刷新首次出现时刻——服务端每 20 拍重发同一个值时计时不会被
        // 重置，卡死的演出态就能被客户端按上限解除（同女仆姿势每帧重算的兜底口径）
        Integer prevState = CLIENT_STATE.put(entityId, state);
        if (prevState == null || prevState != state) {
            CLIENT_STATE_SEEN.put(entityId, System.currentTimeMillis());
        }
        CLIENT_REVIVE_TICKS.put(entityId, reviveTicks);
        CLIENT_DUEL.put(entityId, duel);
        CLIENT_ANIM_RESET.put(entityId, animReset);
        CLIENT_LASER.put(entityId, laser);
        if (laser) {
            CLIENT_LASER_POS.put(entityId, new int[] {ax, ay, az});
        } else {
            CLIENT_LASER_POS.remove(entityId);
        }
        if (domain) {
            CLIENT_DOMAIN.put(entityId, new int[] {dx, dy, dz, dr});
            CLIENT_DOMAIN_SEEN.put(entityId, System.currentTimeMillis());
        } else {
            CLIENT_DOMAIN.remove(entityId);
            CLIENT_DOMAIN_SEEN.remove(entityId);
        }
        // R1707：区域中心——0 条就当场摘掉，不留旧位置继续发光
        if (zoneCount > 0 && zoneData != null && zoneData.length >= zoneCount * 4) {
            double[][] zones = new double[zoneCount][];
            for (int i = 0; i < zoneCount; i++) {
                zones[i] = new double[] {zoneData[i * 4] / 16.0D, zoneData[i * 4 + 1] / 16.0D,
                        zoneData[i * 4 + 2] / 16.0D, zoneData[i * 4 + 3] / 16.0D};
            }
            CLIENT_ZONES.put(entityId, zones);
            CLIENT_ZONES_SEEN.put(entityId, System.currentTimeMillis());
        } else {
            CLIENT_ZONES.remove(entityId);
            CLIENT_ZONES_SEEN.remove(entityId);
        }
        CLIENT_REST.put(entityId, restTicks);
        CLIENT_UNITY.put(entityId, unityData);
        if (zoneStatus != null && zoneStatus.length > 0) {
            CLIENT_ZONE_STATUS.put(entityId, zoneStatus);
        } else {
            CLIENT_ZONE_STATUS.remove(entityId);
        }
    }

    /** R1707：客户端读安全区 / 雨水圈中心（x,y,z,半径）；过期 3 秒或没有都返回 null。 */
    public static double[][] glowAreasOf(int entityId) {
        double[][] zones = CLIENT_ZONES.get(entityId);
        Long seen = CLIENT_ZONES_SEEN.get(entityId);
        if (zones == null || seen == null || System.currentTimeMillis() - seen > 3000L) {
            CLIENT_ZONES.remove(entityId);
            CLIENT_ZONES_SEEN.remove(entityId);
            return null;
        }
        return zones;
    }

    /** R1523：客户端读领域（x, y, z, 半径），没有返回 null。 */
    public static double[] domainOf(int entityId) {
        int[] p = CLIENT_DOMAIN.get(entityId);
        Long seen = CLIENT_DOMAIN_SEEN.get(entityId);
        // R1586：3 秒没刷新 = 这一场已经收了（或关领域的包漏了）——别画幽灵领域
        if (p == null || seen == null || System.currentTimeMillis() - seen > 3000L) {
            CLIENT_DOMAIN.remove(entityId);
            CLIENT_DOMAIN_SEEN.remove(entityId);
            return null;
        }
        return new double[] {p[0] / 16.0D, p[1] / 16.0D, p[2] / 16.0D, p[3] / 16.0D};
    }

    /**
     * S2C：相位 + 状态枚举 + 复活剩余刻 + 是否玩家挑战 + 红外瞄准点 + 动作重建序号
     * + R1707 安全区 / 雨水圈中心（每条 4 个定点：x、y、z、半径）。
     */
    public record StatePacket(int id, int phase, int state, int reviveTicks, boolean duel,
                              boolean laser, int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus) {

        public static void encode(StatePacket pkt, FriendlyByteBuf buf) {
            buf.writeInt(pkt.id);
            buf.writeByte(pkt.phase);
            buf.writeByte(pkt.state);
            buf.m_130130_(pkt.reviveTicks);
            buf.writeBoolean(pkt.duel);
            buf.writeBoolean(pkt.laser);
            buf.m_130130_(pkt.ax);
            buf.m_130130_(pkt.ay);
            buf.m_130130_(pkt.az);
            buf.writeBoolean(pkt.domain);
            buf.m_130130_(pkt.dx);
            buf.m_130130_(pkt.dy);
            buf.m_130130_(pkt.dz);
            buf.m_130130_(pkt.dr);
            buf.m_130130_(pkt.animReset);
            buf.writeByte(pkt.zoneCount);
            for (int i = 0; i < pkt.zoneCount * 4; i++) {
                buf.m_130130_(i < pkt.zoneData.length ? pkt.zoneData[i] : 0);
            }
            buf.m_130130_(pkt.restTicks);
            buf.m_130130_(pkt.unityData);
            buf.m_130130_(pkt.zoneStatus == null ? 0 : pkt.zoneStatus.length);
            if (pkt.zoneStatus != null) {
                for (int v : pkt.zoneStatus) {
                    buf.m_130130_(v);
                }
            }
        }

        public static StatePacket decode(FriendlyByteBuf buf) {
            int id = buf.readInt();
            int phase = buf.readUnsignedByte();
            int state = buf.readUnsignedByte();
            int reviveTicks = buf.m_130242_();
            boolean duel = buf.readBoolean();
            boolean laser = buf.readBoolean();
            int ax = buf.m_130242_();
            int ay = buf.m_130242_();
            int az = buf.m_130242_();
            boolean domain = buf.readBoolean();
            int dx = buf.m_130242_();
            int dy = buf.m_130242_();
            int dz = buf.m_130242_();
            int dr = buf.m_130242_();
            int animReset = buf.m_130242_();
            int zoneCount = buf.readUnsignedByte();
            int[] zoneData = new int[zoneCount * 4];
            for (int i = 0; i < zoneData.length; i++) {
                zoneData[i] = buf.m_130242_();
            }
            int restTicks = buf.m_130242_();
            int unityData = buf.m_130242_();
            int statusLen = buf.m_130242_();
            int[] zoneStatus = new int[statusLen];
            for (int i = 0; i < statusLen; i++) {
                zoneStatus[i] = buf.m_130242_();
            }
            return new StatePacket(id, phase, state, reviveTicks, duel, laser,
                    ax, ay, az, domain, dx, dy, dz, dr, animReset, zoneCount, zoneData,
                    restTicks, unityData, zoneStatus);
        }

        public static void handle(StatePacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> apply(pkt.id, pkt.phase, pkt.state, pkt.reviveTicks,
                    pkt.duel, pkt.laser, pkt.ax, pkt.ay, pkt.az,
                    pkt.domain, pkt.dx, pkt.dy, pkt.dz, pkt.dr, pkt.animReset,
                    pkt.zoneCount, pkt.zoneData, pkt.restTicks,
                    pkt.unityData, pkt.zoneStatus));
            ctx.setPacketHandled(true);
        }
    }
}
