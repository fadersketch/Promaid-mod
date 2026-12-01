package com.maidsmart.client;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * R1424：永爱之刃的**客户端**登记自愈。
 *
 * <p>反编译口径：处决除了在服务端拆登记，还会 (a) 用字段改写把实体强行搬到
 * {@code (-999,-999,-999)}（{@code forceSetPos}，绕过 {@code setPos}），
 * (b) 把 UUID 记进 {@code DeathList}，之后 {@code onLivingTick} **每拍**在双端重跑整套手术——
 * 客户端副本在自己 tick 的末尾被删，而下一次生成包要到下一拍开头才进来，
 * 中间正好隔着渲染帧，所以服务端补得再快，玩家看到的建模也是一直消失的。
 *
 * <p>这里在 {@code ClientTickEvent.Post}（本拍实体阶段已结束、渲染还没开始）补一条
 * 生成包：把被删掉的客户端副本按服务端登记的样子重新放进 ClientLevel——位置先用锚点写回，
 * 再走 {@code handleAddEntity} 正常生成。50 格外不补（本来就不在渲染范围）；只在战斗段 /
 * 开场亮相里补，退场 / 送别 / 0 态被处决不拦。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AngelUnwindHealClient {

    /** 客户端副本登记：UUID → 最近一次还在 tick 的副本（每拍由天使自己的 tick 报到刷新） */
    private static final Map<UUID, EntityBulletAngel> LIVE = new ConcurrentHashMap<>();

    private AngelUnwindHealClient() {
    }

    /** 天使客户端 tick 时报到（双端路径里客户端分支调用） */
    public static void track(EntityBulletAngel angel) {
        LIVE.put(angel.getUUID(), angel);
    }

    /**
     * 【R1425】J 键兜底查询：客户端副本登记快照（含被永爱之刃摘出 ClientLevel 的
     * 窗口态副本——对象还在、isAlive 可能已为 false，调用方不要拿它当门槛）。
     */
    public static java.util.List<EntityBulletAngel> trackedAngels() {
        return new java.util.ArrayList<>(LIVE.values());
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            LIVE.clear();
            return;
        }
        for (var it = LIVE.entrySet().iterator(); it.hasNext(); ) {
            EntityBulletAngel angel = it.next().getValue();
            if (angel.level() != level) {
                continue;
            }
            // 战斗段 / 开场亮相才补；退场、送别、0 态被处决、复活结束的终局不拦
            if ((!angel.getPhase().combat() && !angel.isIntro()) || angel.isDying() || angel.isFarewell()) {
                it.remove();
                continue;
            }
            // 远处不补（超渲染范围，别白烧性能）
            if (angel.distanceToSqr(mc.player) > 50.0D * 50.0D) {
                continue;
            }
            if (level.getEntity(angel.getId()) != null) {
                continue;
            }
            // 旧副本上的位置可能已被改成 -999——先按锚点写回，生成包里才是正确坐标
            angel.unwindRestore();
            mc.player.connection.handleAddEntity(new ClientboundAddEntityPacket(
                    angel.getId(), angel.getUUID(), angel.getX(), angel.getY(), angel.getZ(),
                    angel.getXRot(), angel.getYRot(), angel.getType(), 0,
                    angel.getDeltaMovement(), angel.getYHeadRot()));
        }
    }
}
