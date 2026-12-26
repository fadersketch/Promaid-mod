package com.maidsmart.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R2003：读取 {@code SynchedEntityData.f_135345_}（Forge 1.20.1 镜像），供 {@code AngelGuard} 清理
 * 外部写入天使同步数据的非有限浮点值（NaN / 正负无穷），避免外部用同步偏移破坏 {@code getHealth()} 返回值。
 * R2102：额外暴露 owner 实体，供 SyncDiag 把同步写入归因到具体实体。
 */
@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataItemsAccessor {

    @Accessor("f_135345_")
    Int2ObjectMap<SynchedEntityData.DataItem<?>> promaid$getItemsById();

    @Accessor("f_135344_")
    Entity promaid$getOwner();
}
