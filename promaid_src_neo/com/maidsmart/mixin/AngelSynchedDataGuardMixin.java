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

    /** R2102 诊断：3 参 set（2 参会转发到它），只在服务端记录 FLOAT 同步项的旧值→新值与调用栈。 */
    @Inject(method = {
            "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            "m_276349_(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V"},
            at = @At("HEAD"), expect = 0, require = 0)
    private void promaid$diagSetData(EntityDataAccessor<?> key, Object value, boolean force, CallbackInfo ci) {
        com.maidsmart.diag.SyncDiag.onSetData((SynchedEntityData) (Object) this, key, value);
    }

    /** R2102 诊断：批量同步写入入口（village_mod 的 reduceAllFloatData* 走这里）。 */
    @Inject(method = {
            "assignValues(Ljava/util/List;)V",
            "m_135356_(Ljava/util/List;)V"},
            at = @At("HEAD"), expect = 0, require = 0)
    private void promaid$diagAssignValues(java.util.List<SynchedEntityData.DataValue<?>> values, CallbackInfo ci) {
        com.maidsmart.diag.SyncDiag.onAssignValues((SynchedEntityData) (Object) this, values);
    }
}
