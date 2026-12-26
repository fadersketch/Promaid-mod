package com.maidsmart.mixin;

import com.maidsmart.client.AvachielPlayerGunClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2091：记录 TaCZ 本地玩家开镜进度，供阿瓦契尔在开镜时让出枪身、
 * 恢复 TaCZ 正常瞄具/镜片渲染。仅客户端加载；TACZ 缺失时 @Pseudo 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerAim", priority = 500, remap = false)
public abstract class AvachielTaczAimMixin {

    @Inject(method = "getClientAimingProgress(F)F", at = @At("RETURN"),
            require = 0, remap = false)
    private void promaid$avachielCaptureAiming(float partialTicks,
                                                CallbackInfoReturnable<Float> cir) {
        try {
            AvachielPlayerGunClient.setAimingProgress(cir.getReturnValueF());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielTaczAimMixin", t);
        }
    }
}
