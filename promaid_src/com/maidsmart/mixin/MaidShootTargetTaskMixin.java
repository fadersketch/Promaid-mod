package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidShootTargetTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.AngelAddonSupport;
import com.maidsmart.combat.AngelBowItem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2056：专武弓连射模式在女仆原生弓箭任务里蓄力满 20 拍后持续逐拍开火，
 * 不再像普通弓那样每箭松手重拉。
 */
@Mixin(value = MaidShootTargetTask.class, remap = false)
public abstract class MaidShootTargetTaskMixin {

    @Unique
    private int pmaid$rapidSeeTime;

    @Inject(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;J)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void pmaid$rapidTick(ServerLevel worldIn, EntityMaid owner, long gameTime,
                                 CallbackInfo ci) {
        try {
            ItemStack main = owner.m_21205_();
            if (!AngelAddonSupport.isCustomAngelBow(main) || !AngelBowItem.isRapid(main)) {
                return;
            }
            ci.cancel();
            java.util.Optional<LivingEntity> memory =
                    owner.m_6274_().m_21952_(MemoryModuleType.f_26372_);
            if (memory.isEmpty()) {
                return;
            }
            LivingEntity target = memory.get();
            owner.m_21563_().m_24946_(target.m_20185_(), target.m_20186_(), target.m_20189_());
            boolean canSee = owner.canSee(target);
            boolean seeTimeMoreThanZero = this.pmaid$rapidSeeTime > 0;
            if (canSee != seeTimeMoreThanZero) {
                this.pmaid$rapidSeeTime = 0;
            }
            if (canSee) {
                ++this.pmaid$rapidSeeTime;
            } else {
                --this.pmaid$rapidSeeTime;
            }
            if (owner.m_6117_()) {
                if (!canSee && this.pmaid$rapidSeeTime < -60) {
                    owner.m_5810_();
                } else if (canSee) {
                    int ticksUsingItem = owner.m_21252_();
                    if (ticksUsingItem >= AngelBowItem.RAPID_DELAY_TICKS
                            && BowItem.m_40661_(ticksUsingItem) >= 1.0F) {
                        owner.m_6504_(target, 1.0F);
                    }
                }
            } else if (this.pmaid$rapidSeeTime >= -60) {
                owner.m_6672_(InteractionHand.MAIN_HAND);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidShootTargetTaskMixin.tick", ignored);
        }
    }

    @Inject(method = "stop(Lnet/minecraft/server/level/ServerLevel;Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;J)V", at = @At("TAIL"), remap = false)
    private void pmaid$resetRapidState(ServerLevel worldIn, EntityMaid entityIn, long gameTimeIn,
                                       CallbackInfo ci) {
        this.pmaid$rapidSeeTime = 0;
    }
}
