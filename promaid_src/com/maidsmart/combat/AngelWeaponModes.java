package com.maidsmart.combat;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/**
 * R2063：专武矛/重锤特殊模式（潜行 + 右键切换）与重锤特殊模式 AOE。
 * 数据直接写入物品 NBT，与专武弓的 AngelRapid 标记同口径。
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
    private static final UUID MACE_ATTACK_SPEED_ID =
            UUID.fromString("c4a3b2d1-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final ThreadLocal<Integer> AOE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private AngelWeaponModes() {
    }

    public static boolean isSpearPass(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        CompoundTag tag = stack.m_41783_();
        return tag != null && tag.m_128471_(TAG_SPEAR_PASS);
    }

    public static void setSpearPass(ItemStack stack, boolean value) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        stack.m_41784_().m_128379_(TAG_SPEAR_PASS, value);
    }

    public static boolean toggleSpearPass(ItemStack stack) {
        boolean value = !isSpearPass(stack);
        setSpearPass(stack, value);
        return value;
    }

    public static boolean isMaceSpecial(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        CompoundTag tag = stack.m_41783_();
        return tag != null && tag.m_128471_(TAG_MACE_SPECIAL);
    }

    public static void setMaceSpecial(ItemStack stack, boolean value) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        stack.m_41784_().m_128379_(TAG_MACE_SPECIAL, value);
    }

    public static boolean toggleMaceSpecial(ItemStack stack) {
        boolean value = !isMaceSpecial(stack);
        setMaceSpecial(stack, value);
        return value;
    }

    /** R2065：专武三叉戟「潮汐模式」标记（右键即时无冷却突进 + 潮汐祝福）。 */
    public static boolean isTridentTide(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        CompoundTag tag = stack.m_41783_();
        return tag != null && tag.m_128471_(TAG_TRIDENT_TIDE);
    }

    public static void setTridentTide(ItemStack stack, boolean value) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        stack.m_41784_().m_128379_(TAG_TRIDENT_TIDE, value);
    }

    public static boolean toggleTridentTide(ItemStack stack) {
        boolean value = !isTridentTide(stack);
        setTridentTide(stack, value);
        return value;
    }

    /** R2106：守望之盾特殊模式「守望」——默认开启（NBT 无标记视为守望）。 */
    public static boolean isShieldAegis(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        CompoundTag tag = stack.m_41783_();
        return tag == null || !tag.m_128441_(TAG_SHIELD_AEGIS)
                || tag.m_128471_(TAG_SHIELD_AEGIS);
    }

    public static void setShieldAegis(ItemStack stack, boolean value) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        stack.m_41784_().m_128379_(TAG_SHIELD_AEGIS, value);
    }

    public static boolean toggleShieldAegis(ItemStack stack) {
        boolean value = !isShieldAegis(stack);
        setShieldAegis(stack, value);
        return value;
    }

    /** 客户端观察模式变化用签名；不是专武返回 null。 */
    public static String modeSignature(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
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
        return player != null && (isSpearPassWeapon(player.m_21205_())
                || isSpearPassWeapon(player.m_21206_()));
    }

    private static boolean isSpearPassWeapon(ItemStack stack) {
        return AngelWeaponEnchants.isSpear(stack) && isSpearPass(stack);
    }

    public static void updateMaceAttackSpeed(Player player) {
        if (player == null) {
            return;
        }
        AttributeInstance speed = player.m_21051_(Attributes.f_22283_);
        if (speed == null) {
            return;
        }
        ItemStack held = player.m_21205_();
        boolean active = held.m_41720_() instanceof AngelMaceItem && isMaceSpecial(held);
        AttributeModifier existing = speed.m_22111_(MACE_ATTACK_SPEED_ID);
        if (active) {
            if (existing == null) {
                speed.m_22118_(new AttributeModifier(MACE_ATTACK_SPEED_ID,
                        "Angel mace special speed", 1024.0D,
                        AttributeModifier.Operation.ADDITION));
                if (!player.m_9236_().f_46443_) {
                    player.m_36334_();
                }
            }
        } else if (existing != null) {
            speed.m_22120_(MACE_ATTACK_SPEED_ID);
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
        player.m_5661_(net.minecraft.network.chat.Component.m_237115_(key), true);
        level.m_6263_(null, player.m_20185_(), player.m_20186_(), player.m_20189_(),
                SoundEvents.f_11871_, SoundSource.PLAYERS, 1.0F, active ? 1.5F : 0.85F);
        if (level instanceof ServerLevel server) {
            double x = player.m_20185_();
            double y = player.m_20186_() + 0.95D;
            double z = player.m_20189_();
            for (int i = 0; i < 18; i++) {
                double a = Math.PI * 2.0D * i / 18.0D;
                server.m_8767_(ParticleTypes.f_123810_,
                        x + Math.cos(a) * 0.75D, y + (i % 2) * 0.12D,
                        z + Math.sin(a) * 0.75D, 1, 0.02D, 0.02D, 0.02D, 0.01D);
            }
            server.m_8767_(active ? ParticleTypes.f_175830_ : ParticleTypes.f_123796_,
                    x, y + 0.2D, z, active ? 16 : 10, 0.35D, 0.25D, 0.35D, 0.04D);
        }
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
                    ? level.m_269111_().m_269075_(player)
                    : level.m_269111_().m_269333_(attacker);
            AABB box = primary.m_20191_().m_82400_(MACE_AOE_RADIUS);
            for (LivingEntity target : level.m_45976_(LivingEntity.class, box)) {
                if (target == attacker || target == primary || !target.m_6084_()
                        || target.m_5833_() || target == attacker.m_20202_()
                        || isFriendly(attacker, target)) {
                    continue;
                }
                float dmg = damage
                        + net.minecraft.world.item.enchantment.EnchantmentHelper.m_44833_(
                                stack, target.m_6336_())
                        + AngelWeaponEnchants.intrinsicDamageBonus(stack, target);
                dmg = AngelWeaponEnchants.applyBreachEffective(dmg, target, stack);
                if (target.m_6469_(source, dmg)) {
                    AngelWeaponEnchants.applyMissingFireAspect(target, stack);
                }
            }
        } finally {
            AOE_DEPTH.set(0);
        }
    }

    private static boolean isFriendly(LivingEntity attacker, LivingEntity target) {
        if (target instanceof TamableAnimal tamable && tamable.m_269323_() == attacker) {
            return true;
        }
        if (attacker instanceof Player p1 && target instanceof Player p2 && !p1.m_7099_(p2)) {
            return true;
        }
        return attacker instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && FriendlyFireGuard.isFriendly(maid, target);
    }
}
