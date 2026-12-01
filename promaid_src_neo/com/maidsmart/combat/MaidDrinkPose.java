package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * R1377：喝药 / 喝牛奶的「使用中」表现——让 女仆框架 的 {@code use_offhand:drink} 真正播出来。
 *
 * <p>需求："天使跟女仆都不会播放喝药水的动画。明明都有喝的行为但就是不播放动画。"
 * 根因：{@code SelfPreservationBehavior} 的每个饮用入口都是 {@code finishUsingItem} 立即结算，
 * 从不 {@code startUsingItem}，于是 {@code isUsingItem()} 恒 false；而 女仆框架 的 use 分支与天使的
 * {@code usePredicate} 都只认这个旗标。
 *
 * <p>做法：只在**客户端**打旗标（{@code DATA_LIVING_ENTITY_FLAGS} 的两位 + {@code useItem}），
 * 服务端不进入使用态——否则 女仆框架 会当成她真在用副手（受弹射物不再举盾、弩/三叉戟任务让位）。
 * {@code useItemRemaining} 钉成大数，客户端永远走不到 {@code finishUsingItem}（效果不会加两遍）。
 * 起止各一包（S2C），R1462 起窗口由每拍必到的 {@code 女仆 tick 事件} 驱动。
 */
@EventBusSubscriber(modid = "promaid", bus = EventBusSubscriber.Bus.MOD)
public final class MaidDrinkPose {

    /** 最长一段"喝"（窗口上限，防止记录悬挂） */
    private static final int MAX_TICKS = 200;

    /** 女仆 UUID → 这一段还剩多少拍 */
    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    private MaidDrinkPose() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(PosePacket.TYPE,
                StreamCodec.ofMember(PosePacket::encode, PosePacket::decode),
                PosePacket::handle);
    }

    /**
     * 开始一段"正在喝"：在客户端把使用中旗标打上，展示件就是这一瓶。
     *
     * @param used 她这一次真正喝下去的那一瓶（只取它的外观，不进任何槽位）
     */
    public static void start(EntityMaid maid, ItemStack used, int ticks) {
        if (maid == null || used == null || used.isEmpty() || maid.level().isClientSide()) {
            return;
        }
        try {
            if (ACTIVE.size() > 64) {
                ACTIVE.clear();
            }
            ACTIVE.put(maid.getUUID(), new State(Math.max(1, Math.min(MAX_TICKS, ticks))));
            send(maid, used, true);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    /** R1462：转段/复位时同时撤掉客户端这份独立的喝药姿势。 */
    public static void stop(EntityMaid maid) {
        if (maid == null || maid.level().isClientSide()) {
            return;
        }
        try {
            if (ACTIVE.remove(maid.getUUID()) != null) {
                send(maid, ItemStack.EMPTY, false);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    /** 每 tick 一次：走完就撤旗标（无记录时零开销） */
    public static void tick(EntityMaid maid) {
        if (ACTIVE.isEmpty() || maid == null) {
            return;
        }
        try {
            UUID id = maid.getUUID();
            State st = ACTIVE.get(id);
            if (st == null) {
                return;
            }
            long now = maid.level().getGameTime();
            if (st.lastTick == now) {
                return; // core 行为同一拍可能被评估多次，只扣一次
            }
            st.lastTick = now;
            if (--st.left > 0) {
                return;
            }
            ACTIVE.remove(id);
            send(maid, ItemStack.EMPTY, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    private static void send(EntityMaid maid, ItemStack stack, boolean start) {
        PacketDistributor.sendToPlayersTrackingEntity(maid,
                new PosePacket(maid.getId(), start ? stack.copy() : ItemStack.EMPTY, start));
    }

    /** 女仆 UUID → 剩余拍数 + 上一次真正扣数的 gameTime */
    private static final class State {
        int left;
        long lastTick = Long.MIN_VALUE;

        State(int left) {
            this.left = left;
        }
    }

    /** S2C：给一只女仆打上 / 撤掉"正在喝" */
    public record PosePacket(int id, ItemStack stack, boolean start)
            implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<PosePacket> TYPE =
                new CustomPacketPayload.Type<>(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                                "maid_smart", "drink_pose"));

        public void encode(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(this.id);
            buf.writeBoolean(this.start);
            // 【R1378】必须用 OPTIONAL：1.21.1 的 ItemStack.STREAM_CODEC 对空栈直接抛
            // "Empty ItemStack not allowed"，而撤旗标那一包带的正是空栈——编码异常会把
            // 玩家踢下线（实测：喝药结束那一拍连接丢失）。
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, this.stack);
        }

        public static PosePacket decode(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            boolean start = buf.readBoolean();
            return new PosePacket(id, ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), start);
        }

        public static void handle(PosePacket pkt, IPayloadContext ctx) {
            ctx.enqueueWork(() -> com.maidsmart.client.MaidDrinkPoseClient.apply(
                    pkt.id, pkt.stack, pkt.start));
        }

        @Override
        public CustomPacketPayload.Type<PosePacket> type() {
            return TYPE;
        }
    }
}
