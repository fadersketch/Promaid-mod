package com.maidsmart.angel;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * R1879：切磋白心数值（S2C，NeoForge 镜像）。白心是独立于原版 absorption 的自定义层，
 * 客户端算不出来，服务端每次变化推一次；客户端只负责画 HUD。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class DuelWhiteHeartsNetworking {

    private DuelWhiteHeartsNetworking() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(SyncPacket.TYPE,
                StreamCodec.ofMember(SyncPacket::encode, SyncPacket::decode),
                SyncPacket::handle);
    }

    public static void send(ServerPlayer player, float amount) {
        if (player == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player, new SyncPacket(amount));
    }

    public record SyncPacket(float amount) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<SyncPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "duel_white_hearts"));

        public void encode(FriendlyByteBuf buf) {
            buf.writeFloat(this.amount);
        }

        public static SyncPacket decode(FriendlyByteBuf buf) {
            return new SyncPacket(buf.readFloat());
        }

        public static void handle(SyncPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> com.maidsmart.client.WhiteHeartHud.set(pkt.amount));
        }

        @Override
        public CustomPacketPayload.Type<SyncPacket> type() {
            return TYPE;
        }
    }
}
