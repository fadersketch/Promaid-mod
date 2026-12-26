package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.geckolayer.GeckoLayerMaidHeld;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.ILocationModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.util.RenderUtils;
import com.maidsmart.angel.AngelNativeSpells;
import com.maidsmart.angel.AngelSpellAnimations;
import com.maidsmart.angel.EntityBulletAngel;
import com.maidsmart.client.AngelAnimatable;
import com.maidsmart.combat.AngelWeaponEnchants;
import com.maidsmart.flight.MaidCombatAnimState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2068：女仆/天使待机持专武长矛、三叉戟时，武器底部悬空（高于手部/脚底）。
 * 在 TLM 的 GeckoLayerMaidHeld.renderArmWithItem 里复刻其定位与手持偏移，
 * 并在渲染前把矩阵世界 Y 下移（长矛 0.664 格、三叉戟 0.754 格）使底端贴地；攻击/使用物品时保持原姿势不干预。
 * 天使的 AngelHeldLayer 继承本类并调用 super，故两处共用本修正。
 */
@Mixin(GeckoLayerMaidHeld.class)
public abstract class GeckoHeldPolearmOffsetMixin {

    @Unique
    private static final float PROMAID_SPEAR_IDLE_DROP = 0.664F;
    @Unique
    private static final float PROMAID_TRIDENT_IDLE_DROP = 0.754F;

    @Shadow
    @Final
    private ItemInHandRenderer itemInHandRenderer;

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void promaid$renderIdlePolearmOffset(Mob entity, ItemStack stack, ILocationModel geoModel,
                                                 ItemDisplayContext displayContext, HumanoidArm arm,
                                                 PoseStack poseStack, MultiBufferSource bufferSource,
                                                 int light, CallbackInfo ci) {
        if (!AngelWeaponEnchants.isSpear(stack) && !AngelWeaponEnchants.isTrident(stack)) {
            return;
        }
        if (stack.m_41619_() || geoModel == null || entity.f_20911_ || entity.m_6117_()
                || !entity.m_20096_()) {
            return;
        }
        if (entity instanceof EntityBulletAngel angel
                && (AngelSpellAnimations.isActive(angel) || AngelNativeSpells.isCasting(angel))) {
            return;
        }
        // R2070：冲锋/空袭/骑乘冲锋沿用 TLM 原姿态与武器位置，不叠加待机贴地下移。
        if (entity instanceof EntityBulletAngel angel
                && AngelAnimatable.of(angel).chargingPoseActive()) {
            return;
        }
        if (entity instanceof EntityMaid maid
                && (MaidCombatAnimState.chargePoseRequested(maid)
                || MaidCombatAnimState.chargeRideActive(maid)
                || MaidCombatAnimState.airSpearFallActive(maid))) {
            return;
        }
        ci.cancel();
        boolean left = arm == HumanoidArm.LEFT;
        float rootScaleY = Math.abs(poseStack.m_85850_().m_252922_().m11());
        if (rootScaleY < 1.0E-4F) {
            rootScaleY = 1.0F;
        }
        poseStack.m_85836_();
        try {
            boolean hidden = RenderUtils.prepMatrixForLocator(poseStack,
                    left ? geoModel.leftHandBones() : geoModel.rightHandBones());
            if (!hidden) {
                promaid$renderOffset(entity, stack, displayContext, left, poseStack,
                        bufferSource, light, rootScaleY);
            }
            var extra = left ? geoModel.extraLeftHandBones() : geoModel.extraRightHandBones();
            for (var bones : extra) {
                poseStack.m_85836_();
                try {
                    boolean extraHidden = RenderUtils.prepMatrixForLocator(poseStack, bones);
                    if (!extraHidden) {
                        promaid$renderOffset(entity, stack, displayContext, left, poseStack,
                                bufferSource, light, rootScaleY);
                    }
                } finally {
                    poseStack.m_85849_();
                }
            }
        } finally {
            poseStack.m_85849_();
        }
    }

    @Unique
    private void promaid$renderOffset(Mob entity, ItemStack stack, ItemDisplayContext displayContext,
                                      boolean left, PoseStack poseStack, MultiBufferSource bufferSource,
                                      int light, float rootScaleY) {
        poseStack.m_85837_(0.0D, -0.0625D, -0.1D);
        poseStack.m_252781_(Axis.f_252529_.m_252977_(-90.0F));
        Matrix4f pose = poseStack.m_85850_().m_252922_();
        float drop = AngelWeaponEnchants.isTrident(stack)
                ? PROMAID_TRIDENT_IDLE_DROP : PROMAID_SPEAR_IDLE_DROP;
        pose.m31(pose.m31() - rootScaleY * drop);
        this.itemInHandRenderer.m_269530_(entity, stack, displayContext, left,
                poseStack, bufferSource, light);
    }
}
