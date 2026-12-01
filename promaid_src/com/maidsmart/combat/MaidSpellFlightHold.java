package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * R1408：吟唱期间不许「中止飞行、慢慢往下降」。
 *
 * <p>权威血量吟唱时每 tick 把她的视线钉在目标上；空袭滑翔是视线驱动的，目标在地面时
 * 视线朝下，滑翔就把高度换成速度——表现就是"一抬前摇就不盘旋、缓缓下沉"。
 * 这里只在「正在吟唱 + 已滑翔 + 悬空」时把缓慢下沉的竖直速度托到 0，并每拍补回滑翔位；
 * 主动俯冲（{@link #SLOW_SINK} 以下）不碰，吟唱结束立刻放手。天使（也是 女仆基类）同样适用。
 */
public final class MaidSpellFlightHold {

    /** 低于这个竖直速度算"主动俯冲/收翅"，不去拦；只拦缓慢下沉那一段 */
    private static final double SLOW_SINK = -0.30D;

    @SubscribeEvent
    public void onMaidTick(MaidTickEvent event) {
        EntityMaid maid = event.getMaid();
        if (maid == null || maid.m_9236_().f_46443_) {
            return;
        }
        // 地面上 / 水里没有"保持高度"可言
        if (maid.m_20096_() || maid.m_20069_()) {
            return;
        }
        if (!MaidFlightKit.isGliding(maid)) {
            return;
        }
        if (!MaidSpellCastCompat.isCasting(maid)) {
            return;
        }
        Vec3 v = maid.m_20184_();
        if (v.f_82480_ < 0.0D && v.f_82480_ > SLOW_SINK) {
            maid.m_20256_(new Vec3(v.f_82479_, 0.0D, v.f_82481_));
        }
        MaidFlightKit.setGliding(maid, true);
    }
}
