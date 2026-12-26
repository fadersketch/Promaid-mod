package com.maidsmart.combat;

import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * R2052：玩家手持专武长矛左键戳刺的 C2S 请求包。
 *
 * <p>服务端只做校验与结算：区块已加载、主手仍是专武长矛、攻击冷却已满足，
 * 然后走 {@link AngelSpearItem#performStabAttack} 并重置攻击强度计时。
 */
public final class AngelSpearNetworking {

    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "angel_spear"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    private AngelSpearNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, StabPacket.class,
                StabPacket::encode, StabPacket::decode, StabPacket::handle);
    }

    public static void sendStab() {
        try {
            CHANNEL.sendToServer(new StabPacket());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelSpearNetworking.sendStab", ignored);
        }
    }

    public static final class StabPacket {

        public StabPacket() {
        }

        public static void encode(StabPacket pkt, FriendlyByteBuf buf) {
        }

        public static StabPacket decode(FriendlyByteBuf buf) {
            return new StabPacket();
        }

        public static void handle(StabPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player == null) {
                    return;
                }
                if (!player.m_9236_().m_7726_().m_5563_(
                        SectionPos.m_235865_(player.m_20185_()),
                        SectionPos.m_235865_(player.m_20189_()))) {
                    return;
                }
                ItemStack stack = player.m_21205_();
                if (!(stack.m_41720_() instanceof AngelSpearItem spear)) {
                    return;
                }
                if (!spear.canPlayerPerformStab(player)) {
                    return;
                }
                spear.performStabAttack(player, stack, EquipmentSlot.MAINHAND, true);
                player.m_36334_();
            });
            ctx.setPacketHandled(true);
        }
    }
}
