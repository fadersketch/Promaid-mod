package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * R1972：天使射出的箭矢的白色拖尾——按真实箭矢实体的逐帧插值位置采样，
 * 在 {@code AFTER_ENTITIES} 阶段用相机朝向光带绘制白芯淡蓝边尾迹。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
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
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            TRAILS.clear();
            lastDimension = null;
            return;
        }
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }
        if (lastDimension == null || !lastDimension.equals(level.dimension())) {
            TRAILS.clear();
            lastDimension = level.dimension();
        }
        Vec3 cam = event.getCamera().getPosition();
        AABB box = new AABB(cam.x - VIEW_RADIUS, cam.y - VIEW_RADIUS, cam.z - VIEW_RADIUS,
                cam.x + VIEW_RADIUS, cam.y + VIEW_RADIUS, cam.z + VIEW_RADIUS);
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        long nowMs = System.currentTimeMillis();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, box)) {
            if (arrow.isRemoved() || arrow instanceof ThrownTrident) {
                continue;
            }
            if (!(arrow.getOwner() instanceof EntityBulletAngel) && !isPlayerRapidArrow(arrow)
                    && !(arrow instanceof com.maidsmart.angel.AngelArrowEntity)) {
                continue;
            }
            int arrowId = arrow.getId();
            // R2034：AbstractArrow 的落地标记是 inGround，不是 onGround()；撞地后残留的
            // deltaMovement 也常常非零，旧检查拦不住停住的箭。改以插值采样点是否还在移动为准。
            if (arrow.onGround() || arrow.getDeltaMovement().lengthSqr() < 1.0E-4D) {
                TRAILS.remove(arrowId);
                continue;
            }
            double x = arrow.xo + (arrow.getX() - arrow.xo) * partial;
            double y = arrow.yo + (arrow.getY() - arrow.yo) * partial;
            double z = arrow.zo + (arrow.getZ() - arrow.zo) * partial;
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
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        pose.pushPose();
        try {
            pose.translate(-cam.x, -cam.y, -cam.z);
            VertexConsumer ribbon = buffers.getBuffer(RenderType.debugQuads());
            Matrix4f mat = pose.last().pose();
            drawTrails(ribbon, mat, cam, nowMs);
        } finally {
            buffers.endBatch(RenderType.debugQuads());
            pose.popPose();
        }
    }

    /** R2049：玩家连射箭（客户端按持有连射弓 + 必暴 + 无重力识别）。 */
    private static boolean isPlayerRapidArrow(AbstractArrow arrow) {
        if (!(arrow.getOwner() instanceof net.minecraft.world.entity.player.Player player)
                || !arrow.isCritArrow() || !arrow.isNoGravity()) {
            return false;
        }
        net.minecraft.world.item.ItemStack hand = player.getMainHandItem();
        return hand.getItem() instanceof com.maidsmart.combat.AngelBowItem
                && com.maidsmart.combat.AngelBowItem.isRapid(hand);
    }

    /** R2034：返回 false = 箭已停住，调用方立即移除拖尾。 */
    private static boolean sample(Trail trail, Vec3 point, long nowMs) {
        List<Vec3> pts = trail.points;
        if (!trail.hasSample) {
            trail.hasSample = true;
            trail.lastMoveMs = nowMs;
            trail.anchorX = point.x;
            trail.anchorY = point.y;
            trail.anchorZ = point.z;
            trail.anchorMs = nowMs;
        } else {
            double mx = point.x - trail.sampleX;
            double my = point.y - trail.sampleY;
            double mz = point.z - trail.sampleZ;
            if (mx * mx + my * my + mz * mz > MOVE_EPSILON_SQR) {
                trail.lastMoveMs = nowMs;
            }
            double ax = point.x - trail.anchorX;
            double ay = point.y - trail.anchorY;
            double az = point.z - trail.anchorZ;
            if (ax * ax + ay * ay + az * az > STUCK_RADIUS_SQR) {
                trail.anchorX = point.x;
                trail.anchorY = point.y;
                trail.anchorZ = point.z;
                trail.anchorMs = nowMs;
            } else if (nowMs - trail.anchorMs >= STUCK_MS) {
                return false;
            }
        }
        trail.sampleX = point.x;
        trail.sampleY = point.y;
        trail.sampleZ = point.z;
        if (pts.isEmpty()) {
            pts.add(point);
            return true;
        }
        Vec3 last = pts.get(pts.size() - 1);
        double step = last.distanceTo(point);
        if (step > TELEPORT_BREAK) {
            pts.clear();
            pts.add(point);
            trail.lastMoveMs = nowMs;
            trail.anchorX = point.x;
            trail.anchorY = point.y;
            trail.anchorZ = point.z;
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

    private static double pathLength(List<Vec3> pts) {
        double len = 0.0D;
        for (int i = 1; i < pts.size(); i++) {
            len += pts.get(i - 1).distanceTo(pts.get(i));
        }
        return len;
    }

    private static void ribbon(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b, Vec3 cam,
                               float halfWidth, float r, float g, float bl,
                               float alphaA, float alphaB) {
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double dz = b.z - a.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        double mx = (a.x + b.x) * 0.5D - cam.x;
        double my = (a.y + b.y) * 0.5D - cam.y;
        double mz = (a.z + b.z) * 0.5D - cam.z;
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
        vc.addVertex(mat, (float) (a.x + sx), (float) (a.y + sy), (float) (a.z + sz))
                .setColor(r, g, bl, alphaA);
        vc.addVertex(mat, (float) (a.x - sx), (float) (a.y - sy), (float) (a.z - sz))
                .setColor(r, g, bl, alphaA);
        vc.addVertex(mat, (float) (b.x - sx), (float) (b.y - sy), (float) (b.z - sz))
                .setColor(r, g, bl, alphaB);
        vc.addVertex(mat, (float) (b.x + sx), (float) (b.y + sy), (float) (b.z + sz))
                .setColor(r, g, bl, alphaB);
    }
}
