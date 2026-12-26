package com.maidsmart.combat;

import com.maidsmart.angel.AngelAddonSupport;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;

import java.util.Map;

/**
 * R2049：三件专武的满附魔与内置附魔效果。
 *
 * <p>到手即写入满级附魔，同时把专武最关键的附魔效果直接写在代码里：
 * 锋利/亡灵杀手/节肢杀手/穿刺/火焰附加/击退/致密/破甲/风爆。
 * 若物品上已有同名附魔，按等级差只补缺少的部分，避免与原生附魔重复结算。
 */
public final class AngelWeaponEnchants {

    public static final int MAX_SHARPNESS = 5;
    public static final int MAX_SMITE = 5;
    public static final int MAX_BANE = 5;
    public static final int MAX_IMPALING = 5;
    public static final int MAX_FIRE_ASPECT = 2;
    public static final int MAX_KNOCKBACK = 2;
    public static final int MAX_DENSITY = 5;
    public static final int MAX_BREACH = 4;
    public static final int MAX_WIND_BURST = 3;

    private static final String[][] COMMON = {
            {"sharpness", "5"}, {"smite", "5"}, {"bane_of_arthropods", "5"},
            {"looting", "3"}, {"fire_aspect", "2"}, {"knockback", "2"},
            {"sweeping_edge", "3"}, {"unbreaking", "3"}, {"mending", "1"}};
    private static final String[][] SPEAR_EXTRA = {
            {"density", "5"}, {"breach", "4"}, {"wind_burst", "3"},
            {"impaling", "5"}, {"loyalty", "3"}, {"channeling", "1"}, {"riptide", "3"}};
    private static final String[][] MACE_EXTRA = {
            {"density", "5"}, {"breach", "4"}, {"wind_burst", "3"}};
    private static final String[][] TRIDENT_EXTRA = {
            {"impaling", "5"}, {"loyalty", "3"}, {"channeling", "1"}, {"riptide", "3"}};
    private static final String[][] BOW_EXTRA = {
            {"piercing", "4"}, {"power", "5"}, {"punch", "2"}, {"infinity", "1"},
            {"unbreaking", "3"}, {"mending", "1"}};
    /** R2106：守望之盾·萨赫利尔的满附魔（耐久/经验修补/荆棘，与天使副手盾同口径）。 */
    private static final String[][] SHIELD_EXTRA = {
            {"unbreaking", "3"}, {"mending", "1"}, {"thorns", "3"}};

    private AngelWeaponEnchants() {
    }

    public static boolean isSpear(ItemStack stack) {
        return AngelAddonSupport.isCustomAngelSpear(stack);
    }

    public static boolean isMace(ItemStack stack) {
        return AngelAddonSupport.isCustomAngelMace(stack);
    }

    public static boolean isBow(ItemStack stack) {
        return AngelAddonSupport.isCustomAngelBow(stack);
    }

    /** R2065：专武三叉戟（逆潮之戟 · 涅瑞尔）。 */
    public static boolean isTrident(ItemStack stack) {
        return AngelAddonSupport.isCustomAngelTrident(stack);
    }

    /** R2106：专武盾牌（守望之盾 · 萨赫利尔）。 */
    public static boolean isShield(ItemStack stack) {
        return AngelAddonSupport.isCustomAngelShield(stack);
    }

    public static boolean isAngelWeapon(ItemStack stack) {
        return isSpear(stack) || isMace(stack) || isBow(stack) || isTrident(stack);
    }

    public static boolean ensureFullEnchants(ItemStack stack, Level level) {
        return level != null && ensureFullEnchants(stack, level.registryAccess());
    }

    /**
     * 把当前物品补成满附魔。已有同级或更高等级时不动，避免重复写入组件。
     *
     * @return 是否改写了物品
     */
    public static boolean ensureFullEnchants(ItemStack stack, HolderLookup.Provider registries) {
        if ((!isAngelWeapon(stack) && !isShield(stack)) || registries == null) {
            return false;
        }
        try {
            HolderLookup.RegistryLookup<Enchantment> lookup =
                    registries.lookupOrThrow(Registries.ENCHANTMENT);
            ItemEnchantments current = stack.getOrDefault(DataComponents.ENCHANTMENTS,
                    ItemEnchantments.EMPTY);
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(current);
            boolean[] changed = {false};
            if (isShield(stack)) {
                merge(mutable, lookup, SHIELD_EXTRA, changed);
            } else {
                if (isBow(stack)) {
                    // R2063：弓只承接弓附魔与耐久类；旧版本写进去的近战附魔清掉，
                    // 避免 modifyDamage 把锋利等当成箭矢增伤。
                    boolean[] removed = {false};
                    mutable.removeIf(holder -> {
                        var key = holder.unwrapKey();
                        boolean allowed = key.isPresent()
                                && isBowEnchantPath(key.get().location().getPath());
                        if (!allowed) {
                            removed[0] = true;
                        }
                        return !allowed;
                    });
                    if (removed[0]) {
                        changed[0] = true;
                    }
                } else {
                    merge(mutable, lookup, COMMON, changed);
                }
                if (isSpear(stack)) {
                    merge(mutable, lookup, SPEAR_EXTRA, changed);
                } else if (isMace(stack)) {
                    merge(mutable, lookup, MACE_EXTRA, changed);
                } else if (isTrident(stack)) {
                    merge(mutable, lookup, TRIDENT_EXTRA, changed);
                } else {
                    merge(mutable, lookup, BOW_EXTRA, changed);
                }
            }
            if (changed[0]) {
                EnchantmentHelper.setEnchantments(stack, mutable.toImmutable());
            }
            return changed[0];
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.ensureFullEnchants", ignored);
            return false;
        }
    }

    private static void merge(ItemEnchantments.Mutable mutable,
                              HolderLookup.RegistryLookup<Enchantment> lookup,
                              String[][] table, boolean[] changed) {
        for (String[] entry : table) {
            Holder<Enchantment> holder = lookup.get(ResourceKey.create(Registries.ENCHANTMENT,
                    ResourceLocation.fromNamespaceAndPath("minecraft", entry[0]))).orElse(null);
            if (holder == null) {
                continue;
            }
            int level = Integer.parseInt(entry[1]);
            if (mutable.getLevel(holder) < level) {
                mutable.set(holder, level);
                changed[0] = true;
            }
        }
    }

    private static boolean isBowEnchantPath(String path) {
        return "power".equals(path) || "punch".equals(path) || "flame".equals(path)
                || "infinity".equals(path) || "unbreaking".equals(path)
                || "mending".equals(path) || "vanishing_curse".equals(path);
    }

    public static float maceDensityTotalBonus(ItemStack stack, float fall) {
        if (!isMace(stack) || fall <= 0.0F) {
            return 0.0F;
        }
        int lv = Math.max(MAX_DENSITY, Math.max(0, level(stack, "density")));
        return fall * 0.5F * lv;
    }

    public static int level(ItemStack stack, String id) {
        if (stack == null || stack.isEmpty() || id == null) {
            return 0;
        }
        try {
            for (Map.Entry<Holder<Enchantment>, Integer> entry : stack.getEnchantments().entrySet()) {
                var key = entry.getKey().unwrapKey();
                if (key.isPresent() && id.equals(key.get().location().getPath())) {
                    return entry.getValue();
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.level", ignored);
        }
        return 0;
    }

    public static int missingLevel(ItemStack stack, String id, int max) {
        int have = Math.min(max, Math.max(0, level(stack, id)));
        return Math.max(0, max - have);
    }

    /** 专武内置近战伤害附魔的缺口（锋利/亡灵杀手/节肢杀手/穿刺）。 */
    public static float intrinsicDamageBonus(ItemStack stack, LivingEntity target) {
        if (stack == null || target == null || !isAngelWeapon(stack)) {
            return 0.0F;
        }
        if (!isSpear(stack) && !isMace(stack) && !isTrident(stack)) {
            return 0.0F;
        }
        try {
            float bonus = 0.0F;
            int sharp = Math.min(MAX_SHARPNESS, Math.max(0, level(stack, "sharpness")));
            bonus += sharpnessBonus(MAX_SHARPNESS) - sharpnessBonus(sharp);
            if (target.getType().is(EntityTypeTags.SENSITIVE_TO_SMITE)) {
                bonus += 2.5F * missingLevel(stack, "smite", MAX_SMITE);
            }
            if (target.getType().is(EntityTypeTags.SENSITIVE_TO_BANE_OF_ARTHROPODS)) {
                bonus += 2.5F * missingLevel(stack, "bane_of_arthropods", MAX_BANE);
            }
            if ((isSpear(stack) || isTrident(stack))
                    && target.getType().is(EntityTypeTags.SENSITIVE_TO_IMPALING)) {
                bonus += 2.5F * missingLevel(stack, "impaling", MAX_IMPALING);
            }
            return bonus;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.intrinsicDamageBonus", ignored);
            return 0.0F;
        }
    }

    private static float sharpnessBonus(int level) {
        return level <= 0 ? 0.0F : 0.5F * level + 0.5F;
    }

    public static int missingKnockback(ItemStack stack) {
        if (!isSpear(stack) && !isMace(stack) && !isTrident(stack)) {
            return 0;
        }
        return missingLevel(stack, "knockback", MAX_KNOCKBACK);
    }

    public static int missingFireAspect(ItemStack stack) {
        if (!isSpear(stack) && !isMace(stack) && !isTrident(stack)) {
            return 0;
        }
        return missingLevel(stack, "fire_aspect", MAX_FIRE_ASPECT);
    }

    /** 原生致密已实际附魔时由原版 MaceItem 结算；这里只补缺少的等级。 */
    public static float maceDensityMissingBonus(ItemStack stack, float fall) {
        if (!isMace(stack) || fall <= 0.0F) {
            return 0.0F;
        }
        int missing = missingLevel(stack, "density", MAX_DENSITY);
        return missing <= 0 ? 0.0F : fall * 0.5F * missing;
    }

    public static int effectiveWindBurstLevel(ItemStack stack) {
        int actual = Math.max(0, level(stack, "wind_burst"));
        if (isMace(stack)) {
            return Math.max(actual, MAX_WIND_BURST);
        }
        return actual;
    }

    /** 命中后保证满级火焰附魔（附魔重复触发只刷新燃烧时长，不会叠加数值）。 */
    public static void applyMissingFireAspect(LivingEntity target, ItemStack stack) {
        if (target == null || target.level().isClientSide) {
            return;
        }
        if (!isSpear(stack) && !isMace(stack) && !isTrident(stack)) {
            return;
        }
        int lv = Math.max(MAX_FIRE_ASPECT, Math.max(0, level(stack, "fire_aspect")));
        target.igniteForSeconds(lv * 4.0F);
    }

    /**
     * 按目标护甲/韧性把护甲前伤害折成「满级破甲」应有的护甲前数值。
     * 只补 actualLevel 与 desiredLevel 之间的差额；目标没有护甲时原样返回。
     */
    public static float applyBreachToPreArmorDamage(float amount, LivingEntity target,
                                                    int actualLevel, int desiredLevel) {
        if (target == null || amount <= 0.0F || desiredLevel <= 0) {
            return amount;
        }
        int actual = Math.max(0, Math.min(desiredLevel, actualLevel));
        if (actual >= desiredLevel) {
            return amount;
        }
        try {
            float armor = target.getArmorValue();
            if (armor <= 0.0F) {
                return amount;
            }
            float toughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
            float desired = afterArmor(amount, armor, toughness, desiredLevel);
            float current = afterArmor(amount, armor, toughness, actual);
            if (desired <= current + 1.0E-4F || current <= 1.0E-5F) {
                return amount;
            }
            float adjusted = amount * (desired / current);
            for (int i = 0; i < 5; i++) {
                float now = afterArmor(adjusted, armor, toughness, actual);
                if (now <= 1.0E-5F) {
                    break;
                }
                adjusted *= desired / now;
            }
            return Math.max(amount, adjusted);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.applyBreachToPreArmorDamage", ignored);
            return amount;
        }
    }

    private static float afterArmor(float damage, float armor, float toughness, int breachLevel) {
        float denominator = 2.0F + toughness / 4.0F;
        float effectiveness = Mth.clamp(armor - damage / denominator, armor * 0.2F, 20.0F) / 25.0F;
        effectiveness = Mth.clamp(effectiveness - 0.15F * breachLevel, 0.0F, 1.0F);
        return damage * (1.0F - effectiveness);
    }
}
