package com.maidsmart.combat;

import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * R1403：落地水回收兜底。每 20 拍扫一次 {@link WaterClutchBehavior} 的待回收表——
 * 行为实例可能随大脑重建 / 女仆卸载 / 跨维度消失，那时实例里的坐标没人收，
 * 水就永久留在世界里。这里只做「到期换空气」，不参与放水判定。
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class WaterClutchCleaner {

    private WaterClutchCleaner() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer() == null) {
            return;
        }
        if (event.getServer().m_129921_() % 20 != 0) {
            return;
        }
        try {
            WaterClutchBehavior.sweep(event.getServer());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("WaterClutchCleaner", ignored);
        }
    }
}
