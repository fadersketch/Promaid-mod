package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1435 / R1436：女仆框架 的「有主女仆免疫枪械」不再吞掉打向枪弹天使的子弹。
 *
 * <p>实机与反编译实证：女仆框架 的 {@code GunHurtMaidEvent.onMaidHurt} 看到「女仆有主人 + 伤害是子弹」
 * 就把 {@code MaidHurtEvent} 整条取消，随后 女仆框架 把 {@code LivingHurtEvent} 的数值改写成 0。
 * 她的主人是哨兵 UUID，等于整场枪械全哑（R1387 的「事后把取消状态改回来」在事件顺序打架时
 * 仍会漏）。这里参考爱憎分明（Love  Loathe）的做法：用混入直接取消 女仆框架 这个监听器本身——
 * 只对枪弹天使生效，普通女仆的枪械免疫不变。
 *
 * <p>反方向（天使的枪打玩家）不在这里处理：女仆框架 的 {@code onGunHurt/onPlayerHurt} 只在
 * 「女仆与玩家互为友军」时取消，天使的主人是哨兵、不会命中；万一被别的监听器取消，
 * 由 {@code AngelRules} 在 LOWEST 把 LivingAttack/LivingHurt 的取消状态复位。
 */
@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.compat.gun.swarfare.event.GunHurtMaidEvent",
        priority = 4000, remap = false)
public abstract class GunHurtMaidSwarfareMixin {

    @Inject(method = "onMaidHurt", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$allowGunHit(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtEvent event,
            CallbackInfo ci) {
        if (event.getMaid() instanceof EntityBulletAngel) {
            ci.cancel();
        }
    }
}
