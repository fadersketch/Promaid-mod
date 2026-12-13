package com.maidsmart.angel;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * R1868：殉道坛维度的独立昼时（S2C）。
 *
 * <p>原版每 20 拍会给每个维度发一次 {@code ClientboundSetTimePacket}；非主世界的
 * {@code dayTime} 由 {@code DerivedLevelData} 代理到主世界，所以坛里偶尔会收到一条
 * 主世界时间的包，天空闪一下黑夜再被逐拍补包拉回黄昏。逐拍补包只能压住同一拍之前
 * 到达的那条，压不住后到的。
 *
 * <p>这里改成坛维度自己的钟：{@code AngelAltar} 每拍把权威值（非切磋固定黄昏，
 * 切磋期间由天使的拨钟接管）通过这条包发给坛内玩家；客户端在 {@code ClientTickEvent}
 * 的 END 统一写回 {@code ClientLevel.dayTime}——渲染前最后一手，任何原版时间包都
 * 覆盖不掉它。原版包不再参与坛维度的天空。
 */
public final class AltarTimeNetworking {

    private static final String PROTOCOL = "1";

    /** 客户端判维度用（不把 AngelAltar 的服务端静态字段拉进客户端）。 */
    public static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> ALTAR_DIMENSION =
            net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_256858_,
                    new ResourceLocation("maid_smart", "angel_altar"));

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "altar_time"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private AltarTimeNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, TimePacket.class,
                TimePacket::encode, TimePacket::decode, TimePacket::handle);
    }

    /** 发给该维度里的所有玩家（每拍一次，值由 {@code AngelAltar} 统一算）。 */
    public static void send(ServerLevel level, long dayTime) {
        if (level == null || level.m_7654_() == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.DIMENSION.with(level::m_46472_), new TimePacket(dayTime));
    }

    /** 入场只补发给刚传送进来的那一名玩家。 */
    public static void sendTo(net.minecraft.server.level.ServerPlayer player, long dayTime) {
        if (player == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new TimePacket(dayTime));
    }

    public record TimePacket(long dayTime) {

        public static void encode(TimePacket pkt, FriendlyByteBuf buf) {
            buf.writeLong(pkt.dayTime);
        }

        public static TimePacket decode(FriendlyByteBuf buf) {
            return new TimePacket(buf.readLong());
        }

        public static void handle(TimePacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            // 只在客户端收到（S2C）；Lambda 里的客户端类在服务端不会被解析
            ctx.enqueueWork(() -> com.maidsmart.client.AltarTimeClient.accept(pkt.dayTime));
            ctx.setPacketHandled(true);
        }
    }
}
