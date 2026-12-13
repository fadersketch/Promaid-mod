package com.maidsmart;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 创造模式物品栏（早期内部）：把蓝图卷轴加入"建筑方块"与"工具与实用品"标签页，
 * 玩家可以直接从创造物品栏拿取，无需 /give。
 * 早期内部：modid 修复——旧版写 "maid_smart"（物品注册命名空间）≠ modId "promaid"
 * （mods.toml）→ 事件订阅对不存在的 mod 注册，创造栏注入从未生效。
 * 早期内部二十六：排班表也进"工具与实用品"标签页（反馈：创造物品栏直接拿）。
 */
@Mod.EventBusSubscriber(modid = "promaid", bus = Mod.EventBusSubscriber.Bus.MOD)
public class CreativeTabHandler {
    private static final ResourceKey<CreativeModeTab> TAB_BUILDING_BLOCKS =
            ResourceKey.m_135785_(Registries.f_279569_, new ResourceLocation("minecraft", "building_blocks"));
    private static final ResourceKey<CreativeModeTab> TAB_TOOLS_AND_UTILITIES =
            ResourceKey.m_135785_(Registries.f_279569_, new ResourceLocation("minecraft", "tools_and_utilities"));

    @SubscribeEvent
    public static void onBuildContents(BuildCreativeModeTabContentsEvent event) {
        ResourceKey<CreativeModeTab> key = event.getTabKey();
        if (!key.equals(TAB_BUILDING_BLOCKS) && !key.equals(TAB_TOOLS_AND_UTILITIES)) {
            return;
        }
        event.accept(ProMaidMod.BLUEPRINT_BOOK);
        // 早期内部：指标石同时进建材页与工具页（它是"临时蓝图制作器"，两页都好找）
        event.accept(ProMaidMod.INDEX_STONE);
        // 早期内部六百一十六：压缩盒是方块也是收纳道具——建材页与工具页都放
        event.accept(ProMaidMod.COMPRESSION_BOX);
        // 排班表是管理道具不是建材，只进工具页（早期内部五十五：光效走 m_5812_，
        // 与手册同源——创造栏拿出来的即带附魔流光）
        if (key.equals(TAB_TOOLS_AND_UTILITIES)) {
            event.accept(ProMaidMod.SCHEDULE_BOOK);
            // 早期内部二百七十七：女仆药剂手册（管理道具，只进工具页）
            event.accept(ProMaidMod.BREW_MANUAL);
            // 早期内部六百六十七：武装拴绳（管理道具，只进工具页）
            event.accept(ProMaidMod.COMBAT_LEASH);
            // 早期内部：骑乘指挥棒（管理道具，只进工具页）
            event.accept(ProMaidMod.RIDE_BATON);
            // 早期内部：巡逻航图（管理道具，只进工具页）
            event.accept(ProMaidMod.PATROL_CHART);
            // 早期内部八百零四：饰品「大运」（佩戴用道具，只进工具页）
            event.accept(ProMaidMod.DA_YUN);
            // R1313：枪弹天使刷怪蛋（Boss 入口，只进工具页）
            event.accept(ProMaidMod.BULLET_ANGEL_SPAWN_EGG);
            // R1842：殉道之羽（彩蛋入口，创造页便于实机测试；生存只走祭坛合成）
            event.accept(ProMaidMod.MARTYR_FEATHER);
            // R1881：战斗 BGM 唱片（击败天使 50% 掉落，创造页便于试听）
            event.accept(ProMaidMod.ANGEL_BGM_DISC);
            // R1738：她的四门技能卷轴（装了铁魔法才进栏）
            if (net.minecraftforge.fml.ModList.get().isLoaded("irons_spellbooks")) {
                try {
                    for (net.minecraft.world.item.ItemStack scroll
                            : com.maidsmart.combat.MaidSpellCastCompat.issScrolls()) {
                        event.m_246267_(scroll, net.minecraft.world.item.CreativeModeTab
                                .TabVisibility.PARENT_AND_SEARCH_TABS);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("ISS卷轴进栏", t);
                }
            }
        }
    }
}
