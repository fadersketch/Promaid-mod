package com.maidsmart.mixin;

import net.minecraft.world.level.entity.EntityAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Set;
import java.util.UUID;

/**
 * R2024：读取实体管理器的 knownUuids 集合，用于清理外部硬摘除后残留的 UUID 占位，
 * 让 {@code ServerLevel.addEntity} 能重新登记受保护天使。
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager")
public interface PersistentEntitySectionManagerKnownUuidsAccessor {

    @Accessor("knownUuids")
    Set<UUID> promaid$getKnownUuids();

    /** R2086：直接走无事件登记，绕开 EntityJoinLevelEvent 的取消/类型封禁。 */
    @Invoker("addNewEntityWithoutEvent")
    boolean promaid$addNewEntityWithoutEvent(EntityAccess entity);
}
