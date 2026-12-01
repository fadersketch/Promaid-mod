package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * <h2>
 * <p>第一次（727）：「女仆似乎不会让直升机悬停。而且在打精英敌人进行绕圈的时候，总是范围绕的特别大，
 *  而且高度很低。导致实际的命中率非常堪忧。最好是采用跟扫帚一样的机制，骑上直升机之后就进入悬停状态，
 *  离地三格左右。随后的盘旋也是悬停在同一高度盘旋。」
 * <p>第二次（728，**补正**）：「我是说跟随的时候保持离地三格的……但是遇到敌人还是要升高到比敌人高
 *  15 格的位置的呀，同时缩小绕圈的半径。」
 * <h2>七百二十七 那一版把两档混成了一档</h2>
 * <p>727 把"离地三格"套到了**所有**情形上（连接敌也一起改成离地三格），于是：
 * <ul>
 *   <li><b>跟随时</b>离地三格 —— 这是玩家要的，对；</li>
 *   <li><b>接敌时</b>也离地三格 —— 这是玩家 728 要修回来的：他要接敌时**升到敌人上方 15 格**高位俯射。</li>
 * </ul>
 * （默认 15）**，半径再收（默认 4）。两档互不影响。 <h2>七百二十六 那一版又错在哪（实机日志 + 反编译双实证）</h2> <ol> <li><b>"爬到敌人上方 15 格"被写进了俯仰</b>：直升机的**高度只由总距与悬停开关控制** （反编译 {@code 载具引擎工具.helicopterEngine} 实证——没有竖直轴输入），而俯仰 决定她往哪飞。726 把"比敌人高 15 格"翻译成"机头朝目标方向"，一旦敌人比她低很多 （实机日志 `高差=-24`），俯仰就把机头压向地面 → 越飞越低、贴地乱窜。</li> <li><b>半径借了扫帚那套 → 圈特别大</b>：{@code CombatOrbit.radius} 的区间是 {@code range(8) × 0.75 ~ orbitMax(10)}，再乘 {@code CombatManeuver.radiusScale} （蛇形/脱离再进还会放大）→ 实际能绕到 10 格以上。</li> </ol> <h2>本版口径（逐条对应玩家两次的话）</h2> <ul> <li><b>"跟随的时候保持离地三格"→ 七百三十三 更正为"比主人高三格"</b>：没有敌人时，目标高度 = **主人的 Y** + {@code airAlt}（默认 3）。由 {@link #hoverAt} 给出。 基准**只有主人这一个来源**——七百三十四 修掉了"拿她自己高度当基准"导致的棘轮。</li> *   <li><b>"遇到敌人还是要升高到比敌人高 15 格"</b>：有敌人时，目标高度 = **敌人所在位置** + {@code fightAlt}（默认 15），盘旋点也在这个高度上——由 {@link #combatTarget} 给出。 <b>关键区别</b>：这个高度进的是**目标点**（总距升到位），不是俯仰——所以不管敌人比她 高还是低，机头都不会被压向地面，她能真正稳在敌上方（这是 726 栽的那个坑）。</li> <li><b>"缩小绕圈的半径"</b>：半径改成独立的 {@code combat.ride.orbitRadius}（默认 4）， 不再乘 {@code CombatManeuver.radiusScale}；旋向/快慢仍复用 {@link CombatOrbit} （"跟扫帚一样的机制"——同一段状态机，只是半径口径独立且不放大）。</li> </ul> <p><b>关于 {@code CombatManeuver}</b>：本版**不接**它（那是扫帚的"蛇形/脱离再进/8字横切"， 每一种都要求机身有真实的加速度换向能力；直升机是悬停+侧移，套上去只会让圈忽大忽小、 高度忽高忽低——正是玩家抱怨的那两件事）。{@link CombatOrbit} 的半径/旋向/快慢三件仍然用， 所以"跟扫帚一样"体现在**机制同源**，不是照抄它那套机动。
 */
public final class MaidAirCombat {

    private MaidAirCombat() {
    }

    /* ==================== 状态表（按女仆 UUID，异常一律吞掉） ==================== */

    /** **跟随**时的悬停高度（离地格数，默认 3）——。 */
    public static double followAltCfg() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_AIR_ALT.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return 3.0;
        }
    }

    /**
     * **接敌**时的爬升高度（比敌人高多少格，默认 15）——
     *
     */
    public static double fightAltCfg() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_FIGHT_ALT.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return 15.0;
        }
    }

    /**
     * 必须先把机身升到**比目标高这么多格**（默认 20）。
     * <h2>
     * 「女仆在乘坐基洛夫空艇时，如果要进行投放炸药，那么要先自己向上飞 20 格，防止被炸到。」
     * <h2>为什么单独一个旋钮、而不是直接调「接敌高度」</h2>
     * 接敌高度（默认 15）管的是**所有**接敌站位——抬到 20 会让坦克/直升机这些不投弹的载具
     * 也一起飞得更高，没必要。只有"这一下有投弹意图"（见 {@link #hasBombIntent}）时才把 基准抬到本项。所以两档的关系是 {@code 实际高度 = max(接敌高度, 本项)}， 而本项默认更大 → 投弹时以本项为准。见 {@link #requiredAbove}。 <p>0 = 关掉这道闸（照旧想投就投）。 <p>【早期内部七百七十五·点2】自本批起它是**下限**而不是准值：实际安全高度 = {@code max(本项, 炸弹爆炸半径 + 6)}（见 {@link #requiredStandoff}）—— 「应该把上升高度调整为那个炸弹所能波及的半径的大小。保证全身而退。」
     */
    public static double bombStandoffCfg() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_BOMB_STANDOFF.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return 20.0;
        }
    }

    /**
     * 这一拍她**是不是要往下投弹**（决定要不要按 {@link #bombStandoffCfg} 抬高度）。
     * <p>两条路任一成立即算：
     * <ol>
     *   <li><b>车上那一门是炸弹</b>：基洛夫空艇的唯一武器就叫 {@code Bomb}（载具外模 数据实证），
     *       它往下丢的那颗航空炸弹爆炸半径极大——贴地丢等于把自己也圈进爆心。</li>
     *   <li><b>她自己的轰炸链路有料</b>：她背包里带着 TNT / 末地水晶 / 重生锚 / 床 （{@code BombItems} 那几条判据），也就是"接下来几拍她可能就地放一发"。</li> </ol> <p>【为什么不是"永远按 20 飞"】不投弹的时候（比如她只是开直升机护航、用车上的机炮打） 抬到 20 会白白丢掉命中率——所以这一档只在**真有投弹意图**时生效。 <p>【节流】第二条要扫她的背包（4 次全槽扫描），而本方法被高度那几处**每拍**问到， 所以结果按女仆缓存 {@link #BOMB_INTENT_TICKS} 拍。材料几拍内不会凭空出现/消失， 这个粒度足够，代价从"每拍 4 次扫包"降到"半秒 4 次"。
     */
    private static boolean hasBombIntent(EntityMaid maid) {
        try {
            UUID id = maid.m_20148_();
            long now = maid.m_9236_().m_46467_();
            long[] c = BOMB_INTENT_CACHE.get(id);
            if (c != null && now - c[1] < BOMB_INTENT_TICKS) {
                return c[0] != 0L;
            }
            boolean hit = vehicleGunIsBomb(maid) || carriesBombPayload(maid);
            if (BOMB_INTENT_CACHE.size() > 512) {
                BOMB_INTENT_CACHE.clear();
            }
            BOMB_INTENT_CACHE.put(id, new long[]{hit ? 1L : 0L, now});
            return hit;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** "要不要投弹"的缓存（女仆 UUID → {0/1, 上次算的 gameTime}）。 */
    private static final Map<UUID, long[]> BOMB_INTENT_CACHE = new HashMap<>();

    /** 上面那个缓存的存活拍数（10 拍 = 0.5 秒）。 */
    private static final long BOMB_INTENT_TICKS = 10L;

    /** 车上**当前选中的那门炮**是不是炸弹（基洛夫唯一武器 = Bomb）。 */
    private static boolean vehicleGunIsBomb(EntityMaid maid) {
        try {
            Entity mount = maid.m_20202_();
            if (mount == null || !MaidMountCompat.isVehicle(mount)) {
                return false;
            }
            String gun = MaidMountCompat.gunNameFor(mount, maid);
            return gun != null && gun.toLowerCase(java.util.Locale.ROOT).contains("bomb");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 她背包里是不是带着能放的炸料（TNT / 末地水晶 / 重生锚 / 床）。 */
    private static boolean carriesBombPayload(EntityMaid maid) {
        try {
            return BombItems.hasTnt(maid)
                    || BombItems.has(maid, BombItems.ID_END_CRYSTAL)
                    || BombItems.has(maid, BombItems.ID_RESPAWN_ANCHOR)
                    || BombItems.hasBed(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /**
     * 这一拍"该比目标高多少格" = {@code max(接敌高度, 投弹安全高度)}，
     * 其中投弹安全高度只在 {@link #hasBombIntent} 成立时并进来。
     *
     * <p>没有投弹意图时它**恒等于** {@link #fightAltCfg}——所以七百二十八 那套接敌口径
     * 一个字节都没变，这一项只是给它加了一个"投弹时更高的下限"。
     */
    private static double requiredAbove(EntityMaid maid) {
        double base = fightAltCfg();
        double stand = requiredStandoff(maid);
        if (stand > base && hasBombIntent(maid)) {
            return stand;
        }
        return base;
    }

    /**
     * <h2>
     * 「我发现向上20格似乎不行。还是很容易被炸到。应该把上升高度调整为那个炸弹所能波及的
     *  半径的大小。保证全身而退。」
     * <h2>为什么用半径（+ 一点余量）而不是固定的 20</h2>
     * 基洛夫那颗航空炸弹的 {@code ExplosionRadius} 是 **42**（vehicle json 实证），
     * 而旧版固定 20 格、且从**目标**算起：炸弹落在目标脚下、机身正在爆心正上方 20 格处， 距离 20 &lt; 42 —— 等于站在爆心顶部（飞船还吃 3 倍航空炸弹伤害）。所以基准必须是 **这门炸弹自己的威力半径**；{@link #BOMB_BLAST_MARGIN} 那 6 格是给机身半长/爆心 落点抖动留的余量（"保证全身而退"）。读不到半径 → 只用配置值（一个字节不变）。
     */
    private static double requiredStandoff(EntityMaid maid) {
        double cfg = bombStandoffCfg();
        try {
            Entity mount = maid == null ? null : maid.m_20202_();
            if (mount == null) {
                return cfg;
            }
            double radius = MaidMountCompat.bombBlastRadius(mount, maid);
            if (radius > 0.0) {
                return Math.max(cfg, radius + BOMB_BLAST_MARGIN);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
        }
        return cfg;
    }

    /** 爆炸半径之外再留的余量（格）：机身半长 + 爆心落点抖动（775·点2）。 */
    private static final double BOMB_BLAST_MARGIN = 6.0;

    /**
     * <p>给"投弹的那几路"（车上的炸弹武器 {@code MaidMountCompat.tickAttack}、她自己的
     * 轰炸链路 {@code BombTntTick} / {@code MaidBombing.tryStartMelee}）共用的一问：
     * 这一拍该不该**按住这一发**。
     * <p>为 true 时调用方直接跳过本次投弹（不消耗材料、不占冷却），而高度那一边由
     * {@link #requiredAbove} 把她往 {@code 目标Y + bombStandoffCfg} 抬——两边配合起来
     * 就是玩家要的"先自己向上飞 20 格，再投"。 <p>不受本闸管的四种情形（任一成立即返回 false = 照常投）： <ul> <li>没骑飞行载具 / 没装载具外模（闸只对能飞的载具生效）；</li> <li>「骑飞行载具·悬停与盘旋」总开关关着（那就没人负责把她抬上去，按住投弹等于 永久不投——宁可照旧投，也不能让她僵住）；</li> <li>安全高度填 0（玩家自己关掉了这道闸）；</li> <li>没有可投的目标，或她已经爬到位。</li> </ul>
     */
    public static boolean holdDropForStandoff(EntityMaid maid, LivingEntity target) {
        try {
            if (maid == null || !enabled()) {
                return false;
            }
            double stand = requiredStandoff(maid);
            if (stand <= 0.0) {
                return false; // 玩家关了这道闸
            }
            Entity mount = maid.m_20202_();
            if (mount == null || !MaidMountCompat.isFlyingVehicle(mount)) {
                return false; // 只对飞行载具生效（地面车没有"爬升"这回事）
            }
            if (target == null || !target.m_6084_()) {
                return false; // 没目标：交给调用方自己的"没目标就跳过"
            }
            double want = target.m_20186_() + stand;
            double have = maid.m_20186_();
            if (have >= want - STANDOFF_TOL) {
                return false; // 已到位
            }
            if (firstHold(maid.m_20148_())) {
                log(maid, "投弹安全高度未到（现在 " + fmt(have) + "，目标上 " + fmt(stand)
                        + " 格 = " + fmt(want) + "；该高度 = 炸弹爆炸半径 + 余量）→ 先爬升、这一发按住");
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 到位容差（格）：离"目标上 N 格"进这个带就算到位、可以投了。 */
    private static final double STANDOFF_TOL = 1.5;

    /** 这一场遭遇里"她是不是第一次因为安全高度被按住"（每场只写一行，免得刷屏）。 */
    private static boolean firstHold(UUID id) {
        try {
            return HOLD_FIRST.add(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 本场遭遇是否已经写过"安全高度未到"那一行（{@link #clear} 时清）。 */
    private static final java.util.Set<UUID> HOLD_FIRST = new java.util.HashSet<>();

    /** 盘旋半径（格，默认 4）——玩家两次都在说圈太大 / 要缩小。 */
    public static double orbitRadiusCfg() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_ORBIT_RADIUS.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return 4.0;
        }
    }

    /** 悬停/盘旋总开关（配置 combat.ride.airCombat，默认开）。 */
    public static boolean enabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_AIR_COMBAT.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /**
     * 她此刻**在接敌吗**（有活着的、同维度的敌人）——{@code MaidMountCompat.driveFlight} 用它
     * 决定"该用跟随档（离地）还是接敌档（敌上）"。
     *
     * <p>【为什么飞行档自己也要问这一句】727 的悬停档是"只要开着就常驻"，高度也一直按离地算，
     * 于是接敌时也压在三格高。728 起高度分两档，飞行档必须知道此刻是哪一档才写得对总距。
     */
    public static boolean inCombat(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            LivingEntity foe = targetOf(maid);
            return foe != null && foe.m_6084_() && foe.m_9236_() == maid.m_9236_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 她当前的活目标（与 {@code RideBindManager.targetOf} 同口径的轻量版，避免反向依赖）。 */
    private static LivingEntity targetOf(EntityMaid maid) {
        try {
            return maid.m_5448_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /* ==================== 悬停点（"骑上就停在这"） ==================== */

    /**
     * 悬停在指定水平坐标的上方，高度 = {@code baseY + {@link #followAltCfg}}。
     * <p>{@code RideBindManager} 在没有敌人时用它做**跟随**：主人走远了就把目标点放在
     * 主人正上方（{@code x/z = 主人}），主人就在旁边就守住她当前水平位置（{@code x/z = 她}）。
     * <b>两种情况 {@code baseY} 都传主人的 Y</b>——高度基准只有这一个来源。
     * <p>【早期内部七百三十四·棘轮修正】曾经有过一个"原地悬停"的重载，把基准传成**她自己当前的 Y**：
     * 于是目标 = 她现在的高度 + 3，她每贴到一次就被抬高 3 格、目标跟着水涨船高，形成**每拍 +3 的 棘轮**，几秒就窜到主人上方十几二十格（玩家实机反馈）。所以本版**只保留这一个入口**， 收的 {@code baseY} 语义就是"参照物的高度"，调用方一律传主人的 Y。 @param baseY 高度参照（**主人**的 Y；绝不传她自己的 Y） @return 目标点；拿不到世界 → {@code null}
     */
    public static Vec3 hoverAt(EntityMaid maid, double x, double z, double baseY) {
        try {
            if (maid == null) {
                return null;
            }
            return new Vec3(x, baseY + followAltCfg(), z);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /* ==================== 盘旋点（水平绕圈，高度不变） ==================== */

    /**
     * 这一拍该飞去哪个点——**水平**绕着敌人转圈，**竖直**在敌人上方 {@link #fightAltCfg} 格。
     *
     * @return 目标点；{@code null} = 本档不管（调用方照旧按"跟随主人"处理）
     */
    public static Vec3 combatTarget(EntityMaid maid, LivingEntity target) {
        if (maid == null || target == null || !target.m_6084_()) {
            return null;
        }
        try {
            // 【早期内部七百三十一·点2】"先上升、再盘旋"——。
            // 实机日志实证（promaid.log 05:51~05:53）：接敌档里 {@code 高差} 每 5 秒就在
            // {@code 11 → 0 → -11} 之间横跳，因为她**一边爬升一边绕圈**——绕到另一侧时目标点
            // 的 Y 没变但她自己在动，高度环与水平环互相抢输入，永远爬不到位。
            //
            // 本版加**硬高度闸**：她现在离"敌上 fightAlt 格"还差得远（且不是已经飞过头）时，
            // 水平目标点直接取**她自己当前位置的上方**——先原地爬到高度，再交给盘旋。
            // 这样高度环独占输入、几步就位；到位后自动切回绕圈。
            if (!altitudeReady(maid, target)) {
                return climbPoint(maid, target);
            }
            return orbitPoint(maid, target);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /**
     * <p>
     * <p>为什么不复用 {@link #combatTarget}：那一档给的是**圈上的一点**（{@link #orbitPoint}），
     * 而固定翼气动上转不过小圈（最小转弯半径 ≈55~65 格，推导见
     * {@code MaidMountCompat.driveFlight} 的"固定翼巡航"注释）——让它去"绕圈"就必然越飞越远。
     * 给**正上方**这一个点，它就变成了"冲过头 → 方位角翻 180° → 拐大弯掉头 → 再冲一次"的
     * 往返航线，正是玩家要的"反复飞行和轰炸"，而且不需要任何状态机。 <p>高度那一项直接复用 {@link #requiredAbove}（接敌高度、投弹安全高度取大）——口径只有一处。 @return 目标点；{@code null} = 本档不管（调用方照旧按"跟随主人"处理）
     */
    public static Vec3 bomberRunTarget(EntityMaid maid, LivingEntity target) {
        if (maid == null || target == null || !target.m_6084_()) {
            return null;
        }
        try {
            return new Vec3(target.m_20185_(), target.m_20186_() + requiredAbove(maid),
                    target.m_20189_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /** 进入盘旋前必须爬到的高度容差（格）：离"敌上 N 格"进这个带就认为高度到位、开始绕圈。 */
    private static final double CLIMB_TOL = 2.5;

    /** 她此刻是否已经爬到"敌上 {@link #fightAltCfg} 格"附近（可以开始盘旋了）。 */
    private static boolean altitudeReady(EntityMaid maid, LivingEntity target) {
        try {
            double want = target.m_20186_() + requiredAbove(maid);
            return Math.abs(maid.m_20186_() - want) <= CLIMB_TOL;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return true; // 拿不到就当作已就位，退回旧行为
        }
    }

    /**
     * 【早期内部七百三十一·点2】爬升点：水平**原地**、竖直指向"敌上 {@link #fightAltCfg} 格"。
     * 每场遭遇只写一行「先爬升」留痕（搜「空战」），与盘旋那一行区分。
     *
     * <p>【早期内部七百四十七】高度改用 {@link #requiredAbove}——她在**要投弹**时（基洛夫等）
     * 基准抬到"投弹安全高度"（默认 20），所以这里写出来的目标高度会更高，她会先爬到位再盘旋。
     */
    private static Vec3 climbPoint(EntityMaid maid, LivingEntity target) {
        double y = target.m_20186_() + requiredAbove(maid);
        if (firstClimb(maid.m_20148_())) {
            log(maid, "接敌 → 先爬到敌上 " + fmt(requiredAbove(maid)) + " 格（到位后再开始盘旋）");
        }
        return new Vec3(maid.m_20185_(), y, maid.m_20189_());
    }

    /** 这一场遭遇里"她是不是第一次进爬升"（每场只写一行）。 */
    private static boolean firstClimb(UUID id) {
        try {
            return CLIMB_FIRST.add(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 本场遭遇是否已经写过"先爬升"那一行（{@link #clear} 时清）。 */
    private static final java.util.Set<UUID> CLIMB_FIRST = new java.util.HashSet<>();

    /**
     * 绕着敌人转圈打（**高度 = 敌上 {@link #fightAltCfg} 格**，用总距升到位、不用俯仰）。
     * <p>【早期内部七百二十八·玩家补正】「遇到敌人还是要升高到比敌人高 15 格的位置的呀」——
     * 所以这一档高度**以敌人为基准**，与跟随档（以地面为基准）分开。
     * <p>【与 726 的关键区别】726 把"比敌人高 15 格"翻成"机头朝目标"，敌人一旦在她脚下很多，
     * 俯仰就把机头压向地面 → 越飞越低（实机日志 `高差=-24`）。本版把它放进**目标点 Y**，
     * 由 {@code driveFlight} 的总距逻辑升降，姿态不参与高度控制，所以她能真正稳在敌上方。 <h2>【早期内部七百二十八·为什么旧版的圈"特别大"】——"胡萝卜"必须挂在她**当前方位的前方**</h2> {@code FLIGHT_ARRIVE = 3.0}：目标点只领先 0.14 格时它**根本不给俯仰**（{@code flatDist = 0}） → 她原地不动；目标点自己往前跑，等拉开超过 3 格才重新给油。于是**稳态滞后 ≈ 3~6 格**， 实际半径 = 配置半径 + 滞后 ≈ 10 格以上——这正是玩家两次都在说的"范围绕的特别大"。 <p>本版改成**追逐式胡萝卜**：胡萝卜永远挂在她**当前实际方位角**再往前 {@code LEAD} 格 （{@code LEAD = 基础值 × 快慢倍率}，恒 &gt; 死区），于是 <ul> <li>稳态滞后被 LEAD 吸收、不再叠加到半径上 → 她的半径**就是** {@link #orbitRadiusCfg}；</li> <li>她若飞到圈外/圈内，胡萝卜在半径 r 的圆上，会把她径向拉回来（自纠正）；</li> <li>旋向（{@link CombatOrbit#direction} × {@link CombatOrbit#flipSign}，8 秒对半换向）与 快慢（{@link CombatOrbit#speedScale}，3 秒重掷）照旧生效——只是快慢改的是 LEAD， 不再改"绕多大"。"跟扫帚一样的机制"体现在随机性同源。</li> </ul>
     */
    private static Vec3 orbitPoint(EntityMaid maid, LivingEntity target) {
        UUID id = maid.m_20148_();
        double r = Math.max(1.5, orbitRadiusCfg());
        double dir = CombatOrbit.direction(id) * CombatOrbit.flipSign(id);
        double spd = CombatOrbit.speedScale(id);
        // LEAD：胡萝卜领先她当前方位的弧长。两个约束同时满足：
        //   ① 必须**大于 driveFlight 的距离死区**（FLIGHT_ARRIVE = 3.0），否则"贴到点了就不
        //      给油"→ 又退回旧版的稳态滞后（圈变大）。所以下限 {#MIN_LEAD} = 4.0。
        //   ② 角偏移 δ = LEAD / r 不能太大——driveFlight 在偏航误差 ≥ 60° 时会"只转向、不给
        //      俯仰"（turning 档）。弦方向与切向的夹角 = δ/2，所以取 LEAD ≈ 0.85r 让 δ/2 稳在
        //      60° 以内（最极端 r=2 时 δ/2 ≈ 57°）。乘 spd 让"绕得快"体现为胡萝卜走得更快。
        double lead = Math.max(MIN_LEAD, r * 0.85 * Math.max(0.5, spd));
        // 她**当前**相对敌人的方位角（不是上一次的目标角）——胡萝卜就挂在这条射线上往前。
        double angCur = Math.atan2(maid.m_20189_() - target.m_20189_(), maid.m_20185_() - target.m_20185_());
        double ang = angCur + dir * (lead / r);     // 沿她当前的切线方向再往前 lead 格
        // 高度：**敌人所在位置之上** fightAlt 格（玩家 728 补正
        // 用敌人"脚底"而不是"眼睛"：她比敌人高 N 格时是整体高出，俯射角自然成立。
        // 【早期内部七百四十七】要投弹时（基洛夫等）基准抬到"投弹安全高度"（见 requiredAbove）。
        double above = requiredAbove(maid);
        double y = target.m_20186_() + above;
        // 这一场遭遇起手留一行（与扫帚的「接敌机动」同款：每场一行、不走节流）；
        // 排查时搜「空战」看的就是它。
        if (firstOrbit(id)) {
            log(maid, "接敌 → 爬到敌上 " + fmt(above) + " 格、绕着敌人盘旋（半径 " + fmt(r)
                    + " 格，旋向 " + (dir > 0 ? "逆时针" : "顺时针") + "）");
        }
        return new Vec3(target.m_20185_() + Math.cos(ang) * r, y, target.m_20189_() + Math.sin(ang) * r);
    }

    /** 胡萝卜领先的下限弧长（格）——见 {@link #orbitPoint}。必须大于 {@code FLIGHT_ARRIVE}。 */
    private static final double MIN_LEAD = 4.0;

    /* ==================== 早期内部七百三十八：地面载具接敌（贴着地绕敌人转） ==================== */

    /**
     * <h2>
     * 「女仆在骑乘陆地载具的时候，走位的方向仍然是朝着主人方向。如果主人坐上了车，那么女仆的
     * 车子就会一点都不动了。……主要是在面对敌人的时候，主人坐上车以后，车还是一动不动，就很难绷了。
     * 能不能在接敌后也采用直升机/扫帚那种绕圈的方式呢？撞墙以后自动反方向。」
     * <h2>根因</h2>
     * 接敌机动那一整套（{@link #combatTarget}）**只挂在"飞行载具"这一档**上：地面载具（车/坦克） 在 {@code RideBindManager.drive} 里根本不进那一支，永远只走"跟着主人走"的兜底——所以主人 一上车，她与主人的水平距离≈0，{@code stopBand} 立刻判"到了"→ 停车。敌人再近她也不动。 <h2>本方法</h2> 与 {@link #orbitPoint} **同一套机制**（{@link CombatOrbit} 的旋向/快慢/半径、同一个"追逐式 胡萝卜"抗滞后），只把高度从「敌上 {@code fightAlt} 格」换成**敌人脚下的地面高度**—— 地面载具本来就不该飞。旋向再乘一个 {@code MaidMountCompat.groundReverse}：撞墙/被卡住连拍 没位移时它会翻号（）。 @param mount  她正开的载具（算方位用；她的位置≈载具座位） @return 目标点；{@code null} = 本档不管
     */
    public static Vec3 groundOrbitTarget(EntityMaid maid, Entity mount, LivingEntity target) {
        if (maid == null || mount == null || target == null || !target.m_6084_()) {
            return null;
        }
        try {
            UUID id = maid.m_20148_();
            // 【早期内部七百三十九·点3】半径改成**按车速/车体自适应**（见 groundOrbitRadius 的注释：
            // 固定半径给小车是"拐不过来 → 直接撞进敌人怀里"，给大车是"原地蹭"）。
            double r = MaidMountCompat.groundOrbitRadius(mount, orbitRadiusCfg());
            // 旋向 = 基准（UUID）× 每 8 秒随机掉头 × **撞墙反向**（最后一项目的是玩家点名要的）
            double dir = CombatOrbit.direction(id) * CombatOrbit.flipSign(id)
                    * MaidMountCompat.groundReverse(mount);
            double spd = CombatOrbit.speedScale(id);
            double lead = Math.max(MIN_LEAD, r * 0.85 * Math.max(0.5, spd));
            double angCur = Math.atan2(mount.m_20189_() - target.m_20189_(),
                    mount.m_20185_() - target.m_20185_());
            double ang = angCur + dir * (lead / r);
            double y = target.m_20186_(); // 地面档：贴着敌人的高度绕，不进"敌上 N 格"
            if (firstOrbit(id)) {
                log(maid, "接敌 → 开着地面载具绕着敌人转圈（半径 " + fmt(r) + " 格，旋向 "
                        + (dir > 0 ? "逆时针" : "顺时针") + "）");
            }
            return new Vec3(target.m_20185_() + Math.cos(ang) * r, y,
                    target.m_20189_() + Math.sin(ang) * r);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /* ==================== 固定翼：侧射炮艇 / 前射通场 ==================== */

    /** 侧射炮艇的稳定盘旋半径（格）——与 maid-frontline 的 84/90 同档。 */
    private static final double GUNSHIP_RADIUS = 84.0;
    /** 侧射炮艇的目标上方高度（格）。 */
    private static final double GUNSHIP_ABOVE = 165.0;
    /**
     * 盘旋前视角的上下限（度）。前视角**按当前速度反推**：要让半径保持在 84 格，所需角速度
     * 随速度线性增长，旧版固定"弧长 60 格"在小半径时会变成更大的角、把圈越收越紧。
     * 这里给固定**角度**，由 {@link #gunshipLeadDeg} 按所需坡度算出来。
     */
    private static final double GUNSHIP_LEAD_MIN_DEG = 8.0;
    private static final double GUNSHIP_LEAD_MAX_DEG = 70.0;
    /** 固定翼满舵坡度（度）——与 {@code MaidMountCompat.AIRCRAFT_BANK_MAX} 同值。 */
    private static final double GUNSHIP_BANK_MAX = 45.0;

    /** 前射固定翼：ingress 距离 / 进入距离 / 脱离距离 / egress 拉出距离。
     * 【R1075~1077】从"横向通场"改成"俯冲"：ATTACK 胡萝卜挂在目标正上方
     * （见 {@link #DIVE_DEPTH}），从上方压下来射击，过顶后按方位角翻 180° 自然拉升；
     * RUN_MIN=25 触发拉升。更早两轮已把循环从 220→45→220 收到 150 格内、
     * 并把 egress 从 140 收到 80——脱离静默约 2~3 秒。 */
    private static final double RUN_LINE = 150.0;
    private static final double RUN_ENTRY = 190.0;
    private static final double RUN_MIN = 25.0;
    private static final double RUN_EGRESS = 80.0;
    private static final int RUN_ATTACK_TICKS = 160;
    private static final int RUN_EGRESS_TICKS = 100;

    /** 【R1077】俯冲深度：ATTACK 胡萝卜的高度 = 目标 Y + fightAlt − 本值（再经
     *  {@code driveFlight} 的 aircraftAltBonus 与地形净空线修正，最终约在目标上方 30~44 格）。 */
    private static final double DIVE_DEPTH = 45.0;

    /** 【R1077】拉升高度：EGRESS / REJOIN 的胡萝卜在巡航高度上再抬这么多格。 */
    private static final double DIVE_PULL_UP = 20.0;

    /** 【R1077】俯冲段（ATTACK）是否生效到这一拍——按载具记，供速度环减速用。 */
    private static final Map<UUID, Long> DIVE_UNTIL = new HashMap<>();

    private static final int STAGE_REJOIN = 0;
    private static final int STAGE_ATTACK = 1;
    private static final int STAGE_EGRESS = 2;

    /** 前射固定翼的一次通场：REJOIN → ATTACK → EGRESS，按女仆记。 */
    private static final class FixedWingRun {
        int stage = STAGE_REJOIN;
        UUID targetId;
        Vec3 ingress;
        Vec3 runHeading;
        Vec3 egress;
        long stageAt;
    }

    private static final Map<UUID, FixedWingRun> FIXED_WING_RUN = new HashMap<>();

    /**
     * 炮艇的盘旋方向（+1 / -1），按女仆记。换目标不翻转：旧版每拍按"当前方位 + 切向"
     * 重算胡萝卜，目标一换（或机身切进圈内）切向就整根翻过去，滚转从 +45 瞬间甩到 -45
     * ——实机日志里就是每个 5 秒档 `滚转=45 → -45 → 45` 的剪刀形轨迹。
     */
    private static final Map<UUID, Integer> GUNSHIP_ORBIT_SIGN = new HashMap<>();

    /**
     * 侧射炮艇（AC-130H 这类）的盘旋点：目标上方 165 格、半径 84 格。
     * 胡萝卜取"当前方位沿固定旋向、再往前推一个固定**角度**"的那个圆上点——角度由
     * {@link #gunshipLeadDeg} 按当前速度反推，保证不同速度下半径都收敛在 84 格。
     * 旧版是"当前位置 + 切向 × 60 格"：半径一变，切向与等效角都跟着变，滚转从 +45
     * 甩到 -45（实机日志的剪刀形轨迹）。
     * 侧射武器不需要机头对准，所以这里只给稳定的圈，不让机头去追目标。
     */
    public static Vec3 gunshipOrbitTarget(EntityMaid maid, Entity mount, LivingEntity target) {
        try {
            if (maid == null || mount == null || target == null) {
                return null;
            }
            UUID id = maid.m_20148_();
            Vec3 p = mount.m_20182_();
            Vec3 v = mount.m_20184_();
            double dx = p.f_82479_ - target.m_20185_();
            double dz = p.f_82481_ - target.m_20189_();
            double d = Math.hypot(dx, dz);
            if (d < 0.01) {
                dx = 1.0;
                dz = 0.0;
            }
            double speed = Math.hypot(v.f_82479_, v.f_82481_);
            // 旋向只在第一次（或换遭遇后）定一次：按"径向 × 速度"的符号取当前转弯方向；
            // 速度太小就用 UUID 稳定地任选一边，之后一直保持。
            Integer stored = GUNSHIP_ORBIT_SIGN.get(id);
            int sign;
            if (stored == null) {
                double cross = dx * v.f_82481_ - dz * v.f_82479_;
                if (speed < 0.05) {
                    sign = (id.getLeastSignificantBits() & 1L) == 0L ? 1 : -1;
                } else {
                    sign = cross >= 0.0 ? 1 : -1;
                }
                if (GUNSHIP_ORBIT_SIGN.size() > 512) {
                    GUNSHIP_ORBIT_SIGN.clear();
                }
                GUNSHIP_ORBIT_SIGN.put(id, sign);
            } else {
                sign = stored;
            }
            double theta = Math.atan2(dz, dx);
            double aimTheta = theta + sign * Math.toRadians(gunshipLeadDeg(speed));
            double cx = target.m_20185_() + Math.cos(aimTheta) * GUNSHIP_RADIUS;
            double cz = target.m_20189_() + Math.sin(aimTheta) * GUNSHIP_RADIUS;
            // driveFlight 会给胡萝卜再加 aircraftAltBonus，这里先扣掉，保证圈在目标上方 165 格。
            double y = target.m_20186_() + GUNSHIP_ABOVE - MaidMountCompat.aircraftAltBonus();
            if (firstOrbit(id)) {
                log(maid, "侧射炮艇 → 目标上方 " + fmt(GUNSHIP_ABOVE) + " 格、半径 "
                        + fmt(GUNSHIP_RADIUS) + " 格盘旋");
            }
            return new Vec3(cx, y, cz);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /**
     * 半径 84 格所需的固定前视角（度）。
     * <p>引擎转向公式（反编译 {@code aircraftEngine:793-800}）：{@code ω(度/拍) =
     * 0.9 × (0.3 + 3.2×|roll|/90)}。要绕半径 R 需要 {@code ω = v/R}，先反推所需坡度；
     * 纯追踪的稳态航向偏角恰为前视角的一半，而滚转按
     * {@code MaidMountCompat.AIRCRAFT_BANK_PER_DEG} 比例给出 ⇒ 前视角 = 2×坡度/增益。
     * 这样速度从 0.8 变到 1.3，圈仍收敛在 84 格，不会出现"越转越紧/越飞越大"的极限环。
     */
    private static double gunshipLeadDeg(double speed) {
        double turnDeg = Math.toDegrees(Math.max(speed, 0.0) / GUNSHIP_RADIUS);
        double bank = (turnDeg / 0.9 - 0.3) * (90.0 / 3.2);
        bank = Math.max(0.0, Math.min(GUNSHIP_BANK_MAX, bank));
        double lead = 2.0 * bank / MaidMountCompat.AIRCRAFT_BANK_PER_DEG;
        return Math.max(GUNSHIP_LEAD_MIN_DEG, Math.min(GUNSHIP_LEAD_MAX_DEG, lead));
    }

    /**
     * 前射固定翼的攻击航线：REJOIN（找 ingress）→ ATTACK（直线通场）→ EGRESS（拉出）。
     * 与 maid-frontline 同几何，数字按我们的 0.80 巡航速度取。
     */
    public static Vec3 fixedWingAttackTarget(EntityMaid maid, Entity mount, LivingEntity target) {
        try {
            if (maid == null || mount == null || target == null) {
                return null;
            }
            UUID id = maid.m_20148_();
            FixedWingRun s = FIXED_WING_RUN.get(id);
            if (s == null) {
                s = new FixedWingRun();
                if (FIXED_WING_RUN.size() > 512) {
                    FIXED_WING_RUN.clear();
                }
                FIXED_WING_RUN.put(id, s);
            }
            if (!target.m_20148_().equals(s.targetId)) {
                s.targetId = target.m_20148_();
                s.stage = STAGE_REJOIN;
                s.ingress = null;
                s.runHeading = null;
                s.egress = null;
                s.stageAt = 0L;
            }
            long now = mount.m_9236_().m_46467_();
            Vec3 pos = mount.m_20182_();
            Vec3 center = target.m_20191_().m_82399_();
            Vec3 to = new Vec3(center.f_82479_ - pos.f_82479_, 0.0, center.f_82481_ - pos.f_82481_);
            double dist = to.m_82553_();
            Vec3 toN = dist > 0.01 ? to.m_82541_() : horizontalHeading(mount);
            double cruiseY = center.f_82480_ + fightAltCfg() + DIVE_PULL_UP;
            // 【R1077】俯冲底点：目标正上方、比巡航低 DIVE_DEPTH（地形净空线会在下面兜底）。
            double diveY = center.f_82480_ + fightAltCfg() - DIVE_DEPTH;
            if (s.stage == STAGE_REJOIN) {
                if (s.ingress == null || now - s.stageAt > RUN_ATTACK_TICKS) {
                    s.runHeading = toN;
                    s.ingress = new Vec3(center.f_82479_ - toN.f_82479_ * RUN_LINE, cruiseY,
                            center.f_82481_ - toN.f_82481_ * RUN_LINE);
                    s.stageAt = now;
                }
                double bearing = angle(horizontalHeading(mount), toN);
                if (horizontalDist(pos, s.ingress) < 45.0 || (dist < RUN_ENTRY && bearing < 35.0)) {
                    s.stage = STAGE_ATTACK;
                    s.stageAt = now;
                    s.runHeading = toN;
                    log(maid, "固定翼攻击航线 → ATTACK（距目标 " + fmt(dist) + " 格，进入俯冲）");
                } else {
                    DIVE_UNTIL.remove(mount.m_20148_());
                    return s.ingress;
                }
            }
            if (s.stage == STAGE_ATTACK) {
                Vec3 run = s.runHeading == null ? toN : s.runHeading;
                // 过顶（方位角翻 180°）或压进 RUN_MIN → 拉升；超时兜底。
                if (horizontalDist(pos, center) < RUN_MIN || angle(toN, run) > 60.0
                        || now - s.stageAt > RUN_ATTACK_TICKS) {
                    s.stage = STAGE_EGRESS;
                    s.stageAt = now;
                    s.egress = new Vec3(pos.f_82479_ + run.f_82479_ * RUN_EGRESS, cruiseY,
                            pos.f_82481_ + run.f_82481_ * RUN_EGRESS);
                    log(maid, "固定翼攻击航线 → EGRESS（拉升，拉出 " + fmt(RUN_EGRESS) + " 格）");
                } else {
                    if (DIVE_UNTIL.size() > 512) {
                        DIVE_UNTIL.clear();
                    }
                    DIVE_UNTIL.put(mount.m_20148_(), now + 2);
                    // 胡萝卜挂在目标正上方：飞机从上方压下来，机炮朝下打。
                    return new Vec3(center.f_82479_, diveY, center.f_82481_);
                }
            }
            DIVE_UNTIL.remove(mount.m_20148_());
            if (s.egress == null || horizontalDist(pos, s.egress) < 30.0
                    || now - s.stageAt > RUN_EGRESS_TICKS) {
                s.stage = STAGE_REJOIN;
                s.stageAt = now;
                s.ingress = null;
                s.runHeading = null;
                s.egress = null;
            } else {
                return s.egress;
            }
            return new Vec3(center.f_82479_, cruiseY, center.f_82481_);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /**
     * 【早期内部一千零五十八】固定翼的**开火距离闸**（格，3D）。
     * <p>炮弹寿命 40 拍只是纸面射程；400+ 格开火要飞 20+ 拍、下坠几十格，
     * 地形/提前量一点误差就全打在地上（实机"子弹一直打在地上"）。
     * <p>224 格按交战几何：炮艇 165 高、84 半径 → 3D≈185；前射机通场 150 以内（R1075
     * 收紧，旧版 220——远点恰好在窗口边缘，掉头那一段打不到）。
     */
    public static final double FIXED_WING_FIRE_RANGE = 224.0;

    /** 固定翼这一拍是否已经进入可开火距离（3D，从载具算到目标碰撞箱中心）。 */
    public static boolean fixedWingInFireRange(Entity mount, LivingEntity target) {
        try {
            if (mount == null || target == null) {
                return false;
            }
            Vec3 c = target.m_20191_().m_82399_();
            return mount.m_20182_().m_82554_(c) <= FIXED_WING_FIRE_RANGE;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 前射固定翼只在本轮 ATTACK 通场里开火；侧射炮艇不走这个闸。 */
    public static boolean fixedWingFireAllowed(EntityMaid maid) {
        try {
            FixedWingRun s = FIXED_WING_RUN.get(maid.m_20148_());
            return s == null || s.stage == STAGE_ATTACK;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return true;
        }
    }

    /** 【R1077】固定翼此刻是否在俯冲段（ATTACK）——巡航速度环据此把速度压到
     *  {@code AIRCRAFT_DIVE_SPEED}（"一边减速一边射击"）。 */
    public static boolean aircraftDiveActive(Entity mount) {
        try {
            if (mount == null) {
                return false;
            }
            Long until = DIVE_UNTIL.get(mount.m_20148_());
            return until != null && mount.m_9236_().m_46467_() <= until;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /**
     * 【R1078】重进/重绑后作废这只载具的俯冲状态（按载具 UUID 记的那张表）。
     * 与 {@link #clear(女仆基类)} 分开：那个按女仆清，这张表按载具清。
     */
    public static void forgetMount(Entity mount) {
        try {
            if (mount != null) {
                DIVE_UNTIL.remove(mount.m_20148_());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
        }
    }

    /** 载具当前水平航向；速度太小就退回机头朝向。 */
    private static Vec3 horizontalHeading(Entity mount) {
        Vec3 dm = mount.m_20184_();
        Vec3 h = new Vec3(dm.f_82479_, 0.0, dm.f_82481_);
        return h.m_82556_() > 0.01 ? h.m_82541_() : Vec3.m_82498_((float) 0.0F, (float) mount.m_146908_());
    }

    private static double horizontalDist(Vec3 a, Vec3 b) {
        return Math.hypot(a.f_82479_ - b.f_82479_, a.f_82481_ - b.f_82481_);
    }

    private static double angle(Vec3 a, Vec3 b) {
        double dot = a.m_82541_().m_82526_(b.m_82541_());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot))));
    }

    /**
     * 地面载具绕圈的绝对半径下限（格）——由 {@code MaidMountCompat.groundOrbitRadius} 统一裁决
     * （那里还叠车速与车体尺寸）。这里只保留一个"配置值兜底"。
     */
    private static final double GROUND_ORBIT_MIN = 6.0;

    /**
     * <h2>
     * 「如果女仆乘坐的是直升机且玩家坐副驾驶，那结果就更糟糕了，因为会跟之前的代码冲突
     * （女仆开的直升机必须要在玩家的上面），导致女仆必须要一直往上飞。建议改为玩家乘坐以后就
     * 悬停。锁敌的时候正常。」
     * <h2>根因</h2>
     * 跟随档的高度基准是**主人的 Y**（{@code hoverAt(…, owner.getY())}，七百三十三 定的口径）。 玩家一旦坐上这架直升机，{@code owner.getY()} 就等于**机身自己的 Y**——于是目标高度 = 她自己的高度 + {@code followAlt}，她每贴一次就被抬高，形成**每拍 +N 的棘轮**，永远往上飞 （七百三十四 修的是"拿她自己的 Y 当基准"，没覆盖"主人与她在同一台机器上"这一档）。 <h2>修法</h2> 玩家在机上时**不追任何高度基准**，直接悬停在**载具现在的位置**（水平 + 竖直都保持）。 接敌那一档完全不受影响（照旧爬升到敌上、绕圈）——正是玩家要的"锁敌的时候正常"。 <h2>【早期内部七百四十一·点2a】为什么基准必须是**载具**的位置</h2> 根因：738 这一档返回的是**她自己**的位置，而她是**乘客**——她的 Y 是座位在载具内的 局部偏移（Mi-28 驾驶座 {@code y ≈ 机身 + 1.47}）。{@code driveFlight} 收到 {@code dy = 目标Y − mount.getY()} 恒为 **+1.4 格左右**，于是总距（升力）那条 PD 每拍都在 "还没到目标高度"上补一点 → **永久缓慢爬升**。飞行档唯一能控制的是**载具**，所以基准必须是 载具自己的位置：{@code dy = 0}、{@code horiz = 0}，才是真正的"原地悬停"。 @param mount 她正开的载具（唯一的高度/水平基准） @return 载具当前的位置（悬停点）
     */
    public static Vec3 holdHere(EntityMaid maid, Entity mount) {
        try {
            if (mount == null) {
                return null;
            }
            return new Vec3(mount.m_20185_(), mount.m_20186_(), mount.m_20189_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return null;
        }
    }

    /** 这一场遭遇里"她是不是第一次绕到这个圈上"（用于每场只写一行「接敌」）。 */
    private static boolean firstOrbit(UUID id) {
        try {
            return ORBIT_FIRST.add(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
            return false;
        }
    }

    /** 本场遭遇是否已经写过"接敌"那一行（{@link #clear} 时连同别的状态一起清）。 */
    private static final java.util.Set<UUID> ORBIT_FIRST = new java.util.HashSet<>();

    /** 这一场遭遇结束（丢目标 / 下鞍 / 玩家接管）→ 清掉本档状态。 */
    public static void clear(EntityMaid maid) {
        if (maid == null) {
            return;
        }
        UUID id = maid.m_20148_();
        ORBIT_FIRST.remove(id);
        CLIMB_FIRST.remove(id);
        HOLD_FIRST.remove(id);
        BOMB_INTENT_CACHE.remove(id);
        FIXED_WING_RUN.remove(id);
        GUNSHIP_ORBIT_SIGN.remove(id);
        // 与扫帚同口径：这一场遭遇结束 = 随机环绕的抽签也重掷（下一场看得见换旋向/换快慢）
        CombatOrbit.forget(id);
        CombatManeuver.forget(id);
    }

    /* ==================== 小工具 ==================== */

    public static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** 低频留痕（同坐骑 5 秒一条上限，与全工程一致）——日志搜「空战」。 */
    private static final Map<UUID, Long> LOG_AT = new HashMap<>();

    static void log(EntityMaid maid, String msg) {
        try {
            long now = System.currentTimeMillis();
            Long last = LOG_AT.get(maid.m_20148_());
            if (last != null && now - last < 5000L) {
                return;
            }
            if (LOG_AT.size() > 256) {
                LOG_AT.clear();
            }
            LOG_AT.put(maid.m_20148_(), now);
            com.maidsmart.tool.PromaidLog.log("空战", com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + msg);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAirCombat", ignored);
        }
    }
}
