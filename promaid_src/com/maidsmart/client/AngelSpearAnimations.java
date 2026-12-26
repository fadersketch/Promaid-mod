package com.maidsmart.client;

import com.maidsmart.combat.AngelSpearItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * R2052：专武长矛的第一人称/第三人称动画算式。
 *
 * <p>与长矛的蓄力阶段（延迟/击落/击退/伤害）共用同一组时间节点，
 * 因此动作变化与 {@link AngelSpearItem} 的蓄力窗口对齐。
 */
public final class AngelSpearAnimations {

    public static int spearHitTicks;

    private AngelSpearAnimations() {
    }

    public static float progress(float value, float start, float end) {
        return Mth.m_14036_(Mth.m_184655_(value, start, end), 0.0F, 1.0F);
    }

    public static void firstPersonAttack(float anim, PoseStack pose, int direction, HumanoidArm arm) {
        float windUp = easeInOutSine(progress(anim, 0.0F, 0.05F));
        float thrust = easeOutBack(progress(anim, 0.05F, 0.3F));
        float recover = easeInOutExpo(progress(anim, 0.4F, 1.2F));
        pose.m_252880_(direction * 0.1F * (windUp - thrust),
                -0.075F * (windUp - recover), 0.65F * (windUp - thrust));
        pose.m_252781_(Axis.f_252529_.m_252977_(-70.0F * (windUp - recover)));
        pose.m_85837_(0.0D, 0.0D, -0.25D * (double) (recover - thrust));
    }

    public static void firstPersonUse(float anim, PoseStack pose, float usedTicks,
                                      HumanoidArm arm, ItemStack stack) {
        Item item = stack.m_41720_();
        if (!(item instanceof AngelSpearItem spear)) {
            return;
        }
        UseParams params = UseParams.compute(spear, usedTicks);
        int direction = arm == HumanoidArm.RIGHT ? 1 : -1;
        pose.m_85837_(
                direction * (params.raiseProgress() * 0.15F
                        + params.raiseProgressEnd() * -0.05F
                        + params.swayProgress() * -0.1F
                        + params.swayScaleSlow() * 0.005F),
                params.raiseProgress() * -0.075F
                        + params.raiseProgressMiddle() * 0.075F
                        + params.swayScaleFast() * 0.01F,
                params.raiseProgressStart() * 0.05D
                        + params.raiseProgressEnd() * -0.05D
                        + params.swayScaleSlow() * 0.005D);
        pose.m_272245_(Axis.f_252529_.m_252977_(
                        -65.0F * easeInOutBack(params.raiseProgress())
                                - 35.0F * params.lowerProgress()
                                + 100.0F * params.raiseBackProgress()
                                - 0.5F * params.swayScaleFast()),
                0.0F, 0.1F, 0.0F);
        pose.m_272245_(Axis.f_252392_.m_252977_(
                        direction * (-90.0F * progress(params.raiseProgress(), 0.5F, 0.55F)
                                + 90.0F * params.swayProgress()
                                + 2.0F * params.swayScaleSlow())),
                direction * 0.15F, 0.0F, 0.0F);
        pose.m_252880_(0.0F, -hitFeedbackAmount(anim), 0.0F);
    }

    public static void thirdPersonAttackItem(float attackTime, PoseStack pose, LivingEntity entity) {
        if (attackTime <= 0.0F) {
            return;
        }
        float forward = 0.0F;
        Item item = entity.m_21205_().m_41720_();
        if (item instanceof AngelSpearItem spear) {
            forward = spear.getForwardMovement();
        }
        float windUp = easeInQuad(progress(attackTime, 0.05F, 0.2F));
        float recover = easeInOutExpo(progress(attackTime, 0.4F, 1.0F));
        pose.m_272245_(Axis.f_252495_.m_252977_(70.0F * (windUp - recover)),
                0.0F, -0.125F, 0.125F);
        pose.m_252880_(0.0F, forward * (windUp - recover), 0.0F);
    }

    public static void thirdPersonUseItem(float attackTime, PoseStack pose, float timeHeld,
                                          HumanoidArm arm, ItemStack stack,
                                          LivingEntity entity, float partialTick) {
        Item item = stack.m_41720_();
        if (!(item instanceof AngelSpearItem spear)) {
            return;
        }
        if (timeHeld == 0.0F) {
            return;
        }
        float attackWindUp = easeInQuad(progress(entity.m_21324_(partialTick), 0.05F, 0.2F));
        float attackRecover = easeInOutExpo(progress(entity.m_21324_(partialTick), 0.4F, 1.0F));
        UseParams params = UseParams.compute(spear, timeHeld);
        int direction = arm == HumanoidArm.RIGHT ? 1 : -1;
        float raise = 1.0F - easeOutBack(1.0F - params.raiseProgress());
        float hit = hitFeedbackAmount((float) spearHitTicks + partialTick);
        pose.m_85837_(0.0D, (double) (-hit) * 0.4D,
                (double) (-spear.getForwardMovement() * (raise - params.raiseBackProgress()) + hit));
        pose.m_272245_(Axis.f_252495_.m_252977_(
                        70.0F * (params.raiseProgress() - params.raiseBackProgress())
                                - 40.0F * (attackWindUp - attackRecover)),
                0.0F, -0.03125F, 0.125F);
        pose.m_272245_(Axis.f_252436_.m_252977_(
                        (float) (direction * 90) * (params.raiseProgress() - params.swayProgress()
                                + 3.0F * attackRecover + attackWindUp)),
                0.0F, 0.0F, 0.125F);
    }

    public static <T extends HumanoidModel<?>> void thirdPersonAttackHand(
            HumanoidModel<?> model, ModelPart arm, LivingEntity entity) {
        float attack = entity.m_21324_(Minecraft.m_91087_().m_91296_());
        HumanoidArm swingArm = entity.f_20912_ == InteractionHand.MAIN_HAND
                ? entity.m_5737_() : entity.m_5737_().m_20828_();
        model.f_102811_.f_104204_ -= model.f_102810_.f_104204_;
        model.f_102812_.f_104204_ -= model.f_102810_.f_104204_;
        model.f_102812_.f_104203_ -= model.f_102810_.f_104204_;
        float windUp = easeInOutSine(progress(attack, 0.0F, 0.05F));
        float thrust = easeInQuad(progress(attack, 0.05F, 0.2F));
        float recover = easeInOutExpo(progress(attack, 0.4F, 1.0F));
        arm.f_104203_ += (90.0F * windUp - 120.0F * thrust + 30.0F * recover)
                * ((float) Math.PI / 180.0F);
    }

    public static <T extends HumanoidModel<?>> void thirdPersonHandUse(
            ModelPart arm, ModelPart head, boolean isMainArm, ItemStack stack,
            T model, LivingEntity entity) {
        int direction = isMainArm ? 1 : -1;
        float headYawDeg = 57.295776F * head.f_104204_;
        if ((headYawDeg %= 360.0F) > 180.0F) {
            headYawDeg -= 360.0F;
        } else if (headYawDeg < -180.0F) {
            headYawDeg += 360.0F;
        }
        float headYawRad = headYawDeg * ((float) Math.PI / 180.0F);
        arm.f_104204_ = -0.1F * (float) direction + headYawRad;
        arm.f_104203_ = -1.5707964F + head.f_104203_ + 0.8F;
        if (entity.m_21255_() || model.f_102818_ > 0.0F) {
            arm.f_104203_ -= 0.9599311F;
        }
        arm.f_104204_ = (float) Math.PI / 180.0F
                * Mth.m_14036_(57.295776F * arm.f_104204_, -60.0F, 60.0F);
        arm.f_104203_ = (float) Math.PI / 180.0F
                * Mth.m_14036_(57.295776F * arm.f_104203_, -120.0F, 30.0F);
        Item item;
        if (entity.m_21252_() > 0
                && (!entity.m_6117_() || entity.m_7655_() == (isMainArm
                ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND))
                && (item = stack.m_41720_()) instanceof AngelSpearItem spear) {
            UseParams params = UseParams.compute(spear, entity.m_21252_());
            arm.f_104204_ += (float) (-direction) * params.swayScaleFast()
                    * ((float) Math.PI / 180.0F) * params.swayIntensity();
            arm.f_104205_ += (float) (-direction) * params.swayScaleSlow()
                    * ((float) Math.PI / 180.0F) * params.swayIntensity() * 0.5F;
            arm.f_104203_ += (float) Math.PI / 180.0F
                    * (-40.0F * params.raiseProgressStart()
                    + 30.0F * params.raiseProgressMiddle()
                    - 20.0F * params.raiseProgressEnd()
                    + 20.0F * params.lowerProgress()
                    + 10.0F * params.raiseBackProgress()
                    + 0.6F * params.swayScaleSlow() * params.swayIntensity());
        }
    }

    public static void tickHitFeedback() {
        if (spearHitTicks > 0) {
            --spearHitTicks;
        }
    }

    public static void triggerHitFeedback() {
        spearHitTicks = 10;
    }

    private static float easeInOutSine(float t) {
        return -(Mth.m_14089_((float) ((float) Math.PI * t)) - 1.0F) / 2.0F;
    }

    private static float easeOutBack(float t) {
        float c1 = 1.70158F;
        float c3 = c1 + 1.0F;
        return (float) (1.0D + (double) c3 * Math.pow(t - 1.0F, 3.0)
                + (double) c1 * Math.pow(t - 1.0F, 2.0));
    }

    private static float easeInOutExpo(float t) {
        return t == 0.0F ? 0.0F : (t == 1.0F ? 1.0F
                : (t < 0.5F ? (float) Math.pow(2.0D, 20.0F * t - 10.0D) / 2.0F
                : (2.0F - (float) Math.pow(2.0D, -20.0F * t + 10.0D)) / 2.0F));
    }

    private static float easeInOutBack(float t) {
        float c1 = 1.70158F;
        float c2 = c1 * 1.525F;
        return t < 0.5F
                ? (float) (Math.pow(2.0F * t, 2.0D)
                * (double) ((c2 + 1.0F) * 2.0F * t - c2)) / 2.0F
                : (float) ((Math.pow(2.0F * t - 2.0F, 2.0D)
                * (double) ((c2 + 1.0F) * (t * 2.0F - 2.0F) + c2) + 2.0D) / 2.0D);
    }

    private static float easeOutQuart(float t) {
        return (float) (1.0D - Math.pow(1.0F - t, 4.0D));
    }

    private static float easeOutCubic(float t) {
        return 1.0F - (float) Math.pow(1.0F - t, 3.0D);
    }

    private static float easeInOutElastic(float t) {
        if (t == 0.0F || t == 1.0F) {
            return t;
        }
        float c5 = 1.3962635F;
        return t < 0.5F
                ? -((float) (Math.pow(2.0D, 20.0F * t - 10.0D)
                * Math.sin(((double) (20.0F * t) - 11.125D) * (double) c5))) / 2.0F
                : (float) (Math.pow(2.0D, -20.0F * t + 10.0D)
                * Math.sin(((double) (20.0F * t) - 11.125D) * (double) c5)) / 2.0F + 1.0F;
    }

    private static float easeOutCirc(float t) {
        return (float) Math.sqrt(1.0D - Math.pow(t - 1.0F, 2.0D));
    }

    private static float easeInCirc(float t) {
        return 1.0F - (float) Math.sqrt(1.0D - Math.pow(t, 2.0D));
    }

    private static float easeInQuad(float t) {
        return t * t;
    }

    private static float hitFeedbackAmount(float f) {
        return 0.4F * (easeOutQuart(progress(f, 1.0F, 3.0F))
                - easeInOutSine(progress(f, 3.0F, 10.0F)));
    }

    public record UseParams(float raiseProgress, float raiseProgressStart,
                            float raiseProgressMiddle, float raiseProgressEnd,
                            float swayProgress, float lowerProgress,
                            float raiseBackProgress, float swayIntensity,
                            float swayScaleSlow, float swayScaleFast) {

        public static UseParams compute(AngelSpearItem spear, float usedTicks) {
            int delayTicks = spear.getDelayTicks();
            float raise = progress(usedTicks, 0.0F, delayTicks > 0 ? (float) delayTicks : 1.0F);
            float raiseStart = progress(raise, 0.0F, 0.5F);
            float raiseMiddle = progress(raise, 0.5F, 0.8F);
            float raiseEnd = progress(raise, 0.8F, 1.0F);
            // R2054：架矛可无限保持，不再按 183 拍窗口放下/抬起；只保留轻微持矛摆动。
            float sway = raise;
            float lower = 0.0F;
            float raiseBack = 0.0F;
            float swayIntensity = 2.0F * easeOutCirc(sway);
            float swaySlow = Mth.m_14031_((float) (usedTicks * 19.0F * ((float) Math.PI / 180.0F)))
                    * swayIntensity;
            float swayFast = Mth.m_14031_((float) (usedTicks * 30.0F * ((float) Math.PI / 180.0F)))
                    * swayIntensity;
            return new UseParams(raise, raiseStart, raiseMiddle, raiseEnd, sway, lower,
                    raiseBack, swayIntensity, swaySlow, swayFast);
        }
    }
}
