package com.maidsmart.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 【R1223】取"这一发寻路是谁发的"。
 *
 * <p>1.21.1 的 {@code PathfindingContext} 只留 mobPosition、不带 mob，危险方块避让
 * 一度被迫对全体生物生效（凋零骷髅塔因此停摆）。{@code NodeEvaluator.mob} 在
 * {@code prepare()} 里写入、寻路期间一直有效，用它把判据收回"只对女仆"。
 */
@Mixin(NodeEvaluator.class)
public interface NodeEvaluatorMobAccessor {

    @Accessor("mob")
    Mob maidsmart$currentMob();
}
