package com.maidsmart.mixin;

import com.maidsmart.angel.AvachielPlayerGun;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2091：第三人称阿瓦契尔开火同样取消 TaCZ 旧枪口粒子，避免与霜翼特效叠加。
 * 仅客户端加载；TACZ 缺失时 @Pseudo 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.particle.ThirdPersonMuzzleParticleManager",
        priority = 500, remap = false)
public abstract class AvachielTaczThirdPersonMuzzleParticleMixin {

    @Inject(method = "onShoot(Lnet/minecraft/world/entity/LivingEntity;"
            + "Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void promaid$avachielSkipThirdPersonMuzzleParticles(LivingEntity entity,
                                                                       ItemStack stack,
                                                                       CallbackInfo ci) {
        if (AvachielPlayerGun.isAvachiel(stack)) {
            ci.cancel();
        }
    }
}
