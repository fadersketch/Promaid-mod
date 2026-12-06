package com.maidsmart.angel;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.network.chat.Component;

/**
 * R1412：枪弹天使的专属刷怪蛋。
 *
 * <p>在 {@code ForgeSpawnEggItem} 的基础上只做一件事：把她的来历与交互机制写进物品说明——
 * 首行是 Khragg 留下的那四个字，下面各栏写「请她做客 / 闲时交互 / 切磋规矩 / 战斗中的边界 /
 * 九段与复活」。文案走 lang（{@code item.maid_smart.bullet_angel_spawn_egg.descN}），
 * 与外模那边的刷怪蛋说明同一路数。
 *
 * <p>贴图不再用原版通用蛋：物品模型换成 {@code item/generated} + 专属像素贴图
 * （白军装、护目镜带、金领、光环、双翼），蛋的染色色值随之改成纯白——
 * 原版对刷怪蛋的颜色处理器会把贴图乘上主色，纯白 = 原样显示。
 */
public class AngelSpawnEggItem extends net.minecraftforge.common.ForgeSpawnEggItem {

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
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        for (String key : DESC_KEYS) {
            tooltip.add(Component.m_237115_(key));
        }
    }

    /** R1790：殉道坛开启时，刷怪蛋不再召唤，改为把玩家送到结构中心。 */
    @Override
    public net.minecraft.world.InteractionResult m_6225_(
            net.minecraft.world.item.context.UseOnContext context) {
        if (context.m_43725_() instanceof net.minecraft.server.level.ServerLevel altarLevel
                && AngelAltar.enabledFor(altarLevel)) {
            if (context.m_43723_() instanceof net.minecraft.server.level.ServerPlayer player
                    && !AngelAltar.teleport(player)) {
                player.m_213846_(Component.m_237115_("chat.maid_smart.angel.altarMissing"));
            }
            return net.minecraft.world.InteractionResult.SUCCESS;
        }
        return super.m_6225_(context);
    }
}
