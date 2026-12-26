package com.maidsmart.angel;

import com.maidsmart.combat.MaidSpellCastCompat;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.SpearCoreCompat;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

/**
 * R2015：枪弹天使的「附属模组运行时探测 + 缺附属替代逻辑」统一入口。
 *
 * <p>探针只读取注册表/模组列表，不硬依赖任何附属类；服务器启动时由
 * {@link AngelRules} 打一行「附属探测」日志，说明每个附属是存在还是走内置替代。
 * 替代逻辑本身分散在各自链路里（长矛：{@link SpearCoreCompat} + 内置替代长矛；
 * 重锤/风弹：{@code MaidMaceSmashBehavior} 的标记识别；枪械：霜翼/弓；法术：零依赖
 * 龙卷风与满配弓）。
 */
public final class AngelAddonSupport {

    public static final String MOD_SPEAR_CORE = "spearcore";
    public static final String MOD_TRIALS = "trials";
    public static final String MOD_MAID_SPELL = MaidSpellCastCompat.MOD_ID;
    public static final String MOD_IRONS = "irons_spellbooks";
    public static final String MOD_TACZ = "tacz";

    /** 内置替代长矛的注册名（maid_smart:fallback_spear）。 */
    public static final String FALLBACK_SPEAR_PATH = "fallback_spear";
    /** R2043：内置移植三件武器（天使专武）的注册名。 */
    public static final String CUSTOM_SPEAR_PATH = "angel_spear";
    public static final String CUSTOM_MACE_PATH = "angel_mace";
    public static final String CUSTOM_BOW_PATH = "angel_bow";
    /** R2065：第四件天使专武（逆潮之戟 · 涅瑞尔）。 */
    public static final String CUSTOM_TRIDENT_PATH = "angel_trident";
    /** R2106：第五件天使专武（守望之盾 · 萨赫利尔）。 */
    public static final String CUSTOM_SHIELD_PATH = "angel_shield";
    /** R2017：内置替代重锤、风弹、法术书与万法饰品的注册名/前缀。 */
    public static final String FALLBACK_MACE_PATH = "fallback_mace";
    public static final String FALLBACK_WIND_CHARGE_PATH = "fallback_wind_charge";
    public static final String FALLBACK_SPELL_BOOK_PATH = "fallback_spell_book";
    public static final String FALLBACK_TRINKET_PREFIX = "fallback_";
    public static final String DREAM_CAT_CRYSTAL = "dream_cat_crystal";
    /** R2017：与 AngelLoadout.MAIDSPELL_TRINKETS 同序，启动时注册同名 fallback 物品。 */
    public static final String[] FALLBACK_TRINKET_IDS = {
            "spell_enhancement_core", "spell_overlimit_core", "spell_range_table", "blue_note",
            "quick_chant_ring", "arc_cross", "chaos_book", "soul_book", "flow_core",
            "spring_ring", "double_heart_chain", "bleeding_heart", "rock_crystal",
            "sliver_cercis", "floating_fox_leaf", "molten_fox_leaf", "wound_rime_blade",
            "anchor_core", "staranchor_pearl", "dream_cat_crystal", "spring_bloom_return"};

    /** 缺原生重锤时的标记（保留给跨树/整合包兼容）。 */
    public static final String TAG_FALLBACK_MACE = "PromaidFallbackMace";
    /** 缺原生风弹时的标记。 */
    public static final String TAG_FALLBACK_WIND_CHARGE = "PromaidFallbackWindCharge";

    private AngelAddonSupport() {
    }

    public static boolean hasNativeSpearCore() {
        return SpearCoreCompat.hasNativeSpear();
    }

    public static boolean hasNativeMace() {
        return !item("minecraft", "mace").isEmpty() || !item("trials", "mace").isEmpty();
    }

    public static boolean hasNativeWindCharge() {
        return !item("minecraft", "wind_charge").isEmpty() || !item("trials", "wind_charge").isEmpty();
    }

    public static boolean hasTacz() {
        return ModList.get().isLoaded(MOD_TACZ);
    }

    public static boolean hasIronsSpellbooks() {
        return ModList.get().isLoaded(MOD_IRONS);
    }

    public static boolean hasMaidSpell() {
        return ModList.get().isLoaded(MOD_MAID_SPELL) && MaidSpellCastCompat.available();
    }

    public static boolean isFallbackSpear(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return id != null && "maid_smart".equals(id.getNamespace())
                    && FALLBACK_SPEAR_PATH.equals(id.getPath());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.isFallbackSpear", ignored);
            return false;
        }
    }

    /** R2043：是否为内置移植长矛（破晓之矛 · 赫莱昂）。 */
    public static boolean isCustomAngelSpear(ItemStack stack) {
        return isFallbackPath(stack, CUSTOM_SPEAR_PATH);
    }

    /** R2043：是否为内置移植重锤（宣判之锤 · 迦铎尔）。 */
    public static boolean isCustomAngelMace(ItemStack stack) {
        return isFallbackPath(stack, CUSTOM_MACE_PATH);
    }

    /** R2043：是否为内置移植弓（圣咏之弓 · 瑟弥雅）。 */
    public static boolean isCustomAngelBow(ItemStack stack) {
        return isFallbackPath(stack, CUSTOM_BOW_PATH);
    }

    /** R2065：是否为内置专武三叉戟（逆潮之戟 · 涅瑞尔）。 */
    public static boolean isCustomAngelTrident(ItemStack stack) {
        return isFallbackPath(stack, CUSTOM_TRIDENT_PATH);
    }

    /** R2106：是否为内置专武盾牌（守望之盾 · 萨赫利尔）。 */
    public static boolean isCustomAngelShield(ItemStack stack) {
        return isFallbackPath(stack, CUSTOM_SHIELD_PATH);
    }

    public static ItemStack markFallbackMace(ItemStack stack) {
        return mark(stack, TAG_FALLBACK_MACE);
    }

    public static boolean isFallbackMace(ItemStack stack) {
        return marked(stack, TAG_FALLBACK_MACE) || isFallbackPath(stack, FALLBACK_MACE_PATH);
    }

    public static ItemStack markFallbackWindCharge(ItemStack stack) {
        return mark(stack, TAG_FALLBACK_WIND_CHARGE);
    }

    public static boolean isFallbackWindCharge(ItemStack stack) {
        return marked(stack, TAG_FALLBACK_WIND_CHARGE)
                || isFallbackPath(stack, FALLBACK_WIND_CHARGE_PATH);
    }

    /** R2017：内置替代法术书（缺铁魔法时替代 netherite/iron spell book）。 */
    public static boolean isFallbackSpellBook(ItemStack stack) {
        return isFallbackPath(stack, FALLBACK_SPELL_BOOK_PATH);
    }

    /** R2017：内置替代饰品/梦云水晶的注册路径。 */
    public static String fallbackTrinketPath(String id) {
        return FALLBACK_TRINKET_PREFIX + id;
    }

    public static boolean isFallbackDreamCatCrystal(ItemStack stack) {
        return isFallbackTrinket(stack, DREAM_CAT_CRYSTAL);
    }

    public static boolean isFallbackTrinket(ItemStack stack, String id) {
        return id != null && isFallbackPath(stack, fallbackTrinketPath(id));
    }

    private static boolean isFallbackPath(ItemStack stack, String path) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return id != null && "maid_smart".equals(id.getNamespace())
                    && path.equals(id.getPath());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.isFallbackPath", ignored);
            return false;
        }
    }

    /** R2017：背包 / 双手里有没有内置法术书（原生施法引擎据此判断她带没带书）。 */
    public static boolean hasFallbackSpellBook(EntityMaid maid) {
        return countFallbackSpellBooks(maid) > 0;
    }

    public static int countFallbackSpellBooks(EntityMaid maid) {
        if (maid == null) {
            return 0;
        }
        int n = 0;
        try {
            if (isFallbackSpellBook(maid.getMainHandItem())) {
                n++;
            }
            if (isFallbackSpellBook(maid.getOffhandItem())) {
                n++;
            }
            var inv = maid.getMaidInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isFallbackSpellBook(inv.getStackInSlot(i))) {
                    n++;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.countFallbackSpellBooks", ignored);
        }
        return n;
    }

    private static ItemStack mark(ItemStack stack, String key) {
        if (stack == null || stack.isEmpty()) {
            return stack;
        }
        try {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            CompoundTag tag = data == null ? new CompoundTag() : data.copyTag();
            tag.putBoolean(key, true);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.mark", ignored);
        }
        return stack;
    }

    private static boolean marked(ItemStack stack, String key) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            return data != null && data.copyTag().getBoolean(key);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.marked", ignored);
            return false;
        }
    }

    private static ItemStack item(String namespace, String path) {
        try {
            Item item = BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath(namespace, path));
            return item == null ? ItemStack.EMPTY : new ItemStack(item);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.item", ignored);
            return ItemStack.EMPTY;
        }
    }

    /** 服务器启动时打一行环境画像；失败不影响玩法。 */
    public static void logProfile() {
        try {
            String spear = hasNativeSpearCore() ? "有" : "缺→内置替代长矛+内置命中";
            String trials;
            boolean mace = hasNativeMace();
            boolean wind = hasNativeWindCharge();
            if (mace && wind) {
                trials = "有";
            } else if (!mace && !wind) {
                trials = "缺→内置重锤/风弹物品";
            } else if (!mace) {
                trials = "部分→内置重锤物品";
            } else {
                trials = "部分→内置风弹物品";
            }
            boolean tacz = hasTacz();
            int packs = tacz ? AngelRules.addonPackCount() : 0;
            String gun = tacz
                    ? "有(附属枪包=" + packs + "；6/8/9霜翼、7弓"
                            + (packs > 0 ? "，浮游炮用附属枪" : "") + ")"
                    : "缺→6/8/9霜翼、7弓、浮游炮弓模式";
            String spell = hasMaidSpell()
                    ? "就绪"
                    : "缺→内置原生施法引擎（天使圣咏8式）+内置法术书/饰品";
            String irons = hasIronsSpellbooks()
                    ? "有"
                    : "缺→内置法术书与原生施法（玩家卷轴与ISS注册跳过）";
            PromaidLog.log("附属探测", "长矛核心=" + spear
                    + " | 试炼密室=" + trials
                    + " | 枪械外模=" + gun
                    + " | 万法皆通=" + spell
                    + " | 铁魔法=" + irons);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAddonSupport.logProfile", t);
        }
    }
}
