package com.maidsmart.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * R2003：直接调用 ServerLevel 的私有 addEntity（Forge 1.20.1 镜像）。
 * <p>只用于把被外部模组强行摘出世界的存活天使补回实体管理器；不走 addFreshEntity 的
 * 入世界事件链，避免外部模组用「实体类型封禁/入世界取消」把已存在的存活天使永久拦在世界外。
 */
@Mixin(ServerLevel.class)
public interface ServerLevelAddEntityAccessor {
    @Invoker("m_8872_")
    boolean promaid$addEntityWithoutEvent(Entity entity);
}
