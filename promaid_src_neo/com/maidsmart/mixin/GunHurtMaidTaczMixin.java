package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.compat.gun.tacz.event.GunHurtMaidEvent",
        priority = 4000, remap = false)
public abstract class GunHurtMaidTaczMixin {

    @Inject(method = "onMaidHurt", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$allowGunHit(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtEvent event,
            CallbackInfo ci) {
        if (event.getMaid() instanceof EntityBulletAngel) {
            ci.cancel();
        }
    }
}


/**
 * R1611：爱憎分明（Love  Loathe，可选依赖）的黑暗铁笼是**方块本体**抓人——
 * {@code entityInside} 对任何走进判定盒的非玩家生物直接 {@code capture}（字节码实证：
 * 只排除玩家与旁观者，没有主人/类型过滤），天使路过铁笼就会被关进去并按「背叛剥离」拆装备。
 * 这里在 capture 之前整段取消方块侧判定——她路过/被推进笼子都不会被收进。
 *
 * <p>R1682：反编译实证抓人真正走的是 {@code DarkIronCageBlockEntity.capture}——
 * 物品右键（{@code DarkIronCageItem.interactLivingEntity}）、笼子每拍自动吸附近生物
 * （{@code captureTouchingEntity}）、吃醋女仆运输（{@code JealousyCageManager.tickTransport}）
 * 三条路都直接调它，{@code entityInside} 只是擦边。所以另起一个混入直接拒绝 capture。
 */
@Pseudo
@Mixin(targets = "com.github.JumDa5he.callresponse.compat.cage.DarkIronCageBlock",
        priority = 4000, remap = false)
abstract class LoveLoatheCageBlockMixin {

    /** R1611：方块侧拒绝——她是枪弹天使时这个笼子对她的 entityInside 判定整体作废。 */
    @Inject(method = "entityInside(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$refuseCageInside(net.minecraft.world.level.block.state.BlockState state,
                                          net.minecraft.world.level.Level level,
                                          net.minecraft.core.BlockPos pos,
                                          net.minecraft.world.entity.Entity entity,
                                          CallbackInfo ci) {
        if (entity instanceof EntityBulletAngel) {
            ci.cancel();
        }
    }
}

/**
 * R1682：铁笼真正的抓人入口——{@code DarkIronCageBlockEntity.capture(LivingEntity, Player, CageOrigin)}。
 * 任何一条路径（物品右键 / 自动吸人 / 吃醋女仆运输）都要经过它；命中枪弹天使时直接返回 false，
 * 笼子不会记录占用、不会拆她的装备、也不会把她搬进笼子中心。
 */
@Pseudo
@Mixin(targets = "com.github.JumDa5he.callresponse.compat.cage.DarkIronCageBlockEntity",
        priority = 4000, remap = false)
abstract class LoveLoatheCageEntityMixin {

    @Inject(method = "capture(Lnet/minecraft/world/entity/LivingEntity;"
            + "Lnet/minecraft/world/entity/player/Player;"
            + "Lcom/github/JumDa5he/callresponse/compat/cage/CageOrigin;)Z",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$refuseCageCapture(net.minecraft.world.entity.LivingEntity target,
                                           net.minecraft.world.entity.player.Player player,
                                           @org.spongepowered.asm.mixin.injection.Coerce Object origin,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (target instanceof EntityBulletAngel) {
            cir.setReturnValue(false);
        }
    }
}
