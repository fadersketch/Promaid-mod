package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * 【R1400】激流自主起手的每 tick 驱动——女仆框架 的 {@code 女仆 tick 事件} 在
 * {@code 女仆基类.tick()} 里每拍都发（早于 brain tick），这里转给
 * {@link MaidTridentSpinBehavior#tickDriver}。
 *
 * <p>为什么不用大脑行为：目标在高空时 女仆框架 的近战行为不会被选中，那个行为的
 * {@code canUse} 一次都不会被问（实机"走到目标正下方站着不动"就是这个）。
 * 事件驱动不看调度，所以高空 / 脚下 / 远距离都照样起手。
 */
public final class MaidTridentSpinTickHandler {

    @SubscribeEvent
    public void onMaidTick(MaidTickEvent event) {
        try {
            MaidTridentSpinBehavior.tickDriver(event.getMaid());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTridentSpinTickHandler", ignored);
        }
    }
}
