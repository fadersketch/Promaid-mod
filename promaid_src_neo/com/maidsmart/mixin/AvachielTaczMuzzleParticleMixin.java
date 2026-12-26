package com.maidsmart.mixin;

import com.maidsmart.angel.AvachielPlayerGun;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2091：阿瓦契尔开火时取消 TaCZ 旧枪口粒子，只保留 Promaid 与天使一致的霜翼开火特效。
 * 仅客户端加载；TACZ 缺失时 @Pseudo 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.particle.MuzzleParticleManager",
        priority = 500, remap = false)
public abstract class AvachielTaczMuzzleParticleMixin {

    @Inject(method = "onShoot(Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void promaid$avachielSkipMuzzleParticles(ItemStack stack, CallbackInfo ci) {
        if (AvachielPlayerGun.isAvachiel(stack)) {
            ci.cancel();
        }
    }

    @Inject(method = "enqueueShoot(Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void promaid$avachielSkipEnqueueMuzzleParticles(ItemStack stack, CallbackInfo ci) {
        if (AvachielPlayerGun.isAvachiel(stack)) {
            ci.cancel();
        }
    }
}
