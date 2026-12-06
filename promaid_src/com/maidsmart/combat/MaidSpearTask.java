package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.datafixers.util.Pair;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.behavior.StopAttackingIfTargetInvalid;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 【R1259】「长矛战斗」——独立战斗任务，长矛只走这一条链路。
 * <p>脑任务照 女仆框架 {@code 攻击任务} 的骨架，但把「追+挥砍」换成 {@link MaidSpearUseBehavior}：
 * 索敌、目标失效判定仍用原版行为，走位与出手全归长矛自己。没有 {@code 近战任务}
 * 同场，所以不存在攻击冷却/导航的争抢；换回「攻击」任务就是 女仆框架 原版逻辑。
 * <p>武器契约：主手是长矛核心的长矛才算武器。装不上长矛核心时任务不出现在列表里。
 */
public final class MaidSpearTask implements IAttackTask {

    public static final ResourceLocation UID = new ResourceLocation("maid_smart", "spear_attack");

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public ItemStack getIcon() {
        return SpearCoreCompat.iconStack().m_41777_();
    }

    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return null;
    }

    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        return buildBrain(maid);
    }

    /** 骑乘时 女仆框架 换用 ride 脑，行为必须同一套，否则她上坐骑的下一拍就停摆 */
    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createRideBrainTasks(EntityMaid maid) {
        return buildBrain(maid);
    }

    private static List<Pair<Integer, BehaviorControl<? super EntityMaid>>> buildBrain(EntityMaid maid) {
        BehaviorControl<? super EntityMaid> find =
                StartAttacking.<EntityMaid>m_257741_(MaidSpearTask::hasSpear,
                        IAttackTask::findFirstValidAttackTarget);
        BehaviorControl<? super EntityMaid> lose =
                StopAttackingIfTargetInvalid.m_257990_(target -> shouldStopAttacking(maid, target));
        List<Pair<Integer, BehaviorControl<? super EntityMaid>>> list = new ArrayList<>();
        list.add(Pair.of(4, new MaidSpearRetainBehavior()));
        list.add(Pair.of(5, find));
        list.add(Pair.of(5, lose));
        list.add(Pair.of(5, new MaidSpearUseBehavior()));
        return list;
    }

    /**
     * 【R1276】收手判据 = 主手没有长矛 **或** 目标已经太远。
     * <p>后一半照抄 女仆框架 {@code 攻击任务.farAway} 的口径（javap 实证）：不在「家模式」时
     * 比的是**主人**与目标的距离、家模式比她自己，超出 {@code searchRadius()} 就不再追。
     * 少了这一条，主人把她传送回身边/传送回家之后，几百格外的敌人还挂在 ATTACK_TARGET 上，
     * 她会一直朝那边走。只作用于「长矛作战」这一个任务：空袭/远程等本来就有远距索敌的链路不受影响。
     */
    private static boolean shouldStopAttacking(EntityMaid maid, LivingEntity target) {
        if (!hasSpear(maid)) {
            return true;
        }
        if (target == null || !target.m_6084_()) {
            return true;
        }
        // R1798：格挡奖励停手窗口不再收掉长矛任务——她还要继续追着玩家走；
        // 真正不造成伤害由 MaidSpearUseBehavior 的停手分支保证。
        // R1785：天使的索敌半径由 AngelTargeting 统一裁决（0 态 64 / 战斗段 64~128）。
        // 女仆框架 的 restrict radius 往往小得多，旧判据会在她仍应作战时清掉脑内目标；
        // 而原版 StopAttackingIfTargetInvalid 只擦脑记忆、不清 Mob.getTarget，
        // 行为层读到空目标就原地站着。天使跳过这段距离判据，只保留换矛/目标死亡。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false;
        }
        try {
            // 【R1286】链路启动后把收手半径放大到 64 格：小体型敌人一击飞就出去
            // 二三十格，按 searchRadius 收手等于"打一下丢一次目标"。
            double r = MaidSpearUseBehavior.engaged(maid)
                    ? Math.max(maid.searchRadius(), 64.0D) : maid.searchRadius();
            if (!maid.isHomeModeEnable() && maid.m_269323_() != null) {
                return maid.m_269323_().m_20270_(target) > r;
            }
            return maid.m_20270_(target) > r;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearTask", ignored);
            return false;
        }
    }

    /** 武器契约：只认长矛核心的长矛 */
    @Override
    public boolean isWeapon(EntityMaid maid, ItemStack stack) {
        return SpearCoreCompat.isSpear(stack);
    }

    /** 主手是长矛才找目标（换下长矛就停止接敌，不留在原地空转） */
    static boolean hasSpear(EntityMaid maid) {
        return SpearCoreCompat.isSpear(maid.m_21205_());
    }

    /**
     * 【R1287】链路态索敌范围：动态锁敌从"链路开始"起铺到 64 格，直到 10 秒没在
     * 范围内再看到敌人才收（{@link MaidSpearUseBehavior#engaged}）。小体型敌人被
     * 弹飞二三十格时，扫描盒还罩得住，会被重新索敌接上。
     */
    @Override
    public net.minecraft.world.phys.AABB searchDimension(EntityMaid maid) {
        if (!MaidSpearUseBehavior.engaged(maid)) {
            return IAttackTask.super.searchDimension(maid);
        }
        return maid.m_20191_().m_82400_(64.0D);
    }

    @Override
    public List<Pair<String, Predicate<EntityMaid>>> getConditionDescription(EntityMaid maid) {
        return List.of(Pair.of("spear", MaidSpearTask::hasSpear));
    }

    /** 没装长矛核心 → 图标取不到，任务不进列表 */
    @Override
    public boolean isEnable(EntityMaid maid) {
        return !SpearCoreCompat.iconStack().m_41619_();
    }

    /** 女仆此刻是不是在这个任务里（核心战术行为据此让位） */
    public static boolean isSpearTask(EntityMaid maid) {
        try {
            return maid != null && maid.getTask() != null && UID.equals(maid.getTask().getUid());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearTask", ignored);
            return false;
        }
    }

    @Override
    public boolean enableLookAndRandomWalk(EntityMaid maid) {
        return false;
    }

    @Override
    public boolean workPointTask(EntityMaid maid) {
        return false;
    }

    @Override
    public String getMaidActionSummary() {
        return "长矛模式";
    }
}
