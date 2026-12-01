package com.maidsmart.emotion;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.lwjgl.glfw.GLFW;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 情绪交互键位（早期内部二百八十五）——默认不绑键【摸摸头】/【抱抱】，
 * 注册进原版按键设置（"Promaid 建造"分类同款，玩家可改键）。
 *
 * R1511：默认改为未指定，避免与其它模组抢键；玩法不变，玩家自己指定即可。
 * 客户端 tick 轮询 consumeClick → 发 C2S 动作包，服务端做
 * 视线/归属/冷却全量校验（见 EmotionNetworking）。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class EmotionKeysClient {
    /** 摸摸头（R1511 起默认不绑键） */
    public static KeyMapping MAID_PAT = null;
    /** 抱抱（R1511 起默认不绑键） */
    public static KeyMapping MAID_HUG = null;

    private EmotionKeysClient() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        // R1511：摸摸头 / 抱抱默认不绑键（GLFW_KEY_UNKNOWN）——玩家在按键设置里自己指定
        MAID_PAT = new KeyMapping("key.promaid.maid_pat",
                GLFW.GLFW_KEY_UNKNOWN, "key.categories.promaid");
        MAID_HUG = new KeyMapping("key.promaid.maid_hug",
                GLFW.GLFW_KEY_UNKNOWN, "key.categories.promaid");
        event.register(MAID_PAT);
        event.register(MAID_HUG);
        // tick 轮询挂 FORGE 总线（客户端启动即生效）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(new TickPoll());
    }

    /** 客户端 tick 轮询按键（consumeClick 排队计数，按一次发一次）。
     *  无需 Screen 判断——原版机制下 Screen 打开时按键不会进入 KeyMapping 计数。
     *  R1511：默认键改为未指定，由玩家自行绑定；轮询与发包逻辑不变。 */
    private static final class TickPoll {
        private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();

        @SubscribeEvent
        public void onClientTick(ClientTickEvent.Post event) {
Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) {
                return; // 无玩家
            }
            while (MAID_PAT != null && MAID_PAT.consumeClick()) {
                LOG.info("emotion key: PAT pressed, sending C2S");
                PacketDistributor.sendToServer(new EmotionNetworking.TriggerEmotionPacket(0));
            }
            while (MAID_HUG != null && MAID_HUG.consumeClick()) {
                LOG.info("emotion key: HUG pressed, sending C2S");
                PacketDistributor.sendToServer(new EmotionNetworking.TriggerEmotionPacket(1));
            }
        }
    }
}
