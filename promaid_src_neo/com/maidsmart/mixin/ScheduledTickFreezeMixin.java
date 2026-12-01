package com.maidsmart.mixin;

import com.maidsmart.build.BuildPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 【R1215】建造区计划刻冻结——红石线/中继器/活塞/观察者排进队列的方块刻，建造期间一律暂缓。
 *
 * <p>旧版只冻了随机刻（{@link ChunkFreezeMixin}），但红石机器靠的是【计划刻】：放下一根
 * 通电的线，中继器/活塞下一拍就动，建造中间态因此不受控。这里把建造区内的方块刻按
 * {@link #DEFER_TICKS} 拍重排（与 {@link FluidFreezeMixin} 同口径）——不丢刻、不改语义，
 * 只是把“现在动”推迟到“建完再动”；完工解冻后自然恢复。
 */
@Mixin(ServerLevel.class)
public abstract class ScheduledTickFreezeMixin {

    /** 冻结期“回来问一次”的间隔（tick）：只影响解冻后第一拍，不是机器速度 */
    private static final int DEFER_TICKS = 5;

    @Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
    private void promaid$freezeBlockTick(BlockPos pos, Block block, CallbackInfo ci) {
        if (!com.maidsmart.config.MaidSmartConfig.BUILD_AREA_PROTECTION.get()) {
            return; // 关 = 回原版（机器建造期照常运转）
        }
        ServerLevel self = (ServerLevel) (Object) this;
        if (!BuildPlan.isBuildingRegion(self, pos)) {
            return;
        }
        self.scheduleTick(pos, block, DEFER_TICKS); // 暂缓：冻住这一拍，之后再来
        ci.cancel();
    }
}
