package com.maidsmart.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

/**
 * R1483：1.21.1 ParticleUtils.spawnSmashAttackParticles 的 1:1 移植——
 * 中心 250 粒 + 半径 3.5 的尘环 500 粒，贴图取落点方块本身（DUST_PILLAR 在 1.20.1 叫 BLOCK）。
 * 由 SmashImpactMixin 在客户端收到 levelEvent 2013/data 750 时调用，服务端只发一个事件包。
 */
public final class AngelSmashFx {
    private AngelSmashFx() {
    }

    public static void smash(ClientLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        BlockState state = level.m_8055_(pos);
        if (state.m_60795_()) {
            pos = pos.m_7495_();
            state = level.m_8055_(pos);
        }
        if (state.m_60795_()) {
            return;
        }
        BlockParticleOption dust = new BlockParticleOption(ParticleTypes.f_123794_, state);
        RandomSource random = level.m_213780_();
        double cx = pos.m_123341_() + 0.5D;
        double cy = pos.m_123342_() + 1.0D;
        double cz = pos.m_123343_() + 0.5D;
        for (int i = 0; i < 250; i++) {
            level.m_7106_(dust, cx + random.m_188583_() / 2.0D, cy,
                    cz + random.m_188583_() / 2.0D,
                    random.m_188583_() * 0.2D, random.m_188583_() * 0.2D,
                    random.m_188583_() * 0.2D);
        }
        for (int j = 0; j < 500; j++) {
            level.m_7106_(dust, cx + 3.5D * Math.cos(j) + random.m_188583_() / 2.0D, cy,
                    cz + 3.5D * Math.sin(j) + random.m_188583_() / 2.0D,
                    random.m_188583_() * 0.05D, random.m_188583_() * 0.05D,
                    random.m_188583_() * 0.05D);
        }
    }
}
