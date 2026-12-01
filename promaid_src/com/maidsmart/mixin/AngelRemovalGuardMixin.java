package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1483：复活中的天使不许被外来代码 KILLED / DISCARDED——/kill、直接 remove、模组硬删
 * 全部在落地之前拦掉；卸载 / 换维度不经过这两个原因，照常放行。
 */
@Mixin(Entity.class)
public abstract class AngelRemovalGuardMixin {

    @Inject(method = {
            "remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            "m_142687_(Lnet/minecraft/world/entity/Entity$RemovalReason;)V"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$guardAngelRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (AngelGuard.blockRemoval((Entity) (Object) this, reason)) {
            ci.cancel();
        }
    }

    @Inject(method = {
            "setRemoved(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            "m_142467_(Lnet/minecraft/world/entity/Entity$RemovalReason;)V"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$guardAngelSetRemoved(Entity.RemovalReason reason, CallbackInfo ci) {
        if (AngelGuard.blockRemoval((Entity) (Object) this, reason)) {
            ci.cancel();
        }
    }
}
