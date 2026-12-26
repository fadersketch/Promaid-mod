package com.maidsmart.combat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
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
    public int m_8105_(ItemStack stack) {
        return 72000;
    }

    @Override
    public UseAnim m_6164_(ItemStack stack) {
        return UseAnim.SPEAR;
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        player.m_6672_(hand);
        return InteractionResultHolder.m_19092_(stack, level.m_5776_());
    }
}
