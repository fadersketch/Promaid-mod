package com.maidsmart.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R1869：坛维度独立昼时的 ServerLevel 侧接入点。
 *
 * <p>1.20.1 的 {@code ServerLevel.setDayTime} 写的是 {@code serverLevelData} 字段，
 * 而 {@code Level.getDayTime} 读的是 {@code levelData}——两边在构造时指向同一个对象，
 * 替换时必须**两个字段一起换**，否则读到的和写到的是两份数据。
 */
@Mixin(ServerLevel.class)
public interface AltarServerLevelDataAccessor {

    @Mutable
    @Accessor("f_8549_")
    void promaid$setServerLevelData(ServerLevelData data);
}
