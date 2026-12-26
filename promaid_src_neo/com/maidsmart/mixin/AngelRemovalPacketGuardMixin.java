package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2029：拦住外部模组绕过原版追踪拆线、直接向客户端广播的受保护天使删除包。
 * <p>外部 HardRemove / 死亡标记会在服务端实体仍存活（或只是被伪移除）时直接发
 * ClientboundRemoveEntitiesPacket，客户端实体被删掉后动作状态机与九层动画随之丢失。
 * 这里在发送出口过滤受保护天使的 id；原版追踪拆线（ServerEntity.removePairing）与本模组
 * resync 会通过 AngelGuard 的旁路放行，真实卸载/换维度/自收尾不受影响。
 */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class AngelRemovalPacketGuardMixin {

    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("HEAD"), cancellable = true)
    private void promaid$filterAngelRemovePacket(Packet<?> packet,
                                                  PacketSendListener listener,
                                                  CallbackInfo ci) {
        try {
            if (!(packet instanceof ClientboundRemoveEntitiesPacket remove)) {
                return;
            }
            IntList ids = remove.getEntityIds();
            boolean changed = false;
            for (int i = ids.size() - 1; i >= 0; i--) {
                int id = ids.getInt(i);
                for (ServerLevel level : this.server.getAllLevels()) {
                    if (AngelGuard.shouldSuppressRemovalId(level, id)) {
                        ids.removeInt(i);
                        changed = true;
                        break;
                    }
                }
            }
            if (changed && ids.isEmpty()) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRemovalPacketGuardMixin", ignored);
        }
    }
}
