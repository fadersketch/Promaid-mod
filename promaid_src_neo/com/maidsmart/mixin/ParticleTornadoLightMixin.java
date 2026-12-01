package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1483：龙卷风里的粒子按满亮取光——删掉隐藏光源后，夜间/洞穴里仍看得见漏斗。
 * 只影响粒子的 packed light，不改世界光照与方块。
 */
@Mixin(Particle.class)
public abstract class ParticleTornadoLightMixin {

    @Shadow protected double x;
    @Shadow protected double y;
    @Shadow protected double z;

    @Inject(method = "getLightColor", at = @At("HEAD"), cancellable = true)
    private void promaid$tornadoFullbright(float partialTick, CallbackInfoReturnable<Integer> cir) {
        if (EntityBulletAngel.tornadoLitAt(this.x, this.y, this.z)) {
            cir.setReturnValue(0xF000F0);
        }
    }
}
