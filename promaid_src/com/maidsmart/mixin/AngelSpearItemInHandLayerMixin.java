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
    private ItemInHandRenderer f_234844_;

    public AngelSpearItemInHandLayerMixin(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Inject(method = "m_117184_", at = @At("HEAD"), cancellable = true)
    private void promaid$renderSpearArm(LivingEntity entity, ItemStack stack,
                                        ItemDisplayContext displayContext, HumanoidArm arm,
                                        PoseStack pose, MultiBufferSource buffer, int light,
                                        CallbackInfo ci) {
        boolean spear = stack.m_41720_() instanceof AngelSpearItem;
        boolean trident = stack.m_41720_() instanceof AngelTridentItem;
        if ((!spear && !trident) || stack.m_41619_()) {
            return;
        }
        if (trident) {
            if (entity.m_6117_() && isUsedArm(entity, arm)) {
                pose.m_85836_();
                ((ArmedModel) this.m_117386_()).m_6002_(arm, pose);
                pose.m_252781_(Axis.f_252529_.m_252977_(-90.0F));
                pose.m_252781_(Axis.f_252436_.m_252977_(180.0F));
                boolean left = arm == HumanoidArm.LEFT;
                pose.m_252880_((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
                // R2070：原版 THROW_SPEAR 手臂姿态让蓄力三叉戟朝后，翻转 180° 指向前方。
                pose.m_252781_(Axis.f_252529_.m_252977_(180.0F));
                this.f_234844_.m_269530_(entity, stack, displayContext, left, pose,
                        buffer, light);
                pose.m_85849_();
                ci.cancel();
            }
            return;
        }
        pose.m_85836_();
        ((ArmedModel) this.m_117386_()).m_6002_(arm, pose);
        pose.m_252781_(Axis.f_252529_.m_252977_(-90.0F));
        pose.m_252781_(Axis.f_252436_.m_252977_(180.0F));
        boolean left = arm == HumanoidArm.LEFT;
        pose.m_252880_((float) (left ? -1 : 1) / 16.0F, 0.125F, -0.625F);
        float attackTime = this.m_117386_().f_102608_;
        if (attackTime > 0.0F && entity.m_5737_() == arm) {
            AngelSpearAnimations.thirdPersonAttackItem(attackTime, pose, entity);
        }
        float useTicks = (float) entity.m_21252_();
        if (useTicks != 0.0F && isUsedArm(entity, arm)) {
            AngelSpearAnimations.thirdPersonUseItem(attackTime, pose, useTicks, arm, stack,
                    entity, Minecraft.m_91087_().m_91296_());
        }
        this.f_234844_.m_269530_(entity, stack, displayContext, left, pose, buffer, light);
        pose.m_85849_();
        ci.cancel();
    }

    private static boolean isUsedArm(LivingEntity entity, HumanoidArm arm) {
        InteractionHand usedHand = entity.m_7655_();
        HumanoidArm usedArm = usedHand == InteractionHand.MAIN_HAND
                ? entity.m_5737_() : entity.m_5737_().m_20828_();
        return usedArm == arm;
    }
}
