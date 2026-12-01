package com.maidsmart.angel;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * R1367：玩家投降（仅「玩家挑战这一场」可触发）。
 *
 * <p>C2S：客户端按投降键发空包；服务端全量校验（{@code canSurrender}：挑战者本人 +
 * 战斗进行中），通过则调 {@code angel.surrender} 强制终止本场切磋。校验失败的提示
 * 走 action bar，不占聊天栏。R1482：不再广播玩家的投降姿势（YSM 皮肤不兼容）。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class AngelSurrenderNetworking {

    /** 服务端找天使的半径（格） */
    private static final double SEARCH_RANGE = 32.0D;
    /** R1423：J 键送别只认脚边的 0 态天使（与潜行 + 刷怪蛋同档的手边距离） */
    private static final double FAREWELL_RANGE = 6.0D;

    private AngelSurrenderNetworking() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(TryPacket.TYPE, StreamCodec.ofMember(TryPacket::encode, TryPacket::decode),
                TryPacket::handle);
        // R1564：消去天使键的专用包（与投降同一 registrar）
        r.playToServer(FarewellPacket.TYPE, StreamCodec.ofMember(FarewellPacket::encode, FarewellPacket::decode),
                FarewellPacket::handle);
    }

    /** 客户端：发「我要投降」 */
    public static void sendTry() {
        PacketDistributor.sendToServer(new TryPacket());
    }

    /** 客户端：发「送她离开」（R1564 消去天使键） */
    public static void sendFarewell() {
        PacketDistributor.sendToServer(new FarewellPacket());
    }

    /** C2S：请求送别（空包；服务端找脚边 0 态天使，找不到给一句 action bar 提示） */
    public record FarewellPacket() implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<FarewellPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_farewell"));

        public static void encode(FarewellPacket pkt, FriendlyByteBuf buf) {
        }

        public static FarewellPacket decode(FriendlyByteBuf buf) {
            return new FarewellPacket();
        }

        public static void handle(FarewellPacket pkt,
                                  net.neoforged.neoforge.network.handling.IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.flow() != PacketFlow.SERVERBOUND) {
                    return;
                }
                ServerPlayer player = (ServerPlayer) ctx.player();
                if (player == null || !(player.level() instanceof ServerLevel level)) {
                    return;
                }
                for (EntityBulletAngel angel : level.getEntitiesOfClass(EntityBulletAngel.class,
                        player.getBoundingBox().inflate(FAREWELL_RANGE))) {
                    if (!angel.getPhase().combat() && !angel.isDying() && !angel.isFarewell()
                            && !angel.isReviving() && !angel.isLeaving() && angel.isAlive()) {
                        angel.beginFarewell(player);
                        return;
                    }
                }
                // R1564：专门键位按了却没有可送别的她——action bar 一句轻提示（不进聊天栏）
                player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(
                                "chat.maid_smart.angel.farewellNone"), true);
            });
        }

        @Override
        public CustomPacketPayload.Type<FarewellPacket> type() {
            return TYPE;
        }
    }
    /** C2S：请求投降（空包；真正的校验全在服务端） */
    public record TryPacket() implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<TryPacket> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_surrender_try"));

        public static void encode(TryPacket pkt, FriendlyByteBuf buf) {
        }

        public static TryPacket decode(FriendlyByteBuf buf) {
            return new TryPacket();
        }

        public static void handle(TryPacket pkt, net.neoforged.neoforge.network.handling.IPayloadContext ctx) {
            ctx.enqueueWork(() -> {
                if (ctx.flow() != PacketFlow.SERVERBOUND) {
                    return;
                }
                ServerPlayer player = (ServerPlayer) ctx.player();
                if (player == null || !(player.level() instanceof ServerLevel level)) {
                    return;
                }
                // R1423：0 态天使就在脚边时，J 键 = 送她离开（鞠躬 + 台词 + 粒子散场，不算死亡）
                for (EntityBulletAngel angel : level.getEntitiesOfClass(EntityBulletAngel.class,
                        player.getBoundingBox().inflate(FAREWELL_RANGE))) {
                    if (!angel.getPhase().combat() && !angel.isDying() && !angel.isFarewell()
                            && !angel.isReviving() && !angel.isLeaving() && angel.isAlive()) {
                        angel.beginFarewell(player);
                        return;
                    }
                }
                for (EntityBulletAngel angel : level.getEntitiesOfClass(EntityBulletAngel.class,
                        player.getBoundingBox().inflate(SEARCH_RANGE))) {
                    if (angel.canSurrender(player)) {
                        angel.surrender(player);
                        return;
                    }
                    // R1552：非挑战链路（怪物先手/偷袭）的战斗，J 键强制解除她的战斗状态
                    if (angel.canForceStandDown()) {
                        angel.forceStandDown();
                        return;
                    }
                }
                // 【R1425】兜底：永爱之刃手术摘出实体登记表的窗口里，getEntitiesOfClass
                // 拿不到天使（她服务端仍在 tick，只是不在 uuid/id 登记表与 section 存储里），
                // 上面的两次扫描必然扑空 → J 键"没用"。改查自愈登记表（AngelUnwindHeal），
                // canSurrender 全量校验口径不变。位置被搬到 -999 的先按锚点写回再量距离。
                for (EntityBulletAngel angel : AngelUnwindHeal.trackedAngels()) {
                    if (angel.level() != level) {
                        continue;
                    }
                    angel.unwindRestore();
                    if (!angel.isAlive() || angel.isDying() || angel.isLeaving()) {
                        continue;
                    }
                    // 送别路径：0 态天使在脚边（与上面 6 格同口径；该窗口里扫不到她）
                    if (!angel.getPhase().combat() && !angel.isFarewell() && !angel.isReviving()
                            && angel.distanceToSqr(player) <= FAREWELL_RANGE * FAREWELL_RANGE) {
                        angel.beginFarewell(player);
                        return;
                    }
                    // 投降路径：挑战者本人 + 战斗进行中（与 canSurrender 同口径）
                    if (angel.canSurrender(player)
                            && angel.distanceToSqr(player) <= SEARCH_RANGE * SEARCH_RANGE) {
                        angel.surrender(player);
                        return;
                    }
                    // R1552：非挑战战斗的 J 键强制收手（同一兜底窗口）
                    if (angel.canForceStandDown()
                            && angel.distanceToSqr(player) <= SEARCH_RANGE * SEARCH_RANGE) {
                        angel.forceStandDown();
                        return;
                    }
                }
                // R1558：没有可停下的她 = 什么都不做（旧版这里会弹一句空提示）
            });
        }

        @Override
        public CustomPacketPayload.Type<TryPacket> type() {
            return TYPE;
        }
    }
}
