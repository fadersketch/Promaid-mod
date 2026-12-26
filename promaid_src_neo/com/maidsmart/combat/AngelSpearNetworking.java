package com.maidsmart.combat;

import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * R2052：玩家手持专武长矛左键戳刺的 C2S 请求包。
 *
 * <p>服务端只做校验与结算：区块已加载、主手仍是专武长矛、攻击冷却已满足，
 * 然后走 {@link AngelSpearItem#performStabAttack} 并重置攻击强度计时。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class AngelSpearNetworking {

    private AngelSpearNetworking() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(StabPacket.TYPE,
                StreamCodec.ofMember(StabPacket::encode, StabPacket::decode),
                StabPacket::handle);
    }

    public static void sendStab() {
        try {
            PacketDistributor.sendToServer(new StabPacket());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelSpearNetworking.sendStab", ignored);
        }
    }

    public record StabPacket() implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<StabPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_spear_stab"));

        public static void encode(StabPacket pkt, FriendlyByteBuf buf) {
        }

        public static StabPacket decode(FriendlyByteBuf buf) {
            return new StabPacket();
        }

        public static void handle(StabPacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.flow() != PacketFlow.SERVERBOUND) {
                    return;
                }
                if (!(ctx.player() instanceof ServerPlayer player)) {
                    return;
                }
                if (!player.level().getChunkSource().hasChunk(
                        SectionPos.blockToSectionCoord(player.getX()),
                        SectionPos.blockToSectionCoord(player.getZ()))) {
                    return;
                }
                ItemStack stack = player.getMainHandItem();
                if (!(stack.getItem() instanceof AngelSpearItem spear)) {
                    return;
                }
                if (!spear.canPlayerPerformStab(player)) {
                    return;
                }
                spear.performStabAttack(player, stack, EquipmentSlot.MAINHAND, true);
                player.resetAttackStrengthTicker();
            });
        }

        @Override
        public CustomPacketPayload.Type<StabPacket> type() {
            return TYPE;
        }
    }
}
