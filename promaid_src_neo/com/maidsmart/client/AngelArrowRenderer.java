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
            ResourceLocation.fromNamespaceAndPath("maid_smart", "textures/item/angel_arrow.png");
    private static final ItemStack MODEL_STACK = new ItemStack(ProMaidMod.ANGEL_ARROW.get());

    public AngelArrowRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(AngelArrowEntity entity) {
        return TEXTURE;
    }

    @Override
    public void render(AngelArrowEntity entity, float yaw, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int light) {
        pose.pushPose();
        try {
            pose.mulPose(Axis.YP.rotationDegrees(
                    Mth.lerp(partialTick, entity.yRotO, entity.getYRot()) - 90.0F));
            pose.mulPose(Axis.ZP.rotationDegrees(
                    Mth.lerp(partialTick, entity.xRotO, entity.getXRot())));
            float shake = (float) entity.shakeTime - partialTick;
            if (shake > 0.0F) {
                pose.mulPose(Axis.ZP.rotationDegrees(
                        -Mth.sin(shake * 3.0F) * shake));
            }
            // 模型沿 +Y 朝上，绕 Z 逆时针转 90° 后箭头指向实体前方。
            pose.mulPose(Axis.ZP.rotationDegrees(-90.0F));
            Minecraft.getInstance().getItemRenderer().renderStatic(MODEL_STACK,
                    ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY,
                    pose, buffer, entity.level(), 0);
        } finally {
            pose.popPose();
        }
        super.render(entity, yaw, partialTick, pose, buffer, light);
    }
}
