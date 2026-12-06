package com.maidsmart.angel;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * R1842：殉道之羽——生存玩家进出殉道坛维度的唯一凭证。
 *
 * <p>女仆框架祭坛合成（3 羽毛 + 末影珍珠 + 幻翼膜 + 回响碎片），不可堆叠、使用不消耗。
 * 主世界的长夜露天里右击开始升空；在坛维度再次右击返回来处。
 * 具体流程与所有边界都在 {@link AngelAltarPortal}，物品本身只做入口。
 */
public class MartyrFeatherItem extends Item {

    public MartyrFeatherItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            AngelAltarPortal.use(serverPlayer);
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("item.maid_smart.martyr_feather.desc1"));
        tooltip.add(Component.translatable("item.maid_smart.martyr_feather.desc2"));
        tooltip.add(Component.translatable("item.maid_smart.martyr_feather.desc3"));
    }
}
