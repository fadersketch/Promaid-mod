package com.maidsmart.angel;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * R1879：切磋白心数值（S2C）。白心是独立于原版 absorption 的自定义层，客户端算不出来，
 * 服务端每次变化推一次；客户端只负责画 HUD。
 */
public final class DuelWhiteHeartsNetworking {

    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "duel_white_hearts"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private DuelWhiteHeartsNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, SyncPacket.class,
                SyncPacket::encode, SyncPacket::decode, SyncPacket::handle);
    }

    public static void send(ServerPlayer player, float amount) {
        if (player == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new SyncPacket(amount));
    }

    public static class SyncPacket {

        private final float amount;

        public SyncPacket(float amount) {
            this.amount = amount;
        }

        public static void encode(SyncPacket pkt, FriendlyByteBuf buf) {
            buf.writeFloat(pkt.amount);
        }

        public static SyncPacket decode(FriendlyByteBuf buf) {
            return new SyncPacket(buf.readFloat());
        }

        public static void handle(SyncPacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> com.maidsmart.client.WhiteHeartHud.set(pkt.amount));
            ctx.setPacketHandled(true);
        }
    }
}
