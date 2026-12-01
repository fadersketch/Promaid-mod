package com.maidsmart.angel;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * R1367：玩家投降（仅「玩家挑战这一场」可触发）。
 *
 * <p>C2S：客户端按投降键发空包；服务端全量校验（{@code canSurrender}：挑战者本人 +
 * 战斗进行中），通过则调 {@code angel.surrender} 强制终止本场切磋。校验失败的提示
 * 走 action bar，不占聊天栏。R1482：不再广播玩家的投降姿势（YSM 皮肤不兼容）。
 */
public final class AngelSurrenderNetworking {

    private static final String PROTOCOL = "1";
    /** 服务端找天使的半径（格） */
    private static final double SEARCH_RANGE = 32.0D;
    /** R1423：J 键送别只认脚边的 0 态天使（与潜行 + 刷怪蛋同档的手边距离） */
    private static final double FAREWELL_RANGE = 6.0D;

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "angel_surrender"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private AngelSurrenderNetworking() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, TryPacket.class,
                TryPacket::encode, TryPacket::decode, TryPacket::handle);
        // R1564：消去天使键的专用包（与投降同一条通道）
        CHANNEL.registerMessage(1, FarewellPacket.class,
                FarewellPacket::encode, FarewellPacket::decode, FarewellPacket::handle);
    }

    /** 客户端：发「我要投降」 */
    public static void sendTry() {
        CHANNEL.sendToServer(new TryPacket());
    }

    /** 客户端：发「送她离开」（R1564 消去天使键） */
    public static void sendFarewell() {
        CHANNEL.sendToServer(new FarewellPacket());
    }

    /** C2S：请求送别（空包；服务端找脚边 0 态天使，找不到给一句 action bar 提示） */
    public static class FarewellPacket {

        public static void encode(FarewellPacket pkt, FriendlyByteBuf buf) {
        }

        public static FarewellPacket decode(FriendlyByteBuf buf) {
            return new FarewellPacket();
        }

        public static void handle(FarewellPacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player == null || !(player.m_9236_() instanceof ServerLevel level)) {
                    return;
                }
                for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class,
                        player.m_20191_().m_82400_(FAREWELL_RANGE))) {
                    if (!angel.getPhase().combat() && !angel.isDying() && !angel.isFarewell()
                            && !angel.isReviving() && !angel.isLeaving() && angel.m_6084_()) {
                        angel.beginFarewell(player);
                        return;
                    }
                }
                // R1564：专门键位按了却没有可送别的她——action bar 一句轻提示（不进聊天栏）
                player.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "chat.maid_smart.angel.farewellNone"), true);
            });
            ctx.setPacketHandled(true);
        }
    }
    /** C2S：请求投降（空包；真正的校验全在服务端） */
    public static class TryPacket {

        public static void encode(TryPacket pkt, FriendlyByteBuf buf) {
        }

        public static TryPacket decode(FriendlyByteBuf buf) {
            return new TryPacket();
        }

        public static void handle(TryPacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> {
                ServerPlayer player = ctx.getSender();
                if (player == null || !(player.m_9236_() instanceof ServerLevel level)) {
                    return;
                }
                // R1423：0 态天使就在脚边时，J 键 = 送她离开（鞠躬 + 台词 + 粒子散场，不算死亡）
                for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class,
                        player.m_20191_().m_82400_(FAREWELL_RANGE))) {
                    if (!angel.getPhase().combat() && !angel.isDying() && !angel.isFarewell()
                            && !angel.isReviving() && !angel.isLeaving() && angel.m_6084_()) {
                        angel.beginFarewell(player);
                        return;
                    }
                }
                for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class,
                        player.m_20191_().m_82400_(SEARCH_RANGE))) {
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
                // R1558：没有可停下的她 = 什么都不做（旧版这里会弹一句空提示）
            });
            ctx.setPacketHandled(true);
        }
    }
}
