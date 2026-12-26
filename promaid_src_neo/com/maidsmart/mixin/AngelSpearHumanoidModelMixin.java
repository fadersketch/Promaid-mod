package com.maidsmart.mixin;

import com.maidsmart.client.AngelSpearAnimations;
import com.maidsmart.combat.AngelSpearItem;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R2052：专武长矛第三人称手臂动作（蓄力/戳刺）。 */
@Mixin(value = HumanoidModel.class)
public abstract class AngelSpearHumanoidModelMixin<T extends LivingEntity> {

    @Shadow
    @Final
    public ModelPart rightArm;

    @Shadow
    @Final
    public ModelPart leftArm;

    @Shadow
    @Final
    public ModelPart head;

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void promaid$setupSpearAnim(LivingEntity entity, float limbSwing, float limbSwingAmount,
                                        float ageInTicks, float netHeadYaw, float headPitch,
                                        CallbackInfo ci) {
        ItemStack mainHand = entity.getMainHandItem();
        ItemStack offHand = entity.getOffhandItem();
        boolean mainIsSpear = mainHand.getItem() instanceof AngelSpearItem;
        boolean offIsSpear = offHand.getItem() instanceof AngelSpearItem;
        if (!mainIsSpear && !offIsSpear) {
            return;
        }
        HumanoidArm mainArm = entity.getMainArm();
        float attackAnim = entity.attackAnim;
        if (attackAnim > 0.0F && isSpearInHand(entity, entity.swingingArm)) {
            HumanoidArm attackArm = entity.swingingArm == InteractionHand.MAIN_HAND
                    ? mainArm : mainArm.getOpposite();
            ModelPart arm = getArm((HumanoidModel<?>) (Object) this, attackArm);
            AngelSpearAnimations.thirdPersonAttackHand(
                    (HumanoidModel<?>) (Object) this, arm, entity);
        }
        float useTicks = (float) entity.getTicksUsingItem();
        if (useTicks > 0.0F) {
            if (mainIsSpear) {
                ModelPart arm = getArm((HumanoidModel<?>) (Object) this, mainArm);
                AngelSpearAnimations.thirdPersonHandUse(arm, this.head,
                        mainArm == HumanoidArm.RIGHT, mainHand,
                        (HumanoidModel<?>) (Object) this, entity);
            }
            if (offIsSpear) {
                HumanoidArm offArm = mainArm.getOpposite();
                ModelPart arm = getArm((HumanoidModel<?>) (Object) this, offArm);
                AngelSpearAnimations.thirdPersonHandUse(arm, this.head,
                        offArm == HumanoidArm.RIGHT, offHand,
                        (HumanoidModel<?>) (Object) this, entity);
            }
        }
    }

    private static boolean isSpearInHand(LivingEntity entity, InteractionHand hand) {
        return entity.getItemInHand(hand).getItem() instanceof AngelSpearItem;
    }

    private static ModelPart getArm(HumanoidModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? model.leftArm : model.rightArm;
    }
}
