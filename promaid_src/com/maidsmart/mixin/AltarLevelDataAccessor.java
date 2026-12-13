package com.maidsmart.mixin;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.WritableLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R1869：坛维度独立昼时的 Level 侧接入点。
 *
 * <p>原版非主世界维度的 {@code levelData} 是 {@code DerivedLevelData}，它的
 * {@code getDayTime}/{@code setDayTime} 都代理到主世界。要把坛的昼时真正独立出来，
 * 必须在维度加载后把 {@code Level.levelData} 换成自己的 {@code ServerLevelData}
 * （做法与 The Aether 的 {@code AetherLevelData} 相同）。
 *
 * <p>{@code levelData} 是 {@code protected final}，只能用 {@link Mutable} 访问器替换。
 */
@Mixin(Level.class)
public interface AltarLevelDataAccessor {

    @Mutable
    @Accessor("f_46442_")
    void promaid$setLevelData(WritableLevelData data);
}
