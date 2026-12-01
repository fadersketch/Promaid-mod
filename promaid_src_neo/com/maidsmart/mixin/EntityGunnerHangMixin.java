package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * hang 格（默认 2.6，配置面板可调），而不是原版的"骑在头顶"。
 */
@Mixin(Entity.class)
public abstract class EntityGunnerHangMixin {

    @Inject(method = "positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V",
            at = @At("HEAD"), cancellable = true)
    private void maidsmart$hangGunnerBelow(Entity passenger, Entity.MoveFunction fn, CallbackInfo ci) {
        try {
            if (!(passenger instanceof Player)) {
                return;
            }
            // 目标类换成了 Entity（见类注释）：非女仆载具一律原版走完，绝不碰
            if (!((Object) this instanceof EntityMaid)) {
                return;
            }
            // 注意 mixin 类不继承 Entity，直接 this.getX() 编译不过——走强转（强转 Object 才合法）
            EntityMaid self = (EntityMaid) (Object) this;
            if (!com.maidsmart.combat.GunnerTetherManager.isGunner(self, passenger)) {
                return;
            }
            double hang = com.maidsmart.combat.GunnerTetherManager.hangFor(self);
            // 【早期内部六百七十二：定位改成"挑偏移 + 滑变"，并且分「悬挂 / 并肩」两档】
            //   她在飞（下方有空间）→ 吊在她脚底下方 hang 格，偏移平滑滑变（地形起伏像船随浪）；
            //   她站在地上 / 贴着地形滑飞（下方一点空间都没有）→ **水平拉开**并肩站着：
            // 两档的规则、粘滞、每一档为什么这么定，全在 GunnerTetherManager.seatOffset 的说明里。
            //（扫帚模型比她的脚底低，只按悬挂距离吊着还会重叠）。
            // 【早期内部.4】锚点可以是**她骑的那台载具**（直升机 / 龙 / 坐骑）：
            // 「武装拴绳可以拓展一下。也可以拴到骑乘的载具上」——她骑在直升机上时，吊在直升机
            // 下面才是二号位。seatOffset 算出来的偏移是"相对锚点"的，所以这里加也加到锚点上 （口径只有一处：anchorOf）。
            net.minecraft.world.entity.Entity anchor =
                    com.maidsmart.combat.GunnerTetherManager.anchorOf(self);
            if (anchor == null) {
                anchor = self;
            }
            net.minecraft.world.phys.Vec3 off =
                    com.maidsmart.combat.GunnerTetherManager.seatOffset(self, passenger, hang);
            fn.accept(passenger, anchor.getX() + off.x, anchor.getY() + off.y, anchor.getZ() + off.z);
            ci.cancel();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityGunnerHangMixin", ignored);
        }
    }

    // 【早期内部六百七十一 / 六百七十二】空间判定与整套定位算式都搬到了 GunnerTetherManager：
    // roomFor（有没有空间）、hangTarget（下方能吊多远）、seatOffset（这一拍该在哪，含滑变与
    // 悬挂/并肩两档）。留在这里就会变成第二份口径（本项目"口径只有一处"的铁律）。
}
