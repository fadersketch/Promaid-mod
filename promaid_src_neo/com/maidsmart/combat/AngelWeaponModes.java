package com.maidsmart.combat;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * R2063：专武矛/重锤特殊模式（潜行 + 右键切换）与重锤特殊模式 AOE。
 * 数据写入物品 CUSTOM_DATA 组件，与专武弓的 AngelRapid 标记同口径。
 */
public final class AngelWeaponModes {

    private static final String TAG_SPEAR_PASS = "AngelSpearPass";
    private static final String TAG_MACE_SPECIAL = "AngelMaceSpecial";
    private static final String TAG_TRIDENT_TIDE = "AngelTridentTide";
    /** R2106：守望之盾·萨赫利尔「守望」模式（默认开启，NBT 显式 false 才关闭）。 */
    private static final String TAG_SHIELD_AEGIS = "AngelShieldAegis";
    public static final int MACE_SPECIAL_COOLDOWN_TICKS = 60;
    public static final double MACE_AOE_RADIUS = 3.5D;
    public static final double SPEAR_LUNGE_POWER = 0.65D;
    private static final ResourceLocation MACE_ATTACK_SPEED_ID =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_mace_special_speed");
    private static final ThreadLocal<Integer> AOE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private AngelWeaponModes() {
    }

    private static boolean readFlag(ItemStack stack, String key) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            CustomData data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            return data != null && data.copyTag().getBoolean(key);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponModes.readFlag", ignored);
            return false;
        }
    }

    private static void writeFlag(ItemStack stack, String key, boolean value) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        try {
            CustomData data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            CompoundTag tag = data == null ? new CompoundTag() : data.copyTag();
            tag.putBoolean(key, value);
            stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, CustomData.of(tag));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponModes.writeFlag", ignored);
        }
    }

    public static boolean isSpearPass(ItemStack stack) {
        return readFlag(stack, TAG_SPEAR_PASS);
    }

    public static void setSpearPass(ItemStack stack, boolean value) {
        writeFlag(stack, TAG_SPEAR_PASS, value);
    }

    public static boolean toggleSpearPass(ItemStack stack) {
        boolean value = !isSpearPass(stack);
        setSpearPass(stack, value);
        return value;
    }

    public static boolean isMaceSpecial(ItemStack stack) {
        return readFlag(stack, TAG_MACE_SPECIAL);
    }

    public static void setMaceSpecial(ItemStack stack, boolean value) {
        writeFlag(stack, TAG_MACE_SPECIAL, value);
    }

    public static boolean toggleMaceSpecial(ItemStack stack) {
        boolean value = !isMaceSpecial(stack);
        setMaceSpecial(stack, value);
        return value;
    }

    /** R2065：专武三叉戟「潮汐模式」标记（右键即时无冷却突进 + 潮汐祝福）。 */
    public static boolean isTridentTide(ItemStack stack) {
        return readFlag(stack, TAG_TRIDENT_TIDE);
    }

    public static void setTridentTide(ItemStack stack, boolean value) {
        writeFlag(stack, TAG_TRIDENT_TIDE, value);
    }

    public static boolean toggleTridentTide(ItemStack stack) {
        boolean value = !isTridentTide(stack);
        setTridentTide(stack, value);
        return value;
    }

    /** R2106：守望之盾特殊模式「守望」——默认开启（NBT 无标记视为守望）。 */
    public static boolean isShieldAegis(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            CustomData data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            if (data == null) {
                return true;
            }
            CompoundTag tag = data.copyTag();
            return !tag.contains(TAG_SHIELD_AEGIS) || tag.getBoolean(TAG_SHIELD_AEGIS);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelWeaponModes.isShieldAegis", ignored);
            return false;
        }
    }

    public static void setShieldAegis(ItemStack stack, boolean value) {
        writeFlag(stack, TAG_SHIELD_AEGIS, value);
    }

    public static boolean toggleShieldAegis(ItemStack stack) {
        boolean value = !isShieldAegis(stack);
        setShieldAegis(stack, value);
        return value;
    }

    public static String modeSignature(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        if (AngelWeaponEnchants.isBow(stack)) {
            return AngelBowItem.isRapid(stack) ? "bow:rapid" : "bow:normal";
        }
        if (AngelWeaponEnchants.isSpear(stack)) {
            return isSpearPass(stack) ? "spear:sunder" : "spear:normal";
        }
        if (AngelWeaponEnchants.isMace(stack)) {
            return isMaceSpecial(stack) ? "mace:special" : "mace:normal";
        }
        if (AngelWeaponEnchants.isTrident(stack)) {
            return isTridentTide(stack) ? "trident:tide" : "trident:normal";
        }
        if (AngelWeaponEnchants.isShield(stack)) {
            return isShieldAegis(stack) ? "shield:aegis" : "shield:normal";
        }
        return null;
    }

    public static int maceStormCooldownTicks(ItemStack stack) {
        return isMaceSpecial(stack) ? MACE_SPECIAL_COOLDOWN_TICKS
                : AngelMaceItem.STORM_COOLDOWN_TICKS;
    }

    public static boolean isSpearPassActive(Player player) {
        return player != null && (isSpearPassWeapon(player.getMainHandItem())
                || isSpearPassWeapon(player.getOffhandItem()));
    }

    private static boolean isSpearPassWeapon(ItemStack stack) {
        return AngelWeaponEnchants.isSpear(stack) && isSpearPass(stack);
    }

    public static void updateMaceAttackSpeed(Player player) {
        if (player == null) {
            return;
        }
        AttributeInstance speed = player.getAttribute(Attributes.ATTACK_SPEED);
        if (speed == null) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        boolean active = held.getItem() instanceof AngelMaceItem && isMaceSpecial(held);
        AttributeModifier existing = speed.getModifier(MACE_ATTACK_SPEED_ID);
        if (active) {
            if (existing == null) {
                speed.addTransientModifier(new AttributeModifier(MACE_ATTACK_SPEED_ID,
                        1024.0D, AttributeModifier.Operation.ADD_VALUE));
                if (!player.level().isClientSide) {
                    player.resetAttackStrengthTicker();
                }
            }
        } else if (existing != null) {
            speed.removeModifier(MACE_ATTACK_SPEED_ID);
        }
    }

    public static void broadcastModeSwitch(Level level, Player player, String weapon, boolean active) {
        String key;
        if ("spear".equals(weapon)) {
            key = active ? "message.maid_smart.angel_spear.mode_pass"
                    : "message.maid_smart.angel_spear.mode_normal";
        } else if ("trident".equals(weapon)) {
            key = active ? "message.maid_smart.angel_trident.mode_tide"
                    : "message.maid_smart.angel_trident.mode_normal";
        } else if ("shield".equals(weapon)) {
            key = active ? "message.maid_smart.angel_shield.mode_aegis"
                    : "message.maid_smart.angel_shield.mode_normal";
        } else {
            key = active ? "message.maid_smart.angel_mace.mode_special"
                    : "message.maid_smart.angel_mace.mode_normal";
        }
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(key), true);
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        server.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP,
                SoundSource.PLAYERS, 1.0F, active ? 1.5F : 0.85F);
        double x = player.getX();
        double y = player.getY() + 0.95D;
        double z = player.getZ();
        for (int i = 0; i < 18; i++) {
            double a = Math.PI * 2.0D * i / 18.0D;
            server.sendParticles(ParticleTypes.END_ROD,
                    x + Math.cos(a) * 0.75D, y + (i % 2) * 0.12D,
                    z + Math.sin(a) * 0.75D, 1, 0.02D, 0.02D, 0.02D, 0.01D);
        }
        server.sendParticles(active ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.CLOUD,
                x, y + 0.2D, z, active ? 16 : 10, 0.35D, 0.25D, 0.35D, 0.04D);
        // R2065：模式切换改用客户端弓同款抬武翻转动画，不再触发原版攻击挥手。
    }

    public static boolean isAoeInProgress() {
        return AOE_DEPTH.get() > 0;
    }

    public static void applyMaceAoe(ServerLevel level, LivingEntity attacker, LivingEntity primary,
                                    ItemStack stack, float damage) {
        if (level == null || attacker == null || primary == null || damage <= 0.0F
                || !isMaceSpecial(stack) || AOE_DEPTH.get() > 0) {
            return;
        }
        AOE_DEPTH.set(1);
        try {
            DamageSource source = attacker instanceof Player player
                    ? level.damageSources().playerAttack(player)
                    : level.damageSources().mobAttack(attacker);
            AABB box = primary.getBoundingBox().inflate(MACE_AOE_RADIUS);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, box)) {
                if (target == attacker || target == primary || !target.isAlive()
                        || target.isSpectator() || target == attacker.getVehicle()
                        || isFriendly(attacker, target)) {
                    continue;
                }
                float dmg = net.minecraft.world.item.enchantment.EnchantmentHelper.modifyDamage(
                                level, stack, target, source, damage)
                        + AngelWeaponEnchants.intrinsicDamageBonus(stack, target);
                dmg = AngelWeaponEnchants.applyBreachToPreArmorDamage(dmg, target,
                        AngelWeaponEnchants.level(stack, "breach"),
                        AngelWeaponEnchants.MAX_BREACH);
                if (target.hurt(source, dmg)) {
                    AngelWeaponEnchants.applyMissingFireAspect(target, stack);
                }
            }
        } finally {
            AOE_DEPTH.set(0);
        }
    }

    private static boolean isFriendly(LivingEntity attacker, LivingEntity target) {
        if (target instanceof TamableAnimal tamable && tamable.getOwner() == attacker) {
            return true;
        }
        if (attacker instanceof Player p1 && target instanceof Player p2
                && !p1.canHarmPlayer(p2)) {
            return true;
        }
        return attacker instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && FriendlyFireGuard.isFriendly(maid, target);
    }
}
