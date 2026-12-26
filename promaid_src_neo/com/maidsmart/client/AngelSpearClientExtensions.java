package com.maidsmart.client;

import com.maidsmart.combat.AngelSpearItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/** R2052：专武长矛的客户端第一人称手持/蓄力/挥击动作。 */
public final class AngelSpearClientExtensions implements IClientItemExtensions {

    @Override
    public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm,
                                           ItemStack itemInHand, float partialTick,
                                           float equipProcess, float swingProcess) {
        if (!(itemInHand.getItem() instanceof AngelSpearItem)) {
            return false;
        }
        int direction = arm == HumanoidArm.RIGHT ? 1 : -1;
        float modeProgress = AngelBowModeClient.progress(player, partialTick);
        if (modeProgress >= 0.0F) {
            // R2065：与弓相同的切换模式翻转动画（不再播成攻击动作）。
            pose.translate(direction * 0.56F, -0.52F + equipProcess * -0.6F, -0.72F);
            float arc = Mth.sin(modeProgress * (float) Math.PI);
            pose.translate(direction * 0.06F * arc, 0.12F * arc, -0.08F * arc);
            pose.mulPose(Axis.XP.rotationDegrees(-24.0F * arc));
            pose.mulPose(Axis.YP.rotationDegrees(direction * 42.0F * arc));
            pose.mulPose(Axis.ZP.rotationDegrees(direction * -26.0F * arc));
            return true;
        }
        if (player.isUsingItem() && player.getUseItem() == itemInHand) {
            applyItemArmTransform(pose, arm, 0.0F);
            // R2054：用已使用拍数而不是“总时长 - 剩余”计算，避免无限时长的大整数在 float 中丢精度。
            float usedTicks = (float) player.getTicksUsingItem() + partialTick - 1.0F;
            if (usedTicks < 0.0F) {
                usedTicks = 0.0F;
            }
            AngelSpearAnimations.firstPersonUse(
                    (float) AngelSpearAnimations.spearHitTicks + partialTick,
                    pose, usedTicks, arm, itemInHand);
            return true;
        }
        if (swingProcess > 0.0F) {
            applyItemArmTransform(pose, arm, 0.0F);
            AngelSpearAnimations.firstPersonAttack(swingProcess, pose, direction, arm);
            return true;
        }
        applyItemArmTransform(pose, arm, equipProcess);
        return true;
    }

    private static void applyItemArmTransform(PoseStack pose, HumanoidArm arm, float equipProcess) {
        int direction = arm == HumanoidArm.RIGHT ? 1 : -1;
        pose.translate(direction * 0.56F, -0.52F + equipProcess * -0.6F, -0.72F);
    }
}
