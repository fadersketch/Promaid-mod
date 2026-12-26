package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IRangedAttackTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.datafixers.util.Pair;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.behavior.StopAttackingIfTargetInvalid;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;

/**
 * 【激活口径】鞘翅 + **任意远程武器（ProjectileWeaponItem：弓/弩/御币/模组弹射武器；
 * 以及枪械：枪械外模 / 载具外模）** + 烟花火箭，三件齐备才激活；缺任意一件 → 行为与普通攻击模式一致。
 * 【与飞行近战的区别（用户指定）】
 * - 起飞方式完全相同（起跳滑翔 + 放烟花给"背离敌人 + 向上"的初速）；
 * - 起飞之后**不再扑击**，而是持续在天上盘旋（类似幻翼），按需补烟花维持高度；
 * - 攻击改为**用手持远程武器在锁敌范围内开火**——弓弩走 女仆框架 自己的通道：
 *   `女仆基类.m_6504_(performRangedAttack)` → 因为本任务实现了 {@link IRangedAttackTask}，
 *   会回调到下面的 {@link #performRangedAttack}。
 *   **枪械不在本方法里开火**：枪械走 女仆框架 的 `枪械工具` 通道，由
 *   `MaidFlightCombatBehavior#tickGunFire` 直接调用（含换弹与瞄准），本方法对枪械直接返回。
 *   （不注册 女仆框架 的 MaidShootTargetTask：它每 tick 会把视线拽向目标，和盘旋转向打架。）
 * - 击败敌人后行为自然结束 → 清滑翔落地（与近战一致）。
 */
public class MaidFlightRangedTask implements IRangedAttackTask {

    public static final ResourceLocation UID = MaidFlightKit.UID_RANGED;

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    /** 图标 = 鞘翅（早期内部四百六十九：远战也从弓改成鞘翅，两种飞行作战统一） */
    @Override
    public ItemStack getIcon() {
        return new ItemStack(ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "elytra")));
    }

    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return null;
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        return buildBrain();
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createRideBrainTasks(EntityMaid maid) {
        return buildBrain();
    }

    private static List<Pair<Integer, BehaviorControl<? super EntityMaid>>> buildBrain() {
        List<Pair<Integer, BehaviorControl<? super EntityMaid>>> list = new ArrayList<>();
        list.add(Pair.of(5, StartAttacking.m_257741_((EntityMaid m) -> true,
                IRangedAttackTask::findFirstValidAttackTarget)));
        list.add(Pair.of(5, StopAttackingIfTargetInvalid.m_257990_(target -> false)));
        // 飞行远战：飞行/盘旋由本行为独占（开火由 performRangedAttack 通道负责）
        list.add(Pair.of(4, new MaidFlightCombatBehavior(true)));
        return list;
    }

    /** 武器位 = 任意远程武器（与 MaidFlightKit 同一判据） */
    @Override
    public boolean isWeapon(EntityMaid maid, ItemStack stack) {
        return com.maidsmart.angel.AngelFrostwing.isActive(maid)
                || MaidFlightKit.isRangedWeapon(stack);
    }

    @Override
    public boolean enableLookAndRandomWalk(EntityMaid maid) {
        return false;
    }

    @Override
    public boolean workPointTask(EntityMaid maid) {
        return false;
    }

    /**
     * {@link MaidFlightCombatTask#searchDimension} 完全同款（远程空袭同属空中作战模式，
     * 索敌口径必须一致）。
     * 【演进】五百零八先把**垂直**半径从 女仆框架 默认的 4 格提到 50（水平仍 `searchRadius`，
     * 默认 16），修掉"凋灵飞高就锁不上"；但实测水平 16 格仍太小（"索敌范围还是太小"）——
     * 空袭是立体作战，敌人斜上方 20~40 格时水平距离早就出界。
     * 【现在】三轴统一 50 格（`inflate(50,50,50)` = 以自身为半径 50 的立方盒），水平/垂直 一视同仁。 【隔墙不出手由 女仆框架 原版保证】本方法只管"扫多大范围"；"能不能打"走 女仆框架 的 `攻击任务接口.findFirstValidAttackTarget` → `NearestVisibleLivingEntities.findClosest`， **该类自带视线过滤**（可见性谓词 = `Sensor.isEntityAttackable` → `TargetingConditions.test`， `ignoreLineOfSight` 默认 false → `Sensing.hasLineOfSight`，字节码实证）。 所以放大范围不会导致隔墙出手——候选进得来、可见性那关会滤掉。我们没动这条链路。
     */
    private static final double FLIGHT_SEARCH_RADIUS = 50.0;

    @Override
    public net.minecraft.world.phys.AABB searchDimension(EntityMaid maid) {
        if (maid.m_21536_()) {
            return new net.minecraft.world.phys.AABB(maid.m_21534_())
                    .m_82377_(FLIGHT_SEARCH_RADIUS, FLIGHT_SEARCH_RADIUS, FLIGHT_SEARCH_RADIUS);
        }
        return maid.m_20191_().m_82377_(FLIGHT_SEARCH_RADIUS, FLIGHT_SEARCH_RADIUS, FLIGHT_SEARCH_RADIUS);
    }

    @Override
    public String getMaidActionSummary() {
        return "远程空袭";
    }

    /**
     * 开火（由 `女仆基类.m_6504_` 回调）。
     * 拿御币/三叉戟/模组弹射武器也照样射出一支箭（反馈
     * 之后就自己造箭，武器本身的发射机制从未被调用。
     * 现在按武器分流（与玩家手持该武器时的表现对齐）：
     * - **枪械**（枪械外模 / 载具外模）：直接返回，由 `MaidFlightCombatBehavior#tickGunFire`
     *   走 女仆框架 枪械通道； - **三叉戟**：走 {@link #throwTrident}——**它不是 `ProjectileWeaponItem`** （1.20.1 是 `TridentItem extends Item implements Vanishable`），旧版会在这里被 判掉、一枪都放不出来； - **御币**（女仆框架 的 `ItemHakureiGohei`）：走 女仆框架 的弹幕 API `DanmakuShoot`—— 与 女仆框架 自己的 `TaskDanmakuAttack` 同一套（反编译实证：御币的 `m_6394_/shootProjectile` 是**空实现**、supportedProjectiles 恒 true， 说明它压根不走原版箭矢通道，硬造箭必然变成"射箭"）； - **其它弹射武器**（弓/弩/模组弹射物）：造箭，弹药优先按武器自己的判据找。
     */
    @Override
    public void performRangedAttack(EntityMaid shooter, LivingEntity target, float power) {
        // 早期内部：本体在 fireRangedWeapon——扫帚模式（MaidBroomTask）与远程空袭共用同一份
        fireRangedWeapon(shooter, target, power);
    }

    /**
     * 早期内部「扫帚模式」复用入口——上面那段开火口径的**唯一实现**，飞行远战与扫帚模式共用。
     * 【为什么把入口开在这里，而不是把整段搬进单独的 RangedFireSupport】纯粹是风险取舍：
     * 这一整套分支（枪械排除 / 三叉戟 / 御币弹幕 / 弩射烟花 / 弩装配 / 弓造箭）口径很细，
     * 并且已经在两棵树里逐行 SRG 化、随 早期内部.x 发过版；整段搬移到新类只会引入"搬错一行"
     * 的风险，收益仅是类名好看。开一个公共入口只改几行、javac 就能证明行为不变。
     * 真要改名，留到下一次专门的重构里做。
     */
    public static void fireRangedWeapon(EntityMaid shooter, LivingEntity target, float power) {
        try {
            if (com.maidsmart.angel.AngelFrostwing.isActive(shooter)) {
                return;
            }
            ItemStack weapon = shooter.m_21205_();
            // 枪械不走箭矢通道（由 MaidFlightCombatBehavior#tickGunFire 调 女仆框架 枪械接口开火）
            if (GunCompat.isGun(weapon)) {
                return;
            }
            // 三叉戟：不是 ProjectileWeaponItem，必须单独一路走 ThrownTrident（见 throwTrident）
            if (isTrident(weapon)) {
                throwTrident(shooter, target);
                return;
            }
            if (!(weapon.m_41720_() instanceof net.minecraft.world.item.ProjectileWeaponItem pwi)) {
                return;
            }
            if (isGohei(weapon)) {
                // 御币：走 女仆框架 弹幕通道（含扇形——见 shootDanmaku 的扇叶分档规则）
                shootDanmaku(shooter, target, power);
                return;
            }
            // 弩 + 攻击性烟花火箭：走"弩射烟花"通道（见 shootCrossbowFirework）。
            // 必须排在 shootArrow 之前——烟花不是 ArrowItem，落到下面那一路必然被糟蹋掉。
            if (weapon.m_41720_() instanceof net.minecraft.world.item.CrossbowItem) {
                if (shootCrossbowFirework(shooter, target, weapon)) {
                    return;
                }
                // 早期内部五百三十一【弩的附魔不生效】：弩必须走"弩的装配口径"，
                // 不能当弓处理——见 shootCrossbowArrows 的注释
                shootCrossbowArrows(shooter, target, weapon, pwi);
                return;
            }
            // R1964：模组弓/弹射武器（非 minecraft 命名空间）先走武器自己的玩家 use/releaseUsing 管线，
            // 让自定义箭矢/特殊效果（天堂陨落长弓、天启长弓、咒魂弓等）无需逐模组适配即可触发；
            // 没打出弹体时回落手工造箭。
            if (!isVanillaProjectileWeapon(weapon)
                    && MaidFlightWeaponProxy.tryFire(shooter, target, weapon)) {
                shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
                return;
            }
            shootArrow(shooter, target, weapon, pwi);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
    }

    /** 是否原版命名空间的弹射武器（原版弓保留既有手工造箭路径，避免改变原版手感与开销）。 */
    private static boolean isVanillaProjectileWeapon(ItemStack stack) {
        // R2044：内置圣咏之弓沿用原版弓的箭矢管线（机枪箭/附魔/耐久口径不变），不交给假玩家代发。
        if (com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(stack)) {
            return true;
        }
        try {
            net.minecraft.resources.ResourceLocation id =
                    net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.m_41720_());
            return id != null && "minecraft".equals(id.m_135827_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return true;
        }
    }

    /** R1967/R2045：天使 7 段（非切磋保护）或普通女仆远程空袭持圣咏之弓 → 机枪箭（攻速 1 tick、箭速 3.0）。 */
    public static boolean isMachineGunBow(EntityMaid shooter, ItemStack weapon) {
        if (!(weapon.m_41720_() instanceof net.minecraft.world.item.BowItem)) {
            return false;
        }
        if (shooter instanceof com.maidsmart.angel.EntityBulletAngel angel) {
            return com.maidsmart.angel.AngelLoadout.usesMachineGunBow(angel,
                    angel.getPhase().index());
        }
        return MaidFlightKit.isRangedTask(shooter)
                && com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(weapon)
                && com.maidsmart.combat.AngelBowItem.isRapid(weapon);
    }

    /** 是否 女仆框架 御币（博丽/早苗两种——女仆框架 自带 isGohei 判据） */
    private static boolean isGohei(ItemStack stack) {
        try {
            return com.github.tartaricacid.touhoulittlemaid.item.ItemHakureiGohei.isGohei(stack);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return false;
        }
    }

    /** 是否三叉戟（判据与 女仆框架 `TaskTridentAttack.isWeapon` 一致：`instanceof TridentItem`） */
    private static boolean isTrident(ItemStack stack) {
        return stack.m_41720_() instanceof net.minecraft.world.item.TridentItem;
    }

    /**
     * 三叉戟投掷——照搬 女仆框架 `TaskTridentAttack.performRangedAttack`（1.20.1 字节码实证）。
     * 为什么不能走原版那条路：`TridentItem.m_5551_(releaseUsing)` 第一件事就是
     * `if (!(entityLiving instanceof Player)) return;`（字节码 `instanceof Player; ifne`），
     * 女仆不是 Player → 调用它等于空转。所以必须自己建 `ThrownTrident`，这也正是
     * 女仆框架 给女仆做三叉戟任务的做法。
     * 与 女仆框架 逐点一致（不是自己发挥，避免出现"比玩家强/有刷取漏洞"的差异）： ① 投的是**副本**——主手那把只掉 1 点耐久，不会被真的扔出去； ② **剥掉忠诚附魔**（`Enchantments.f_44955_`，官方 mappings 实证即 LOYALTY）—— 留着它，`ThrownTrident.m_37594_()` 对活着的女仆返回 true，这把副本会飞回来、 还可能被玩家捡走，等于凭空多出一把三叉戟； ③ `setNoGravity(true)` 直线飞行（配 女仆框架 的 `ThrownTridentMixin`：命中实体后才恢复重力）； ④ `pickup = CREATIVE_ONLY`——副本不落地可捡，到期由 `tickDespawn` 自行回收； ⑤ 速度/散布照 女仆框架：`clamp(距离/10, 1.6, 3.2)` 与 `1 - clamp(距离/100, 0, 0.9)`。
     */
    private static void throwTrident(EntityMaid shooter, LivingEntity target) {
        try {
            // 早期内部五百三十二【激流三叉戟投不出去】：原版 `TridentItem.m_5551_` 里
            // "造 ThrownTrident"那一支**只在激流 = 0 时走**（字节码 `iload 7; ifne` 跳过），
            // 激流 > 0 走的是旋转突进分支。女仆框架 的 TaskTridentAttack 不看激流（照投），
            // 本模组原本也照搬——这里补上原版闸门：带激流就不投。
            // 正常路径上她根本不会拿着激流三叉戟进远程空袭（MaidFlightKit.isRangedWeapon
            // 已把它排除、三件套不齐），这条是防任务切换竞态的兜底。
            if (MaidFlightKit.isRiptide(shooter.m_21205_())) {
                return;
            }
            ItemStack stack = shooter.m_21205_().m_41777_();
            // 剥忠诚：1.20.1 是 Map<Enchantment,Integer>，取出来删掉再写回（女仆框架 同款）
            try {
                java.util.Map<net.minecraft.world.item.enchantment.Enchantment, Integer> ench =
                        net.minecraft.world.item.enchantment.EnchantmentHelper.m_44831_(stack);
                net.minecraft.world.item.enchantment.Enchantment loyalty =
                        net.minecraft.world.item.enchantment.Enchantments.f_44955_;
                if (!ench.isEmpty() && ench.containsKey(loyalty)) {
                    ench.remove(loyalty);
                    net.minecraft.world.item.enchantment.EnchantmentHelper.m_44865_(ench, stack);
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }
            net.minecraft.world.entity.projectile.ThrownTrident trident =
                    new net.minecraft.world.entity.projectile.ThrownTrident(shooter.m_9236_(), shooter, stack);
            double dx = target.m_20185_() - shooter.m_20185_();
            double dy = target.m_20188_() - shooter.m_20188_();
            double dz = target.m_20189_() - shooter.m_20189_();
            float dist = shooter.m_20270_(target);
            float velocity = net.minecraft.util.Mth.m_14036_(dist / 10.0f, 1.6f, 3.2f);
            float inaccuracy = 1.0f - net.minecraft.util.Mth.m_14036_(dist / 100.0f, 0.0f, 0.9f);
            trident.m_20242_(true);
            trident.m_6686_(dx, dy, dz, velocity, inaccuracy);
            trident.f_36705_ = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.CREATIVE_ONLY;
            shooter.m_21205_().m_41622_(1, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
            shooter.m_9236_().m_7967_(trident);
            shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
            shooter.m_5496_(SoundEvents.f_12520_, 1.0f, 1.0f);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
    }

    /**
     * 女仆框架 弹幕开火——**照搬 女仆框架 `TaskDanmakuAttack.performRangedAttack` 的完整规则**。
     * 但目前在飞行远战期间御币失去了这个功能。"
     * 【根因】旧版这里是无条件单发：
     * ```
     * DanmakuShoot.create()....setVelocity(1.6f).setInaccuracy(1.0f).aimedShot();
     * ``` 而 女仆框架 的御币扇形来自 `fanShapedShot()`——`DanmakuShoot` 里 `aimedShot` 只造 **1** 发、`fanShapedShot` 才按 `setFanNum(n)` + `setYawTotal(弧度)` 围绕目标方向 张开一个扇形（CFR 反编译实证：以目标方向为轴，`yaw` 从 `-yawTotal/2` 起按 `yawTotal/(fanNum-1)` 递进，逐发 `Vec3.yRot(yaw)`）。 【女仆框架 的原始规则——不是"永远扇形"】扇叶数按【周围同种敌人数量】分档： ``` 同种敌人 ≤1 且 无多重射击 → aimedShot()      单发瞄准 同种敌人 ≤1 且 有多重射击 → fanShapedShot()  3 发 / 0.2618 rad(15°) 同种敌人 ≤5              → fanShapedShot()  8 发 / 1.0472 rad(60°) 同种敌人 >5              → fanShapedShot() 32 发 / 2.0944 rad(120°) ``` 所以「打了 3 只以上才明显扇形」是有意设计（单挑不该撒一片）。旧版一律单发， 等于把这套规则整段丢了。 【为什么照抄而不是自己发挥】伤害/速度/散布都与 女仆框架 原式对齐（`attackValue` 取攻击力属性、`speed = 0.3*(df+1)*(急速+1) + clamp(dist/40-0.4, 0, 2.4)`、 `inaccuracy` 单发时 `1-clamp(dist/100,0,0.8)`、扇形时再 /5），避免出现 "比 女仆框架 原版强/弱"的差异。 【本模组特有的两处调整（仅这两处）】 ① 速度基线：女仆框架 用 `0.3f`，飞行远战是空中交战、目标常更远，沿用会导致弹幕 追不上（这也是旧版把 setVelocity 提到 1.6 的原因）——这里保留本模组原有的 "更快"取向，即把 女仆框架 的 `0.3f` 基线整体抬到 `1.6f`； ② 附魔：女仆框架 独有的「阻碍/神速/末影杀手」三个自定义附魔在飞行远战里不做特殊 处理（保持与旧版一致：不吃这三个附魔），只保留**多重射击**这一条影响形态的。 @param distanceFactor 由 女仆框架 的开火通道传入（`MaidShootTargetTask` 的蓄力系数）， 与 女仆框架 同款用于伤害/速度缩放
     */
    private static void shootDanmaku(EntityMaid shooter, LivingEntity target, float distanceFactor) {
        try {
            float dmg = 4.0f;
            try {
                dmg = (float) shooter.m_21133_(net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }
            dmg = Math.max(1.0f, dmg);

            // 周围同种敌人数量（女仆框架 同款判据：可攻击 + 同 EntityType + 有视线）
            long sameKind = 0L;
            try {
                var mem = shooter.m_6274_().m_21952_(
                        net.minecraft.world.entity.ai.memory.MemoryModuleType.f_148204_);
                if (mem.isPresent()) {
                    sameKind = mem.get().stream()
                            .filter(e -> enemyEntityTest(shooter, target, e))
                            .count();
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }

            // 多重射击附魔（女仆框架 用的是 f_44959_ = multishot，反编译实证）
            int multiShot = 0;
            try {
                multiShot = net.minecraft.world.item.enchantment.EnchantmentHelper
                        .m_44843_(net.minecraft.world.item.enchantment.Enchantments.f_44959_,
                                shooter.m_21205_());
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }
            // 早期内部四百九十二【御币三个专属附魔补齐】——女仆框架 的阻碍/神速/末影杀手是
            // 注册在 GOHEI 类别上的附魔（反编译 InitEnchantments：EnchantmentCategory.create(
            // "gohei", item -> item instanceof ItemHakureiGohei)），它们**自身没有行为**，
            // 作用全靠 TaskDanmakuAttack 读等级后传给弹幕 API。女仆框架 原文三处：
            //   speed 再乘 (speedyLevel + 1)；setImpedingLevel(impedingLevel)；
            //   setHurtEnderman(endersEnderLevel > 0)。
            // 旧版整段跳过（当时的注释写"保持与旧版一致：不吃这三个"），本次按用户
            // "攻击能不能触发附魔效果"的要求补齐，算式与 女仆框架 逐字一致。
            int impedingLevel = 0;
            int speedyLevel = 0;
            boolean endersEnder = false;
            try {
                impedingLevel = net.minecraft.world.item.enchantment.EnchantmentHelper
                        .m_44843_(com.github.tartaricacid.touhoulittlemaid.init.InitEnchantments
                                .IMPEDING.get(), shooter.m_21205_());
                speedyLevel = net.minecraft.world.item.enchantment.EnchantmentHelper
                        .m_44843_(com.github.tartaricacid.touhoulittlemaid.init.InitEnchantments
                                .SPEEDY.get(), shooter.m_21205_());
                endersEnder = net.minecraft.world.item.enchantment.EnchantmentHelper
                        .m_44843_(com.github.tartaricacid.touhoulittlemaid.init.InitEnchantments
                                .ENDERS_ENDER.get(), shooter.m_21205_()) > 0;
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }

            float distance = shooter.m_20270_(target);
            // 女仆框架 原式：speed = 0.3*(df+1)*(急速+1) + clamp(dist/40 - 0.4, 0, 2.4)
            // 本模组把 0.3 基线抬到 1.6（空中交战距离更远，见上文【调整①】）；
            // (speedyLevel + 1) 与 女仆框架 同款，是"神速"附魔的实际作用点。
            float speed = 1.6f * (distanceFactor + 1.0f) * (float) (speedyLevel + 1)
                    + net.minecraft.util.Mth.m_14036_(distance / 40.0f - 0.4f, 0.0f, 2.4f);
            // 女仆框架 原式：inaccuracy = 1 - clamp(dist/100, 0, 0.8)
            float inaccuracy = 1.0f - net.minecraft.util.Mth.m_14036_(distance / 100.0f, 0.0f, 0.8f);

            com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuShoot shot =
                    com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuShoot.create()
                            .setWorld(shooter.m_9236_())
                            .setThrower(shooter)
                            .setTarget(target)
                            .setRandomColor()
                            .setRandomType()
                            .setGravity(0.0f)
                            .setImpedingLevel(impedingLevel)
                            .setVelocity(speed);

            if (sameKind <= 1L) {
                if (multiShot > 0) {
                    // 单目标 + 多重射击：3 发小扇形（女仆框架 同款角度）
                    shot.setDamage(dmg * (distanceFactor + 1.2f))
                            .setHurtEnderman(endersEnder)
                            .setInaccuracy(inaccuracy)
                            .setFanNum(3)
                            .setYawTotal(0.2617993877991494)
                            .fanShapedShot();
                } else {
                    // 单目标无多重射击：单发瞄准（女仆框架 原语义——单挑不撒扇形）
                    shot.setDamage(dmg * (distanceFactor + 1.0f))
                            .setHurtEnderman(endersEnder)
                            .setInaccuracy(inaccuracy / 5.0f)
                            .aimedShot();
                }
            } else if (sameKind <= 5L) {
                shot.setDamage(dmg * (distanceFactor + 1.2f))
                        .setHurtEnderman(endersEnder)
                        .setInaccuracy(inaccuracy / 5.0f)
                        .setFanNum(8)
                        .setYawTotal(1.0471975511965976)
                        .fanShapedShot();
            } else {
                shot.setDamage(dmg * (distanceFactor + 1.5f))
                        .setHurtEnderman(endersEnder)
                        .setInaccuracy(inaccuracy / 5.0f)
                        .setFanNum(32)
                        .setYawTotal(2.0943951023931953)
                        .fanShapedShot();
            }

            shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
            shooter.m_21205_().m_41622_(1, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
    }

    /** 同种敌人判据（照 女仆框架 `TaskDanmakuAttack.enemyEntityTest`：可攻击 + 同类型 + 有视线） */
    private static boolean enemyEntityTest(EntityMaid shooter, LivingEntity target, LivingEntity test) {
        try {
            return shooter.m_6779_(test)
                    && target.m_6095_().equals(test.m_6095_())
                    && shooter.m_142582_(test);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return false;
        }
    }

    /**
     * 弩：照原版 `CrossbowItem.createProjectile` + `performShooting` 的装配与发射。
     * 【根因·反编译实证（1.20.1 客户端 SRG 字节码）】原版弩的附魔**不在弓那条路里**：
     * <ul>
     *   <li>`CrossbowItem.m_40914_`(createProjectile) 给每支箭额外打三样：
     *       `m_36740_(SoundEvents.f_11840_)`（命中音 = CROSSBOW_HIT）、
     *       `m_36793_(true)`（setShotFromCrossbow）、 `m_36767_((byte) 等级)`（穿透，读 `Enchantments.f_44961_` = PIERCING）；</li> <li>`CrossbowItem.m_40887_`(performShooting) 按 `Enchantments.f_44959_`(MULTISHOT) 决定发数：**1 发 / 3 发**，三发的偏角在字节码里就是 **0° / -10° / +10°** 三个 ldc；</li> <li>`CrossbowItem.m_40939_`(getChargeDuration) = **25 - 5 × `f_44960_`(QUICK_CHARGE)**—— 快速装填作用在"蓄力时长"上；飞行时没有蓄力动作，所以由 `MaidFlightCombatBehavior#rangedShotCooldown` 按同一相对幅度缩短开火间隔。</li> </ul> 而弩根本附不上 Power/Punch/Flame，所以"弩的附魔一个都不触发"就是这么来的。 【弹药只吃 1 份】原版 `loadProjectiles` 对 Multishot 的第 2、3 发用的是副本， 只有第 1 发真的从背包扣——所以"1 支箭变 3 支"正是这个附魔的价值，这里照抄。 【耐久每次射击扣 1】原版 `onCrossbowShot` 是每次射击扣 1 点，不是每支箭扣 1 点。
     */
    private static void shootCrossbowArrows(EntityMaid shooter, LivingEntity target, ItemStack crossbow,
                                            net.minecraft.world.item.ProjectileWeaponItem pwi) {
        ItemStack ammo = findArrow(shooter, pwi);
        if (ammo.m_41619_() || !(ammo.m_41720_() instanceof ArrowItem arrowItem)) {
            return;
        }
        int piercing = enchLevel(net.minecraft.world.item.enchantment.Enchantments.f_44961_, crossbow);
        int multishot = enchLevel(net.minecraft.world.item.enchantment.Enchantments.f_44959_, crossbow);
        int shots = multishot > 0 ? 3 : 1;
        float[] angles = {0.0f, -10.0f, 10.0f};
        boolean infinity = enchLevel(net.minecraft.world.item.enchantment.Enchantments.f_44952_, crossbow) > 0;

        double dx = target.m_20185_() - shooter.m_20185_();
        double dy = target.m_20188_() - shooter.m_20188_();
        double dz = target.m_20189_() - shooter.m_20189_();

        for (int i = 0; i < shots; i++) {
            AbstractArrow arrow = arrowItem.m_6394_(shooter.m_9236_(), ammo, shooter);
            arrow.m_36740_(SoundEvents.f_11840_);   // setSoundEvent(CROSSBOW_HIT)
            arrow.m_36793_(true);                   // setShotFromCrossbow
            if (piercing > 0) {
                arrow.m_36767_((byte) piercing);    // setPierceLevel（穿透）
            }
            // 偏角：把瞄向目标的水平分量绕 Y 轴转 angles[i] 度（与原版 getProjectileShotVector 同口径）
            double rad = Math.toRadians(angles[i]);
            double rx = dx * Math.cos(rad) + dz * Math.sin(rad);
            double rz = dz * Math.cos(rad) - dx * Math.sin(rad);
            arrow.m_20242_(true);
            arrow.m_6686_(rx, dy, rz, 2.4f, 1.0f);
            shooter.m_9236_().m_7967_(arrow);
            // 原版 shootProjectile 是**每发**都放一次弩声（音高带 ±0.4 随机）
            shooter.m_9236_().m_5594_(null, shooter.m_20183_(), SoundEvents.f_11847_, SoundSource.PLAYERS,
                    1.0f, 1.0f / (shooter.m_217043_().m_188501_() * 0.4f + 0.8f));
        }
        // 早期内部五百六十九：开火瞬间挥臂（与三叉戟/御币分支同口径——旧版弓弩分支没挥，
        // 远程空袭全程只见弹道不见动作）
        shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
        crossbow.m_41622_(1, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
        if (!infinity) {
            ammo.m_41774_(1);   // Multishot 只吃 1 份弹药（原版 loadProjectiles 同款）
        }
    }

    /** 读手持武器上的附魔等级（1.20.1：`EnchantmentHelper.getItemEnchantmentLevel`） */
    private static int enchLevel(net.minecraft.world.item.enchantment.Enchantment ench, ItemStack stack) {
        try {
            return net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(ench, stack);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return 0;
        }
    }

    /**
     * 弓/弩/模组弹射物：造箭并射出（弹药优先按武器自己的判据找）。
     * 早期内部四百九十二【箭矢不吃附魔】。反馈："看一下飞行时攻击能不能触发附魔效果。"
     * 【根因·反编译实证】1.20.1 的 `ArrowItem.m_6394_(level, stack, shooter)` **只有三个参数、
     * 不收武器**（反编译：`new Arrow(level, shooter)` 之后只 `m_36878_(stack)` 设了拾取物），
     * 所以"附魔"这件事在原版里是由 **`BowItem.releaseUsing` 手工写上去的**——
     * 它造完箭后自己读武器附魔、逐条施加（见下）。我们旧版造完箭直接 `m_6686_` 射出去， 这三条**从未被调用** → 飞行远战的箭矢在 1.20.1 上完全没有武器附魔。 【1.21.1 不存在这个问题】那边 `createArrow(level, stack, shooter, weapon)` 多一个武器参数、 存进箭矢的 `firedFromWeapon`，命中时由 `EnchantmentHelper.modifyDamage` / `modifyKnockback` 自行读取（无 `instanceof Player` 门控，实测确认）——本树只补 1.20.1。 【照抄原版 BowItem 的伤害/击退两条；R2059 起移除 Flame】逐条与原版同一算式，不做自创： ``` Power  (f_44988_) → m_36781_(m_36789_() + level * 0.5 + 0.5)   // 伤害 Punch  (f_44989_) → m_36735_(level)                            // 击退 （R2059 已去掉 Flame/点燃） ``` 另按原版同款处理**无限附魔**（`f_44952_`）：有无限则不消耗背包里的箭 （原版是"创造或无限就不吃弹药"，我们照抄无限这一支）。
     */
    private static final java.util.Map<java.util.UUID, long[]> MACHINE_GUN_LOG =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void logMachineGunShot(EntityMaid shooter) {
        try {
            long now = shooter.m_9236_().m_46467_();
            long[] state = MACHINE_GUN_LOG.computeIfAbsent(shooter.m_20148_(),
                    k -> new long[]{now - 40L, 0L});
            state[1]++;
            if (now - state[0] >= 40L) {
                com.maidsmart.tool.PromaidLog.log("机枪箭",
                        "40t 内发射 " + state[1] + " 发（" + shooter.m_7755_().getString() + "）");
                state[0] = now;
                state[1] = 0L;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
    }

    private static void shootArrow(EntityMaid shooter, LivingEntity target, ItemStack weapon,
                                   net.minecraft.world.item.ProjectileWeaponItem pwi) {
        // R1969：先判机枪箭，弹药缺失时留下可诊断日志。
        boolean machineGun = isMachineGunBow(shooter, weapon);
        boolean customBow = com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(weapon);
        ItemStack arrowStack = findArrow(shooter, pwi);
        if (customBow && arrowStack.m_41619_()) {
            // R2054：专武弓不需要背包备箭，零箭矢也能射击。
            arrowStack = new ItemStack(Items.f_42412_);
        }
        if (!(arrowStack.m_41720_() instanceof ArrowItem arrowItem)) {
            if (machineGun) {
                com.maidsmart.tool.PromaidLog.log("机枪箭", "无箭可射（" + shooter.m_7755_().getString() + "）");
            }
            return;
        }
        if (customBow) {
            com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(weapon);
            shootCustomBowArrows(shooter, target, weapon, arrowStack, machineGun);
            return;
        }
        net.minecraft.world.phys.Vec3 bowOrigin = customBow
                ? com.maidsmart.combat.AngelBowItem.bowOrigin(shooter) : null;
        double ox = bowOrigin != null ? bowOrigin.f_82479_ : shooter.m_20185_();
        double oy = bowOrigin != null ? bowOrigin.f_82480_ : shooter.m_20188_();
        double oz = bowOrigin != null ? bowOrigin.f_82481_ : shooter.m_20189_();
        AbstractArrow arrow = customBow
                ? com.maidsmart.angel.AngelArrowEntity.spawn(
                        (net.minecraft.server.level.ServerLevel) shooter.m_9236_(), shooter,
                        arrowStack, ox, oy, oz)
                : arrowItem.m_6394_(shooter.m_9236_(), arrowStack, shooter);
        // R1970：机枪箭按目标速度预判落点，无重力直线 + 零散布，配合 1 拍间隔连续命中。
        double leadX = 0.0D;
        double leadY = 0.0D;
        double leadZ = 0.0D;
        if (machineGun) {
            double dist3 = Math.sqrt(shooter.m_20280_(target));
            double flight = Math.min(12.0D, dist3 / 3.0D);
            net.minecraft.world.phys.Vec3 tv = target.m_20184_();
            leadX = tv.f_82479_ * flight * 0.85D;
            leadY = tv.f_82480_ * flight * 0.60D;
            leadZ = tv.f_82481_ * flight * 0.85D;
            double leadSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
            if (leadSq > 9.0D) {
                double scale = 3.0D / Math.sqrt(leadSq);
                leadX *= scale;
                leadY *= scale;
                leadZ *= scale;
            }
        }
        double dx = target.m_20185_() + leadX - ox;
        double dy = target.m_20188_() + leadY - oy;
        double dz = target.m_20189_() + leadZ - oz;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float arrowSpeed = (machineGun ? 3.0f : 2.4f)
                * (customBow ? com.maidsmart.combat.AngelBowItem.ARROW_SPEED_MULTIPLIER : 1.0f);
        arrow.m_6686_(dx, machineGun ? dy : dy + dist * 0.05, dz,
                arrowSpeed, machineGun ? 0.0f : 1.0f);
        arrow.m_36762_(true);
        if (machineGun) {
            // R2054：只有机枪箭无重力；普通模式与玩家普通弓一致走抛物线和自动追踪。
            arrow.m_20242_(true);
            com.maidsmart.combat.AngelBowItem.markRapidArrow(arrow);
        } else if (arrow instanceof com.maidsmart.angel.AngelArrowEntity customArrow) {
            // R2054：普通模式圣咏之弓的箭矢自动追踪。
            customArrow.setHoming(true);
        }

        // ↓↓↓ 原版 BowItem.releaseUsing 的附魔段（旧版整段缺失）
        try {
            int power = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(
                    net.minecraft.world.item.enchantment.Enchantments.f_44988_, weapon);
            if (power > 0) {
                arrow.m_36781_(arrow.m_36789_() + (double) power * 0.5 + 0.5);
            }
            int punch = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(
                    net.minecraft.world.item.enchantment.Enchantments.f_44989_, weapon);
            if (punch > 0) {
                arrow.m_36735_(punch);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }

        weapon.m_41622_(1, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
        // 无限附魔：有就不消耗箭（原版同款判据）；R2045 起内置圣咏之弓自带无限。
        boolean infinity = com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(weapon);
        if (!infinity) {
            try {
                infinity = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(
                        net.minecraft.world.item.enchantment.Enchantments.f_44952_, weapon) > 0;
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }
        }
        if (!infinity) {
            arrowStack.m_41774_(1);
        }
        SoundEvent shoot = ForgeRegistries.SOUND_EVENTS.getValue(
                new ResourceLocation("minecraft", "entity.arrow.shoot"));
        if (shoot != null) {
            // R1967：机枪箭音高抖动（1 / (rand*0.4 + 0.8)）。
            float pitch = machineGun ? 1.0f / (shooter.m_217043_().m_188501_() * 0.4f + 0.8f) : 1.0f;
            shooter.m_9236_().m_5594_(null, shooter.m_20183_(), shoot, SoundSource.PLAYERS, 1.0f, pitch);
        }
        shooter.m_9236_().m_7967_(arrow);
        if (!machineGun && shooter instanceof com.maidsmart.angel.EntityBulletAngel angel
                && com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(weapon)) {
            angel.bumpRangedShotSeq();
            com.maidsmart.angel.AngelStateNetworking.send(angel);
        }
        if (machineGun) {
            logMachineGunShot(shooter);
        }
        // 早期内部五百六十九：开火瞬间挥臂（旧版弓分支没挥）
        shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    /**
     * 找箭：副手优先，其次按【武器自己的 supportedProjectiles 判据】在女仆背包找
     * （弓弩认箭、模组弹射武器认自己的弹药），最后退回背包里的任意箭。
     * 早期内部一千〇三【额外容器】：她自己背包一支都没有时，请 女仆框架 把 1 支匹配的箭从
     * 精妙背包/旅行者背包搬进她自己的背包，再扫一遍——与判定侧 {@code MaidFlightKit#hasArrowFor}
     * 的只读探针同一判据（先判背包、再判额外容器；与 findRiptide/fetchRiptide 同构）。
     */

    /** R2074：专武弓普通模式扇形 5 箭；机枪箭单发追踪（含穿透期重复伤害）。 */
    private static void shootCustomBowArrows(EntityMaid shooter, LivingEntity target,
                                             ItemStack weapon, ItemStack arrowStack,
                                             boolean machineGun) {
        net.minecraft.server.level.ServerLevel server =
                (net.minecraft.server.level.ServerLevel) shooter.m_9236_();
        net.minecraft.world.phys.Vec3 origin =
                com.maidsmart.combat.AngelBowItem.bowOrigin(shooter);
        double ox = origin.f_82479_, oy = origin.f_82480_, oz = origin.f_82481_;
        double leadX = 0.0D, leadY = 0.0D, leadZ = 0.0D;
        if (machineGun) {
            double dist3 = Math.sqrt(shooter.m_20280_(target));
            double flight = Math.min(12.0D, dist3 / 3.0D);
            net.minecraft.world.phys.Vec3 tv = target.m_20184_();
            leadX = tv.f_82479_ * flight * 0.85D;
            leadY = tv.f_82480_ * flight * 0.60D;
            leadZ = tv.f_82481_ * flight * 0.85D;
            double leadSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
            if (leadSq > 9.0D) {
                double scale = 3.0D / Math.sqrt(leadSq);
                leadX *= scale;
                leadY *= scale;
                leadZ *= scale;
            }
        }
        double dx = target.m_20185_() + leadX - ox;
        double dy = target.m_20188_() + leadY - oy;
        double dz = target.m_20189_() + leadZ - oz;
        double dist = Math.sqrt(dx * dx + dz * dz);
        float arrowSpeed = (machineGun ? 3.0f : 2.4f)
                * com.maidsmart.combat.AngelBowItem.ARROW_SPEED_MULTIPLIER;
        float[] offsets = machineGun ? new float[]{0.0f}
                : new float[]{-10.0f, -5.0f, 0.0f, 5.0f, 10.0f};
        for (float offset : offsets) {
            double rad = Math.toRadians(offset);
            double cos = Math.cos(rad), sin = Math.sin(rad);
            double rx = dx * cos - dz * sin;
            double rz = dx * sin + dz * cos;
            AbstractArrow arrow = com.maidsmart.angel.AngelArrowEntity.spawn(
                    server, shooter, arrowStack, ox, oy, oz);
            arrow.m_6686_(rx, machineGun ? dy : dy + dist * 0.05, rz,
                    arrowSpeed, machineGun ? 0.0f : 1.0f);
            arrow.m_36762_(true);
            if (machineGun) {
                arrow.m_20242_(true);
                com.maidsmart.combat.AngelBowItem.markRapidArrow(arrow);
            }
            if (arrow instanceof com.maidsmart.angel.AngelArrowEntity customArrow) {
                customArrow.setHoming(true);
            }
            try {
                int power = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(
                        net.minecraft.world.item.enchantment.Enchantments.f_44988_, weapon);
                if (power > 0) {
                    arrow.m_36781_(arrow.m_36789_() + (double) power * 0.5 + 0.5);
                }
                int punch = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(
                        net.minecraft.world.item.enchantment.Enchantments.f_44989_, weapon);
                if (punch > 0) {
                    arrow.m_36735_(punch);
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            }
            server.m_7967_(arrow);
        }
        weapon.m_41622_(1, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
        SoundEvent shoot = ForgeRegistries.SOUND_EVENTS.getValue(
                new ResourceLocation("minecraft", "entity.arrow.shoot"));
        if (shoot != null) {
            float pitch = machineGun ? 1.0f / (shooter.m_217043_().m_188501_() * 0.4f + 0.8f) : 1.0f;
            server.m_5594_(null, shooter.m_20183_(), shoot, SoundSource.PLAYERS, 1.0f, pitch);
        }
        if (!machineGun && shooter instanceof com.maidsmart.angel.EntityBulletAngel angel) {
            angel.bumpRangedShotSeq();
            com.maidsmart.angel.AngelStateNetworking.send(angel);
        }
        if (machineGun) {
            logMachineGunShot(shooter);
        }
        shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    private static ItemStack findArrow(EntityMaid maid, net.minecraft.world.item.ProjectileWeaponItem pwi) {
        try {
            ItemStack off = maid.m_21206_();
            if (!off.m_41619_() && off.m_41720_() instanceof ArrowItem) {
                return off;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
        ItemStack own = scanOwnArrow(maid, pwi);
        if (!own.m_41619_()) {
            return own;
        }
        // 早期内部一千〇三【额外容器】：搬进来一支再扫（pull 先扫她自己的背包，有就什么都不做）
        java.util.function.Predicate<ItemStack> sup = supportedOf(pwi);
        if (com.maidsmart.tool.MaidExtraContainer.pull(maid,
                s -> !s.m_41619_() && s.m_41720_() instanceof ArrowItem
                        && (sup == null || sup.test(s)), 1)) {
            return scanOwnArrow(maid, pwi);
        }
        return ItemStack.f_41583_;
    }

    /** 她自己背包里的箭：先按武器 supportedProjectiles 判据、再退回任意箭（与 女仆框架 口径一致）。
     *  与 {@link #findArrow} 拆开，是为了让"额外容器搬进来之后照原样再扫一遍"复用同一份判据。 */
    private static ItemStack scanOwnArrow(EntityMaid maid, net.minecraft.world.item.ProjectileWeaponItem pwi) {
        java.util.function.Predicate<ItemStack> supported = supportedOf(pwi);
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            if (supported != null) {
                for (int i = 0; i < inv.getSlots(); i++) {
                    ItemStack s = inv.getStackInSlot(i);
                    if (!s.m_41619_() && s.m_41720_() instanceof ArrowItem && supported.test(s)) {
                        return s;
                    }
                }
            }
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.m_41619_() && s.m_41720_() instanceof ArrowItem) {
                    return s;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
        }
        return ItemStack.f_41583_;
    }

    /** 武器的 supportedProjectiles 判据（取不到 = null → 调用方退回"任意箭"兜底） */
    private static java.util.function.Predicate<ItemStack> supportedOf(
            net.minecraft.world.item.ProjectileWeaponItem pwi) {
        try {
            return pwi.m_6437_();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return null;
        }
    }

    /**
     * 弩 + 烟花火箭：照原版 `CrossbowItem.m_40889_(createProjectile)` 的烟花分支打出一枚真烟花。
     * 的烟花，玩家拿一叠普通烟花配弩会被判成不认（反馈："女仆不认烟花火箭是弩的弹药"）。
     * 现在口径改为**任意烟花火箭**（与原版 `CrossbowItem` 的弹药谓词一致），
     * 且取用时由 `MaidFlightKit#takeBestCrossbowFirework` **按威力降序挑**
     * （威力 = 爆炸条目数 = 合成用的烟火之星个数，原版伤害 `5 + 2×条目数`）——
     * 好烟花先用，普通烟花只作兜底。 【根因】本方法上面的分流里，弩没有任何特殊待遇——弩是 `ProjectileWeaponItem`， 于是直接落到 {@link #shootArrow}，而那里**只认 `ArrowItem`**： 1.20.1 的 {@link #findArrow} 先看副手（烟花不是 ArrowItem，判不过），再去背包找箭； 背包里没箭就返回空 → {@link #shootArrow} 直接 `return`，**一枪都放不出来**。 也就是说"手上有弩有烟花，女仆却完全不开火"就是这么来的。 【烟花在本任务里的两种身份】烟花火箭在本任务里有两种身份： ① **飞行燃料**——喂鞘翅推进用，发射路径自己造弹体 （`MaidFlightCombatBehavior#launchFirework`），**不需要手持**； ② **弩弹药**——原版口径（`女仆基类.m_6298_` 副手是烟花就交出来当弹药）。 所以这两者不再抢同一个槽位。 理由是"不带爆炸打出去 0 伤害"。但那条理由**只说明它弱，不说明它不能用**—— 原版玩家拿弩装普通烟花照样能射（`CrossbowItem` 的弹药谓词就不看爆炸组件）， 而本模组却因此报"缺弹药"、一发不开。现在改为"任意烟花都能当弹药"， 并用**威力优先**（{@link MaidFlightKit#takeBestCrossbowFirework}）把"弱"这件事 变成排序而不是门禁：有带烟火之星的先打带烟火之星的，没有才用普通烟花兜底。 弹药耗尽后仍会回落到射箭。 【逐点对齐原版 + 女仆框架，不自己发挥】 - 弹体 = `new FireworkRocketEntity(level, 弹药, 女仆, x, 眼高 - 0.15, z, true)`， 与原版 `createProjectile` 的烟花分支逐字一致；末位 `true` = `shotAtAngle`， 即**命中即爆、不给射手推力**（不是给滑翔加速的那种挂载烟花）； - 瞄准照 女仆框架 自己的女仆弩口径（1.20.1 走原版 `m_4089_`/`shootProjectile`， 1.21.1 走 `MixinCrossbowItem#shootCrossbowProjectile`）：方向取双方**眼高**之差， `setNoGravity(true)` 直线飞行，速度 = `clamp(距离/10, 1.6, 3.2)`、 散布 = `1 - clamp(距离/100, 0, 0.9)`，音效 `CROSSBOW_SHOOT`（音高带 ±0.4 随机）； - 耐久按原版烟花分支扣 **3**（射箭是 1）； - **顺序**：弹药由 {@link MaidFlightKit#takeExplosiveFirework} 先取走（副手优先、 其次主手、最后背包只抽 1 枚，与 {@link MaidFlightKit#takeFirework} 同一套换装语义）， 紧接着直接建弹体入世界—— 这两步之间只有算术、没有任何可能失败的分支（不查方块、不查目标、不做条件判断）， 所以不存在"烟花扣了却打不出去"的窗口；耐久在弹体入世界之后才扣。 【主人免伤】烟花是爆炸伤害，`DamageSources.fireworks(烟花, 女仆)` 的造成者就是女仆， 会被 {@link FriendlyFireGuard}（`LivingAttackEvent` / `LivingHurtEvent`）拦下—— 女仆绝不会用烟花炸到主人。 @return true = 确实打出了烟花（调用方不要再走射箭）
     */
    private static boolean shootCrossbowFirework(EntityMaid shooter, LivingEntity target, ItemStack weapon) {
        try {
            // 早期内部五百三十三：按威力挑（威力大的先用），且**任意烟花**都算弹药
            ItemStack ammo = MaidFlightKit.takeBestCrossbowFirework(shooter);
            if (ammo.m_41619_()) {
                return false;
            }
            double dx = target.m_20185_() - shooter.m_20185_();
            double dy = target.m_20188_() - shooter.m_20188_();
            double dz = target.m_20189_() - shooter.m_20189_();
            float dist = shooter.m_20270_(target);
            double velocity = net.minecraft.util.Mth.m_14036_(dist / 10.0f, 1.6f, 3.2f);
            double inaccuracy = 1.0f - net.minecraft.util.Mth.m_14036_(dist / 100.0f, 0.0f, 0.9f);

            net.minecraft.world.entity.projectile.FireworkRocketEntity rocket =
                    new net.minecraft.world.entity.projectile.FireworkRocketEntity(
                            shooter.m_9236_(), ammo, shooter,
                            shooter.m_20185_(), shooter.m_20188_() - 0.15, shooter.m_20189_(), true);
            rocket.m_20242_(true);
            // 注意：这里传的是 d/y/dz（眼高差）——与 女仆框架 女仆弩的口径一致，不是原版弓的抛物线抬升
            rocket.m_6686_(dx, dy, dz, (float) velocity, (float) inaccuracy);

            shooter.m_9236_().m_7967_(rocket);
            // 早期内部五百六十九：开火瞬间挥臂（旧版弩烟花分支没挥）
            shooter.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
            weapon.m_41622_(3, shooter, m -> m.m_21166_(EquipmentSlot.MAINHAND));
            shooter.m_9236_().m_5594_(null, shooter.m_20183_(), SoundEvents.f_11847_, SoundSource.PLAYERS,
                    1.0f, 1.0f / (shooter.m_217043_().m_188501_() * 0.4f + 0.8f));
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightRangedTask", ignored);
            return false;
        }
    }
}
