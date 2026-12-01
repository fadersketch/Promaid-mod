package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 早期内部「扫帚模式」：让**没有玩家驾驶**的扫帚听女仆的——唯一改动 女仆框架 扫帚飞行的地方。
 */
@Mixin(EntityBroom.class)
public abstract class EntityBroomMaidTravelMixin {

    /**
     * 【R1126】玩家同乘时，把「控制乘客」改回女仆。
     * <p>原版 {@code LivingEntity.travelRidden} 只在 {@code isControlledByLocalInstance()}
     * 为真时调 {@code travel}——服务端上玩家驾驶时那是**假**，于是服务端一个字节都不动，
     * 位移只发生在客户端（这就是 R1125「飞过去没反应、玩家还在自主操纵」的根因）。
     * 这里让 {@link com.maidsmart.combat.MaidBroomDrive#maidShouldPilot} 判定：该她飞时
     * 返回 null，原版随即走 {@code travel} 分支，由服务端权威驱动；该玩家飞时原样返回。
     */
    @Inject(method = "getControllingPassenger", at = @At("HEAD"), cancellable = true)
    private void maidsmart$maidTakesWheel(
            CallbackInfoReturnable<LivingEntity> cir) {
        try {
            EntityBroom self = (EntityBroom) (Object) this;
            EntityMaid maid = maidsmart$secondMaidPassengerWithPlayerDriver();
            if (maid != null && com.maidsmart.combat.MaidBroomDrive.maidShouldPilot(self, maid)) {
                cir.setReturnValue(null);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBroomMaidTravelMixin", ignored);
        }
    }

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void maidsmart$maidPilotedTravel(Vec3 input, CallbackInfo ci) {
        EntityBroom self = (EntityBroom) (Object) this;
        EntityMaid maid = maidsmart$firstMaidPassenger();
        if (maid == null) {
            // R1126：第一乘客是玩家、第二是她。只有「该她飞」时才会走到这里（上面的
            // getControllingPassenger 已经把控制乘客改成 null）；不该她飞时原版走
            // travelRidden，本轮根本不进 travel。
            maid = maidsmart$secondMaidPassengerWithPlayerDriver();
            if (maid == null || !com.maidsmart.tool.MaidScope.owned(maid)
                    || !com.maidsmart.combat.MaidBroomDrive.maidShouldPilot(self, maid)) {
                return;
            }
            net.minecraft.world.phys.Vec3 travelAim =
                    com.maidsmart.patrol.MaidTravelTarget.aim(maid);
            if (!com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)) {
                // 原版 女仆框架 扫帚任务（或别的任务）+ 玩家同乘：没有扫帚行为替她算推进，
                // 就在这一拍直接按目标点算一次。没有目标 = 不该她飞（consistency 兜底）。
                if (travelAim == null) {
                    return;
                }
                com.maidsmart.combat.MaidBroomDrive.steerTo(maid,
                        com.maidsmart.flight.FlightTrack.steer(maid, travelAim,
                                new Vec3(self.getX(), self.getY(), self.getZ())));
            }
            if (self.level().isClientSide()) {
                return; // 客户端让位（服务端权威驱动；见类注释的 早期内部 段）
            }
            maidsmart$noteTakeover(self, maid);
            maidsmart$drive(self);
            ci.cancel();
            return;
        }
        if (!com.maidsmart.tool.MaidScope.owned(maid)) {
            return; // 无主女仆 → 原版
        }
        net.minecraft.world.phys.Vec3 travelAim = com.maidsmart.patrol.MaidTravelTarget.aim(maid);
        if (!com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)) {
            // R1126：任务不是扫帚模式，但玩家点了「飞过去」——这一趟仍由她飞
            //（第一乘客是她 = 原版本来就没有驾驶者，我们只需补推进意图）。
            if (travelAim == null || self.level().isClientSide()) {
                return;
            }
            com.maidsmart.combat.MaidBroomDrive.steerTo(maid,
                    com.maidsmart.flight.FlightTrack.steer(maid, travelAim,
                            new Vec3(self.getX(), self.getY(), self.getZ())));
            maidsmart$noteTakeover(self, maid);
            maidsmart$drive(self);
            ci.cancel();
            return;
        }
        if (self.getControllingPassenger() instanceof Player) {
            return; // 有玩家在驾驶：驾驶权归玩家与 女仆框架 自己的 扫帚控制接口，我们一个字不改
        }
        if (self.level().isClientSide()) {
            // 早期内部 修正：客户端也走这条 travel（见类注释）——谁动都行，但"意图队列"只有一份，
            // 两边都读就谁都动不了。客户端一律让位，等服务端的权威位置同步。
            return;
        }
        // 【早期内部六百八十二：679 那道「武装拴绳没在用就让位」的闸**撤掉了**】
        //  正被拴着"，不满足就 `travel` 走原版。而**原版对"女仆单独骑扫帚"根本没有驱动**
        //  （见类注释：`getControllingPassenger()` 对女仆恒为 null → 原版那支是自由落体），
        //  于是不拿着绳子时她必然"坐着扫帚掉在地上、动也不动"。
        //  （14:39:27、14:50:37），中间 40 多秒没有任何「扫帚模式」的飞行/爬升日志。
        //  玩家当初那句"不拿则走原版"的本意是不想让我们**改写 女仆框架 的扫帚链路**（防别的 mod
        //  冲突）——这一条由上面的三道接管条件（第一乘客是她 / 她的任务就是扫帚模式 /
        //  没有玩家在驾驶）已经严格保证：不满足就一个字节都不动。所以这里恢复 679 之前的口径。
        maidsmart$noteTakeover(self, maid);
        maidsmart$drive(self);
        ci.cancel();
    }

    /** 玩家驾驶、女仆坐第二座时返回她；否则 null。 */
    private EntityMaid maidsmart$secondMaidPassengerWithPlayerDriver() {
        try {
            EntityBroom self = (EntityBroom) (Object) this;
            if (self.getPassengers().size() < 2
                    || !(self.getPassengers().get(0) instanceof Player)
                    || !(self.getPassengers().get(1) instanceof EntityMaid m)) {
                return null;
            }
            return m;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBroomMaidTravelMixin", ignored);
            return null;
        }
    }

    /** 用本 tick 的推进意图移动扫帚（原本只有"女仆单骑"那一支会用）。 */
    private static void maidsmart$drive(EntityBroom self) {
        try {
            Vec3 thrust = com.maidsmart.combat.MaidBroomDrive.takeThrust(self);
            Vec3 v = thrust == null ? Vec3.ZERO : thrust;
            self.setDeltaMovement(v);
            self.setRot(com.maidsmart.combat.MaidBroomDrive.yaw(self), 0.0f);
            self.move(MoverType.SELF, v);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBroomMaidTravelMixin", ignored);
            // 驱动出问题时"原地悬停"而不是放她自由落体（她只有 20 血，掉下去就是死）
        }
    }

    /** 第一乘客是女仆才返回她；此外一律 null（含"第一乘客是玩家"和"空车"） */
    private EntityMaid maidsmart$firstMaidPassenger() {
        try {
            EntityBroom self = (EntityBroom) (Object) this;
            if (self.getPassengers().isEmpty()) {
                return null;
            }
            return self.getPassengers().get(0) instanceof EntityMaid m ? m : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBroomMaidTravelMixin", ignored);
            return null;
        }
    }

    /* ==================== 接管留痕（每把扫帚一次，便于实测验收） ==================== */

    private static final java.util.Set<java.util.UUID> NOTED = new java.util.HashSet<>();
    private static final int NOTE_CAP = 256;

    /**
     * 第一次真正接管这把扫帚时记一条——**只在服务端**（客户端在上面就 return 了）。
     * 用途：实测时一眼分辨"驱动链路到底通没通"。日志里搜「扫帚接管」。
     */
    private static void maidsmart$noteTakeover(EntityBroom broom, EntityMaid maid) {
        try {
            java.util.UUID id = broom.getUUID();
            synchronized (NOTED) {
                if (!NOTED.add(id)) {
                    return;
                }
                if (NOTED.size() > NOTE_CAP) {
                    NOTED.clear();
                    NOTED.add(id);
                }
            }
            com.maidsmart.tool.PromaidLog.log("扫帚接管",
                    com.maidsmart.tool.PromaidLog.nameOf(maid) + " 服务端开始接管扫帚驱动（车上 "
                            + broom.getPassengers().size() + " 人，驾驶权由女仆接管；y="
                            + String.format(java.util.Locale.ROOT, "%.2f", broom.getY()) + "）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBroomMaidTravelMixin", ignored);
        }
    }

    /* ==================== 让位留痕（679 起、682 止） ==================== */
    // 【早期内部六百八十二】679 的 `maidsmart$noteStandDown`（"武装拴绳没在用 → 让位"那条留痕）
    // 随那道闸一起删掉了：本类现在只在"她是扫帚模式 + 无玩家驾驶"时接管，不再有"让位"这一档。
    // 留着它等于给下一个人准备一条永远打不出来的日志（本项目"口径只有一处"的同类洁癖）。

}
