package com.maidsmart;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * R2014：本模组独立的创造模式物品栏。
 * 旧版把物品注入原版「建筑方块」「工具与实用品」页；现改为单开一页，原版页不再注入。
 * 技术物品 spell_icon 不展示；未知的书稿仍按既有获取路径，不占创造页。
 */
public final class CreativeTabHandler {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, "maid_smart");

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> PROMaid_TAB =
            TABS.register("main", () -> CreativeModeTab.builder(
                    CreativeModeTab.Row.TOP, 0)
                    .title(Component.translatable("itemGroup.maid_smart"))
                    .icon(() -> new ItemStack(ProMaidMod.BLUEPRINT_BOOK.get()))
                    .displayItems((parameters, output) -> {
                        output.accept(ProMaidMod.BLUEPRINT_BOOK.get());
                        output.accept(ProMaidMod.SCHEDULE_BOOK.get());
                        output.accept(ProMaidMod.BREW_MANUAL.get());
                        output.accept(ProMaidMod.INDEX_STONE.get());
                        output.accept(ProMaidMod.COMPRESSION_BOX.get());
                        output.accept(ProMaidMod.COMBAT_LEASH.get());
                        output.accept(ProMaidMod.RIDE_BATON.get());
                        output.accept(ProMaidMod.PATROL_CHART.get());
                        output.accept(ProMaidMod.DA_YUN.get());
                        output.accept(ProMaidMod.BULLET_ANGEL_SPAWN_EGG.get());
                        output.accept(ProMaidMod.MARTYR_FEATHER.get());
                        output.accept(ProMaidMod.ANGEL_BGM_DISC.get());
                        ItemStack spearStack = new ItemStack(ProMaidMod.ANGEL_SPEAR.get());
                        ItemStack maceStack = new ItemStack(ProMaidMod.ANGEL_MACE.get());
                        ItemStack bowStack = new ItemStack(ProMaidMod.ANGEL_BOW.get());
                        ItemStack tridentStack = new ItemStack(ProMaidMod.ANGEL_TRIDENT.get());
                        ItemStack shieldStack = new ItemStack(ProMaidMod.ANGEL_SHIELD.get());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(spearStack, parameters.holders());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(maceStack, parameters.holders());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(bowStack, parameters.holders());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(tridentStack, parameters.holders());
                        com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(shieldStack, parameters.holders());
                        output.accept(spearStack);
                        output.accept(maceStack);
                        output.accept(bowStack);
                        output.accept(tridentStack);
                        output.accept(shieldStack);
                        // 她的技能卷轴（装了铁魔法才进栏）
                        if (net.neoforged.fml.ModList.get().isLoaded("irons_spellbooks")) {
                            try {
                                for (net.minecraft.world.item.ItemStack scroll
                                        : com.maidsmart.combat.MaidSpellCastCompat.issScrolls()) {
                                    output.accept(scroll);
                                }
                            } catch (Throwable t) {
                                com.maidsmart.diag.Diag.swallow("ISS卷轴进栏", t);
                            }
                        }
                    })
                    .build());

    private CreativeTabHandler() {
    }

    public static void register(IEventBus bus) {
        TABS.register(bus);
    }
}
