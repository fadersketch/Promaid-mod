package com.maidsmart.combat;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * R1380：把"这道发光是本模组打的"广播给正在追踪她的客户端（S2C，{@code id + 开/关}）。
 *
 * <p>只做一件事：维护客户端那一张 {@link PromaidGlowMarks} 名单。金色描边的判据在
 * {@code MaidGlowGoldMixin}：{@code 名单里 + 配置开关开着} 才染金，其余发光一律原版白边。
 *
 * <p>不跟别的通道合用是有意的：这张表只描述"我们自己的光标"，与拴绳状态、骑乘链路
 * 的生命周期都不一致（例如骑乘指挥棒的"待选光标"在还没绑定时就要亮）。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class PromaidGlowNetworking {

    private PromaidGlowNetworking() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToClient(MarkPacket.TYPE,
                StreamCodec.ofMember(MarkPacket::encode, MarkPacket::decode),
                MarkPacket::handle);
    }

    /** 我们给她打了一道发光（须在 {@code setGlowingTag(true)} 之后调用） */
    public static void mark(Entity entity) {
        send(entity, true);
    }

    /** 我们撤掉了自己打的那道发光 */
    public static void unmark(Entity entity) {
        send(entity, false);
    }

    private static void send(Entity entity, boolean on) {
        if (entity == null) {
            return;
        }
        try {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(entity, new MarkPacket(entity.getId(), on));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidGlowNetworking", ignored);
        }
    }

    public static class MarkPacket implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<MarkPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "glow_mark"));

        public final int entityId;
        public final boolean on;

        public MarkPacket(int entityId, boolean on) {
            this.entityId = entityId;
            this.on = on;
        }

        public static void encode(MarkPacket pkt, FriendlyByteBuf buf) {
            buf.writeVarInt(pkt.entityId);
            buf.writeBoolean(pkt.on);
        }

        public static MarkPacket decode(FriendlyByteBuf buf) {
            return new MarkPacket(buf.readVarInt(), buf.readBoolean());
        }

        public static void handle(MarkPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (pkt.on) {
                    PromaidGlowMarks.mark(pkt.entityId);
                } else {
                    PromaidGlowMarks.unmark(pkt.entityId);
                }
            });
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
