package com.maidsmart.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/**
 * R1483：1.21.1 GustParticle 的 1:1 移植（贴图 gust_0..11、12~15 拍动画、满亮）。
 * 只给重锤风暴弹起用，不替换原版任何粒子。
 */
public class AngelGustParticle extends TextureSheetParticle {
    private final SpriteSet sprites;

    protected AngelGustParticle(ClientLevel level, double x, double y, double z, SpriteSet sprites) {
        super(level, x, y, z);
        this.sprites = sprites;
        this.m_108339_(sprites);
        this.f_107225_ = 12 + this.f_107223_.m_188503_(4);
        this.f_107663_ = 1.0F;
        this.m_107250_(1.0F, 1.0F);
    }

    @Override
    public ParticleRenderType m_7556_() {
        return ParticleRenderType.f_107432_;
    }

    @Override
    public int m_6355_(float partialTick) {
        return 0xF000F0;
    }

    @Override
    public void m_5989_() {
        if (this.f_107224_++ >= this.f_107225_) {
            this.m_107274_();
        } else {
            this.m_108339_(this.sprites);
        }
    }

    /** 帧表注册入口（RegisterParticleProvidersEvent#registerSpriteSet）。 */
    public static class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle m_6966_(SimpleParticleType type, ClientLevel level, double x, double y,
                                double z, double dx, double dy, double dz) {
            return new AngelGustParticle(level, x, y, z, this.sprites);
        }
    }
}
