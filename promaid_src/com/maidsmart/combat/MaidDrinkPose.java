package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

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
public final class MaidDrinkPose {

    private static final String PROTOCOL = "1";

    /** 最长一段"喝"（窗口上限，防止记录悬挂） */
    private static final int MAX_TICKS = 200;

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "drink_pose"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    /** 女仆 UUID → 这一段还剩多少拍 */
    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    private MaidDrinkPose() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, PosePacket.class,
                PosePacket::encode, PosePacket::decode, PosePacket::handle);
    }

    /**
     * 开始一段"正在喝"：在客户端把使用中旗标打上，展示件就是这一瓶。
     *
     * @param used 她这一次真正喝下去的那一瓶（只取它的外观，不进任何槽位）
     */
    public static void start(EntityMaid maid, ItemStack used, int ticks) {
        if (maid == null || used == null || used.m_41619_() || maid.m_9236_().f_46443_) {
            return;
        }
        try {
            if (ACTIVE.size() > 64) {
                ACTIVE.clear();
            }
            ACTIVE.put(maid.m_20148_(), new State(Math.max(1, Math.min(MAX_TICKS, ticks))));
            send(maid, used, true);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    /** R1462：转段/复位时同时撤掉客户端这份独立的喝药姿势。 */
    public static void stop(EntityMaid maid) {
        if (maid == null || maid.m_9236_().f_46443_) {
            return;
        }
        try {
            if (ACTIVE.remove(maid.m_20148_()) != null) {
                send(maid, ItemStack.f_41583_, false);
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
            UUID id = maid.m_20148_();
            State st = ACTIVE.get(id);
            if (st == null) {
                return;
            }
            long now = maid.m_9236_().m_46467_();
            if (st.lastTick == now) {
                return; // core 行为同一拍可能被评估多次，只扣一次
            }
            st.lastTick = now;
            if (--st.left > 0) {
                return;
            }
            ACTIVE.remove(id);
            send(maid, ItemStack.f_41583_, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    private static void send(EntityMaid maid, ItemStack stack, boolean start) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> maid),
                new PosePacket(maid.m_19879_(), start ? stack.m_41777_() : ItemStack.f_41583_, start));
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
    public record PosePacket(int id, ItemStack stack, boolean start) {

        public static void encode(PosePacket pkt, FriendlyByteBuf buf) {
            buf.writeInt(pkt.id);
            buf.writeBoolean(pkt.start);
            buf.m_130055_(pkt.stack);
        }

        public static PosePacket decode(FriendlyByteBuf buf) {
            int id = buf.readInt();
            boolean start = buf.readBoolean();
            return new PosePacket(id, buf.m_130267_(), start);
        }

        public static void handle(PosePacket pkt, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> com.maidsmart.client.MaidDrinkPoseClient.apply(
                    pkt.id, pkt.stack, pkt.start));
            ctx.setPacketHandled(true);
        }
    }
}
