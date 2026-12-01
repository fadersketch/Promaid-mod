package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 【R1275】女仆框架 吃完东西"收手"那一步的兜底：塞不回背包就先问她的额外容器，而不是直接掉在地上。
 *
 * <p>女仆框架 的 {@code backCurrentHandItemStack} 把**副手那一份**（吃完剩下的食物 / 碗 / 瓶子）
 * 复制一份塞进 {@code getAvailableBackpackInv()}，塞不下的部分 new 一个 {@code ItemEntity}
 * 丢在她脚下。而吃饭本身会**借用副手**：两只手都被占着（主手武器 + 副手盾牌）时，
 * 它的"找一只空手"的循环一只也找不到，于是退回默认的 {@code OFF_HAND}，把食物顶进盾牌那一格。
 * 于是"副手持盾 + 背包满"必然同时满足 → 吃完那口就掉地上。
 *
 * <p>这里只改**塞不下的那一份往哪去**：先照旧塞她自己背包，塞不下再交给
 * {@link com.maidsmart.tool.MaidExtraContainer#overflow}（精妙背包 / 旅行者背包，同一套 女仆框架 容器 API）。
 * 真的一处都放不下时仍然落地——绝不删物品，与原版口径一致。
 *
 * <p>{@code require = 0}：女仆框架 换版本改了方法名就静默退回原行为，不会把启动搞崩。
 */
@Mixin(value = EntityMaid.class, priority = 500)
public abstract class MaidMealHandRescueMixin {

    @Redirect(method = "backCurrentHandItemStack", require = 0,
            at = @At(value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/items/ItemHandlerHelper;insertItemStacked"
                            + "(Lnet/neoforged/neoforge/items/IItemHandler;Lnet/minecraft/world/item/ItemStack;Z)"
                            + "Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack promaid$rescueMealLeftover(IItemHandler inv, ItemStack stack, boolean simulate) {
        ItemStack left = ItemHandlerHelper.insertItemStacked(inv, stack, simulate);
        if (left.isEmpty() || simulate) {
            return left;
        }
        return com.maidsmart.tool.MaidExtraContainer.overflow((EntityMaid) (Object) this, left);
    }
}
