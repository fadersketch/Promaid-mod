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
    private ItemInHandRenderer f_234844_;

    public AngelBowModeItemInHandLayerMixin(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Inject(method = "m_117184_", at = @At("HEAD"), cancellable = true)
    private void promaid$renderBowSwitchAnim(LivingEntity entity, ItemStack stack,
                                              ItemDisplayContext displayContext, HumanoidArm arm,
                                              PoseStack pose, MultiBufferSource buffer, int light,
                                              CallbackInfo ci) {
                if (!AngelWeaponEnchants.isAngelWeapon(stack)) {
            return;
        }
        float partialTick = Minecraft.m_91087_().m_91296_();
        float progress = AngelBowModeClient.progress(entity, partialTick);
        if (progress < 0.0F) {
            return;
        }
        pose.m_85836_();
        ((ArmedModel) this.m_117386_()).m_6002_(arm, pose);
        pose.m_252781_(Axis.f_252529_.m_252977_(-90.0F));
        pose.m_252781_(Axis.f_252436_.m_252977_(180.0F));
        boolean left = arm == HumanoidArm.LEFT;
        pose.m_252880_((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
        float arc = Mth.m_14031_(progress * (float) Math.PI);
        int direction = left ? -1 : 1;
        pose.m_252880_(0.0F, 0.10F * arc, 0.0F);
        pose.m_252781_(Axis.f_252529_.m_252977_(-18.0F * arc));
        pose.m_252781_(Axis.f_252436_.m_252977_(direction * 38.0F * arc));
        pose.m_252781_(Axis.f_252403_.m_252977_(direction * -24.0F * arc));
        this.f_234844_.m_269530_(entity, stack, displayContext, left, pose, buffer, light);
        pose.m_85849_();
        ci.cancel();
    }
}
