package com.maidsmart.combat;

import com.maidsmart.angel.AngelVfx;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * R2043：内置移植重锤（宣判之锤 · 迦铎尔）。
 *
 * <p>直接继承 1.21.1 原版 {@link MaceItem}，完整复用其下落三段加成、猛击音效、
 * 3.5 格冲击波击退与防摔清零行为；物品属性在注册时补齐为原版重锤档
 * （史诗稀有度、500 耐久、重锤工具组件与攻击属性）。
 * R2049：满附魔与内置致密/风爆/火焰/击退补缺。
 */
public class AngelMaceItem extends MaceItem {

    /** R2054：专武锤额外攻击距离，让近战判定更容易命中。 */
    public static final double MACE_REACH_BONUS = 1.5D;
    /** R2052/R2054：右击风暴技能冷却（5 秒）与起跳初速。 */
    public static final int STORM_COOLDOWN_TICKS = 100;
    public static final double STORM_LAUNCH_Y = 1.25D;

    public AngelMaceItem(Properties properties) {
        super(properties);
    }

    /** R2054：在原版重锤属性上追加主手实体触及距离。 */
    public static net.minecraft.world.item.component.ItemAttributeModifiers createAttributes() {
        return MaceItem.createAttributes().withModifierAdded(
                net.minecraft.world.entity.ai.attributes.Attributes.ENTITY_INTERACTION_RANGE,
                new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                                "maid_smart", "angel_mace_reach"),
                        MACE_REACH_BONUS,
                        net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE),
                net.minecraft.world.entity.EquipmentSlotGroup.MAINHAND);
    }

    /** R2052：玩家手持或攻击模式女仆手持专武重锤时免疫坠落伤害。 */
    public static boolean preventsFallDamage(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        boolean held = entity.getMainHandItem().getItem() instanceof AngelMaceItem
                || entity.getOffhandItem().getItem() instanceof AngelMaceItem;
        if (!held) {
            return false;
        }
        if (entity instanceof Player) {
            return true;
        }
        return entity instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && com.maidsmart.task.MaidWorkTags.isAttackTask(maid);
    }

    /** R2052：右键在脚下生成风暴把自己顶起，3 秒冷却。 */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            // R2063：潜行 + 右键切换特殊模式，不触发风弹也不吃冷却。
            boolean special = AngelWeaponModes.toggleMaceSpecial(stack);
            if (!level.isClientSide) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "mace", special);
            }
            return InteractionResultHolder.success(stack);
        }
        if (player.getCooldowns().isOnCooldown(this)) {
            return InteractionResultHolder.fail(stack);
        }
        if (!level.isClientSide && level instanceof ServerLevel server) {
            launchStorm(server, player);
            player.getCooldowns().addCooldown(this, AngelWeaponModes.maceStormCooldownTicks(stack));
        }
        return InteractionResultHolder.consume(stack);
    }

    private static void launchStorm(ServerLevel level, Player player) {
        Vec3 v = player.getDeltaMovement();
        double up = Math.max(v.y, STORM_LAUNCH_Y);
        player.setDeltaMovement(v.x, up, v.z);
        player.hurtMarked = true;
        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.connection.send(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2.0D * i / 24.0D;
            double r = 0.45D + (i % 3) * 0.12D;
            AngelVfx.send(level, ParticleTypes.GUST, x + Math.cos(a) * r, y + 0.08D,
                    z + Math.sin(a) * r, 1, 0.02D, 0.02D, 0.02D, 0.01D);
        }
        AngelVfx.send(level, ParticleTypes.GUST, x, y + 0.25D, z, 10, 0.35D, 0.25D, 0.35D, 0.05D);
        AngelVfx.send(level, ParticleTypes.CLOUD, x, y + 0.10D, z, 16, 0.55D, 0.10D, 0.55D, 0.04D);
        level.playSound(null, player.blockPosition(), SoundEvents.WIND_CHARGE_BURST.value(),
                SoundSource.PLAYERS, 1.0F, 0.9F);
    }

    @Override
    public float getAttackDamageBonus(Entity target, float damage, DamageSource source) {
        float bonus = super.getAttackDamageBonus(target, damage, source);
        LivingEntity attacker = null;
        if (source.getDirectEntity() instanceof LivingEntity direct) {
            attacker = direct;
        } else if (source.getEntity() instanceof LivingEntity causing) {
            attacker = causing;
        }
        if (attacker != null && canSmashAttack(attacker)) {
            bonus += AngelWeaponEnchants.maceDensityMissingBonus(
                    attacker.getWeaponItem(), attacker.fallDistance);
        }
        return bonus;
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        float aoeFall = attacker == null ? 0.0F : attacker.fallDistance;
        boolean aoeSmash = attacker != null && canSmashAttack(attacker);
        boolean result = super.hurtEnemy(stack, target, attacker);
        AngelWeaponEnchants.applyMissingFireAspect(target, stack);
        int missingKnockback = AngelWeaponEnchants.missingKnockback(stack);
        if (missingKnockback > 0 && target != null) {
            double yaw = Math.toRadians(attacker.getYRot());
            target.knockback(missingKnockback * 0.5D, Math.sin(yaw), -Math.cos(yaw));
        }
        if (attacker != null && attacker.level() instanceof ServerLevel level) {
            if (aoeSmash) {
                int missingWind = AngelWeaponEnchants.missingLevel(stack, "wind_burst", 3);
                if (missingWind > 0) {
                    windBurstBounce(level, attacker, missingWind);
                }
            } else if (AngelWeaponModes.isMaceSpecial(stack)) {
                // R2065：特殊模式的风爆不再要求最低下落高度；砸击仍由原版后效/补缺逻辑处理，避免重复弹起。
                int windBurst = AngelWeaponEnchants.effectiveWindBurstLevel(stack);
                if (windBurst > 0) {
                    windBurstBounce(level, attacker, windBurst);
                }
            }
        }
        if (target != null && attacker != null
                && attacker.level() instanceof ServerLevel level
                && AngelWeaponModes.isMaceSpecial(stack)) {
            float aoe = (float) attacker.getAttributeValue(
                    net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
            if (aoeSmash) {
                aoe += fallBonusValue(aoeFall);
                aoe += AngelWeaponEnchants.maceDensityTotalBonus(stack, aoeFall);
            }
            AngelWeaponModes.applyMaceAoe(level, attacker, target, stack, aoe);
        }
        return result;
    }

    private static float fallBonusValue(float fall) {
        if (fall <= 3.0F) {
            return 4.0F * fall;
        }
        if (fall <= 8.0F) {
            return 12.0F + 2.0F * (fall - 3.0F);
        }
        return 22.0F + (fall - 8.0F);
    }

    /** 原生风爆附魔缺失时补一次满级弹起；已附魔时由原版后效处理。 */
    private static void windBurstBounce(ServerLevel level, LivingEntity attacker, int lv) {
        Vec3 v = attacker.getDeltaMovement();
        double want = Math.min(1.8D, 1.0D + 0.2D * (lv - 1));
        double up = Math.max(Math.max(0.0D, v.y), want);
        attacker.setDeltaMovement(v.x * 0.3D, up, v.z * 0.3D);
        attacker.hurtMarked = true;
        AngelVfx.send(level, ParticleTypes.GUST, attacker.getX(), attacker.getY() + 0.5D,
                attacker.getZ(), 6, 0.4D, 0.3D, 0.4D, 0.1D);
        level.playSound(null, attacker.getX(), attacker.getY(), attacker.getZ(),
                SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1.0F, 1.2F);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        // R2079：特殊模式（风爆）呈现附魔光泽；普通模式保持无光泽。
        return AngelWeaponModes.isMaceSpecial(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        boolean special = AngelWeaponModes.isMaceSpecial(stack);
        tooltip.add(Component.translatable(special
                        ? "tooltip.maid_smart.angel_mace.mode_special"
                        : "tooltip.maid_smart.angel_mace.mode_normal")
                .withStyle(special ? ChatFormatting.GOLD : ChatFormatting.GRAY));
    }

    /** R2049：服务器端每拍补满附魔，旧物品/指令给予也能到手满附魔。 */
    @Override
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity,
                              int slot, boolean selected) {
        if (level != null && !level.isClientSide) {
            AngelWeaponEnchants.ensureFullEnchants(stack, level);
        }
        super.inventoryTick(stack, level, entity, slot, selected);
    }
}
