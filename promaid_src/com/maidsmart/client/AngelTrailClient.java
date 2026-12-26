package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
import com.maidsmart.combat.AngelTridentItem;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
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
 * <p>带宽分内外两层：外层宽而淡，内层窄而亮，远处也能看见；带宽随距离略微放大，避免
 * 96 格外细成一根线。只在战斗态、非复活/退场、且最近一段位移足够大时绘制。
 */
@OnlyIn(Dist.CLIENT)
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
    /** R1968：光带四边形与细线各自独立缓冲源，避免共用 builder 时顶点格式互相覆盖。 */
    private static RibbonBufferSource ribbonSrc;
    private static LineBufferSource lineSrc;
    /** 九段各一抹颜色（白 + 淡色），老点透明、新点最亮。 */
    private static final float[][] COLORS = {
            {0.92F, 0.96F, 1.00F}, {0.62F, 0.90F, 1.00F}, {0.62F, 1.00F, 0.88F},
            {0.80F, 0.74F, 1.00F}, {1.00F, 0.72F, 0.88F}, {1.00F, 0.82F, 0.72F},
            {0.90F, 0.72F, 1.00F}, {1.00F, 0.92F, 0.66F}, {1.00F, 0.96F, 0.82F}};

    private AngelTrailClient() {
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
        Minecraft mc = Minecraft.m_91087_();
        ClientLevel level = mc.f_91073_;
        if (level == null || mc.f_91074_ == null) {
            TRAILS.clear();
            return;
        }
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }
        List<EntityBulletAngel> angels = level.m_45976_(EntityBulletAngel.class,
                mc.f_91074_.m_20191_().m_82400_(96.0D));
        long now = level.m_46467_();
        List<LivingEntity> tridentUsers = collectTridentDashes(level, mc.f_91074_);
        if (angels.isEmpty() && tridentUsers.isEmpty()) {
            TRAILS.clear();
            TRIDENT_TRAILS.clear();
            return;
        }
        Set<Integer> alive = new HashSet<>();
        for (EntityBulletAngel angel : angels) {
            int id = angel.m_20148_().hashCode();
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
                sampleTrail(set.trails[0], new Vec3(angel.m_20185_(), angel.m_20186_() + 1.05D, angel.m_20189_()), now);
            }
        }
        TRAILS.keySet().retainAll(alive);
        Set<Integer> tridentAlive = new HashSet<>();
        for (LivingEntity user : tridentUsers) {
            int id = user.m_19879_();
            tridentAlive.add(id);
            Trail trail = TRIDENT_TRAILS.computeIfAbsent(id, k -> new Trail());
            sampleTrail(trail, new Vec3(user.m_20185_(), user.m_20186_() + 0.9D, user.m_20189_()), now);
        }
        TRIDENT_TRAILS.keySet().retainAll(tridentAlive);

        Vec3 cam = event.getCamera().m_90583_();
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            pose.m_85837_(-cam.f_82479_, -cam.f_82480_, -cam.f_82481_);
            if (ribbonSrc == null) {
                ribbonSrc = new RibbonBufferSource();
            }
            if (lineSrc == null) {
                lineSrc = new LineBufferSource();
            }
            VertexConsumer ribbon = ribbonSrc.m_6299_(RenderType.m_269166_());
            VertexConsumer core = lineSrc.m_6299_(RenderType.m_110504_());
            Matrix4f mat = pose.m_85850_().m_252922_();
            for (EntityBulletAngel angel : angels) {
                int id = angel.m_20148_().hashCode();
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
                    double speed = dist(newest, prev);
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
            ribbonSrc.m_109912_(RenderType.m_269166_());
            lineSrc.m_109912_(RenderType.m_110504_());
        } finally {
            pose.m_85849_();
        }
    }

    private static double dist(Vec3 a, Vec3 b) {
        double dx = a.f_82479_ - b.f_82479_;
        double dy = a.f_82480_ - b.f_82480_;
        double dz = a.f_82481_ - b.f_82481_;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }


    /** R2075：收集正在用专武三叉戟激流突进/滑翔推进的玩家与女仆。 */
    private static List<LivingEntity> collectTridentDashes(ClientLevel level, Player viewer) {
        List<LivingEntity> out = new ArrayList<>();
        if (viewer == null) {
            return out;
        }
        Set<Integer> seen = new HashSet<>();
        if (seen.add(viewer.m_19879_()) && isTridentDashing(viewer)) {
            out.add(viewer);
        }
        for (Player p : level.m_45976_(Player.class, viewer.m_20191_().m_82400_(96.0D))) {
            if (seen.add(p.m_19879_()) && isTridentDashing(p)) {
                out.add(p);
            }
        }
        for (EntityMaid maid : level.m_45976_(EntityMaid.class,
                viewer.m_20191_().m_82400_(96.0D))) {
            if (seen.add(maid.m_19879_()) && isTridentDashing(maid)) {
                out.add(maid);
            }
        }
        return out;
    }

    private static boolean isTridentDashing(LivingEntity entity) {
        if (entity == null || !entity.m_6084_()) {
            return false;
        }
        ItemStack main = entity.m_21205_();
        ItemStack off = entity.m_21206_();
        if (!(main.m_41720_() instanceof AngelTridentItem)
                && !(off.m_41720_() instanceof AngelTridentItem)) {
            return false;
        }
        if (!entity.m_21209_() && !entity.m_21255_()) {
            return false;
        }
        return entity.m_20184_().m_82556_() > 0.04D;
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
        double step = dist(last, point);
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
        double rad = Math.toRadians(angel.m_146908_());
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        double rx = -Math.cos(rad);
        double rz = -Math.sin(rad);
        return new Vec3(
                angel.m_20185_() - fx * WING_BACK + rx * WING_SIDE * side,
                angel.m_20186_() + WING_UP,
                angel.m_20189_() - fz * WING_BACK + rz * WING_SIDE * side);
    }

    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
                             float r, float g, float bl, float alpha) {
        float[] v = {(float) a.f_82479_, (float) a.f_82480_, (float) a.f_82481_,
                (float) b.f_82479_, (float) b.f_82480_, (float) b.f_82481_,
                (float) c.f_82479_, (float) c.f_82480_, (float) c.f_82481_,
                (float) d.f_82479_, (float) d.f_82480_, (float) d.f_82481_};
        for (int i = 0; i < 12; i += 3) {
            vc.m_252986_(mat, v[i], v[i + 1], v[i + 2]).m_85950_(r, g, bl, alpha).m_5752_();
        }
    }

    private static void line(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b,
                             float r, float g, float bl, float alpha) {
        double dx = b.f_82479_ - a.f_82479_;
        double dy = b.f_82480_ - a.f_82480_;
        double dz = b.f_82481_ - a.f_82481_;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        float nx = (float) (dx / len);
        float ny = (float) (dy / len);
        float nz = (float) (dz / len);
        vc.m_252986_(mat, (float) a.f_82479_, (float) a.f_82480_, (float) a.f_82481_)
                .m_85950_(r, g, bl, alpha).m_5601_(nx, ny, nz).m_5752_();
        vc.m_252986_(mat, (float) b.f_82479_, (float) b.f_82480_, (float) b.f_82481_)
                .m_85950_(r, g, bl, alpha).m_5601_(nx, ny, nz).m_5752_();
    }

    /** 朝向相机的四边形光带：先算线段方向与视线叉积，得到屏幕内的“带宽”方向。 */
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
        vc.m_252986_(mat, (float) (a.f_82479_ + sx), (float) (a.f_82480_ + sy), (float) (a.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (a.f_82479_ - sx), (float) (a.f_82480_ - sy), (float) (a.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ - sx), (float) (b.f_82480_ - sy), (float) (b.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ + sx), (float) (b.f_82480_ + sy), (float) (b.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
    }

    /** 中间的亮芯，让光带在远处也不会糊成一片。 */
    private static void core(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b,
                             float r, float g, float bl, float alpha) {
        float nx = (float) (b.f_82479_ - a.f_82479_);
        float ny = (float) (b.f_82480_ - a.f_82480_);
        float nz = (float) (b.f_82481_ - a.f_82481_);
        double len = Math.sqrt((double) nx * nx + (double) ny * ny + (double) nz * nz);
        if (len < 1.0E-6D) {
            return;
        }
        float ix = (float) (nx / len);
        float iy = (float) (ny / len);
        float iz = (float) (nz / len);
        vc.m_252986_(mat, (float) a.f_82479_, (float) a.f_82480_, (float) a.f_82481_)
                .m_85950_(r, g, bl, alpha).m_5601_(ix, iy, iz).m_5752_();
        vc.m_252986_(mat, (float) b.f_82479_, (float) b.f_82480_, (float) b.f_82481_)
                .m_85950_(r, g, bl, alpha).m_5601_(ix, iy, iz).m_5752_();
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
            int id = angel.m_19879_();
            if (!com.maidsmart.angel.AngelStateNetworking.laserOf(id)) {
                continue;
            }
            boolean duel = com.maidsmart.angel.AngelStateNetworking.duelOf(id);
            List<net.minecraft.world.entity.Display.ItemDisplay> guns = level.m_45976_(
                    net.minecraft.world.entity.Display.ItemDisplay.class,
                    angel.m_20191_().m_82400_(4.0D));
            for (net.minecraft.world.entity.Display.ItemDisplay gun : guns) {
                if (!isFunnelItem(gun.m_141942_(0).m_142196_(), id)) {
                    continue;
                }
                funnelBeam(ribbon, core, mat,
                        new Vec3(gun.m_20185_(), gun.m_20186_(), gun.m_20189_()),
                        cam, duel);
            }
            // R1645：弓弩组的隐形 ArmorStand——同样给环上光标
            List<net.minecraft.world.entity.decoration.ArmorStand> archers = level.m_45976_(
                    net.minecraft.world.entity.decoration.ArmorStand.class,
                    angel.m_20191_().m_82400_(4.0D));
            for (net.minecraft.world.entity.decoration.ArmorStand archer : archers) {
                if (!isFunnelItem(archer.m_21205_(), id)) {
                    continue;
                }
                funnelBeam(ribbon, core, mat,
                        new Vec3(archer.m_20185_(), archer.m_20186_() + 1.2D, archer.m_20189_()),
                        cam, duel);
            }
        }
    }

    /** R1644：这把武器是不是某只天使的浮游炮（标记在物品 NBT 上）。 */
    private static boolean isFunnelItem(net.minecraft.world.item.ItemStack shown, int ownerId) {
        return !shown.m_41619_() && shown.m_41782_()
                && shown.m_41783_().m_128471_("PromaidAngelFunnel")
                && shown.m_41783_().m_128448_("PromaidAngelFunnelOwnerId") == ownerId;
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
        double dirX = cam.f_82479_ - pos.f_82479_;
        double dirY = cam.f_82480_ - pos.f_82480_;
        double dirZ = cam.f_82481_ - pos.f_82481_;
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
        double cx = pos.f_82479_;
        double cy = pos.f_82480_;
        double cz = pos.f_82481_;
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
        vc.m_252986_(mat, (float) x1, (float) y1, (float) z1)
                .m_85950_(r, g, bl, alpha).m_5601_(nx, ny, nz).m_5752_();
        vc.m_252986_(mat, (float) x2, (float) y2, (float) z2)
                .m_85950_(r, g, bl, alpha).m_5601_(nx, ny, nz).m_5752_();
    }

    /** 中心 + 两条半边向量画一个四边形（四个顶点按环绕顺序写）。 */
    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3 c,
                             double rx, double ry, double rz,
                             double ux, double uy, double uz,
                             float r, float g, float bl, float alpha) {
        vc.m_252986_(mat, (float) (c.f_82479_ - rx - ux), (float) (c.f_82480_ - ry - uy),
                        (float) (c.f_82481_ - rz - uz))
                .m_85950_(r, g, bl, alpha).m_5752_();
        vc.m_252986_(mat, (float) (c.f_82479_ + rx - ux), (float) (c.f_82480_ + ry - uy),
                        (float) (c.f_82481_ + rz - uz))
                .m_85950_(r, g, bl, alpha).m_5752_();
        vc.m_252986_(mat, (float) (c.f_82479_ + rx + ux), (float) (c.f_82480_ + ry + uy),
                        (float) (c.f_82481_ + rz + uz))
                .m_85950_(r, g, bl, alpha).m_5752_();
        vc.m_252986_(mat, (float) (c.f_82479_ - rx + ux), (float) (c.f_82480_ - ry + uy),
                        (float) (c.f_82481_ - rz + uz))
                .m_85950_(r, g, bl, alpha).m_5752_();
    }

    private static final class RibbonBufferSource extends MultiBufferSource.BufferSource {
        RibbonBufferSource() {
            super(new BufferBuilder(65536), new HashMap<>());
        }
    }

    private static final class LineBufferSource extends MultiBufferSource.BufferSource {
        LineBufferSource() {
            super(new BufferBuilder(65536), new HashMap<>());
        }
    }
}
