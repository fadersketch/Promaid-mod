package com.maidsmart.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R1869：坛维度独立昼时的 ServerLevel 侧接入点（NeoForge 镜像）。
 *
 * <p>{@code ServerLevel.setDayTime} 写的是 {@code serverLevelData}，{@code Level.getDayTime}
 * 读的是 {@code levelData}——构造时两者是同一个对象，替换时必须一起换。
 */
@Mixin(ServerLevel.class)
public interface AltarServerLevelDataAccessor {

    @Mutable
    @Accessor("serverLevelData")
    void promaid$setServerLevelData(ServerLevelData data);
}
