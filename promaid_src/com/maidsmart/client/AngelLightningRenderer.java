package com.maidsmart.client;

import com.maidsmart.angel.AngelLightningBolt;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LightningBoltRenderer;
import net.minecraft.world.entity.LightningBolt;

/**
 * R1455/R1461：原版折线闪电渲染——完全复用 {@link LightningBoltRenderer}，
 * 顶点色当前乘 1/1/1（原版白）。R1461 取消染金，与 1.21.1 观感统一；
 * 保留顶点色包装是为了以后要调色时只改 TINT_*，不会出现缓冲延迟颜色泄漏。
 */
public final class AngelLightningRenderer extends LightningBoltRenderer {

    private static final float TINT_R = 1.00F;
    private static final float TINT_G = 1.00F;
    private static final float TINT_B = 1.00F;

    public AngelLightningRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void m_7392_(LightningBolt bolt, float yaw, float partialTick, PoseStack pose,
                        MultiBufferSource buffers, int packedLight) {
        if (!(bolt instanceof AngelLightningBolt)) {
            super.m_7392_(bolt, yaw, partialTick, pose, buffers, packedLight);
            return;
        }
        super.m_7392_(bolt, yaw, partialTick, pose,
                type -> new TintVertexConsumer(buffers.m_6299_(type)), packedLight);
    }

    /** 只改颜色的顶点消费者：位置/UV/法线/光照原样转发。 */
    private static final class TintVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;

        private TintVertexConsumer(VertexConsumer delegate) {
            this.delegate = delegate;
        }

        @Override
        public VertexConsumer m_5483_(double x, double y, double z) {
            this.delegate.m_5483_(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer m_6122_(int r, int g, int b, int a) {
            this.delegate.m_6122_((int) (r * TINT_R), (int) (g * TINT_G), (int) (b * TINT_B), a);
            return this;
        }

        @Override
        public VertexConsumer m_85950_(float r, float g, float b, float a) {
            this.delegate.m_85950_(r * TINT_R, g * TINT_G, b * TINT_B, a);
            return this;
        }

        @Override
        public VertexConsumer m_7421_(float u, float v) {
            this.delegate.m_7421_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_7122_(int u, int v) {
            this.delegate.m_7122_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_7120_(int u, int v) {
            this.delegate.m_7120_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_5601_(float x, float y, float z) {
            this.delegate.m_5601_(x, y, z);
            return this;
        }

        @Override
        public void m_5752_() {
            this.delegate.m_5752_();
        }

        @Override
        public void m_7404_(int r, int g, int b, int a) {
            this.delegate.m_7404_(r, g, b, a);
        }

        @Override
        public void m_141991_() {
            this.delegate.m_141991_();
        }
    }
}
