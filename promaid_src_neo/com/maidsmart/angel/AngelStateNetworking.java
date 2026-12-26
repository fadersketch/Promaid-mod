package com.maidsmart.angel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
    /** R1939：切磋临时姿态段位（6~8 段切 2 段；0 = 正常按实际阶段算）。 */
    private static final Map<Integer, Integer> CLIENT_STYLE_PHASE = new ConcurrentHashMap<>();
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
    /** R1938：复活剩余刻的本地接收时刻（毫秒）——客户端在两次包之间外推平滑绕体进度。 */
    private static final Map<Integer, Long> CLIENT_REVIVE_SEEN = new ConcurrentHashMap<>();
    /** R1938：复活绕体主环件数 / 保留的专武槽位（-1 = 无专用槽，正常由物品实体展示）。 */
    private static final Map<Integer, Integer> CLIENT_ORBIT_MAIN = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_ORBIT_WEAPON = new ConcurrentHashMap<>();
    /** R1494：龙卷风锚点——同样走小包，不再占用同步数据槽位（1.21.1 会撞号） */
    private static final Map<Integer, net.minecraft.core.BlockPos> CLIENT_TORNADO =
            new ConcurrentHashMap<>();
    /** R1512：是否玩家挑战（红色描边只认这一档；被怪触发是白描边） */
    private static final Map<Integer, Boolean> CLIENT_DUEL = new ConcurrentHashMap<>();
    private static final Map<Integer, Boolean> CLIENT_FROSTWING = new ConcurrentHashMap<>();
    private static final Map<Integer, Boolean> CLIENT_FROSTWING_FIRING = new ConcurrentHashMap<>();
    /** R1927：是否处于弹匣打空后的换弹窗口（客户端只在这段时间画红外线）。 */
    private static final Map<Integer, Boolean> CLIENT_FROSTWING_RELOAD = new ConcurrentHashMap<>();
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
    /** R1920：霜翼枪瞄准目标点（1/16 格定点，按实体 id）。 */
    private static final Map<Integer, Boolean> CLIENT_GUN_AIM = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> CLIENT_GUN_AIM_POS = new ConcurrentHashMap<>();
    /** R1923：霜翼瞄准的目标实体 id（红准星/短暂红发光用）。 */
    private static final Map<Integer, Integer> CLIENT_GUN_TARGET = new ConcurrentHashMap<>();
    /** R1920：最近一次霜翼开火的命中点（x,y,z,接收毫秒）——枪身瞄准优先跟随。 */
    private static final Map<Integer, double[]> CLIENT_SHOT_AIM = new ConcurrentHashMap<>();
    /** R1927：最近一次霜翼开火/开火上升沿的本地接收毫秒——开枪瞬间隐藏红外并加强枪体脉冲。 */
    private static final Map<Integer, Long> CLIENT_LAST_SHOT_MS = new ConcurrentHashMap<>();
    /** R2044：实际远程发射序号 / 霜翼换弹剩余拍。 */
    private static final Map<Integer, Integer> CLIENT_SHOT_SEQ = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_RELOAD_TICKS = new ConcurrentHashMap<>();
    /** R2044：空中施法动作——法术序号 1..8、施法序号、已过视觉拍数。 */
    private static final Map<Integer, Integer> CLIENT_CAST_SPELL = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_CAST_SERIAL = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CLIENT_CAST_ELAPSED = new ConcurrentHashMap<>();
    /** R2061：第三阶段重锤跃起状态（0 未跃起 / 1 上升 / 2 下落）。 */
    private static final Map<Integer, Integer> CLIENT_LEAP_STATE = new ConcurrentHashMap<>();
    /** R1920：待客户端特效渲染器取走的霜翼开火事件。 */
    private static final java.util.List<ClientShot> CLIENT_SHOTS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** R1920：一次霜翼开火的客户端特效事件（命中点为世界坐标，展平 x,y,z）。 */
    public static final class ClientShot {
        public final int entityId;
        public final double[] impacts;
        public final double dirX;
        public final double dirY;
        public final double dirZ;
        public final long receivedAtMs;

        public ClientShot(int entityId, double[] impacts, double dirX, double dirY, double dirZ,
                          long receivedAtMs) {
            this.entityId = entityId;
            this.impacts = impacts;
            this.dirX = dirX;
            this.dirY = dirY;
            this.dirZ = dirZ;
            this.receivedAtMs = receivedAtMs;
        }
    }


    private AngelStateNetworking() {
    }

    // ---------------------------------------------------------------- R1932：战斗表现轻事件

    /** 持续字段心跳（龙卷风 / 地面圈 / 陨石）；客户端超时自动淡出。 */
    public static final int FX_FIELD = 1;
    /** 移除字段（可选收束动画）。 */
    public static final int FX_END = 2;
    /** 直线弹道（起点→终点→飞行刻）。 */
    public static final int FX_PROJ = 3;
    /** 一次性冲击/命中反馈。 */
    public static final int FX_IMPACT = 4;

    public static final int FX_FIELD_MASK = 0xF;
    public static final int FX_FIELD_TORNADO = 0;
    public static final int FX_FIELD_MINI = 1;
    public static final int FX_FIELD_ZONE = 2;
    public static final int FX_FIELD_RAIN = 3;
    public static final int FX_FIELD_RITE = 4;
    public static final int FX_FIELD_METEOR = 5;
    public static final int FX_FIELD_EMPOWERED = 1 << 4;
    public static final int FX_FIELD_ACTIVE = 1 << 5;
    public static final int FX_FIELD_ALT = 1 << 6;

    public static final int FX_STYLE_CRIT = 0;
    public static final int FX_STYLE_SMASH = 1;
    public static final int FX_STYLE_WIND = 2;
    public static final int FX_STYLE_SHELL = 3;
    public static final int FX_STYLE_METEOR = 4;
    public static final int FX_STYLE_ORB = 5;
    public static final int FX_STYLE_ZONE_BREAK = 6;
    public static final int FX_STYLE_SPIRIT = 7;
    public static final int FX_STYLE_SPLASH = 8;
    // R1941：天使圣咏十二式——字段类型 6..11、样式 20..31、弹道 20..24（数值区间/协议不变）。
    public static final int FX_FIELD_ANGEL_GARDEN = 6;
    public static final int FX_FIELD_ANGEL_RAIN = 7;
    public static final int FX_FIELD_ANGEL_ORBIT = 8;
    public static final int FX_FIELD_ANGEL_SEAL = 9;
    public static final int FX_FIELD_ANGEL_VERDICT_WARN = 10;
    public static final int FX_FIELD_ANGEL_PILLAR_WARN = 11;
    /** R1950：星莲终审 3 秒蓄力场（施术者所在位置，无白莲）。 */
    public static final int FX_FIELD_ANGEL_VERDICT_CHARGE = 12;
    /** R1951：万莲华海高空主白莲与花瓣雨背景场（a=离地高度）。 */
    public static final int FX_FIELD_ANGEL_SEA_SKY = 13;
    /** R1966：切磋大招 10 秒蓄力期间，冻结落点的红色警告圈（a=半径）。 */
    public static final int FX_FIELD_ANGEL_ULTIMATE_WARN = 14;

    public static final int FX_STYLE_ANGEL_LOTUS = 20;
    public static final int FX_STYLE_ANGEL_VOLLEY = 21;
    public static final int FX_STYLE_ANGEL_PILLAR = 22;
    public static final int FX_STYLE_ANGEL_STEP = 23;
    public static final int FX_STYLE_ANGEL_GATE = 24;
    public static final int FX_STYLE_ANGEL_CLEANSE = 25;
    public static final int FX_STYLE_ANGEL_PRISM = 26;
    public static final int FX_STYLE_ANGEL_LANCE = 27;
    public static final int FX_STYLE_ANGEL_VERDICT = 28;
    public static final int FX_STYLE_ANGEL_SHARD_BURST = 29;
    public static final int FX_STYLE_ANGEL_GARDEN_LOTUS = 30;
    public static final int FX_STYLE_ANGEL_STARFALL = 31;
    /** R1950：万莲华海单朵白莲盛开/花瓣脉冲（主莲与小莲由 radius 区分）。 */
    public static final int FX_STYLE_ANGEL_SEA_LOTUS = 32;
    /** R1971：万莲华海落地未命中敌人的白莲陷阱（保留 5 秒，踩中爆炸）。 */
    public static final int FX_STYLE_ANGEL_SEA_TRAP = 33;
    /** R1972：天使箭矢命中敌人或方块时留下的白莲。 */
    public static final int FX_STYLE_ANGEL_ARROW_LOTUS = 34;
    /** R2070：玩家/天使三叉戟突进路径上的不规则大小交错白莲小路。 */
    public static final int FX_STYLE_ANGEL_TRIDENT_LOTUS = 35;
    /** R2072：单发限伤触发 5 秒抗性 V 时的护盾提醒特效。 */
    public static final int FX_STYLE_ANGEL_SHIELD = 36;

    public static final int FX_PROJ_ANGEL_LANCE = 20;
    public static final int FX_PROJ_ANGEL_SHARD = 21;
    public static final int FX_PROJ_ANGEL_SEED = 22;
    public static final int FX_PROJ_ANGEL_GATE = 23;
    public static final int FX_PROJ_ANGEL_STAR = 24;
    /** R1950：星镜追踪雨流星弹道。 */
    public static final int FX_PROJ_ANGEL_METEOR = 25;
    /** R1951：白莲绽放的大颗移动白莲弹道。 */
    public static final int FX_PROJ_ANGEL_LOTUS = 26;
    /** R1951：万莲华海从高空落下的花瓣/莲种弹道。 */
    public static final int FX_PROJ_ANGEL_PETAL = 27;

    private static final java.util.concurrent.atomic.AtomicInteger NEXT_FX_ID =
            new java.util.concurrent.atomic.AtomicInteger(-100);
    private static final java.util.List<ClientFx> CLIENT_FX =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** 非实体字段/弹道用负数 id，避免和天使 id*32 的龙卷字段冲突。 */
    /** R2063：第三阶段重锤跃起 / 第四阶段猛击准备-俯冲共用的坠星落锤视觉状态。 */
    public static int leapVisualState(EntityBulletAngel angel) {
        if (angel == null) {
            return 0;
        }
        int mace = com.maidsmart.combat.MaidMaceSmashBehavior.leapVisualState(angel);
        if (mace > 0) {
            return mace;
        }
        return com.maidsmart.combat.MaidFlightCombatBehavior.smashVisualState(angel);
    }

    public static int newFxId() {
        return NEXT_FX_ID.decrementAndGet();
    }

    /** 一次 S2C 战斗特效事件（坐标为 ×100 定点，客户端还原）。 */
    public static final class ClientFx {
        public final int kind;
        public final int id;
        public final double x, y, z, a, b, c;
        public final int life;
        public final int flags;
        public final int seed;
        public final long receivedAtMs;

        public ClientFx(int kind, int id, double x, double y, double z,
                        double a, double b, double c, int life, int flags, int seed,
                        long receivedAtMs) {
            this.kind = kind;
            this.id = id;
            this.x = x; this.y = y; this.z = z;
            this.a = a; this.b = b; this.c = c;
            this.life = life;
            this.flags = flags;
            this.seed = seed;
            this.receivedAtMs = receivedAtMs;
        }
    }

    private static int fxFixed(double v) {
        return (int) Math.round(v * 100.0D);
    }

    /** 向 160 格内玩家广播一条战斗特效事件；不涉及任何客户端类。 */
    public static void sendFx(ServerLevel level, int kind, int id,
                              double x, double y, double z,
                              double a, double b, double c,
                              int life, int flags, int seed) {
        if (level == null || level.isClientSide()) {
            return;
        }
        FxPacket pkt = new FxPacket(kind, id, fxFixed(x), fxFixed(y), fxFixed(z),
                fxFixed(a), fxFixed(b), fxFixed(c), life, flags, seed);
        double r2 = 160.0D * 160.0D;
        for (ServerPlayer p : level.players()) {
            if (p.distanceToSqr(x, y, z) <= r2) {
                PacketDistributor.sendToPlayer(p, pkt);
            }
        }
    }

    public static void sendFxField(ServerLevel level, int id, int fieldType,
                                   double x, double y, double z,
                                   double a, double b, double c, int flags, int seed) {
        sendFxField(level, id, fieldType, x, y, z, a, b, c, flags, seed, 0);
    }

    /** R2074：携带跟随实体 id（life 字段，协议不变），客户端逐帧插值施法场位置。 */
    public static void sendFxField(ServerLevel level, int id, int fieldType,
                                   double x, double y, double z,
                                   double a, double b, double c, int flags, int seed,
                                   int followEntityId) {
        sendFx(level, FX_FIELD, id, x, y, z, a, b, c, Math.max(0, followEntityId),
                (flags & ~FX_FIELD_MASK) | (fieldType & FX_FIELD_MASK), seed);
    }

    public static void sendFxEnd(ServerLevel level, int id,
                                 double x, double y, double z, int flags, double phase) {
        sendFx(level, FX_END, id, x, y, z, phase, 0.0D, 0.0D, 0, flags, 0);
    }

    public static void sendFxProj(ServerLevel level, int id,
                                  double sx, double sy, double sz,
                                  double ex, double ey, double ez,
                                  int flightTicks, int flags, int seed) {
        sendFx(level, FX_PROJ, id, sx, sy, sz, ex, ey, ez, flightTicks, flags, seed);
    }

    public static void sendFxImpact(ServerLevel level, int id,
                                    double x, double y, double z,
                                    double radius, int style, int seed) {
        sendFx(level, FX_IMPACT, id, x, y, z, radius, 0.0D, 0.0D, 0, style, seed);
    }

    /** R2074：携带跟随实体 id（life 字段，协议不变），限伤护盾逐帧平滑跟随天使。 */
    public static void sendFxImpactFollow(ServerLevel level, int id, int followEntityId,
                                          double x, double y, double z,
                                          double radius, int style, int seed) {
        sendFx(level, FX_IMPACT, id, x, y, z, radius, 0.0D, 0.0D,
                Math.max(0, followEntityId), style, seed);
    }

    /** R2074：携带持续时长/开始淡出时间（b/c，秒），万莲华海地面小莲按主莲时长驻留并由内向外淡出。 */
    public static void sendFxImpactTimed(ServerLevel level, int id,
                                         double x, double y, double z,
                                         double radius, int style, int seed,
                                         double durationSec, double fadeStartSec) {
        sendFx(level, FX_IMPACT, id, x, y, z, radius, durationSec, fadeStartSec, 0, style, seed);
    }

    /** 渲染线程取走待处理事件。 */
    public static java.util.List<ClientFx> drainFx() {
        synchronized (CLIENT_FX) {
            if (CLIENT_FX.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            java.util.List<ClientFx> out = new java.util.ArrayList<>(CLIENT_FX);
            CLIENT_FX.clear();
            return out;
        }
    }

    private static void applyFx(int kind, int id, int x, int y, int z,
                                int a, int b, int c, int life, int flags, int seed) {
        synchronized (CLIENT_FX) {
            CLIENT_FX.add(new ClientFx(kind, id, x / 100.0D, y / 100.0D, z / 100.0D,
                    a / 100.0D, b / 100.0D, c / 100.0D, life, flags, seed,
                    System.currentTimeMillis()));
            while (CLIENT_FX.size() > 768) {
                CLIENT_FX.remove(0);
            }
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        // R1776：状态包去掉 genesis 位，协议版本 1 → 2；R1779：新增喂食手别，2 → 3；R1924 移除施法动作字段 6 → 7；
        // R1927：新增换弹窗口字段，7 → 8；R1932：新增战斗特效包 FxPacket，8 → 9；
        // R1938：复活绕体主环件数/专武槽位字段，9 → 10。
        // R1939：StatePacket 追加临时姿态段位字段，协议版本 10 → 11。
        // R2044：StatePacket 追加实际发射序号、换弹剩余拍与空中施法动作字段，协议版本 11 → 12。
        // R2061：StatePacket 追加重锤跃起状态字段，协议版本 12 → 13。
        var registrar = event.registrar("13");
        // R1920：协议 4 → 5（枪械瞄准点字段与霜翼开火特效包）。
        registrar.playToClient(StatePacket.TYPE,
                StreamCodec.ofMember(StatePacket::encode, StatePacket::decode),
                StatePacket::handle);
        registrar.playToClient(ShotPacket.TYPE,
                StreamCodec.ofMember(ShotPacket::encode, ShotPacket::decode),
                ShotPacket::handle);
        registrar.playToClient(FxPacket.TYPE,
                StreamCodec.ofMember(FxPacket::encode, FxPacket::decode),
                FxPacket::handle);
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
                && !angel.isIntro() && !angel.isFarewell()
                && !AngelRules.duelProtectionFor(angel);
        int ax = 0;
        int ay = 0;
        int az = 0;
        if (laser) {
            // 1/16 格定点，varint 编码——浮点编解码在 SRG 里名字不同，定点更稳
            ax = (int) Math.round(aim.getX() * 16.0D);
            ay = (int) Math.round((aim.getY() + aim.getBbHeight() * 0.55D) * 16.0D);
            az = (int) Math.round(aim.getZ() * 16.0D);
        }
        // R1938：枪口只在霜翼开火窗口瞄准；待机保持挂点默认姿态。红色准星目标仍按霜翼激活期间下发。
        boolean gunTargetValid = angel.isFrostwingActive() && aim != null && aim.isAlive()
                && !aim.isRemoved() && !angel.isReviving() && !angel.isDying();
        boolean gunAim = gunTargetValid && AngelFrostwing.serverFiring(angel);
        int gx = 0;
        int gy = 0;
        int gz = 0;
        int gunTarget = 0;
        if (gunAim) {
            gx = (int) Math.round(aim.getX() * 16.0D);
            gy = (int) Math.round((aim.getY() + aim.getBbHeight() * 0.5D) * 16.0D);
            gz = (int) Math.round(aim.getZ() * 16.0D);
        }
        if (gunTargetValid) {
            gunTarget = aim.getId();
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
        int shotSeq = angel.rangedShotSeq();
        int reloadTicks = AngelFrostwing.serverReloadTicks(angel);
        int[] castAnim = AngelSpellAnimations.snapshot(angel, angel.level().getGameTime());
        int leapState = leapVisualState(angel);
        PacketDistributor.sendToPlayersTrackingEntity(angel,
                new StatePacket(angel.getId(), angel.serverPhaseIndex(), angel.serverState(),
                        angel.serverReviveTicks(), angel.serverTornadoPos(),
                        angel.isPlayerDuel(), angel.isFrostwingActive(),
                        AngelFrostwing.serverFiring(angel), AngelFrostwing.serverReloading(angel), laser,
                        angel.isFeedingBite(), angel.isFeedingOffhand(), ax, ay, az,
                        domain, dx, dy, dz, dr, angel.animResetSeq(),
                        areas.size(), zoneData, angel.serverRestTicks(),
                        angel.serverUnityData(), AngelRules.zoneStatusData(angel),
                        gunAim, gx, gy, gz, gunTarget,
                        angel.serverOrbitMainCount(), angel.serverOrbitWeaponIndex(),
                        angel.isDuelStyleActive() ? angel.combatStylePhase() : 0,
                        shotSeq, reloadTicks, castAnim[0], castAnim[1], castAnim[2],
                        leapState));
    }

    /** R1923：客户端读天使正在瞄准的目标实体 id（0 = 没有）。 */
    public static int gunTargetOf(int entityId) {
        return CLIENT_GUN_TARGET.getOrDefault(entityId, 0);
    }

    /** R1920：服务端开火时向跟踪玩家广播特效包（命中点世界坐标 + 方向）。 */
    public static void sendShot(net.minecraft.world.entity.LivingEntity shooter,
                                java.util.List<double[]> impacts,
                                double dx, double dy, double dz) {
        if (shooter == null || shooter.level().isClientSide() || impacts == null
                || impacts.isEmpty()) {
            return;
        }
        int n = Math.min(8, impacts.size());
        int[] points = new int[n * 3];
        for (int i = 0; i < n; i++) {
            double[] point = impacts.get(i);
            points[i * 3] = (int) Math.round(point[0] * 100.0D);
            points[i * 3 + 1] = (int) Math.round(point[1] * 100.0D);
            points[i * 3 + 2] = (int) Math.round(point[2] * 100.0D);
        }
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(shooter,
                new ShotPacket(shooter.getId(), n, points,
                        (int) Math.round(dx * 10000.0D),
                        (int) Math.round(dy * 10000.0D),
                        (int) Math.round(dz * 10000.0D)));
    }

    /** R1920：客户端读霜翼枪持续瞄准目标；没有返回 null。 */
    public static net.minecraft.world.phys.Vec3 gunAimTargetOf(int entityId) {
        if (!Boolean.TRUE.equals(CLIENT_GUN_AIM.get(entityId))) {
            return null;
        }
        int[] p = CLIENT_GUN_AIM_POS.get(entityId);
        if (p == null) {
            return null;
        }
        return new net.minecraft.world.phys.Vec3(p[0] / 16.0D, p[1] / 16.0D, p[2] / 16.0D);
    }

    /** R1920：客户端读最近一次开火的主命中点（3.5 秒内有效）；没有返回 null。 */
    public static net.minecraft.world.phys.Vec3 shotAimTargetOf(int entityId) {
        double[] p = CLIENT_SHOT_AIM.get(entityId);
        if (p == null) {
            return null;
        }
        if (System.currentTimeMillis() - (long) p[3] > 3500L) {
            CLIENT_SHOT_AIM.remove(entityId);
            return null;
        }
        return new net.minecraft.world.phys.Vec3(p[0], p[1], p[2]);
    }

    /** R1920：取走待渲染的开火特效事件（渲染线程调用）。 */
    public static java.util.List<ClientShot> drainShots() {
        if (CLIENT_SHOTS.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        java.util.List<ClientShot> out = new java.util.ArrayList<>(CLIENT_SHOTS);
        CLIENT_SHOTS.clear();
        return out;
    }

    private static void applyShot(int entityId, int count, int[] points, int dirX, int dirY, int dirZ) {
        int n = Math.max(0, Math.min(count, points == null ? 0 : points.length / 3));
        if (n <= 0) {
            return;
        }
        double[] impacts = new double[n * 3];
        for (int i = 0; i < impacts.length; i++) {
            impacts[i] = points[i] / 100.0D;
        }
        long now = System.currentTimeMillis();
        CLIENT_SHOTS.add(new ClientShot(entityId, impacts,
                dirX / 10000.0D, dirY / 10000.0D, dirZ / 10000.0D, now));
        if (CLIENT_SHOTS.size() > 64) {
            CLIENT_SHOTS.remove(0);
        }
        CLIENT_SHOT_AIM.put(entityId, new double[] {impacts[0], impacts[1], impacts[2], now});
        CLIENT_LAST_SHOT_MS.put(entityId, now);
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

    public static boolean frostwingOf(int entityId) {
        return CLIENT_FROSTWING.getOrDefault(entityId, Boolean.FALSE);
    }

    public static boolean frostwingFiringOf(int entityId) {
        return CLIENT_FROSTWING_FIRING.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R1927：这只天使是否正在换弹（仅换弹窗口内画红外线）。 */
    public static boolean frostwingReloadOf(int entityId) {
        return CLIENT_FROSTWING_RELOAD.getOrDefault(entityId, Boolean.FALSE);
    }

    /** R2044：实际远程发射序号（逐发递增，未命中同样计数）。 */
    public static int shotSeqOf(int entityId) {
        return CLIENT_SHOT_SEQ.getOrDefault(entityId, 0);
    }

    /** R2044：霜翼换弹剩余拍（0 = 不在换弹）。 */
    public static int frostwingReloadTicksOf(int entityId) {
        return CLIENT_RELOAD_TICKS.getOrDefault(entityId, 0);
    }

    /** R2044：当前空中施法动作的法术序号（1..8；0 = 无）。 */
    public static int castSpellOf(int entityId) {
        return CLIENT_CAST_SPELL.getOrDefault(entityId, 0);
    }

    /** R2044：当前空中施法动作的施法序号（每次重新施法递增）。 */
    public static int castSerialOf(int entityId) {
        return CLIENT_CAST_SERIAL.getOrDefault(entityId, 0);
    }

    /** R2044：当前空中施法动作已过的视觉拍数。 */
    public static int castElapsedOf(int entityId) {
        return CLIENT_CAST_ELAPSED.getOrDefault(entityId, 0);
    }

    /** R2061：客户端读第三阶段重锤跃起状态（0 未跃起 / 1 上升 / 2 下落）。 */
    public static int leapStateOf(int entityId) {
        return CLIENT_LEAP_STATE.getOrDefault(entityId, 0);
    }

    /** R1927：最近一次开火特效/开火上升沿的本地接收毫秒（0 = 无记录）。 */
    public static long lastShotAtMsOf(int entityId) {
        return CLIENT_LAST_SHOT_MS.getOrDefault(entityId, 0L);
    }

    /** R1494：客户端读龙卷风锚点（ZERO = 没有龙卷风）。 */
    public static net.minecraft.core.BlockPos tornadoOf(int entityId) {
        return CLIENT_TORNADO.getOrDefault(entityId, net.minecraft.core.BlockPos.ZERO);
    }

    public static int phaseOf(int entityId, int fallback) {
        return CLIENT_PHASE.getOrDefault(entityId, fallback);
    }

    /** R1939：有效战斗姿态段位（1~3 = 临时姿态；0 = 没有临时姿态，用实际阶段）。 */
    public static int stylePhaseOf(int entityId) {
        return CLIENT_STYLE_PHASE.getOrDefault(entityId, 0);
    }

    /** R1463：复活剩余刻（0 = 没在复活 / 还没收到包）。 */
    public static int reviveTicksOf(int entityId, int fallback) {
        return CLIENT_REVIVE_TICKS.getOrDefault(entityId, fallback);
    }

    /** R1938：复活剩余刻包的本地接收时刻（毫秒）；0 = 还没收到。 */
    public static long reviveSeenMsOf(int entityId) {
        return CLIENT_REVIVE_SEEN.getOrDefault(entityId, 0L);
    }

    /** R1938：复活绕体主环件数（含为专武保留的槽位）；0 = 无数据/不在绕体。 */
    public static int orbitMainCountOf(int entityId) {
        return CLIENT_ORBIT_MAIN.getOrDefault(entityId, 0);
    }

    /** R1938：复活绕体里专武（阿瓦契尔）的槽位；-1 = 未保留专武槽。 */
    public static int orbitWeaponIndexOf(int entityId) {
        return CLIENT_ORBIT_WEAPON.getOrDefault(entityId, -1);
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
                              boolean frostwing, boolean frostwingFiring, boolean frostwingReload,
                              boolean laser, boolean feeding, boolean feedingOffhand,
                              int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus,
                              boolean gunAim, int gx, int gy, int gz,
                              int gunTarget, int orbitMainCount, int orbitWeaponIndex,
                              int stylePhase, int shotSeq, int reloadTicks,
                              int castSpell, int castSerial, int castElapsed,
                              int leapState) {
        if (CLIENT_PHASE.size() > 1024) {
            CLIENT_PHASE.clear();
            CLIENT_STYLE_PHASE.clear();
            CLIENT_STATE.clear();
            CLIENT_STATE_SEEN.clear();
            CLIENT_REVIVE_TICKS.clear();
            CLIENT_REVIVE_SEEN.clear();
            CLIENT_ORBIT_MAIN.clear();
            CLIENT_ORBIT_WEAPON.clear();
            CLIENT_TORNADO.clear();
            CLIENT_DUEL.clear();
            CLIENT_FROSTWING.clear();
            CLIENT_FROSTWING_FIRING.clear();
            CLIENT_FROSTWING_RELOAD.clear();
            CLIENT_LAST_SHOT_MS.clear();
            CLIENT_SHOT_SEQ.clear();
            CLIENT_RELOAD_TICKS.clear();
            CLIENT_CAST_SPELL.clear();
            CLIENT_CAST_SERIAL.clear();
            CLIENT_CAST_ELAPSED.clear();
            CLIENT_LEAP_STATE.clear();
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
            CLIENT_GUN_AIM.clear();
            CLIENT_GUN_AIM_POS.clear();
            CLIENT_GUN_TARGET.clear();
            CLIENT_SHOT_AIM.clear();
        }
        CLIENT_PHASE.put(entityId, phase);
        if (stylePhase >= 1) {
            CLIENT_STYLE_PHASE.put(entityId, stylePhase);
        } else {
            CLIENT_STYLE_PHASE.remove(entityId);
        }
        // R1731：只在值变化时刷新首次出现时刻——服务端每 20 拍重发同一个值时计时不会被
        // 重置，卡死的演出态就能被客户端按上限解除（同女仆姿势每帧重算的兜底口径）
        Integer prevState = CLIENT_STATE.put(entityId, state);
        if (prevState == null || prevState != state) {
            CLIENT_STATE_SEEN.put(entityId, System.currentTimeMillis());
        }
        CLIENT_REVIVE_TICKS.put(entityId, reviveTicks);
        CLIENT_REVIVE_SEEN.put(entityId, System.currentTimeMillis());
        if (orbitMainCount > 0) {
            CLIENT_ORBIT_MAIN.put(entityId, orbitMainCount);
        } else {
            CLIENT_ORBIT_MAIN.remove(entityId);
        }
        if (orbitWeaponIndex >= 0) {
            CLIENT_ORBIT_WEAPON.put(entityId, orbitWeaponIndex);
        } else {
            CLIENT_ORBIT_WEAPON.remove(entityId);
        }
        CLIENT_TORNADO.put(entityId, tornado);
        CLIENT_DUEL.put(entityId, duel);
        CLIENT_FROSTWING.put(entityId, frostwing);
        Boolean prevFiring = CLIENT_FROSTWING_FIRING.put(entityId, frostwingFiring);
        CLIENT_FROSTWING_RELOAD.put(entityId, frostwingReload);
        if (frostwing && frostwingFiring && !Boolean.TRUE.equals(prevFiring)) {
            CLIENT_LAST_SHOT_MS.put(entityId, System.currentTimeMillis());
        }
        Integer oldShotSeq = CLIENT_SHOT_SEQ.put(entityId, shotSeq);
        if (oldShotSeq != null && shotSeq > oldShotSeq) {
            // R2044：按实际发射序号刷新开火时刻——落空的第二枪也有新时间戳。
            CLIENT_LAST_SHOT_MS.put(entityId, System.currentTimeMillis());
        }
        CLIENT_RELOAD_TICKS.put(entityId, Math.max(0, reloadTicks));
        CLIENT_CAST_SPELL.put(entityId, castSpell);
        CLIENT_CAST_SERIAL.put(entityId, castSerial);
        CLIENT_CAST_ELAPSED.put(entityId, castElapsed);
        CLIENT_LEAP_STATE.put(entityId, Math.max(0, Math.min(2, leapState)));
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
        CLIENT_GUN_AIM.put(entityId, gunAim);
        if (gunAim) {
            CLIENT_GUN_AIM_POS.put(entityId, new int[] {gx, gy, gz});
        } else {
            CLIENT_GUN_AIM_POS.remove(entityId);
        }
        if (gunTarget > 0) {
            CLIENT_GUN_TARGET.put(entityId, gunTarget);
        } else {
            CLIENT_GUN_TARGET.remove(entityId);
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
                              boolean frostwing, boolean frostwingFiring, boolean frostwingReload,
                              boolean laser, boolean feeding, boolean feedingOffhand,
                              int ax, int ay, int az,
                              boolean domain, int dx, int dy, int dz, int dr, int animReset,
                              int zoneCount, int[] zoneData, int restTicks,
                              int unityData, int[] zoneStatus,
                              boolean gunAim, int gx, int gy, int gz,
                              int gunTarget, int orbitMainCount, int orbitWeaponIndex,
                              int stylePhase, int shotSeq, int reloadTicks,
                              int castSpell, int castSerial, int castElapsed,
                              int leapState)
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
            buf.writeBoolean(this.frostwing);
            buf.writeBoolean(this.frostwingFiring);
            buf.writeBoolean(this.frostwingReload);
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
            buf.writeBoolean(this.gunAim);
            buf.writeVarInt(this.gx);
            buf.writeVarInt(this.gy);
            buf.writeVarInt(this.gz);
            buf.writeVarInt(this.gunTarget);
            buf.writeVarInt(this.orbitMainCount);
            buf.writeVarInt(this.orbitWeaponIndex);
            buf.writeVarInt(this.stylePhase);
            buf.writeVarInt(this.shotSeq);
            buf.writeVarInt(this.reloadTicks);
            buf.writeVarInt(this.castSpell);
            buf.writeVarInt(this.castSerial);
            buf.writeVarInt(this.castElapsed);
            buf.writeVarInt(this.leapState);
        }

        public static StatePacket decode(FriendlyByteBuf buf) {
            int entityId = buf.readVarInt();
            int phase = buf.readUnsignedByte();
            int state = buf.readUnsignedByte();
            int reviveTicks = buf.readVarInt();
            net.minecraft.core.BlockPos tornado = buf.readBlockPos();
            boolean duel = buf.readBoolean();
            boolean frostwing = buf.readBoolean();
            boolean frostwingFiring = buf.readBoolean();
            boolean frostwingReload = buf.readBoolean();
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
            boolean gunAim = buf.readBoolean();
            int gx = buf.readVarInt();
            int gy = buf.readVarInt();
            int gz = buf.readVarInt();
            int gunTarget = buf.readVarInt();
            int orbitMainCount = buf.readVarInt();
            int orbitWeaponIndex = buf.readVarInt();
            int stylePhase = buf.readVarInt();
            int shotSeq = buf.readVarInt();
            int reloadTicks = buf.readVarInt();
            int castSpell = buf.readVarInt();
            int castSerial = buf.readVarInt();
            int castElapsed = buf.readVarInt();
            int leapState = buf.readVarInt();
            return new StatePacket(entityId, phase, state, reviveTicks, tornado, duel,
                    frostwing, frostwingFiring, frostwingReload, laser, feeding, feedingOffhand,
                    ax, ay, az, domain, dx, dy, dz, dr, animReset,
                    zoneCount, zoneData, restTicks, unityData, zoneStatus,
                    gunAim, gx, gy, gz, gunTarget, orbitMainCount, orbitWeaponIndex,
                    stylePhase, shotSeq, reloadTicks, castSpell, castSerial, castElapsed,
                    leapState);
        }

        public static void handle(StatePacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> apply(pkt.entityId, pkt.phase, pkt.state,
                    pkt.reviveTicks, pkt.tornado, pkt.duel,
                    pkt.frostwing, pkt.frostwingFiring, pkt.frostwingReload,
                    pkt.laser, pkt.feeding, pkt.feedingOffhand, pkt.ax, pkt.ay, pkt.az,
                    pkt.domain, pkt.dx, pkt.dy, pkt.dz, pkt.dr, pkt.animReset,
                    pkt.zoneCount, pkt.zoneData, pkt.restTicks,
                    pkt.unityData, pkt.zoneStatus,
                    pkt.gunAim, pkt.gx, pkt.gy, pkt.gz, pkt.gunTarget,
                    pkt.orbitMainCount, pkt.orbitWeaponIndex, pkt.stylePhase,
                    pkt.shotSeq, pkt.reloadTicks, pkt.castSpell, pkt.castSerial, pkt.castElapsed,
                    pkt.leapState));
        }

        @Override
        public CustomPacketPayload.Type<StatePacket> type() {
            return TYPE;
        }
    }
    /** R1920：霜翼开火特效包（S2C）。 */
    public record ShotPacket(int entityId, int count, int[] points, int dirX, int dirY, int dirZ)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<ShotPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "frostwing_shot"));

        public void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(this.entityId);
            buf.writeByte(this.count);
            int len = this.count * 3;
            for (int i = 0; i < len; i++) {
                buf.writeVarInt(this.points != null && i < this.points.length ? this.points[i] : 0);
            }
            buf.writeVarInt(this.dirX);
            buf.writeVarInt(this.dirY);
            buf.writeVarInt(this.dirZ);
        }

        public static ShotPacket decode(FriendlyByteBuf buf) {
            int entityId = buf.readVarInt();
            int count = buf.readUnsignedByte();
            int[] points = new int[count * 3];
            for (int i = 0; i < points.length; i++) {
                points[i] = buf.readVarInt();
            }
            return new ShotPacket(entityId, count, points,
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }

        public static void handle(ShotPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> applyShot(pkt.entityId, pkt.count, pkt.points,
                    pkt.dirX, pkt.dirY, pkt.dirZ));
        }

        @Override
        public CustomPacketPayload.Type<ShotPacket> type() {
            return TYPE;
        }
    }

    /** R1932：战斗表现轻事件包（龙卷风字段 / 地面圈 / 弹道 / 冲击）。 */
    public record FxPacket(int kind, int id, int x, int y, int z,
                           int a, int b, int c, int life, int flags, int seed)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<FxPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_fx"));

        public void encode(FriendlyByteBuf buf) {
            buf.writeByte(this.kind);
            buf.writeVarInt(this.id);
            buf.writeVarInt(this.x);
            buf.writeVarInt(this.y);
            buf.writeVarInt(this.z);
            buf.writeVarInt(this.a);
            buf.writeVarInt(this.b);
            buf.writeVarInt(this.c);
            buf.writeVarInt(this.life);
            buf.writeVarInt(this.flags);
            buf.writeVarInt(this.seed);
        }

        public static FxPacket decode(FriendlyByteBuf buf) {
            return new FxPacket(buf.readUnsignedByte(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }

        public static void handle(FxPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> applyFx(pkt.kind, pkt.id, pkt.x, pkt.y, pkt.z,
                    pkt.a, pkt.b, pkt.c, pkt.life, pkt.flags, pkt.seed));
        }

        @Override
        public CustomPacketPayload.Type<FxPacket> type() {
            return TYPE;
        }
    }
}
