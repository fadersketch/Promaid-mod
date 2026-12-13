package com.maidsmart.mixin;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.WritableLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R1869：坛维度独立昼时的 Level 侧接入点（NeoForge 镜像）。
 *
 * <p>非主世界维度的 {@code levelData} 是 {@code DerivedLevelData}，昼时一直代理到主世界。
 * 把坛维度的 {@code levelData} 换成 {@link com.maidsmart.angel.AngelAltarLevelData}
 * （做法同 The Aether 的 {@code AetherLevelData}），原版时间包才会携带坛自己的昼时。
 */
@Mixin(Level.class)
public interface AltarLevelDataAccessor {

    @Mutable
    @Accessor("levelData")
    void promaid$setLevelData(WritableLevelData data);
}
