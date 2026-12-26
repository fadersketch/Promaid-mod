package com.maidsmart.mixin;

import com.maidsmart.client.AngelBowModeClient;
import com.maidsmart.combat.AngelWeaponEnchants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R2053：专武弓第三人称切换模式时的抬弓翻转动画。 */
@Mixin(value = ItemInHandLayer.class)
public abstract class AngelBowModeItemInHandLayerMixin<T extends LivingEntity, M extends EntityModel<T>>
        extends RenderLayer<T, M> {

    @Shadow
    @Final
    private ItemInHandRenderer itemInHandRenderer;

    public AngelBowModeItemInHandLayerMixin(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void promaid$renderBowSwitchAnim(LivingEntity entity, ItemStack stack,
                                              ItemDisplayContext displayContext, HumanoidArm arm,
                                              PoseStack pose, MultiBufferSource buffer, int light,
                                              CallbackInfo ci) {
                if (!AngelWeaponEnchants.isAngelWeapon(stack)) {
            return;
        }
        float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        float progress = AngelBowModeClient.progress(entity, partialTick);
        if (progress < 0.0F) {
            return;
        }
        pose.pushPose();
        ((ArmedModel) this.getParentModel()).translateToHand(arm, pose);
        pose.mulPose(Axis.XP.rotationDegrees(-90.0F));
        pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        boolean left = arm == HumanoidArm.LEFT;
        pose.translate((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
        float arc = Mth.sin(progress * (float) Math.PI);
        int direction = left ? -1 : 1;
        pose.translate(0.0F, 0.10F * arc, 0.0F);
        pose.mulPose(Axis.XP.rotationDegrees(-18.0F * arc));
        pose.mulPose(Axis.YP.rotationDegrees(direction * 38.0F * arc));
        pose.mulPose(Axis.ZP.rotationDegrees(direction * -24.0F * arc));
        this.itemInHandRenderer.renderItem(entity, stack, displayContext, left, pose, buffer, light);
        pose.popPose();
        ci.cancel();
    }
}
