package com.maidsmart.mixin;

import com.maidsmart.angel.AvachielPlayerGun;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * R2083：TaCZ 1.2.0 的静态物品 VBO 会绕过 BedrockGunModel 直接画内置 AWP。
 * 在 ExternalGunItemVboRenderer.tryRender 入口把阿瓦契尔替换成本次局部空物品，
 * 让原方法自然返回 UNSUPPORTED，随后走 Promaid 替换枪身的 Bedrock 渲染路径。
 * 只改局部参数，不改物品与 TaCZ 配置，也不反射第三方类。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.item.ExternalGunItemVboRenderer",
        priority = 500, remap = false)
public abstract class AvachielTaczVboMixin {

    @ModifyVariable(method = "tryRender", at = @At("HEAD"), argsOnly = true,
            ordinal = 0, require = 0, remap = false)
    private static ItemStack promaid$avachielBypassVbo(ItemStack stack) {
        try {
            if (AvachielPlayerGun.isAvachiel(stack)) {
                return ItemStack.f_41583_;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielTaczVboMixin", t);
        }
        return stack;
    }
}
