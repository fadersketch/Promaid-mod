package com.maidsmart.combat;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 骑乘指挥棒（早期内部·原版生物骑乘）——"把坐骑与女仆绑在一起"的那件道具。
 *
 * <p>需求原文："引入一个新物品，骑乘指挥棒，可以将可骑乘坐骑与女仆绑定起来，被绑定以后会出现
 * 光标。（类似于前段时间的武装拴绳）不管是先绑女仆还是先绑可骑乘坐骑都没问题。绑定之后，女仆
 * 就会坐到那个坐骑上。"
 *
 * <p>与 {@link CombatLeashItem} 同款：本类只负责"是个什么东西"，交互（右击坐骑/女仆 = 选一个、
 * 配对、解除）全在 {@link RideBindManager} 的 EntityInteract 事件里。物品本身**不带状态**——
 * "已选中谁"记在玩家的 persistentData（{@link RideBindManager#TAG_PENDING}），所以同一根指挥棒
 * 可以反复用、也不怕拿着走远。
 *
 * <p>合成：拴绳 + 木棍（"用绳子加根棍子当指挥棒"）。
 */
public class RideBatonItem extends Item {

    public RideBatonItem(Properties properties) {
        super(properties);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        // m_237115_ = Component.translatable（拿键去查语言文件）；m_237113_ 是 literal，
        // 会把键原样当文字画出来（这里曾写错成 literal，1.20.1 上悬停直接显示
        // 「item.maid_smart.ride_baton.desc1」）。
        tooltip.add(Component.m_237115_("item.maid_smart.ride_baton.desc1"));
        tooltip.add(Component.m_237115_("item.maid_smart.ride_baton.desc2"));
        tooltip.add(Component.m_237115_("item.maid_smart.ride_baton.desc3"));
        // R1640：与其他道具同款的来历暗线（lore1 引句 / lore2 传闻）
        tooltip.add(Component.m_237115_("item.maid_smart.ride_baton.lore1"));
        tooltip.add(Component.m_237115_("item.maid_smart.ride_baton.lore2"));
    }
}
