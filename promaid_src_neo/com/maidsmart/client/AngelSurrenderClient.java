package com.maidsmart.client;

import com.maidsmart.angel.AngelSurrenderNetworking;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/**
 * R1367：投降键位。默认 J（G/H 情绪、Z 建造已占用；原版零占用，
 * 避开 V/B 等主流模组默认键），注册进「Promaid」按键分类，玩家可改键。
 *
 * <p>按键只在附近确有进行中的天使战斗（段位 ≥1 或亮相中）时才发 C2S；
 * 服务端再做全量校验。R1482：投降不再改玩家模型姿势，避免 YSM 皮肤不兼容。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AngelSurrenderClient {
    /** 投降（默认 J） */
    public static KeyMapping ANGEL_SURRENDER = null;
    /** R1564：消去天使（送别，默认 K） */
    public static KeyMapping ANGEL_FAREWELL = null;

    /** 按键防抖：这两拍内不再处理下一次按键 */
    private static int keyCooldown;

    private AngelSurrenderClient() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        ANGEL_SURRENDER = new KeyMapping("key.promaid.angel_surrender",
                GLFW.GLFW_KEY_J, "key.categories.promaid");
        event.register(ANGEL_SURRENDER);
        // R1564：消去天使键（默认 K）——与投降同为原版可改键位
        ANGEL_FAREWELL = new KeyMapping("key.promaid.angel_farewell",
                GLFW.GLFW_KEY_K, "key.categories.promaid");
        event.register(ANGEL_FAREWELL);
        // tick 轮询挂游戏总线（客户端启动即生效），与情绪键位同一套路
        NeoForge.EVENT_BUS.register(new TickPoll());
    }

    /** 附近（72 格）有没有进行中的天使战斗；R1423：0 态天使站在脚边也算（J 键 = 送她离开） */
    private static boolean challengeNearby(Minecraft mc) {
        for (EntityBulletAngel angel : mc.level.getEntitiesOfClass(EntityBulletAngel.class,
                mc.player.getBoundingBox().inflate(32.0D))) {
            if (!angel.isAlive() || angel.isDying()) {
                continue;
            }
            if (angel.getPhase().index() > 0 || angel.isIntro()) {
                return true;
            }
            if (!angel.isFarewell() && !angel.isReviving()
                    && angel.distanceToSqr(mc.player) <= 6.0D * 6.0D) {
                return true;
            }
        }
        // 【R1425】兜底：永爱之刃把客户端副本摘出 ClientLevel 的窗口里，上面的扫描
        // 必然扑空、J 键永远"找不到战斗"。改问客户端自愈登记表（AngelUnwindHealClient）
        // ——副本对象还在、战斗状态与段位也还在。副本位置可能被搬到 -999：先按锚点
        // 写回再量距离。这里只是"要不要发包"的门槛，服务端仍会做全量校验。
        for (EntityBulletAngel angel : AngelUnwindHealClient.trackedAngels()) {
            if (angel.level() != mc.level || angel.isDying() || angel.isFarewell()) {
                continue;
            }
            if (angel.getX() <= -900.0D && angel.getY() <= -900.0D && angel.getZ() <= -900.0D) {
                angel.unwindRestore();
            }
            if (angel.distanceToSqr(mc.player) > 32.0D * 32.0D) {
                continue;
            }
            if (angel.getPhase().index() > 0 || angel.isIntro()) {
                return true;
            }
            if (!angel.isReviving() && angel.distanceToSqr(mc.player) <= 6.0D * 6.0D) {
                return true;
            }
        }
        return false;
    }

    /** 客户端 tick 轮询按键（consumeClick 排队计数，按一次发一次） */
    private static final class TickPoll {

        @SubscribeEvent
        public void onClientTick(ClientTickEvent.Post event) {
            if (keyCooldown > 0) {
                keyCooldown--;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                return;
            }
            while (ANGEL_SURRENDER != null && ANGEL_SURRENDER.consumeClick()) {
                if (keyCooldown > 0) {
                    continue;
                }
                keyCooldown = 10;
                // R1558：附近没有她时按 J 不再弹空提示——什么都不发生，也不刷屏
                if (challengeNearby(mc)) {
                    AngelSurrenderNetworking.sendTry();
                }
            }
            // R1564：消去天使键——脚边 0 态天使直接送别；没有就在 action bar 轻提示一句
            while (ANGEL_FAREWELL != null && ANGEL_FAREWELL.consumeClick()) {
                if (keyCooldown > 0) {
                    continue;
                }
                keyCooldown = 10;
                AngelSurrenderNetworking.sendFarewell();
            }
        }
    }
}
