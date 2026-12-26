package com.maidsmart.client;

import com.maidsmart.combat.AngelWeaponEnchants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

/**
 * R2053：专武弓第一人称切换模式动画。
 *
 * <p>只在切换动画窗口内接管手持变换；其余时间返回 false，保留原版弓的
 * 拉弓、蓄力和松手渲染。
 */
public final class AngelBowClientExtensions implements IClientItemExtensions {

    @Override
    public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm,
                                           ItemStack itemInHand, float partialTick,
                                           float equipProcess, float swingProcess) {
                if (!AngelWeaponEnchants.isAngelWeapon(itemInHand)) {
            return false;
        }
        if (player.m_6117_()) {
            return false;
        }
        float progress = AngelBowModeClient.progress(player, partialTick);
        if (progress < 0.0F) {
            return false;
        }
        int direction = arm == HumanoidArm.RIGHT ? 1 : -1;
        // 原版空手/物品基础持握位置。
        pose.m_252880_(direction * 0.56F, -0.52F + equipProcess * -0.6F, -0.72F);
        // 抬弓 + 轻翻：0 -> 1 -> 0 的平滑弧线。
        float arc = Mth.m_14031_(progress * (float) Math.PI);
        pose.m_252880_(direction * 0.06F * arc, 0.12F * arc, -0.08F * arc);
        pose.m_252781_(Axis.f_252529_.m_252977_(-24.0F * arc));
        pose.m_252781_(Axis.f_252436_.m_252977_(direction * 42.0F * arc));
        pose.m_252781_(Axis.f_252403_.m_252977_(direction * -26.0F * arc));
        return true;
    }
}
