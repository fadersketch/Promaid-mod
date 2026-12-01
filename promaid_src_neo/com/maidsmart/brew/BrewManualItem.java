package com.maidsmart.brew;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 女仆药剂手册（早期内部二百七十七）——水瓶+书本无序合成，创造栏「工具与
 * 实用品」页。手持右击自己的女仆 → 打开该女仆的酿造配置 GUI（批量/定向两种模式）。
 * 图标与排班表同款做法：m_5812_ 恒 true 出附魔光效。
 */
public class BrewManualItem extends Item {
    public BrewManualItem(Properties props) {
        super(props);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        // 右键空气/方块：无动作（手册只对女仆生效）
        return new InteractionResultHolder<>(
                level.isClientSide() ? InteractionResult.SUCCESS : InteractionResult.CONSUME,
                player.getItemInHand(hand));
    }

    /** 服务端：玩家手持手册右键自己的女仆 → 打开配置 GUI（由交互事件处理器调用） */
    public static void openFor(ServerPlayer player, com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        BrewManualNetworking.openFor(player, maid);
    }


    /** R1506：两行来历暗线（lang：item.maid_smart.brew_manual.loreN）。 */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<net.minecraft.network.chat.Component> tooltip,
                                net.minecraft.world.item.TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(net.minecraft.network.chat.Component.translatable("item.maid_smart.brew_manual.lore1"));
        tooltip.add(net.minecraft.network.chat.Component.translatable("item.maid_smart.brew_manual.lore2"));
    }
}
