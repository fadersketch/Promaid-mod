package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 【R1181】滑翔时让「游泳位」也成立——YSM 皮肤的那个出口。
 *
 * <p>YSM 给女仆注册的动画状态表只有 `swim`（读 {@link 女仆基类#isSwimming()}）、
 * `swim_stand`、`jump`（{@code !onGround}）三档管空中，**没有** {@code elytra_fly}；
 * 而 女仆框架 的内置模型走 {@code isVisuallySwimming}，本模组此前只改了后者 →
 * 同一只女仆、同一个滑翔态，内置皮肤播 swim、YSM 皮肤播 jump。
 *
 * <p>这里在 {@code Entity.isSwimming}（SRG {@code m_6069_}）入口按同一份
 * {@code glideAsSwim} 判据返回 true，与 {@link MaidSwimGlideMixin} 共用判据、不许各写一份。
 * 只认客户端：服务端的 AI、移动、游泳位一次都不碰；而且 {@code isSwimming} 只是共享标志位 4，
 * 不改 pose、不改判定箱（客户端 {@code updateSwimming} 下一 tick 会把标志位写回 false，没有副作用）。
 */
@Mixin(Entity.class)
public abstract class MaidSwimFlagMixin {

    @Inject(method = "m_6069_()Z", at = @At("HEAD"), cancellable = true)
    private void promaid$glideCountsAsSwimming(CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof EntityMaid maid)) {
            return;
        }
        if (com.maidsmart.flight.MaidGlideAnimSupport.glideAsSwim(maid)) {
            cir.setReturnValue(true);
        }
    }
}
