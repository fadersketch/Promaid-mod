package com.maidsmart.combat;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * R1380：把"这道发光是本模组打的"广播给正在追踪她的客户端（S2C，{@code id + 开/关}）。
 *
 * <p>只做一件事：维护客户端那一张 {@link PromaidGlowMarks} 名单。金色描边的判据在
 * {@code MaidGlowGoldMixin}：{@code 名单里 + 配置开关开着} 才染金，其余发光一律原版白边。
 *
 * <p>不跟别的通道合用是有意的：这张表只描述"我们自己的光标"，与拴绳状态、骑乘链路
 * 的生命周期都不一致（例如骑乘指挥棒的"待选光标"在还没绑定时就要亮）。
 */
public final class PromaidGlowNetworking {
    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "glow_mark"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    private PromaidGlowNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, MarkPacket.class,
                MarkPacket::encode, MarkPacket::decode, MarkPacket::handle);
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
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> entity),
                    new MarkPacket(entity.m_19879_(), on));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidGlowNetworking", ignored);
        }
    }

    public static class MarkPacket {
        public final int entityId;
        public final boolean on;

        public MarkPacket(int entityId, boolean on) {
            this.entityId = entityId;
            this.on = on;
        }

        public static void encode(MarkPacket pkt, FriendlyByteBuf buf) {
            buf.writeInt(pkt.entityId);
            buf.writeBoolean(pkt.on);
        }

        public static MarkPacket decode(FriendlyByteBuf buf) {
            return new MarkPacket(buf.readInt(), buf.readBoolean());
        }

        public static void handle(MarkPacket pkt, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                if (pkt.on) {
                    PromaidGlowMarks.mark(pkt.entityId);
                } else {
                    PromaidGlowMarks.unmark(pkt.entityId);
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }
}
