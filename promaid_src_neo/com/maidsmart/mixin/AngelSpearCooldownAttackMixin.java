package com.maidsmart.mixin;

import com.maidsmart.combat.AngelSpearItem;
import com.maidsmart.combat.AngelSpearNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R2052/R2054：专武长矛左键统一走戳刺请求包；冷却未满时取消挥击。 */
@Mixin(value = Minecraft.class)
public abstract class AngelSpearCooldownAttackMixin {

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void promaid$startSpearAttack(CallbackInfoReturnable<Boolean> cir) {
        Minecraft self = (Minecraft) (Object) this;
        LocalPlayer player = self.player;
        if (player == null) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AngelSpearItem spear)) {
            return;
        }
        if (!spear.canPlayerPerformStab(player)) {
            cir.setReturnValue(false);
            cir.cancel();
            return;
        }
        // R2054：无论准星指向实体、方块还是空气都发戳刺包，避免贴身/近身攻击丢失判定。
        AngelSpearNetworking.sendStab();
        player.swing(InteractionHand.MAIN_HAND);
        cir.setReturnValue(false);
        cir.cancel();
    }
}
