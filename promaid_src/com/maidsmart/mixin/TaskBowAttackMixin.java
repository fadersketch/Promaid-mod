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
            if (maid != null && AngelAddonSupport.isCustomAngelBow(maid.m_21205_())) {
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
            ItemStack bow = shooter.m_21205_();
            if (!AngelAddonSupport.isCustomAngelBow(bow)) {
                return;
            }
            ci.cancel();
            if (!(shooter.m_9236_() instanceof ServerLevel level)) {
                return;
            }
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
                if (!stack.m_41619_() && stack.m_41720_() instanceof ArrowItem) {
                    return stack;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("TaskBowAttackMixin.ammo", ignored);
        }
        return new ItemStack(Items.f_42412_);
    }

    private static void promaid$scaleAndEnchant(EntityMaid shooter, ItemStack bow,
                                                AngelArrowEntity arrow) {
        double attackValue = 2.0D;
        AttributeInstance attr = shooter.m_21051_(Attributes.f_22281_);
        if (attr != null) {
            attackValue = attr.m_22115_();
        }
        arrow.m_36781_(arrow.m_36789_() * (attackValue / 2.0D));
        AngelBowItem.applyBowEnchants(arrow, bow, false);
    }

    private static void promaid$fireNormal(ServerLevel level, EntityMaid shooter,
                                           LivingEntity target, ItemStack bow) {
        Vec3 origin = AngelBowItem.bowOrigin(shooter);
        ItemStack ammo = promaid$ammo(shooter);
        double dx = target.m_20185_() - origin.f_82479_;
        double dy = target.m_20188_() - origin.f_82480_;
        double dz = target.m_20189_() - origin.f_82481_;
        float distance = shooter.m_20270_(target);
        float velocity = net.minecraft.util.Mth.m_14036_(distance / 10.0F, 1.6F, 3.2F)
                * AngelBowItem.ARROW_SPEED_MULTIPLIER;
        float inaccuracy = 1.0F - net.minecraft.util.Mth.m_14036_(distance / 100.0F, 0.0F, 0.9F);
        for (float offset : new float[]{-10.0F, -5.0F, 0.0F, 5.0F, 10.0F}) {
            AngelArrowEntity arrow = AngelArrowEntity.spawn(level, shooter, ammo,
                    origin.f_82479_, origin.f_82480_, origin.f_82481_);
            arrow.setHoming(true);
            arrow.m_20242_(true);
            arrow.f_36705_ = AbstractArrow.Pickup.CREATIVE_ONLY;
            promaid$scaleAndEnchant(shooter, bow, arrow);
            double rad = Math.toRadians(offset);
            double cos = Math.cos(rad), sin = Math.sin(rad);
            arrow.m_6686_(dx * cos - dz * sin, dy, dx * sin + dz * cos, velocity, inaccuracy);
            level.m_7967_(arrow);
        }
        bow.m_41622_(1, shooter, e -> e.m_21166_(EquipmentSlot.MAINHAND));
        level.m_5594_(null, shooter.m_20183_(), SoundEvents.f_12382_, SoundSource.PLAYERS,
                1.0F, 1.0F / (shooter.m_217043_().m_188501_() * 0.4F + 0.8F));
        shooter.m_6674_(InteractionHand.MAIN_HAND);
    }

    private static void promaid$fireRapid(ServerLevel level, EntityMaid shooter,
                                          LivingEntity target, ItemStack bow) {
        Vec3 origin = AngelBowItem.bowOrigin(shooter);
        AngelArrowEntity arrow = AngelArrowEntity.spawn(level, shooter, promaid$ammo(shooter),
                origin.f_82479_, origin.f_82480_, origin.f_82481_);
        double dist3 = Math.sqrt(shooter.m_20280_(target));
        double flight = Math.min(12.0D, dist3 / 3.0D);
        Vec3 tv = target.m_20184_();
        double leadX = tv.f_82479_ * flight * 0.85D;
        double leadY = tv.f_82480_ * flight * 0.60D;
        double leadZ = tv.f_82481_ * flight * 0.85D;
        double leadSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
        if (leadSq > 9.0D) {
            double scale = 3.0D / Math.sqrt(leadSq);
            leadX *= scale;
            leadY *= scale;
            leadZ *= scale;
        }
        double dx = target.m_20185_() + leadX - origin.f_82479_;
        double dy = target.m_20188_() + leadY - origin.f_82480_;
        double dz = target.m_20189_() + leadZ - origin.f_82481_;
        float speed = AngelBowItem.RAPID_SPEED * AngelBowItem.ARROW_SPEED_MULTIPLIER;
        arrow.m_6686_(dx, dy, dz, speed, 0.0F);
        arrow.m_20242_(true);
        arrow.m_36762_(true);
        arrow.setHoming(true);
        AngelBowItem.markRapidArrow(arrow);
        arrow.f_36705_ = AbstractArrow.Pickup.CREATIVE_ONLY;
        promaid$scaleAndEnchant(shooter, bow, arrow);
        level.m_7967_(arrow);
        float pitch = 1.0F / (shooter.m_217043_().m_188501_() * 0.4F + 0.8F);
        level.m_5594_(null, shooter.m_20183_(), SoundEvents.f_11687_, SoundSource.PLAYERS,
                1.0F, pitch);
        shooter.m_6674_(InteractionHand.MAIN_HAND);
    }
}
