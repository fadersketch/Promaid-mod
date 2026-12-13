package com.maidsmart.client;

import com.maidsmart.angel.AltarTimeNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * R1868：坛维度独立昼时的客户端落地（NeoForge 镜像）。
 *
 * <p>{@link com.maidsmart.angel.AltarTimeNetworking} 每拍把坛的权威昼时送下来，这里只做
 * 一件事：在 {@code ClientTickEvent.Post}（本拍实体阶段已结束、渲染还没开始）把它写回
 * {@code ClientLevel.dayTime}。原版每 20 拍一次的时间包可能在本拍的任何位置到达，
 * 但都会被这一手压回坛自己的钟——不再出现「闪一下黑夜又变回黄昏」。
 *
 * <p>超过 5 秒没收到包（退维度 / 服务端没在推）就停手，让原版时间正常走。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AltarTimeClient {

    /** 非切磋时坛固定在黄昏；与服务端 {@code AngelAltar.ALTAR_DUSK} 同值。 */
    private static final long FALLBACK_DUSK = 12500L;
    private static final long TTL_MS = 5000L;

    private static volatile long altarDayTime = FALLBACK_DUSK;
    private static volatile long lastPacketAt;

    private AltarTimeClient() {
    }

    /** 服务端包到达（在客户端主线程执行）。 */
    public static void accept(long dayTime) {
        altarDayTime = dayTime;
        lastPacketAt = System.currentTimeMillis();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        if (!level.dimension().equals(AltarTimeNetworking.ALTAR_DIMENSION)) {
            return;
        }
        if (System.currentTimeMillis() - lastPacketAt > TTL_MS) {
            return;
        }
        level.setDayTime(altarDayTime);
    }
}
