package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1483：复活中的天使，血量同步数据不许被外来代码直接写——这条路径绕开 setHealth 覆写。
 * 两个重载都拦；客户端同步走 assignValues，不经过 set，显示层不受影响。
 */
@Mixin(SynchedEntityData.class)
public abstract class AngelSynchedDataGuardMixin {

    @Inject(method = {
            "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V",
            "m_135381_(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V",
            "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            "m_276349_(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$guardAngelData(EntityDataAccessor<?> key, Object value, CallbackInfo ci) {
        if (AngelGuard.blockHealthData((SynchedEntityData) (Object) this, key, value)) {
            ci.cancel();
        }
    }
}
