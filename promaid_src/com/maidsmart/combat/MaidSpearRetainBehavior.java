package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 【R1288】长矛链路态的「粘住目标」。
 * <p>实测反馈：链路走完、敌人被击飞之后，脑子里的 ATTACK_TARGET 一被清掉，她先站一秒
 * 等原版重新索敌（"大概率要愣 1 秒"），重新锁上的距离也远不到 64 格。
 * <p>本行为只做一件事：链路态（{@link MaidSpearUseBehavior#engaged}，10 秒粘性窗口）下，
 * 64 格内还有活敌人就直接写回 ATTACK_TARGET，并把窗口续上——不依赖原版扫描盒。
 * 没敌人可锁时什么都不做，窗口自己过期（"10 秒内没发现敌人才结束"）。
 */
public final class MaidSpearRetainBehavior extends Behavior<EntityMaid> {

    /** 与 {@link MaidSpearUseBehavior} 的链路态锁敌半径一致（64 格） */
    private static final double RETAIN_SQR = 64.0D * 64.0D;
    /** 找目标的间隔（拍）：别每拍都扫 128 格的盒子 */
    private static final int SCAN_CD = 4;

    private int cd;

    public MaidSpearRetainBehavior() {
        super(Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    protected boolean m_6114_(ServerLevel level, EntityMaid maid) {
        return MaidSpearTask.hasSpear(maid) && MaidSpearUseBehavior.engaged(maid);
    }

    @Override
    protected boolean m_6737_(ServerLevel level, EntityMaid maid, long gameTime) {
        return MaidSpearTask.hasSpear(maid) && MaidSpearUseBehavior.engaged(maid);
    }

    @Override
    protected void m_6725_(ServerLevel level, EntityMaid maid, long gameTime) {
        Optional<LivingEntity> cur = maid.m_6274_().m_21952_(MemoryModuleType.f_26372_);
        if (cur.isPresent() && cur.get().m_6084_() && maid.m_20280_(cur.get()) <= RETAIN_SQR) {
            MaidSpearUseBehavior.markEngaged(maid, gameTime);
            return;
        }
        if (this.cd-- > 0) {
            return;
        }
        this.cd = SCAN_CD;
        LivingEntity best = nearest(maid);
        if (best == null) {
            return;
        }
        maid.m_6274_().m_21879_(MemoryModuleType.f_26372_, best);
        com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, best);
        MaidSpearUseBehavior.markEngaged(maid, gameTime);
    }

    @Override
    protected void m_6732_(ServerLevel level, EntityMaid maid, long gameTime) {
        this.cd = 0;
    }

    /** 64 格内最近的活敌人（女仆框架 canAttack + 5 秒内真交过手，两道闸都过） */
    private static LivingEntity nearest(EntityMaid maid) {
        try {
            List<LivingEntity> near = maid.m_9236_().m_6443_(LivingEntity.class,
                    maid.m_20191_().m_82400_(64.0D),
                    e -> e != maid && e.m_6084_() && LiveThreat.live(maid, e));
            LivingEntity best = null;
            double bestSq = RETAIN_SQR;
            for (LivingEntity e : near) {
                double d = maid.m_20280_(e);
                if (d < bestSq) {
                    bestSq = d;
                    best = e;
                }
            }
            return best;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearRetainBehavior", ignored);
            return null;
        }
    }
}
