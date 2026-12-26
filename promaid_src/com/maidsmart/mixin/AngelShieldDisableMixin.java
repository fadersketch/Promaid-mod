package com.maidsmart.mixin;

import com.maidsmart.angel.AngelRules;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2106：守望之盾 · 萨赫利尔「不会被禁用」——原版卫道士斧劈盾调用
 * {@code Player#disableShield(boolean)} 时，玩家正在举/携带守望之盾则直接取消，
 * 不写物品冷却、不广播破盾事件、不打断举盾。
 */
@Mixin(value = Player.class, priority = 500)
public abstract class AngelShieldDisableMixin {

    @Inject(method = "m_36384_", at = @At("HEAD"), cancellable = true)
    private void promaid$keepAngelShield(boolean offhand, CallbackInfo ci) {
        if (AngelRules.shieldDisableImmune((Player) (Object) this)) {
            ci.cancel();
        }
    }
}
