package com.maidsmart.client;

import com.maidsmart.ProMaidMod;
import com.maidsmart.angel.AngelArrowEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** R2052：自定义天使箭矢渲染——复用隐藏物品模型与 bbmodel 转换出的几何。 */
public final class AngelArrowRenderer extends EntityRenderer<AngelArrowEntity> {

    private static final ResourceLocation TEXTURE =
            new ResourceLocation("maid_smart", "textures/item/angel_arrow.png");
    private static final ItemStack MODEL_STACK = new ItemStack(ProMaidMod.ANGEL_ARROW.get());

    public AngelArrowRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation m_5478_(AngelArrowEntity entity) {
        return TEXTURE;
    }

    @Override
    public void m_7392_(AngelArrowEntity entity, float yaw, float partialTick, PoseStack pose,
                        MultiBufferSource buffer, int light) {
        pose.m_85836_();
        try {
            pose.m_252781_(Axis.f_252436_.m_252977_(
                    Mth.m_14179_(partialTick, entity.f_19859_, entity.m_146908_()) - 90.0F));
            pose.m_252781_(Axis.f_252403_.m_252977_(
                    Mth.m_14179_(partialTick, entity.f_19860_, entity.m_146909_())));
            float shake = (float) entity.f_36706_ - partialTick;
            if (shake > 0.0F) {
                pose.m_252781_(Axis.f_252403_.m_252977_(
                        -Mth.m_14031_(shake * 3.0F) * shake));
            }
            // 模型沿 +Y 朝上，绕 Z 逆时针转 90° 后箭头指向实体前方。
            pose.m_252781_(Axis.f_252403_.m_252977_(-90.0F));
            Minecraft.m_91087_().m_91291_().m_269128_(MODEL_STACK,
                    ItemDisplayContext.NONE, light, OverlayTexture.f_118083_,
                    pose, buffer, entity.m_9236_(), 0);
        } finally {
            pose.m_85849_();
        }
        super.m_7392_(entity, yaw, partialTick, pose, buffer, light);
    }
}
