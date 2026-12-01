package com.maidsmart.angel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * R1342b：天使的相位 / 演出状态同步（S2C，NeoForge 镜像）。
 *
 * <p>不走 {@code SynchedEntityData}：同步槽号是整条 {@code 女仆基类} 继承树共用一套计数器，
 * 加两个槽会和整合包里别的模组抢号；挂到 {@code 女仆基类} 名下又会让普通女仆的槽位表多出空位。
 * 改成独立小包：服务端每 20 拍推一次，客户端按实体 id 缓存，不碰任何客户端类。
 *
 * <p>R1345：状态从「是否复活」扩成 0 常态 / 1 复活 / 2 开场 / 3 退场 / 4 送别，动画与 HUD 共用这份缓存。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class AngelStateNetworking {

    public static final int STATE_NONE = 0;
    public static final int STATE_REVIVING = 1;
    public static final int STATE_INTRO = 2;
    public static final int STATE_DYING = 3;
    /** R1419：玩家主动送别（鞠躬、说话、粒子消失；不算死亡） */
    public static final int STATE_FAREWELL = 4;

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
    /** R1463：复活剩余刻（BGM 提前淡出原版音乐） */
    private static final Map<Integer, Integer> CLIENT_REVIVE_TICKS = new ConcurrentHashMap<>();
    /** R1494：龙卷风锚点——同样走小包，不再占用同步数据槽位（1.21.1 会撞号） */
    private static final Map<Integer, net.minecraft.core.BlockPos> CLIENT_TORNADO =
            new ConcurrentHashMap<>();
    /** R1512：是否玩家挑战（红色描边只认这一档；被怪触发是白描边） */
    private static final Map<Integer, Boolean> CLIENT_DUEL = new ConcurrentHashMap<>();
    /** R1663：动作重建序号（传送后客户端整体复位动画用） */
    private static final Map<Integer, Integer> CLIENT_ANIM_RESET = new ConcurrentHashMap<>();
    /** R1514：浮游炮红外弹道线——有目标且百器共鸣段时，服务端随包下发瞄准点 */
    private static final Map<Integer, Boolean> CLIENT_LASER = new ConcurrentHashMap<>();
    /** R1774：喂食动作——客户端播 use_mainhand:eat（蛋糕不可食用时也成立）。 */
    private static final Map<Integer, Boolean> CLIENT_FEEDING = new ConcurrentHashMap<>();
    /** R1779：这一口在副手——客户端据此播 use_offhand:eat（否则 use_mainhand:eat）。 */
    private static final Map<Integer, Boolean> CLIENT_FEEDING_OFFHAND = new ConcurrentHashMap<>();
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

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        // R1776：状态包去掉 genesis 位，协议版本 1 → 2；R1779：新增喂食手别，2 → 3。
        event.registrar("3").playToClient(StatePacket.TYPE,
                StreamCodec.ofMember(StatePacket::encode, StatePacket::decode),
                StatePacket::handle);
    }

    /** 服务端推给所有正在跟踪她的玩家 */
    public static void send(EntityBulletAngel angel) {
        if (angel.level().isClientSide()) {
            return;
        }
        net.minecraft.world.entity.LivingEntity aim = angel.getTarget();
        boolean laser = aim != null && aim.isAlive() && !aim.isRemoved()
                && angel.getPhase().combat()
                && angel.getPhase().index() >= AngelRules.HALO_PHASE
                && !angel.isReviving() && !angel.isDying()
                && !angel.isIntro() && !angel.isFarewell();
        int ax = 0;
        int ay = 0;
        int az = 0;
        if (laser) {
            // 1/16 格定点，varint 编码——浮点编解码在 SRG 里名字不同，定点更稳
            ax = (int) Math.round(aim.getX() * 16.0D);
            ay = (int) Math.round((aim.getY() + aim.getBbHeight() * 0.55D) * 16.0D);
            az = (int) Math.round(aim.getZ() * 16.0D);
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
        PacketDistributor.sendToPlayersTrackingEntity(angel,
                new StatePacket(angel.getId(), angel.serverPhaseIndex(), angel.serverState(),
                        angel.serverReviveTicks(), angel.serverTornadoPos(),
                        angel.isPlayerDuel(), laser,
                        angel.isFeedingBite(), angel.isFeedingOffhand(), ax, ay, az,
                        domain, dx, dy, dz, dr, angel.animResetSeq(),
                        areas.size(), zoneData, angel.serverRestTicks(),
                        angel.serverUnityData(), AngelRules.zoneStatusData(angel)));
    }

    /** R1514：客户端是否该画红外弹道线。 */
    public static boolean laserOf(int entityId) {
        return CLIENT_LASER.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R1774：客户端是否该播喂食动作（服务端喂食链路 40 拍内置真）。 */
    public static boolean feedingOf(int entityId) {
        return CLIENT_FEEDING.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R1779：客户端这一口是否在副手（配合 feedingOf 选 eat clip）。 */
    public static boolean feedingOffhandOf(int entityId) {
        return CLIENT_FEEDING_OFFHAND.getOrDefault(entityId, Boolean.FALSE);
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

    /** R1494：客户端读龙卷风锚点（ZERO = 没有龙卷风）。 */
    public static net.minecraft.core.BlockPos tornadoOf(int entityId) {
        return CLIENT_TORNADO.getOrDefault(entityId, net.minecraft.core.BlockPos.ZERO);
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

    /** R1663：客户端读动作重建序号（传送后复位动画）。 */
    public static int animResetOf(int entityId, int fallback) {
        return CLIENT_ANIM_RESET.getOrDefault(entityId, fallback);
    }

    private static void apply(int entityId, int phase, int state, int reviveTicks,
                              net.minecraft.core.BlockPos tornado, boolean duel,
                              boolean laser, boolean feeding, boolean feedingOffhand,
                              int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus) {
        if (CLIENT_PHASE.size() > 1024) {
            CLIENT_PHASE.clear();
            CLIENT_STATE.clear();
            CLIENT_STATE_SEEN.clear();
            CLIENT_REVIVE_TICKS.clear();
            CLIENT_TORNADO.clear();
            CLIENT_DUEL.clear();
            CLIENT_ANIM_RESET.clear();
            CLIENT_LASER.clear();
            CLIENT_LASER_POS.clear();
            CLIENT_FEEDING.clear();
            CLIENT_FEEDING_OFFHAND.clear();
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
        CLIENT_TORNADO.put(entityId, tornado);
        CLIENT_DUEL.put(entityId, duel);
        CLIENT_ANIM_RESET.put(entityId, animReset);
        CLIENT_LASER.put(entityId, laser);
        CLIENT_FEEDING.put(entityId, feeding);
        CLIENT_FEEDING_OFFHAND.put(entityId, feedingOffhand);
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
     * S2C：相位 + 状态枚举 + 复活剩余刻 + 龙卷风锚点 + 是否玩家挑战 + 红外瞄准点
     * + 动作重建序号 + R1707 安全区 / 雨水圈中心（每条 4 个定点：x、y、z、半径）。
     */
    public record StatePacket(int entityId, int phase, int state, int reviveTicks,
                              net.minecraft.core.BlockPos tornado, boolean duel,
                              boolean laser, boolean feeding, boolean feedingOffhand,
                              int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus)
            implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<StatePacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_state"));

        public void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(this.entityId);
            buf.writeByte(this.phase);
            buf.writeByte(this.state);
            buf.writeVarInt(this.reviveTicks);
            buf.writeBlockPos(this.tornado);
            buf.writeBoolean(this.duel);
            buf.writeBoolean(this.laser);
            buf.writeBoolean(this.feeding);
            buf.writeBoolean(this.feedingOffhand);
            buf.writeVarInt(this.ax);
            buf.writeVarInt(this.ay);
            buf.writeVarInt(this.az);
            buf.writeBoolean(this.domain);
            buf.writeVarInt(this.dx);
            buf.writeVarInt(this.dy);
            buf.writeVarInt(this.dz);
            buf.writeVarInt(this.dr);
            buf.writeVarInt(this.animReset);
            buf.writeByte(this.zoneCount);
            for (int i = 0; i < this.zoneCount * 4; i++) {
                buf.writeVarInt(i < this.zoneData.length ? this.zoneData[i] : 0);
            }
            buf.writeVarInt(this.restTicks);
            buf.writeVarInt(this.unityData);
            buf.writeVarInt(this.zoneStatus == null ? 0 : this.zoneStatus.length);
            if (this.zoneStatus != null) {
                for (int v : this.zoneStatus) {
                    buf.writeVarInt(v);
                }
            }
        }

        public static StatePacket decode(FriendlyByteBuf buf) {
            int entityId = buf.readVarInt();
            int phase = buf.readUnsignedByte();
            int state = buf.readUnsignedByte();
            int reviveTicks = buf.readVarInt();
            net.minecraft.core.BlockPos tornado = buf.readBlockPos();
            boolean duel = buf.readBoolean();
            boolean laser = buf.readBoolean();
            boolean feeding = buf.readBoolean();
            boolean feedingOffhand = buf.readBoolean();
            int ax = buf.readVarInt();
            int ay = buf.readVarInt();
            int az = buf.readVarInt();
            boolean domain = buf.readBoolean();
            int dx = buf.readVarInt();
            int dy = buf.readVarInt();
            int dz = buf.readVarInt();
            int dr = buf.readVarInt();
            int animReset = buf.readVarInt();
            int zoneCount = buf.readUnsignedByte();
            int[] zoneData = new int[zoneCount * 4];
            for (int i = 0; i < zoneData.length; i++) {
                zoneData[i] = buf.readVarInt();
            }
            int restTicks = buf.readVarInt();
            int unityData = buf.readVarInt();
            int statusLen = buf.readVarInt();
            int[] zoneStatus = new int[statusLen];
            for (int i = 0; i < statusLen; i++) {
                zoneStatus[i] = buf.readVarInt();
            }
            return new StatePacket(entityId, phase, state, reviveTicks, tornado, duel,
                    laser, feeding, feedingOffhand, ax, ay, az, domain, dx, dy, dz, dr, animReset,
                    zoneCount, zoneData, restTicks, unityData, zoneStatus);
        }

        public static void handle(StatePacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> apply(pkt.entityId, pkt.phase, pkt.state,
                    pkt.reviveTicks, pkt.tornado, pkt.duel,
                    pkt.laser, pkt.feeding, pkt.feedingOffhand, pkt.ax, pkt.ay, pkt.az,
                    pkt.domain, pkt.dx, pkt.dy, pkt.dz, pkt.dr, pkt.animReset,
                    pkt.zoneCount, pkt.zoneData, pkt.restTicks,
                    pkt.unityData, pkt.zoneStatus));
        }

        @Override
        public CustomPacketPayload.Type<StatePacket> type() {
            return TYPE;
        }
    }
}
