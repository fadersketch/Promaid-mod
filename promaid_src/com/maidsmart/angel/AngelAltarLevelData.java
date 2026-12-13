package com.maidsmart.angel;

import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.level.storage.WorldData;

/**
 * R1869：坛维度自己的昼时数据（做法同 The Aether 的 {@code AetherLevelData}）。
 *
 * <p>非主世界维度的默认 {@code DayTime} 一直代理到主世界：原版每 20 拍发时间包时读到的是
 * 主世界的昼时，逐拍补包只能压住先到的那条，后到的仍会让客户端闪 1~2 帧黑夜。
 *
 * <p>把坛维度的 {@code levelData} 换成这份子类后，{@code level.getDayTime()} /
 * {@code setDayTime()} 都落到自己的字段：
 * <ul>
 *   <li>原版 20 拍一次的时间包自然携带坛的昼时，不再夹带主世界时间；</li>
 *   <li>{@code ServerLevel.tickTime()} 的昼夜推进只动这份字段；</li>
 *   <li>天气、游戏时间等其余字段仍继承 {@link DerivedLevelData} 代理到主世界。</li>
 * </ul>
 */
public final class AngelAltarLevelData extends DerivedLevelData {

    private long dayTime;

    public AngelAltarLevelData(WorldData worldData, ServerLevelData overworldData, long dayTime) {
        super(worldData, overworldData);
        this.dayTime = dayTime;
    }

    @Override
    public long m_6792_() {
        return this.dayTime;
    }

    @Override
    public void m_6247_(long time) {
        this.dayTime = time;
    }
}
