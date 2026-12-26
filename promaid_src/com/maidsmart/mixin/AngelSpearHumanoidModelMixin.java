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
    public ModelPart f_102811_;

    @Shadow
    @Final
    public ModelPart f_102812_;

    @Shadow
    @Final
    public ModelPart f_102808_;

    @Inject(method = "m_6973_(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void promaid$setupSpearAnim(LivingEntity entity, float limbSwing, float limbSwingAmount,
                                        float ageInTicks, float netHeadYaw, float headPitch,
                                        CallbackInfo ci) {
        ItemStack mainHand = entity.m_21205_();
        ItemStack offHand = entity.m_21206_();
        boolean mainIsSpear = mainHand.m_41720_() instanceof AngelSpearItem;
        boolean offIsSpear = offHand.m_41720_() instanceof AngelSpearItem;
        if (!mainIsSpear && !offIsSpear) {
            return;
        }
        HumanoidArm mainArm = entity.m_5737_();
        float attackAnim = entity.f_20921_;
        if (attackAnim > 0.0F && isSpearInHand(entity, entity.f_20912_)) {
            HumanoidArm attackArm = entity.f_20912_ == InteractionHand.MAIN_HAND
                    ? mainArm : mainArm.m_20828_();
            ModelPart arm = getArm((HumanoidModel<?>) (Object) this, attackArm);
            AngelSpearAnimations.thirdPersonAttackHand(
                    (HumanoidModel<?>) (Object) this, arm, entity);
        }
        float useTicks = (float) entity.m_21252_();
        if (useTicks > 0.0F) {
            if (mainIsSpear) {
                ModelPart arm = getArm((HumanoidModel<?>) (Object) this, mainArm);
                AngelSpearAnimations.thirdPersonHandUse(arm, this.f_102808_,
                        mainArm == HumanoidArm.RIGHT, mainHand,
                        (HumanoidModel<?>) (Object) this, entity);
            }
            if (offIsSpear) {
                HumanoidArm offArm = mainArm.m_20828_();
                ModelPart arm = getArm((HumanoidModel<?>) (Object) this, offArm);
                AngelSpearAnimations.thirdPersonHandUse(arm, this.f_102808_,
                        offArm == HumanoidArm.RIGHT, offHand,
                        (HumanoidModel<?>) (Object) this, entity);
            }
        }
    }

    private static boolean isSpearInHand(LivingEntity entity, InteractionHand hand) {
        return entity.m_21120_(hand).m_41720_() instanceof AngelSpearItem;
    }

    private static ModelPart getArm(HumanoidModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? model.f_102812_ : model.f_102811_;
    }
}
