package com.maidsmart.client;

import com.maidsmart.angel.AngelSurrenderNetworking;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * R1367：投降键位。默认 J（G/H 情绪、Z 建造已占用；原版零占用，
 * 避开 V/B 等主流模组默认键），注册进「Promaid」按键分类，玩家可改键。
 *
 * <p>按键只在附近确有进行中的天使战斗（段位 ≥1 或亮相中）时才发 C2S；
 * 服务端再做全量校验。R1482：投降不再改玩家模型姿势，避免 YSM 皮肤不兼容。
 */
@Mod.EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class AngelSurrenderClient {
    /** 投降（默认 J） */
    public static KeyMapping ANGEL_SURRENDER = null;

    /** 按键防抖：这两拍内不再处理下一次按键 */
    private static int keyCooldown;

    private AngelSurrenderClient() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        ANGEL_SURRENDER = new KeyMapping("key.promaid.angel_surrender",
                GLFW.GLFW_KEY_J, "key.categories.promaid");
        event.register(ANGEL_SURRENDER);
        // tick 轮询挂 FORGE 总线（客户端启动即生效），与情绪键位同一套路
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(new TickPoll());
    }

    /** 附近（32 格）有没有进行中的天使战斗或亮相。J 键只负责投降/收手，不再负责送别。 */
    private static boolean challengeNearby(Minecraft mc) {
        for (EntityBulletAngel angel : mc.f_91073_.m_45976_(EntityBulletAngel.class,
                mc.f_91074_.m_20191_().m_82400_(32.0D))) {
            if (!angel.m_6084_() || angel.isDying()) {
                continue;
            }
            if (angel.getPhase().index() > 0 || angel.isIntro()) {
                return true;
            }
        }
        return false;
    }

    /** 客户端 tick 轮询按键（consumeClick 排队计数，按一次发一次） */
    private static final class TickPoll {

        @SubscribeEvent
        public void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }
            if (keyCooldown > 0) {
                keyCooldown--;
            }
            Minecraft mc = Minecraft.m_91087_();
            if (mc.f_91074_ == null || mc.f_91073_ == null) {
                return;
            }
            while (ANGEL_SURRENDER != null && ANGEL_SURRENDER.m_90859_()) {
                if (keyCooldown > 0) {
                    continue;
                }
                keyCooldown = 10;
                // R1558：附近没有她时按 J 不再弹空提示——什么都不发生，也不刷屏
                if (challengeNearby(mc)) {
                    AngelSurrenderNetworking.sendTry();
                }
            }
        }
    }
}
