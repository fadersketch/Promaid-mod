package com.maidsmart.accessory;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 「大运」撞击：佩戴者鞘翅滑翔时，**破坏范围内**的非友方单位按**这一刻的速度**吃一记伤害 + 被炸飞。
 *
 * <p>【维特鲁姆公式】{@code rel = 速度 / 1.5}（1.0 = 原版鞘翅巡航）：伤害按动能 ∝ rel²、
 * 击飞按动量 ∝ rel，两者再乘 {@link #STACK_GROWTH}^层数——速度翻倍伤害 ×4，叠层再指数放大。
 *
 * <p>【击飞·TNT 式】以佩戴者为圆心、朝目标径向炸开，越近越狠并带向上分量；
 * 范围与「开路」同源，低于 {@link #MIN_SPEED} 不结算。
 *
 * <p>【谁不算】使用者自己、主人、同主女仆、使用者名下的宠物、同队同盟——见 {@link #isFriendly}。
 * 该判据**刻意不看** {@code COMBAT_FRIENDLY_FIRE_GUARD} 总闸，所以玩家关掉它主人也不会反被撞飞。
 *
 * <p>【开关】{@code accessory.daYunSmash}（默认开）。每 tick 每个佩戴者一次，同一 tick 内相邻立方体
 * 重叠的目标只结算一次。两树各一份：Forge 用 SRG 名（本文件）、Neo 用 Mojmap 名。
 */
public final class DaYunSmash {

    private DaYunSmash() {
    }

    /** 触发速度下限（格/tick）：低于它（几乎悬停）不结算，免得站着不动也把旁边的东西撞飞。 */
    private static final double MIN_SPEED = 0.4D;

    /** 【R1246】原版鞘翅巡航速度（格/tick）：维特鲁姆公式的 1 倍基准 */
    private static final double ELYTRA_CRUISE = 1.5D;
    /** 【R1246】击飞里的速度项：相对速度 × 此值 = 额外的击飞强度 */
    private static final double KNOCK_PER_REL = 4.0D;
    /** 【R1246】配置旋钮基准：面板里的「每格速度 / 每格击飞」按原默认值换算成倍率，老存档数值不被改写 */
    private static final double DAMAGE_KNOB_BASE = 5.0D;
    private static final double KNOCK_KNOB_BASE = 4.0D;

    /** 【R1245】单次飞行内的层数：每撞一次 +1，落地 / 停止滑翔清零。
     *  伤害与击飞都乘 {@link #STACK_GROWTH}^层数——越飞越猛，"大运"就该是这个体量。 */
    private static final double STACK_GROWTH = 1.55D;
    /** 【R1245】层数上限（防止长时间滞空把数值顶穿） */
    private static final int MAX_STACKS = 9;
    /** 【R1245】初始击飞下限（格/tick 量级）：哪怕刚起飞速度不高，第一下也要把人掀飞 */
    private static final double BASE_KNOCK = 2.6D;
    /** 【R1245】首撞伤害下限：第一下就得"像大运"，速度再低也不低于这个值 */
    private static final float INITIAL_DAMAGE_MIN = 60.0F;
    /** 【R1245】击飞上限随层数一起抬（16 → 16×1.55^层，封顶 96） */
    private static final double MAX_KNOCKBACK_HARD = 96.0D;
    /** 【R1245】每只佩戴者本轮飞行的层数 */
    private static final java.util.Map<java.util.UUID, Integer> STACKS = new java.util.HashMap<>();

    private static int stackOf(LivingEntity user) {
        try {
            java.util.UUID id = user.m_20148_();
            if (user.m_20096_() || !user.m_21255_()) {
                STACKS.remove(id); // 落地或不再滑翔 = 这一趟结束，层数归零
                return 0;
            }
            int s = Math.min(MAX_STACKS, STACKS.getOrDefault(id, 0) + 1);
            STACKS.put(id, s);
            return s;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("DaYunSmash", ignored);
            return 0;
        }
    }
    /**
     * 对范围内非友方单位结算一次撞击（伤害 + 击飞，均按速度）。
     * @param level  服务端世界
     * @param user   佩戴者（玩家或女仆）——也是 TNT 式击飞的圆心
     * @param motion 本 tick 速度矢量（只用来算速度大小，不再决定击飞方向）
     * @param side   破坏立方体边长（与开路同一项配置）
     */
    public static void impact(ServerLevel level, LivingEntity user, Vec3 motion, int side) {
        impact(level, user, motion, side, false);
    }

    /** 【R1126】空袭状态专用：收翅猛击/激流那几拍滑翔位为假，但本轮仍在空袭。 */
    public static void impactAirRaid(ServerLevel level, LivingEntity user, Vec3 motion, int side,
                                     boolean allowNonGliding) {
        impact(level, user, motion, side, allowNonGliding);
    }

    private static void impact(ServerLevel level, LivingEntity user, Vec3 motion, int side,
                               boolean allowNonGliding) {
        try {
            if (level == null || user == null || motion == null || !user.m_6084_()) {
                return;
            }
            if (!MaidSmartConfig.DAYUN_SMASH.get()) {
                return;
            }
            if (!user.m_21255_() && !allowNonGliding) {
                return; // 与开路同口径：只有真在滑翔才动手（见 DaYunBreaker#sweep）
            }
            double vx = motion.m_7096_();
            double vy = motion.m_7098_();
            double vz = motion.m_7094_();
            double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
            if (speed < MIN_SPEED) {
                return; // 几乎静止：不结算
            }
            // 【R1246】维特鲁姆公式：rel = 当前速度 / 原版鞘翅巡航
            double rel = speed / ELYTRA_CRUISE;
            int stacks = stackOf(user);
            double growth = Math.pow(STACK_GROWTH, stacks);
            double dmgScale = MaidSmartConfig.DAYUN_SMASH_DAMAGE.get() / DAMAGE_KNOB_BASE;
            double knockScale = MaidSmartConfig.DAYUN_SMASH_KNOCKBACK.get() / KNOCK_KNOB_BASE;
            // 伤害按动能 ∝ rel²；rel < 1 时仍保底 INITIAL_DAMAGE_MIN，第一下不会软
            float damage = (float) (Math.max(INITIAL_DAMAGE_MIN * rel * rel, INITIAL_DAMAGE_MIN) * dmgScale * growth);
            // 击飞按动量 ∝ rel
            double knock = Math.min((BASE_KNOCK + KNOCK_PER_REL * rel * knockScale) * growth, MAX_KNOCKBACK_HARD);
            // 【R1247】与开路同一口径：范围跟着速度一起放大
            int half = DaYunBreaker.halfOf(DaYunBreaker.speedSide(side, speed));
            Set<UUID> done = new HashSet<>();
            for (BlockPos center : DaYunBreaker.coveredCenters(user, motion)) {
                AABB box = new AABB(
                        center.m_123341_() - half, center.m_123342_() - half, center.m_123343_() - half,
                        center.m_123341_() + half + 1, center.m_123342_() + half + 1, center.m_123343_() + half + 1);
                for (LivingEntity target : level.m_45976_(LivingEntity.class, box)) {
                    if (!done.add(target.m_20148_())) {
                        continue; // 同一 tick 内相邻立方体重叠：只结算一次
                    }
                    if (target == user || !target.m_6084_()) {
                        continue;
                    }
                    if (isFriendly(user, target)) {
                        continue; // 主人 / 同主女仆 / 自己的宠物 / 友军：绝不撞击
                    }
                    strike(user, target, damage, knock, half + 1.0D);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("DaYunSmash", ignored);
            // 饰品 tick 跑在女仆主 tick / 玩家 ServerTick 里，任何异常都不能抛穿
        }
    }

    /**
     * 单次结算：伤害（按速度，归因给使用者）+ TNT 式径向击飞（以佩戴者为圆心）。
     * @param knock  击飞强度（速度 × 系数，已封顶）
     * @param radius 范围半径（做距离衰减用：圆心处最强，边缘仍保留 35%）
     */
    private static void strike(LivingEntity user, LivingEntity target,
                               float damage, double knock, double radius) {
        // 伤害源：玩家 → 玩家攻击（死亡信息/击杀归玩家）；女仆 → 生物攻击（与她的近战同源）
        net.minecraft.world.damagesource.DamageSource src = (user instanceof Player player)
                ? user.m_269291_().m_269075_(player)
                : user.m_269291_().m_269333_(user);
        target.m_6469_(src, damage);
        com.maidsmart.PromaidAdvancements.awardToOwner(user, "item_da_yun");
        // 击飞方向：**以佩戴者为圆心 → 目标**（TNT 爆炸的口径），而不是顺着飞行方向单推。
        // 这样一次滑翔穿过一群敌人时，他们会以她/他为中心四散炸开。
        double dx = target.m_20185_() - user.m_20185_();
        double dy = (target.m_20186_() + target.m_20206_() * 0.5D)
                - (user.m_20186_() + user.m_20206_() * 0.5D);
        double dz = target.m_20189_() - user.m_20189_();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double ux;
        double uy;
        double uz;
        if (dist < 1.0E-4D) {
            ux = 0.0D; // 叠在圆心：向上炸开
            uy = 1.0D;
            uz = 0.0D;
        } else {
            ux = dx / dist;
            uy = dy / dist;
            uz = dz / dist;
        }
        // 距离衰减：圆心 100%，到范围边缘仍有 35%（贴脸最狠，远处也不会像被轻轻碰一下）
        double falloff = 1.0D - 0.65D * Math.min(1.0D, dist / Math.max(1.0D, radius));
        double strength = knock * falloff;
        if (strength <= 0.0D) {
            return;
        }
        // TNT 同款 push：三个分量一起给（水平四散 + 向上弹）；push 自带 hasImpulse，客户端会同步
        target.m_5997_(ux * strength, uy * strength + strength * 0.35D, uz * strength);
    }

    /**
     * 撞击不伤友军——与 {@code FriendlyFireGuard#isFriendly} 同口径，但两处刻意不同：
     * ①不看 {@code COMBAT_FRIENDLY_FIRE_GUARD} 总闸：本功能是"她/他的撞击"，不能因为玩家
     * 把那个总闸关了，主人就反被自家女仆撞飞；②覆盖玩家侧：玩家自己也有"自己的女仆 / 宠物 / 队友"。
     * 判据读不出来时一律返回 true（宁可不撞），避免在异常路径上误伤。
     */
    static boolean isFriendly(LivingEntity user, LivingEntity target) {
        try {
            if (target == null || target == user) {
                return true;
            }
            LivingEntity owner = (user instanceof EntityMaid maid) ? maid.m_269323_()
                    : (user instanceof Player p ? p : null);
            if (owner != null && owner.m_20148_().equals(target.m_20148_())) {
                return true; // 自己 / 主人
            }
            if (target instanceof EntityMaid other && other.m_269323_() != null && owner != null
                    && owner.m_20148_().equals(other.m_269323_().m_20148_())) {
                return true; // 同一个主人的女仆
            }
            if (target instanceof TamableAnimal pet && pet.m_21824_() && owner != null
                    && owner.m_20148_().equals(pet.m_21805_())) {
                return true; // 使用者名下的宠物
            }
            // 【R1270】"有主"的单位不止宠物：傀儡、召唤物、仆从都实现 OwnableEntity 却不是
            // TamableAnimal —— 它们原来会被大运一起撞飞（反馈：非女仆的友方单位也吃伤害）。
            if (target instanceof net.minecraft.world.entity.OwnableEntity own
                    && owner != null && owner.m_20148_().equals(own.m_21805_())) {
                return true;
            }
            return user.m_7307_(target); // isAlliedTo：同队 / 同盟
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("DaYunSmash", ignored);
            return true;
        }
    }
}
