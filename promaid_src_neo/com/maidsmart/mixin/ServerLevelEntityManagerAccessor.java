package com.maidsmart.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R2024：读取 {@code ServerLevel.entityManager}（PersistentEntitySectionManager），
 * 供 {@code AngelUnwindHeal} 在外部直接 untrack 后清除残留 knownUuids 并恢复 chunkVisibility。
 */
@Mixin(ServerLevel.class)
public interface ServerLevelEntityManagerAccessor {

    @Accessor("entityManager")
    PersistentEntitySectionManager<Entity> promaid$getEntityManager();
}
