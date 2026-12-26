package com.maidsmart.mixin;

import com.maidsmart.client.AngelSpearAnimations;
import com.maidsmart.combat.AngelSpearItem;
import com.maidsmart.combat.AngelTridentItem;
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
import net.minecraft.world.InteractionHand;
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

/** R2052：专武长矛第三人称手持物品的朝向与蓄力/戳刺位移；R2070：专武三叉戟蓄力朝向修正。 */
@Mixin(value = ItemInHandLayer.class)
public abstract class AngelSpearItemInHandLayerMixin<T extends LivingEntity, M extends EntityModel<T>>
        extends RenderLayer<T, M> {

    @Shadow
    @Final
    private ItemInHandRenderer itemInHandRenderer;

    public AngelSpearItemInHandLayerMixin(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void promaid$renderSpearArm(LivingEntity entity, ItemStack stack,
                                        ItemDisplayContext displayContext, HumanoidArm arm,
                                        PoseStack pose, MultiBufferSource buffer, int light,
                                        CallbackInfo ci) {
        boolean spear = stack.getItem() instanceof AngelSpearItem;
        boolean trident = stack.getItem() instanceof AngelTridentItem;
        if ((!spear && !trident) || stack.isEmpty()) {
            return;
        }
        if (trident) {
            if (entity.isUsingItem() && isUsedArm(entity, arm)) {
                pose.pushPose();
                ((ArmedModel) this.getParentModel()).translateToHand(arm, pose);
                pose.mulPose(Axis.XP.rotationDegrees(-90.0F));
                pose.mulPose(Axis.YP.rotationDegrees(180.0F));
                boolean left = arm == HumanoidArm.LEFT;
                pose.translate((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
                // R2070：原版 THROW_SPEAR 手臂姿态让蓄力三叉戟朝后，翻转 180° 指向前方。
                pose.mulPose(Axis.XP.rotationDegrees(180.0F));
                this.itemInHandRenderer.renderItem(entity, stack, displayContext, left, pose,
                        buffer, light);
                pose.popPose();
                ci.cancel();
            }
            return;
        }
        pose.pushPose();
        ((ArmedModel) this.getParentModel()).translateToHand(arm, pose);
        pose.mulPose(Axis.XP.rotationDegrees(-90.0F));
        pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        boolean left = arm == HumanoidArm.LEFT;
        pose.translate((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
        float attackTime = this.getParentModel().attackTime;
        if (attackTime > 0.0F && entity.getMainArm() == arm) {
            AngelSpearAnimations.thirdPersonAttackItem(attackTime, pose, entity);
        }
        float useTicks = (float) entity.getTicksUsingItem();
        if (useTicks != 0.0F && isUsedArm(entity, arm)) {
            AngelSpearAnimations.thirdPersonUseItem(attackTime, pose, useTicks, arm, stack,
                    entity, Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        }
        this.itemInHandRenderer.renderItem(entity, stack, displayContext, left, pose, buffer, light);
        pose.popPose();
        ci.cancel();
    }

    private static boolean isUsedArm(LivingEntity entity, HumanoidArm arm) {
        InteractionHand usedHand = entity.getUsedItemHand();
        HumanoidArm usedArm = usedHand == InteractionHand.MAIN_HAND
                ? entity.getMainArm() : entity.getMainArm().getOpposite();
        return usedArm == arm;
    }
}
