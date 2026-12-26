package com.maidsmart.mixin;

import com.maidsmart.client.AngelBowClientExtensions;
import com.maidsmart.combat.AngelBowItem;
import com.maidsmart.combat.AngelMaceItem;
import com.maidsmart.combat.AngelTridentItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/** R2053：把专武弓绑定到自己的第一人称模式切换动画扩展。 */
@Mixin(value = Item.class)
public abstract class AngelBowItemInitializeClientMixin {

    @Inject(method = "initializeClient", at = @At("HEAD"), cancellable = true, remap = false)
    public void promaid$initializeBowClient(Consumer<IClientItemExtensions> consumer, CallbackInfo ci) {
        if ((Object) this instanceof AngelBowItem || (Object) this instanceof AngelMaceItem
                || (Object) this instanceof AngelTridentItem) {
            consumer.accept(new AngelBowClientExtensions());
            ci.cancel();
        }
    }
}
