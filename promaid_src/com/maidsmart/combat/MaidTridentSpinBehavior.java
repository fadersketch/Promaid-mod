package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.mixin.LivingEntitySpinAccessor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * ＋ 早期内部五百三十八【把它做成一条独立的攻击链路】。
 */
public class MaidTridentSpinBehavior extends Behavior<EntityMaid> {

    // R1227：一次真正的突进（范围与灵活性）——三处一起改：
    //   ① 起手距离写死 6 格 → 配置 combat.riptideDashRange（默认 10）；放宽的只是"这一拍允不允许冲"，
    //      起手时机仍是她的攻击时机，不会重演"从十格开外一路冲过去"。
    //   ② 途中转向：每 tick 朝目标当前位置修正 STEER_BLEND（0.35），目标横移 / 绕柱时会跟着拐弯；
    //      目标瞬移或绕墙时仍可能落空（要的是"追得上走位"，不是"必中"）。
    //   ③ 越过之后顺势穿出（PASS_THROUGH_KEEP × FOLLOW_THROUGH_TICKS 拍），落点在她身后三四格；
    //      竖直上限 0.35 → 0.55、硬直 10 → 8。收招日志带"位移 N 格"，范围够不够照它对数。

    /** 一次旋转的持续 tick（原版是 20；这里收到 16，收招更快、不显得"卡在原地转"） */
    private static final int SPIN_TICKS = 16;
    /** 早期内部六百三十三 的 {@code FLIGHT_SPIN_TICKS} 已在早期内部六百四十 删掉——推进剂整套
     *  （动作时长 / 推力窗口 / 力度）都搬进了 {@link MaidRiptideBoost}，这里再留一份就是两处口径。
     *  【R1183】RECOVER_TICKS 20 → 10：一秒硬直让每次接敌只放得出一记旋转，0.5 秒与武器冷却同量级。
     *  【R1227】10 → 8：硬直仍在攻击冷却之内，但"这次冲完要缓一下"的顿感已经明显变轻。
     *  【R1229】8 → 2：R1228 起平A被静默，这 8 tick 的硬直直接变成"站着等下一下"。
     *  【R1232】2 → 0：僵直彻底去掉——收招只清标志位，下一拍就能再起手（连冲）。 */
    private static final int RECOVER_TICKS = 0;
    /**
     * 起手距离（格）的兜底值——实际值读 {@code combat.riptideDashRange}（默认 10 格）。
     * <p>【R1227】写死 6 格时怪退半步就不再触发，加上越过目标就地急停，实战位移只有
     * "目标到她那几格"。放宽的只是**这一拍允不允许起手**——起手时机仍是她的攻击时机
     * （见 {@link #tryStartDash}），所以不会重演"从十格开外一路冲过去"（那是旧口径自己按距离找目标）。
     */
    private static final double DASH_RANGE = 10.0;

    /** 起手距离：配置 {@code combat.riptideDashRange}；读不到用兜底值 */
    private static double dashRange() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIPTIDE_DASH_RANGE.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return DASH_RANGE;
        }
    }
    /**
     * 【R1395】自主"竖向起手"的最低高度差（格）：目标在她**上方或下方**至少这么多时，
     * 才不等挥砍那一记、自己起手一次旋转冲击。
     * <p>需求原文："天使和女仆使用激流三叉戟仍然不会朝上和朝下索敌和冲刺，基本上仍然只能
     * 平冲。而玩家使用是可以向上向下，向斜上向斜下。" 3 格以内的坡坎她走得上、普通近战够得着
     * （那一记仍由 {@link #tryStartDash} 接管）；只有"走不过去的高度差"才值得破例，这条
     * 同时是"不重演早期内部五百四十一 自主索敌"的护栏（见 {@link #m_6114_} 的注释）。
     */
    private static final double AERIAL_MIN_DY = 3.0;
    /**
     * 【R1396】"链式突进"的接敌半径（格）：与空袭任务同一个量级（{@code MaidFlightCombatTask}
     * 的搜索盒是三轴 50）。持激流三叉戟时，目标进了这个圈就按"朝它反复激流"处理：
     * 一次突进能飞二十多格，落地再起一次——用激流自己的位移赶路，而不是走过去。
     */
    private static final double ENGAGE_RANGE = 50.0;
    /**
     * 【R1396】自主起手的最近距离（格）：更近的那一记仍交给挥砍触发
     * （{@code tryStartDash} 在近战距离内接管），不在脚边抢着连发。
     */
    private static final double SELF_MIN_DIST = 4.0;
    /**
     * 【R1397】进入战斗后的维持半径（格）：起手过一次（或者已经锁着目标）之后，接敌圈从
     * {@link #ENGAGE_RANGE} 放到这里——"稍微离远一点就丢仇恨"就是 50 格那一道门。
     * 数值与天使的维持半径同档（{@code AngelTargeting.HOLD}）。
     */
    private static final double HOLD_RANGE = 128.0;
    /** 【R1397】战斗状态记忆（tick）：最后一次起手之后 30 秒内都按 {@link #HOLD_RANGE} 算 */
    private static final int ENGAGED_TICKS = 600;
    /** 【R1397】战斗状态表（UUID → 到期 gameTime）；没有它，目标一跑出 50 格就再也追不上 */
    private static final Map<UUID, Long> ENGAGED_UNTIL = new HashMap<>();
    /**
     * 【R1399】激流的常态节奏：锁上目标之后每 **2 秒**（40 tick）朝它冲一次；命中会立刻刷新
     * 这个冷却（见 {@link #onSpinTouch}），所以"打中了"就是 0.8 秒一记的连冲，"没打中"才等
     * 2 秒再试。R1397 的 10 tick 只是防同拍连发，做不到"常态动作"。
     */
    private static final int AERIAL_GAP = 40;
    /** 【R1395】自主起手的冷却表（挥砍那一记仍看 {@link #READY}，两套互不影响） */
    private static final Map<UUID, Long> AERIAL_READY = new HashMap<>();
    /**
     * R1774：切磋二阶段的三叉戟节奏——收招后至少 30 拍（1.5 秒）才能再起手。
     * 独立于 {@link #AERIAL_READY}：后者会被命中/收招改写，不能承载这条硬间隔。
     */
    private static final int DUEL_TRIDENT_GAP = 30;
    private static final Map<UUID, Long> DUEL_TRIDENT_READY = new HashMap<>();
    /** R1478 诊断：二段自主入口被挡的原因（同原因最多 20 tick 一行） */
    private static final Map<UUID, Long> DASH_DIAG_NEXT = new HashMap<>();
    private static final Map<UUID, String> DASH_DIAG_LAST = new HashMap<>();
    /** 【R1395】"陡上/陡下"判据：|dirY| ≥ 它时，到达看**竖直越过**，不再只看水平点积 */
    private static final double STEEP_DY = 0.5;

    /** 冲量基数：照原版 `3.0f * (1 + 激流等级) / 4.0f` */
    private static final double POWER_BASE = 3.0;
    /**
     * 竖直分量上下限（刻意偏离原版，见类文档差异②）。
     * <p>【R1227】上限 0.35 → 0.55；【R1365】0.55 → 0.90、下限 -0.15 → -0.70：需求方反馈
     * "只能水平锁定和突刺"。方向改成**真三维单位向量**（水平乘 sqrt(1-uy²)，总速度仍等于
     * power），只留"不一头扎地"的保险。
     */
    private static final double MIN_UP = -0.70;
    private static final double MAX_UP = 0.90;
    /**
     * 越过目标之后**顺势穿出**那几拍的速度比例与拍数。
     * <p>【R1227】旧版是 0 = 撞到就停在原地转完剩下的圈：整次突进的位移等于"目标到她那几格"，
     * 读起来像贴脸顶一下，而不是玩家那一记激流。现在越过之后按 {@link #PASS_THROUGH_KEEP} 再滑
     * {@link #FOLLOW_THROUGH_TICKS} 拍，落在她身后三四格（仍在攻击距离边缘）——是突进，不是滑出三十格。
     */
    private static final double PASS_THROUGH_KEEP = 0.55;
    /** 【R1276】越过目标之后的收尾减速：每拍乘这个系数（不再当场把速度归零）。 */
    private static final double COAST_DECAY = 0.68;
    /** 速度比例低于它就不再接管速度（保持当前速度，交给原版摩擦收尾）。 */
    private static final double COAST_MIN = 0.02;
    /** 越过目标后顺势穿出的拍数（速度比例见 {@link #PASS_THROUGH_KEEP}） */
    private static final int FOLLOW_THROUGH_TICKS = 3;
    /**
     * 突进途中的转向比例（0 = 起手时定死方向，1 = 每 tick 直接指向目标）。
     * <p>【R1227】旧版方向在起手那一拍就定死（还带 8 拍提前量）：目标一横移、一绕柱，这次突进
     * 就从它身边擦过去。现在每 tick 朝目标**当前位置**修正 {@code 0.35}——是一道会拐弯的弧线，
     * 不是制导导弹（目标瞬移 / 绕墙时仍可能落空：要的是"追得上走位"，不是"必中"）。
     */
    private static final double STEER_BLEND = 0.35;
    /**
     * 还没越过目标时的最低速度比例。撞人那一 tick 速度会被原版乘以 -0.2，若不每 tick
     * 重新给推力就会出现"撞一下→顿住→再撞"的抖动。
     */
    private static final double APPROACH_MIN_RATIO = 0.30;

    /** 收招硬直到期 gameTime */
    private static final Map<UUID, Long> READY = new HashMap<>();
    /** 正在突进中的女仆 → 本次突进的状态（也是 canStillUse 的依据） */
    private static final Map<UUID, Dash> DASH = new HashMap<>();

    /** 一次突进的全部状态 */
    private static final class Dash {
        /** 剩余 tick */
        int left;
        /** 起手时的 gameTime —— 用来识别"陈旧的突进状态"并自愈（见 canUse 里的注释） */
        final long launchTick;
        /** 起手力度（格/tick，= 原版 3.0×(1+等级)/4）——水平速度 = 它 × 每 tick 的比例 */
        final double power;
        /**
         * R1781：最后一拍真正写进速度的水平分量。收招那一拍 Forge 的原版扫掠早于 brain，
         * 撞怪时会把速度乘 -0.2；finish 用这个值补回，和 1.21.1 的收招动量对齐。
         * 0 = 还没写过速度（起手第一拍前就被打断），不补。
         */
        double lastSpeed;
        /** 当前水平方向（单位向量）：起手时朝目标，之后每 tick 按 {@link #STEER_BLEND} 修正 */
        /** 【R1276】这一拍用的速度比例（越过之后按 COAST_DECAY 逐拍衰减） */
    double coastRatio = PASS_THROUGH_KEEP;
        double dirX;
        double dirZ;
        /** R1365：起手时夹好的竖直方向（-0.70~0.90），维持阶段按这一分量继续爬升/下压；
         *  R1403 起每 tick 也会朝小体型飞行目标微调（不再是 final） */
        double dirY;
        /** 起手坐标（收招时算位移，只用于日志） */
        final double startX;
        final double startY;
        final double startZ;
        /** R2070：路径白莲小路上次采样点与大小交错序号。 */
        double trailLastX;
        double trailLastY;
        double trailLastZ;
        int trailPattern;
        /**
         * 空中起手（早期内部五百四十四）：只由空袭的收翅俯冲那一记传 true。
         * 影响两处——目标到达判据（空中不提前刹住）与坠落伤害清零，见类文档。
         */
        final boolean airborne;
        /** 越过目标时还剩多少 tick（-1 = 还没越过）——穿出动量的计时用 */
        int passedAt = -1;
        /** 本次突进已经结算过的目标（同一枚目标只打一次，与"撞击即收招"的原版口径一致） */
        final Set<UUID> hit = new HashSet<>();

        Dash(long launchTick, double power, double dirX, double dirY, double dirZ, boolean airborne,
             double startX, double startY, double startZ) {
            this.left = SPIN_TICKS;
            this.launchTick = launchTick;
            this.power = power;
            this.dirX = dirX;
            this.dirY = dirY;
            this.dirZ = dirZ;
            this.airborne = airborne;
            this.startX = startX;
            this.startY = startY;
            this.startZ = startZ;
            this.trailLastX = startX;
            this.trailLastY = startY;
            this.trailLastZ = startZ;
        }
    }

    public MaidTridentSpinBehavior() {
        super(java.util.Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /* ==================== 对外口径（近战链路 / 渲染 / 混入都用这些） ==================== */

    /**
     * 主手是不是"能用的激流三叉戟"：三叉戟 + 激流附魔（等级由 {@link MaidFlightKit#isRiptide} 判）
     */
    public static ItemStack spinWeapon(EntityMaid maid) {
        try {
            ItemStack main = maid.m_21205_();
            if (!(main.m_41720_() instanceof net.minecraft.world.item.TridentItem)) {
                return ItemStack.f_41583_;
            }
            return MaidFlightKit.isRiptide(main) ? main : ItemStack.f_41583_;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return ItemStack.f_41583_;
        }
    }

    /** 该任务是否允许激流突进：攻击模式 + 近战空袭（需求原文点名的两种） */
    public static boolean taskAllows(EntityMaid maid) {
        try {
            com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask task = maid.getTask();
            if (task == null) {
                return false;
            }
            ResourceLocation uid = task.getUid();
            if (MaidFlightKit.UID.equals(uid)) {
                return true; // 空袭
            }
            return "touhou_little_maid".equals(uid.m_135827_()) && "attack".equals(uid.m_135815_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /**
     * 【R1228】「只打冲刺」开关（配置 {@code combat.riptideDashOnly}，默认开）。
     */
    public static boolean dashOnly() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIPTIDE_DASH_ONLY.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /**
     * 这一拍是否要**静默掉平A与跳劈**：开关开 + 本链路本来就该接管（{@link #replacesMelee}）+
     * 当前任务就是 女仆框架 的攻击模式。
     * <p>空袭那边不在这里管——它的地面近战与收翅俯冲各有自己的兜底（见 {@code MaidFlightCombatBehavior}）。
     */
    public static boolean silencesPlainMelee(EntityMaid maid) {
        try {
            if (maid == null || !replacesMelee(maid)) {
                return false;
            }
            // R1773：切磋二阶段的 3 秒硬间隔内连平A也不许补——否则等于没削弱
            if (duelCooldownActive(maid)) {
                return true;
            }
            if (!dashOnly()) {
                return false;
            }
            com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask task = maid.getTask();
            if (task == null) {
                return false;
            }
            ResourceLocation uid = task.getUid();
            return "touhou_little_maid".equals(uid.m_135827_()) && "attack".equals(uid.m_135815_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /** R1478：第 2 段天使的激流链——只对她放宽近身续冲，不改变普通女仆与其它阶段。 */
    private static boolean angelRiptide(EntityMaid maid) {
        return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && angel.getPhase() == com.maidsmart.angel.AngelPhase.RIPTIDE;
    }

    /** R1773/R1971：受保护的切磋里的二阶段天使——只有这一种场次吃 3 秒三叉戟硬间隔。 */
    private static boolean duelPhase2(EntityMaid maid) {
        return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && com.maidsmart.angel.AngelRules.duelProtectionFor(angel)
                && angel.getPhase() == com.maidsmart.angel.AngelPhase.RIPTIDE;
    }

    /** R2070：非受保护切磋的二阶段天使，三叉戟使用间隔归零。 */
    private static boolean instantTridentInterval(EntityMaid maid) {
        return angelRiptide(maid) && !duelPhase2(maid);
    }

    /** R1773：切磋二阶段是否仍在收招后的 3 秒硬间隔内（供其它近战兜底路径查询）。 */
    public static boolean duelCooldownActive(EntityMaid maid) {
        try {
            if (maid == null || !duelPhase2(maid)) {
                return false;
            }
            // 突进本身这段也算“上一次攻击未结束”：不许平A在旋转途中插队
            if (DASH.containsKey(maid.m_20148_())) {
                return true;
            }
            return maid.m_9236_().m_46467_()
                    < DUEL_TRIDENT_READY.getOrDefault(maid.m_20148_(), 0L);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /** R1478 诊断：记录二段自主激流被哪一道门挡住；原因变化立刻打，重复最多 20 tick 一行。 */
    private static boolean dashBlocked(EntityMaid maid, String reason) {
        try {
            if (angelRiptide(maid)) {
                long now = maid.m_9236_().m_46467_();
                UUID id = maid.m_20148_();
                boolean changed = !reason.equals(DASH_DIAG_LAST.get(id));
                if (changed || now >= DASH_DIAG_NEXT.getOrDefault(id, 0L)) {
                    DASH_DIAG_LAST.put(id, reason);
                    DASH_DIAG_NEXT.put(id, now + 20L);
                    LivingEntity t = targetOf(maid);
                    LivingEntity brain = null;
                    try {
                        brain = maid.m_6274_().m_21952_(net.minecraft.world.entity.ai.memory.MemoryModuleType.f_26372_)
                                .orElse(null);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
                    }
                    double d2 = t == null ? -1.0D : maid.m_20280_(t);
                    double dy = t == null ? 0.0D : t.m_20186_() - maid.m_20186_();
                    com.maidsmart.tool.PromaidLog.log("二段激流门", com.maidsmart.tool.PromaidLog.nameOf(maid)
                            + " reason=" + reason + " d2=" + String.format(java.util.Locale.ROOT, "%.1f", d2)
                            + " dy=" + String.format(java.util.Locale.ROOT, "%.1f", dy)
                            + " ready=" + (AERIAL_READY.getOrDefault(id, 0L) - now)
                            + " dash=" + DASH.containsKey(id) + " brain=" + (brain != null)
                            + " mob=" + (maid.m_5448_() != null) + " ground=" + maid.m_20096_()
                            + " task=" + (maid.getTask() == null ? "-" : maid.getTask().getUid())
                            + " main=" + maid.m_21205_().m_41720_());
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        return false;
    }

    /**
     * 现在是否该由本链路**取代普通攻击**：开关开 + 这两种任务 + 主手激流三叉戟。
     *
     * 【谁在用】{@code MaidMeleeRiptideMixin}（掐掉 女仆框架 原生近战）与
     * {@link MaidFlightCombatBehavior} 的 `smashHit` / `groundMelee`（空袭的近战落点）。
     * 之所以要带"任务"这一条：不在这两个任务里时（种田/伐木……）她照样要能正常挥砍，
     * 否则拿激流三叉戟种田的女仆会变成不会还手的沙包。
     */
    public static boolean replacesMelee(EntityMaid maid) {
        try {
            if (maid == null || !com.maidsmart.config.MaidSmartConfig.RIPTIDE_DASH_ENABLE.get()) {
                return false;
            }
            // 【R1291】骑乘时她是乘客：突进靠的是她自己的位移，鞍位每拍都会把它抹掉，
            // 于是"只打冲刺"把整段近战静默掉 → 完全不会攻击。这一档交还原版平A。
            if (maid.m_20159_()) {
                return false;
            }
            return taskAllows(maid) && !spinWeapon(maid).m_41619_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /**
     * 供**近战链路**在"本来要挥砍"的那一刻调用：把这一记换成朝目标的旋转冲击。
     *
     * 【地面版】要求她站在地上——女仆框架 原生近战与空袭地面近战这两个入口走这条。
     *
     * @return true = 已经发起突进（调用方按"这次出手了"处理：吃攻击冷却、收尾俯冲）
     */
    public static boolean tryStartDash(ServerLevel level, EntityMaid maid, LivingEntity target) {
        return tryStartDash(level, maid, target, false);
    }

    /**
     * 同 {@link #tryStartDash(ServerLevel, 女仆基类, LivingEntity)}，但可指定**空中起手**。
     *
     * @param airborne true = 允许在空中起手。当前**只有空袭的收翅俯冲那一记**这么传
     *                 （`MaidFlightCombatBehavior.smashHit` 传 `!maid.onGround()`），
     *                 见类文档"早期内部五百四十四：空中那一记"。
     */
    public static boolean tryStartDash(ServerLevel level, EntityMaid maid, LivingEntity target,
                                       boolean airborne) {
        if (maid == null || level == null || target == null || !replacesMelee(maid)) {
            return false;
        }
        UUID id = maid.m_20148_();
        if (DASH.containsKey(id)) {
            return false; // 正在转
        }
        // 【地面起手必须站在地上】早期内部五百四十一：滑翔/腾空时突进会把空袭的状态机（起跳滑翔 →
        // 放烟花助推 → 俯冲）整段搅乱，实机表现就是"女仆突然不会起飞了"。
        // 早期内部五百四十四 只开一个例外：空袭的收翅俯冲（airborne = true，那时她本来就已收翅、
        // 正朝目标砸下去），并且空袭在突进期间会让位——见类文档"空袭让位"。
        if (!airborne && !maid.m_20096_()) {
            return false;
        }
        if (level.m_46467_() < READY.getOrDefault(id, 0L)) {
            return false; // 收招硬直
        }
        if (duelCooldownActive(maid)) {
            return false; // R1773：切磋二阶段 3 秒硬间隔
        }
        if (!target.m_6084_() || !target.m_9236_().equals(level)) {
            return false;
        }
        if (FriendlyFireGuard.isFriendly(maid, target)
                || maid.m_20280_(target) > dashRange() * dashRange()) {
            return false;
        }
        ItemStack weapon = spinWeapon(maid);
        if (weapon.m_41619_()) {
            return false;
        }
        launch(level, maid, target, weapon, airborne);
        return true;
    }

    /**
     * 需求原文："强抬一下激流三叉戟，这个也可以用来起飞/启动飞行跟随，大致代码和孔雀羽扇差不多
     * （只是需要注意一下动作以及还原该激流等级下的矢量）。"
     * 【这一记是什么（早期内部六百四十一 起：拟真烟花）】**启动与行为效果走烟花那条路，
     * 数值照玩家在水里放同一把三叉戟**（用户口径原文："将激流三叉戟在起飞/俯冲/飞行突进的链路
     * 改为拟真烟花，也就是实际上的启动和行为效果走烟花的路线，数值跟玩家在水中使用三叉戟
     * （还要判定附魔等级）一致。但是动作会变成三叉戟的动作，并且对途中敌人造成对应的伤害。"）： 点火之后的每一 tick，把**整个速度矢量**往"视线 × 当前力度"上拉 （{@code v ← v×0.5 + 视线×(力度/2)}——原版挂载烟花的递推形状），力度 {@code 3.0×(1+等级)/4 × 1.3}（六百四十二 的力度调参；I 1.95 / II 2.93 / III 3.90 格/tick） 按**玩家在水里的阻力** ×0.80/tick 递减到滑翔常态为止 ⇒ 行程（按递推式逐 tick 累加） I ≈ 7.6 / II ≈ 12.5 / III ≈ 17.3 格。 同时把原版那一记**旋转动作**摆出来（置标志位 4 + 20 tick 的旋转计数，画面由 Gecko 去重 mixin 负责）、按等级放原版音效（`TRIDENT_RIPTIDE_1/2/3`）、耐久 −1（与投掷共用那一条）； 途中撞到的敌人由 {@link #onSpinTouch} 按原版口径结算伤害。 实现整份搬到了 {@link MaidRiptideBoost#ignite}（四条腿共用一份，不再各写各的）， 本方法只剩"取用口径 + 开关"这一层。 【六百四十/六百四十一 为什么改了两版】六百四十 第一版把这一记写成"隐形烟花" （照原版挂载烟花的递推式、力度打 0.6 折）； 之后改成"力度一分不打折 + 补上玩家的空气阻力"（行程 17/25/33 格）。实测仍然 "起飞特别高、轻松飞出 100 格"——因为那一版**竖直分量不衰减**（只压水平 ×0.92， {@code v.y} 原样写回），而鞘翅滑翔对竖直几乎不设防（×0.98/tick）。六百四十一 起按用户的 设计决定重做：形状回到烟花（每 tick 拉着走、整份可删），数值与阻力都换成"水里"， 竖直也被钉在视线方向上；六百四十二 又按实测把**力度**整体 ×1.3 （"激流三甚至还没有俯冲飞行自己飞得快"）。完整推导见 {@link MaidRiptideBoost} 的类文档。 【为什么不能直接复用 {@link #tryStartDash}】那条是"**朝目标的近战突进**"：方向取她→目标、 速度由本链路每 tick 按比例顶着（撞到就收）、带伤害去重与收招硬直，还要登记 {@link #DASH}。 拿它当推进剂会把飞行跟随的速度接管过去（每 tick 被按 30% 拽慢，等于原地转圈）。 这里**只借动作与力度**：不登记 DASH、不接管寻路、也不进硬直——所以它对空袭状态机是 "透明"的，不需要那边让位。（反过来，突进起手时会把推进剂窗口撤掉——那十几 tick 的速度归 突进，见 {@link #launch}。） 【朝向由调用方负责】原版是玩家自己抬头瞄着放（`AscensionSpell` 那类位移法术同理，见 {@code MaidSpellCastCompat} 里"起飞那一枪会被掰平"的坑）。这里照搬"那个相位该用的朝向" ——空袭起飞用 {@code faceLaunchDirection}（抬头 62°/45°）、飞行跟随用 {@code faceToward} ——本方法**不动她的朝向**。<b>六百四十一 起这条尤其要紧</b>：推进剂每 tick 都按视线拉， 所以"调用方把视线摆在哪儿，她就往哪儿飞"；旧版飞行跟随那一支在点火前多摆了一次 "至少抬头 20°"（`faceToward(aim, true)`），实测就是用户 ④ 说的"三叉戟的朝向并不是主人"。 【旋转撞到实体】不登记 DASH 时，原版 `checkAutoSpinAttack` 撞到实体就会自己收招 （`f_20938_ = 0` 清标志位），那一记伤害由 {@code MaidSpinAttackTouchMixin} 按原版口径结算 ——与玩家"激流冲过去扫到怪"完全一致，不是新增行为。 @return true = 这一口已经点着（调用方按"这一口推进已发生"处理并记自己的冷却）
     */
    public static boolean boostForFlight(ServerLevel level, EntityMaid maid) {
        return boostForFlight(level, maid, true);
    }

    /**
     * 同 {@link #boostForFlight(ServerLevel, 女仆基类)}，但可指定**这一口要不要扣三叉戟耐久**。
     *
     * 【为什么有这个参数（早期内部六百四十）】飞行跟随那边加了"不消耗三叉戟耐久"的省料开关
     * （{@code flightFollow.trident}，与 {@code flightFollow.firework} / {@code flightFollow.elytra}
     * 同一档，需求原文"飞行跟随没有不消耗三叉戟耐久的开关"）。空袭的起飞/抬升/俯冲一律传 true：
     * 那是战斗动作，该扣就扣（那边没有这个开关，也不该有）。
     */
    public static boolean boostForFlight(ServerLevel level, EntityMaid maid, boolean consumeDurability) {
        try {
            if (maid == null || level == null
                    || !com.maidsmart.config.MaidSmartConfig.RIPTIDE_DASH_ENABLE.get()) {
                return false; // 开关沿用「激流三叉戟旋转突进」——关掉它这一条腿也一起退回
            }
            // 早期内部六百三十八/六百三十九：主手/副手/背包都没有时，问精妙背包/旅行者背包要
            // （ignite 内部走 fetchRiptide = 先看身上，再问额外容器）。早期内部六百四十 起主手与副手
            // 重新算数——见 MaidFlightKit.findRiptide 的那段来龙去脉。
            return MaidRiptideBoost.ignite(level, maid, "激流起飞", "激流推进", null, consumeDurability);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /**
     * 现在是否**正在**旋转突进（供空袭让位与"空中禁传送"用，见类文档"空袭让位"）。
     *
     * 【为什么自带过期自愈】突进状态是 static 表：行为没跑到收招（任务切换 / 大脑重建 /
     * 女仆被收回）就会残留。外部一旦按它让位，残留就等于"永久让位"——早期内部五百四十一
     * 的"突然不会起飞"正是这么来的。所以这里与 {@link #m_6114_} 用同一把尺子：
     * 超过一次旋转的时长还在，直接丢掉再回答 false。
     */
    public static boolean isDashing(EntityMaid maid) {
        try {
            return liveDash(maid) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /** 取"有效的"突进状态：不存在 / 已过期（陈旧）都返回 null，并顺手把陈旧的丢掉 */
    private static Dash liveDash(EntityMaid maid) {
        if (maid == null) {
            return null;
        }
        UUID id = maid.m_20148_();
        Dash dash = DASH.get(id);
        if (dash == null) {
            return null;
        }
        try {
            if (maid.m_9236_() instanceof ServerLevel level
                    && level.m_46467_() - dash.launchTick > SPIN_TICKS + 5) {
                DASH.remove(id);
                return null;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        return dash;
    }

    /* ==================== 行为本体（维持器 + 【R1395/R1396】自主起手） ==================== */

    /**
     * 启动条件：① 已经在突进中（把这一记维持到结束）；② 【R1395/R1396】自主起手
     * （竖向够不着、或 {@link #ENGAGE_RANGE} 内的远距离目标，见 {@link #aerialDashWanted}）。
     * <p>挥砍那一记仍由 {@link #tryStartDash} 起手（{@code MaidMeleeRiptideMixin} 与空袭的
     * `groundMelee`）——那条口子没有变。这里新增的是"不等挥砍"的入口：竖向够不着、
     * 或者目标在接敌圈内但不在脚边时，朝它反复激流，用突进本身赶路。
     */
    @Override
    protected boolean m_6114_(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        // 【自愈】陈旧状态只可能由"起手后本行为没能跑起来"留下（任务切换 / 大脑重建 /
        // 女仆被收回）。超过一次旋转的时长还在，就当它是陈旧的直接丢掉 —— 否则她会永久
        // 被判定成"正在突进"，既不能再起手，也会拖住别的链路（早期内部五百四十一 的"换武器也不行"）。
        // 判据与 {@link #isDashing} 共用（liveDash），外部让位与本行为启动口径永远一致。
        return liveDash(maid) != null || aerialDashWanted(level, maid);
    }

    @Override
    protected boolean m_6737_(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        // 1.20.1 的 Behavior.canStillUse 默认返回 false！不覆写的话 tick 永远不执行
        return DASH.containsKey(maid.m_20148_());
    }

    @Override
    protected void m_6735_(ServerLevel level, EntityMaid maid, long gameTime) {
        // 起手只有一条路（tickDriver）：事件驱动与大脑行为都调它，DASH 去重保证一次只出一记。
        tickDriver(maid);
    }

    /**
     * 【R1400】每 tick 的自主起手驱动（由 {@code 女仆 tick 事件} 调，**不依赖大脑调度**）。
     *
     * <p>实机根因：目标在高空时 女仆框架 的 {@code 近战任务} 根本不会被选中（走的是
     * {@code SetWalkTargetFromAttackTargetIfTargetOutOfReach}），本行为的 {@code m_6114_}
     * 一次都不会被问——所以她只会走到目标正下方站着。事件每 tick 必发，这里补那一记；
     * 已经在突进中 / 2 秒 CD 未到 / 不是激流链路，全由 {@link #aerialDashWanted} 挡掉。
     */
    public static void tickDriver(EntityMaid maid) {
        try {
            if (maid == null || !(maid.m_9236_() instanceof ServerLevel level) || level.f_46443_) {
                return;
            }
            UUID id = maid.m_20148_();
            if (angelRiptide(maid) && !DASH.containsKey(id)
                    && level.m_46467_() % 20L == 0L) {
                com.maidsmart.tool.PromaidLog.log("二段驱动", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " tick=" + level.m_46467_() + " ready="
                        + (AERIAL_READY.getOrDefault(id, 0L) - level.m_46467_())
                        + " brain=" + (targetOf(maid) != null)
                        + " mob=" + (maid.m_5448_() != null));
            }
            if (DASH.containsKey(id) || !aerialDashWanted(level, maid)) {
                return;
            }
            // aerialDashWanted 内部已保证目标存在（aerialTarget 找不到会补扫并写回）
            LivingEntity target = targetOf(maid);
            if (target == null) {
                return;
            }
            // R1773：切磋二阶段收招后的 3 秒硬间隔（自主起手也要挡）
            if (duelCooldownActive(maid)) {
                return;
            }
            AERIAL_READY.put(id, level.m_46467_()
                    + (instantTridentInterval(maid) ? 0L : AERIAL_GAP));
            // 【R1397】空中起手也用空中口径（只认"越过"、每拍清坠落距离）：连续突刺时不会在
            // 半空"进 1.5 格就刹住"然后自由落体。地面上那一记仍走地面口径（进 1.5 格收）。
            launch(level, maid, target, spinWeapon(maid), !maid.m_20096_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
    }

    /**
     * 突进期间每 tick 的维持（早期内部五百三十八 加的，五百四十一 收敛过，五百四十四 补空中两条）：
     * <ol>
     *   <li><b>顶住标志位</b>：原版撞到实体就会把 `f_20938_` 清零并清标志，
     *       这里每 tick 把剩余 tick 与标志位重新写回 —— 旋转画面完整放完（见 {@link #SPIN_TICKS}）；</li>
     *   <li><b>顶住速度</b>：原版撞人后速度乘 -0.2，这里按剩余比例重新给推力，
     *       到目标就停住（地面 = 越过它所在横线**或**已到它身边 1.5 格内； 空中 = 只认越过，见 {@link #PASS_THROUGH_KEEP} 与类文档差异①）；</li> <li><b>不许寻路把她拽回去</b>（这一下是"冲过去撞"，不是"走过去"）；</li> <li><b>空中不自我摔伤</b>：重力照常、她是边转边掉的，所以每 tick 清坠落距离 （早期内部五百四十四，见类文档差异③）。</li> </ol> 收招条件：剩余 tick 走完 / 撞到横向方块（原版同款，但起手那一 tick 不判——见下）。 【不动别的东西】早期内部五百四十一：这里**只**管突进自己的速度与旋转，不抢空袭那边的东西。 （空袭侧那 16 tick 的让位由 {@code MaidFlightCombatBehavior} 自己按 {@link #isDashing} 收窄执行——它只跳状态机，起跳/装备维护照旧，因此不会再卡住起飞。）
     */
    @Override
    protected void m_6725_(ServerLevel level, EntityMaid maid, long gameTime) {
        UUID id = maid.m_20148_();
        Dash dash = DASH.get(id);
        if (dash == null) {
            return;
        }
        // R2070：先按上一拍位移铺白莲，收招那一拍也不会漏掉末段路径。
        emitDashLotusTrail(level, maid, dash);
        // 【起手那一 tick 不判撞墙】`f_19862_`（horizontalCollision）反映的是**上一次移动**的
        // 结果：她贴墙起手时那一 tick 还是"撞墙"状态，判了就会刚起手就被取消。跳过首 tick。
        boolean firstTick = dash.left == SPIN_TICKS;
        if (--dash.left <= 0 || (!firstTick && maid.f_19862_)) {
            finish(maid, id, gameTime);
            return;
        }
        LivingEntity target = targetOf(maid);

        // ① 标志位与剩余 tick 顶回去（原版撞人/撞墙的清零由这里覆盖）
        LivingEntitySpinAccessor spin = (LivingEntitySpinAccessor) (Object) maid;
        spin.promaid$setSpinTicks(dash.left);
        spin.promaid$setLivingFlag(4, true);

        // 【R1476】贴脸补结算：地面突进离目标 1.5 格就停，方块形实体（召唤术外模 护柱这类）
        // 的碰撞箱还够不着，扫掠永远碰不到 → 冲到跟前却没伤害、一直重复冲刺。
        // 这里按"撞上去"补一记；与扫掠共用 dash.hit 去重，不会双倍。
        if (target != null && maid.m_20280_(target) <= 9.0D) {
            onSpinTouch(maid, target);
        }

        // ② 方向：每 tick 朝目标**当前位置**修正一点（R1227，灵活性）——目标横移、绕柱时这一记
        //    会跟着拐弯，而不是照起手那一拍的方向一路直冲。
        //    "越过"用**当前**方向判（目标在她背后 = 与运动同向的点积为正）；一旦越过就不再转向，
        //    否则整段会变成绕着她打转。
        boolean arrived = false;
        if (target != null) {
            double tx = maid.m_20185_() - target.m_20185_();
            double tz = maid.m_20189_() - target.m_20189_();
            double ty = maid.m_20186_() - target.m_20186_();
            boolean passed;
            if (Math.abs(dash.dirY) >= STEEP_DY) {
                // 【R1395】陡上/陡下：到达看**竖直越过**。旧版只看水平点积——目标在她正上 /
                // 正下方时水平距离≈0，这一项永远不成立，于是整段 16 tick 都在给竖直推力，
                // 变成"一路火箭上升 / 一头扎进地板"，而不是"朝目标突进一次"。
                // 竖直越过之后走穿出动量（PASS_THROUGH_KEEP），重力自然接管。
                passed = (ty * dash.dirY) >= 0.0;
                arrived = passed || tx * tx + tz * tz + ty * ty <= 2.25;
            } else {
                // 【空中不提前刹住】早期内部五百四十四：地面那条"离它 1.5 格就停住"是为"别顶着怪推"
                // 设计的；空中照用＝停在半空自由落体，而且 1.5 格的距离根本够不到它的碰撞箱，
                // 旋转一整套放完也不结算（见类文档差异①）。空中只认"越过"，于是扫过去必中。
                passed = (tx * dash.dirX + tz * dash.dirZ) > 0.0;
                arrived = passed || (!dash.airborne && tx * tx + tz * tz <= 2.25);
            }
            if (!passed) {
                double dx = -tx;
                double dz = -tz;
                double len = Math.sqrt(dx * dx + dz * dz);
                if (len > 1.0E-4) {
                    dash.dirX += (dx / len - dash.dirX) * STEER_BLEND;
                    dash.dirZ += (dz / len - dash.dirZ) * STEER_BLEND;
                    double n = Math.sqrt(dash.dirX * dash.dirX + dash.dirZ * dash.dirZ);
                    if (n > 1.0E-4) {
                        dash.dirX /= n;
                        dash.dirZ /= n;
                    }
                }
                // 【R1403】竖直方向也追一点：小体型飞行目标会在突进途中上下飘，
                // 旧版只修正水平方向，竖直仍是起手那一拍的值，于是从它头顶/脚底擦过去。
                double dy = target.m_20186_() + target.m_20206_() * 0.5D
                        - (maid.m_20186_() + maid.m_20206_() * 0.5D);
                double d3 = Math.sqrt(len * len + dy * dy);
                if (d3 > 1.0E-4) {
                    double wantY = dy / d3;
                    dash.dirY += (wantY - dash.dirY) * STEER_BLEND * 0.8;
                    dash.dirY = Math.max(-0.92, Math.min(0.92, dash.dirY));
                }
            }
        }
        // ③ 速度：还没越过就按剩余比例继续推（最低 APPROACH_MIN_RATIO，保证冲到底）；越过之后
        //    按 PASS_THROUGH_KEEP 顺势穿出 FOLLOW_THROUGH_TICKS 拍再收。
        //    R1365：竖直分量也不再"只交给原版"——旧版这里把 vy 原样写回，起手抬的那一下
        //    下一拍就被重力吃掉，实际轨迹永远是平的。现在按起手时的 dirY 继续给竖直速度：
        //    dirY≈0（平射）仍走原版重力，|dirY| 越大越贴着起手方向走直线。
        double ratio;
        if (arrived) {
            if (dash.passedAt < 0) {
                dash.passedAt = dash.left; // 记下越过的那一拍
            }
            if (dash.passedAt - dash.left < FOLLOW_THROUGH_TICKS) {
                ratio = PASS_THROUGH_KEEP;
            } else {
                // 【R1276】穿出之后不再"当场归零"（旧版最后几拍是硬停，观感像撞墙）：
                // 每拍按 COAST_DECAY 衰减，掉到 COAST_MIN 以下就不再接管速度，
                // 剩下的交给原版摩擦自然收尾——她是滑停的，不是刹停的。
                ratio = dash.coastRatio * COAST_DECAY;
                if (ratio < COAST_MIN) {
                    ratio = 0.0;
                }
            }
        } else {
            ratio = Math.max(APPROACH_MIN_RATIO, dash.left / (double) SPIN_TICKS);
        }
        if (ratio > 0.0) {
            dash.coastRatio = ratio;
            Vec3 v = maid.m_20184_();
            double speed = dash.power * ratio;
            dash.lastSpeed = speed;
            double blend = Math.min(1.0, Math.abs(dash.dirY) * 1.5);
            double vy = arrived ? v.f_82480_
                    : v.f_82480_ * (1.0 - blend) + dash.dirY * speed * blend;
            maid.m_20256_(new Vec3(dash.dirX * speed, vy, dash.dirZ * speed));
        }
        // 【R1231】模型朝向每拍跟着突进方向走：突进方向会随目标横移一点点修正，而她的
        // body/head 旋转仍由 look control 慢慢追目标——两边错开时，看到的就是"模型冲着别处、
        // 人却往这边冲"。这里把三段旋转一起写死在这一拍的突进方向上。
        faceDash(maid, dash.dirX, dash.dirZ);

        // ③ 空中突进期间不自我摔伤（早期内部五百四十四，见类文档差异③）：反编译实证原版对旋转
        //    突进没有任何"抵消重力/清坠落距离"的处理，所以她是边转边掉的。这里每 tick 清零
        //    （与空袭收翅猛击的收尾同款口径）：落地那一刻只剩当 tick 的 Δy，够不到摔伤阈值。
        if (!maid.m_20096_()) {
            maid.f_19789_ = 0.0f;
        }

        // ④ 这一秒的移动权归突进
        try {
            maid.m_21573_().m_26573_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
    }

    @Override
    protected void m_6732_(ServerLevel level, EntityMaid maid, long gameTime) {
        finish(maid, maid.m_20148_(), gameTime);
    }

    /* ==================== 起手 / 收招 ==================== */

    /** 起手：方向 = 她→目标（竖直夹住）、冲量照原版、置标志位、音效、耐久 −1 */
    private static void launch(ServerLevel level, EntityMaid maid, LivingEntity target, ItemStack weapon,
                               boolean airborne) {
        UUID id = maid.m_20148_();
        int level_ = riptideLevel(weapon);
        double power = POWER_BASE * (1.0 + level_) / 4.0; // ③ 照原版

        // 【R1183】提前量：目标在动的时候，按"它当前速度 × 预计飞行时间"往前推一点。
        // 旧版瞄的是它**这一 tick** 的位置，而这一记要飞 3~5 tick——跑动中的怪就擦身而过，
        // 这正是"难以命中"的来源。只推水平、最多 8 tick。
        double rawDx = target.m_20185_() - maid.m_20185_();
        double rawDz = target.m_20189_() - maid.m_20189_();
        // 【R1403】小体型 / 飞行目标的命中率：瞄准**碰撞箱中心**（脚 + 半高），
        // 且竖直方向同样做提前量。旧版只给水平速度做提前量、竖直取眼睛高度，
        // 幽灵/蝙蝠/恶魂这类上下飘的目标就会被甩在轨迹外。
        double targetCy = target.m_20186_() + target.m_20206_() * 0.5D;
        double rawDy = targetCy - maid.m_20188_();
        double lead = Math.min(10.0,
                Math.sqrt(rawDx * rawDx + rawDy * rawDy + rawDz * rawDz) / Math.max(0.8, power) + 1.0);
        net.minecraft.world.phys.Vec3 tv = target.m_20184_();
        double dx = rawDx + tv.f_82479_ * lead;
        double dy = rawDy + tv.f_82480_ * lead;
        double dz = rawDz + tv.f_82481_ * lead;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-4) {
            len = 1.0;
        }
        double uy = Math.max(MIN_UP, Math.min(MAX_UP, dy / len));
        // R1365：真三维方向——竖直分量占掉 uy 之后，水平只剩 sqrt(1-uy²)，
        // 总速度仍是 power（旧版把水平单独归一化，等于无论目标多高都平推）。
        double uh = Math.sqrt(Math.max(0.0, 1.0 - uy * uy));
        double uxh = dx / len;
        double uzh = dz / len;
        double hlen = Math.sqrt(uxh * uxh + uzh * uzh);
        if (hlen < 1.0E-4) {
            // 【R1397】目标在正上/正下方：水平分量必须是 0。旧版这里补一个 (0,1) 的"假前方"，
            // 于是"朝头顶的敌人冲"变成斜着冲出好几格——实机看起来就是"她根本不冲这个目标"。
            // 纯竖直一记：整份力度都交给 vy（uy 也放开到 ±1，不再被 MAX_UP 压成斜向）。
            uxh = 0.0;
            uzh = 0.0;
            uy = dy >= 0.0 ? 1.0 : -1.0;
            uh = 0.0;
        } else {
            uxh /= hlen;
            uzh /= hlen;
        }

        double vx = uxh * uh * power;
        double vy = uy * power;
        double vz = uzh * uh * power;
        maid.m_5997_(vx, vy, vz); // ④ push = 加在速度上

        // 早期内部六百四十，六百四十一 起口径不变：这一记的速度归突进——把还在跑的
        // **激流推进剂窗口**撤掉。两条腿可能同时在场（背包里一把激流三叉戟当推进剂、主手又是
        // 一把激流三叉戟），而推进剂每 tick 都会把整个速度矢量往"视线 × 当前力度"上拉
        // （六百四十一 起是烟花式递推）：不撤掉的话突进刚指定的速度会被它当场拽偏，突进就冲不出去。
        MaidRiptideBoost.clear(maid);

        // ⑤ 置 tick 数 + 标志位 4
        LivingEntitySpinAccessor spin = (LivingEntitySpinAccessor) (Object) maid;
        spin.promaid$setSpinTicks(SPIN_TICKS);
        spin.promaid$setLivingFlag(4, true);

        DASH.put(id, new Dash(level.m_46467_(), power, uxh, uy, uzh, airborne,
                maid.m_20185_(), maid.m_20186_(), maid.m_20189_()));
        // 【R1397】记 30 秒战斗窗口：这之后接敌圈从 50 放到 128（扫描与起手都读它）
        ENGAGED_UNTIL.put(id, level.m_46467_() + ENGAGED_TICKS);

        // 面向目标（模型自转由渲染器负责，这里只是让她的朝向与突进同向）
        try {
            float yaw = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
            maid.m_146922_(yaw);
            maid.f_19859_ = yaw;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        // 突进期间别再让寻路把她拽回去
        try {
            maid.m_21573_().m_26573_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }

        // ⑦ 音效按等级（原版三选一）+ 耐久扣 1（原版与投掷共用那一条）
        try {
            net.minecraft.sounds.SoundEvent snd = level_ >= 3
                    ? net.minecraft.sounds.SoundEvents.f_12519_
                    : (level_ == 2 ? net.minecraft.sounds.SoundEvents.f_12518_
                                   : net.minecraft.sounds.SoundEvents.f_12517_);
            level.m_5594_(null, maid.m_20183_(), snd, net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        weapon.m_41622_(1, maid, m -> m.m_21166_(EquipmentSlot.MAINHAND));

        com.maidsmart.tool.PromaidLog.log("激流突进", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " 旋转冲击（" + (airborne ? "空中" : "地面") + "起手，激流 " + level_ + " 级，力度 "
                + String.format("%.2f", power) + "，距离 "
                + String.format("%.1f", Math.sqrt(maid.m_20280_(target))) + "，目标 "
                + (target.m_5446_() != null ? target.m_5446_().getString() : target.m_6095_().toString()) + "）");
    }

    /** R2070：把本次突进这一拍的实际位移采样成白莲小路。 */
    private static void emitDashLotusTrail(ServerLevel level, EntityMaid maid, Dash dash) {
        double x = maid.m_20185_();
        double y = maid.m_20186_();
        double z = maid.m_20189_();
        double dx = x - dash.trailLastX;
        double dy = y - dash.trailLastY;
        double dz = z - dash.trailLastZ;
        if (dx * dx + dy * dy + dz * dz < 0.02D) {
            return;
        }
        dash.trailPattern = AngelWeaponHitEffects.spawnTridentLotusTrail(level,
                dash.trailLastX, dash.trailLastY, dash.trailLastZ,
                x, y, z, dash.trailPattern);
        dash.trailLastX = x;
        dash.trailLastY = y;
        dash.trailLastZ = z;
    }

    /**
     * 收招：清状态、留硬直、把旋转计数与标志位一起收掉。
     *
     * 【为什么标志位要显式清】原版只在 `m_21071_`（`checkAutoSpinAttack`）的尾巴里清标志位，
     * 而那个方法**只在 `f_20938_ > 0` 时才被调用**。所以"先把计数清零、等原版自己清标志"
     * 会漏掉：下一 tick 计数已经 ≤ 0，原版那一段整段跳过，标志位就**永远挂着**——
     * 女仆会一直保持平躺自转的姿势。这里必须自己把它清掉。
     */
    private static void finish(EntityMaid maid, UUID id, long gameTime) {
        Dash dash = DASH.remove(id);
        READY.put(id, gameTime + RECOVER_TICKS);
        // R1773：切磋二阶段从收招起算 3 秒，下一次起手不早于这个窗口
        if (dash != null && duelPhase2(maid)) {
            DUEL_TRIDENT_READY.put(id, gameTime + DUEL_TRIDENT_GAP);
        }
        // R1478：二段完整转完后下一拍再起手；被墙/状态提前打断则留 10 拍，防止墙角连发耗耐久。
        if (angelRiptide(maid) && dash != null) {
            // R2070：非切磋/切磋保护关闭时归零；受保护切磋保留 1/10 拍原节奏。
            long delay = instantTridentInterval(maid) ? 0L
                    : (dash.left <= 0 ? 1L : 10L);
            AERIAL_READY.put(id, gameTime + delay);
            com.maidsmart.tool.PromaidLog.log("二段激流节奏", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " finish tick=" + gameTime + " left=" + dash.left + " next=+" + delay
                    + " 位移=" + String.format(java.util.Locale.ROOT, "%.1f",
                    Math.sqrt((maid.m_20185_() - dash.startX) * (maid.m_20185_() - dash.startX)
                            + (maid.m_20186_() - dash.startY) * (maid.m_20186_() - dash.startY)
                            + (maid.m_20189_() - dash.startZ) * (maid.m_20189_() - dash.startZ))));
        }
        try {
            LivingEntitySpinAccessor spin = (LivingEntitySpinAccessor) (Object) maid;
            spin.promaid$setSpinTicks(0);
            spin.promaid$setLivingFlag(4, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        // R1781：收招动量。1.20.1 的原版旋转扫掠在 brain 之前，撞怪那一拍会先把速度乘 -0.2；
        // 本拍走 finish 后不再有下一拍速度重写，若不补回就会"撞到怪就停住"。用最后一拍真正
        // 写进速度的水平分量补回去，等价于 1.21.1 收招时保留的上一拍突进速度。
        if (dash != null && dash.left <= 0 && dash.lastSpeed > 0.0D) {
            Vec3 v = maid.m_20184_();
            maid.m_20256_(new Vec3(dash.dirX * dash.lastSpeed, v.f_82480_,
                    dash.dirZ * dash.lastSpeed));
        }
        // 收招留痕（R1227）：一行写下这次突进实际位移多少格——"范围够不够"以后照这个对数
        if (dash != null) {
            double dx = maid.m_20185_() - dash.startX;
            double dy = maid.m_20186_() - dash.startY;
            double dz = maid.m_20189_() - dash.startZ;
            com.maidsmart.tool.PromaidLog.log("激流突进", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 旋转冲击结束（位移 " + String.format(java.util.Locale.ROOT, "%.1f",
                    Math.sqrt(dx * dx + dy * dy + dz * dz)) + " 格，"
                    + (dash.airborne ? "空中" : "地面") + "起手）");
        }
    }

    /** 当前锁定目标（与项目其它战斗代码同一口径：ATTACK_TARGET 记忆） */
    private static LivingEntity targetOf(EntityMaid maid) {
        try {
            Optional<LivingEntity> t = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
            if (t.isEmpty()) {
                return null;
            }
            LivingEntity e = t.get();
            return e.m_6084_() ? e : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return null;
        }
    }
    /* ==================== 【R1395】竖向自主起手 / 竖直索敌 ==================== */

    /**
     * 这一拍要不要**不等挥砍**、自己朝目标起手一次旋转冲击。三种情形（都只在激流链路里）：
     * ①【R1395】竖向：目标在头顶/脚下 ≥ {@link #AERIAL_MIN_DY} 格——走路够不着；
     * ②【R1396】链式：目标在接敌圈内、且不在脚边（≥ {@link #SELF_MIN_DIST}）——反复激流赶路；
     * ③【R1397】空中：已经飞起来了就允许继续起手，不用等落地（连续突刺）。
     * 接敌圈：**锁上目标后**按维持半径（天使 192 / 女仆 128），没目标时 50；【R1399】
     * 锁上之后每 2 秒（{@link #AERIAL_GAP}）朝目标冲一次，命中立刻刷新这个冷却。
     */
    private static boolean aerialDashWanted(ServerLevel level, EntityMaid maid) {
        if (maid == null || level == null || !replacesMelee(maid)) {
            return dashBlocked(maid, "NOT_RIPTIDE_CHAIN");
        }
        UUID id = maid.m_20148_();
        if (DASH.containsKey(id)) {
            return dashBlocked(maid, "DASH_ACTIVE");
        }
        if (level.m_46467_() < AERIAL_READY.getOrDefault(id, 0L)) {
            return dashBlocked(maid, "AERIAL_CD");
        }
        // R1478：用指令位（同 1.21.1 isOrderedToSit）；姿态位可能被旧存档/外模残留成 true。
        if (maid.m_21825_()) {
            return dashBlocked(maid, "SITTING"); // 坐下待命不是战斗姿态
        }
        LivingEntity target = aerialTarget(level, maid);
        if (target == null || !target.m_6084_() || !target.m_9236_().equals(level)) {
            return dashBlocked(maid, "NO_TARGET");
        }
        double dy = target.m_20186_() - maid.m_20186_();
        double d2 = maid.m_20280_(target);
        double range = engageRange(maid, level.m_46467_());
        if (d2 > range * range) {
            return dashBlocked(maid, "RANGE");
        }
        // 近战距离内（且不是竖向够不着）交给挥砍那一记；二段只打激流，不能交给挥砍。
        if (!angelRiptide(maid) && d2 < SELF_MIN_DIST * SELF_MIN_DIST
                && Math.abs(dy) < AERIAL_MIN_DY) {
            return dashBlocked(maid, "NEAR_SELF");
        }
        // 【R1400】这里不能用 maid.canSee：女仆框架 的实现是查 NEAREST_VISIBLE_LIVING_ENTITIES
        // （MaidNearestLivingEntitySensor 的盒子竖直只有 ±4 格），高空目标永远"看不见"，
        // 于是她锁着目标却从不冲。改成直接射线：只要没有方块挡着就算看得见。
        if (FriendlyFireGuard.isFriendly(maid, target)) {
            return dashBlocked(maid, "FRIENDLY");
        }
        if (isOwnerSide(maid, target)) {
            return dashBlocked(maid, "OWNER_SIDE");
        }
        if (!maid.m_6779_(target)) {
            return dashBlocked(maid, "CAN_ATTACK_FALSE");
        }
        if (!SelfPreservationBehavior.hasSight(maid, target)) {
            return dashBlocked(maid, "NO_SIGHT");
        }
        return true;
    }

    /**
     * 普通女仆不朝"玩家阵营"起手（主人链上任意一层是玩家，含附庸的附庸）：女仆框架 的
     * {@code 攻击任务接口.canAttack} 只挡玩家本人 / 有主驯兽，挡不住 召唤术外模 召唤物那类
     * {@code OwnableEntity}。天使不走这条——她按自己的 {@code m_6779_} 判挑战者与友军。
     */
    private static boolean isOwnerSide(EntityMaid maid, LivingEntity target) {
        return !(maid instanceof com.maidsmart.angel.EntityBulletAngel)
                && com.maidsmart.angel.EntityBulletAngel.isPlayerSide(target);
    }

    /** 当前目标；没有就补扫一次竖直方向并写回 ATTACK_TARGET（女仆框架 的感知盒竖直只有 ±4 格） */
    private static LivingEntity aerialTarget(ServerLevel level, EntityMaid maid) {
        LivingEntity target = targetOf(maid);
        if (target != null) {
            return target;
        }
        // R1478：天使实体 target 还在、女仆框架 脑记忆被清时，先把同一目标写回去，别丢空中目标。
        if (angelRiptide(maid)) {
            LivingEntity direct = maid.m_5448_();
            if (direct != null && direct.m_6084_() && direct.m_9236_().equals(level)
                    && !FriendlyFireGuard.isFriendly(maid, direct)
                    && maid.m_6779_(direct) && SelfPreservationBehavior.hasSight(maid, direct)) {
                remember(maid, direct);
                return direct;
            }
        }
        target = scanAerial(level, maid);
        if (target != null) {
            remember(maid, target);
        }
        return target;
    }

    /**
     * 自主起手的水平射程：平时 {@link #ENGAGE_RANGE}；起手过（30 秒战斗窗口内）放到
     * {@link #HOLD_RANGE}。**home 模式仍收到工作圈**（女仆框架 的 {@code SchedulePos.tick} 在
     * "半径 + 4"处传送回工位，圈接战也不扩，见 {@link com.maidsmart.combat.CombatWorkRange}
     * 早期内部九百一十四）——不这么收，链式突进会被拽回来打转。
     */
    private static double engageRange(EntityMaid maid, long now) {
        // 【R1399】已经锁上目标就按"维持半径"算，不再要求"先起手过一次"：
        // 天使在 60 格高空锁住的目标，走到它正下方时 3D 距离仍是 60——旧的 50 格门
        // 会让她永远站在下面干等。锁定本身就算进入战斗（天使 192 / 女仆 128）。
        boolean locked = targetOf(maid) != null;
        double hold = maid instanceof com.maidsmart.angel.EntityBulletAngel ? 192.0 : HOLD_RANGE;
        double range = (locked || now < ENGAGED_UNTIL.getOrDefault(maid.m_20148_(), 0L))
                ? hold : ENGAGE_RANGE;
        try {
            if (maid.m_21536_() && !(maid instanceof com.maidsmart.angel.EntityBulletAngel)) {
                range = Math.min(range, Math.max(SELF_MIN_DIST, maid.m_21535_()));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
        return range;
    }

    /**
     * 以自身碰撞箱为中心的 3D 搜索（水平/竖直同半径：平时 50 = 空袭同量级，进战斗后
     * {@link #HOLD_RANGE} 128）：女仆框架 的 {@code IMaidTask.searchDimension} 竖直只有 ±4 格
     * （{@code inflate(radius, 4.0, radius)}），而且它的水平半径是"工作范围"；飞得更高、
     * 或者站在工区外的敌人根本进不了 ATTACK_TARGET。
     * <p>每 8 tick 才扫一次：这是 canUse 里的每 tick 调用，50³ 的盒子没必要每 tick 全扫
     * （目标一旦写进记忆，后续每 tick 都命中 {@link #targetOf}，不会重复扫）。
     */
    private static LivingEntity scanAerial(ServerLevel level, EntityMaid maid) {
        if (level.m_46467_() % 8L != 0L) {
            return null;
        }
        double box = ENGAGE_RANGE;
        double range = engageRange(maid, level.m_46467_());
        LivingEntity best = null;
        double bestD2 = Double.MAX_VALUE;
        for (LivingEntity e : level.m_6443_(LivingEntity.class,
                maid.m_20191_().m_82377_(box, box, box), e -> e != maid)) {
            if (!e.m_6084_()) {
                continue;
            }
            double d2 = maid.m_20280_(e);
            if (d2 > range * range || d2 >= bestD2) {
                continue;
            }
            if (!angelRiptide(maid) && d2 < SELF_MIN_DIST * SELF_MIN_DIST
                    && Math.abs(e.m_20186_() - maid.m_20186_()) < AERIAL_MIN_DY) {
                continue; // 近战距离内（非竖向）交给挥砍；二段只打激流，不排除
            }
            // 【R1400】同样不能用 canSee（那是 ±4 格传感器）：用射线，高空/脚下都能扫到
            if (FriendlyFireGuard.isFriendly(maid, e) || isOwnerSide(maid, e) || !maid.m_6779_(e)
                    || !SelfPreservationBehavior.hasSight(maid, e)) {
                continue;
            }
            best = e;
            bestD2 = d2;
        }
        return best;
    }

    /** 写回 ATTACK_TARGET（与项目其它战斗代码同一口径，见 {@code SmartAttackTool}） */
    private static void remember(EntityMaid maid, LivingEntity target) {
        try {
            maid.m_6274_().m_21879_(MemoryModuleType.f_26372_, target);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
    }

    /** 【R1231】把身体 / 头 / 上一拍朝向一起掰到突进方向（与 {@link #launch} 起手那一句同一口径）。 */
    private static void faceDash(EntityMaid maid, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4) {
            return;
        }
        float yaw = (float) (Math.atan2(dz / len, dx / len) * (180.0 / Math.PI)) - 90.0f;
        maid.m_146922_(yaw);
        maid.m_5616_(yaw);
        maid.m_5618_(yaw);
        maid.f_19859_ = yaw;
    }

    /** 读激流等级（1.20.1：`EnchantmentHelper.m_44932_` 的方法体就是读 RIPTIDE 字段） */
    private static int riptideLevel(ItemStack stack) {
        try {
            return net.minecraft.world.item.enchantment.EnchantmentHelper.m_44932_(stack);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return 1;
        }
    }

    /* ================= 伤害结算（由 MaidSpinAttackTouchMixin 调用） ================= */

    /**
     * 原版 `checkAutoSpinAttack` 碰到实体时回调 `doAutoAttackOnTouch`——那个方法在
     * `LivingEntity` 上是**空实现**（只有 Player 覆写成 `attack()`），所以女仆这一记由本方法结算。
     * 【每枚目标只打一次】早期内部五百三十八：突进期间标志位是被我们每 tick 顶住的，所以她撞上
     * 目标后会**停在原地继续转**——原版"撞击即收招"那条天然的一次性保护就没了，
     * 不自己去重会变成每 tick 打一下。这里按本次突进记 hit 集合，同一枚目标只结算一次
     * （与"撞击即收招"的最终效果一致）。 口径与 {@code MaidFlightCombatBehavior.hitOne} 一致：攻击力 + 附魔加成 × 命中 → 击退 → 火焰附加 → 荆棘 → 命中音。主人/友方与非法目标一律跳过（绝不误伤）。
     */
    public static void onSpinTouch(EntityMaid maid, LivingEntity target) {
        if (maid == null || target == null || !target.m_6084_()) {
            return;
        }
        try {
            if (FriendlyFireGuard.isFriendly(maid, target)) {
                return;
            }
            Dash dash = DASH.get(maid.m_20148_());
            if (dash != null && !dash.hit.add(target.m_20148_())) {
                return; // 本次突进里已经打过它了
            }
            if (!MaidTargetRules.canAttack(maid, target)) {
                return;
            }
            applySpinDamage(maid, maid.m_21205_(), target);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
        }
    }

    /**
     * 【R1231】推进剂口径的三叉戟伤害：长矛 / 重锤空袭拿激流三叉戟当推进物时，那一撞除了长矛 /
     * 重锤自己的结算，再照原版"激流冲过去扫到怪"给一记三叉戟伤害——武器取**三叉戟本身**，
     * 所以长矛上、三叉戟上的附魔各归各。去重由调用方负责（长矛的 pathHits、重锤的单次猛击）。
     */
    public static boolean propellantHit(EntityMaid maid, LivingEntity target) {
        try {
            if (maid == null || target == null || !target.m_6084_()) {
                return false;
            }
            if (FriendlyFireGuard.isFriendly(maid, target) || !mayHit(maid, target)) {
                return false;
            }
            ItemStack trident = MaidFlightKit.fetchRiptide(maid);
            return applySpinDamage(maid, trident.m_41619_() ? maid.m_21205_() : trident, target);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /** 攻击类任务必须先过 canAttack：其它任务（空袭等）不受这条限制。挑战者由统一判据放行。 */
    private static boolean mayHit(EntityMaid maid, LivingEntity target) {
        return MaidTargetRules.canAttack(maid, target);
    }

    /** 一记旋转伤害：攻击力 + 武器附魔 → 命中 → 击退 → 命中音 → 火焰附加 → 荆棘。 */
    private static boolean applySpinDamage(EntityMaid maid, ItemStack weapon, LivingEntity target) {
        try {
            float base = (float) maid.m_21133_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
            float ench = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44833_(
                    weapon, target.m_6336_());
            float dmg = base + ench;
            float hpBefore = target.m_21223_();
            boolean hit = target.m_6469_(maid.m_269291_().m_269333_(maid), dmg);
            if (target instanceof net.minecraft.world.entity.player.Player) {
                float lastHurt = 0.0F;
                try {
                    lastHurt = ((com.maidsmart.mixin.LivingEntitySpinAccessor) (Object) target)
                            .promaid$getLastHurt();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("天使打玩家", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " route=SPIN base=" + base + " ench=" + ench + " dmg=" + dmg
                        + " hp=" + hpBefore + "->" + target.m_21223_()
                        + " invuln=" + target.f_19802_ + " lastHurt=" + lastHurt
                        + " duel=" + (maid instanceof com.maidsmart.angel.EntityBulletAngel a && a.isPlayerDuel())
                        + " hit=" + hit);
            }
            if (!hit) {
                return false;
            }
            // 【R1399】命中即刷新激流 CD：下一记不用再等 2 秒（打完立刻能接下一冲）
            AERIAL_READY.remove(maid.m_20148_());
            double dx = target.m_20185_() - maid.m_20185_();
            double dz = target.m_20189_() - maid.m_20189_();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len > 0.01) {
                target.m_147240_(0.5, dx / len, dz / len);
            }
            try {
                maid.m_9236_().m_5594_(null, target.m_20183_(),
                        net.minecraft.sounds.SoundEvents.f_12520_,
                        net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            }
            // 火焰附加（女仆非玩家，按 Player.attack 的 m_44914_ 逻辑手动点燃）
            int fireAspect = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44914_(maid);
            if (fireAspect > 0 && !target.m_6060_()) {
                target.m_20254_(fireAspect * 4);
            }
            // 荆棘（目标护甲反击）
            net.minecraft.world.item.enchantment.EnchantmentHelper.m_44823_(target, maid);
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidTridentSpinBehavior", ignored);
            return false;
        }
    }

    /** 清场（女仆移除 / 服务器停止） */
    public static void forget(UUID maidId) {
        if (maidId == null) {
            return;
        }
        READY.remove(maidId);
        DASH.remove(maidId);
        AERIAL_READY.remove(maidId);
        ENGAGED_UNTIL.remove(maidId);
        DUEL_TRIDENT_READY.remove(maidId);
    }

    public static void clearAll() {
        READY.clear();
        DASH.clear();
        AERIAL_READY.clear();
        ENGAGED_UNTIL.clear();
        DUEL_TRIDENT_READY.clear();
    }
}
