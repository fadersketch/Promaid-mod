package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * R1792：枪弹天使的枪械默认不打碎玻璃。
 *
 * <p>枪械外模 的玻璃破坏集中在 {@code DestroyGlassBlock.onAmmoHitBlock}：
 * 命中判定后由它调用 {@code Level.destroyBlock}。这里只把「破坏者是她」这一路改成不破坏，
 * 玻璃以外的方块、其他来源的子弹与爆炸物都不受影响。TACZ 未安装时 {@link Pseudo} 会让这条混入跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.event.ammo.DestroyGlassBlock", priority = 500, remap = false)
public abstract class AngelGunGlassMixin {

    @Redirect(method = "onAmmoHitBlock",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;)Z"),
            require = 0, remap = false)
    private static boolean promaid$angelGunKeepsGlass(Level level, BlockPos pos,
                                                      boolean drop, Entity breaker) {
        if (breaker instanceof EntityBulletAngel) {
            return false;
        }
        return level.destroyBlock(pos, drop, breaker);
    }
}
