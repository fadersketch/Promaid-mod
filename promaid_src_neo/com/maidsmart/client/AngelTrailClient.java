package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
import com.maidsmart.combat.AngelTridentItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * R1422：枪弹天使的**几何尾迹**——不用粒子，改用朝向相机的实体光带，沿她真实运动轨迹画。
 *
 * <p>三叉戟突刺 / 长矛冲锋 / 高速飞行时，每拍记一个点，最多 30 个；渲染阶段按
 * {@code AFTER_ENTITIES} 用同一帧相机坐标画相连的四边形光带。光带是实际几何，不会像粒子
 * 那样一闪就没，也不会因为粒子寿命短而看不出攻击方向。
 *
 * <p>带宽分内外两层：外层宽而淡，内层窄而亮，远处也能看见；带宽随速度略微放大，避免
 * 96 格外细成一根线。只在战斗态、非复活/退场、且最近一段位移足够大时绘制。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AngelTrailClient {

    private static final int MAX_POINTS = 30;
    private static final double MIN_STEP = 0.03D;
    private static final long IDLE_CLEAR_TICKS = 20L;
    /** R1714：第 4 段起双尾迹——左右翅膀后的固定偏移（格）。 */
    private static final double WING_SIDE = 0.85D;
    private static final double WING_BACK = 0.55D;
    private static final double WING_UP = 1.45D;

    private static final Map<Integer, TrailSet> TRAILS = new HashMap<>();
    /** R2075：玩家/女仆三叉戟激流突进轨迹（与天使同款几何光带）。 */
    private static final Map<Integer, Trail> TRIDENT_TRAILS = new HashMap<>();
    /** 九段各一抹颜色（白 + 淡色），老点透明、新点最亮。 */
    private static final float[][] COLORS = {
            {0.92F, 0.96F, 1.00F}, {0.62F, 0.90F, 1.00F}, {0.62F, 1.00F, 0.88F},
            {0.80F, 0.74F, 1.00F}, {1.00F, 0.72F, 0.88F}, {1.00F, 0.82F, 0.72F},
            {0.90F, 0.72F, 1.00F}, {1.00F, 0.92F, 0.66F}, {1.00F, 0.96F, 0.82F}};

    private AngelTrailClient() {
    }

    /** R1711：线框专用的缓冲源（静态复用，每帧 endBatch 清干净）。 */
    private static MultiBufferSource.BufferSource lineSource;

    private static MultiBufferSource.BufferSource lineSource() {
        if (lineSource == null) {
            lineSource = MultiBufferSource.immediate(
                    new com.mojang.blaze3d.vertex.ByteBufferBuilder(1536));
        }
        return lineSource;
    }

    private static final class Trail {
        final List<Vec3> points = new ArrayList<>();
        long lastMove = -1L;
    }

    /** R1714：一只天使的尾迹组——第 4 段起左右翅膀各一条，之前只画中间一条。 */
    private static final class TrailSet {
        final Trail[] trails = {new Trail(), new Trail()};
        long tick = -1L;
        int wings = -1;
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
            return;
        }
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }
        List<EntityBulletAngel> angels = level.getEntitiesOfClass(EntityBulletAngel.class,
                mc.player.getBoundingBox().inflate(96.0D));
        long now = level.getGameTime();
        List<LivingEntity> tridentUsers = collectTridentDashes(level, mc.player);
        if (angels.isEmpty() && tridentUsers.isEmpty()) {
            TRAILS.clear();
            TRIDENT_TRAILS.clear();
            return;
        }
        Set<Integer> alive = new HashSet<>();
        for (EntityBulletAngel angel : angels) {
            int id = angel.getUUID().hashCode();
            alive.add(id);
            TrailSet set = TRAILS.computeIfAbsent(id, k -> new TrailSet());
            int wings = angel.getPhase().index() >= 4 ? 2 : 1;
            if (set.wings != wings) {
                // 单 / 双尾迹切换：旧点清掉，免得横着跳一条杠出来
                set.wings = wings;
                set.trails[0].points.clear();
                set.trails[1].points.clear();
                set.trails[0].lastMove = now;
                set.trails[1].lastMove = now;
            }
            if (set.tick == now) {
                continue;
            }
            set.tick = now;
            if (wings == 2) {
                sampleTrail(set.trails[0], wingAnchor(angel, 1), now);
                sampleTrail(set.trails[1], wingAnchor(angel, -1), now);
            } else {
                sampleTrail(set.trails[0], new Vec3(angel.getX(), angel.getY() + 1.05D, angel.getZ()), now);
            }
        }
        TRAILS.keySet().retainAll(alive);
        Set<Integer> tridentAlive = new HashSet<>();
        for (LivingEntity user : tridentUsers) {
            int id = user.getId();
            tridentAlive.add(id);
            Trail trail = TRIDENT_TRAILS.computeIfAbsent(id, k -> new Trail());
            sampleTrail(trail, new Vec3(user.getX(), user.getY() + 0.9D, user.getZ()), now);
        }
        TRIDENT_TRAILS.keySet().retainAll(tridentAlive);

        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        pose.pushPose();
        try {
            pose.translate(-cam.x, -cam.y, -cam.z);
            VertexConsumer ribbon = buffers.getBuffer(RenderType.debugQuads());
            // R1711：1.21 的 BufferSource 同一时刻只允许一个「共享缓冲」在写——先取 debugQuads
            // 再取 lines，会把前一个 endBatch 掉，之后往旧引用里写就是 Not building! 崩溃。
            // 线框改走自己那条缓冲源，两边互不干扰（等价于 1.20.1 那种按类型分开的行为）。
            VertexConsumer core = lineSource().getBuffer(RenderType.lines());
            Matrix4f mat = pose.last().pose();
            for (EntityBulletAngel angel : angels) {
                int id = angel.getUUID().hashCode();
                TrailSet set = TRAILS.get(id);
                if (set == null || !angel.getPhase().combat()
                        || angel.isReviving() || angel.isDying()) {
                    continue;
                }
                int phase = Math.max(1, Math.min(9, angel.getPhase().index()));
                float[] color = COLORS[phase - 1];
                for (int w = 0; w < (set.wings == 2 ? 2 : 1); w++) {
                    Trail trail = set.trails[w];
                    if (trail.points.size() < 2) {
                        continue;
                    }
                    // R1714：尾迹随时间淡出——她停下 / 变慢时整条逐渐消失，不再一刀切掉
                    float life = 1.0F - Math.min(1.0F,
                            (now - trail.lastMove) / (float) IDLE_CLEAR_TICKS);
                    if (life <= 0.0F) {
                        continue;
                    }
                    List<Vec3> pts = trail.points;
                    Vec3 newest = pts.get(pts.size() - 1);
                    Vec3 prev = pts.get(pts.size() - 2);
                    double speed = newest.distanceTo(prev);
                    // 速度越快带越宽：突刺 / 冲锋比普通飞行更醒目
                    float boost = (float) Math.min(1.6D, 0.55D + speed * 2.2D);
                    int n = pts.size();
                    for (int i = 1; i < n; i++) {
                        float t = i / (float) (n - 1);
                        // R1714：尾巴从全透明一路涨到 0.9——末端不再是一截硬边
                        float alpha = 0.90F * t * t * life;
                        Vec3 a = pts.get(i - 1);
                        Vec3 b = pts.get(i);
                        ribbon(ribbon, mat, a, b, cam, 0.11F * boost, color[0], color[1], color[2],
                                alpha * 0.42F, alpha * 0.62F);
                        ribbon(ribbon, mat, a, b, cam, 0.038F * boost, color[0], color[1], color[2],
                                alpha, alpha);
                        core(core, mat, a, b, color[0], color[1], color[2], alpha);
                    }
                }
            }
            drawTridentTrails(ribbon, core, mat, cam, now);
            drawLaser(level, angels, ribbon, core, mat, cam);
        } finally {
            // R1711：无论画没画完都把两批刷掉——异常时残留的顶点会跨帧堆在缓冲里
            buffers.endBatch(RenderType.debugQuads());
            lineSource().endBatch(RenderType.lines());
            pose.popPose();
        }
    }


    /** R2075：收集正在用专武三叉戟激流突进/滑翔推进的玩家与女仆。 */
    private static List<LivingEntity> collectTridentDashes(ClientLevel level, Player viewer) {
        List<LivingEntity> out = new ArrayList<>();
        if (viewer == null) {
            return out;
        }
        Set<Integer> seen = new HashSet<>();
        for (Player p : level.players()) {
            if (seen.add(p.getId()) && isTridentDashing(p)) {
                out.add(p);
            }
        }
        for (EntityMaid maid : level.getEntitiesOfClass(EntityMaid.class,
                viewer.getBoundingBox().inflate(96.0D))) {
            if (seen.add(maid.getId()) && isTridentDashing(maid)) {
                out.add(maid);
            }
        }
        return out;
    }

    private static boolean isTridentDashing(LivingEntity entity) {
        if (entity == null || !entity.isAlive()) {
            return false;
        }
        ItemStack main = entity.getMainHandItem();
        ItemStack off = entity.getOffhandItem();
        if (!(main.getItem() instanceof AngelTridentItem)
                && !(off.getItem() instanceof AngelTridentItem)) {
            return false;
        }
        if (!entity.isAutoSpinAttack() && !entity.isFallFlying()) {
            return false;
        }
        return entity.getDeltaMovement().lengthSqr() > 0.04D;
    }

    /** R2075：三叉戟运动尾迹——白青双色光带 + 亮芯，速度越快带越宽，静止后渐隐。 */
    private static void drawTridentTrails(VertexConsumer ribbon, VertexConsumer core,
                                          Matrix4f mat, Vec3 cam, long now) {
        for (Trail trail : TRIDENT_TRAILS.values()) {
            if (trail.points.size() < 2) {
                continue;
            }
            float life = 1.0F - Math.min(1.0F,
                    (now - trail.lastMove) / (float) IDLE_CLEAR_TICKS);
            if (life <= 0.0F) {
                continue;
            }
            List<Vec3> pts = trail.points;
            int n = pts.size();
            for (int i = 1; i < n; i++) {
                float t = i / (float) (n - 1);
                float alpha = 0.88F * t * t * life;
                Vec3 a = pts.get(i - 1);
                Vec3 b = pts.get(i);
                ribbon(ribbon, mat, a, b, cam, 0.10F, 0.60F, 0.88F, 1.0F,
                        alpha * 0.42F, alpha * 0.62F);
                ribbon(ribbon, mat, a, b, cam, 0.036F, 0.80F, 0.96F, 1.0F, alpha, alpha);
                core(core, mat, a, b, 0.85F, 0.97F, 1.0F, alpha);
            }
        }
    }

    /** R1714：按拍采样——位移太小不记点，超过 8 格（传送）直接断带。 */
    private static void sampleTrail(Trail trail, Vec3 point, long now) {
        if (trail.points.isEmpty()) {
            trail.points.add(point);
            trail.lastMove = now;
            return;
        }
        if (now - trail.lastMove > IDLE_CLEAR_TICKS) {
            // 静止超过淡出时长再动：旧点已看不见，直接重开一条，免得连成一条直杠
            trail.points.clear();
            trail.points.add(point);
            trail.lastMove = now;
            return;
        }
        Vec3 last = trail.points.get(trail.points.size() - 1);
        double step = last.distanceTo(point);
        if (step > 8.0D) {
            trail.points.clear();
            trail.points.add(point);
            trail.lastMove = now;
            return;
        }
        if (step >= MIN_STEP) {
            trail.points.add(point);
            trail.lastMove = now;
            while (trail.points.size() > MAX_POINTS) {
                trail.points.remove(0);
            }
        }
    }

    /**
     * R1714：左右翅膀的尾迹起点——按身体朝向往两侧各偏 0.85 格、往后 0.55 格、抬高 1.45 格。
     * 翅膀骨头要到渲染阶段才有矩阵，这里用固定偏移，视觉上正好从两翼后方流出。
     */
    private static Vec3 wingAnchor(EntityBulletAngel angel, int side) {
        double rad = Math.toRadians(angel.getYRot());
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        double rx = -Math.cos(rad);
        double rz = -Math.sin(rad);
        return new Vec3(
                angel.getX() - fx * WING_BACK + rx * WING_SIDE * side,
                angel.getY() + WING_UP,
                angel.getZ() - fz * WING_BACK + rz * WING_SIDE * side);
    }

    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                             float r, float g, float bl, float alpha) {
        float[] v = {(float) a.x, (float) a.y, (float) a.z,
                (float) b.x, (float) b.y, (float) b.z,
                (float) c.x, (float) c.y, (float) c.z,
                (float) d.x, (float) d.y, (float) d.z};
        for (int i = 0; i < 12; i += 3) {
            vc.addVertex(mat, v[i], v[i + 1], v[i + 2]).setColor(r, g, bl, alpha);
        }
    }

    private static void line(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b,
                             float r, float g, float bl, float alpha) {
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double dz = b.z - a.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        float nx = (float) (dx / len);
        float ny = (float) (dy / len);
        float nz = (float) (dz / len);
        vc.addVertex(mat, (float) a.x, (float) a.y, (float) a.z)
                .setColor(r, g, bl, alpha).setNormal(nx, ny, nz);
        vc.addVertex(mat, (float) b.x, (float) b.y, (float) b.z)
                .setColor(r, g, bl, alpha).setNormal(nx, ny, nz);
    }

    /** 朝向相机的四边形光带：先算线段方向与视线叉积，得到屏幕内的“带宽”方向。 */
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

    /** 中间的亮芯，让光带在远处也不会糊成一片。 */
    private static void core(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b,
                             float r, float g, float bl, float alpha) {
        float nx = (float) (b.x - a.x);
        float ny = (float) (b.y - a.y);
        float nz = (float) (b.z - a.z);
        double len = Math.sqrt((double) nx * nx + (double) ny * ny + (double) nz * nz);
        if (len < 1.0E-6D) {
            return;
        }
        float ix = (float) (nx / len);
        float iy = (float) (ny / len);
        float iz = (float) (nz / len);
        vc.addVertex(mat, (float) a.x, (float) a.y, (float) a.z)
                .setColor(r, g, bl, alpha).setNormal(ix, iy, iz);
        vc.addVertex(mat, (float) b.x, (float) b.y, (float) b.z)
                .setColor(r, g, bl, alpha).setNormal(ix, iy, iz);
    }

    /**
     * R1514：浮游炮环上光标。
     *
     * <p>枪械的物品模型由 枪械外模 自绘，原版描边通道给不出轮廓，所以光标改由这里画：
     * 每把枪一个加色圆点（挑战红 / 平常白）。R1894 起不再画枪口到目标的红色弹道线。
     * 位置直接取客户端的展示实体（CustomData 里有浮游炮标记 + 主人 id），不复制服务端公式。
     */
    private static void drawLaser(ClientLevel level, List<EntityBulletAngel> angels,
                                  VertexConsumer ribbon, VertexConsumer core,
                                  Matrix4f mat, Vec3 cam) {
        for (EntityBulletAngel angel : angels) {
            int id = angel.getId();
            if (!com.maidsmart.angel.AngelStateNetworking.laserOf(id)) {
                continue;
            }
            boolean duel = com.maidsmart.angel.AngelStateNetworking.duelOf(id);
            List<net.minecraft.world.entity.Display.ItemDisplay> guns = level.getEntitiesOfClass(
                    net.minecraft.world.entity.Display.ItemDisplay.class,
                    angel.getBoundingBox().inflate(4.0D));
            for (net.minecraft.world.entity.Display.ItemDisplay gun : guns) {
                if (!isFunnelItem(gun.getSlot(0).get(), id)) {
                    continue;
                }
                funnelBeam(ribbon, core, mat,
                        new Vec3(gun.getX(), gun.getY(), gun.getZ()),
                        cam, duel);
            }
            // R1645：弓弩组的隐形 ArmorStand——同样给环上光标
            List<net.minecraft.world.entity.decoration.ArmorStand> archers =
                    level.getEntitiesOfClass(
                            net.minecraft.world.entity.decoration.ArmorStand.class,
                            angel.getBoundingBox().inflate(4.0D));
            for (net.minecraft.world.entity.decoration.ArmorStand archer : archers) {
                if (!isFunnelItem(archer.getMainHandItem(), id)) {
                    continue;
                }
                funnelBeam(ribbon, core, mat,
                        new Vec3(archer.getX(), archer.getY() + 1.2D, archer.getZ()),
                        cam, duel);
            }
        }
    }

    /** R1644：这把武器是不是某只天使的浮游炮（标记在物品组件上）。 */
    private static boolean isFunnelItem(net.minecraft.world.item.ItemStack shown, int ownerId) {
        if (shown.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.component.CustomData data = shown.get(
                net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean("PromaidAngelFunnel")
                && data.copyTag().getInt("PromaidAngelFunnelOwnerId") == ownerId;
    }

    /** R1644：一个浮游炮的环上光标；枪与弓共用。 */
    private static void funnelBeam(VertexConsumer ribbon, VertexConsumer core, Matrix4f mat,
                                   Vec3 pos, Vec3 cam, boolean duel) {
        float r = duel ? 1.00F : 0.90F;
        float g = duel ? 0.18F : 0.95F;
        float b = duel ? 0.12F : 1.00F;
        halo(ribbon, core, mat, pos, cam, 0.28F, r, g, b, 0.28F, true);
        halo(ribbon, core, mat, pos, cam, 0.11F, r, g, b, 0.85F, false);
    }

    /** 朝向相机的加色圆点 +（可选）屏幕方形准星——这就是「光标」，不依赖原版描边。 */
    private static void halo(VertexConsumer quads, VertexConsumer lines, Matrix4f mat,
                             Vec3 pos, Vec3 cam, float radius,
                             float r, float g, float bl, float alpha, boolean reticle) {
        double dirX = cam.x - pos.x;
        double dirY = cam.y - pos.y;
        double dirZ = cam.z - pos.z;
        double dl = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (dl < 1.0E-6D) {
            return;
        }
        dirX /= dl;
        dirY /= dl;
        dirZ /= dl;
        double rx = -dirZ;
        double ry = 0.0D;
        double rz = dirX;
        double rl = Math.sqrt(rx * rx + rz * rz);
        if (rl < 1.0E-6D) {
            rx = 1.0D;
            rz = 0.0D;
        } else {
            rx /= rl;
            rz /= rl;
        }
        double ux = ry * dirZ - rz * dirY;
        double uy = rz * dirX - rx * dirZ;
        double uz = rx * dirY - ry * dirX;
        double ul = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (ul < 1.0E-6D) {
            ux = 0.0D;
            uy = 1.0D;
            uz = 0.0D;
        } else {
            ux /= ul;
            uy /= ul;
            uz /= ul;
        }
        quad(quads, mat, pos, radius * rx, radius * ry, radius * rz,
                radius * ux, radius * uy, radius * uz, r, g, bl, alpha);
        quad(quads, mat, pos, radius * ux, radius * uy, radius * uz,
                radius * rx, radius * ry, radius * rz, r, g, bl, alpha);
        if (!reticle) {
            return;
        }
        double h = radius * 1.55D;
        double cx = pos.x;
        double cy = pos.y;
        double cz = pos.z;
        double ax = rx * h;
        double ay = ry * h;
        double az = rz * h;
        double bx = ux * h;
        double by = uy * h;
        double bz = uz * h;
        line(lines, mat, cx - ax - bx, cy - ay - by, cz - az - bz,
                cx + ax - bx, cy + ay - by, cz + az - bz, r, g, bl, 0.95F);
        line(lines, mat, cx + ax - bx, cy + ay - by, cz + az - bz,
                cx + ax + bx, cy + ay + by, cz + az + bz, r, g, bl, 0.95F);
        line(lines, mat, cx + ax + bx, cy + ay + by, cz + az + bz,
                cx - ax + bx, cy - ay + by, cz - az + bz, r, g, bl, 0.95F);
        line(lines, mat, cx - ax + bx, cy - ay + by, cz - az + bz,
                cx - ax - bx, cy - ay - by, cz - az - bz, r, g, bl, 0.95F);
    }

    /** 单条线段（{@code RenderType.lines} 需要法线，这里用线段方向）。 */
    private static void line(VertexConsumer vc, Matrix4f mat, double x1, double y1, double z1,
                             double x2, double y2, double z2, float r, float g, float bl,
                             float alpha) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double dz = z2 - z1;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        float nx = (float) (dx / len);
        float ny = (float) (dy / len);
        float nz = (float) (dz / len);
        vc.addVertex(mat, (float) x1, (float) y1, (float) z1)
                .setColor(r, g, bl, alpha).setNormal(nx, ny, nz);
        vc.addVertex(mat, (float) x2, (float) y2, (float) z2)
                .setColor(r, g, bl, alpha).setNormal(nx, ny, nz);
    }

    /** 中心 + 两条半边向量画一个四边形（四个顶点按环绕顺序写）。 */
    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3 c,
                             double rx, double ry, double rz,
                             double ux, double uy, double uz,
                             float r, float g, float bl, float alpha) {
        vc.addVertex(mat, (float) (c.x - rx - ux), (float) (c.y - ry - uy),
                        (float) (c.z - rz - uz))
                .setColor(r, g, bl, alpha);
        vc.addVertex(mat, (float) (c.x + rx - ux), (float) (c.y + ry - uy),
                        (float) (c.z + rz - uz))
                .setColor(r, g, bl, alpha);
        vc.addVertex(mat, (float) (c.x + rx + ux), (float) (c.y + ry + uy),
                        (float) (c.z + rz + uz))
                .setColor(r, g, bl, alpha);
        vc.addVertex(mat, (float) (c.x - rx + ux), (float) (c.y - ry + uy),
                        (float) (c.z - rz + uz))
                .setColor(r, g, bl, alpha);
    }
}
