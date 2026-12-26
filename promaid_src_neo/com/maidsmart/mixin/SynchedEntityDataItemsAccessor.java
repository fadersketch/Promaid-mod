package com.maidsmart.mixin;

import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.network.syncher.SyncedDataHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * R2003：读取 {@code SynchedEntityData.itemsById}，供 {@code AngelGuard} 清理外部写入天使同步数据的
 * 非有限浮点值（NaN / 正负无穷），避免外部用同步偏移破坏 {@code getHealth()} 返回值。
 * R2102：额外暴露 owner 实体，供 SyncDiag 把同步写入归因到具体实体。
 */
@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataItemsAccessor {

    @Accessor("itemsById")
    SynchedEntityData.DataItem<?>[] promaid$getItemsById();

    @Accessor("entity")
    SyncedDataHolder promaid$getOwner();
}
