package com.maidsmart.flight;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 客户端：把服务端发来的「飞行绕行轨道」画出来——与巡逻航图同一套记号：
 * 样条工具-Rom 曲线画成一条青色粗带，节点画成菱形（当前黄、终点绿）。
 *
 * <p>数据是 S2C 推过来的（{@code PatrolNetworking.FlightTrackPacket}），不重算、不读存档；
 * 收到 clear 就擦掉，没有 clear（女仆被卸载等）则由 90 秒 TTL 自己过期。
 * 画法直接复用 {@code PatrolPreviewClient.drawFlightTrack}——相机平移、面片批次、深度都在那边处理。
 *
 * <p>只在按 F3 打开调试屏（{@code Options.renderDebug}）时渲染——这是实测用的叠加层，
 * 平时不遮视野；判定口径与建造 HUD 一致。
 */
@OnlyIn(Dist.CLIENT)
public final class FlightTrackClient {

    private static final long TTL_MS = 90_000L;
    private static final int MAX_TRACKS = 128;
    private static boolean registered;

    private static final class Track {
        List<Vec3> pts;
        int idx;
        long at;
    }

    private static final Map<UUID, Track> MAP = new HashMap<>();

    private FlightTrackClient() {
    }

    public static void ensureRegistered() {
        if (!registered) {
            registered = true;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(FlightTrackClient.class);
        }
    }

    /** 服务端推来的一版轨道；clear=true 表示这一趟结束 */
    public static void accept(UUID id, int idx, boolean clear, List<Vec3> pts) {
        try {
            if (id == null) {
                return;
            }
            if (clear) {
                MAP.remove(id);
                return;
            }
            Track t = MAP.get(id);
            if (t == null) {
                t = new Track();
                MAP.put(id, t);
            }
            t.pts = pts;
            t.idx = idx;
            t.at = System.currentTimeMillis();
            if (MAP.size() > MAX_TRACKS) {
                MAP.clear();
                MAP.put(id, t);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrackClient", ignored);
        }
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }

        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || MAP.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null || mc.f_91074_ == null || mc.f_91066_ == null) {
            return;
        }
        // 只在 F3 调试屏打开时画（Options.renderDebug / f_92063_）
        if (!mc.f_91066_.f_92063_) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Track t : MAP.values()) {
            if (t.pts == null || t.pts.size() < 2 || now - t.at > TTL_MS) {
                continue;
            }
            com.maidsmart.patrol.PatrolPreviewClient.drawFlightTrack(
                    event.getPoseStack(), event.getCamera().m_90583_(), t.pts, t.idx);
        }
    }
}
