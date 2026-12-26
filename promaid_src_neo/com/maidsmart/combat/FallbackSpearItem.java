package com.maidsmart.combat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

/**
 * R2015：未安装「长矛核心」时的内置替代长矛。
 *
 * <p>外形与动作走原版矛式蓄力（{@link UseAnim#SPEAR}），但完全不依赖长矛核心：
 * 蓄力/命中状态仍由 {@link SpearCoreCompat} 与各战斗行为驱动，实际命中由内置的
 * 长矛武器结算补上。物品本身没有耐久消耗，也不会像三叉戟那样在松开时被投掷出去。
 */
public class FallbackSpearItem extends Item {

    public FallbackSpearItem(Properties properties) {
        super(properties);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 72000;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.SPEAR;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        player.startUsingItem(hand);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }
}
