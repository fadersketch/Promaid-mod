package com.maidsmart.combat;

import java.util.Map;
import java.util.WeakHashMap;

import com.maidsmart.angel.AngelVfx;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * R2065：第四件天使专武「逆潮之戟 · 涅瑞尔」（Nereus）。R2066 更名。
 *
 * <p>底子是激流三叉戟：继承 {@link TridentItem} 的三叉戟近战/投掷物品口径，
 * 额外附加天使专武满附魔与触及距离。特殊能力：激流突进无需雨天或水域、没有冷却；
 * 潜行 + 右键切换「潮汐模式」，右键即时无冷却突进（不需要蓄力），并获得海豚的恩惠、
 * 水下呼吸与灭火。普通模式仍可长按右键蓄力后松开触发激流突进，同样无冷却、无需雨天。
 */
public class AngelTridentItem extends TridentItem {

    public static final int DURABILITY = 2031;
    public static final float ATTACK_DAMAGE_BONUS = 8.0F;
    public static final float ATTACK_SPEED = -2.9F;
    public static final double TRIDENT_REACH_BONUS = 1.5D;
    public static final float TIDE_POWER_MULTIPLIER = 1.25F;
    public static final int SPIN_TICKS = 20;
    public static final int TIDE_SPIN_TICKS = 26;
    public static final int TIDE_DOLPHIN_TICKS = 100;
    public static final int TIDE_BREATH_TICKS = 120;

    /** R2070：玩家激流突进期间的白莲路径状态（WeakHashMap 随玩家离线自动清理）。 */
    private static final Map<Player, TrailState> PLAYER_TRAILS = new WeakHashMap<>();

    private static final class TrailState {
        double lastX, lastY, lastZ;
        int ticksLeft;
        int patternIndex;

        TrailState(double x, double y, double z, int ticks) {
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.ticksLeft = ticks;
        }
    }

    public AngelTridentItem(Properties properties) {
        super(properties);
    }

    /** R2065：在原版三叉戟属性上追加主手实体触及距离。 */
    public static ItemAttributeModifiers createAttributes() {
        return TridentItem.createAttributes().withModifierAdded(
                Attributes.ENTITY_INTERACTION_RANGE,
                new AttributeModifier(ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_trident_reach"),
                        TRIDENT_REACH_BONUS, AttributeModifier.Operation.ADD_VALUE),
                EquipmentSlotGroup.MAINHAND);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            boolean tide = AngelWeaponModes.toggleTridentTide(stack);
            if (!level.isClientSide) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "trident", tide);
            }
            return InteractionResultHolder.success(stack);
        }
        if (AngelWeaponModes.isTridentTide(stack)) {
            if (!level.isClientSide && level instanceof ServerLevel server) {
                launchRiptide(server, player, stack, true);
            }
            return InteractionResultHolder.consume(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (!(entity instanceof Player player)) {
            return;
        }
        int usedTicks = this.getUseDuration(stack, entity) - timeLeft;
        if (usedTicks < 10) {
            return;
        }
        if (!level.isClientSide && level instanceof ServerLevel server) {
            stack.hurtAndBreak(1, player, entity.getUsedItemHand() == InteractionHand.MAIN_HAND
                    ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            launchRiptide(server, player, stack, AngelWeaponModes.isTridentTide(stack));
        }
    }

    private static void launchRiptide(ServerLevel level, Player player, ItemStack stack, boolean tide) {
        if (player.isSpectator() || player.isPassenger() || player.isFallFlying()) {
            return;
        }
        int lvl = Math.max(3, Math.max(0, AngelWeaponEnchants.level(stack, "riptide")));
        float power = EnchantmentHelper.getTridentSpinAttackStrength(stack, player);
        if (power <= 0.0F) {
            power = 3.0F * (1.0F + lvl) / 4.0F;
        }
        if (tide) {
            power *= TIDE_POWER_MULTIPLIER;
        }
        Vec3 look = player.getLookAngle().normalize();
        player.push(look.x * power, look.y * power, look.z * power);
        player.hurtMarked = true;
        int spinTicks = tide ? TIDE_SPIN_TICKS : SPIN_TICKS;
        player.startAutoSpinAttack(spinTicks, 8.0F, stack);
        PLAYER_TRAILS.put(player, new TrailState(player.getX(), player.getY(), player.getZ(),
                spinTicks + 2));
        if (player.onGround()) {
            player.move(MoverType.SELF, new Vec3(0.0D, 1.1999999284744263D, 0.0D));
        }
        SoundEvent sound = lvl >= 3 ? SoundEvents.TRIDENT_RIPTIDE_3.value()
                : (lvl == 2 ? SoundEvents.TRIDENT_RIPTIDE_2.value() : SoundEvents.TRIDENT_RIPTIDE_1.value());
        level.playSound(null, player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS,
                1.0F, tide ? 1.15F : 1.0F);
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        int ring = tide ? 32 : 20;
        for (int i = 0; i < ring; i++) {
            double a = Math.PI * 2.0D * i / ring;
            double r = (tide ? 1.05D : 0.8D) + (i % 3) * 0.10D;
            AngelVfx.send(level, net.minecraft.core.particles.ParticleTypes.GUST,
                    x + Math.cos(a) * r, y + 0.15D, z + Math.sin(a) * r,
                    1, 0.04D, 0.02D, 0.04D, 0.02D);
        }
        AngelVfx.send(level, net.minecraft.core.particles.ParticleTypes.CLOUD, x, y + 0.25D, z,
                tide ? 24 : 14, 0.55D, 0.25D, 0.55D, 0.06D);
        AngelVfx.send(level, net.minecraft.core.particles.ParticleTypes.END_ROD, x, y + 0.65D, z,
                tide ? 16 : 8, 0.35D, 0.35D, 0.35D, 0.06D);
        if (tide) {
            player.clearFire();
            player.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, TIDE_DOLPHIN_TICKS, 0, false, true));
            player.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, TIDE_BREATH_TICKS, 0, false, true));
        }
    }

    /** R2070：服务端每 tick 推进玩家三叉戟激流路径白莲小路。 */
    public static void tickPlayerTrail(Player player) {
        if (player == null || !(player.level() instanceof ServerLevel level)
                || level.isClientSide()) {
            return;
        }
        TrailState trail = PLAYER_TRAILS.get(player);
        if (trail == null) {
            return;
        }
        if (!player.isAlive() || !player.isAutoSpinAttack() || --trail.ticksLeft <= 0) {
            PLAYER_TRAILS.remove(player);
            return;
        }
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        double dx = x - trail.lastX;
        double dy = y - trail.lastY;
        double dz = z - trail.lastZ;
        if (dx * dx + dy * dy + dz * dz >= 0.02D) {
            trail.patternIndex = AngelWeaponHitEffects.spawnTridentLotusTrail(level,
                    trail.lastX, trail.lastY, trail.lastZ, x, y, z,
                    trail.patternIndex);
            trail.lastX = x;
            trail.lastY = y;
            trail.lastZ = z;
        }
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        AngelWeaponEnchants.applyMissingFireAspect(target, stack);
        int missingKnockback = AngelWeaponEnchants.missingKnockback(stack);
        if (missingKnockback > 0 && attacker != null && target != null) {
            double yaw = Math.toRadians(attacker.getYRot());
            target.knockback(missingKnockback * 0.5D, Math.sin(yaw), -Math.cos(yaw));
        }
        return true;
    }

    @Override
    public void postHurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        // R2065：专武不可破坏，近战命中不扣耐久。
    }

    @Override
    public int getEnchantmentValue() {
        return 15;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.SPEAR;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        // R2079：特殊模式（潮汐）呈现附魔光泽；普通模式保持无光泽。
        return AngelWeaponModes.isTridentTide(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        boolean tide = AngelWeaponModes.isTridentTide(stack);
        tooltip.add(Component.translatable(tide
                        ? "tooltip.maid_smart.angel_trident.mode_tide"
                        : "tooltip.maid_smart.angel_trident.mode_normal")
                .withStyle(tide ? ChatFormatting.AQUA : ChatFormatting.GRAY));
    }

    @Override
    public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
        return repair.is(Items.NETHERITE_INGOT);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level,
                              net.minecraft.world.entity.Entity entity, int slot, boolean selected) {
        if (level != null && !level.isClientSide) {
            AngelWeaponEnchants.ensureFullEnchants(stack, level);
        }
        super.inventoryTick(stack, level, entity, slot, selected);
    }
}
