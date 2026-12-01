package com.maidsmart.accessory;

import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 「大运」的维特鲁姆飞行：佩戴者鞘翅滑翔期间沿视线持续加速，速度倍率随飞行时间**线性**上涨。
 *
 * <p>倍率 = min(封顶, 1 + 每秒增益 × 已飞秒数)。默认 0.5/秒、封顶 3.0，约 4 秒到 3 倍；
 * 面板里可以一键「取消速度上限」，那时倍率不再封顶、一直涨下去。
 * 目标速度 = 原版鞘翅巡航 1.5 格/tick × 倍率。
 *
 * <p>每 tick 只补差额、不覆盖速度：转弯与俯冲仍然跟手，也不会与客户端预测打架。
 * 落地或收翅立刻清零，重新起飞从 1 倍重新爬。
 *
 * <p>只作用于**玩家**（饰品栏外模 佩戴）。女仆侧的飞行速度另有自己的那套，不在这里叠加。
 */
public final class DaYunFlight {

    /** 原版鞘翅巡航速度（格/tick）：维特鲁姆倍率的 1 倍基准。 */
    private static final double ELYTRA_CRUISE = 1.5D;
    /** 单 tick 最大补速：小了爬不起来，大了会一顿一顿。 */
    private static final double MAX_STEP = 0.08D;
    /** 本轮飞行已经飞了多少 tick（落地/收翅清零）。 */
    private static final Map<UUID, Integer> AIR_TICKS = new HashMap<>();

    private DaYunFlight() {
    }

    /** 由 {@link DaYunPlayerHook} 每 tick 对每个佩戴者在飞时调用一次。 */
    public static void tick(ServerPlayer player) {
        try {
            UUID id = player.m_20148_();
            if (!player.m_21255_() || player.m_20096_()
                    || !MaidSmartConfig.DAYUN_FLIGHT_SPEED.get()) {
                AIR_TICKS.remove(id);
                return;
            }
            int ticks = AIR_TICKS.getOrDefault(id, 0) + 1;
            AIR_TICKS.put(id, ticks);
            // 【R1248】取消上限时给一个够用的有限值（而不是 Infinity），避免把速度算成无穷大
            double cap = MaidSmartConfig.DAYUN_FLIGHT_SPEED_UNCAPPED.get() ? 1.0E6D : 3.0D;
            double mult = Math.min(cap, 1.0D + MaidSmartConfig.DAYUN_FLIGHT_SPEED_GAIN.get() * (ticks / 20.0D));
            double target = ELYTRA_CRUISE * mult;
            Vec3 motion = player.m_20184_();
            double cur = Math.sqrt(motion.m_7096_() * motion.m_7096_() + motion.m_7094_() * motion.m_7094_());
            if (cur >= target) {
                return; // 已经够快：不再补，交给原版阻力去收
            }
            Vec3 look = player.m_20252_(1.0F);
            double len = Math.sqrt(look.m_7096_() * look.m_7096_() + look.m_7094_() * look.m_7094_());
            if (len < 0.10D) {
                return; // 垂直俯冲 / 拉平那几拍没有水平分量，不硬塞
            }
            double step = Math.min(MAX_STEP, target - cur);
            double ux = look.m_7096_() / len;
            double uz = look.m_7094_() / len;
            player.m_20256_(new Vec3(motion.m_7096_() + ux * step, motion.m_7098_(), motion.m_7094_() + uz * step));
            // 玩家的速度由客户端权威，必须显式下发一次速度包，否则客户端会把这拍覆盖掉
            player.f_8906_.m_9829_(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("DaYunFlight", ignored);
            // 跑在 ServerTick 里：任何异常都不能抛穿
        }
    }
}
