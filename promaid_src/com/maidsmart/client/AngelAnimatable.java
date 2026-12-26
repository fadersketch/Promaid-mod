package com.maidsmart.client;

import java.util.Map;
import java.util.WeakHashMap;

import com.github.tartaricacid.touhoulittlemaid.api.animation.IMagicCastingAnimationProvider;
import com.github.tartaricacid.touhoulittlemaid.api.animation.IMagicCastingState;
import com.github.tartaricacid.touhoulittlemaid.api.animation.IMagicCastingState.CastingPhase;
import com.github.tartaricacid.touhoulittlemaid.client.animation.gecko.magic.MagicCastingAnimationManager;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.AnimatableEntity;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.AnimationState;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.PlayState;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.builder.AnimationBuilder;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.builder.ILoopType;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.controller.AnimationController;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.event.predicate.AnimationEvent;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.molang.context.AnimationContext;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.model.provider.data.EntityModelData;
import com.maidsmart.angel.AngelRules;
import com.maidsmart.angel.EntityBulletAngel;
import com.maidsmart.combat.SpearCoreCompat;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.UseAnim;

/**
 * R1315：枪弹天使的 女仆框架 动画实例，一个实体对应一份（缓存用弱引用，实体卸载即回收）。
 *
 * <p>R1362：旧模型 13_matured 的全部动作已经并进模型包，这里把 女仆框架 女仆那几条链路
 * 逐一接上——主控制器（走 / 跑 / 滑翔）、枪械、物品使用 / 挥击 / 手持、施法。
 */
public final class AngelAnimatable extends AnimatableEntity<EntityBulletAngel> {
    private static final Map<EntityBulletAngel, AngelAnimatable> CACHE = new WeakHashMap<>();

    /** R1373：一拍位移超过这个格数只可能是传送（她最快 3.5 格/拍），据此做九层复位 */
    private static final double TELEPORT_JUMP = 8.0D;

    /** R1851：动画时间轴用单调墙钟，避免坛维度时间包来回拨 gameTime 导致加速/卡顿。 */
    private long clockStartNanos = -1L;

    /**
     * R1374：动画时钟不能用实体自己的 tickCount——实体一旦不跟客户端 tick 走，
     * {@code RateLimiter} 会一直认为「时间没前进」，姿势永久定格。
     * <p>R1851：也不能用关卡 gameTime——坛维度为了压住主世界的时间包逐拍广播黄昏，
     * 客户端收到的 gameTime 会来回小幅回拨，动画轴跟着抖。改用只增不减的墙钟，
     * 与任何时间包、维度切换都无关，速率恒定为每 50ms 一拍。
     */
    @Override
    public double getCurrentTick(AnimationEvent<?> event) {
        return this.clockNanos() / 50_000_000.0D;
    }

    /** R1851：动画自己的拍计数器也走同一只墙钟——逐拍时间包会让客户端 gameTime
     *  小幅回拨，旧的「回拨就 +1」会把看门狗窗口跑快一倍。 */
    private int now() {
        return (int) Math.min(Integer.MAX_VALUE, this.clockNanos() / 50_000_000L);
    }

    private long clockNanos() {
        long now = System.nanoTime();
        if (this.clockStartNanos < 0L) {
            this.clockStartNanos = now;
        }
        return now - this.clockStartNanos;
    }

    /** R1706：给渲染器读——{@code TestHalo} 骨在这段复活里按这个 alpha 画（1 = 常驻满不透明） */
    public float haloAlpha() {
        return this.haloAlpha;
    }

    /** 上一拍采样到的位置与时间：用「每 tick 真实位移」判走跑，而不是瞬时速度 */
    private int sampledTick = -1;
    private double sampledX;
    private double sampledZ;
    private double measuredSpeed;
    /** R1405：飞行任务还在、滑翔位却已经掉了的僵持起点（tick）；超过 2 秒就当没在飞 */
    private int staleGlideAt = -1;
    /** R1803：空中长时间原地不动（撞墙贴住/卡在方块边）的起点；超过 2 秒收回飞行姿势 */
    private int flightStallAt = -1;
    /** R1406：两对副翼各自开始长出来的拍（-1 = 还没解锁）；4 段主翼、5 段上副翼、7 段下副翼 */
    private int pairBAt = -1;
    private int pairCAt = -1;
    /** R1420：主翼开始张开的拍，以及上一次看到的段位（用来区分“换段长翼”和“半路加载”） */
    private int wingAt = -1;
    private int seenPhase = -1;
    /** R1421：本次复活开始的拍；翅膀只在复活后半段显形并旋转到位 */
    private int reviveAt = -1;
    /**
     * R1706：头顶光环的不透明度——只在「3 段被打死 → 4 段复活」这一段里从 0 涨到 1：
     * 复活前半拍完全隐形，翅膀开始展开的同时一起变浓，展满正好满不透明；之后常驻 1。
     */
    private float haloAlpha = 1.0F;
    /** R1421：折翼动画的基准旋转——按骨名缓存，展开完成后清掉，交还给动画控制器 */
    private final Map<String, float[]> wingBaseRot = new java.util.HashMap<>();

    /** R1362：主控制器这一拍选中的动作名，供 use / swing / hold 判断「现在是基础位移态」 */
    private String mainPose = "idle";
    /** R1774：主层缺 clip 时只记一次，避免每帧刷日志。 */
    private String lastMissingPose = "";
    /** R1731：演出态超时解除已上移到 AngelStateNetworking（isDying 等 reader 统一生效） */
    /** R1362：上一拍读到的施法阶段（照 女仆框架 的 MagicCastingAnimationManager 接线） */
    private CastingPhase lastCastingPhase = CastingPhase.NONE;
    /** R1366：收招动画最多再占的拍数；超时强制停层，避免施法姿势永久压住手臂 */
    private static final int CAST_TAIL_TICKS = 20;
    private int castTailTicks;
    /** R2044：实际发射序号 / 逐发后坐起点（墙钟拍）与逐拍触发标记。 */
    private int seenShotSeq = Integer.MIN_VALUE;
    private int lastShotAtTick = -1000;
    private boolean shotTriggeredThisTick;
    /** R2044：主层 / 施法层按服务端视觉拍数对齐的控制状态。 */
    private static final class PendingAlign {
        String clip;
        int offset;
        int wait;
    }
    private final PendingAlign mainAlign = new PendingAlign();
    private final PendingAlign castAlign = new PendingAlign();
    private int seenCastSerial = -1;
    private int castEndAt = -1;
    /** R2072：坠星落锤（seraph_fall，2.1 秒 = 42 拍）；第四阶段 1.8 倍速并提前起播。 */
    private static final int MACE_FALL_TICKS = 42;
    private static final int MACE_FALL_TICKS_P4 = 25;
    private static final double MACE_FALL_SPEED_P4 = 1.8D;
    private int lastLeapVisual = -1;
    private int macePoseEndAt = -1;
    /** R1368：受击姿势连续播放的拍数（自愈上限用） */
    private static final int ATTACKED_MAX_TICKS = 20;
    private int attackedTicks;
    private boolean wasReviving;
    /** R1441：送别只鞠一次——进来时置位，播完切回 idle，不再每拍重播 bow。 */
    private boolean wasFarewell;
    private boolean farewellBowed;

    /**
     * R1371：女仆的副层。女仆框架 的 GeckoMaidEntity 给每个模型注册 8 条 pre_parallel + 8 条 parallel，
     * 旧模型 系模型把「眨眼 + 尾巴摆动」「长发跟头」「耳朵抖」「眼睛跟随」全写在这些层里。
     * 只剔两条：{@code parallel1} 对 AllBody 写 scale=0（生命 &lt;20%），套到天使身上会整只消失；
     * {@code pre_parallel2} 的摆动读 {@code query.anim_time}，而这条 clip 没有 animation_length
     * （女仆框架 里恒按第 0 帧求值），留着只会把 pre_parallel0 摆好的尾巴按成静止。
     */
    private static final java.util.Set<String> LAYER_SKIP =
            java.util.Set.of("parallel1", "pre_parallel2");

    /** 全部控制器（整体复位要逐条清）；顺序 = 注册顺序 = 覆盖优先级 */
    private final java.util.List<AnimationController<AngelAnimatable>> layers =
            new java.util.ArrayList<>();
    /** 模型真有的副层 clip（延迟扫描；null = 还没扫到） */
    private java.util.Set<String> clipNames;

    /** 主控制器与几条「有名字」的层单独留引用，其余（副层）只进 layers */
    private final AnimationController<AngelAnimatable> mainCtrl;
    private final AnimationController<AngelAnimatable> gearCtrl;
    private final AnimationController<AngelAnimatable> wingCtrl;
    private final AnimationController<AngelAnimatable> useCtrl;
    private final AnimationController<AngelAnimatable> swingCtrl;
    private final AnimationController<AngelAnimatable> holdCtrl;
    private final AnimationController<AngelAnimatable> castCtrl;
    private final AnimationController<AngelAnimatable> maceCtrl;

    /** R1663：上一次看到的「动作重建序号」；服务端传送后 +1，客户端据此整体复位。 */
    private int seenAnimReset = -1;
    /** R1666：客户端实体拍数与关卡拍数——实体不再 tick 时手动推进行走动画 */
    private int lastSeenEntityTick = -1;
    private int lastStallTick = -1;
    /** R1798：平移却无走路动作的看门狗（位置变了、walkAnimation 仍是静止）。 */
    private double moveWatchX, moveWatchZ;
    private int moveWatchAt = -1;
    private int moveNoAnimChecks;

    /**
     * R1666：传送后客户端实体可能不再跟着 tick，`walkAnimation` 永远停在原地——
     * 腿卡住、人却还在平移。这里检测实体拍数不前进时，按关卡刻用实测位移补一帧。
     */
    private void driveWalkAnimationIfStalled() {
        int entityTick = ((net.minecraft.world.entity.Entity) this.entity).f_19797_;
        int levelTick = this.now();
        if (entityTick != this.lastSeenEntityTick) {
            this.lastSeenEntityTick = entityTick;
            this.lastStallTick = levelTick;
            return;
        }
        if (levelTick == this.lastStallTick) {
            return;
        }
        this.lastStallTick = levelTick;
        float speed = (float) Math.min(1.0D, this.measuredSpeed * 4.0D);
        ((net.minecraft.world.entity.LivingEntity) this.entity).f_267362_
                .m_267566_(speed, 0.4F);
    }

    /**
     * R1663：传送重建。指令 / 刷怪蛋把她召回后，客户端的行走动画时间轴可能已经停了——
     * 腿卡在 idle/attacked，实体却还在平移。服务端每次 resetPoseAfterTeleport 都会递增
     * animResetSeq，这里发现序号变化就把九层动画、位移采样、主姿势、受击计数与行走动画清零。
     */
    private void tickTeleportRebuild() {
        int seq = com.maidsmart.angel.AngelStateNetworking.animResetOf(
                this.entity.m_19879_(), this.seenAnimReset);
        if (seq == this.seenAnimReset) {
            return;
        }
        this.seenAnimReset = seq;
        this.sampledTick = -1;
        this.measuredSpeed = 0.0D;
        this.mainPose = "idle";
        this.attackedTicks = 0;
        this.staleGlideAt = -1;
        this.flightStallAt = -1;
        this.moveWatchAt = -1;
        this.moveNoAnimChecks = 0;
        ((net.minecraft.world.entity.LivingEntity) this.entity).f_267362_.m_267771_(0.0F);
        this.resetAllLayers();
        com.maidsmart.tool.PromaidLog.log("动画看门狗", "传送重建 seq=" + seq + " → 九层复位");
    }

    /**
     * R1368：整体复位——清掉全部控制器的动画缓存、施法阶段与主姿势。
     * 复活开始时调用（同时服务端已清装备），受击姿势超时也借它自愈。
     */
    private void resetAllLayers() {
        for (AnimationController<AngelAnimatable> controller : this.layers) {
            // R1370：只清 builder 不够——同名的下一拍还会被当成「没变化」直接跳过，
            // 必须一起要求重载，下一拍才会真的从头起。
            controller.clearAnimationCache();
            controller.markNeedsReload();
        }
        this.lastCastingPhase = CastingPhase.NONE;
        this.castTailTicks = 0;
        this.mainAlign.clip = null;
        this.castAlign.clip = null;
        this.seenCastSerial = -1;
        this.castEndAt = -1;
        this.lastLeapVisual = -1;
        this.macePoseEndAt = -1;
        if (this.maceCtrl != null) {
            this.maceCtrl.setAnimationSpeed(1.0D);
        }
        this.seenShotSeq = Integer.MIN_VALUE;
        this.lastShotAtTick = -1000;
        this.shotTriggeredThisTick = false;
        this.mainPose = "idle";
        this.attackedTicks = 0;
        // R1379：传送到位后由下面看门狗触发的复位，顺带把「哈欠」与「胜利」的一次性姿势清掉，
        // 免得起飞/换段时被上一段残留的 clip 顶住（表现就是只摆 pose 不走）。
        this.flourishClip = "";
        this.outcomePose = "";
        this.outcomeOnce = false;
    }

    /**
     * R1798：平移无走路动作看门狗。
     * <p>实机「姿势/动作卡死、只会平移」时，实体的位置在变但 walkAnimation 仍是静止；
     * 服务端的周期性复位若没把客户端控制器救回来，这里每 20 拍对一次账：连续两次
     * 「地面、非演出、位移够大、walkAnimation 速度≈0」就强制重建九层动画。
     */
    private void tickMoveNoAnimWatchdog() {
        int nowTick = this.now();
        if (this.moveWatchAt < 0) {
            this.moveWatchAt = nowTick;
            this.moveWatchX = this.entity.m_20185_();
            this.moveWatchZ = this.entity.m_20189_();
            return;
        }
        if (nowTick - this.moveWatchAt < 20) {
            return;
        }
        this.moveWatchAt = nowTick;
        double dx = this.entity.m_20185_() - this.moveWatchX;
        double dz = this.entity.m_20189_() - this.moveWatchZ;
        this.moveWatchX = this.entity.m_20185_();
        this.moveWatchZ = this.entity.m_20189_();
        double movedSqr = dx * dx + dz * dz;
        boolean groundNormal = !this.entity.isReviving() && !this.entity.isDying()
                && !this.entity.isIntro() && !this.entity.isFarewell()
                && !com.maidsmart.combat.MaidFlightKit.isGliding(this.entity)
                && !this.entity.m_20161_()
                && this.entity.m_20089_() == net.minecraft.world.entity.Pose.STANDING;
        // 0.8~8 格/秒：排除原地抖动与传送/指令位移
        if (!groundNormal || movedSqr < 0.64D || movedSqr > 64.0D) {
            this.moveNoAnimChecks = 0;
            return;
        }
        if (((net.minecraft.world.entity.LivingEntity) this.entity).f_267362_
                .m_267731_() < 0.05F) {
            if (++this.moveNoAnimChecks >= 2) {
                this.moveNoAnimChecks = 0;
                this.resetAllLayers();
                com.maidsmart.tool.PromaidLog.log("动画看门狗",
                        "平移无走路动作 → 九层复位");
            }
        } else {
            this.moveNoAnimChecks = 0;
        }
    }

    /** R1369：动画探针间隔（拍）与判死次数 */
    private static final int PROBE_INTERVAL = 20;
    private static final int PROBE_STUCK = 2;
    private int probeAt;
    private int probeStale;
    private String probeLast = "";

    /** R1380：每段姿势看门狗——换段整层复位；段内装饰层 clip 连续 3 次对不上也强制复位 */
    private static final int POSE_CHECK_GAP = 20;
    private static final int POSE_OFF_LIMIT = 3;
    private int lastPosePhase = -1;
    private int poseCheckAt;
    private int poseOffChecks;

    /** R1492：副手看门狗——使用 / 挥击持续太久即判残留，客户端旗标直接清掉 */
    private static final int OFFHAND_CHECK_GAP = 10;
    private static final int OFFHAND_USE_MAX = 120;
    private static final int OFFHAND_SWING_MAX = 40;
    private int offhandCheckAt;
    private int offhandUseAt = -1;
    private int offhandSwingAt = -1;
    private int offhandSwingTick = -1;
    private int offhandClears;

    /**
     * R1375 / R1378：旧模型 的待机小动作与胜利表情（纯客户端表现，不参与任何判定）。
     * <p>R1378 起**只留一个打哈欠**：那些可爱小动作（beg / extra5 / extra6）整段撤掉，
     * 平时就是模型自己的 idle（闲逛），隔 30~50 秒偶尔打个哈欠（{@code extra2}：
     * 双手抬到脸前、头微偏，1.5 秒）。胜负只保留 {@code game_win}——客户端看到段位
     * 从战斗态掉回 0 态即视为这一场结束，摆一次胜利姿势。
     */
    private static final String YAWN_CLIP = "extra2";
    private static final int YAWN_TICKS = 40;
    private static final String BOOK_CLIP = "boss_idle_read_book";
    private static final int BOOK_TICKS = 92;
    private static final int YAWN_GAP = 600;
    private static final int YAWN_GAP_JITTER = 400;
    /** R1383：入场鞠躬（与 INTRO_TICKS 等长）；R1402 起复活改播 angel_revive */
    private static final String INTRO_CLIP = "boss_intro_bow";
    /** R1558：停战鞠躬窗口 = 一个 bow 循环（与入场 INTRO_TICKS 同长）；60 拍会显示两次 */
    private static final int OUTCOME_TICKS = 30;
    private String flourishClip = "";
    private int flourishUntil;
    private int flourishNext;
    private String outcomePose = "";
    private int outcomeUntil;
    /** R1558：停战鞠躬只播一遍——LOOP 会在 60 拍窗口里把 bow 重播两次 */
    private boolean outcomeOnce;
    private int lastPhaseIndex = -1;
    /** R1701：最近一次处于死亡演出的拍——死亡收尾时不再补一个鞠躬后摇。 */
    private int lastDyingAt = -1000;

    private static String clipOf(AnimationController<?> controller) {
        var animation = controller.getCurrentAnimation();
        return animation == null ? "-" : animation.animationName;
    }

    /**
     * R1774：叠加层统一出口——clip 不存在时立刻停层，不能让控制器保留上一条循环。
     * TLM 的 setAnimation 在缺 clip 时静默 return，旧队列/旧 clip 原样保留，这是姿势卡死的直接来源。
     */
    private PlayState playLayer(AnimationController<AngelAnimatable> controller, String name,
                                ILoopType loop) {
        if (this.getAnimation(name) == null) {
            controller.clearAnimationCache();
            return PlayState.STOP;
        }
        controller.setAnimation(new AnimationBuilder().addAnimation(name, loop));
        return PlayState.CONTINUE;
    }

    /** 空中姿势：落地后这几个必须立刻让位给走 / 站（女仆落地即回走路，同一条规矩） */
    private static boolean airClip(String name) {
        if (name != null && name.startsWith("flight_")) {
            return true;
        }
        return "swim".equals(name) || "swim_stand".equals(name)
                || "fuchong".equals(name) || "elytra_fly".equals(name)
                || "boss_elytra_fly_p4".equals(name) || "boss_elytra_fly_p6".equals(name)
                || "boss_sniper_elytra_reload".equals(name);
    }

    /**
     * R1370：看门狗（替掉 R1369 的「clip 跟姿态对不上」那一条——两者一致时它永远不响，
     * 而「每帧重播、停在第 0 帧」恰恰是这种自洽的卡死）。判据改成三条硬条件：
     * 主层 STOPPED、脚下是地面却还挂着空中姿势、主层 clip 与期望姿势不一致。
     */
    private void probeAndHeal(String expected) {
        int tick = this.now();
        if (tick - this.probeAt < PROBE_INTERVAL) {
            return;
        }
        this.probeAt = tick;
        String main = clipOf(this.mainCtrl);
        // death 是 hold_on_last_frame，播完停住是正常的；其余层必须一直在跑
        // R1558：停战鞠躬是一次性姿势，播完 STOPPED 属正常——别让看门狗当成卡死重播
        boolean stopped = !this.entity.isDying() && !this.outcomeOnce
                && this.mainCtrl.getAnimationState() == AnimationState.STOPPED;
        boolean grounded = this.entity.m_20096_() && !this.entity.m_20069_();
        boolean groundStuck = grounded && (airClip(main) || airClip(this.mainPose));
        boolean mismatch = !"-".equals(main) && !main.equals(expected);
        String summary = "主=" + main + " 期望=" + expected
                + " 用=" + clipOf(this.useCtrl) + " 挥=" + clipOf(this.swingCtrl)
                + " 持=" + clipOf(this.holdCtrl) + " 法=" + clipOf(this.castCtrl);
        if (!summary.equals(this.probeLast)) {
            this.probeLast = summary;
            com.maidsmart.tool.PromaidLog.log("动画探针", summary
                    + " 段=" + this.entity.getPhase().index() + " 滑翔=" + this.gliding()
                    + " 状态=" + this.mainCtrl.getAnimationState());
        }
        if (!stopped && !groundStuck && !mismatch) {
            this.probeStale = 0;
            return;
        }
        if (++this.probeStale < PROBE_STUCK) {
            return;
        }
        this.probeStale = 0;
        com.maidsmart.tool.PromaidLog.log("动画看门狗", "主层=" + main + " 期望=" + expected
                + " 状态=" + this.mainCtrl.getAnimationState() + " 落地=" + grounded
                + " 段=" + this.entity.getPhase().index() + " → 九层硬重载");
        this.resetAllLayers();
    }

    /**
     * R1380：每段姿势看门狗。两件事：
     * <ol>
     *   <li>换段 → 九层整体复位（装备 / 任务 / 姿态全换了，上一段的 clip 不能带过去）；</li>
     *   <li>段内每 20 拍核对装饰层该不该挂光环 / 翅膀——连续 3 次不对就强制复位，
     *       对应实机里"这一段该有翅膀却没有""上一段的姿态卡住了"。</li>
     * </ol>
     */
    private void tickPoseWatchdog() {
        // R1939：按有效战斗姿态段位（含切磋 6~8 段临时 2 段）比较，切姿态立即清九层。
        int phase = this.entity.combatStylePhase();
        if (phase != this.lastPosePhase) {
            this.lastPosePhase = phase;
            this.poseOffChecks = 0;
            // R1938：换段（含 9→0 回零）一律复位九层；否则 9 段飞行/持枪层残留会让 0 态走路卡顿。
            this.resetAllLayers();
            com.maidsmart.tool.PromaidLog.log("姿势看门狗", "换段 " + phase + " → 九层复位");
            return;
        }
        int tick = this.now();
        if (phase <= 0 || tick - this.poseCheckAt < POSE_CHECK_GAP) {
            return;
        }
        this.poseCheckAt = tick;
        if (this.entity.isDying() || this.entity.isIntro() || this.entity.isReviving()
                || this.entity.isFarewell()) {
            this.poseOffChecks = 0;
            return;
        }
        String want = this.gearClipName();
        String got = clipOf(this.gearCtrl);
        if (want.equals(got)) {
            this.poseOffChecks = 0;
            return;
        }
        if (++this.poseOffChecks < POSE_OFF_LIMIT) {
            // 先要求下一拍重载（多半是缓存把新 clip 当成"没变化"跳过了）
            this.gearCtrl.markNeedsReload();
            return;
        }
        this.poseOffChecks = 0;
        this.resetAllLayers();
        com.maidsmart.tool.PromaidLog.log("姿势看门狗", "第 " + phase + " 段装饰层=" + got
                + " 应为=" + want + " → 九层复位");
    }

    /**
     * R1492：副手看门狗。客户端「使用中 / 用副手」两位旗标偶尔会停在 true 清不掉，
     * 挥击标志也可能卡住，副手动画就会一直循环。每 10 拍核一次：副手使用超过 6 秒、
     * 或挥击超过 2 秒仍未结束，判为残留 → 清客户端旗标 / 挥击标志并停层。
     */
    private void tickOffhandWatchdog() {
        int tick = this.now();
        if (tick - this.offhandCheckAt < OFFHAND_CHECK_GAP) {
            return;
        }
        this.offhandCheckAt = tick;
        if (this.entity.getPhase().index() <= 0 || this.entity.isDying()
                || this.entity.isIntro() || this.entity.isReviving() || this.entity.isFarewell()) {
            this.offhandUseAt = -1;
            this.offhandSwingAt = -1;
            return;
        }
        boolean using = this.entity.m_6117_()
                && this.entity.m_7655_() == InteractionHand.OFF_HAND;
        if (!using) {
            this.offhandUseAt = -1;
        } else if (this.offhandUseAt < 0) {
            this.offhandUseAt = tick;
        } else if (tick - this.offhandUseAt > OFFHAND_USE_MAX
                && !(this.entity.m_21211_().m_41720_() instanceof net.minecraft.world.item.ShieldItem)) {
            ItemStack used = this.entity.m_21211_().m_41777_();
            com.maidsmart.client.MaidDrinkPoseClient.clear(this.entity);
            this.useCtrl.clearAnimationCache();
            this.useCtrl.markNeedsReload();
            this.offhandUseAt = -1;
            this.logOffhandClear("使用", used);
        }
        // R1494：挥击卡死主副手都要管——swingTime 不推进超过 2 秒就是残留
        boolean swinging = this.entity.f_20911_;
        if (!swinging) {
            this.offhandSwingAt = -1;
            this.offhandSwingTick = -1;
        } else if (this.offhandSwingAt < 0 || this.entity.f_20913_ != this.offhandSwingTick) {
            this.offhandSwingAt = tick;
            this.offhandSwingTick = this.entity.f_20913_;
        } else if (tick - this.offhandSwingAt > OFFHAND_SWING_MAX) {
            ItemStack held = this.entity.m_21120_(this.entity.f_20912_);
            this.entity.f_20911_ = false;
            this.entity.f_20913_ = 0;
            this.swingCtrl.clearAnimationCache();
            this.swingCtrl.markNeedsReload();
            this.offhandSwingAt = -1;
            this.logOffhandClear("挥击", held);
        }
    }

    /** R1492：残留清理日志限流，避免每 6 秒刷一次 */
    private void logOffhandClear(String what, ItemStack stack) {
        if (++this.offhandClears <= 3 || this.offhandClears % 10 == 0) {
            com.maidsmart.tool.PromaidLog.log("副手看门狗", what + "残留已清 段="
                    + this.entity.getPhase().index() + " 物=" + itemId(stack)
                    + " 次数=" + this.offhandClears);
        }
    }

    /**
     * R1375：旧模型 的待机小动作 + 胜负表情。只在「站定 idle」时插小动作，
     * 任何移动 / 战斗姿势 / 使用物品都直接放行——它只是给 idle 加一点表情，不改行为。
     */
    private String cosmeticPose(String name) {
        int tick = this.now();
        int phase = this.entity.getPhase().index();
        // 段位从战斗态掉回 0 态 = 客户端视角下这一场结束，鞠一躬
        // R1701：死亡演出之后的回零不鞠——那是死亡动画的后摇，不是「这场打完」的收尾
        if (phase == 0 && this.lastPhaseIndex > 0 && tick - this.lastDyingAt > 40
                && this.getAnimation(INTRO_CLIP) != null) {
            this.outcomePose = INTRO_CLIP;
            this.outcomeUntil = tick + OUTCOME_TICKS;
        }
        this.lastPhaseIndex = phase;
        if (!this.outcomePose.isEmpty()) {
            if (tick < this.outcomeUntil && "idle".equals(name)) {
                this.outcomeOnce = true;
                return this.outcomePose;
            }
            if (tick >= this.outcomeUntil) {
                this.outcomePose = "";
            }
        }
        // R1377：待机小动作只在 0 阶段播——战斗里主层偶尔也会回到 idle（站定瞄准 / 等冷却），
        // 那时候冒一个 beg / extra5 就完全不像在打架。战斗段一开始就把这段窗口清掉。
        if (phase != 0) {
            this.flourishClip = "";
            return name;
        }
        if (!"idle".equals(name)) {
            return name;
        }
        if (!this.flourishClip.isEmpty()) {
            if (tick < this.flourishUntil) {
                return this.flourishClip;
            }
            this.flourishClip = "";
        }
        if (tick >= this.flourishNext) {
            boolean book = this.getAnimation(BOOK_CLIP) != null;
            boolean yawn = this.getAnimation(YAWN_CLIP) != null;
            String pick = null;
            int duration = 0;
            if (book && (!yawn || java.util.concurrent.ThreadLocalRandom.current().nextBoolean())) {
                pick = BOOK_CLIP;
                duration = BOOK_TICKS;
            } else if (yawn) {
                pick = YAWN_CLIP;
                duration = YAWN_TICKS;
            }
            if (pick != null) {
                this.flourishClip = pick;
                this.flourishUntil = tick + duration;
                this.flourishNext = tick + duration + YAWN_GAP
                        + this.entity.m_9236_().f_46441_.m_188503_(YAWN_GAP_JITTER);
                return pick;
            }
            this.flourishNext = tick + YAWN_GAP;
        }
        return name;
    }

    /**
     * R2054：R2028 的 flight_* 片段用 MAllbody/AllBody 绕胸口枢轴转身，机身中心留在站立胸口高度
     * （比旧 swim/fuchong 高约 1 格、前后偏约 0.28 格）；这里用根骨平移对齐两套飞行片段，
     * 避免状态切换时整只模型（尤其尾骨）上下/前后错位。单位是动画像素。
     */
    private static final float FLIGHT_BODY_OFFSET_Y = -16.16F;
    private static final float FLIGHT_BODY_OFFSET_Z = -4.48F;

    private AngelAnimatable(EntityBulletAngel angel) {
        super(angel, 20);
        // R2054：切主姿势时未写键的根骨/身体骨立刻归零，避免旧 Root 旋转与新身体旋转叠加一瞬。
        this.getAnimationData().setResetSpeedInTicks(0.01D);
        AngelGeoAssets.ensureLoaded();
        // R1371：女仆的副层（pre_parallel* / parallel*）按 女仆框架 GeckoMaidEntity 的注册方式补齐。
        // 「眨眼 + 尾巴摆动」「长发跟头」「耳朵抖」「眼睛跟随」全写在这些层里，之前一条都没接。
        for (int i = 0; i < 8; i++) {
            this.registerLayer(i, true);
        }
        this.mainCtrl = this.addLayer("main", this::predicate);
        // 装饰控制器：头盔 → 光环，胸甲/鞘翅 → 翅膀（两条各自独立，互不干扰主控制器）
        this.gearCtrl = this.addLayer("gear", this::gearPredicate);
        // 飞行动作：第 4 段起、翅膀可见且离地时，播旧模型 fly 的羽翼摆动
        this.wingCtrl = this.addLayer("wingmove", this::wingPredicate);
        // R1362：旧模型 的物品动作分三层（女仆框架 女仆也是这么分的，见 AnimationManager）：
        // use = 持续使用（拉弓 / 吃 / 喝 / 望远镜 / 号角），swing = 挥击一下，
        // hold = 只是拿在手里。三层都只覆盖手臂/上半身，腿依旧由主控制器驱动。
        // R1372：枪械层整条撤掉——枪不再走任何 tac:* 专用姿势，按普通物品处理。
        this.useCtrl = this.addLayer("use", this::usePredicate);
        this.swingCtrl = this.addLayer("swing", this::swingPredicate);
        this.holdCtrl = this.addLayer("hold", this::holdPredicate);
        // R1362：施法动作最后加（覆盖最上层）。法术外模 / 权威血量的 provider 链会按
        // 当前施法阶段给出 iss:* 动作；模型包已经补齐了整套 iss:*。
        this.castCtrl = this.addLayer("cast", this::castPredicate);
        // R2061：第三阶段重锤下砸专用层（后于持物/施法层，盖住挥臂与常驻翼）。
        this.maceCtrl = this.addLayer("macefall", this::maceFallPredicate);
        // 女仆框架 的 parallel* 排在最末：名字以 parallel_ 开头 → 处理器按「叠加」而不是「覆盖」写骨头
        for (int i = 0; i < 8; i++) {
            this.registerLayer(i, false);
        }
    }

    /** 登记一条控制器（顺手进「整体复位」用的清单）；名字前缀决定覆盖还是叠加 */
    private AnimationController<AngelAnimatable> addLayer(
            String name, AnimationController.IAnimationPredicate<AngelAnimatable> predicate) {
        AnimationController<AngelAnimatable> controller = new AnimationController<>(this, name, 0.0F,
                event -> {
                    // R1376：复活 / 退场期间除主层外一律让位——进复活不会再带着上一段的
                    // 使用 / 挥击 / 施法姿势转圈（主层自己播 idle / death）
                    if (!"main".equals(name)
                            && (this.entity.isReviving() || this.entity.isDying())) {
                        event.getController().clearAnimationCache();
                        return PlayState.STOP;
                    }
                    // R2063：切磋保护开启的 8 段圣咏施法期间只保留 cast 层，避免尾巴/身体被其它层改写。
                    if (!"cast".equals(name) && this.seraphCastActive()) {
                        event.getController().clearAnimationCache();
                        return PlayState.STOP;
                    }
                    return predicate.test(event);
                });
        this.layers.add(controller);
        this.addAnimationController(controller);
        return controller;
    }

    private void registerLayer(int index, boolean pre) {
        String clip = (pre ? "pre_parallel" : "parallel") + index;
        this.addLayer((pre ? "pre_parallel_" : "parallel_") + index + "_controller",
                event -> this.layerPredicate(event, clip));
    }

    /** 副层：模型真有这条 clip 才播（缺的一律 STOP，不刷 女仆框架 那句 "Could not load"） */
    private PlayState layerPredicate(AnimationEvent<AngelAnimatable> event, String clip) {
        if (!this.hasClip(clip)) {
            return PlayState.STOP;
        }
        event.getController().setAnimation(new AnimationBuilder()
                .addAnimation(clip, ILoopType.EDefaultLoopTypes.LOOP));
        return PlayState.CONTINUE;
    }

    /** 模型里真有的副层 clip；第一次用到时扫一遍，缓存为空说明资源还没载入，下次再扫 */
    private boolean hasClip(String name) {
        if (this.clipNames == null) {
            java.util.Set<String> found = new java.util.HashSet<>();
            for (int i = 0; i < 8; i++) {
                for (boolean pre : new boolean[]{true, false}) {
                    String clip = (pre ? "pre_parallel" : "parallel") + i;
                    if (!LAYER_SKIP.contains(clip) && this.getAnimation(clip) != null) {
                        found.add(clip);
                    }
                }
            }
            if (found.isEmpty()) {
                return false;
            }
            this.clipNames = found;
        }
        return this.clipNames.contains(name);
    }

    public static AngelAnimatable of(EntityBulletAngel angel) {
        return CACHE.computeIfAbsent(angel, AngelAnimatable::new);
    }

    /** R1672：幻化风灵的动画实例——沉睡 / 苏醒 / 追击三段（模型自带这三条 clip）。 */
    public static final class SpiritAnimatable
            extends AnimatableEntity<com.maidsmart.angel.AngelRegistry.WindSpirit> {
        private static final java.util.Map<com.maidsmart.angel.AngelRegistry.WindSpirit, SpiritAnimatable>
                SPIRIT_CACHE = new java.util.WeakHashMap<>();
        private final AnimationController<SpiritAnimatable> main;

        private SpiritAnimatable(com.maidsmart.angel.AngelRegistry.WindSpirit spirit) {
            super(spirit, 4);
            AngelGeoAssets.ensureLoaded();
            this.main = new AnimationController<>(this, "spirit", 0.0F, this::predicate);
            this.addAnimationController(this.main);
        }

        public static SpiritAnimatable of(com.maidsmart.angel.AngelRegistry.WindSpirit spirit) {
            return SPIRIT_CACHE.computeIfAbsent(spirit, SpiritAnimatable::new);
        }

        private PlayState predicate(AnimationEvent<SpiritAnimatable> event) {
            int state = this.entity.spiritState();
            if (state == 1) {
                event.getController().setAnimation(new AnimationBuilder()
                        .addAnimation("wind_wake", ILoopType.EDefaultLoopTypes.HOLD_ON_LAST_FRAME));
            } else if (state == 2) {
                event.getController().setAnimation(new AnimationBuilder()
                        .addAnimation("wind_dash_chase", ILoopType.EDefaultLoopTypes.LOOP));
            } else {
                event.getController().setAnimation(new AnimationBuilder()
                        .addAnimation("wind_sleep", ILoopType.EDefaultLoopTypes.LOOP));
            }
            return PlayState.CONTINUE;
        }

        @Override
        public ResourceLocation getModelLocation() {
            return AngelGeoAssets.SPIRIT_MODEL;
        }

        @Override
        public ResourceLocation getTextureLocation() {
            return AngelGeoAssets.SPIRIT_TEXTURE;
        }

        @Override
        public ResourceLocation getAnimationFileLocation() {
            return AngelGeoAssets.SPIRIT_ANIMATION;
        }
    }

    @Override
    public ResourceLocation getModelLocation() {
        return AngelGeoAssets.MODEL;
    }

    @Override
    public ResourceLocation getTextureLocation() {
        return AngelGeoAssets.TEXTURE;
    }

    @Override
    public ResourceLocation getAnimationFileLocation() {
        return AngelGeoAssets.ANIMATION;
    }

    /**
     * 每 tick 采一次真实位移。以前用 {@code getDeltaMovement()} 判速度：贴着墙往前推、
     * 或者被寻路按在原地时速度不为零，就会「原地踏步」。改成「位置真的变了才算在走」。
     * <p>R1373：一拍的位移超过 {@link #TELEPORT_JUMP} 格只可能是传送（她最快也就 3.5 格/拍）。
     * 传送会把上一条位置残留的使用位 / 挥击位 / 滑翔位带过来，姿势就卡在那个动作上——
     * 这里当成一次硬复位：九层重载 + 速度清零，下一拍从基础位移态重新起。
     */
    private void sampleMovement() {
        int tick = this.now();
        if (tick == this.sampledTick) {
            return;
        }
        if (this.sampledTick >= 0 && tick > this.sampledTick) {
            double dx = this.entity.m_20185_() - this.sampledX;
            double dz = this.entity.m_20189_() - this.sampledZ;
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance > TELEPORT_JUMP) {
                this.measuredSpeed = 0.0D;
                this.sampledTick = tick;
                this.sampledX = this.entity.m_20185_();
                this.sampledZ = this.entity.m_20189_();
                com.maidsmart.tool.PromaidLog.log("动画看门狗", "一拍位移 "
                        + String.format(java.util.Locale.ROOT, "%.1f", distance)
                        + " 格 → 视为传送，九层复位");
                this.resetAllLayers();
                return;
            }
            this.measuredSpeed = distance / (tick - this.sampledTick);
        }
        this.sampledTick = tick;
        this.sampledX = this.entity.m_20185_();
        this.sampledZ = this.entity.m_20189_();
    }

    /**
     * 长矛冲锋动作（模组内置 {@code chongci}）：战斗态 + 主手持矛 + 在地面跑动。
     * 判据照 {@code MaidCombatAnimState.chargeConditions} 的客户端可读部分，不用三叉戟那套 use 姿势。
     */
    private boolean chargePose() {
        EntityBulletAngel angel = this.entity;
        if (!angel.getPhase().combat() || angel.m_20159_() || angel.m_20069_()) {
            return false;
        }
        // R1938：切磋 6~8 段临时切 2/3 段姿态时按临时姿态段位选动作，与真实 2/3 段一致。
        int phase = angel.combatStylePhase();
        if (phase != 1 && phase != 2 && phase != 5) {
            // R1488：chongci 只属于持矛段；3/4 是重锤段，客户端装备同步滞后时
            // 手里可能还留着上一段的三叉戟，不能因此播成长矛奔跑。
            return false;
        }
        if (!SpearCoreCompat.isSpear(angel.m_21205_())) {
            return false;
        }
        var motion = angel.m_20184_();
        double horizontal = Math.sqrt(motion.f_82479_ * motion.f_82479_ + motion.f_82481_ * motion.f_82481_);
        // R1358：chongci 是地面持矛冲锋，只在落地跑动时播。第 5 段滑翔段之前也被
        // 这条判据抓走了，空中长矛空袭看起来像在地上冲锋——空中交给 gliding → swim_stand，
        // 俯冲交给 divePose → fuchong。
        // R1774：已经播 chongci 时用更低的退出阈值，避免速度在 0.08 附近每帧翻转。
        boolean charging = "chongci".equals(this.mainPose);
        return angel.m_20096_() && horizontal >= (charging ? 0.05D : 0.08D);
    }

    /**
     * R2070：当前是否处于需要保留 TLM 原手部姿势的冲锋动作。
     * R2068 的待机贴地下移只在待机持握生效，不能叠加到 chongci 冲锋上。
     */
    public boolean chargingPoseActive() {
        return "chongci".equals(this.mainPose) || this.chargePose();
    }

    /**
     * R1774：第 5 段空中全程播鞘翅俯冲 `fuchong`——用户明确要求平飞也用这条，
     * 不再整段空中播 `chongci`。模型没有 `fuchong` 时返回 false，照旧走 swim。
     */
    private boolean airRaidFlightPose() {
        EntityBulletAngel angel = this.entity;
        if (angel.combatStylePhase() != 5 || angel.m_20096_() || angel.m_20159_()
                || angel.isMaidInSittingPose() || angel.m_20069_()) {
            return false;
        }
        if (!SpearCoreCompat.isSpear(angel.m_21205_())
                && !com.maidsmart.combat.MaidFlightKit.isRiptide(angel.m_21205_())) {
            return false;
        }
        if (!com.maidsmart.combat.MaidFlightKit.isFlightTask(angel)
                && !com.maidsmart.combat.SpearAirRaidBehavior.isActive(angel)) {
            return false;
        }
        return this.getAnimation("fuchong") != null;
    }

    /** 第 5 段俯冲：俯角 ≥ 18° 且竖直速度 < −0.05 播 fuchong（女仆同款判据） */
    private boolean divePose() {
        EntityBulletAngel angel = this.entity;
        if (angel.combatStylePhase() != 5 || angel.m_20096_() || angel.m_20159_()
                || angel.m_20069_()) {
            return false;
        }
        if (!SpearCoreCompat.isSpear(angel.m_21205_())
                && !com.maidsmart.combat.MaidFlightKit.isRiptide(angel.m_21205_())) {
            return false;
        }
        return angel.m_146909_() >= 18.0F && angel.m_20184_().f_82480_ < -0.05D;
    }

    /** 第 4 段起（天启羽化）翅膀与光环都归她自己的段位管，不再看装备槽 */
    private boolean ascended() {
        return this.shownPhase() >= 4;
    }

    /**
     * R1421：复活期间就按“下一段”展示——第 3 段倒下时，翅膀在这一段复活里开始展开，
     * 而不是等复活结束进了第 4 段才长。其它状态仍用当前段。
     */
    private int shownPhase() {
        int phase = this.entity.getPhase().index();
        if (this.entity.isReviving() && phase > 0 && phase < 9) {
            return phase + 1;
        }
        return phase;
    }

    /** R1489：天启羽化（第 4 段）离地即展翼飞行，直接播 swim/swim_stand，不看滑翔位。 */
    private boolean wingFlightPose() {
        EntityBulletAngel angel = this.entity;
        return angel.combatStylePhase() == 4 && !angel.m_20096_() && !angel.m_20069_()
                && !angel.m_20159_();
    }

    /**
     * 她此刻算不算「展翼飞行」：**与女仆同一口径**——女仆框架 的滑翔姿势不是看「离没离地」，
     * 而是看同步的滑翔位（飞行任务或共享的第 7 位标志，{@code MaidFlightKit.isFlightVisual}）。
     * R1370：之前只看 {@code !onGround}，而第 4 段起她常被悬停/推进吊在半空、滑翔位早已清掉，
     * 于是落地（甚至贴地悬着）也一直算「在滑翔」，女仆早就切回走路了她却还趴着。
     */
    private boolean gliding() {
        // R1407：0 段（休战 / 收场）绝不播展翼游泳——她这时没有飞行任务，残留的滑翔位不算
        if (this.entity.getPhase().index() <= 0) {
            this.staleGlideAt = -1;
            return false;
        }
        boolean visual = com.maidsmart.combat.MaidFlightKit.isFlightVisual(this.entity)
                && !this.entity.m_20096_() && !this.entity.m_20069_()
                && !this.entity.m_20159_();
        if (!visual) {
            this.staleGlideAt = -1;
            return false;
        }
        // R1405：滑翔位（第 7 位共享标志）还在 = 真在飞；只剩「飞行任务」时，
        // 空中几乎不动超过 2 秒就当作传送/悬停残留，交回 idle 自愈，别再趴着。
        if (com.maidsmart.combat.MaidFlightKit.isGliding(this.entity)
                || this.measuredSpeed >= 0.02D) {
            this.staleGlideAt = -1;
            return true;
        }
        if (this.staleGlideAt < 0) {
            this.staleGlideAt = this.now();
            return true;
        }
        return this.now() - this.staleGlideAt <= 40;
    }

    /**
     * R1803：飞行姿势防卡死——空中连续 2 秒几乎没有水平位移（撞墙贴住、卡在方块边、
     * 客户端收到速度归零）就不再播 {@code fuchong} / swim，先收回 idle。
     * <p>判据只看客户端已有的「每拍真实位移」{@link #measuredSpeed}，不依赖碰撞标志
     * （远端实体在客户端不做 {@code move()}，{@code horizontalCollision} 不可靠）。
     * 重新有位移或落地后计数清零，飞行姿势自然恢复；悬停超过 2 秒也会收一次，
     * 这是有意的取舍：宁可少趴一会儿，也不让撞墙后的展翼姿势永久定格。
     */
    private boolean flightStalled() {
        EntityBulletAngel angel = this.entity;
        if (angel.combatStylePhase() < 4 || angel.m_20096_()
                || angel.m_20159_() || angel.m_20069_()) {
            this.flightStallAt = -1;
            return false;
        }
        if (this.measuredSpeed > 0.03D) {
            this.flightStallAt = -1;
            return false;
        }
        int tick = this.now();
        if (this.flightStallAt < 0) {
            this.flightStallAt = tick;
            return false;
        }
        return tick - this.flightStallAt > 40;
    }

    /**
     * 装饰随装备显隐：头盔 → 光环（{@code TestHalo}），胸甲/鞘翅 → 翅膀（{@code wings}）。
     * 四条动画只对这两根骨头写 scale（0 = 收起来），不碰主控制器的任何骨头。
     * <p>R1357：第 4 段起**不再看胸甲槽**——段位本身就把翅膀/光环打开了。
     * 之前绑在鞘翅上，一旦用 {@code /data merge} 直接把段号跳到 4（没走换段补给），
     * 胸甲槽是空的，翅膀和光环就都不出来。光环同理：天启羽化的头饰不该要求头盔。
     */
    private PlayState gearPredicate(AnimationEvent<AngelAnimatable> event) {
        event.getController().setAnimation(new AnimationBuilder()
                .addAnimation(this.gearClipName(), ILoopType.EDefaultLoopTypes.LOOP));
        return PlayState.CONTINUE;
    }

    /** R1380：这一段该挂的装饰 clip（光环 / 翅膀 / 两者 / 都没有）——与 applyGearVisibility 同一判据 */
    private String gearClipName() {
        boolean halo = this.ascended()
                || !this.entity.m_6844_(net.minecraft.world.entity.EquipmentSlot.HEAD).m_41619_();
        boolean wings = this.ascended();
        return halo ? (wings ? "gear_both" : "gear_halo")
                : (wings ? "gear_wings" : "gear_none");
    }

    /** R1371：头部跟随视线用的缓存（与女仆 GeckoMaidEntity 同款：只缓存「动画摆出来的头」） */
    private final org.joml.Vector2f headRot = new org.joml.Vector2f();

    /**
     * 动画跑完后强制装饰骨显隐：不只依赖 scale 关键帧，避免控制器没命中时翅膀仍挂在身上。
     * R1357：第 4 段起一律显示（翅膀/光环不再依赖胸甲、头盔），1~3 段一律收起。
     * <p>R1371：顺带把**女仆那两段最终骨骼覆盖**补上——头部跟随视线、女仆框架 的硬编码动画层
     * （泳姿 / 激流 + 本模组的摸头、抱抱情绪）。这两段只有 女仆框架 的 GeckoMaidEntity 走得到，
     * 天使有自己的 AnimatableEntity，之前整条都没接。
     */
    @Override
    public boolean setCustomAnimations(AnimationContext<?> context, AnimationEvent<?> event) {
        boolean posed = super.setCustomAnimations(context, event);
        this.applyFlightBodyPlacement();
        this.applyMaidLayers(event, posed);
        this.applyGearVisibility((float) this.getCurrentTick(event));
        return posed;
    }

    /** R2054：把 R2028 flight_* 的身体绕胸枢轴姿态平移到旧飞行片段同一机身高度。 */
    private void applyFlightBodyPlacement() {
        if (this.mainPose == null || !this.mainPose.startsWith("flight_")) {
            return;
        }
        AnimatedGeoModel model = this.getCurrentModel();
        if (model == null) {
            return;
        }
        AnimatedGeoBone root = model.bones().get("Root");
        if (root == null) {
            return;
        }
        root.addPositionY(FLIGHT_BODY_OFFSET_Y);
        root.addPositionZ(FLIGHT_BODY_OFFSET_Z);
    }

    /** R1371：把女仆的两段后处理接到天使身上（判据与顺序逐字照 GeckoMaidEntity） */
    private void applyMaidLayers(AnimationEvent<?> event, boolean posed) {
        AnimatedGeoModel model = this.getCurrentModel();
        if (model == null) {
            return;
        }
        EntityModelData data = null;
        for (Object extra : event.getExtraData()) {
            if (extra instanceof EntityModelData found) {
                data = found;
                break;
            }
        }
        if (data != null) {
            this.updateHead(data, model, posed);
        }
        // R1451：滑翔时 女仆框架 的硬编码层会把「高速位移」当成跑步，双臂一直甩；
        // 展翼姿势已经由 swim/swim_stand 负责，这里整层让位，落地后再接回来。
        // R1495：3/4 段她常被速度/传送吊着，limbSwing 不推进，硬编码层会把四肢压成静止。
        int shown = this.shownPhase();
        if (this.gliding() || shown == 3 || shown == 4) {
            return;
        }
        com.github.tartaricacid.touhoulittlemaid.client.animation.HardcodedAnimationManger
                .playGeckoMaidAnimation(this.entity, model, event.getLimbSwing(),
                        event.getLimbSwingAmount(),
                        (float) this.now() + event.getPartialTick(),
                        data == null ? 0.0F : data.netHeadYaw,
                        data == null ? 0.0F : data.headPitch);
    }

    /** 头随视线转：缓存这一拍动画摆出来的头，再叠加视线俯仰/偏航（弧度） */
    private void updateHead(EntityModelData data, AnimatedGeoModel model, boolean posed) {
        AnimatedGeoBone head = model.head();
        if (head == null) {
            return;
        }
        if (posed) {
            this.headRot.set(head.getRotationX(), head.getRotationY());
        }
        // R1938：开火期间模型整体转向目标，头部不再叠加相对服务器体位的偏航修正，避免扭头。
        float firingHeadYaw = com.maidsmart.angel.AngelFrostwing.isFiring(this.entity)
                ? 0.0F : data.netHeadYaw;
        head.setRotationX(this.headRot.x + (float) Math.toRadians(data.headPitch));
        head.setRotationY(this.headRot.y + (float) Math.toRadians(firingHeadYaw));
    }

    private void applyGearVisibility(float time) {
        AnimatedGeoModel model = this.getCurrentModel();
        if (model == null) {
            return;
        }
        boolean halo = this.ascended()
                || !this.entity.m_6844_(net.minecraft.world.entity.EquipmentSlot.HEAD).m_41619_();
        int now = this.now();
        int phase = this.shownPhase();
        int current = this.entity.getPhase().index();
        boolean reviving = this.entity.isReviving();
        boolean wings = phase >= 4;
        boolean firstSight = this.seenPhase < 0;
        if (!wings) {
            this.seenPhase = phase;
            this.reviveAt = -1;
            this.wingAt = -1;
            this.pairBAt = -1;
            this.pairCAt = -1;
            this.wingBaseRot.clear();
        } else {
            this.seenPhase = phase;
        }
        // R1421：复活前半段先把翼收在背后，进度过半后才显形并旋转展开；
        // 半路进游戏时按 70% 估算，避免当众从零再长一遍。
        float unfold = 1.0F;
        if (reviving) {
            if (this.reviveAt < 0) {
                this.reviveAt = firstSight
                        ? now - (int) (AngelRules.REVIVE_TICKS * 0.70F) : now;
            }
            float rp = Math.min(1.0F,
                    (now - this.reviveAt) / (float) AngelRules.REVIVE_TICKS);
            unfold = Math.min(1.0F, Math.max(0.0F, (rp - 0.50F) / 0.42F));
            unfold = unfold * unfold * (3.0F - 2.0F * unfold);
        } else {
            this.reviveAt = -1;
        }
        boolean mainNew = reviving && current < 4 && phase >= 4;
        boolean bNew = reviving && current < 5 && phase >= 5;
        boolean cNew = reviving && current < 7 && phase >= 7;
        // R1706：光环跟主翼同一根进度杆——翅膀没开始展 = 完全隐形，展到哪浓到哪，
        // 展满即满；3→4 以外的任何时刻（含 5/7 段副翼复活、战斗结束前常驻）都是 1。
        this.haloAlpha = (halo && mainNew) ? unfold : 1.0F;
        forceBone(model, "TestHalo", halo);
        applyHaloPose(model, halo, time);
        this.applyWingRoot(model, wings, mainNew ? unfold : 1.0F, mainNew);
        // R1402：炽天使六翼——中、下两对同样归这一段管
        // R1406：4 段主翼、5 段上副翼、7 段下副翼；
        // R1421：前半段藏着，后半段从背后转到展开位；副翼同样只展开一次。
        this.applyWingPair(model, "b", wings && phase >= 5, bNew ? unfold : 1.0F, bNew);
        this.applyWingPair(model, "c", wings && phase >= 7, cNew ? unfold : 1.0F, cNew);
    }

    /** R1421：主翼在复活后半段从背后折起 → 展开；只旋转肩骨，不改整体缩放。 */
    private void applyWingRoot(AnimatedGeoModel model, boolean on, float progress, boolean isNew) {
        String[] bones = {"ysmGlowrightwing", "ysmGlowwingro", "ysmGlowleftwing", "ysmGlowwingro2"};
        if (!on || (isNew && progress <= 0.001F)) {
            forceBone(model, "wings", false);
            for (String name : bones) {
                forceBone(model, name, false);
                this.wingBaseRot.remove(name);
            }
            return;
        }
        AnimatedGeoBone root = model.bones().get("wings");
        if (root != null) {
            root.setHidden(false, false);
            root.setScale(1.0F, 1.0F, 1.0F);
        }
        for (String name : bones) {
            forceBone(model, name, true);
        }
        foldWing(model, "ysmGlowrightwing", -1, 72.0F, progress);
        foldWing(model, "ysmGlowwingro", -1, 55.0F, progress);
        foldWing(model, "ysmGlowleftwing", 1, 72.0F, progress);
        foldWing(model, "ysmGlowwingro2", 1, 55.0F, progress);
    }

    /** R1406 / R1421：一对副翼的显隐 + 折叠展开；固定倍率只负责把两对翼展拉齐。 */
    private void applyWingPair(AnimatedGeoModel model, String tag, boolean on,
                               float progress, boolean isNew) {
        String rootName = "wings_" + tag;
        String[] bones = {rootName,
                "ysmGlowrightwing_" + tag, "ysmGlowwingro_" + tag,
                "ysmGlowleftwing_" + tag, "ysmGlowwingro2_" + tag};
        if (!on || (isNew && progress <= 0.001F)) {
            for (String name : bones) {
                forceBone(model, name, false);
                this.wingBaseRot.remove(name);
            }
            return;
        }
        // 原模型下对只有上对的约 2/3；固定倍率只补尺寸差，不参与“长大”。
        float target = "b".equals(tag) ? 1.12F : 1.72F;
        AnimatedGeoBone root = model.bones().get(rootName);
        if (root != null) {
            root.setHidden(false, false);
            root.setScale(target, target, target);
        }
        for (String name : bones) {
            if (!rootName.equals(name)) {
                forceBone(model, name, true);
            }
        }
        foldWing(model, "ysmGlowrightwing_" + tag, -1, 72.0F, progress);
        foldWing(model, "ysmGlowwingro_" + tag, -1, 55.0F, progress);
        foldWing(model, "ysmGlowleftwing_" + tag, 1, 72.0F, progress);
        foldWing(model, "ysmGlowwingro2_" + tag, 1, 55.0F, progress);
    }

    /**
     * R1421：把一侧翼骨绕 Y 轴向背后折。右翼（x 负）取负角、左翼（x 正）取正角，
     * 展开进度从 0 → 1，折角从满角 → 0。基准旋转只取一次，展开完成后清掉，
     * 让 wing_flap 重新接管骨骼。
     */
    private void foldWing(AnimatedGeoModel model, String name, int side,
                          float degrees, float progress) {
        if (progress >= 1.0F) {
            this.wingBaseRot.remove(name);
            return;
        }
        AnimatedGeoBone bone = model.bones().get(name);
        if (bone == null) {
            return;
        }
        float[] base = this.wingBaseRot.get(name);
        if (base == null) {
            base = new float[]{bone.getRotationX(), bone.getRotationY(), bone.getRotationZ()};
            this.wingBaseRot.put(name, base);
        }
        float fold = (float) Math.toRadians(degrees) * (1.0F - progress) * side;
        bone.setRotationX(base[0]);
        bone.setRotationY(base[1] + fold);
        bone.setRotationZ(base[2]);
    }

    private static void forceBone(AnimatedGeoModel model, String name, boolean visible) {
        AnimatedGeoBone bone = model.bones().get(name);
        if (bone == null) {
            return;
        }
        // R1358：第二个参数是「连子骨头一起藏」。翅膀的羽毛全挂在 wings 的子骨头
        // （ysmGlowrightwing / ysmGlowwingro …）上，wings 自己一个方块都没有——
        // 之前这里恒传 true，等于「显示 wings、但把它的孩子全藏了」，所以只看得见光环。
        bone.setHidden(!visible, !visible);
        float scale = visible ? 1.0F : 0.0F;
        bone.setScale(scale, scale, scale);
    }

    /**
     * R1491 / R1494：光环在头顶斜上方，模型里已把 {@code TestHalo} 绕 X 后倾 62°
     * （运行时写旋转会被动画层覆盖，改为烘进几何）；这里只做位置与 2.2 秒周期的轻微浮动。
     * 位置单位与 pivot 相同（模型像素，渲染时 /16），缩放只收 0.85。
     */
    private static void applyHaloPose(AnimatedGeoModel model, boolean visible, float time) {
        AnimatedGeoBone halo = model.bones().get("TestHalo");
        if (halo == null) {
            return;
        }
        float bob = visible ? (float) Math.sin(time * 0.14F) * 0.55F : 0.0F;
        halo.setPosition(0.0F, 2.9F + bob, -8.2F);
        if (visible) {
            halo.setScale(0.85F, 0.85F, 0.85F);
        }
    }

    /** R1918：除复活/死亡外不额外管制翅膀，始终由常驻自动扑棱动画接管。 */
    private PlayState wingPredicate(AnimationEvent<AngelAnimatable> event) {
        if (this.entity.isReviving() || this.entity.isDying() || this.mainPoseOwnsWings()) {
            return PlayState.STOP;
        }
        event.getController().setAnimation(new AnimationBuilder()
                .addAnimation("wing_flap", ILoopType.EDefaultLoopTypes.LOOP));
        return PlayState.CONTINUE;
    }

    /** 基础位移态：只有这几拍才让「拿着的东西」覆盖手臂，避免盖掉冲锋 / 俯冲 / 滑翔 */
    private boolean basePose() {
        return "idle".equals(this.mainPose) || "walk".equals(this.mainPose)
                || "run".equals(this.mainPose) || "jump".equals(this.mainPose);
    }

    /** 退场 / 亮相 / 复活 / 送别期间不叠加物品动作 */
    private boolean busyPose() {
        return this.entity.isDying() || this.entity.isIntro() || this.entity.isReviving()
                || this.entity.isFarewell();
    }

    /** R1383：这几段里手里的东西正在被整体换掉，图层干脆不画（见 {@code AngelHeldLayer}） */
    public boolean holdItemsHidden() {
        return this.busyPose();
    }

    /** 注册名分类：拔刀剑 / 御币；其余返回空串 */
    private static String specialKind(ItemStack stack) {
        String id = itemId(stack);
        if (id.startsWith("slashblade")) {
            return "slashblade";
        }
        if ("touhou_little_maid:hakurei_gohei".equals(id)
                || "touhou_little_maid:sanae_gohei".equals(id)) {
            return "gohei";
        }
        return "";
    }

    /** 女仆框架 的 use 分类口径：先看 UseAnim，再看御币 */
    private static String useKind(ItemStack stack) {
        if (stack.m_41619_()) {
            return null;
        }
        // R2060：专武长矛恢复 UseAnim.NONE 给玩家端自定义动画，但天使仍按原版长矛使用动作。
        if (stack.m_41720_() instanceof com.maidsmart.combat.AngelSpearItem) {
            return "spear";
        }
        return switch (stack.m_41720_().m_6164_(stack)) {
            case BOW -> "bow";
            case DRINK -> "drink";
            case EAT -> "eat";
            case SPYGLASS -> "spyglass";
            case TOOT_HORN -> "goat_horn";
            case SPEAR -> "spear";
            default -> "gohei".equals(specialKind(stack)) ? "gohei" : null;
        };
    }

    /** 手持姿势分类（旧模型 的 hold_mainhand:* / hold_offhand:shield） */
    private static String holdKind(ItemStack stack) {
        if (stack.m_41619_()) {
            return null;
        }
        Item item = stack.m_41720_();
        if (item instanceof AxeItem) {
            return "axe";
        }
        // R1439：重锤（1.21 原版 / 1.20.1 trials 移植）按重型武器拿——否则 holdKind
        // 返回 null，hold_predicate 整段 STOP，模型手臂停在基础姿势上，看起来就像
        // 「拿着重锤站着不动」。挥击也走 swing:axe（重劈）。
        if (com.maidsmart.combat.MaidMaceSmashBehavior.isMace(stack)) {
            return "axe";
        }
        if (SpearCoreCompat.isSpear(stack)) {
            return "spear";
        }
        // R1383：三叉戟（第 2 段那把激流三叉戟）按长矛拿——第 1 段的长矛姿势直接复用
        if (item instanceof net.minecraft.world.item.TridentItem) {
            return "spear";
        }
        if (item instanceof SwordItem) {
            return "sword";
        }
        if (item instanceof BowItem) {
            return "bow";
        }
        if (item instanceof FishingRodItem) {
            return "fishing";
        }
        if (item instanceof ShieldItem) {
            return "shield";
        }
        return "slashblade".equals(specialKind(stack)) ? "slashblade" : null;
    }

    private static String itemId(ItemStack stack) {
        var id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        return id == null ? "" : id.toString();
    }

    /** R1362：持续使用物品（拉弓 / 吃 / 喝 / 望远镜 / 吹号角 / 举矛），覆盖手臂 */
    private PlayState usePredicate(AnimationEvent<AngelAnimatable> event) {
        // R1774：喂食同步位优先——蛋糕不可食用时原版 use 链起不来，这一口固定播进食 clip。
        if (this.entity.isFeedingAnim()) {
            if (this.busyPose()) {
                return PlayState.STOP;
            }
            // R1779：按服务端实际放的那只手播——不能在放好之后按“主手是否为空”反推
            //（那时主手已被这一口填满，恒为假，就会出现拿蛋糕啃空气）
            String feedClip = this.entity.isFeedingOffhand()
                    ? "use_offhand:eat" : "use_mainhand:eat";
            return this.playLayer(event.getController(), feedClip,
                    ILoopType.EDefaultLoopTypes.LOOP);
        }
        // R1774：使用中但 getUseItem() 已空 = 客户端残留态（TLM 的 stopUsingItem 不清旗标），
        // 旧版会一直播通用 use_offhand；空手直接停层，交回主层。
        if ((!this.entity.m_6117_() || this.entity.m_21211_().m_41619_())
                || this.busyPose()) {
            return PlayState.STOP;
        }
        boolean main = this.entity.m_7655_() == InteractionHand.MAIN_HAND;
        // R1403：盾牌是纯机制装备（不可见）。女仆框架 近战会在 8 格内反复
        // startUsingItem(OFF_HAND)，use_offhand 循环看起来就是「一直在挥盾手」；
        // 盾偶尔被换到主手时同样整段让位。副手吃东西 / 喝药仍照常。
        boolean offhandShield = this.entity.m_21206_().m_41720_()
                instanceof net.minecraft.world.item.ShieldItem;
        boolean staleShieldUse = offhandShield && !main
                && useKind(this.entity.m_21211_()) == null;
        if (this.entity.m_21211_().m_41720_() instanceof net.minecraft.world.item.ShieldItem
                || staleShieldUse) {
            // R1462：客户端 stopUsingItem 不清同步旗标，副手盾的旧使用态会被
            // 动画层一直读到。这里连同两位旗标一起清掉，别让它循环。
            if (this.entity.m_6117_()) {
                com.maidsmart.client.MaidDrinkPoseClient.clear(this.entity);
            }
            return PlayState.STOP;
        }
        ItemStack stack = this.entity.m_21120_(main ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
        String kind = useKind(stack);
        String name;
        if (main) {
            name = kind == null ? "use_mainhand" : "use_mainhand:" + kind;
            if ("goat_horn".equals(kind)) {
                name = "use_mainhand$minecraft:goat_horn";
            }
        } else {
            name = ("eat".equals(kind) || "drink".equals(kind)) ? "use_offhand:" + kind : "use_offhand";
        }
        return this.playLayer(event.getController(), name, ILoopType.EDefaultLoopTypes.LOOP);
    }

    /** R1362：挥击一下（swing:axe / swing:sword / swing:spear / swing:fishing_rod / swing_hand） */
    private PlayState swingPredicate(AnimationEvent<AngelAnimatable> event) {
        if (!this.entity.f_20911_ || this.busyPose() || this.gliding()) {
            return PlayState.STOP; // R1451：滑翔中不播挥臂，手臂交给展翼姿势
        }
        boolean main = this.entity.f_20912_ == InteractionHand.MAIN_HAND;
        ItemStack stack = this.entity.m_21120_(main ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
        if (stack.m_41720_() instanceof net.minecraft.world.item.ShieldItem) {
            return PlayState.STOP; // R1403：不可见的盾牌不播挥臂（任一手）
        }
        String kind = holdKind(stack);
        int posePhase = this.entity.combatStylePhase();
        if (main && (posePhase == 3 || posePhase == 4)) {
            kind = "axe"; // R1488：重锤段固定持锤手型，不吃客户端装备同步滞后
        }
        String name;
        if (main) {
            if ("fishing".equals(kind)) {
                name = "swing:fishing_rod";
            } else if ("axe".equals(kind) || "sword".equals(kind) || "spear".equals(kind)) {
                name = "swing:" + kind;
            } else {
                name = "swing_hand";
            }
        } else {
            name = "fishing".equals(kind) ? "swing_offhand:fishing_rod" : "swing_offhand";
        }
        if (this.entity.f_20913_ == 0) {
            event.getController().markNeedsReload(); // 新的一下挥击从头播
        }
        return this.playLayer(event.getController(), name, ILoopType.EDefaultLoopTypes.PLAY_ONCE);
    }

    /** R1362：只是拿在手里（矛 / 剑 / 斧 / 弓 / 钓竿 / 盾 / 拔刀剑） */
    private PlayState holdPredicate(AnimationEvent<AngelAnimatable> event) {
        if (this.entity.f_20911_ || this.entity.m_6117_()
                || this.busyPose() || !this.basePose()) {
            return PlayState.STOP;
        }
        String kind = holdKind(this.entity.m_21205_());
        int posePhase = this.entity.combatStylePhase();
        if (posePhase == 3 || posePhase == 4) {
            kind = "axe"; // R1488：重锤段固定持锤手型，不吃客户端装备同步滞后
        }
        String name = kind == null ? null : "hold_mainhand:" + kind;
        // R1403：副手盾牌不再进 hold_offhand:shield——它不可见，手臂也不该为它摆姿势
        if (name == null) {
            return PlayState.STOP;
        }
        return this.playLayer(event.getController(), name, ILoopType.EDefaultLoopTypes.LOOP);
    }

    /** R1925：待机翻书小动作是否正在播放（供右手书稿图层判断）。 */
    public boolean readingBook() {
        return BOOK_CLIP.equals(this.flourishClip);
    }

    /**
     * R2072：第三阶段下落/第四阶段俯冲砸击播放「坠星落锤」。
     * 第四阶段在俯冲准备状态 1 即提前起播，1.8 倍速并保持到完整 2.1 秒动作结束；
     * 第三阶段仍为上升让位、下落状态 2 起播 42 拍并在落地后播完收招。
     */
    private PlayState maceFallPredicate(AnimationEvent<AngelAnimatable> event) {
        int leap = com.maidsmart.angel.AngelStateNetworking.leapStateOf(this.entity.m_19879_());
        int phase = this.entity.combatStylePhase();
        int tick = this.now();
        if (phase == 3) {
            this.maceCtrl.setAnimationSpeed(1.0D);
            if (leap == 1 && this.lastLeapVisual != 1) {
                this.lastLeapVisual = 1;
                this.macePoseEndAt = -1;
                event.getController().clearAnimationCache();
                return PlayState.STOP;
            }
            if (leap == 2 && this.lastLeapVisual != 2) {
                this.macePoseEndAt = tick + MACE_FALL_TICKS;
                event.getController().markNeedsReload();
            }
        } else if (phase == 4) {
            boolean startDive = leap == 1 && this.lastLeapVisual != 1;
            boolean startSmash = leap == 2 && this.lastLeapVisual != 2;
            if (this.macePoseEndAt < 0 && (startDive || startSmash)) {
                this.macePoseEndAt = tick + MACE_FALL_TICKS_P4;
                this.maceCtrl.setAnimationSpeed(MACE_FALL_SPEED_P4);
                event.getController().markNeedsReload();
            }
        } else {
            this.lastLeapVisual = leap;
            this.macePoseEndAt = -1;
            this.maceCtrl.setAnimationSpeed(1.0D);
            return PlayState.STOP;
        }
        this.lastLeapVisual = leap;
        if (this.macePoseEndAt < 0 || tick >= this.macePoseEndAt) {
            this.macePoseEndAt = -1;
            this.maceCtrl.setAnimationSpeed(1.0D);
            return PlayState.STOP;
        }
        return this.playLayer(event.getController(), "seraph_fall",
                ILoopType.EDefaultLoopTypes.PLAY_ONCE);
    }

    /**
     * R1362：施法动作。逐字对照 女仆框架 的 {@code predicateMagicCastingAnimation}：
     * 每个 provider 给出当前阶段，拿到 builder 就播；阶段从 START/CASTING 之外进入时
     * 强制重载，让一次新的施法从头播；阶段结束后等收招动作播完再停。
     */
    private PlayState castPredicate(AnimationEvent<AngelAnimatable> event) {
        // R2044：恢复独立施法层，只在 6~9 段空中 / 滑翔时用 R2028 批准的持弓 / 持枪圣咏动作。
        int id = this.entity.m_19879_();
        int spell = com.maidsmart.angel.AngelStateNetworking.castSpellOf(id);
        int serial = com.maidsmart.angel.AngelStateNetworking.castSerialOf(id);
        if (spell <= 0 || serial <= 0) {
            this.seenCastSerial = -1;
            this.castEndAt = -1;
            this.castAlign.clip = null;
            return PlayState.STOP;
        }
        String clip = this.airCastClip(spell);
        if (clip == null) {
            this.castAlign.clip = null;
            return PlayState.STOP;
        }
        int tick = this.now();
        if (serial != this.seenCastSerial) {
            this.seenCastSerial = serial;
            int elapsed = Math.max(0, com.maidsmart.angel.AngelStateNetworking.castElapsedOf(id));
            int duration = com.maidsmart.angel.AngelSpellAnimations.durationTicks(spell);
            this.castEndAt = tick + Math.max(1, duration - elapsed);
            event.getController().markNeedsReload();
            this.scheduleAlign(this.castAlign, clip, elapsed);
        }
        if (this.castEndAt >= 0 && tick > this.castEndAt) {
            return PlayState.STOP;
        }
        PlayState state = this.playLayer(event.getController(), clip,
                ILoopType.EDefaultLoopTypes.PLAY_ONCE);
        this.applyAlign(event.getController(), this.castAlign, clip);
        return state;
    }

    /** R2044：6~9 段空中施法片段名（持弓 / 持枪按实际主手与霜翼状态选择）。 */
    private String airCastClip(int spell) {
        int phase = this.entity.combatStylePhase();
        if (phase < 6 || phase > 9) {
            return null;
        }
        if (this.entity.m_20096_() || this.entity.m_20159_() || this.entity.m_20069_()) {
            return null;
        }
        int id = this.entity.m_19879_();
        if (com.maidsmart.angel.AngelStateNetworking.duelOf(id)
                && com.maidsmart.angel.AngelRules.duelProtection()) {
            // R2061：切磋保护开启且玩家切磋时，悬空施法改用 R2026 会话的 8 段圣咏动作。
            String seraph = com.maidsmart.angel.AngelSpellAnimations.seraphClip(spell);
            if (seraph != null && this.getAnimation(seraph) != null) {
                return seraph;
            }
        }
        boolean bow = this.entity.m_21205_().m_41720_() instanceof net.minecraft.world.item.BowItem;
        boolean gun = com.maidsmart.angel.AngelFrostwing.isActive(this.entity);
        if (!bow && !gun) {
            return null;
        }
        String clip = com.maidsmart.angel.AngelSpellAnimations.flightClip(spell, bow);
        return clip != null && this.getAnimation(clip) != null ? clip : null;
    }

    /** R2063：切磋保护且玩家切磋的 8 段圣咏施法窗口内，仅 cast 层可驱动模型。 */
    private boolean seraphCastActive() {
        int id = this.entity.m_19879_();
        int spell = com.maidsmart.angel.AngelStateNetworking.castSpellOf(id);
        if (spell <= 0 || !com.maidsmart.angel.AngelStateNetworking.duelOf(id)
                || !com.maidsmart.angel.AngelRules.duelProtection()) {
            return false;
        }
        int phase = this.entity.combatStylePhase();
        if (phase < 6 || phase > 9) {
            return false;
        }
        if (this.entity.m_20096_() || this.entity.m_20159_() || this.entity.m_20069_()) {
            return false;
        }
        String clip = com.maidsmart.angel.AngelSpellAnimations.seraphClip(spell);
        return clip != null && this.getAnimation(clip) != null;
    }

    private void scheduleAlign(PendingAlign pending, String clip, int offset) {
        pending.clip = clip;
        pending.offset = Math.max(0, offset);
        pending.wait = 1;
    }

    /** 让一段动画从指定拍数开始（服务端给的是已过拍数；下一拍写入 GeckoLib 时钟偏移）。 */
    private void applyAlign(AnimationController<AngelAnimatable> controller,
                            PendingAlign pending, String clip) {
        if (pending.clip == null) {
            return;
        }
        if (!pending.clip.equals(clip)) {
            pending.clip = null;
            return;
        }
        if (pending.wait > 0) {
            pending.wait--;
            return;
        }
        if (pending.clip.equals(clipOf(controller))) {
            controller.tickOffset = (double) this.now() - pending.offset;
            controller.shouldResetTick = false;
        }
        pending.clip = null;
    }

    private void sampleShotSequence() {
        int seq = com.maidsmart.angel.AngelStateNetworking.shotSeqOf(this.entity.m_19879_());
        this.shotTriggeredThisTick = false;
        if (this.seenShotSeq == Integer.MIN_VALUE) {
            this.seenShotSeq = seq;
            return;
        }
        if (seq != this.seenShotSeq) {
            this.seenShotSeq = seq;
            this.lastShotAtTick = this.now();
            this.shotTriggeredThisTick = true;
        }
    }

    private boolean flightShotActive(int ticks) {
        return this.lastShotAtTick >= 0 && this.now() - this.lastShotAtTick < ticks;
    }

    /** 这几条主层片段自带六翼通道，播放时让常驻 wing_flap 让位。 */
    private boolean mainPoseOwnsWings() {
        return "flight_gun_fire".equals(this.mainPose)
                || "flight_bow_fire".equals(this.mainPose)
                || "flight_cycle".equals(this.mainPose)
                || "flight_fire".equals(this.mainPose)
                || "flight_archer".equals(this.mainPose);
    }

    private int mainAlignOffset(String name) {
        if ("flight_cycle".equals(name)) {
            int remaining = com.maidsmart.angel.AngelStateNetworking.frostwingReloadTicksOf(this.entity.m_19879_());
            return Math.max(0, Math.min(57, 57 - remaining));
        }
        return 0;
    }

    /**
     * R1777：天使覆盖层——只列女仆基座没有对应谓词的状态：
     * 俯冲 / 第 5 段空中全程（{@code fuchong}）、地面持矛冲锋（{@code chongci}）、
     * 展翼与滑翔（复用女仆基座的 {@code swim}/{@code swim_stand} 迟滞）。
     * 返回 {@code null} = 交回 {@link TlmMaidPose} 基座。
     */
    private String sniperPose(double speed) {
        if (this.getAnimation("boss_sniper_fly_idle") == null) {
            return null;
        }
        boolean firing = com.maidsmart.combat.MaidFlightCombatBehavior.gunAiming(this.entity)
                || com.maidsmart.angel.AngelFrostwing.isFiring(this.entity)
                || this.entity.m_6117_() || this.entity.f_20911_;
        if (firing && this.getAnimation("boss_sniper_fly_fire") != null) {
            return "boss_sniper_fly_fire";
        }
        boolean moving = "boss_sniper_fly_move".equals(this.mainPose);
        double threshold = moving ? 0.012D : 0.03D;
        if (speed > threshold && this.getAnimation("boss_sniper_fly_move") != null) {
            return "boss_sniper_fly_move";
        }
        return "boss_sniper_fly_idle";
    }

    /** R1967：7 阶段（禁忌咒言）切磋/非切磋都持弓，统一走 4/5 段旧动作；6/8/9 段仍走狙击/鞘翅枪动作。 */
    private boolean phase7Bow() {
        return this.entity.combatStylePhase() == 7;
    }

    /** R1921：仅 p6+ 正式滑翔用专用鞘翅飞行动画；p4/p5 与 7 段持弓回退女仆基座 swim/swim_stand。 */
    private String elytraFlyPose() {
        // R1938：按战斗姿态段位选滑翔/持枪姿势；6 段临时切 2 段三叉戟时不走鞘翅枪姿态。
        int phase = this.entity.combatStylePhase();
        if (phase >= 6 && !this.phase7Bow() && this.getAnimation("boss_elytra_fly_p6") != null) {
            return "boss_elytra_fly_p6";
        }
        return null;
    }

    private String angelOverlayPose(double speed) {
        if (this.divePose()) {
            return "fuchong";
        }
        if (this.airRaidFlightPose()) {
            return "fuchong";
        }
        if (this.chargePose()) {
            return "chongci";
        }
        int phase = this.entity.combatStylePhase();
        // R2044：6~9 段空中使用 R2028 批准的动作（持枪瞄准/逐发后坐/换弹，7 段持弓）。
        if (this.gliding()) {
            int id = this.entity.m_19879_();
            if (phase >= 6 && phase <= 9 && !this.phase7Bow()) {
                int reloadTicks = com.maidsmart.angel.AngelStateNetworking.frostwingReloadTicksOf(id);
                if (reloadTicks > 0 && this.getAnimation("flight_cycle") != null) {
                    return "flight_cycle";
                }
                if (this.flightShotActive(18) && this.getAnimation("flight_gun_fire") != null) {
                    return "flight_gun_fire";
                }
                if (this.getAnimation("flight_gun_aim") != null) {
                    return "flight_gun_aim";
                }
            } else if (phase == 7) {
                boolean machineGun = !(com.maidsmart.angel.AngelStateNetworking.duelOf(id)
                        && com.maidsmart.angel.AngelRules.duelProtection());
                if (!machineGun && this.flightShotActive(19)
                        && this.getAnimation("flight_bow_fire") != null) {
                    return "flight_bow_fire";
                }
                if (this.getAnimation("flight_bow_draw") != null) {
                    return "flight_bow_draw";
                }
            }
        }
        // R1924：p6+ 开火/拉栓/换弹优先于滑翔姿势；滑翔中用专用鞘翅拉栓/换弹动画。
        if (phase >= 6 && !this.phase7Bow()
                && com.maidsmart.angel.AngelFrostwing.isFiring(this.entity)) {
            if (this.gliding() && !this.flightStalled()
                    && this.getAnimation("boss_sniper_elytra_reload") != null) {
                return "boss_sniper_elytra_reload";
            }
            if (this.getAnimation("boss_sniper_fly_fire") != null) {
                return "boss_sniper_fly_fire";
            }
        }
        // R1921：p6+ 真滑翔用专用鞘翅飞行动画；p4/p5 恢复女仆基座 swim/swim_stand。
        if (this.gliding()) {
            String elytra = this.elytraFlyPose();
            if (elytra != null) {
                return elytra;
            }
            if (phase >= 4 && (phase < 6 || this.phase7Bow())) {
                return TlmMaidPose.swimClip(speed, this.mainPose);
            }
        }
        if (phase >= 6 && !this.phase7Bow()) {
            String sniper = this.sniperPose(speed);
            if (sniper != null) {
                return sniper;
            }
        }
        if (this.flightStalled() && this.getAnimation("idle") != null) {
            return "idle";
        }
        if (this.wingFlightPose() || this.gliding()) {
            return TlmMaidPose.swimClip(speed, this.mainPose);
        }
        return null;
    }

    private PlayState predicate(AnimationEvent<AngelAnimatable> event) {
        // R1663：传送后的动作重建（指令 / 刷怪蛋召回）先做，再进常规看门狗
        this.tickTeleportRebuild();
        // R1798：位移在变但走路动画不动 → 强制重建
        this.tickMoveNoAnimWatchdog();
        // R1380：先跑每段姿势看门狗（换段复位 / 装饰层卡住强制复位），再算这一拍的姿势
        this.tickPoseWatchdog();
        // R1492：副手使用 / 挥击的残留旗标每 10 拍清一次
        this.tickOffhandWatchdog();
        // R1368：复活开始的瞬间整体复位（服务端同拍清空装备），姿势从 idle 重新起
        boolean reviving = this.entity.isReviving();
        if (reviving && !this.wasReviving) {
            this.resetAllLayers();
        }
        this.wasReviving = reviving;
        // 退场：R1402 起是「升天」而不是倒地（播完停在最后一帧，实体 3 秒后消失）
        if (this.entity.isDying()) {
            // R1701：记下死亡演出的最后一拍，死亡收尾的「胜负鞠躬」要跳过
            this.lastDyingAt = this.now();
            // R1681：切磋被打败只播倒地，非切磋仍然升天
            // R1702：倒地演出二选一——默认「更多动画」fear_retreat_fall（被手打退摔倒，1.5 秒动画 + 3 秒定格，难过表情），手册可切回星之魔女 death
            boolean duelFall = com.maidsmart.angel.AngelStateNetworking.duelOf(this.entity.m_19879_());
            boolean witchDeath = com.maidsmart.config.MaidSmartConfig.MISC_ANGEL_DUEL_DEATH_STAR_WITCH.get();
            String deathClip = duelFall
                    ? (witchDeath ? "angel_duel_fall" : "angel_duel_fear_fall")
                    : "boss_ascend";
            this.mainPose = deathClip;
            event.getController().setAnimation(new AnimationBuilder()
                    .addAnimation(deathClip, ILoopType.EDefaultLoopTypes.HOLD_ON_LAST_FRAME));
            this.probeAndHeal(deathClip);
            return PlayState.CONTINUE;
        }
        // R1419：主动送别——鞠一躬，播完就散（复用入场那套 angel_bow）
        boolean farewell = this.entity.isFarewell();
        if (farewell && !this.wasFarewell) {
            this.farewellBowed = false;
        }
        this.wasFarewell = farewell;
        if (farewell) {
            if (!this.farewellBowed) {
                // R1441：只播一遍——LOOP 会在 2.5 秒的送别里把 bow 重播两次
                this.farewellBowed = true;
                this.mainPose = INTRO_CLIP;
                event.getController().markNeedsReload();
                event.getController().setAnimation(new AnimationBuilder()
                        .addAnimation(INTRO_CLIP, ILoopType.EDefaultLoopTypes.PLAY_ONCE));
                this.probeAndHeal(INTRO_CLIP);
                return PlayState.CONTINUE;
            }
            // 鞠完保持站姿，等 farewellTicks 走完由服务端移除
            if (!"idle".equals(this.mainPose)) {
                this.mainPose = "idle";
                event.getController().markNeedsReload();
            }
            event.getController().setAnimation(new AnimationBuilder()
                    .addAnimation("idle", ILoopType.EDefaultLoopTypes.LOOP));
            return PlayState.CONTINUE;
        }
        // 开场亮相：先鞠一躬，再进第 1 段（{@code angel_bow} 是随模型一起注册的入场姿势）
        if (this.entity.isIntro()) {
            this.mainPose = INTRO_CLIP;
            event.getController().setAnimation(new AnimationBuilder()
                    .addAnimation(INTRO_CLIP, ILoopType.EDefaultLoopTypes.LOOP));
            this.probeAndHeal(INTRO_CLIP);
            return PlayState.CONTINUE;
        }
        if (this.entity.isReviving()) {
            // R1402：复活不再原地转圈——蜷身 → 抬头 → 展臂 → 升起（angel_revive，8 秒整段）
            this.mainPose = "angel_revive";
            event.getController().setAnimation(new AnimationBuilder()
                    .addAnimation("angel_revive", ILoopType.EDefaultLoopTypes.LOOP));
            this.probeAndHeal("angel_revive");
            return PlayState.CONTINUE;
        }
        this.sampleMovement();
        this.sampleShotSequence();
        // R1666：实体不再 tick 时补推行走动画（传送后腿卡死只平移）
        this.driveWalkAnimationIfStalled();
        double speed = this.measuredSpeed;
        boolean hurt = this.entity.f_20916_ > 0;
        if (!hurt) {
            this.attackedTicks = 0;
        }
        // R1494：受击姿势只在站定时播，且一次连续受伤最多 20 拍；移动/飞行先走
        // jump/walk/run，否则被连打时会一直 attacked，腿不动、整个人平移。
        // R1792：0 态被锚点钉在地面，但客户端没收到落地判定时 onGround 一直是 false，
        // 主层就会选 swim_stand（看起来永远悬空）。持久标签不同步到客户端，
        // 所以按「0 态且不在复活」判待机落地：0 态没有飞行任务，不该退化成 swim 姿势。
        boolean idleGrounded = this.entity.getPhase().index() <= 0
                && !this.entity.isReviving();
        // R1795：1~3 段地面战若客户端 onGround 失真，会永久播 jump/swim_stand。
        // 非飞行/滑翔且竖直速度接近 0 时按落地处理；4 段起真正飞行仍走原判定。
        boolean combatGrounded = this.entity.getPhase().combat()
                && this.entity.combatStylePhase() <= 3
                && !this.entity.isReviving()
                && !com.maidsmart.combat.MaidFlightKit.isFlightVisual(this.entity)
                && Math.abs(this.entity.m_20184_().f_82480_) < 0.08D;
        boolean grounded = this.entity.m_20096_() || idleGrounded || combatGrounded;
        boolean attackedAllowed = hurt && this.attackedTicks < ATTACKED_MAX_TICKS
                && speed <= 0.012D && grounded && !this.entity.m_20069_();
        // R1777：天使覆盖层（fuchong / chongci / 展翼 swim）优先，未命中交给 TLM 基座表。
        String name = this.angelOverlayPose(speed);
        if (name == null) {
            name = TlmMaidPose.select(attackedAllowed, this.entity.m_20069_(),
                    grounded, this.entity.isMaidInSittingPose(),
                    speed, this.mainPose);
        }
        if (TlmMaidPose.ATTACKED.equals(name)) {
            this.attackedTicks++;
        }
        // R1382：与 女仆框架 同口径——每拍都把「此刻该播的 clip」重新下发一次，控制器自己判等
        // （builder 相同且没要求重载时是 no-op），我们这边不再叠去抖和风暴锁。
        // R1375：旧模型 的待机小动作与胜负表情（只改表现）
        // R1558：停战鞠躬（结果姿势）只播一遍；其它姿势照旧循环
        this.outcomeOnce = false;
        name = this.cosmeticPose(name);
        // R1774：主层也要有缺件回退——TLM 的 setAnimation 缺 clip 时静默保留上一条循环，
        // mainPose 却已经记账成新名字，看门狗会一直认为“主 == 期望”而永远不修。
        if (this.getAnimation(name) == null) {
            String fallback = this.getAnimation("idle") != null ? "idle" : "swim_stand";
            if (!name.equals(this.lastMissingPose)) {
                this.lastMissingPose = name;
                com.maidsmart.tool.PromaidLog.log("动画缺件", "主层 clip=" + name
                        + " 不存在 → 回退 " + fallback);
            }
            name = fallback;
        }
        boolean shotRestart = this.shotTriggeredThisTick
                && ("flight_gun_fire".equals(name) || "flight_bow_fire".equals(name));
        if (!name.equals(this.mainPose) || shotRestart) {
            // R1366：换动作时强制从头播，否则循环动作会停在上一段的中途姿势（看起来像卡住）
            // R2044：逐发后坐片段在每次实际发射时重播；换弹按剩余 57 拍对齐。
            if (!name.equals(this.mainPose)) {
                this.mainPose = name;
            }
            event.getController().markNeedsReload();
            this.scheduleAlign(this.mainAlign, name, this.mainAlignOffset(name));
        }
        event.getController().setAnimation(new AnimationBuilder().addAnimation(name,
                this.outcomeOnce ? ILoopType.EDefaultLoopTypes.PLAY_ONCE
                        : ILoopType.EDefaultLoopTypes.LOOP));
        this.applyAlign(event.getController(), this.mainAlign, name);
        this.probeAndHeal(name);
        return PlayState.CONTINUE;
    }
}
