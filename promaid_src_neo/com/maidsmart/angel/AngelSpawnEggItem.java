package com.maidsmart.angel;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * R1412：枪弹天使的专属刷怪蛋。
 *
 * <p>在 {@code DeferredSpawnEggItem} 的基础上只做一件事：把她的来历与交互机制写进物品说明——
 * 首行是 Khragg 留下的那四个字，下面各栏写「请她做客 / 闲时交互 / 切磋规矩 / 战斗中的边界 /
 * 九段与复活」。文案走 lang（{@code item.maid_smart.bullet_angel_spawn_egg.descN}），
 * 与外模那边的刷怪蛋说明同一路数。
 *
 * <p>贴图不再用原版通用蛋：物品模型换成 {@code item/generated} + 专属像素贴图
 * （白军装、护目镜带、金领、光环、双翼），蛋的染色色值随之改成纯白——
 * 原版对刷怪蛋的颜色处理器会把贴图乘上主色，纯白 = 原样显示。
 */
public class AngelSpawnEggItem extends net.neoforged.neoforge.common.DeferredSpawnEggItem {

    private static final String[] DESC_KEYS = {
            "item.maid_smart.bullet_angel_spawn_egg.desc1",
            "item.maid_smart.bullet_angel_spawn_egg.desc2",
            "item.maid_smart.bullet_angel_spawn_egg.desc3",
            "item.maid_smart.bullet_angel_spawn_egg.desc4",
            "item.maid_smart.bullet_angel_spawn_egg.desc5",
            "item.maid_smart.bullet_angel_spawn_egg.desc6",
            "item.maid_smart.bullet_angel_spawn_egg.desc7",
            "item.maid_smart.bullet_angel_spawn_egg.desc8",
    };

    public AngelSpawnEggItem(Supplier<? extends EntityType<? extends Mob>> type, int backgroundColor,
                             int highlightColor, Item.Properties props) {
        super(type, backgroundColor, highlightColor, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        for (String key : DESC_KEYS) {
            tooltip.add(Component.translatable(key));
        }
    }

    /** R1790：殉道坛开启时，刷怪蛋不再召唤，改为把玩家送到结构中心。 */
    @Override
    public net.minecraft.world.InteractionResult useOn(
            net.minecraft.world.item.context.UseOnContext context) {
        if (context.getLevel() instanceof net.minecraft.server.level.ServerLevel altarLevel
                && AngelAltar.enabledFor(altarLevel)) {
            if (context.getPlayer() instanceof net.minecraft.server.level.ServerPlayer player
                    && !AngelAltar.teleport(player)) {
                player.displayClientMessage(
                        Component.translatable("chat.maid_smart.angel.altarMissing"), false);
            }
            return net.minecraft.world.InteractionResult.SUCCESS;
        }
        return super.useOn(context);
    }
}
