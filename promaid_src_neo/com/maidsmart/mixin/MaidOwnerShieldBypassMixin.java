package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 【R1223】女仆的盾不给主人挡。
 *
 * <p>反馈："玩家有的时候可以打中女仆，有的时候突然就不能了。"她的战术举盾在
 * 8 格内有敌人时一直开着（{@code MaidCombatTacticsBehavior.shouldUseShield}），
 * 主人从正面砍她时会被原版盾牌判定吃掉——怪物照挡，主人这一刀必须能落。
 */
@Mixin(LivingEntity.class)
public abstract class MaidOwnerShieldBypassMixin {

    @Inject(method = "isDamageSourceBlocked", at = @At("HEAD"), cancellable = true)
    private void maidsmart$ownerBypassShield(DamageSource source,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof EntityMaid maid)) {
            return;
        }
        try {
            if (!com.maidsmart.tool.MaidScope.owned(maid)) {
                return;
            }
            Player owner = maid.getOwner() instanceof Player p ? p : null;
            if (owner != null && source != null && source.getEntity() == owner) {
                cir.setReturnValue(false); // 主人的攻击不被盾挡
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidOwnerShieldBypassMixin", ignored);
        }
    }
}
