package com.maidsmart.combat;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * R2106：守望之盾 · 萨赫利尔（Sahriel, the Vigil Shield）——第五件天使专武。
 *
 * <p>底子是原版 {@link ShieldItem}，因此天使副手盾、长矛盾挡、动作层识别都保持原口径。
 * 特殊模式「守望」默认开启：只要玩家物品栏里带着这面盾，就视为持续正面举盾（仅限玩家），
 * 并在 {@link AngelShieldGuard} 里按原版盾牌规则（非 bypasses_shield、非穿透箭、正面）代挡；
 * 通用被动：这面盾不能被禁用/破盾（卫道士劈盾与天使 100 次破盾均不生效），举盾不减速。</p>
 */
public class AngelShieldItem extends ShieldItem {

    public static final int DURABILITY = 336;

    public AngelShieldItem(Properties properties) {
        super(properties);
    }

    /** 专武不可破坏（与原版盾 336 耐久无关，不显示耐久条、不吃耐久）。 */
    @Override
    public boolean m_41465_() {
        return false;
    }

    @Override
    public boolean canApplyAtEnchantingTable(ItemStack stack,
                                            net.minecraft.world.item.enchantment.Enchantment enchantment) {
        return AngelWeaponEnchants.allowsEnchant(stack, enchantment);
    }

    @Override
    public boolean isBookEnchantable(ItemStack stack, ItemStack book) {
        return true;
    }

    public static boolean isAngelShield(ItemStack stack) {
        return stack != null && !stack.m_41619_() && stack.m_41720_() instanceof AngelShieldItem;
    }

    /** 守望模式（携带即正面持续举盾）默认开启；NBT 显式关掉才关闭。 */
    public static boolean isAegis(ItemStack stack) {
        return AngelWeaponModes.isShieldAegis(stack);
    }

    /** 在玩家物品栏里找一面处于守望模式的守望之盾；没有返回空栈。 */
    public static ItemStack findCarriedAegis(Player player) {
        if (player == null) {
            return ItemStack.f_41583_;
        }
        try {
            net.minecraft.world.entity.player.Inventory inv = player.m_150109_();
            for (int i = 0; i < inv.m_6643_(); i++) {
                ItemStack stack = inv.m_8020_(i);
                if (isAngelShield(stack) && isAegis(stack)) {
                    return stack;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelShieldItem.findCarriedAegis", t);
        }
        return ItemStack.f_41583_;
    }

    public static boolean hasCarriedAegis(Player player) {
        return !findCarriedAegis(player).m_41619_();
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        AngelWeaponEnchants.ensureFullEnchants(stack);
        if (player.m_6144_()) {
            // 潜行 + 右键：切换守望/普通模式，不触发举盾也不吃冷却。
            boolean aegis = AngelWeaponModes.toggleShieldAegis(stack);
            if (!level.f_46443_) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "shield", aegis);
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        return super.m_7203_(level, player, hand);
    }

    @Override
    public boolean m_5812_(ItemStack stack) {
        // 守望模式呈现附魔光泽；普通模式无光泽（与其它专武同口径）。
        return isAegis(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, java.util.List<Component> tooltip, TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        boolean aegis = isAegis(stack);
        tooltip.add(Component.m_237115_(aegis
                        ? "tooltip.maid_smart.angel_shield.mode_aegis"
                        : "tooltip.maid_smart.angel_shield.mode_normal")
                .m_130940_(aegis ? ChatFormatting.GOLD : ChatFormatting.GRAY));
    }

    /** 服务器端每拍补满附魔，旧物品/指令给予也能到手满附魔。 */
    @Override
    public void m_6883_(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (level != null && !level.f_46443_) {
            AngelWeaponEnchants.ensureFullEnchants(stack);
        }
        super.m_6883_(stack, level, entity, slot, selected);
    }
}
