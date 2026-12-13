package com.maidsmart.angel;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * R1868：殉道坛维度的独立昼时（S2C，NeoForge 镜像）。
 *
 * <p>原版每 20 拍会给每个维度发一次时间包；非主世界的 {@code dayTime} 由
 * {@code DerivedLevelData} 代理到主世界，所以坛里偶尔会收到一条主世界时间的包，
 * 天空闪一下黑夜再被逐拍补包拉回黄昏。逐拍补包只能压住同一拍之前到达的那条，压不住后到的。
 *
 * <p>这里改成坛维度自己的钟：{@code AngelAltar} 每拍把权威值（非切磋固定黄昏，
 * 切磋期间由天使的拨钟接管）通过这条包发给坛内玩家；客户端在 {@code ClientTickEvent.Post}
 * 统一写回 {@code ClientLevel.dayTime}——渲染前最后一手，任何原版时间包都覆盖不掉它。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class AltarTimeNetworking {

    /** 客户端判维度用（不把 AngelAltar 的服务端静态字段拉进客户端）。 */
    public static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> ALTAR_DIMENSION =
            net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION,
                    ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_altar"));

    private AltarTimeNetworking() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TimePacket.TYPE,
                StreamCodec.ofMember(TimePacket::encode, TimePacket::decode),
                TimePacket::handle);
    }

    /** 发给该维度里的所有玩家（每拍一次，值由 {@code AngelAltar} 统一算）。 */
    public static void send(ServerLevel level, long dayTime) {
        if (level == null) {
            return;
        }
        PacketDistributor.sendToPlayersInDimension(level, new TimePacket(dayTime));
    }

    /** 入场只补发给刚传送进来的那一名玩家。 */
    public static void sendTo(ServerPlayer player, long dayTime) {
        if (player == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player, new TimePacket(dayTime));
    }

    public record TimePacket(long dayTime) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<TimePacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "altar_time"));

        public void encode(FriendlyByteBuf buf) {
            buf.writeLong(this.dayTime);
        }

        public static TimePacket decode(FriendlyByteBuf buf) {
            return new TimePacket(buf.readLong());
        }

        public static void handle(TimePacket pkt, IPayloadContext ctx) {
            // 只在客户端收到（S2C）；Lambda 里的客户端类在服务端不会被解析
            ctx.enqueueWork(() -> com.maidsmart.client.AltarTimeClient.accept(pkt.dayTime));
        }

        @Override
        public CustomPacketPayload.Type<TimePacket> type() {
            return TYPE;
        }
    }
}
