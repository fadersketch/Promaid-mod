package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.follow.MaidTeleportRebuild;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * 【issue #36】传送动作的嗅探点：给女仆打一个"下一次发包时让客户端重建"的标记。
 * （本文件是 neo / 1.21.1 树；forge 版见同名文件，官方名与 SRG 名各写各的。）
 *
 * <p>照搬上游开源项目 2415564388/maidsync（MIT）的同名 mixin。{@code moveTo(double,double,double,
 * float,float)} 是最常见的一条瞬移路径（{@code Entity.teleportTo} 的**同维度分支**正是走它），而正常
 * 行走走的是 {@code move(MoverType, Vec3)} → {@code setPos}（内部另有一条 {@code moveTo(Vec3, float,
 * float)} 重载不经过这个 {@code (DDDFF)} 重载），所以不会误标。
 *
 * <p><b>但它不是唯一的路，这里只当"提前一拍"用。</b>真正的兜底在 {@link ServerEntityRebuildMixin}：
 * 那里盯的是"位置基线出现大跳变"这个**结果**，而不是"谁调用了哪个传送方法"这个**过程**——导致客户端
 * 插值冻结的是那个大跳变本身，跟它怎么来的无关。两条路打同一个标记，即使某个传送路径绕开了
 * {@code moveTo(DDDFF)}，也照样被兜底的基线判定接住。
 */
@Mixin(Entity.class)
public abstract class EntityMoveToMarkMixin {

    @Inject(method = "moveTo(DDDFF)V", at = @At("HEAD"))
    private void promaid$markTeleport(double x, double y, double z, float yRot, float xRot, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        // 加载实体时也会走 moveTo，那时还没进世界，不能当传送处理
        if (self.level().isClientSide() || self.isRemoved()) {
            return;
        }
        if (!(self instanceof EntityMaid maid)) {
            return;
        }
        // 【R1379】天使不吃重建（见 ServerEntityRebuildMixin 的同段注释），
        // 所以也别给她打标记——那张表只清不消费会一直涨。
        if (self instanceof com.maidsmart.angel.EntityBulletAngel) {
            return;
        }
        // Sable 物理子关卡：她那儿的每一次位置变化都是 Sable 踢出来的、不是传送（详见 MaidTeleportRebuild.inSubLevel）
        if (MaidTeleportRebuild.inSubLevel(maid)) {
            return;
        }
        if (MaidTeleportRebuild.movedDistance(self, x, y, z) <= MaidTeleportRebuild.REBUILD_DISTANCE) {
            return;
        }
        MaidTeleportRebuild.mark(self.getId());
    }

    /**
     * 【R1505】天使拒绝外来瞬移：物品外模的石磨会每拍 {@code moveTo} 拖着被绑的活体绕磨盘转，
     * 战斗段（非 0 段）一律在方法头吞掉；同时给天使打一拍「被外来搬动」的信号，供 0 段的
     * 彩蛋台词与石磨探测使用。天使自己的复位/锚点链路全走 {@code setPos}，不经这里。
     */
    @Inject(method = "moveTo(DDDFF)V", at = @At("HEAD"), cancellable = true)
    private void promaid$angelResistDrag(double x, double y, double z, float yRot, float xRot,
                                         CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!(self instanceof com.maidsmart.angel.EntityBulletAngel angel)) {
            return;
        }
        if (self.level().isClientSide() || self.isRemoved()) {
            return;
        }
        angel.noteExternalMove();
        // R1623：她自己发起的传送（召回 / 回风眼 / 复活落位）在放行窗口内不拦；
        // 外部的大跳（/tp、其它模组的传送）也放行——只拦石磨那种每拍挪一两格的拖拽。
        double jx = x - self.getX();
        double jy = y - self.getY();
        double jz = z - self.getZ();
        boolean bigJump = jx * jx + jy * jy + jz * jz >= 64.0D;
        if (!self.level().isClientSide() && angel.getPhase().index() >= 1
                && !angel.teleportPermitted() && !bigJump) {
            ci.cancel();
        }
    }

    /**
     * 【扫帚模式】任何传送都连人带扫帚。
     * <p>原版 {@code teleportTo} 会先 {@code unRide()}——不拦的话她瞬移走了、扫帚留在原地。
     * 这里统一接到 {@link com.maidsmart.combat.MaidBroomKit#teleportWithBroom}：
     * 骑扫帚时按「下车 → 搬扫帚 → 搬她 → 重新落座」四步做完并取消原版；没骑扫帚则原样放行。
     * <p>放在 {@code Entity} 层是有意的：本模组自己的召回、排班表、自保、烫伤脱困，以及
     * 原版 {@code /tp}、别的模组的传送，最终都走这个方法，补一处即可覆盖全部链路。
     */
    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true)
    private void promaid$broomTeleport(ServerLevel level, double x, double y, double z,
                                       Set<RelativeMovement> relatives, float yRot, float xRot,
                                       CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (!(self instanceof EntityMaid maid)) {
            return;
        }
        Boolean handled = com.maidsmart.combat.MaidBroomKit.teleportWithBroom(
                maid, level, x, y, z, relatives, yRot, xRot);
        if (handled != null) {
            cir.setReturnValue(handled);
        }
    }
}
