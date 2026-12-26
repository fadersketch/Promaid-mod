package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2024：拦住外模绕过 {@code Entity.setRemoved} 直接调用
 * {@code EntityInLevelCallback.onRemove} 的硬删（omnimobs 的 EntityUtil.forceSetRemoved 走这条路）。
 * 受保护存活天使被取消回调后，由 {@link AngelGuard} 清掉被强写的 removalReason。
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback")
public abstract class AngelRemovalCallbackGuardMixin {

    @Shadow
    @Final
    private EntityAccess f_157609_;

    @Inject(method = "m_142472_(Lnet/minecraft/world/entity/Entity$RemovalReason;)V",
            at = @At("HEAD"), cancellable = true)
    private void promaid$guardDirectCallbackRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (!(this.f_157609_ instanceof Entity entity)) {
            return;
        }
        if (AngelGuard.blockRemoval(entity, reason)) {
            ci.cancel();
        }
    }
}
