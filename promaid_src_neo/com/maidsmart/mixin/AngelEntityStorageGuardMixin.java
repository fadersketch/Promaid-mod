package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2024：拦住外模直接反射调用 {@code PersistentEntitySectionManager.stopTicking/stopTracking}
 * 把受保护存活天使从 tick 列表 / Lookup / ChunkMap 摘出世界。真正卸载与自收尾仍放行。
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager")
public abstract class AngelEntityStorageGuardMixin {

    @Inject(method = {
            "stopTicking(Lnet/minecraft/world/level/entity/EntityAccess;)V",
            "stopTracking(Lnet/minecraft/world/level/entity/EntityAccess;)V"},
            at = @At("HEAD"), cancellable = true)
    private void promaid$guardManagerDetach(EntityAccess target, CallbackInfo ci) {
        if (target instanceof Entity entity && AngelGuard.blockStorageDetach(entity)) {
            ci.cancel();
        }
    }
}
