package com.maidsmart.combat;

import com.maidsmart.angel.AngelAddonSupport;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R2049：三件专武的满附魔与内置附魔效果。
 *
 * <p>到手即写入满级附魔（不依赖附属注册的附魔），同时把专武最关键的附魔效果
 * 直接写在代码里：锋利/亡灵杀手/节肢杀手/穿刺/火焰附加/击退/致密/破甲/风爆。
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

    private static final Map<String, Enchantment> RESOLVED = new ConcurrentHashMap<>();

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

    /**
     * 把当前物品补成满附魔。已有同级或更高等级时不动，避免重复写入 NBT。
     *
     * @return 是否改写了物品
     */
    public static boolean ensureFullEnchants(ItemStack stack) {
        if (!isAngelWeapon(stack) && !isShield(stack)) {
            return false;
        }
        try {
            Map<Enchantment, Integer> map = new LinkedHashMap<>(EnchantmentHelper.m_44831_(stack));
            boolean[] changed = {false};
            if (isShield(stack)) {
                merge(map, SHIELD_EXTRA, changed);
            } else {
                if (isBow(stack)) {
                    // R2063：弓只承接弓附魔与耐久类；旧版本 ensureFullEnchants 写进去的近战附魔清掉，
                    // 避免被 1.21 的 modifyDamage 当成箭矢增伤，也保证“兼容所有弓附魔”的口径一致。
                    if (map.keySet().removeIf(enchantment -> !allowsEnchant(stack, enchantment))) {
                        changed[0] = true;
                    }
                } else {
                    merge(map, COMMON, changed);
                }
                if (isSpear(stack)) {
                    merge(map, SPEAR_EXTRA, changed);
                } else if (isMace(stack)) {
                    merge(map, MACE_EXTRA, changed);
                } else if (isTrident(stack)) {
                    merge(map, TRIDENT_EXTRA, changed);
                } else {
                    merge(map, BOW_EXTRA, changed);
                }
            }
            if (changed[0]) {
                EnchantmentHelper.m_44865_(map, stack);
            }
            return changed[0];
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.ensureFullEnchants", ignored);
            return false;
        }
    }

    private static void merge(Map<Enchantment, Integer> map, String[][] table, boolean[] changed) {
        for (String[] entry : table) {
            Enchantment enchantment = resolve(entry[0]);
            if (enchantment == null) {
                continue;
            }
            int level = Integer.parseInt(entry[1]);
            Integer old = map.get(enchantment);
            if (old == null || old < level) {
                map.put(enchantment, level);
                changed[0] = true;
            }
        }
    }

    /** 先找 minecraft 命名空间，再按注册名路径兜底匹配同名附魔。 */
    private static Enchantment resolve(String id) {
        Enchantment cached = RESOLVED.get(id);
        if (cached != null) {
            return cached;
        }
        Enchantment found = ForgeRegistries.ENCHANTMENTS.getValue(new ResourceLocation("minecraft", id));
        if (found == null) {
            for (Enchantment candidate : ForgeRegistries.ENCHANTMENTS) {
                ResourceLocation key = ForgeRegistries.ENCHANTMENTS.getKey(candidate);
                if (key != null && id.equals(key.m_135815_())) {
                    found = candidate;
                    break;
                }
            }
        }
        if (found != null) {
            RESOLVED.put(id, found);
        }
        return found;
    }

    /** R2063：铁砧/附魔台是否允许把该原版附魔打在专武上（弓仅弓附魔 + 耐久类）。 */
    public static boolean allowsEnchant(ItemStack stack, Enchantment enchantment) {
        if (stack == null || stack.m_41619_() || enchantment == null) {
            return false;
        }
        ResourceLocation key = ForgeRegistries.ENCHANTMENTS.getKey(enchantment);
        String path = key == null ? null : key.m_135815_();
        if (path == null) {
            return false;
        }
        if (isBow(stack)) {
            return "power".equals(path) || "punch".equals(path) || "flame".equals(path)
                    || "infinity".equals(path) || "unbreaking".equals(path)
                    || "mending".equals(path) || "vanishing_curse".equals(path);
        }
        if (isShield(stack)) {
            return "unbreaking".equals(path) || "mending".equals(path)
                    || "thorns".equals(path) || "vanishing_curse".equals(path);
        }
        if (isSpear(stack)) {
            return isCommonMeleeEnchant(path) || "impaling".equals(path)
                    || "loyalty".equals(path) || "channeling".equals(path)
                    || "riptide".equals(path) || isMaceExtraEnchant(path);
        }
        if (isTrident(stack)) {
            return isCommonMeleeEnchant(path) || "impaling".equals(path)
                    || "loyalty".equals(path) || "channeling".equals(path)
                    || "riptide".equals(path);
        }
        if (isMace(stack)) {
            return isCommonMeleeEnchant(path) || isMaceExtraEnchant(path);
        }
        return false;
    }

    private static boolean isCommonMeleeEnchant(String path) {
        return "sharpness".equals(path) || "smite".equals(path)
                || "bane_of_arthropods".equals(path) || "looting".equals(path)
                || "fire_aspect".equals(path) || "knockback".equals(path)
                || "sweeping_edge".equals(path) || "unbreaking".equals(path)
                || "mending".equals(path) || "vanishing_curse".equals(path);
    }

    private static boolean isMaceExtraEnchant(String path) {
        return "density".equals(path) || "breach".equals(path) || "wind_burst".equals(path);
    }

    public static int level(ItemStack stack, String id) {
        if (stack == null || stack.m_41619_() || id == null) {
            return 0;
        }
        try {
            for (Map.Entry<Enchantment, Integer> entry : EnchantmentHelper.m_44831_(stack).entrySet()) {
                ResourceLocation key = ForgeRegistries.ENCHANTMENTS.getKey(entry.getKey());
                if (key != null && id.equals(key.m_135815_())) {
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
            MobType type = target.m_6336_();
            if (type == MobType.f_21641_) {
                bonus += 2.5F * missingLevel(stack, "smite", MAX_SMITE);
            }
            if (type == MobType.f_21642_) {
                bonus += 2.5F * missingLevel(stack, "bane_of_arthropods", MAX_BANE);
            }
            if ((isSpear(stack) || isTrident(stack)) && type == MobType.f_21644_) {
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

    /** 1.20.1 没有原生重锤致密结算：专武内置至少满级致密；铁砧更高等级按实际等级结算。 */
    public static float maceDensityBonus(ItemStack stack, float fall) {
        if (!isMace(stack) || fall <= 0.0F) {
            return 0.0F;
        }
        int lv = Math.max(MAX_DENSITY, Math.max(0, level(stack, "density")));
        return Math.min(fall, 8.0F) * 0.5F * lv;
    }

    public static float maceDensityTotalBonus(ItemStack stack, float fall) {
        return maceDensityBonus(stack, fall);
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
        if (target == null || target.m_9236_().f_46443_) {
            return;
        }
        if (!isSpear(stack) && !isMace(stack) && !isTrident(stack)) {
            return;
        }
        int lv = Math.max(MAX_FIRE_ASPECT, Math.max(0, level(stack, "fire_aspect")));
        target.m_20254_(lv * 4);
    }

    /**
     * R2063：1.20.1 没有原版破甲——按有效等级（至少内置 4 级，铁砧更高则取更高）
     * 折算护甲前伤害，让破甲 IV 及以上真正生效。
     */
    public static float applyBreachEffective(float amount, LivingEntity target, ItemStack stack) {
        if (target == null || amount <= 0.0F) {
            return amount;
        }
        int effective = Math.max(MAX_BREACH, Math.max(0, level(stack, "breach")));
        try {
            float armor = target.m_21230_();
            if (armor <= 0.0F) {
                return amount;
            }
            float toughness = (float) target.m_21133_(Attributes.f_22285_);
            float desired = afterArmor(amount, armor, toughness, effective);
            float current = afterArmor(amount, armor, toughness, 0);
            if (desired <= current + 1.0E-4F || current <= 1.0E-5F) {
                return amount;
            }
            float adjusted = amount * (desired / current);
            for (int i = 0; i < 5; i++) {
                float now = afterArmor(adjusted, armor, toughness, 0);
                if (now <= 1.0E-5F) {
                    break;
                }
                adjusted *= desired / now;
            }
            return Math.max(amount, adjusted);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponEnchants.applyBreachEffective", ignored);
            return amount;
        }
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
            float armor = target.m_21230_();
            if (armor <= 0.0F) {
                return amount;
            }
            float toughness = (float) target.m_21133_(Attributes.f_22285_);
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
        float effectiveness = Mth.m_14036_(armor - damage / denominator, armor * 0.2F, 20.0F) / 25.0F;
        effectiveness = Mth.m_14036_(effectiveness - 0.15F * breachLevel, 0.0F, 1.0F);
        return damage * (1.0F - effectiveness);
    }
}
