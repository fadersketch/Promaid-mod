package com.maidsmart.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2112：原版 {@code ChunkMap.addEntity} 在同一个实体网络 id 已登记时直接抛
 * {@code IllegalStateException("Entity is already tracked!")} 并崩服。外部模组的强删/重登记/残留实例会造成重复登记与同 UUID 残影；这里在入表前
 * 兜底去重，保留已在表中的 TrackedEntity，只跳过重复登记并留一条节流日志。
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapDuplicateGuardMixin {

    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    @Final
    private Int2ObjectMap<Object> entityMap;

    private static final java.util.concurrent.ConcurrentHashMap<String, Long> PROMAID_DUP_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Inject(method = "addEntity(Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true)
    private void promaid$skipDuplicateTrackedEntity(Entity entity, CallbackInfo ci) {
        if (entity == null || entityMap == null) {
            return;
        }
        int id = entity.getId();
        if (!entityMap.containsKey(id)) {
            return;
        }
        ci.cancel();
        try {
            String dim = level == null ? "?" : level.dimension().location().toString();
            String key = dim + ":" + id;
            long now = System.currentTimeMillis();
            Long prev = PROMAID_DUP_AT.get(key);
            if (prev != null && now - prev < 5000L) {
                return;
            }
            if (PROMAID_DUP_AT.size() > 512) {
                PROMAID_DUP_AT.clear();
            }
            PROMAID_DUP_AT.put(key, now);
            com.maidsmart.tool.PromaidLog.log("实体去重",
                    "跳过重复登记 id=" + id + " uuid=" + entity.getUUID()
                            + " dim=" + dim + " type=" + entity.getType().toString());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("ChunkMapDuplicateGuardMixin", ignored);
        }
    }
}
