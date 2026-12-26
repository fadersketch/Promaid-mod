package com.maidsmart.mixin;

import com.maidsmart.combat.AngelSpearItem;
import com.maidsmart.combat.AngelSpearNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R2052/R2054：专武长矛左键统一走戳刺请求包；冷却未满时取消挥击。 */
@Mixin(value = Minecraft.class)
public abstract class AngelSpearCooldownAttackMixin {

    @Shadow
    public HitResult f_91077_;

    @Inject(method = "m_202354_", at = @At("HEAD"), cancellable = true)
    private void promaid$startSpearAttack(CallbackInfoReturnable<Boolean> cir) {
        Minecraft self = (Minecraft) (Object) this;
        LocalPlayer player = self.f_91074_;
        if (player == null) {
            return;
        }
        ItemStack stack = player.m_21205_();
        if (!(stack.m_41720_() instanceof AngelSpearItem spear)) {
            return;
        }
        if (!spear.canPlayerPerformStab(player)) {
            cir.setReturnValue(false);
            cir.cancel();
            return;
        }
        // R2054：无论准星指向实体、方块还是空气都发戳刺包，避免贴身/近身攻击丢失判定。
        AngelSpearNetworking.sendStab();
        player.m_6674_(InteractionHand.MAIN_HAND);
        boolean onEntity = this.f_91077_ != null
                && this.f_91077_.m_6662_() == HitResult.Type.ENTITY;
        cir.setReturnValue(onEntity);
        cir.cancel();
    }
}
