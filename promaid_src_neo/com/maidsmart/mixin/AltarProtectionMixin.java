package com.maidsmart.mixin;

import com.maidsmart.angel.AngelAltar;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1805：殉道坛写入级保护。
 *
 * <p>玩家/生物/爆炸/液体/活塞事件只覆盖正常游戏路径；`/setblock`、`/fill`、第三方直接
 * {@code Level.setBlock}、发射器桶绕过事件直接写方块时，只有公共写入口能兜住。
 * 保护判定在 {@link AngelAltar#protectsBlock} / {@link AngelAltar#protectsBreak}：
 * 坛内拒绝液体与「替换原生非空气方块」；`destroyBlock` 在掉落结算前返回 false，避免先掉物品。
 *
 * <p>只对 ServerLevel、坛已加载且坐标在结构 AABB 内生效；客户端与其他维度一次判定即返回。
 */
@Mixin(Level.class)
public abstract class AltarProtectionMixin {

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z",
            at = @At("HEAD"), cancellable = true)
    private void promaid$guardSetBlock(BlockPos pos, BlockState state, int flags,
                                       CallbackInfoReturnable<Boolean> cir) {
        if (AngelAltar.protectsBlock((Level) (Object) this, pos, state)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"), cancellable = true)
    private void promaid$guardSetBlockRecursive(BlockPos pos, BlockState state, int flags,
                                                int recursionLeft,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (AngelAltar.protectsBlock((Level) (Object) this, pos, state)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"), cancellable = true)
    private void promaid$guardDestroyBlock(BlockPos pos, boolean dropBlock, Entity entity,
                                           int recursionLeft,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (AngelAltar.protectsBreak((Level) (Object) this, pos)) {
            cir.setReturnValue(false);
        }
    }
}
