package com.maidsmart.angel;

import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.level.storage.WorldData;

/**
 * R1869：坛维度自己的昼时数据（NeoForge 镜像，做法同 The Aether 的 {@code AetherLevelData}）。
 *
 * <p>非主世界维度的默认 {@code DayTime} 一直代理到主世界：原版每 20 拍发时间包时读到的是
 * 主世界的昼时，逐拍补包只能压住先到的那条，后到的仍会让客户端闪 1~2 帧黑夜。
 *
 * <p>把坛维度的 {@code levelData} 换成这份子类后，{@code level.getDayTime()} /
 * {@code setDayTime()} 都落到自己的字段；天气、游戏时间等其余字段仍继承
 * {@link DerivedLevelData} 代理到主世界。
 */
public final class AngelAltarLevelData extends DerivedLevelData {

    private long dayTime;

    public AngelAltarLevelData(WorldData worldData, ServerLevelData overworldData, long dayTime) {
        super(worldData, overworldData);
        this.dayTime = dayTime;
    }

    @Override
    public long getDayTime() {
        return this.dayTime;
    }

    @Override
    public void setDayTime(long time) {
        this.dayTime = time;
    }
}
