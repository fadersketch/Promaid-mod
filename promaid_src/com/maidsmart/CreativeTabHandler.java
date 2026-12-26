package com.maidsmart;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/**
 * R2014：本模组独立的创造模式物品栏。
 * 旧版把物品注入原版「建筑方块」「工具与实用品」页；现改为单开一页，原版页不再注入。
 * 技术物品 spell_icon 不展示；未知的书稿仍按既有获取路径，不占创造页。
 */
public final class CreativeTabHandler {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.f_279569_, "maid_smart");

    public static final RegistryObject<CreativeModeTab> PROMaid_TAB = TABS.register("main",
            () -> CreativeModeTab.m_257815_(CreativeModeTab.Row.TOP, 0)
                    .m_257941_(Component.m_237115_("itemGroup.maid_smart"))
                    .m_257737_(() -> new ItemStack(ProMaidMod.BLUEPRINT_BOOK.get()))
                    .m_257501_((parameters, output) -> {
                        output.m_246326_(ProMaidMod.BLUEPRINT_BOOK.get());
                        output.m_246326_(ProMaidMod.SCHEDULE_BOOK.get());
                        output.m_246326_(ProMaidMod.BREW_MANUAL.get());
                        output.m_246326_(ProMaidMod.INDEX_STONE.get());
                        output.m_246326_(ProMaidMod.COMPRESSION_BOX.get());
                        output.m_246326_(ProMaidMod.COMBAT_LEASH.get());
                        output.m_246326_(ProMaidMod.RIDE_BATON.get());
                        output.m_246326_(ProMaidMod.PATROL_CHART.get());
                        output.m_246326_(ProMaidMod.DA_YUN.get());
                        output.m_246326_(ProMaidMod.BULLET_ANGEL_SPAWN_EGG.get());
                        output.m_246326_(ProMaidMod.MARTYR_FEATHER.get());
                        output.m_246326_(ProMaidMod.ANGEL_BGM_DISC.get());
                        ItemStack spearStack = new ItemStack(ProMaidMod.ANGEL_SPEAR.get());
                        ItemStack maceStack = new ItemStack(ProMaidMod.ANGEL_MACE.get());
                        ItemStack bowStack = new ItemStack(ProMaidMod.ANGEL_BOW.get());
                        ItemStack tridentStack = new ItemStack(ProMaidMod.ANGEL_TRIDENT.get());
                        ItemStack shieldStack = new ItemStack(ProMaidMod.ANGEL_SHIELD.get());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(spearStack);
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(maceStack);
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(bowStack);
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(tridentStack);
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(shieldStack);
                        output.m_246267_(spearStack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        output.m_246267_(maceStack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        output.m_246267_(bowStack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        output.m_246267_(tridentStack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        output.m_246267_(shieldStack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                        // 她的技能卷轴（装了铁魔法才进栏）
                        if (net.minecraftforge.fml.ModList.get().isLoaded("irons_spellbooks")) {
                            try {
                                for (net.minecraft.world.item.ItemStack scroll
                                        : com.maidsmart.combat.MaidSpellCastCompat.issScrolls()) {
                                    output.m_246267_(scroll, CreativeModeTab
                                            .TabVisibility.PARENT_AND_SEARCH_TABS);
                                }
                            } catch (Throwable t) {
                                com.maidsmart.diag.Diag.swallow("ISS卷轴进栏", t);
                            }
                        }
                    })
                    .m_257652_());

    private CreativeTabHandler() {
    }

    public static void register(IEventBus bus) {
        TABS.register(bus);
    }
}
