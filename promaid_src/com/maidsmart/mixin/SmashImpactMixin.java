package com.maidsmart.mixin;

import com.maidsmart.client.AngelSmashFx;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1483：1.20.1 没有 2013（重锤风暴）这个 levelEvent，客户端补上：
 * 收到 2013/data 750 时按 1.21.1 的 ParticleUtils 生成尘埃柱，再吞掉原事件。
 */
@Mixin(LevelRenderer.class)
public abstract class SmashImpactMixin {

    @Shadow @Final private ClientLevel f_109465_;

    @Inject(method = "m_234304_", at = @At("HEAD"), cancellable = true)
    private void promaid$smashImpact(int type, BlockPos pos, int data, CallbackInfo ci) {
        if (type == 2013 && data == 750) {
            AngelSmashFx.smash(this.f_109465_, pos);
            ci.cancel();
        }
    }
}
