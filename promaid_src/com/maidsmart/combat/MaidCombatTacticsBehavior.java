package com.maidsmart.combat;

import com.maidsmart.angel.AngelVfx;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.TridentItem;

import java.util.Optional;
import java.util.Set;

/**
 * 定位：core 行为优先级 230（低于自保 250 / 落地水 240，高于自动装备 200 / 避让 150）。
 * 只对 女仆框架 原生战斗任务（attack/ranged_attack/crossbow_attack/trident_attack/
 * danmaku_attack）生效，只接管【移动】，不碰攻击本身——攻击仍由 女仆框架 的
 * 近战任务 / MaidShootTargetTask 按原节奏执行。
 * 可行性根基（反编译实证）：1.20.1 Brain 的启动循环遍历全部 priority 组、对每个
 * STOPPED 行为尝试启动，【没有高优先级阻断 break】——常驻 core 行为不会阻止
 * WORK 组战斗行为启动；tick 顺序是低 priority 先跑（TreeMap 升序），我们 230
 * 在最末尾，导航天然最后覆盖。
 * 移动接管方式（与自保逃跑同款）：每 tick 清 WALK_TARGET + 直连导航（m_26519_）。
 * MoveToTargetSink 的抑制由 MaidMoveSuppressMixin 负责（isActive 时取消本 tick），
 * 女仆框架 的 SetWalkTargetFromAttackTargetIfTargetOutOfReach / MaidRangedWalkToTarget
 * 写的 WALK_TARGET 无人执行，我们的导航独占。
 * 三套 PVP 操作： 1. 近战（主手非投射武器）： - 弧形接近：追击不走直线贴脸（径向为主 + 横向偏置），少吃迎面刀 - 贴脸绕圈：围绕目标圆周侧移（默认半径 2.2 格，每 12~20 tick 随机换向） - 打退拉扯（hit&run）：攻击完成的瞬间（冷却记忆刚写入）后撤 10 tick 再逼近 - 跳劈接近：追击途中攻击冷却已满时概率跳跃（下落中命中 = 原版暴击 1.5 倍） 2. 远程（弓/弩/三叉戟）： - 距离管理：保持在理想射程（最大射程 × 配置倍率 0.6）——原版 MaidRangedWalkToTarget 会走到贴脸 0 格才射，弓贴脸 = 废物 - 横移绕圈：理想距离内圆周侧移放风筝（大半径） 3. 时机举盾：MaidShieldTimingMixin 拦截 MaidUseShieldTask——【早期内部七百九十二起 近战套用**原版口径**】"8 格内就举盾"（不再要求攻击冷却中）；远程敌人放宽到 15 格 且有视线（盾挡箭矢、推进到贴身再放盾砍）；**枪械任务也举盾**（原版本来就在 gun_attack 里注册了举盾，是我们早期误挡）。唯一不举的是**弓/弩/三叉戟/御币蓄力中** ——它们和盾抢同一个"使用物品"槽位，物理上互斥（见 chargesUseSlot）。 举盾不影响移速（原版"举盾降速"只作用于玩家）。 总开关：combat.tactics（面板"战斗自保"段，另含近战/远程/举盾子开关 + 两个数值）。
 */
public class MaidCombatTacticsBehavior extends Behavior<EntityMaid> {

    /** 近战接战范围（格）：目标在此距离内才接管移动（超远追击交还原版 SetWalkTarget） */
    private static final double MELEE_ENGAGE_RANGE = 8.0;
    /** 近战贴脸判定（格）：小于此距离进入绕圈/拉扯模式 */
    private static final double MELEE_MELEE_RANGE = 2.6;
    /** 攻击完成后撤时长（tick）：打一刀退一步的"退"（早期内部：10→14 更明显） */
    private static final int RETREAT_TICKS = 14;
    /** 早期内部：近战贴脸后退触发距离（格）——敌人进入此距离内主动后退远离
     *  （反馈："周围两格内有自己识别的敌人时,会自己往后退远离"；2.0 恰为
     *  僵尸/骷髅的近战攻击距离，贴进 2 格 = 在挨打范围内，必须拉开） */
    private static final double KITE_MELEE_RANGE = 2.0;
    /** 早期内部：后退目标距离（格）——退到 3 格即停：女仆手长（攻击距离 3.1）
     *  完全打得到（反馈："女仆的手很长,完全打得到"），同时脱离敌人近战范围 */
    private static final double KITE_BACK_DIST = 3.0;
    /** 【R1253】战斗走位探针节流：每 20 tick 打一行，用来判断她为什么只转圈不靠近 */
    private int probeCd = 0;
    /**
     * 重锤 + 风弹档的贴脸绕圈半径（格）：必须留在猛击触发距离以内。
     * 旧版统一按 2.2 格绕圈，而猛击只认 2 格内——加上攻击后的后撤与贴脸拉开，
     * 她几乎永远站在 2 格外，于是只剩平A。这一档改成 1.6 格，给路径误差留 0.4 格余量。
     */
    private static final double MACE_ORBIT_RADIUS = 1.6;
    /**
     * {@code CHECK_RANGE=8}，也正好是本类的接战范围（超出就不该举盾）。
     * <p>为什么必须放宽回 8：旧口径是「冷却中 **且** 贴身 ≤2.6 格」，而近战走位把
     * 冷却期整段推到 2.6 格以外——贴进 2.0 格就后退到 3.0（{@link #KITE_MELEE_RANGE}）、
     * 攻击完成后撤 14 tick 退到 3.5 格（{@link #RETREAT_TICKS}）、平时只接近到
     * {@link #MELEE_MELEE_RANGE}=2.6 就停。于是**该举盾的那段时间她恰好站在窗口外**，
     * 盾几乎举不起来——就是这一条。
     */
    private static final double SHIELD_MELEE_RANGE = 8.0;

    /**
     * 【早期内部七百九十二】对**远程敌人**举盾的距离闸（格）。比原版的 8 格宽——骷髅/烈焰人
     * 站在 9~15 格射她时盾也该挡起来（原版口径下这个距离既不举盾也不进接战范围），
     * 这正是"盾挡箭矢、推进到贴身再放盾砍"的 PVP 打法。
     */
    private static final double SHIELD_RANGED_RANGE = 15.0;
    /** 跳劈冷却（tick） */
    private static final int JUMP_COOLDOWN = 40;
    /**
     * 跳劈垂直速度 = 玩家跳跃数值（LivingEntity.jumpFromGround 的 0.42F，
     * 峰高 ≈1.25 格）——早期内部：普通跳劈【只加这个垂直速度】、不改变平面
     * 速度（行走持续、空中滑翔逼近），下落时挥刀暴击；跳劈辨识度由空中挥砍 +
     * 暴击粒子/音效提供（早期内部→早期内部 曾试 0.8/0.5，早期内部 起定 0.42
     * 与玩家完全一致）。
     */
    private static final double JUMP_VELOCITY = 0.42;
    /**
     * 早期内部：跳劈近距上限——距离超过此值 = "离得太远" → 冷却好就大跳跳过去
     * 给跳劈（不论敌方多少）。早期内部：跳劈近距上限 4.5 → 大跳触发区间
     * 4.5~6.5（JUMP_DASH_MAX，大跳实际可达并命中的距离），区间外先走近再跳。
     */
    private static final double JUMP_DASH_DIST = 4.5;
    /**
     * 早期内部：大跳最远距离——旧 12.0 的依据（早期内部 注释"滞空 17 tick ×
     * 水平 0.5 = 位移 ≈8.5 格"）算错了：水平速度在空中每 tick 衰减 0.91，
     * 0.5 初速滞空 ≈19 tick 的全程位移实际只有 ≈4.6 格 → 8~12 格起跳落点
     * 距敌 3~7 格，大跳完还剩一大截非常尴尬（反馈）。
     * 早期内部：收紧到 6.5——即大跳实际可达并能在下落中命中（挥刀 3D 距离
     * ≤3.1）的上限；超过 6.5 跳过去也够不着，先走近再跳。
     */
    private static final double JUMP_DASH_MAX = 6.5;
    /** 早期内部：抛物线大跳参数——垂直初速 0.95（峰高 ≈5.6 格，明显大弧线）；
     *  水平初速按距离缩放（近跳慢/远跳快，落点恰好落在敌人附近，不过头不扑空）
     *  早期内部：0.95 → 0.75（峰高 ≈3.5 格）——旧版跳太高触发落地水（落脚瞬间
     *  自动放水），不帅且打断战斗节奏；0.75 是 早期内部 历史实证值（落距 3.5
     *  无伤、不触发落地水），仍比正常跳劈（1.7 格）高一大截，抛物线依旧明显 */
    private static final double JUMP_DASH_VERTICAL = 0.75;
    private static final double JUMP_DASH_HORIZ_MIN = 0.25;
    private static final double JUMP_DASH_HORIZ_MAX = 0.5;
    /** 早期内部：大跳（跳劈斩）冷却 10 秒——防止不间断连续大跳；正常跳劈
     *  （普通垂直跳）不受影响，仍走 JUMP_COOLDOWN（2 秒） */
    private static final int JUMP_DASH_CD = 200;
    /**
     * 早期内部：单敌跳劈概率（主体是跳劈——穿插横扫补刀）。
     * 早期内部：0.7 → 1.0【单敌必跳劈】——反馈："剑面对单怪直接改为 100%，
     * 因为本来就会在跳劈的中间穿插横扫"。跳劈冷却 2 秒空档由 女仆框架 攻击行为
     * （近战任务）自动打普攻/横扫（我们只接管移动+跳劈，不碰攻击），
     * 所以跳劈 100% 不会挤掉横扫——每次跳劈之间 女仆框架 照常挥砍补刀。
     */
    private static final double SOLO_JUMP_CHANCE = 1.0;
    /** 早期内部c：群怪跳劈概率常量已删除——多敌【完全不跳劈】（尽可能横扫） */
    /** 早期内部：人数分流判定半径（索敌/接战范围 8 格——逼近战斗的敌人才算数） */
    private static final double CROWD_RADIUS = 8.0;

    /** 早期内部（战斗自保）：战术总开关——不再限定战斗任务：任何任务/跟随/待机
     *  被怪物锁定在接战范围内都会进入战术战斗（"该打就打"）；轻量自保只负责保命
     *  动作，两者互补不冲突（盾牌 mixin 判定用） */
    public static boolean isTacticsEnabled(EntityMaid maid) {
        // 早期内部五百九十：傀儡模式（第三方玩法）期间【战术全体让位】——走位/跳劈/
        // 举盾/威胁驱动全部停手，只保留那个模组自己的玩法。这条是总闸：isActive 挂在
        // 它上面，于是移动抑制 / 举盾 mixin / 巡逻 / 威胁驱动一并让位。
        // 保命动作（自保/落地水/防火）不走这条闸——那是「别死」的保险，不是战术。
        if (com.maidsmart.compat.MaidModeCompat.isPuppetMode(maid)) {
            return false;
        }
        // 早期内部六百五十六【"骑扫帚时反复被拉回"的真凶之一】：她骑在扫帚上时
        // **战术全体让位**（与上面傀儡模式同一条总闸的同一个理由）。
        // 地面走位（navigateAway/navigateTo/navigateOrbit 那一整套）是给"两条腿站在
        // 地上"的她写的：她骑上扫帚后是**乘客**，Entity.rideTick 每 tick 会先让她自己
        // tick（含 aiStep/travel 与这些导航产生的位移），**紧接着**再由扫帚
        // positionRider 把她按回鞍位（见 扫帚实体MaidTravelMixin 的注释）。
        // 于是"她要往东走、扫帚把她拽回来"每 tick 重演一次——玩家看到的就是
        // 「女仆在乘坐扫帚的时候会反复被拉回」。飞行期间往哪飞由 MaidBroomDrive 全权决定。
        if (MaidBroomKit.isBroomAirborne(maid)) {
            return false;
        }
        return com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS.get();
    }

    /** 是否战术激活（MaidMoveSuppressMixin 用）：开关 + 有存活目标 + 接战范围内 */
    public static boolean isActive(EntityMaid maid) {
        if (com.maidsmart.combat.SpearAirRaidBehavior.isActive(maid)) {
            return false; // 长矛空袭独立链路自己飞
        }
        // R1507：天使的通用空袭链路接管期间战术走位让位——俯冲/环绕期间导航走位
        // 会把空中姿态摊平（风里人多、目标频繁切换时尤其明显）；普通女仆口径不动。
        // R1774：远程段（6 段起）整段让位——isEngaged 在补烟花/换弹/落地窗口里会短暂为 false，
        // 旧判据一松手战术就接管；这时主手往往不在枪上，战术按近战分类把她贴到 2 格，
        // 几秒后才恢复远程（玩家看到的“远程天使突然跑到脸上几秒”）。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (MaidFlightCombatBehavior.isEngaged(maid)
                        || angel.getPhase().index() >= com.maidsmart.angel.AngelRules.RANGED_PHASE)) {
            return false;
        }
        // 【R1259】长矛任务自己的脑里就带三态走位：核心战术整段让位，别去抢它的导航
        if (MaidSpearTask.isSpearTask(maid)) {
            return false;
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TAKE_OVER_MOVEMENT.get()) {
            return false; // 早期内部九百九十三【接管走位·关】：战术不接管走位/跳劈（举盾走 isTacticsEnabled，不受影响）
        }
        if (!isTacticsEnabled(maid)) {
            return false;
        }
        // 早期内部八百二十二【拆刷怪笼 > 战斗】：她正在拆刷怪笼时战术走位让位——走位归
        // SPAWNER_BREAK（钉在刷怪笼前刨），战术的 moveTo 会被 NavGuard 掐掉，这里显式
        // 置 false 免得它反复发起又反复被掐。够得着的怪仍由 NeutralThreatDriver 原地反击。
        if (com.maidsmart.combat.MaidSpawnerTorchBehavior.isBreakingSpawner(maid)) {
            return false;
        }
        Optional<LivingEntity> target = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
        if (target.isEmpty() || !target.get().m_6084_()) {
            return false;
        }
        // 主人/友方永不是战斗目标——女仆框架 打雪仗（MaidStartSnowballAttacking）会把主人
        // 写进 ATTACK_TARGET，旧版无过滤 → 战术接管 → 对主人跳劈真实伤害
        if (FriendlyFireGuard.isFriendly(maid, target.get())) {
            return false;
        }
        return maid.m_20270_(target.get()) <= engageRange(maid);
    }

    /**
     * 接战范围：近战 8 格；远程（弓/弩/枪械 + 远程分类任务）= 任务搜索半径。
     * `TridentItem` 也列在这个"物品即远程"的表里，于是**攻击模式（近战任务）
     * 手持三叉戟时接战范围被撑到搜索半径**、战术行为从十几格就接管走位 →
     * 后面 tick 又落进 rangedTick 绕圈（"像个傻子一样在那边转圈"）。
     * 三叉戟是**双用武器**（`TridentItem` 两树都不是 `ProjectileWeaponItem`，
     * 近战还有 8.0 攻击力属性——javap 实证），该按【当前任务】分类而不是按物品： 近战任务 → 8 格接战；`trident_attack` 投掷任务 → 走 `isRangedTaskActive` 拿搜索半径（远程风筝照旧）。
     */
    private static double engageRange(EntityMaid maid) {
        ItemStack main = maid.m_21205_();
        if (main.m_41720_() instanceof ProjectileWeaponItem
                || GunCompat.isGun(main)
                || isRangedTaskActive(maid)) {
            return maid.searchRadius();
        }
        return MELEE_ENGAGE_RANGE;
    }

    /**
     * 早期内部一百二十②：当前任务是否为【远程分类】的攻击任务（法术书/法杖/
     * 弹幕等非投射类远程武器——切换层 isRangedTask 判远程，但主手不是弓/弩/枪，
     * 旧版接战范围/举盾/走位全按近战处理，切换层认她远程、走位层当她近战）。
     * 走位分支据此统一按远程处理（拉开距离风筝），与距离切换分类保持一致。
     */
    private static boolean isRangedTaskActive(EntityMaid maid) {
        try {
            return maid.getTask() != null
                    && maid.getTask() instanceof com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask
                    && AutoCombatSwitch.isRangedTask(maid.getTask());
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", e); return false;
        }
    }

    /** 【R1275】长矛打完一记之后的持盾窗口（tick）：先举几秒盾再接着冲。 */
    private static final int SPEAR_GUARD_TICKS = 40;
    private static final java.util.Map<java.util.UUID, Long> SPEAR_GUARD =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** 长矛命中一记：开一段持盾窗口（她没盾/关了这一档时，shouldUseShield 自己会否）。 */
    /** 【R1277】后撤全程举盾：长矛行为每拍刷一次"我正在拉开距离"。 */
    private static final java.util.Map<java.util.UUID, Long> SPEAR_RETREAT =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** 长矛正在拉开距离（每拍调用一次，窗口 5 拍；停止后自然过期）。 */
    public static void noteSpearRetreat(EntityMaid maid) {
        if (maid == null) {
            return;
        }
        SPEAR_RETREAT.put(maid.m_20148_(), maid.m_9236_().m_46467_() + 5L);
    }

    public static void noteSpearHit(EntityMaid maid) {
        if (maid == null) {
            return;
        }
        SPEAR_GUARD.put(maid.m_20148_(), maid.m_9236_().m_46467_() + SPEAR_GUARD_TICKS);
    }

    /**
     * 时机举盾判定（MaidShieldTimingMixin 用）：
     * - 近战敌人：8 格内就举盾（【早期内部七百九十二】套用原版口径，不再要求冷却中）；
     * - 远程敌人：15 格内有视线就举盾——盾挡箭矢推进，贴身再放盾砍；
     * - 枪械（TaCZ / 载具外模）任务：照举（原版 gun_attack 本就注册了举盾）；
     * - 弓 / 弩 / 三叉戟 / 御币：**蓄力中不举盾**——与盾抢同一个"使用物品"槽位，
     *   原版 startUsingItem 互斥，同时用会互相顶掉（见 chargesUseSlot）； - 战术关闭 / 傀儡模式 / 骑扫帚：整体让位（见 isTacticsEnabled）。
     */
    public static boolean shouldUseShield(EntityMaid maid) {
        if (com.maidsmart.combat.SpearAirRaidBehavior.isActive(maid)) {
            return false; // 长矛空袭独立链路占着使用槽位
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_SHIELD.get()) {
            return false;
        }
        if (!maid.canUseShield()) {
            return false;
        }
        // 【R1277】长矛正在拉开距离 = 全程举盾（"打完补几秒"升级为整个后撤段）：
        // 拉开距离时她没有蓄力，盾与"使用物品"槽位不冲突。
        Long retreat = SPEAR_RETREAT.get(maid.m_20148_());
        if (retreat != null && maid.m_9236_().m_46467_() < retreat) {
            return true;
        }
        // 【R1286】长矛作战：只有后撤段举盾，其余时刻一律不举（用户口径）。
        // 顺带解决 R1285 的"盾占着使用槽、claimCharge 被拒"——现在根本没有持盾窗口。
        if (com.maidsmart.combat.SpearCoreCompat.isSpear(maid.m_21205_())) {
            return false;
        }
        // 【早期内部七百九十二】弓/弩/三叉戟/御币在**主手蓄力**时抢的是同一个「使用物品」
        // 槽位——原版 LivingEntity.startUsingItem 里 `!this.isUsingItem()` 才生效，
        // 所以"一手盾、一手弓"物理上不可能同时成立（谁先占谁赢，另一个整段被顶掉）。
        // 这一档必须挡。其余远程**不再一律挡掉**：枪械（TaCZ / 载具外模）走模组自己的
        // 射击 API，压根不占这个槽位——原版 女仆框架 本来就在 gun_attack 任务里注册了
        // MaidUseShieldTask，是我们早期把枪械一并排除了。
        if (chargesUseSlot(maid)) {
            return false;
        }
        Optional<LivingEntity> target = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
        if (target.isEmpty() || !target.get().m_6084_()) {
            return false;
        }
        LivingEntity t = target.get();
        double d = maid.m_20270_(t);
        // 远程敌人：举盾格挡推进（盾挡箭矢，接近到贴身再放盾砍）
        if (isRangedAttacker(t)) {
            return d < SHIELD_RANGED_RANGE && SelfPreservationBehavior.hasSight(maid, t);
        }
        // 近战敌人：【早期内部七百九十二】套用**原版口径**——8 格内就举盾，不再要求
        // "攻击冷却中"。。原版
        // MaidUseShieldTask.checkExtraStartConditions = canUseShield && 目标 8 格内，
        // 没有冷却这一问；旧版多加的冷却条件 + 2.6 格闸让近战举盾几乎不触发。
        // 举盾不影响移速（原版"举盾降速"只作用于 Player.getSpeed，女仆是 TamableAnimal），
        // 所以"常举"不会拖慢她的走位。
        return d < SHIELD_MELEE_RANGE;
    }

    /**
     * 【早期内部七百九十二】主手是不是"用同一个使用物品槽位蓄力"的武器——弓 / 弩 / 三叉戟 /
     * 御币（弹幕）。与举盾物理互斥，见 {@link #shouldUseShield} 里的说明。
     *
     * <p>判据只认"物品类型 + 原版弹幕任务"，不碰 {@code isRangedTaskActive}：后者含
     * 枪械/法术等**不占槽位**的远程任务，用它会误伤（那正是我们早期把枪械举盾一起挡掉的错）。
     */
    private static boolean chargesUseSlot(EntityMaid maid) {
        try {
            ItemStack main = maid.m_21205_();
            if (main.m_41720_() instanceof ProjectileWeaponItem
                    || main.m_41720_() instanceof TridentItem) {
                return true;
            }
            // 原版弹幕（御币）走 MaidShootTargetTask：它对主手物品 startUsingItem 蓄力，
            // 与弓同一条路（该任务里 `if (owner.isUsingItem())` 会把盾当成"正在蓄力"）。
            return maid.getTask() != null
                    && "touhou_little_maid:danmaku_attack".equals(maid.getTask().getUid().toString());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：是否远程攻击者——RangedAttackMob（骷髅/烈焰人等）或手持弓/弩/三叉戟/投掷物 */
    private static boolean isRangedAttacker(LivingEntity target) {
        if (target instanceof net.minecraft.world.entity.monster.RangedAttackMob) {
            return true;
        }
        for (net.minecraft.world.item.ItemStack s : new net.minecraft.world.item.ItemStack[]{
                target.m_21205_(), target.m_21206_()}) {
            net.minecraft.world.item.Item item = s.m_41720_();
            if (item instanceof ProjectileWeaponItem || item instanceof TridentItem
                    || GunCompat.isGun(s)
                    || item instanceof net.minecraft.world.item.SnowballItem
                    || item instanceof net.minecraft.world.item.EggItem
                    || item instanceof net.minecraft.world.item.EnderpearlItem
                    || item instanceof net.minecraft.world.item.ExperienceBottleItem
                    || item instanceof net.minecraft.world.item.SplashPotionItem
                    || item instanceof net.minecraft.world.item.LingeringPotionItem) {
                return true; // 弓/弩/三叉戟/雪球/鸡蛋/末影珍珠/经验瓶/投掷药水等
            }
        }
        return false;
    }

    /** 绕圈方向（±1）与角度 */
    private int orbitSide = 1;
    private double orbitAngle = 0;
    /** 换向倒计时 */
    private int orbitSwapTick = 0;
    /** 早期内部：蛇形走位（追击时左右摆动逼近，躲远程箭矢）——侧偏方向与换向倒计时 */
    private int serpentSide = 1;
    private int serpentTick = 0;
    /** 近战后撤剩余 tick（>0 时只退不追） */
    private int retreatTicks = 0;
    /** 【R1185】远程后退的落点与保持时长：落点不每 tick 重算（每 tick 换点 = 每 tick 重算路径，
     *  净位移几乎为零）；卡住时用直连移动兜底。 */
    private net.minecraft.world.phys.Vec3 kiteAwayPos = null;
    private int kiteAwayHold = 0;
    private int kiteStallTicks = 0;
    /** 【R1187】身位保持剩余 tick：>0 时绕圈按 ideal+余量走、贴脸阈值抬到 ideal */
    private int kiteStandoffTicks = 0;
    /** 上一 tick 是否冷却中（检测"攻击完成瞬间"） */
    private boolean wasCooling = false;
    /** 跳劈冷却 */
    private int jumpCooldown = 0;
    /** 早期内部：大跳（跳劈斩）冷却——10 秒内不重复大跳；正常跳劈不受影响 */
    private int jumpDashCooldown = 0;
    /** 早期内部：跳劈暴击特效——本次跳劈是否还在空中（起跳置 true、落地清 false） */
    private boolean jumpAir = false;
    /** 早期内部：本次跳劈是否已挥砍过（一次跳劈只砍一刀） */
    private boolean critDone = false;
    /** 早期内部：本次跳劈是否为"跳劈斩"（30% 概率：跳向敌人 + 大击退；
     *  否则为普通垂直跳，仅改变高度） */
    private boolean dashAttack = false;
    /** 早期内部：本次跳劈的起跳 gameTime（挥砍延迟用——先跳起来、隔一会再出刀） */
    private long jumpStartTime = 0;

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    public MaidCombatTacticsBehavior() {
        super(java.util.Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    protected boolean m_6114_(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        if (!isTacticsEnabled(maid)) {
            return false;
        }
        // 近战/远程子战术全关 → 不接管（举盾 mixin 独立于本行为）
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_MELEE.get()
                && !com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_RANGED.get()) {
            return false;
        }
        return isActive(maid);
    }

    @Override
    protected void m_6735_(ServerLevel level, EntityMaid maid, long gameTime) {
        this.orbitSide = maid.m_217043_().m_188501_() < 0.5 ? -1 : 1;
        this.orbitAngle = maid.m_217043_().m_188503_(628) / 100.0; // 0~6.28
        this.orbitSwapTick = 0;
        this.retreatTicks = 0;
        this.wasCooling = false;
        this.kiteAwayPos = null;
        this.kiteAwayHold = 0;
        this.kiteStallTicks = 0;
        this.kiteStandoffTicks = 0;
        this.jumpCooldown = 0;
        // 早期内部c：start 不再重置大跳 CD——之前行为每次进场都清零，10 秒 CD
        // 形同虚设（每场战斗 start 一次 → 永远能跳）；CD 改为跨场持续（每次大跳
        // 置 200，期间无论是否脱离战斗都不再大跳，直到倒计时归零）
        this.jumpAir = false;
        this.critDone = false;
        this.dashAttack = false;
        this.jumpStartTime = 0;
    }

    @Override
    protected void m_6725_(ServerLevel level, EntityMaid maid, long gameTime) {
        // R1460（与 1.21.1 同口径）：猛击跃起期间交出移动控制——战术导航会把她从
        // 猛砸轨迹上拽走（起跳水平速度只有 0.15，被导航覆盖就跳不向目标），
        // 1.20.1 旧版漏了这条，实机表现就是「拿着重锤定在原地」。
        if (com.maidsmart.combat.MaidMaceSmashBehavior.isLeaping(maid)) {
            return;
        }
        // 早期内部八百二十二【拆刷怪笼 > 战斗】：她正在拆刷怪笼 → 战术走位让位（走位归拆除，
        // 原地反击不受影响）。放在最前，先于自保让位——拆除与自保互斥（自保时拆除标记
        // 已摘），顺序无碍。
        if (com.maidsmart.combat.MaidSpawnerTorchBehavior.isBreakingSpawner(maid)) {
            return;
        }
        // 早期内部（边打边保命）：自保正在执行移动类保命动作（濒死垫高/逃跑、
        // 环境逃生导航）→ 本 tick 让位——不抢移动控制（走位/跳劈会与自保的
        // 垫高/逃跑互相覆盖）；瞬时保命动作（喝药/传送）不在集合内，战斗照常
        if (SelfPreservationBehavior.isMovingToSurvive(maid)) {
            return;
        }
        // 早期内部三百七十六【塔顶禁走位】：站在自己登记的战斗方块上（自保垫高塔，
        // 寿命内站上恒刷新）→ 让位。自保接管期间 SNIPING 标记已清，此处不拦的
        // 话战术走位会把人从塔上拽下去（"搭高完成后自己走下去"的一条主路径）；
        // 塔顶交还 女仆框架 攻击 AI 站桩输出。
        if (com.maidsmart.task.PlacedBlockTracker.trackedBlockId(level,
                maid.m_20183_().m_7918_(0, -1, 0)) != null
                || com.maidsmart.task.PlacedBlockTracker.trackedBlockId(level,
                        maid.m_20183_().m_7918_(0, -2, 0)) != null) {
            return;
        }
        Optional<LivingEntity> ot = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
        if (ot.isEmpty() || !ot.get().m_6084_()) {
            return;
        }
        LivingEntity target = ot.get();
        // 兜底清 WALK_TARGET（MoveToTargetSink 已被 mixin 取消，双保险防时序）
        maid.m_6274_().m_21936_(MemoryModuleType.f_26370_);
        // 早期内部：跳劈暴击检测——放在坠落早退【之前】：跳劈的命中发生在下落中
        //（fallDistance > 2.5 时 meleeTick 已早退），这里独立捕捉"空中 + 攻击冷却
        // 刚写入"的瞬间，在目标身上喷暴击粒子（玩家跳劈同款特效）
        this.tickJumpCrit(level, maid, target);
        // 坠落中不导航：让落地水/物理接管（防战术行为干扰落地水的停导航）。
        // 早期内部：旧 m_20162_() 实为 isSneaking（字节码实证 getFlag(1)），
        // 改用 fallDistance 直接判定——落距 > 2.5 即视为坠落中
        // 早期内部：阈值 2.5 → 4.0——跳劈斩（dash）起跳 0.75 落距约 3.5（无伤，
        // 不需要落地水），旧阈值把 dash 跳劈落地瞬间误判"坠落中"→ 落地后 1~2 tick
        // 站立空档不移动不攻击（"跳劈连贯性差"的一环）；>4 才是真正坠落（落地水接管）
        if (maid.f_19789_ > 4.0f) {
            return;
        }
        ItemStack main = maid.m_21205_();
        // 分类看【当前任务】而非物品：三叉戟两树都不是 ProjectileWeaponItem（近战却有 8 点攻击力），
        // 按物品切会把「攻击任务持三叉戟」也扔进远程风筝——正是「原地转圈不打架」；
        // 判定口径与 AutoCombatSwitch.isRangedTask 一致（按任务 UID）。
        // 【R1253】战斗走位探针
        if (this.probeCd-- <= 0) {
            this.probeCd = 20;
            boolean ranged = main.m_41720_() instanceof ProjectileWeaponItem
                    || GunCompat.isGun(main) || isRangedTaskActive(maid);
            LOGGER.info("combat-probe: task={} uid={} main={} dist={} branch={}",
                    maid.getTask() == null ? "null" : maid.getTask().getClass().getSimpleName(),
                    maid.getTask() == null ? "null" : maid.getTask().getUid(),
                    main.m_41619_() ? "empty"
                            : net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(main.m_41720_()),
                    String.format("%.1f", maid.m_20270_(target)), ranged ? "RANGED" : "MELEE");
        }
        if (main.m_41720_() instanceof ProjectileWeaponItem
                || GunCompat.isGun(main)
                || isRangedTaskActive(maid)) {
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_RANGED.get()) {
                this.rangedTick(maid, target);
            }
        } else if (com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_MELEE.get()) {
            this.meleeTick(maid, target);
        }
    }

    @Override
    protected boolean m_6737_(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        if (!m_6114_(level, maid)) {
            return false; // 目标消失/切任务/超距 → 交还移动权
        }
        return true;
    }

    /* ============ 近战 ============ */

    private void meleeTick(EntityMaid maid, LivingEntity target) {
        double dist = maid.m_20270_(target);
        boolean cooling = maid.m_6274_().m_21952_(MemoryModuleType.f_26373_).isPresent();
        // 【早期内部一千〇六十】重锤 + 风弹：贴脸是猛击的前置条件。
        // 旧版的三套走位全都在把她往外推——攻击完成后撤 3.5 格、贴进 2 格退到 3 格、
        // 平时按 2.2 格绕圈——而猛击只认 2 格内，于是风弹几乎永远没机会起跳。
        // 这一档保留"靠近/绕圈"，但不再后撤、不再贴脸拉开，绕圈半径压到 1.6 格。
        boolean maceWeapon = MaidMaceSmashBehavior.isMace(maid.m_21205_());
        boolean maceLeap = maceWeapon && MaidMaceSmashBehavior.maceLeapMode(maid);
        double stopRange = MELEE_MELEE_RANGE;
        double backTrigger = KITE_MELEE_RANGE;
        double orbitRadius = com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_ORBIT_RADIUS.get();
        float approachSpeed = 1.0f;
        // 攻击完成瞬间（冷却记忆刚写入）→ 后撤拉扯：打一刀退一步
        // 早期内部：只适用于横扫——跳劈期间（jumpAir）不触发后撤（跳劈是接近
        // 动作，跳完不该后退）；重锤档后退就再也回不到猛击距离，同样不触发。
        if (cooling && !this.wasCooling && !this.jumpAir && !maceLeap) {
            // 【R1255】命中计数：冷却记忆从无到有 = 她刚真的挥出去过一次
            LOGGER.info("melee-hit: dist={} weapon={}", String.format("%.1f", dist),
                    maid.m_21205_().m_41720_().getClass().getSimpleName());
            this.retreatTicks = RETREAT_TICKS;
        }
        this.wasCooling = cooling;
        if (this.retreatTicks > 0) {
            this.retreatTicks--;
            // 早期内部：后撤 3.5 格（原 3.0，更明显躲开敌人攻击范围）
            // 早期内部八百二十八：速度 1.3 → 1.0（——
            // 本 mod 不再给女仆额外速度加成，后撤距离仍保留 3.5 格）
            this.navigateAway(maid, target, 3.5, 1.0f);
            return;
        }
        // 早期内部：近战贴脸后退——敌人贴进 2 格内主动后退拉开（不再贴身互搏：
        // 贴身白挨敌人近战刀，女仆手长退到 3 格照样挥砍）。触发条件天然满足
        // "战斗 + 非自保"：本行为在自保移动类保命动作时已让位（m_6725_ 开头
        // isMovingToSurvive），能走到这里就是正常战斗走位。
        // 与打一刀退一步（retreatTicks，攻击瞬间 14 tick 后撤）互补：前者是
        // 攻击节奏的短撤，这里是贴脸持续拉开；与跳劈互补：贴脸（<2 格）不跳劈，
        // 后退拉开到 3 格后再蛇形接近/跳劈——斧的"跳劈→普攻→后退"节奏由此成立
        if (com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_MELEE_KITE.get()
                && dist < backTrigger && !this.jumpAir && !maceLeap) {
            // 早期内部八百二十八：速度 1.15 → 1.0（不再额外加速；贴脸拉开距离的走位保留）
            this.navigateAway(maid, target, KITE_BACK_DIST - dist, 1.0f);
            return;
        }
        if (dist > stopRange) {
            // 早期内部：跳劈触发重构——【距离触发 + 人数分流】：
            // - 离得太远（> JUMP_DASH_DIST，跳劈近距上限之外）→ 冷却好就【大跳】
            //   跳过去给跳劈（不论敌方多少）；太远（>6.5，大跳够不着）先走近再跳
            //   （早期内部：旧 12 起跳会"大跳完还剩一大截"，已收紧到实际可达）。
            // - 跳劈距离内按【索敌范围敌人数量】分流：
            //   单敌 → 主体跳劈（70% 概率——"主体仍然是尝试跳劈"），跳劈空档由
            //   女仆框架 正常攻击穿插横扫补伤害（不再有单独的"平A"状态）；
            //   多敌（索敌范围 ≥2）→ 尽可能横扫（跳劈概率降到 12%）。
            boolean crowd = this.nearbyEnemies(target, CROWD_RADIUS) >= 2;
            // 早期内部：大跳（跳劈斩）10 秒冷却——CD 期间远距不再必跳（先走近），
            // 近距的 30% 跳劈斩概率也被抑制（只做普通垂直跳）；正常跳劈不受影响
            boolean dashReady = this.jumpDashCooldown <= 0;
            // 早期内部：斧特殊战术——斧无横扫（ToolActions.SWORD_SWEEP 只有剑），
            // 跳劈是它唯一的高伤手段：每一击都尝试跳劈（无视单/群怪分流——旧版
            // 70% 概率 + 群怪全禁是剑的横扫节奏，不适用于斧）
            boolean axeMode = maid.m_21205_().m_41720_()
                    instanceof net.minecraft.world.item.AxeItem;
            // 【早期内部一千零五十九】重锤不走这套通用跳劈：它的起跳猛击由
            // MaidMaceSmashBehavior 统一管（风弹 + 贴身 2 格），这里再跳一次只会
            // 让她“一直在起跳”。重锤档保持地面平A，等敌人贴脸再交给猛击行为。
            boolean maceMode = maceWeapon;
            // 早期内部c：群怪抑制跳劈——多敌（索敌范围 ≥2）时【完全不跳劈】
            //（旧版 12% 概率仍会跳，反馈"面对群怪反而特别喜欢用跳劈"；
            // 群怪应尽最大可能横扫补伤害，跳劈单体收益低还破坏横扫节奏）
            // 【R1228】持激流三叉戟 + 攻击模式 + 「只打冲刺」：跳劈（普通跳劈与抛物线大跳）整段关闭，
            // 那几拍全部让给旋转冲刺——否则跳起来那一下会被判成"又跳又砍"，冲刺永远接不上。
            if (this.jumpCooldown <= 0 && dist > 1.8 && !maceMode
                    && !MaidTridentSpinBehavior.silencesPlainMelee(maid)) {
                boolean tryJump;
                if (axeMode) {
                    // 斧：跳劈距离内 100% 尝试跳劈；更远需大跳 → 受 10 秒大跳 CD
                    // 约束（CD 期间先走近再跳）
                    tryJump = dist <= JUMP_DASH_DIST
                            || (dist < JUMP_DASH_MAX && dashReady);
                } else if (dist > JUMP_DASH_DIST) {
                    tryJump = dist < JUMP_DASH_MAX && dashReady && !crowd; // 远距大跳受 CD + 群怪抑制
                } else {
                    // 跳劈距离内：单敌必跳劈（早期内部：100%——跳劈空档由 女仆框架
                    // 攻击行为穿插横扫）/ 多敌完全不跳（早期内部c 群怪尽横扫）
                    tryJump = crowd ? false
                            : maid.m_217043_().m_188501_() < SOLO_JUMP_CHANCE;
                }
                if (tryJump) {
                    // 早期内部：跳劈更帅——30% 概率【跳劈斩】：朝敌人方向【跳】过去
                    //（早期内部：起跳 0.75 ≈ 3.5 格峰高、水平按距离缩放滑翔——弧线
                    //  明显，下落中挥刀 + 大击退，见 tickJumpCrit）；其余情况普通
                    //  跳劈（纯垂直 0.42，玩家同款高度，见下方 早期内部 分支）。
                    // 早期内部：远距大跳 = 强制跳劈斩（跳过去）；近距 30% 概率斩、否则竖直跳
                    // 早期内部：大跳受 10 秒 CD——CD 期间近距只做普通跳劈（不受影响）
                    this.dashAttack = dist > JUMP_DASH_DIST
                            || (dashReady && maid.m_217043_().m_188501_() < 0.3);
                    if (this.dashAttack) {
                        double dx = target.m_20185_() - maid.m_20185_();
                        double dz = target.m_20189_() - maid.m_20189_();
                        double len = Math.sqrt(dx * dx + dz * dz);
                        if (len < 0.01) {
                            len = 1.0;
                            dx = 0.0;
                            dz = 0.0;
                        }
                        // 早期内部：抛物线大跳（要求"那种抛物线曲线"）——
                        // 落地水，早期内部 历史实证值；落地时清 fallDistance 无伤）；
                        // 每 tick 衰减 0.91，0.5 初速滞空 ≈19 tick 全程位移仅 ≈4.6
                        // 格（旧 dist*0.05 公式在 6 格起跳只给 0.3，落点距敌 3+ 格、
                        // 下落中 3D 距离 >3.1 砍不中 = "大跳完还剩相当远"的尴尬）；
                        // 新公式 (dist-2.5)/7 让下落中段（t≈15~17）恰好进入 3.1
                        // 命中窗口，落点距敌 ≈1.4~2.4 格（贴近不扑空）
                        double horiz = Math.max(JUMP_DASH_HORIZ_MIN,
                                Math.min(JUMP_DASH_HORIZ_MAX, (dist - 2.5) / 7.0));
                        maid.m_20256_(new net.minecraft.world.phys.Vec3(
                                dx / len * horiz, JUMP_DASH_VERTICAL, dz / len * horiz));
                        // 早期内部：大跳 10 秒 CD（防连续大跳）
                        this.jumpDashCooldown = JUMP_DASH_CD;
                    } else {
                        // 早期内部：普通跳劈 = 纯玩家式跳劈——【不改变平面速度】
                        //（X/Z 原样保留，行走继续、空中滑翔逼近），仅把 Y 设为
                        // 玩家跳跃同款 0.42（峰高 ≈1.25 格，跟玩家完全一致），
                        // 隔零点几秒后下落中挥刀暴击（见 tickJumpCrit）。
                        // 旧版（早期内部）水平前扑 0.3 与导航移动互相叠加干扰、
                        // 落点漂移 → 观感就是"莫名其妙跳一下"（动作同步没到位）；
                        // 纯垂直跳后女仆按行走速度滑翔，动作自然连贯、砍得中。
                        net.minecraft.world.phys.Vec3 mv = maid.m_20184_();
                        maid.m_20256_(new net.minecraft.world.phys.Vec3(
                                mv.m_7096_(), JUMP_VELOCITY, mv.m_7094_()));
                    }
                    this.jumpAir = true; // 标记跳劈空中状态（暴击挥砍检测用）
                    this.critDone = false;
                    // 早期内部：记录起跳时刻（挥砍延迟——先跳、隔一会再出刀）
                    this.jumpStartTime = maid.m_9236_().m_46467_();
                    // 早期内部：单敌跳劈冷却 25 → 40 tick（2 秒一次）——旧 1.25 秒一次
                    // 女仆几乎不停跳劈（"兔子跳"），连贯性/节奏差；2 秒一次更像战术动作，
                    // 中间留给绕圈/普攻/横扫衔接
                    this.jumpCooldown = crowd ? JUMP_COOLDOWN : 40;
                    // 早期内部：跳劈诊断日志（确认"有没有产生跳劈"用）
                    LOGGER.info("jump attack trigger: maid={} dist={} dash={} crowd={} axe={}",
                            maid.m_5446_() != null ? maid.m_5446_().getString() : maid.m_20148_(),
                            String.format("%.1f", dist), this.dashAttack, crowd, axeMode);
                }
            }
            // 早期内部：蛇形走位逼近（每 8 tick 换侧偏方向，左右摆动躲箭）——
            // 替代旧固定横向偏置的弧形接近；面对远程敌人配合时机举盾 = 举盾蛇形推进
            if (this.serpentTick-- <= 0) {
                this.serpentTick = 8;
                this.serpentSide = -this.serpentSide;
            }
            this.navigateArc(maid, target, this.serpentSide * 1.2, approachSpeed);
        } else {
            // 贴脸绕圈：圆周侧移，12~20 tick 换向
            if (this.orbitSwapTick-- <= 0) {
                this.orbitSwapTick = 12 + maid.m_217043_().m_188503_(9);
                this.orbitSide = -this.orbitSide;
            }
            this.navigateOrbit(maid, target,
                    maceLeap ? MACE_ORBIT_RADIUS : orbitRadius, approachSpeed);
        }
        if (this.jumpCooldown > 0) {
            this.jumpCooldown--;
        }
        if (this.jumpDashCooldown > 0) {
            this.jumpDashCooldown--;
        }
    }

    /** 早期内部：目标周围 radius 格内的敌对单位数（Monster 类；横扫范围命中数判定用） */
    private int nearbyEnemies(LivingEntity target, double radius) {
        try {
            return target.m_9236_().m_6443_(net.minecraft.world.entity.monster.Monster.class,
                    target.m_20191_().m_82400_(radius), m -> m.m_6084_()).size();
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", e); return 0;
        }
    }

    /**
     * （onGround）→ 不满足"空中命中"→ 暴击粒子永不触发（"跳劈不明显"根因）。
     * 现在跳劈的挥砍由本行为亲自执行：空中贴近目标 → 玩家式暴击结算（挥刀动画 +
     * 伤害（攻击力×1.5 + 附魔加成）+ 暴击粒子 + 暴击音效）。一次跳劈只砍一刀。
     * 0.42 跳）与跳劈斩（抛物线大跳）都走玩家暴击：伤害 = ATTACK_DAMAGE × 1.5
     * + 锋利加成，命中后触发火焰附加（主手）与荆棘反击（目标护甲）；跳劈斩
     * 额外大击退（1.5 力度劈飞，冲刺跳劈同款手感）。
     */
    private void tickJumpCrit(ServerLevel level, EntityMaid maid, LivingEntity target) {
        if (!this.jumpAir) {
            return;
        }
        if (maid.m_20096_()) {
            this.jumpAir = false; // 落地 → 本次跳劈结束
            this.critDone = false;
            // 早期内部：落地后不再禁横扫——跳劈空档由 女仆框架 正常攻击穿插横扫
            // 补伤害（反馈："平A没意义"——不再有单独的平A状态）
            // 早期内部：跳劈落地清摔落距离——抛物线大跳垂直初速 0.75（峰高
            // ≈3.5 格）自然摔落仍可能掉血，跳劈是进攻动作不应自损（早期内部：
            // 0.95→0.75 后落距 <4，也不再触发落地水）
            maid.f_19789_ = 0.0f;
            return;
        }
        // 早期内部：挥砍延迟——先跳起来、隔一段时间再出刀（观感同步：
        // 跳跃在前、伤害在后）。
        // 早期内部：普通跳劈延迟 7 tick（≈0.35 秒——0.42 垂直滞空 ≈10 tick，
        // 过峰后下落中出刀，"隔个零点几秒"）；跳劈斩延迟 11 tick（滞空 ≈19 tick，
        // 下落中段出刀）
        long elapsed = level.m_46467_() - this.jumpStartTime;
        int swingDelay = this.dashAttack ? 11 : 7;
        if (elapsed < swingDelay) {
            return;
        }
        if (!this.critDone && target.m_6084_()
                && maid.m_20270_(target) <= MELEE_MELEE_RANGE + 0.5) {
            if (this.swingCritHit(level, maid, target)) {
                this.critDone = true;
            }
        }
    }

    /**
     * 早期内部：玩家式暴击结算（对齐 Player.attack 暴击分支）——
     * 挥刀动画 + 伤害 = ATTACK_DAMAGE × 1.5 + 锋利附魔加成（暴击倍率只乘攻击力，
     * 附魔后加——与玩家完全一致），命中后喷暴击粒子 + 暴击音效（玩家暴击同款
     * "叮"声）；跳劈斩（大跳）额外把目标【大击退】劈飞（1.5 力度，方向 =
     * 女仆→目标——玩家冲刺跳劈的动量击退手感）；最后按玩家同款触发火焰附加
     * （主手）与荆棘反击（目标护甲）。
     */
    private boolean swingCritHit(ServerLevel level, EntityMaid maid, LivingEntity target) {
        // R1798：格挡奖励停手窗口只停攻击——跳劈暴击也不结算
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                && pauseAngel.duelAttackPaused()) {
            return false;
        }
        if (FriendlyFireGuard.isFriendly(maid, target)) {
            return false; // 主人/友方不做跳劈暴击
        }
        maid.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND); // 挥刀动画
        net.minecraft.world.item.ItemStack weapon = maid.m_21205_();
        float base = (float) maid.m_21133_(
                net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
        float ench = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44833_(
                weapon, target.m_6336_());
        float dmg = base * 1.5F + ench; // 玩家暴击：攻击力 × 1.5 + 附魔加成
        net.minecraft.world.damagesource.DamageSource source =
                maid.m_269291_().m_269333_(maid);
        float hpBefore = target.m_21223_();
        boolean hit = target.m_6469_(source, dmg);
        // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——天使的跳劈对女仆走注入
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                && target.m_6084_() && !target.m_5833_() && angel.m_6779_(target)
                && target.m_21223_() >= hpBefore - 0.01F) {
            hit |= com.maidsmart.angel.AngelRules.forceMaidDamage(target, source, hpBefore,
                    dmg, com.maidsmart.angel.AngelRules.maidDamageFloor(angel, target),
                    false, "跳劈·女仆");
        }
        if (!hit) {
            return false;
        }
        if (this.dashAttack) {
            double dx = target.m_20185_() - maid.m_20185_();
            double dz = target.m_20189_() - maid.m_20189_();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len > 0.01) {
                target.m_147240_(1.5, dx / len, dz / len);
            }
            this.spawnCritParticles(level, target, 16); // 跳劈斩粒子更多更帅
            this.playCritSound(level, target);
            LOGGER.info("jump dash crit: maid={} target={} dmg={}",
                    maid.m_5446_() != null ? maid.m_5446_().getString() : maid.m_20148_(),
                    target.m_5446_() != null ? target.m_5446_().getString() : target.m_6095_().toString(),
                    String.format("%.1f", dmg));
        } else {
            this.spawnCritParticles(level, target, 12);
            this.playCritSound(level, target);
            LOGGER.info("jump crit hit: maid={} target={} dmg={}",
                    maid.m_5446_() != null ? maid.m_5446_().getString() : maid.m_20148_(),
                    target.m_5446_() != null ? target.m_5446_().getString() : target.m_6095_().toString(),
                    String.format("%.1f", dmg));
        }
        // 玩家同款附魔后效：火焰附加（主手——m_44896_ 只扫护甲，女仆非玩家，
        // 按 Player.attack 的 m_44914_ 逻辑手动点燃）+ 荆棘（目标护甲反击）
        int fireAspect = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44914_(maid);
        if (fireAspect > 0 && !target.m_6060_()) {
            target.m_20254_(fireAspect * 4);
        }
        net.minecraft.world.item.enchantment.EnchantmentHelper.m_44823_(target, maid);
        return true;
    }

    /** 早期内部：暴击粒子（minecraft:crit，count 颗大扩散——普通跳劈 12 颗、跳劈斩 16 颗） */
    private void spawnCritParticles(ServerLevel level, LivingEntity target, int count) {
        try {
            net.minecraft.core.particles.SimpleParticleType crit =
                    (net.minecraft.core.particles.SimpleParticleType) net.minecraftforge.registries.ForgeRegistries.PARTICLE_TYPES
                            .getValue(new net.minecraft.resources.ResourceLocation("minecraft:crit"));
            if (crit == null) {
                return;
            }
            double x = target.m_20185_();
            double y = target.m_20186_() + target.m_20206_() * 0.6; // 身体中上部
            double z = target.m_20189_();
            AngelVfx.send(level, crit, x, y, z, count, 0.3, 0.2, 0.3, 0.2);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
        }
    }

    /** 早期内部：暴击音效（玩家暴击同款 minecraft:entity.player.attack.crit——明显的提示声） */
    private void playCritSound(ServerLevel level, LivingEntity target) {
        try {
            net.minecraft.sounds.SoundEvent snd =
                    net.minecraftforge.registries.ForgeRegistries.SOUND_EVENTS.getValue(
                            new net.minecraft.resources.ResourceLocation("minecraft:entity.player.attack.crit"));
            if (snd == null) {
                return;
            }
            level.m_5594_(null, target.m_20183_(), snd,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.0f);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
        }
    }

    /* ============ 远程 ============ */

    private void rangedTick(EntityMaid maid, LivingEntity target) {
        // 【R1195】禁止火把式自弹：敌人进 8 格就把自己弹开（每 2 秒最多一次）
        if (MaidInterdictionPush.tryPush(maid, target, (ServerLevel) maid.m_9236_(), false)) {
            return;
        }
        double dist = maid.m_20270_(target);
        // 早期内部四十（反馈："远程被贴身时自动对周围敌人触发一次近战攻击及
        // 击退——伤害取包内 DPH 最高的近战武器，无近战武器为 1，带近战特效动作"）：
        // 敌人贴进 2 格内（近战威胁距离）且反击冷却好 → 一次 AOE 近战反击：
        // 摆臂 + 横扫粒子音效（近战该有的特效）+ 目标伤害（DPH 最高的近战武器，
        // 空手/无近战武器 1 点）+ 原版击退（knockback 同玩家攻击）。
        // 冷却 40 tick（2 秒）防每 tick 连拍；反击后照常走下面的拉开走位。
        if (this.counterCooldown > 0) {
            this.counterCooldown--;
        }
        if (dist <= MELEE_COUNTER_RANGE && this.counterCooldown <= 0) {
            this.meleeCounterAttack(maid, target);
            this.counterCooldown = MELEE_COUNTER_COOLDOWN;
        }
        ItemStack main = maid.m_21205_();
        // 早期内部：枪械走 女仆框架 枪械距离配置（与 gun_attack 任务同源）；三叉戟不是
        // ProjectileWeaponItem → 任务搜索半径兜底；弓/弩用原版 getRange（弓 15 / 弩 8）
        int maxRange = main.m_41720_() instanceof ProjectileWeaponItem pw
                ? pw.m_6615_()
                : GunCompat.isGun(main) ? (int) GunCompat.gunMaxRange()
                : (int) maid.searchRadius();
        // 早期内部一百六十六：理想射程强制下限 COMBAT_KITE_MIN_DIST（7 格）——三叉戟/
        // 弩的 maxRange 小（8~10），旧版 ideal 只有 4.8~6 格 = 贴脸放风筝（"远程还
        // 近身"的直接原因）；任何远程武器都保持 ≥7 格清晰射程
        double ideal = Math.max(maxRange
                        * com.maidsmart.config.MaidSmartConfig.COMBAT_TACTICS_KITE_RANGE.get(),
                com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_MIN_DIST.get());
        // 早期内部一百六十六：远程走位诊断（每 2 秒一条，latest.log 搜 "ranged kite"）
        // ——确认远程走位在跑、理想射程算得对不对
        if (++this.rangedDiagTick >= 40) {
            this.rangedDiagTick = 0;
            LOGGER.info("ranged kite: maid={} task={} main={} dist={} ideal={}",
                    maid.m_5446_() != null ? maid.m_5446_().getString() : maid.m_20148_(),
                    maid.getTask() != null && maid.getTask().getUid() != null
                            ? maid.getTask().getUid() : "null",
                    main.m_41619_() ? "empty"
                            : net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(main.m_41720_()),
                    String.format("%.1f", dist), String.format("%.1f", ideal));
        }
        // 【远程风筝】只按 ideal×0.55 判定后退、退到 ideal-dist+2 就绕圈时，怪几乎全程
        // 贴在 5~7 格，看不出在放风筝。修复：退到 ideal+2、后退速度 1.3、绕圈取 ideal。
        // 【R1187】"拉开以后又尝试靠近"：后退落点是 ideal+3，下一 tick 却落进"理想距离"
        // 分支按 ideal 绕圈，等于自己把 3 格走回去。改法：①后退一次进入 3 秒身位保持期，
        // 期内绕圈半径抬到 ideal+余量、贴脸阈值抬到 ideal；②后退方向走八方向评分
        // （避岩浆、避怪群）并承诺 0.6 秒不换向。
        double retreatTrigger = this.kiteStandoffTicks > 0 ? ideal : ideal * 0.80;
        double approachDist = this.kiteStandoffTicks > 0
                ? ideal + com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_STANDOFF_MARGIN.get() + 4.0
                : ideal * 1.5;
        if (dist < retreatTrigger) {
            // 太近（弓贴脸 = 废物）：后退拉开到理想射程外 3 格。
            // 【R1185】实测日志：弩手 ideal=7.0，距离在 2.0~5.8 格来回 20 秒——后退没跑出净位移。
            // 三处修正：①后退速度 1.0 → COMBAT_KITE_SPEED（同速追兵下 1.0 = 原地踏步）；
            // ②落点保持方向承诺时长再重算（每 tick 换点 = 每 tick 重算路径 = 进度清零）；
            // ③路被地形截断时用直连移动兜底，别站着挨打。
            double gapX = this.kiteAwayPos == null ? 0.0 : this.kiteAwayPos.f_82479_ - maid.m_20185_();
            double gapZ = this.kiteAwayPos == null ? 0.0 : this.kiteAwayPos.f_82481_ - maid.m_20189_();
            if (this.kiteAwayPos == null || this.kiteAwayHold <= 0
                    || gapX * gapX + gapZ * gapZ < 2.25) {
                this.kiteAwayPos = this.kiteRetreatPoint(maid, target,
                        ideal + com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_STANDOFF_MARGIN.get());
                this.kiteAwayHold = com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_COMMIT_TICKS.get();
                this.kiteStallTicks = 0;
                this.kiteStandoffTicks = com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_STANDOFF_TICKS.get();
            } else {
                this.kiteAwayHold--;
            }
            this.navigateToPoint(maid, this.kiteAwayPos,
                    com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_SPEED.get().floatValue());
            if (maid.m_21573_().m_26571_() && ++this.kiteStallTicks >= com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_STALL_TICKS.get()) {
                // 直连移动（不走寻路）：至少先离开这一步，下一轮再找新落点
                maid.m_21566_().m_6849_(this.kiteAwayPos.f_82479_,
                        this.kiteAwayPos.f_82480_, this.kiteAwayPos.f_82481_,
                        com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_SPEED.get().floatValue());
            }
        } else if (dist > approachDist) {
            // 太远：前进逼近（身位保持期内门槛抬到 ideal+余量+4，避免刚拉开就冲回去）
            this.kiteAwayPos = null;
            this.kiteStallTicks = 0;
            this.kiteStandoffTicks = 0;
            this.navigateTo(maid, target, 1.0f);
        } else {
            // 理想距离：横移绕圈放风筝。身位保持期内半径 = ideal+余量（守刚拉开的距离），
            // 期外回到 ideal 圆周；15~25 tick 换向
            this.kiteAwayPos = null;
            this.kiteStallTicks = 0;
            if (this.orbitSwapTick-- <= 0) {
                this.orbitSwapTick = 15 + maid.m_217043_().m_188503_(11);
                this.orbitSide = -this.orbitSide;
            }
            double orbitRadius = ideal;
            if (this.kiteStandoffTicks > 0) {
                orbitRadius = ideal + com.maidsmart.config.MaidSmartConfig.COMBAT_KITE_STANDOFF_MARGIN.get();
                this.kiteStandoffTicks--;
            }
            this.navigateOrbit(maid, target, orbitRadius, 1.0f);
        }
    }

    /* ============ 远程被贴身的近战反击（早期内部四十） ============ */

    /** 反击触发距离（格）——敌人贴进此距离内触发一次近战反击（2.0 = 近战威胁距离） */
    private static final double MELEE_COUNTER_RANGE = 2.0;
    /** 反击冷却（tick，2 秒）——防贴身状态下每 tick 连拍 */
    private static final int MELEE_COUNTER_COOLDOWN = 40;
    /** 反击冷却计数 */
    private int counterCooldown = 0;
    /** 早期内部一百六十六：远程走位诊断节流（每 2 秒一条，latest.log 搜 "ranged kite"） */
    private int rangedDiagTick = 0;

    /**
     * 早期内部四十：近战反击——对贴身的当前目标（及 2 格内其他敌人）造成一次
     * 近战打击 + 击退。伤害 = 背包 DPH（单发伤害）最高的近战武器，无近战武器 1 点。
     * 特效动作：摆臂（swing）+ 横扫粒子（levelEvent 2004，玩家横扫同款）+ 打击音效
     * （目标受击音）+ 原版击退（m_19970_ push，同 LivingEntity.knockback）。
     * 不切换主手武器（远程武器保持在手——反击是瞬发动作不是换装）。
     */
    private void meleeCounterAttack(EntityMaid maid, LivingEntity target) {
        try {
            // R1798：格挡奖励停手窗口只停攻击——追击反击的横扫也不结算
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                    && pauseAngel.duelAttackPaused()) {
                return;
            }
            ServerLevel level = (ServerLevel) maid.m_9236_();
            // 早期内部五百零五【隔墙扫到墙后怪】：本反击按"目标周围 2 格 AABB"横扫，
            // 旧版只查 FriendlyFireGuard，**没有视线判定**——隔着一堵墙时目标贴墙站着，
            // 她的横扫范围会穿过墙把墙后的怪一起打到（比"空挥"更糟：是真掉血）。
            // 与 女仆框架 原生近战同口径（它出手前必过 nearestVisibleLivingEntities.contains
            // → Sensing.hasLineOfSight），这里补上：主目标看不见就整段不做（连挥臂粒子
            // 都不放，免得看起来像打了）；看见才继续，逐个受害者再各查一次视线
            // （AABB 里的其他怪也可能被墙挡住，不能只看主目标）。
            if (!SelfPreservationBehavior.hasSight(maid, target)) {
                return;
            }
            // 1. 背包 DPH 最高的近战武器（无 → 1 点空手伤害）
            ItemStack bestWeapon = findBestMeleeWeapon(maid);
            float damage = 1.0f;
            if (!bestWeapon.m_41619_()) {
                float atk = weaponAttack(bestWeapon);
                if (atk > damage) {
                    damage = atk;
                }
            }
            // 2. 动作 + 特效：摆臂 + 横扫粒子（2004 = sweep attack，玩家横扫同款）
            maid.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
            level.m_46796_(2004, target.m_20183_(), 0);
            // 3. 对贴身的当前目标 + 2 格内其他敌人各打一下（小范围横扫语义）。
            // 伤害源用女仆的伤害指示器（m_269291_）构造——附魔/药水等加成照常生效
            for (LivingEntity victim : level.m_6443_(LivingEntity.class,
                    target.m_20191_().m_82400_(MELEE_COUNTER_RANGE),
                    e -> e != maid && e.m_6084_() && !maid.m_7307_(e)
                            && !FriendlyFireGuard.isFriendly(maid, e))) {
                // 早期内部五百零五：被墙挡住的受害者不结算（横扫不能穿墙）
                if (!SelfPreservationBehavior.hasSight(maid, victim)) {
                    continue;
                }
                net.minecraft.world.damagesource.DamageSource sweepSource =
                        maid.m_269291_().m_269333_(maid);
                float hpBefore = victim.m_21223_();
                victim.m_6469_(sweepSource, damage);
                // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——天使横扫对女仆走注入
                if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                        && victim instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                        && victim.m_6084_() && !victim.m_5833_() && angel.m_6779_(victim)
                        && victim.m_21223_() >= hpBefore - 0.01F) {
                    com.maidsmart.angel.AngelRules.forceMaidDamage(victim, sweepSource,
                            hpBefore, damage,
                            com.maidsmart.angel.AngelRules.maidDamageFloor(angel, victim),
                            false, "横扫·女仆");
                }
                // 原版击退（m_147240_ = knockback，方向 = 女仆→受害者，强度 0.5 = 玩家普攻级）
                double dx = victim.m_20185_() - maid.m_20185_();
                double dz = victim.m_20189_() - maid.m_20189_();
                double len = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
                victim.m_147240_(0.5, dx / len, dz / len);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
        }
    }

    /** 物品攻击力属性值（ItemStack.m_41638_ 属性修饰表 → m_22182_ 基值+m_22183_？
     *  简化：直接读修饰符表里攻击力的【基值+修饰和】——与原版 getAttackDamageAttribute
     *  同口径；无该属性返回 -1——调用方判负跳过） */
    private static float weaponAttack(ItemStack stack) {
        try {
            var mods = stack.m_41638_(net.minecraft.world.entity.EquipmentSlot.MAINHAND)
                    .get(net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
            if (mods == null) {
                return -1.0f;
            }
            // Multimap：修饰符 amount 之和即武器基伤（原版武器只有一个基伤修饰符）
            float total = 0;
            for (net.minecraft.world.entity.ai.attributes.AttributeModifier mod : mods) {
                total += (float) mod.m_22218_();
            }
            return total;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", e); return -1.0f;
        }
    }

    /**
     * 近战武器之外，于是远程任务被贴身时的近战反击（{@link #meleeCounterAttack}）
     * 找不到三叉戟、只能按"无近战武器 1 点"结算——**手里握着 8 点攻击力的三叉戟
     * 却拍出 1 点**。三叉戟是双用武器（近战 8.0 攻击力，javap 实证），该参与评分。
     * 仍然排除的是**纯投射武器**：弓/弩（`ProjectileWeaponItem`）与枪械
     * （它们没有可用的近战形态，枪械贴脸也不是挥砍）。
     * 剑/斧/镐/拔刀剑/史诗武器/三叉戟等按攻击力属性自然参与评分。 找不到返回 EMPTY 栈（调用方按 1 点伤害处理）。
     */
    private static ItemStack findBestMeleeWeapon(EntityMaid maid) {
        ItemStack best = ItemStack.f_41583_;
        float bestDmg = 0;
        try {
            net.minecraftforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (s.m_41619_()) {
                    continue;
                }
                net.minecraft.world.item.Item it = s.m_41720_();
                // 纯远程武器排除（弓/弩 = ProjectileWeaponItem；枪械）；三叉戟不算
                if (it instanceof ProjectileWeaponItem || GunCompat.isGun(s)) {
                    continue;
                }
                float dmg = weaponAttack(s);
                if (dmg <= 0) {
                    continue; // 无攻击力属性 = 非武器
                }
                if (dmg > bestDmg) {
                    bestDmg = dmg;
                    best = s;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
        }
        return best;
    }

    /* ============ 导航辅助（全部直连导航，绕开 MoveToTargetSink） ============ */

    /** 直线走向目标 */
    private void navigateTo(EntityMaid maid, LivingEntity target, float speed) {
        maid.m_21573_().m_26519_(target.m_20185_(), target.m_20186_(), target.m_20189_(), speed);
    }

    /** 远离目标：反方向走 dist 格（带地面高度修正） */
    private void navigateAway(EntityMaid maid, LivingEntity target, double dist, float speed) {
        double dx = maid.m_20185_() - target.m_20185_();
        double dz = maid.m_20189_() - target.m_20189_();
        double len = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
        double tx = maid.m_20185_() + dx / len * dist;
        double tz = maid.m_20189_() + dz / len * dist;
        maid.m_21573_().m_26519_(tx, this.groundY(maid, tx, tz), tz, speed);
    }

    /** 【R1185】"背离目标 dist 格"的落点（不移动，只算坐标）——远程后退用它一次算好、保持几 tick */
    private net.minecraft.world.phys.Vec3 retreatPoint(EntityMaid maid, LivingEntity target, double dist) {
        double dx = maid.m_20185_() - target.m_20185_();
        double dz = maid.m_20189_() - target.m_20189_();
        double len = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
        double tx = maid.m_20185_() + dx / len * dist;
        double tz = maid.m_20189_() + dz / len * dist;
        return new net.minecraft.world.phys.Vec3(tx, this.groundY(maid, tx, tz), tz);
    }

    /** 【R1187】后退落点：先向自保的八方向评分要一个"能走的方向"（避岩浆、避怪群），
     *  且方向必须与"背离目标"一致才采用；否则退回纯径向的 {@link #retreatPoint}。
     *  这样远程风筝用的是与「临阵脱逃」同一套方向判断，不用另写一份几何。 */
    private net.minecraft.world.phys.Vec3 kiteRetreatPoint(EntityMaid maid, LivingEntity target,
                                                           double dist) {
        int[] dir = SelfPreservationBehavior.disengageDir(maid, target);
        if (dir != null && (dir[0] != 0 || dir[1] != 0)) {
            double awayX = maid.m_20185_() - target.m_20185_();
            double awayZ = maid.m_20189_() - target.m_20189_();
            if (dir[0] * awayX + dir[1] * awayZ >= 0.0) {
                double len = Math.sqrt((double) dir[0] * dir[0] + (double) dir[1] * dir[1]);
                double step = Math.max(3.0, dist - maid.m_20270_(target));
                double tx = maid.m_20185_() + dir[0] / len * step;
                double tz = maid.m_20189_() + dir[1] / len * step;
                return new net.minecraft.world.phys.Vec3(tx, this.groundY(maid, tx, tz), tz);
            }
        }
        return this.retreatPoint(maid, target, dist);
    }

    /**
     * 【R1243】长矛链路复用这里的"退一步"：与 {@link #navigateAway} / {@link #navigateToPoint}
     * 同一条直连导航，不再另写一套位移——长矛那边之前自己推 MoveControl + 写速度，
     * 正是"转向了却往原方向滑"的来源。
     */
    public static void stepBackTo(EntityMaid maid, net.minecraft.world.phys.Vec3 point, float speed) {
        try {
            maid.m_21573_().m_26519_(point.f_82479_, point.f_82480_, point.f_82481_, speed);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatTacticsBehavior", ignored);
        }
    }

    /** 【R1185】走到一个已算好的落点（直连导航） */
    private void navigateToPoint(EntityMaid maid, net.minecraft.world.phys.Vec3 point, float speed) {
        maid.m_21573_().m_26519_(point.f_82479_, point.f_82480_, point.f_82481_, speed);
    }

    /** 弧形接近：目标点带横向偏置（绕到侧面打，少吃迎面刀） */
    private void navigateArc(EntityMaid maid, LivingEntity target, double side, float speed) {
        double dx = target.m_20185_() - maid.m_20185_();
        double dz = target.m_20189_() - maid.m_20189_();
        double len = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
        double px = target.m_20185_() + (-dz / len) * side;
        double pz = target.m_20189_() + (dx / len) * side;
        maid.m_21573_().m_26519_(px, this.groundY(maid, px, pz), pz, speed);
    }

    /** 绕圈：以目标为圆心、半径 r 的圆周切向运动。角速度与半径成反比
     *  （0.2 / r → 切向线速度恒约 0.2 格/tick ≈ 4 格/秒，略低于走路速度，
     *  导航目标点追得上，路径平滑不抖动——写死角速度在大半径时目标点
     *  每秒移动 12 格，导航会持续重算路径导致绕圈抖动） */
    private void navigateOrbit(EntityMaid maid, LivingEntity target, double r, float speed) {
        this.orbitAngle += this.orbitSide * (0.2 / Math.max(1.0, r));
        double px = target.m_20185_() + Math.cos(this.orbitAngle) * r;
        double pz = target.m_20189_() + Math.sin(this.orbitAngle) * r;
        maid.m_21573_().m_26519_(px, this.groundY(maid, px, pz), pz, speed);
    }

    /** 目标点地面高度：从女仆当前 y 向下找第一个非空气格（防导航目标悬空） */
    private double groundY(EntityMaid maid, double x, double z) {
        int y = (int) Math.floor(maid.m_20186_());
        for (int i = 0; i < 6; i++) {
            if (!maid.m_9236_().m_8055_(new net.minecraft.core.BlockPos(
                    (int) Math.floor(x), y - 1 - i, (int) Math.floor(z))).m_60795_()) {
                return y - i;
            }
        }
        return maid.m_20186_();
    }
}
