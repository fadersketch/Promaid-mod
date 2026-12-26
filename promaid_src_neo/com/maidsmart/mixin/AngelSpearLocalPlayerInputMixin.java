package com.maidsmart.mixin;

import com.maidsmart.combat.AngelSpearItem;
import com.maidsmart.combat.AngelShieldItem;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2052：专武长矛蓄力时不被“使用物品减速”压到 0.2 倍，且允许起跑。
 * R2106：守望之盾 · 萨赫利尔举盾时同样不减速、可起跑。
 * 用 FIELD 注入保存/还原输入脉冲，避免与其他模组争抢原版 Redirect。
 */
@Mixin(value = LocalPlayer.class, priority = 500)
public abstract class AngelSpearLocalPlayerInputMixin {

    @Shadow
    public Input input;

    @Unique
    private float promaid$savedLeft;

    @Unique
    private float promaid$savedForward;

    @Unique
    private boolean promaid$savedValid;

    @Inject(method = "aiStep",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/player/Input;leftImpulse:F",
                    opcode = Opcodes.PUTFIELD, shift = At.Shift.BEFORE))
    private void promaid$saveImpulse(CallbackInfo ci) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        if (isUsingSpear(self)) {
            this.promaid$savedLeft = this.input.leftImpulse;
            this.promaid$savedForward = this.input.forwardImpulse;
            this.promaid$savedValid = true;
        } else {
            this.promaid$savedValid = false;
        }
    }

    @Inject(method = "aiStep",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/player/Input;forwardImpulse:F",
                    opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void promaid$restoreImpulse(CallbackInfo ci) {
        if (!this.promaid$savedValid) {
            return;
        }
        this.input.leftImpulse = this.promaid$savedLeft;
        this.input.forwardImpulse = this.promaid$savedForward;
        this.promaid$savedValid = false;
    }

    @Inject(method = "canStartSprinting", at = @At("HEAD"), cancellable = true, require = 0)
    private void promaid$allowSprintWhileUsingSpear(CallbackInfoReturnable<Boolean> cir) {
        if (isUsingSpear((LocalPlayer) (Object) this)) {
            cir.setReturnValue(true);
        }
    }

    private static boolean isUsingSpear(LocalPlayer player) {
        return player != null && player.isUsingItem()
                && !player.getUseItem().isEmpty()
                && (player.getUseItem().getItem() instanceof AngelSpearItem
                || player.getUseItem().getItem() instanceof AngelShieldItem);
    }
}
