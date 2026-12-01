package com.maidsmart.angel;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * R1483：1.21.1 风暴粒子移植——注册 maid_smart:gust，贴图与动画照搬原版 gust_0..11。
 * 贴图在 assets/maid_smart/textures/particle，帧表在 assets/maid_smart/particles/gust.json。
 */
public final class AngelParticles {

    public static final DeferredRegister<ParticleType<?>> TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, "maid_smart");

    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> GUST =
            TYPES.register("gust", () -> new SimpleParticleType(false) {
            });

    private AngelParticles() {
    }

    public static void register(IEventBus bus) {
        TYPES.register(bus);
    }
}
