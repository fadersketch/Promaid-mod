package com.maidsmart.mixin;

import com.maidsmart.combat.AngelWeaponEnchants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** R2079：仅保留专武满亮基础渲染；光雾已删除，特殊模式由附魔光泽提示。 */
@Mixin(ItemRenderer.class)
public abstract class AngelBowGlowItemRendererMixin {

    @Inject(method = "m_115162_", at = @At("HEAD"), cancellable = true)
    private void promaid$renderWeaponGlow(PoseStack poseStack, VertexConsumer consumer,
                                          List<BakedQuad> quads, ItemStack stack,
                                          int light, int overlay, CallbackInfo ci) {
        if (!AngelWeaponEnchants.isAngelWeapon(stack)) {
            return;
        }
        // R2063：专武自身发光——渲染时强制满亮，夜间/洞穴不受环境亮度影响。
        if (!stack.m_41619_()) {
            PoseStack.Pose pose = poseStack.m_85850_();
            for (BakedQuad quad : quads) {
                consumer.putBulkData(pose, quad, 1.0F, 1.0F, 1.0F, 1.0F,
                        0xF000F0, overlay, true);
            }
        }
        ci.cancel();
    }
}
