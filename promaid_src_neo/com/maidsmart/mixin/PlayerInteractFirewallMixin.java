package com.maidsmart.mixin;

import com.maidsmart.angel.AngelExternalGuard;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1974：玩家右击实体入口的前置防火墙——目标为天使且手持外模道具时直接拒绝，
 * 赶在 Forge/Neo 的 PlayerInteractEvent 派发之前返回，绕过 HIGHEST + receiveCanceled 监听。
 */
@Mixin(Player.class)
public abstract class PlayerInteractFirewallMixin {

    @Inject(method = "interactOn(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
            at = @At("HEAD"), cancellable = true)
    private void promaid$blockForeignAngelInteract(Entity target, InteractionHand hand,
                                                    CallbackInfoReturnable<InteractionResult> cir) {
        try {
            Player player = (Player) (Object) this;
            if (AngelExternalGuard.blockForeignInteraction(player, target, hand)) {
                cir.setReturnValue(InteractionResult.FAIL);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("PlayerInteractFirewallMixin", ignored);
        }
    }
}
