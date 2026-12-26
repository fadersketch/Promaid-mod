package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.maidsmart.angel.AngelAddonSupport;
import com.maidsmart.angel.AngelArrowEntity;
import com.maidsmart.combat.AngelBowItem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2056：让女仆框架原生弓箭任务（ranged_attack）识别专武弓：
 * 0 箭可用、普通模式发自定义追踪箭、连射模式逐拍发机枪箭。
 */
@Mixin(value = TaskBowAttack.class, remap = false)
public abstract class TaskBowAttackMixin {

    @Inject(method = "hasArrow", at = @At("HEAD"), cancellable = true, remap = false)
    private void promaid$customBowHasNoAmmoRequirement(EntityMaid maid,
                                                       CallbackInfoReturnable<Boolean> cir) {
        try {
            if (maid != null && AngelAddonSupport.isCustomAngelBow(maid.getMainHandItem())) {
                cir.setReturnValue(true);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("TaskBowAttackMixin.hasArrow", ignored);
        }
    }

    @Inject(method = "performRangedAttack", at = @At("HEAD"), cancellable = true, remap = false)
    private void promaid$customBowRangedAttack(EntityMaid shooter, LivingEntity target,
                                               float distanceFactor, CallbackInfo ci) {
        try {
            if (shooter == null || target == null) {
                return;
            }
            ItemStack bow = shooter.getMainHandItem();
            if (!AngelAddonSupport.isCustomAngelBow(bow)) {
                return;
            }
            ci.cancel();
            if (!(shooter.level() instanceof ServerLevel level)) {
                return;
            }
            com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(bow, level);
            if (AngelBowItem.isRapid(bow)) {
                promaid$fireRapid(level, shooter, target, bow);
            } else {
                promaid$fireNormal(level, shooter, target, bow);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("TaskBowAttackMixin.performRangedAttack", ignored);
        }
    }

    private static ItemStack promaid$ammo(EntityMaid maid) {
        try {
            var inv = maid.getAvailableInv(true);
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (!stack.isEmpty() && stack.getItem() instanceof ArrowItem) {
                    return stack;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("TaskBowAttackMixin.ammo", ignored);
        }
        return new ItemStack(Items.ARROW);
    }

    private static void promaid$scaleDamage(EntityMaid shooter, AngelArrowEntity arrow) {
        double attackValue = 2.0D;
        AttributeInstance attr = shooter.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attr != null) {
            attackValue = attr.getBaseValue();
        }
        arrow.setBaseDamage(arrow.getBaseDamage() * (attackValue / 2.0D));
    }

    private static void promaid$fireNormal(ServerLevel level, EntityMaid shooter,
                                           LivingEntity target, ItemStack bow) {
        Vec3 origin = AngelBowItem.bowOrigin(shooter);
        ItemStack ammo = promaid$ammo(shooter);
        double dx = target.getX() - origin.x;
        double dy = target.getEyeY() - origin.y;
        double dz = target.getZ() - origin.z;
        float distance = shooter.distanceTo(target);
        float velocity = net.minecraft.util.Mth.clamp(distance / 10.0F, 1.6F, 3.2F)
                * AngelBowItem.ARROW_SPEED_MULTIPLIER;
        float inaccuracy = 1.0F - net.minecraft.util.Mth.clamp(distance / 100.0F, 0.0F, 0.9F);
        for (float offset : new float[]{-10.0F, -5.0F, 0.0F, 5.0F, 10.0F}) {
            AngelArrowEntity arrow = AngelArrowEntity.spawn(level, shooter, ammo, bow,
                    origin.x, origin.y, origin.z);
            arrow.setHoming(true);
            arrow.setNoGravity(true);
            arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
            promaid$scaleDamage(shooter, arrow);
            double rad = Math.toRadians(offset);
            double cos = Math.cos(rad), sin = Math.sin(rad);
            arrow.shoot(dx * cos - dz * sin, dy, dx * sin + dz * cos, velocity, inaccuracy);
            level.addFreshEntity(arrow);
        }
        bow.hurtAndBreak(1, shooter, EquipmentSlot.MAINHAND);
        level.playSound(null, shooter.blockPosition(), SoundEvents.SKELETON_SHOOT,
                SoundSource.PLAYERS, 1.0F,
                1.0F / (shooter.getRandom().nextFloat() * 0.4F + 0.8F));
        shooter.swing(InteractionHand.MAIN_HAND);
    }

    private static void promaid$fireRapid(ServerLevel level, EntityMaid shooter,
                                          LivingEntity target, ItemStack bow) {
        Vec3 origin = AngelBowItem.bowOrigin(shooter);
        AngelArrowEntity arrow = AngelArrowEntity.spawn(level, shooter, promaid$ammo(shooter), bow,
                origin.x, origin.y, origin.z);
        double dist3 = Math.sqrt(shooter.distanceToSqr(target));
        double flight = Math.min(12.0D, dist3 / 3.0D);
        Vec3 tv = target.getDeltaMovement();
        double leadX = tv.x * flight * 0.85D;
        double leadY = tv.y * flight * 0.60D;
        double leadZ = tv.z * flight * 0.85D;
        double leadSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
        if (leadSq > 9.0D) {
            double scale = 3.0D / Math.sqrt(leadSq);
            leadX *= scale;
            leadY *= scale;
            leadZ *= scale;
        }
        double dx = target.getX() + leadX - origin.x;
        double dy = target.getEyeY() + leadY - origin.y;
        double dz = target.getZ() + leadZ - origin.z;
        float speed = AngelBowItem.RAPID_SPEED * AngelBowItem.ARROW_SPEED_MULTIPLIER;
        arrow.shoot(dx, dy, dz, speed, 0.0F);
        arrow.setNoGravity(true);
        arrow.setCritArrow(true);
        arrow.setHoming(true);
        AngelBowItem.markRapidArrow(arrow);
        arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        promaid$scaleDamage(shooter, arrow);
        level.playSound(null, shooter.blockPosition(), SoundEvents.ARROW_SHOOT,
                SoundSource.PLAYERS, 1.0F,
                1.0F / (shooter.getRandom().nextFloat() * 0.4F + 0.8F));
        shooter.swing(InteractionHand.MAIN_HAND);
        level.addFreshEntity(arrow);
    }
}
