package com.maidsmart.client;

import com.maidsmart.angel.AngelLightningBolt;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LightningBoltRenderer;
import net.minecraft.world.entity.LightningBolt;

/** Custom channels only for the harmless angel bolt. */
public final class AngelLightningRenderer extends LightningBoltRenderer {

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
        var matrix = pose.m_85850_().m_252922_();
        var eye = new org.joml.Matrix4f(matrix).invert().transformPosition(new org.joml.Vector3f());
        double age = bolt.f_19797_ + partialTick;
        var paint = new AngelVfxPaint.Paint(buffers.m_6299_(AngelHymnLayer.type()),
                matrix, new AngelVfxPaint.V(eye.x, eye.y, eye.z), age / 20.0);
        AngelLegacySpellFx.lightning(paint, bolt.m_19879_(), age);
    }
}
