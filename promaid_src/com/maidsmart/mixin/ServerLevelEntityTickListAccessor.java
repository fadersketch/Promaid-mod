package com.maidsmart.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R2002：读取 {@code ServerLevel.f_143243_}（EntityTickList），供 {@code AngelUnwindHeal}
 * 在外部模组把天使从实体 tick 列表摘除后幂等补回。只暴露读取；不修改全局列表规则。
 */
@Mixin(ServerLevel.class)
public interface ServerLevelEntityTickListAccessor {

    @Accessor("f_143243_")
    EntityTickList promaid$getEntityTickList();
}
