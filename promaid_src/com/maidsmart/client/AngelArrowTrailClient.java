package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * R1972：天使射出的箭矢的白色拖尾——按真实箭矢实体的逐帧插值位置采样，
 * 在 {@code AFTER_ENTITIES} 阶段用相机朝向光带绘制白芯淡蓝边尾迹。
 */
@OnlyIn(Dist.CLIENT)
public final class AngelArrowTrailClient {

    // R2059：专武弓尾迹明显加长（采样上限 5 格 -> 16 格，点数也同步放宽），淡出稍延长。
    private static final int MAX_POINTS = 96;
    private static final double MAX_LENGTH = 16.0D;
    private static final double MIN_STEP = 0.10D;
    private static final double TELEPORT_BREAK = 12.0D;
    private static final long TRAIL_FADE_MS = 650L;
    private static final double VIEW_RADIUS = 96.0D;
    /** R2034：箭矢插值位置在 180ms 内始终不出这个半径，视为已停住并移除拖尾。 */
    private static final double STUCK_RADIUS_SQR = 0.08D * 0.08D;
    private static final long STUCK_MS = 180L;
    private static final double MOVE_EPSILON_SQR = 1.0E-6D;

    private static final Map<Integer, Trail> TRAILS = new HashMap<>();
    private static ResourceKey<Level> lastDimension;
    private static RibbonBufferSource ribbonSrc;

    private AngelArrowTrailClient() {
    }

    private static final class Trail {
        final List<Vec3> points = new ArrayList<>();
        long lastMoveMs;
        /** R2034：上一帧的插值采样点，用来区分「箭在飞」与「尾迹自己把 lastMoveMs 续住」。 */
        boolean hasSample;
        double sampleX;
        double sampleY;
        double sampleZ;
        double anchorX;
        double anchorY;
        double anchorZ;
        long anchorMs;
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        ClientLevel level = mc.f_91073_;
        if (level == null || mc.f_91074_ == null) {
            TRAILS.clear();
            lastDimension = null;
            return;
        }
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }
        if (lastDimension == null || !lastDimension.equals(level.m_46472_())) {
            TRAILS.clear();
            lastDimension = level.m_46472_();
        }
        Vec3 cam = event.getCamera().m_90583_();
        AABB box = new AABB(cam.f_82479_ - VIEW_RADIUS, cam.f_82480_ - VIEW_RADIUS,
                cam.f_82481_ - VIEW_RADIUS, cam.f_82479_ + VIEW_RADIUS,
                cam.f_82480_ + VIEW_RADIUS, cam.f_82481_ + VIEW_RADIUS);
        float partial = event.getPartialTick();
        long nowMs = System.currentTimeMillis();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (AbstractArrow arrow : level.m_45976_(AbstractArrow.class, box)) {
            if (arrow.m_213877_() || arrow instanceof ThrownTrident) {
                continue;
            }
            if (!(arrow.m_19749_() instanceof EntityBulletAngel) && !isPlayerRapidArrow(arrow)
                    && !(arrow instanceof com.maidsmart.angel.AngelArrowEntity)) {
                continue;
            }
            int arrowId = arrow.m_19879_();
            // R2034：AbstractArrow 的落地标记是 inGround，不是 onGround()；撞地后残留的
            // deltaMovement 也常常非零，旧检查拦不住停住的箭。改以插值采样点是否还在移动为准。
            if (arrow.m_20096_()
                    || arrow.m_20184_().m_82556_() < 1.0E-4D) {
                TRAILS.remove(arrowId);
                continue;
            }
            double x = arrow.f_19790_ + (arrow.m_20185_() - arrow.f_19790_) * partial;
            double y = arrow.f_19791_ + (arrow.m_20186_() - arrow.f_19791_) * partial;
            double z = arrow.f_19792_ + (arrow.m_20189_() - arrow.f_19792_) * partial;
            Trail trail = TRAILS.computeIfAbsent(arrowId, k -> new Trail());
            if (!sample(trail, new Vec3(x, y, z), nowMs)) {
                TRAILS.remove(arrowId);
                continue;
            }
            seen.add(arrowId);
        }
        TRAILS.keySet().retainAll(seen);
        TRAILS.entrySet().removeIf(en -> nowMs - en.getValue().lastMoveMs > TRAIL_FADE_MS);
        if (TRAILS.isEmpty()) {
            return;
        }
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            pose.m_85837_(-cam.f_82479_, -cam.f_82480_, -cam.f_82481_);
            if (ribbonSrc == null) {
                ribbonSrc = new RibbonBufferSource();
            }
            VertexConsumer ribbon = ribbonSrc.m_6299_(RenderType.m_269166_());
            Matrix4f mat = pose.m_85850_().m_252922_();
            drawTrails(ribbon, mat, cam, nowMs);
            ribbonSrc.m_109912_(RenderType.m_269166_());
        } finally {
            pose.m_85849_();
        }
    }

    /** R2049：玩家连射箭（客户端按持有连射弓 + 必暴 + 无重力识别）。 */
    private static boolean isPlayerRapidArrow(AbstractArrow arrow) {
        if (!(arrow.m_19749_() instanceof net.minecraft.world.entity.player.Player player)
                || !arrow.m_36792_() || !arrow.m_20069_()) {
            return false;
        }
        net.minecraft.world.item.ItemStack hand = player.m_21205_();
        return hand.m_41720_() instanceof com.maidsmart.combat.AngelBowItem
                && com.maidsmart.combat.AngelBowItem.isRapid(hand);
    }

    /** R2034：返回 false = 箭已停住，调用方立即移除拖尾。 */
    private static boolean sample(Trail trail, Vec3 point, long nowMs) {
        List<Vec3> pts = trail.points;
        if (!trail.hasSample) {
            trail.hasSample = true;
            trail.lastMoveMs = nowMs;
            trail.anchorX = point.f_82479_;
            trail.anchorY = point.f_82480_;
            trail.anchorZ = point.f_82481_;
            trail.anchorMs = nowMs;
        } else {
            double mx = point.f_82479_ - trail.sampleX;
            double my = point.f_82480_ - trail.sampleY;
            double mz = point.f_82481_ - trail.sampleZ;
            if (mx * mx + my * my + mz * mz > MOVE_EPSILON_SQR) {
                trail.lastMoveMs = nowMs;
            }
            double ax = point.f_82479_ - trail.anchorX;
            double ay = point.f_82480_ - trail.anchorY;
            double az = point.f_82481_ - trail.anchorZ;
            if (ax * ax + ay * ay + az * az > STUCK_RADIUS_SQR) {
                trail.anchorX = point.f_82479_;
                trail.anchorY = point.f_82480_;
                trail.anchorZ = point.f_82481_;
                trail.anchorMs = nowMs;
            } else if (nowMs - trail.anchorMs >= STUCK_MS) {
                return false;
            }
        }
        trail.sampleX = point.f_82479_;
        trail.sampleY = point.f_82480_;
        trail.sampleZ = point.f_82481_;
        if (pts.isEmpty()) {
            pts.add(point);
            return true;
        }
        Vec3 last = pts.get(pts.size() - 1);
        double step = dist(last, point);
        if (step > TELEPORT_BREAK) {
            pts.clear();
            pts.add(point);
            trail.lastMoveMs = nowMs;
            trail.anchorX = point.f_82479_;
            trail.anchorY = point.f_82480_;
            trail.anchorZ = point.f_82481_;
            trail.anchorMs = nowMs;
            return true;
        }
        if (step < MIN_STEP) {
            return true;
        }
        pts.add(point);
        while (pts.size() > MAX_POINTS) {
            pts.remove(0);
        }
        while (pts.size() > 2 && pathLength(pts) > MAX_LENGTH) {
            pts.remove(0);
        }
        return true;
    }

    private static void drawTrails(VertexConsumer vc, Matrix4f mat, Vec3 cam, long nowMs) {
        for (Trail trail : TRAILS.values()) {
            List<Vec3> pts = trail.points;
            if (pts.size() < 2) {
                continue;
            }
            float life = 1.0F - Math.min(1.0F,
                    (nowMs - trail.lastMoveMs) / (float) TRAIL_FADE_MS);
            if (life <= 0.0F) {
                continue;
            }
            int n = pts.size();
            for (int i = 1; i < n; i++) {
                float t0 = (i - 1) / (float) (n - 1);
                float t1 = i / (float) (n - 1);
                float a0 = 0.90F * t0 * t0 * life;
                float a1 = 0.90F * t1 * t1 * life;
                Vec3 a = pts.get(i - 1);
                Vec3 b = pts.get(i);
                ribbon(vc, mat, a, b, cam, 0.105F, 0.74F, 0.89F, 1.00F,
                        a0 * 0.38F, a1 * 0.38F);
                ribbon(vc, mat, a, b, cam, 0.050F, 0.95F, 0.98F, 1.00F,
                        a0 * 0.72F, a1 * 0.72F);
                ribbon(vc, mat, a, b, cam, 0.022F, 1.00F, 1.00F, 1.00F, a0, a1);
            }
        }
    }

    private static double dist(Vec3 a, Vec3 b) {
        double dx = a.f_82479_ - b.f_82479_;
        double dy = a.f_82480_ - b.f_82480_;
        double dz = a.f_82481_ - b.f_82481_;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double pathLength(List<Vec3> pts) {
        double len = 0.0D;
        for (int i = 1; i < pts.size(); i++) {
            len += dist(pts.get(i - 1), pts.get(i));
        }
        return len;
    }

    private static void ribbon(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b, Vec3 cam,
                               float halfWidth, float r, float g, float bl,
                               float alphaA, float alphaB) {
        double dx = b.f_82479_ - a.f_82479_;
        double dy = b.f_82480_ - a.f_82480_;
        double dz = b.f_82481_ - a.f_82481_;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        double mx = (a.f_82479_ + b.f_82479_) * 0.5D - cam.f_82479_;
        double my = (a.f_82480_ + b.f_82480_) * 0.5D - cam.f_82480_;
        double mz = (a.f_82481_ + b.f_82481_) * 0.5D - cam.f_82481_;
        double sx = dy * mz - dz * my;
        double sy = dz * mx - dx * mz;
        double sz = dx * my - dy * mx;
        double sl = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1.0E-6D) {
            sx = 0.0D;
            sy = halfWidth;
            sz = 0.0D;
        } else {
            double k = halfWidth / sl;
            sx *= k;
            sy *= k;
            sz *= k;
        }
        vc.m_252986_(mat, (float) (a.f_82479_ + sx), (float) (a.f_82480_ + sy),
                        (float) (a.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (a.f_82479_ - sx), (float) (a.f_82480_ - sy),
                        (float) (a.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ - sx), (float) (b.f_82480_ - sy),
                        (float) (b.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ + sx), (float) (b.f_82480_ + sy),
                        (float) (b.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
    }

    private static final class RibbonBufferSource extends MultiBufferSource.BufferSource {
        RibbonBufferSource() {
            super(new BufferBuilder(262144), new HashMap<>());
        }
    }
}
