package com.maidsmart.mixin;

import com.maidsmart.client.AngelSpearClientExtensions;
import com.maidsmart.combat.AngelSpearItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/** R2052：把专武长矛绑定到自己的第一人称手持动作扩展。 */
@Mixin(value = Item.class)
public abstract class AngelSpearItemInitializeClientMixin {

    @Inject(method = "initializeClient", at = @At("HEAD"), cancellable = true, remap = false)
    public void promaid$initializeSpearClient(Consumer<IClientItemExtensions> consumer, CallbackInfo ci) {
        if ((Object) this instanceof AngelSpearItem) {
            consumer.accept(new AngelSpearClientExtensions());
            ci.cancel();
        }
    }
}
