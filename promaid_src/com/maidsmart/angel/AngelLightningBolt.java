package com.maidsmart.angel;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;

/**
 * R1455：金色闪电——沿用原版 {@link LightningBolt} 的实体与渲染管线（原版折线形状），
 * 只做三件事：纯视觉（不点火、不伤害）、客户端染成金色、播放雷声时静音。
 * <p>用独立实体类型而不是给原版闪电打标记：客户端渲染器/静音 Mixin 可以直接按类判断，
 * 不依赖 persistentData 在实体生成包里的同步。
 */
public class AngelLightningBolt extends LightningBolt {

    public AngelLightningBolt(EntityType<? extends LightningBolt> type, Level level) {
        super(type, level);
        this.m_20874_(true); // setVisualOnly：不点燃方块、不伤害实体
    }
}
