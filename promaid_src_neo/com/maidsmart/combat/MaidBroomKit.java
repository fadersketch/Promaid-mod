package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * ── 这是什么 ──
 * 一个 女仆框架 任务模式：女仆取出扫帚、在脚下放出 {@code 扫帚实体} 并骑上去飞起来，
 * 用**远程武器**打（开火链路整条复用飞行远战，见 {@link MaidFlightRangedTask#fireRangedWeapon}），
 * 平时悬停跟着主人。**不做编队**（玩家明确排除：成本太高）。
 * ── 为什么需要单独的 Kit（而不是直接用 MaidFlightKit）──
 * 空袭的"能不能激活"是三件套：**鞘翅 + 武器 + 推进剂（烟花/羽扇/位移法术/激流三叉戟）**。
 * 扫帚模式要的是两件套：**扫帚 + 远程武器**（骑扫帚本身就是推进方式，不需要鞘翅，
 * 也不需要烟花）。所以判定要另写一份，但**远程武器与弹药那两条口径一字不改地复用**
 * {@link MaidFlightKit}——本模组反复强调的红线：同一个口径只能有一处实现。
 */
public final class MaidBroomKit {

    /** 扫帚模式的任务 UID（与 {@link MaidBroomTask#UID} 同值；字符串复制避免循环依赖，照 MaidFlightKit 的写法） */
    public static final ResourceLocation UID = ResourceLocation.parse("maid_smart:broom");

    private MaidBroomKit() {
    }

    /* ==================== 任务 / 开关 ==================== */

    public static boolean isBroomUid(ResourceLocation uid) {
        return UID.equals(uid);
    }

    public static boolean isBroomTask(EntityMaid maid) {
        try {
            return maid != null && maid.getTask() != null && isBroomUid(maid.getTask().getUid());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /** 总开关（配置 combat.broom，默认开）。关掉时行为整段不激活、退回地面战斗 */
    public static boolean enabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_ENABLE.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /* ==================== 扫帚 ==================== */

    /**
     * 是不是 女仆框架 的扫帚**物品**。
     *
     * 【判据用类型而不是注册名】`女仆框架:broom` 这个 id 在两版 女仆框架 里都是它，
     * 但写死字符串等于把"女仆框架 改 id"变成我们的静默失效点；`instanceof ItemBroom` 由编译器
     * 盯着，类型被删/改名时**编译期**就报错。MaidFlightKit 认鞘翅是同一种思路。
     */
    public static boolean isBroomItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return stack.getItem() instanceof com.github.tartaricacid.touhoulittlemaid.item.ItemBroom;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /**
     * 她身上（主手 / 副手 / 背包 / 精妙背包-旅行者背包这类额外容器）有没有一把扫帚物品。
     * 覆盖顺序与 {@link MaidFlightKit} 的"找鞘翅/找武器"同款。
     */
    public static boolean hasBroomItem(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        try {
            if (isBroomItem(maid.getMainHandItem()) || isBroomItem(maid.getOffhandItem())) {
                return true;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
        }
        try {
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isBroomItem(inv.getStackInSlot(i))) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
        }
        try {
            return com.maidsmart.tool.MaidExtraContainer.contains(maid, MaidBroomKit::isBroomItem);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /** 她正骑着的那把扫帚（没骑返回 null） */
    public static EntityBroom ridingBroom(EntityMaid maid) {
        try {
            if (maid == null) {
                return null;
            }
            return maid.getVehicle() instanceof EntityBroom b ? b : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return null;
        }
    }

    public static boolean isRidingBroom(EntityMaid maid) {
        return ridingBroom(maid) != null;
    }

    /** 递归闸：本类自己发起的传送不再被扫帚传送拦截器接住 */
    private static final ThreadLocal<Boolean> TELEPORTING = new ThreadLocal<>();

    /**
     * 传送她时把脚下的扫帚一起搬走：原版 {@code teleportTo} 会先 {@code unRide}，
     * 直接传她 = 她下扫帚、扫帚留在原地。这里按「下车 → 搬扫帚 → 搬她 → 重新落座」
     * 四步在同一个 tick 内做完；跨维度按 UUID 取回 changeDimension 造出的新实例。
     * <p>调用点：{@code EntityMoveToMarkMixin} 在 {@code Entity.teleportTo} 的 HEAD 调这里，
     * 本模组、原版命令、别的模组的传送都覆盖。
     * @return {@code null} = 她没骑扫帚（放行原版）；否则 = 已处理，值为传送结果
     */
    public static Boolean teleportWithBroom(EntityMaid maid, ServerLevel dest, double x, double y, double z,
                                            Set<RelativeMovement> relatives, float yRot, float xRot) {
        if (maid == null || dest == null || Boolean.TRUE.equals(TELEPORTING.get())) {
            return null;
        }
        if (!isBroomTask(maid)) {
            return null; // 扫帚模式专属：别的任务里骑在扫帚上不接管
        }
        EntityBroom broom = ridingBroom(maid);
        if (broom == null || !broom.isAlive()) {
            return null;
        }
        java.util.UUID broomId = broom.getUUID();
        try {
            // 先解开乘客关系：她还在鞍上时搬扫帚，会被原版的 teleportPassengers 抢着把她也挪走
            maid.stopRiding();
            try {
                broom.teleportTo(dest, x, y, z, relatives, yRot, xRot);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            }
            boolean ok;
            TELEPORTING.set(Boolean.TRUE);
            try {
                ok = maid.teleportTo(dest, x, y, z, relatives, yRot, xRot);
            } finally {
                TELEPORTING.remove();
            }
            // 跨维度是 changeDimension 造出的新实例：一律按 UUID 取回，不缓存旧引用
            if (dest.getEntity(broomId) instanceof EntityBroom at && at.isAlive()) {
                at.setDeltaMovement(Vec3.ZERO); // 落点静止：别带着旧速度飞出去
                MaidBroomDrive.clearIntent(at);
                maid.startRiding(at, true); // force 落座（跳过 canRide 判定）
            }
            return ok;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return Boolean.FALSE;
        }
    }

    /* ==================== 远程武器（复用 MaidFlightKit 口径） ==================== */

    /** 有没有远程武器——**任务无关**判据，直接复用 MaidFlightKit（不另写一份） */
    public static boolean hasRangedWeapon(EntityMaid maid) {
        try {
            // R1633：带法术射表且会用术——法术书就是扫帚模式的武器（射表允许骑乘施法）
            return MaidFlightKit.hasRangedWeaponOnly(maid) || isSpellCaster(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /**
     * R1634：带「法术射表」+ **万法专属槽位里存着法术书** + 施法通道探针可用。
     * 【为什么不认主手/背包】附属的施法链路只读它自己那份法术书数据；我们另扫一遍背包把
     * "带着书"当成"放得出术"，结果就是起飞后一个法术都不放（R1633 实机现象）。
     * 现在判据与真正施法的地方同源：能通过这条，就一定调得到 castSpell。
     */
    public static boolean isSpellCaster(EntityMaid maid) {
        return maid != null && MaidSpellCompat.isLoaded()
                && MaidSpellCastCompat.available()
                && MaidSpellCompat.hasRideCastBauble(maid)
                && MaidSpellCompat.hasAddonSpellBook(maid);
    }

    /** 弹药够不够——**与远程空袭同一份判据**（{@link MaidFlightKit#hasAmmoForWeapon}） */
    public static boolean ammoOk(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            if (isSpellCaster(maid)) {
                return true; // R1633：法术不吃箭/弹，有射表就不用报缺弹药
            }
            // 早期内部七百一十二：主手那把打不响时，**背包里还有能接着打的**也算齐备——口径与
            // {@link MaidFlightKit#ensureUsableRangedWeapon} 的换装口径同源（门禁与换装同一句话）。
            return MaidFlightKit.hasAmmoForWeapon(maid, MaidFlightKit.resolveRangedWeaponAny(maid))
                    || MaidFlightKit.hasUsableRangedWeaponAny(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return true; // 判据异常时放行：宁可起飞也不要卡死（与 hasAmmoForRanged 的兜底同款）
        }
    }

    /* ==================== 激活 / 缺件 ==================== */

    /**
     * 模式激活 = 扫帚（身上有物品 **或** 已经骑着一把）+ 远程武器 + 弹药。
     *
     * 【为什么"已经骑着"也算有扫帚】她骑上去的那一刻物品已经消耗掉了（与玩家放置扫帚
     * 同款，见 {@code ItemBroom.useOn}），这时背包里当然没有扫帚物品——若只认物品，
     * 她会在骑上去的下一 tick 判定"缺扫帚"、把刚放出来的扫帚又收回去，来回抽搐。
     */
    public static boolean isModeActive(EntityMaid maid) {
        if (maid == null || !enabled()) {
            return false;
        }
        if (!(hasBroomItem(maid) || isRidingBroom(maid))) {
            return false;
        }
        if (!hasRangedWeapon(maid)) {
            return false;
        }
        return ammoOk(maid);
    }

    /**
     * <p>与 {@link #isModeActive} 的**唯一**差别：**弹药不算**。旧版把弹药也算进"未激活"，于是
     * 冲锋枪 / 狙击枪打空弹匣的那一拍就当场上 {@code dismount} —— 她是扫帚的乘客，下鞍 = 从空中
     * 掉下去。
     * <pre>
     *   [远程开火] …主手=枪械外模:modern_kinetic_gun 距敌 14.93 格 开镜=true 女仆框架档=true 弹=无
     *   [扫帚模式] …下扫帚（理由=缺远程武器/弹药，这把是世界里那把，原地留着） </pre> 落地后 女仆框架 自己的枪械链路又给她换弹 → 判定"齐备" → 再骑上 → 约 5 秒一循环（同一分钟里 7 次）。 冲锋枪（射速高，一梭子秒空）与狙击枪（弹匣小 + 栓动）最先撞上这一拍，其它枪种只是晚一点。 <p>【为什么"弹匣空了"不该下鞍】那是"这一拍打不响"，不是"她没必要待在扫帚上"：女仆框架 的 {@code 枪械工具.performGunAttack} 自己就有 {@code ShootResult.NO_AMMO → 枪械接口Operator.reload()} 那一支（javap 实证，那是我们开火链路每一步都在调的方法）， 换完弹她照打。所以弹药只该决定"要不要起飞"（{@link #isModeActive}，早期内部四百九十五 的口径 一字不改），不该决定"要不要把她摔下去"。
     */
    public static boolean canStayMounted(EntityMaid maid) {
        if (maid == null || !enabled()) {
            return false;
        }
        if (!(hasBroomItem(maid) || isRidingBroom(maid))) {
            return false;
        }
        return hasRangedWeapon(maid);
    }

    /**
     * <p>
     * <p>【它补的是哪条路】"她身上没有扫帚 → 去找一把"那一档（{@link com.maidsmart.combat.MaidBroomDrive#seekBroom}）
     * 原先**什么都不判**：只要附近有扫帚/掉落的扫帚，她就走过去骑上并立刻起飞
     * （{@link com.maidsmart.combat.MaidBroomDrive#rideWorldBroom} 里直接 {@code startTakeoff}）——
     * 于是"没武器 / 没弹药"的她也会腾空，再花 2 秒才被缺件判据放下来。远程空袭那边
     * （{@link MaidFlightKit#isModeActive}）**起飞前就要三件齐 + 弹药**，这条链路必须对齐。 <p>【为什么单独一个方法】扫帚那一件在"去找"这一档里**必然还没到手**（她正因为没有才去找）， 所以不能直接用 {@link #isModeActive}（它会因为"缺扫帚"直接为假、她永远不出门找）。 这里只判另外两件；"扫帚那件"由调用方按当前状态另外判（已经骑上/身上有 = 齐）。
     */
    public static boolean armed(EntityMaid maid) {
        if (maid == null || !enabled()) {
            return false;
        }
        return hasRangedWeapon(maid) && ammoOk(maid);
    }

    /**
     * 未激活时缺哪一件的**可读原因**（气泡用）。{@code null} = 齐备（不该调用）。
     * 顺序固定（扫帚 → 远程武器 → 弹药），与 {@link #isModeActive} 的判定口径完全一致
     * ——与 {@link MaidFlightKit#missingParts} 同一个写法、同一个理由（"只说未激活没用"）。
     */
    public static String missingParts(EntityMaid maid) {
        if (maid == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (!(hasBroomItem(maid) || isRidingBroom(maid))) {
            sb.append("扫帚");
        }
        if (!hasRangedWeapon(maid)) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append("远程武器");
        }
        // 弹药只在"其它都齐"时才报——与 MaidFlightKit.missingParts 的条件同款：
        // 缺武器时"没有弹药"是废话，报出来只会让玩家困惑该补哪一件。
        if (sb.length() == 0 && !ammoOk(maid)) {
            sb.append("弹药");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /* ==================== 活动范围（home / 工作区） ==================== */

    /**
     * 把一个飞行目标点夹进她的**活动范围圈**（home 模式）——扫帚模式的"与 home 模式的关系"
     * 这条最难的账，全部收在这一个方法里。
     * 【为什么必须我们自己夹】她一旦骑上扫帚就是**乘客**：女仆框架 {@code canBrainMoving()} 在
     * {@code isPassenger()} 时为 false（字节码实证），于是 女仆框架 自身那套"范围约束"（寻路节点
     * 评估、任务选点过滤）**整条失效**——她自己的移动全停，往哪飞只听我们的。
     * 好消息是 女仆框架 的硬约束 {@code SchedulePos.tick} 里紧跟着 `if (!canBrainMoving()) return;`， 所以**不会被传送拉回**（不会出现"飞出去→被拽回来→再飞出去"的循环，也不会被拽下扫帚）。 坏消息是"守家"这件事**没人管了**，必须由这里补上。 【只夹水平，不夹垂直】活动范围圈在 女仆框架 里就是个水平圆（{@code getRestrictCenter()} 是 BlockPos、{@code getRestrictRadius()} 是 float，没有纵向半径这一说）；而扫帚模式本来 就只在目标/地面之上 1~3 格悬停，纵向夹取没有意义、还会把她按进地里。 【半径读的是"放大后"的值】战斗任务下 {@code CombatWorkRangeMixin} 会把 {@code getRestrictRadius()} 的读数临时放大到 {@code combat.workRange}（默认 15，见 {@link CombatWorkRange}）——我们**直接读 {@code maid.getRestrictRadius()}**，所以吃得到 同一次放大：与近战/空袭"接战时可以追远一点"的口径完全一致，不需要另写一套。 【圈心没配好就不夹】{@code WorkAreaClamp.circleCenter} 已经把"从未 restrictTo 过" （圈心是 {@code BlockPos.ZERO}）挡成 null——那种情况下照夹会把她拴到世界原点。 @return 夹取后的点（任何异常 / 未开 home / 关掉本项 → 原样返回）
     */
    public static Vec3 clampToHome(EntityMaid maid, Vec3 desired) {
        if (desired == null) {
            return null;
        }
        try {
            // 【早期内部 巡逻航迹】巡逻生效期间**跳过夹取**：航迹就是来替代"绕工作圈"的，
            // 再把她夹回工作圈等于两条链路互相打架（她就永远贴不出圈、沿不了航迹）。
            // 口径只有一处：这里问的就是 PatrolFlight.effective 那三件（任务=扫帚 + home + 闭环航迹）。
            // 其余 home 语义一个字不动——没绑航迹时这一句恒 false，夹取照旧。
            if (com.maidsmart.patrol.PatrolFlight.effective(maid) != null) {
                return desired;
            }
            if (!com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLAMP_HOME.get()) {
                return desired;
            }
            if (maid == null || !maid.hasRestriction()) {
                return desired; // 非 home 模式（跟随/战斗）：无圈，自由飞
            }
            BlockPos c = com.maidsmart.follow.WorkAreaClamp.circleCenter(maid);
            if (c == null) {
                return desired;
            }
            double r = Math.max(1.0, maid.getRestrictRadius());
            double cx = c.getX() + 0.5;
            double cz = c.getZ() + 0.5;
            double dx = desired.x - cx;
            double dz = desired.z - cz;
            double h = Math.sqrt(dx * dx + dz * dz);
            if (h <= r || h <= 1.0E-4) {
                return desired;
            }
            double k = r / h;
            return new Vec3(cx + dx * k, desired.y, cz + dz * k);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return desired;
        }
    }

    /* ==================== 供全模组"她在飞"的那一族判据 ==================== */

    /**
     * 她此刻正**骑在扫帚上飞**（扫帚模式 + 是本模组所有的女仆）。
     * 【为什么单独一个判据，而不是把扫帚 UID 塞进 {@code MaidFlightKit.isFlightUid}】
     * `isFlightUid` 是"鞘翅空袭"的判据，它一路喂给**鞘翅渲染图层、滑翔姿态前倾、防摔落、
     * 落地水**那些"她背上有翅膀、在滑翔"的语义。扫帚模式**既不背鞘翅也不滑翔**，把它并进去
     * 会让扫帚女仆长出翅膀、被按滑翔物理对待。所以这里**并列**开一条，只在真正需要
     * "别打断她、别丢下她"的那几处接入（区块加载 / 传送豁免 / 就绪汇报）。
     */
    public static boolean isBroomAirborne(EntityMaid maid) {
        try {
            return isBroomTask(maid) && isRidingBroom(maid) && !maid.level().isClientSide();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /**
     * 「守家 / 工作区」此刻是否真的生效——也就是「平时该沿着工作范围那个圈盘旋」。
     * <p>三件都要成立：总开关（{@code combat.broom.clampHome}）开着、她确实处在 home 模式
     * （{@code hasRestriction()}）、且圈心有效（{@link com.maidsmart.follow.WorkAreaClamp#circleCenter}
     * 已经把「从未 restrictTo 过」那种挡成 null）。
     * <p>【为什么单独成一个判据】它同时被两处消费：「飞行目标点夹取」（{@link #clampToHome}）
     * 与「平时沿圈盘旋」（{@code MaidBroomDrive.homeOrbitPoint}）。口径只留一处， 免得出现"夹了圈却不盘旋"或"盘旋了却不夹"这种半开状态。
     */
    public static boolean homeRestricted(EntityMaid maid) {
        try {
            if (!com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLAMP_HOME.get()) {
                return false;
            }
            return maid != null && maid.hasRestriction()
                    && com.maidsmart.follow.WorkAreaClamp.circleCenter(maid) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBroomKit", ignored);
            return false;
        }
    }

    /**
     * 扫帚模式下**禁止放置类战术**（TNT / 末地水晶 / 重生锚 / 床）——她骑在扫帚上，只该用
     * 主手武器打。判据就是「她的任务是扫帚模式」（**不看有没有正骑着**）：骑不骑都是这一种
     * 打法，不该出现"刚下扫帚去找扫帚的那两秒顺手扔了个 TNT"。
     * <p>【为什么是加闸，而不是只在手册里声明】放置那条链路（{@code MaidBombing} 的相位机与
     * {@code BombTntTick} 的战斗投掷扫描）**只看任务是不是战斗类**，全程没有
     * {@code isPassenger} 判定——她骑在扫帚上照样会起手放水晶 / 重生锚 / 床（源码实证）。 所以"手册里那句声明"要成立，就必须在这里真拦一道（现在三处：起手、投掷扫描、相位推进）。
     */
    public static boolean forbidsBombing(EntityMaid maid) {
        return isBroomTask(maid);
    }
}
