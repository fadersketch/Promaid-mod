package com.maidsmart.client;

import com.maidsmart.angel.AngelFrostwing;
import com.maidsmart.angel.AngelRules;
import com.maidsmart.angel.AngelStateNetworking;
import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R1920：霜翼狙击的运行时特效（对齐 R1917 审阅预览）。
 *
 * <p>枪口体积光白焰/冲击环、自枪口向后的白色细线、枪身淡蓝蓄能与法阵、
 * 写实白色弹体与尾迹、命中 3D 半透明白莲、命中闪光与蝴蝶。全部由客户端
 * （R1930：红外线渲染已整体取消。）
 * {@code AFTER_ENTITIES} 阶段用珠白材质绘制，资源不可用时回退到几何与图集，
 * 不新增实体/粒子/存档；服务端只通过 {@link AngelStateNetworking.ShotPacket} 下发命中点与方向。
 */
@OnlyIn(Dist.CLIENT)
public final class AngelFrostwingFxClient {

    private static final ResourceLocation FX_TEX =
            new ResourceLocation("maid_smart", "textures/entity/frostwing_fx.png");
    private static final float SCALE = AngelFrostwingRenderer.SCALE;
    private static final ResourceLocation TARGET_TEX =
            new ResourceLocation("maid_smart", "textures/entity/angel_target_reticle.png");
    private static final float FIRE_DELAY = 0.0F;
    // R1932：开火表现放大——更长的蓄能/枪口焰/枪身流光与更多丝带。
    private static final float CHARGE_FIRE_TIME = 0.58F;
    private static final float MUZZLE_TIME = 0.44F;
    private static final float STREAK_TIME = 0.82F;
    private static final float LOTUS_BLOOM = 0.56F;
    private static final float LOTUS_HOLD = 0.85F;
    private static final float LOTUS_FADE = 0.62F;
    private static final float LOTUS_SCALE = 0.875F;
    private static final double BULLET_SPEED = 1800.0D;
    private static final double TRAVEL_MIN = 0.008D;
    private static final double TRAVEL_MAX = 0.024D;
    // R1933：尾迹强化——滞留延长并加 0.18s 余辉保持，层次更丰富但彗核仍保持细长。
    // R1933-TUNE：提高星芒/切空间细边/能量丝的可见度，同时不靠加粗中心白芯。
    // R1933-ENHANCE：追加切空间弧线/速度线/更长双螺旋，强化贯穿星辰的冲击力。
    private static final float TRAIL_TIME = 3.00F;
    private static final float TRAIL_HOLD = 0.18F;
    private static final double TRAIL_LENGTH = 128.0D;
    private static final float IMPACT_BURST_TIME = 0.34F;
    private static final float SHOCK_TIME = 0.48F;
    private static final float RAY_TIME = 1.45F;
    private static final float SPARK_TIME = 1.05F;
    private static final float GLASS_LIFE = 2.35F;
    private static final float GLASS_FADE = 0.80F;
    private static final long EFFECT_TTL_MS = 5500L;
    private static final float[] RECOIL = {0.0F, 0.035F, 0.055F};
    private static final double[] CENTERLINE_BACK =
            {0.0D, 0.20D, 0.42D, 0.66D, 0.92D, 1.20D, 1.50D, 1.82D};

    private static final Map<Integer, Anchor> ANCHORS = new ConcurrentHashMap<>();
    private static final Map<Integer, double[]> AIM_SMOOTH = new ConcurrentHashMap<>();
    private static final List<Effect> EFFECTS = new ArrayList<>();
    /** R1928：一次性客户端渲染诊断日志，避免刷屏。 */
    private static boolean LOGGED_FIRST_EFFECT;
    private static boolean LOGGED_FIRST_AIM;
    /** R1923：目标红准星首次出现时刻与最近可见时刻（按 天使id:目标id 区分）。 */
    private static final Map<Long, Long> TARGET_SINCE = new ConcurrentHashMap<>();
    private static final Map<Long, Long> TARGET_LAST_SEEN = new ConcurrentHashMap<>();

    private AngelFrostwingFxClient() {
    }

    // ------------------------------------------------------------------ data

    /** 枪的相机相对局部锚点（由 AngelHeldLayer 在挂点与瞄准旋转之后采样）。 */
    private static final class Anchor {
        final double mx, my, mz;
        final double sx, sy, sz;
        final double fx, fy, fz;
        final double rx, ry, rz;
        final double ux, uy, uz;
        final double ex, ey, ez;
        final long atMs;

        Anchor(double mx, double my, double mz, double sx, double sy, double sz,
               double fx, double fy, double fz, double rx, double ry, double rz,
               double ux, double uy, double uz, double ex, double ey, double ez, long atMs) {
            this.mx = mx; this.my = my; this.mz = mz;
            this.sx = sx; this.sy = sy; this.sz = sz;
            this.fx = fx; this.fy = fy; this.fz = fz;
            this.rx = rx; this.ry = ry; this.rz = rz;
            this.ux = ux; this.uy = uy; this.uz = uz;
            this.ex = ex; this.ey = ey; this.ez = ez;
            this.atMs = atMs;
        }
    }

    private static final class AnchorWorld {
        final P muzzle, scope, fwd, right, up;
        AnchorWorld(P muzzle, P scope, P fwd, P right, P up) {
            this.muzzle = muzzle; this.scope = scope; this.fwd = fwd;
            this.right = right; this.up = up;
        }
    }

    private static final class Effect {
        final int entityId;
        final long startMs;
        final double[] impacts;
        final P shotDir;
        final int seed;
        AnchorWorld fireAnchor;

        Effect(int entityId, double[] impacts, double dirX, double dirY, double dirZ,
               long startMs, int seed) {
            this.entityId = entityId;
            this.impacts = impacts;
            this.shotDir = norm(new P(dirX, dirY, dirZ), new P(0, 0, -1));
            this.startMs = startMs;
            this.seed = seed;
        }
    }

    private static final class Petal {
        final float[][] xyz;
        final float[][] rgba;
        final double dist;

        Petal(float[][] xyz, float[][] rgba, double dist) {
            this.xyz = xyz;
            this.rgba = rgba;
            this.dist = dist;
        }
    }

    // ------------------------------------------------------------------ entry points

    /** 由 AngelHeldLayer 在霜翼挂点变换之后调用：按目标/视线转枪并记录 FX 锚点。 */
    public static void orientAndCapture(EntityBulletAngel angel, PoseStack poseStack, float partialTicks) {
        try {
            int id = angel.m_19879_();
            // R1970：Forge 实体姿态含相机旋转 R_cam；用逆视图旋转还原世界轴相机相对姿态后再瞄准/采样。
            Matrix3f invViewRot = RenderSystem.getInverseViewRotationMatrix();
            Matrix4f viewInv = invViewRot != null
                    && Math.abs(invViewRot.determinant()) > 1.0E-4F
                    ? new Matrix4f(invViewRot) : new Matrix4f();
            // R1938：仅霜翼开火窗口把枪口转向目标；待机/换弹/盘旋保持 FrostwingLocator 默认姿态不动。
            Vec3 target = null;
            if (AngelFrostwing.isFiring(angel)) {
                target = AngelStateNetworking.gunAimTargetOf(id);
                if (target == null) {
                    target = AngelStateNetworking.shotAimTargetOf(id);
                }
            } else {
                AIM_SMOOTH.remove(id);
            }
            if (target != null) {
                double tx = target.f_82479_;
                double ty = target.f_82480_;
                double tz = target.f_82481_;
                double ex = angel.m_20185_();
                double ey = angel.m_20186_() + angel.m_20206_() * 0.80D;
                double ez = angel.m_20189_();
                P dir = new P(tx - ex, ty - ey, tz - ez);
                if (len(dir) > 1.0E-4D) {
                    dir = smoothAim(id, norm(dir, new P(0, 0, -1)));
                    Matrix4f mat = new Matrix4f(viewInv)
                            .mul(poseStack.m_85850_().m_252922_());
                    Matrix4f inv = new Matrix4f(mat).invert();
                    Vector3f local = inv.transformDirection(
                            new Vector3f((float) dir.x, (float) dir.y, (float) dir.z));
                    if (local.lengthSquared() > 1.0E-6F) {
                        local.normalize();
                        Quaternionf q = new Quaternionf().rotationTo(
                                new Vector3f(0.0F, 0.0F, -1.0F), local);
                        poseStack.m_252781_(q);
                    }
                }
            }
            // R1939：无论开火与否都保持滚转——待机时没有瞄准目标也不能省略，否则枪身平摊歪斜。
            // 从天使视角绕枪管轴逆时针滚转 90°，让瞄准镜回到上方。
            poseStack.m_252781_(new Quaternionf().rotationZ((float) Math.toRadians(90.0D)));
            Matrix4f m = new Matrix4f(viewInv).mul(poseStack.m_85850_().m_252922_());
            float recoil = 0.0F;
            if (AngelFrostwing.isFiring(angel)) {
                int phase = (int) (((double) angel.f_19797_ + partialTicks) * 1.5D) % RECOIL.length;
                if (phase < 0) {
                    phase += RECOIL.length;
                }
                recoil = RECOIL[phase];
            }
            Vector3f ml = new Vector3f(0.0F, 0.0F, -130.735F * SCALE + recoil);
            Vector3f sl = new Vector3f(10.2F * SCALE, 3.4F * SCALE, -54.5F * SCALE + recoil);
            Vector3f mw = m.transformPosition(ml, new Vector3f());
            Vector3f sw = m.transformPosition(sl, new Vector3f());
            Vector3f fw = m.transformDirection(new Vector3f(0.0F, 0.0F, -1.0F)).normalize();
            Vector3f rt = m.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F)).normalize();
            Vector3f up = m.transformDirection(new Vector3f(0.0F, 1.0F, 0.0F)).normalize();
            ANCHORS.put(id, new Anchor(mw.x, mw.y, mw.z, sw.x, sw.y, sw.z,
                    fw.x, fw.y, fw.z, rt.x, rt.y, rt.z, up.x, up.y, up.z,
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_(),
                    System.currentTimeMillis()));
            if (ANCHORS.size() > 128) {
                long cutoff = System.currentTimeMillis() - 2000L;
                ANCHORS.entrySet().removeIf(e -> e.getValue().atMs < cutoff);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwingFxClient.orientAndCapture", t);
        }
    }

    /** R2078：记录玩家手持阿瓦契尔的枪口/瞄具锚点（第一人称每帧采样，供玩家开火特效使用）。 */
    public static void captureGunAnchor(int entityId, PoseStack poseStack,
                                        double entityX, double entityY, double entityZ) {
        try {
            Matrix3f invViewRot = RenderSystem.getInverseViewRotationMatrix();
            Matrix4f viewInv = invViewRot != null
                    && Math.abs(invViewRot.determinant()) > 1.0E-4F
                    ? new Matrix4f(invViewRot) : new Matrix4f();
            Matrix4f m = new Matrix4f(viewInv).mul(poseStack.m_85850_().m_252922_());
            Vector3f ml = new Vector3f(0.0F, 0.0F, -130.735F * SCALE);
            Vector3f sl = new Vector3f(10.2F * SCALE, 3.4F * SCALE, -54.5F * SCALE);
            Vector3f mw = m.transformPosition(ml, new Vector3f());
            Vector3f sw = m.transformPosition(sl, new Vector3f());
            Vector3f fw = m.transformDirection(new Vector3f(0.0F, 0.0F, -1.0F)).normalize();
            Vector3f rt = m.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F)).normalize();
            Vector3f up = m.transformDirection(new Vector3f(0.0F, 1.0F, 0.0F)).normalize();
            ANCHORS.put(entityId, new Anchor(mw.x, mw.y, mw.z, sw.x, sw.y, sw.z,
                    fw.x, fw.y, fw.z, rt.x, rt.y, rt.z, up.x, up.y, up.z,
                    entityX, entityY, entityZ, System.currentTimeMillis()));
            if (ANCHORS.size() > 128) {
                long cutoff = System.currentTimeMillis() - 2000L;
                ANCHORS.entrySet().removeIf(e -> e.getValue().atMs < cutoff);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwingFxClient.captureGunAnchor", t);
        }
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        ClientLevel level = mc.f_91073_;
        if (level == null || mc.f_91074_ == null) {
            EFFECTS.clear();
            ANCHORS.clear();
            AIM_SMOOTH.clear();
            return;
        }
        // R2031：霜翼特效自身已按光影环境回退到核心 RenderType，不再受通用叠加层开关拦截。
        long now = System.currentTimeMillis();
        for (AngelStateNetworking.ClientShot shot : AngelStateNetworking.drainShots()) {
            EFFECTS.add(new Effect(shot.entityId, shot.impacts, shot.dirX, shot.dirY, shot.dirZ,
                    shot.receivedAtMs, shot.entityId * 31 + (int) (shot.receivedAtMs & 0x7FFFFFFFL)));
        }
        EFFECTS.removeIf(e -> now - e.startMs > EFFECT_TTL_MS);
        Vec3 camVec = event.getCamera().m_90583_();
        P cam = new P(camVec.f_82479_, camVec.f_82480_, camVec.f_82481_);
        List<Integer> aiming = aimingAngels(level, cam);
        if (AvachielPlayerGunClient.isLocalPlayerAimingAvachiel()
                && !aiming.contains(mc.f_91074_.m_19879_())) {
            aiming.add(mc.f_91074_.m_19879_());
        }
        boolean hasTargets = !aiming.isEmpty();
        if (!EFFECTS.isEmpty() && !LOGGED_FIRST_EFFECT) {
            LOGGED_FIRST_EFFECT = true;
            com.maidsmart.tool.PromaidLog.log("霜翼特效",
                    "客户端开始渲染开火特效 effects=" + EFFECTS.size() + " targets=" + hasTargets);
        }
        boolean hasOrbit = hasReviveOrbit(level, cam);
        if (EFFECTS.isEmpty() && !hasTargets && !hasOrbit) {
            return;
        }
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            pose.m_85837_(-cam.x, -cam.y, -cam.z);
            MultiBufferSource.BufferSource buffers = mc.m_91269_().m_110104_();
            Matrix4f mat = pose.m_85850_().m_252922_();
            drawTargetMarkers(mc, level, pose, buffers, mat, cam, now);

            if (!EFFECTS.isEmpty() || hasTargets) {
                RenderType layer = AngelHymnLayer.type();
                VertexConsumer geom = buffers.m_6299_(layer);
                List<AngelVfxPaint.Paint> paints = new ArrayList<>();
                for (int id : aiming) {
                    if (AngelStateNetworking.frostwingReloadOf(id)) continue;
                    long last = AngelStateNetworking.lastShotAtMsOf(id);
                    double age = (now - last) / 1000.0D;
                    if (last > 0 && age < .48D) continue;
                    AnchorWorld gun = liveAnchor(id, level, cam, now);
                    if (gun == null) continue;
                    AngelVfxPaint.Paint light = new AngelVfxPaint.Paint(geom, mat,
                            new AngelVfxPaint.V(cam.x, cam.y, cam.z), now / 1000.0D);
                    paints.add(light);
                    // No pre-fire packet: gather during the cycle, then breathe while locked.
                    double phase = last > 0 && age < .90D ? -1.05D + (age - .48D) * 2.0D
                            : -.21D + .075D * Math.sin(now * .006D + id);
                    drawMuzzleB(light, gun, phase);
                }
                for (Effect fx : EFFECTS) {
                    drawFrostB(fx, level, geom, mat, cam, now, paints);
                }
                for (AngelVfxPaint.Paint paint : paints) paint.flushLight();
                buffers.m_109912_(layer);
                if (!AngelHymnLayer.ready()) {
                    RenderType atlas = RenderType.m_234338_(FX_TEX);
                    VertexConsumer sprites = buffers.m_6299_(atlas);
                    for (AngelVfxPaint.Paint paint : paints) paint.flushSprites(sprites, pose);
                    buffers.m_109912_(atlas);
                }
            }
            if (hasOrbit) {
                drawReviveOrbitWeapon(level, pose, buffers, cam, now);
            }
        } finally {
            pose.m_85849_();
        }
    }

    // ------------------------------------------------------------------ timing / anchors

    /** R1930：枪口/枪身特效锚点。优先用本帧实体渲染采样的锚点；实体未渲染时按实体位移平移最近锚点，仍没有则按实体位置与瞄准方向估算，保证飞行中开火特效始终跟随枪身。 */
    private static AnchorWorld liveAnchor(int entityId, ClientLevel level, P cam, long now) {
        Anchor a = ANCHORS.get(entityId);
        net.minecraft.world.entity.Entity entity = level.m_6815_(entityId);
        if (a != null && now - a.atMs <= 1200L) {
            return anchorAt(a, cam, 0.0D, 0.0D, 0.0D);
        }
        if (a != null && entity != null && now - a.atMs <= 3000L) {
            double dx = entity.m_20185_() - a.ex;
            double dy = entity.m_20186_() - a.ey;
            double dz = entity.m_20189_() - a.ez;
            if (dx * dx + dy * dy + dz * dz < 64.0D) {
                return anchorAt(a, cam, dx, dy, dz);
            }
        }
        if (entity instanceof EntityBulletAngel angel) {
            return proceduralAnchor(angel);
        }
        if (entity instanceof net.minecraft.world.entity.player.Player player) {
            return proceduralPlayerAnchor(player);
        }
        return null;
    }

    private static AnchorWorld anchorAt(Anchor a, P cam, double dx, double dy, double dz) {
        return new AnchorWorld(
                new P(a.mx + cam.x + dx, a.my + cam.y + dy, a.mz + cam.z + dz),
                new P(a.sx + cam.x + dx, a.sy + cam.y + dy, a.sz + cam.z + dz),
                new P(a.fx, a.fy, a.fz),
                new P(a.rx, a.ry, a.rz),
                new P(a.ux, a.uy, a.uz));
    }

    private static AnchorWorld proceduralAnchor(EntityBulletAngel angel) {
        int id = angel.m_19879_();
        Vec3 target = null;
        if (AngelFrostwing.isFiring(angel)) {
            target = AngelStateNetworking.gunAimTargetOf(id);
            if (target == null) {
                target = AngelStateNetworking.shotAimTargetOf(id);
            }
        }
        P eye = new P(angel.m_20185_(), angel.m_20186_() + angel.m_20206_() * 0.80D, angel.m_20189_());
        P fwd;
        if (target != null) {
            fwd = norm(sub(new P(target.f_82479_, target.f_82480_, target.f_82481_), eye), new P(0, 0, -1));
        } else {
            Vec3 look = angel.m_20154_();
            fwd = norm(new P(look.f_82479_, look.f_82480_, look.f_82481_), new P(0, 0, -1));
        }
        P worldUp = new P(0.0D, 1.0D, 0.0D);
        P right = norm(cross(fwd, worldUp), new P(1.0D, 0.0D, 0.0D));
        P up = norm(cross(right, fwd), worldUp);
        P pivot = add(add(eye, scale(right, 0.26D)), scale(fwd, 0.20D));
        P muzzle = add(pivot, scale(fwd, 1.75D));
        P scope = add(add(pivot, scale(fwd, 0.85D)), scale(up, 0.08D));
        return new AnchorWorld(muzzle, scope, fwd, right, up);
    }

    /** R2078：玩家锚点缺失（未渲染第一人称/第三人称）时按眼位与视线推算。 */
    private static AnchorWorld proceduralPlayerAnchor(net.minecraft.world.entity.player.Player player) {
        P eye = new P(player.m_20185_(),
                player.m_20186_() + player.m_20206_() * 0.85D, player.m_20189_());
        Vec3 look = player.m_20154_();
        P fwd = norm(new P(look.f_82479_, look.f_82480_, look.f_82481_), new P(0, 0, -1));
        P worldUp = new P(0.0D, 1.0D, 0.0D);
        P right = norm(cross(fwd, worldUp), new P(1.0D, 0.0D, 0.0D));
        P up = norm(cross(right, fwd), worldUp);
        P pivot = add(add(eye, scale(right, 0.26D)), scale(fwd, 0.20D));
        P muzzle = add(pivot, scale(fwd, 1.75D));
        P scope = add(add(pivot, scale(fwd, 0.85D)), scale(up, 0.08D));
        return new AnchorWorld(muzzle, scope, fwd, right, up);
    }

    private static AnchorWorld fallbackAnchor(Effect fx) {
        P imp = new P(fx.impacts[0], fx.impacts[1], fx.impacts[2]);
        P fwd = fx.shotDir;
        P muzzle = sub(imp, scale(fwd, 2.0D));
        P scope = add(add(muzzle, scale(fwd, 1.0D)), new P(0.0D, 0.09D, 0.0D));
        P right = norm(cross(new P(0, 1, 0), fwd), new P(1, 0, 0));
        P up = norm(cross(fwd, right), new P(0, 1, 0));
        return new AnchorWorld(muzzle, scope, fwd, right, up);
    }

    /** R1930：开火瞬间记录一次发射点锚点（用于弹道/尾迹）；之后枪口焰等用逐帧 liveAnchor 跟随枪身。 */
    private static AnchorWorld shotAnchor(Effect fx, ClientLevel level, P cam, long now) {
        if (fx.fireAnchor == null) {
            AnchorWorld live = liveAnchor(fx.entityId, level, cam, now);
            fx.fireAnchor = live != null ? live : fallbackAnchor(fx);
        }
        return fx.fireAnchor;
    }

    // ------------------------------------------------------------------ R2018 B 版绘制

    private static void drawFrostB(Effect fx, ClientLevel level, VertexConsumer geom,
                                   Matrix4f mat, P cam, long now,
                                   List<AngelVfxPaint.Paint> paints) {
        double t = (now - fx.startMs) / 1000.0D - FIRE_DELAY;
        AngelVfxPaint.Paint paint = new AngelVfxPaint.Paint(geom, mat,
                new AngelVfxPaint.V(cam.x, cam.y, cam.z), now / 1000.0D);
        paints.add(paint);
        if (t < 0.0D) {
            return;
        }
        AnchorWorld fire = shotAnchor(fx, level, cam, now);
        if (fire == null) {
            return;
        }
        if (t < .66D) {
            AnchorWorld gun = liveAnchor(fx.entityId, level, cam, now);
            drawMuzzleB(paint, gun != null ? gun : fire, t);
        }
        int count = fx.impacts.length / 3;
        if (count <= 0) {
            return;
        }
        int farIndex = 0;
        double farDist = -1.0D;
        for (int i = 0; i < count; i++) {
            double d = len(new P(fx.impacts[i * 3] - fire.muzzle.x,
                    fx.impacts[i * 3 + 1] - fire.muzzle.y,
                    fx.impacts[i * 3 + 2] - fire.muzzle.z));
            if (d > farDist) {
                farDist = d;
                farIndex = i;
            }
        }
        P far = new P(fx.impacts[farIndex * 3], fx.impacts[farIndex * 3 + 1],
                fx.impacts[farIndex * 3 + 2]);
        AngelVfxFrostB.render(paint,
                new AngelVfxPaint.V(fire.muzzle.x, fire.muzzle.y, fire.muzzle.z),
                new AngelVfxPaint.V(fire.fwd.x, fire.fwd.y, fire.fwd.z),
                new AngelVfxPaint.V(fire.right.x, fire.right.y, fire.right.z),
                new AngelVfxPaint.V(fire.up.x, fire.up.y, fire.up.z),
                new AngelVfxPaint.V(far.x, far.y, far.z), fx.seed, t);
        for (int i = 0; i < count; i++) {
            if (i == farIndex) {
                continue;
            }
            double dist = len(new P(fx.impacts[i * 3] - fire.muzzle.x,
                    fx.impacts[i * 3 + 1] - fire.muzzle.y,
                    fx.impacts[i * 3 + 2] - fire.muzzle.z));
            double impactAge = t - dist / 1800.0D;
            if (impactAge >= 0.0D) {
                AngelVfxFrostB.renderExtraImpact(paint,
                        new AngelVfxPaint.V(fx.impacts[i * 3],
                                fx.impacts[i * 3 + 1], fx.impacts[i * 3 + 2]),
                        fx.seed + i * 97, impactAge);
            }
        }
    }

    // ------------------------------------------------------------------ geometry pass

    private static void drawGeometry(Effect fx, ClientLevel level, VertexConsumer vc,
                                     Matrix4f mat, P cam, long now) {
        double t = (now - fx.startMs) / 1000.0D;
        if (t < FIRE_DELAY) {
            return;
        }
        // R1930：弹道/尾迹用开火瞬间快照，枪身蓄能/枪口细线用逐帧锚点，飞行中紧贴枪身。
        AnchorWorld fire = shotAnchor(fx, level, cam, now);
        AnchorWorld gun = liveAnchor(fx.entityId, level, cam, now);
        if (gun == null) {
            gun = fire;
        }
        double fireAge = t - FIRE_DELAY;
        // R1934：枪身不再附加任何常驻/开火特效，只在开枪瞬间于枪口渲染新的开火特效。
        if (fireAge < MUZZLE_TIME * 0.98D) {
            drawMuzzleFlare(gun, (float) fireAge, fx.seed, vc, mat, cam);
        }

        int count = fx.impacts.length / 3;
        if (count <= 0) {
            return;
        }
        // R1921：整条弹道只画一次，取最远命中点作为弹道终点，避免贯穿多目标时叠亮。
        int farIndex = 0;
        double farDist = -1.0D;
        for (int i = 0; i < count; i++) {
            P impact = new P(fx.impacts[i * 3], fx.impacts[i * 3 + 1], fx.impacts[i * 3 + 2]);
            double d = len(sub(impact, fire.muzzle));
            if (d > farDist) {
                farDist = d;
                farIndex = i;
            }
        }
        P farImpact = new P(fx.impacts[farIndex * 3], fx.impacts[farIndex * 3 + 1],
                fx.impacts[farIndex * 3 + 2]);
        double farTravel = travelTime(farDist);
        double trailU = Math.max(0.0D, Math.min(1.0D, fireAge / farTravel));
        P trailHead = lerp(fire.muzzle, farImpact, trailU);
        // R1923：超高速子弹只拖一段长尾迹，不在命中点留下整条静止弹道线。
        double trailLen = Math.min(farDist, TRAIL_LENGTH);
        double headDist = farDist * trailU;
        double tailDist = Math.max(0.0D, headDist - trailLen);
        P trailTail = farDist > 1.0E-4D
                ? lerp(fire.muzzle, farImpact, tailDist / farDist) : trailHead;
        drawBulletTrail(trailTail, trailHead, vc, mat, cam, (float) fireAge,
                (float) farTravel, fx.seed);
        if (fireAge < farTravel) {
            drawStarGlint(vc, mat, cam, trailHead, 0.34D, fireAge * 9.0D + fx.seed * 0.31D,
                    1.0F, 1.0F, 1.0F, 1.0F);
        }

        for (int i = 0; i < count; i++) {
            P impact = new P(fx.impacts[i * 3], fx.impacts[i * 3 + 1], fx.impacts[i * 3 + 2]);
            double dist = len(sub(impact, fire.muzzle));
            double travel = travelTime(dist);
            double impactAge = fireAge - travel;
            if (fireAge < travel) {
                double u = Math.max(0.0D, Math.min(1.0D, fireAge / travel));
                P pos = lerp(fire.muzzle, impact, u);
                P dir = norm(sub(impact, fire.muzzle), fire.fwd);
                drawBullet(pos, dir, vc, mat, cam);
            }
            if (impactAge >= 0.0D) {
                drawImpactBurst(impact, fx.seed + i * 97, fx.shotDir, vc, mat, cam,
                        (float) impactAge);
                drawLotusCluster(impact, fx.seed + i * 97, fx.shotDir, vc, mat, cam, (float) impactAge);
                drawImpactGlassShards(impact, fx.seed + i * 97, fx.shotDir, vc, mat, cam, (float) impactAge);
            }
        }
    }

    private static void drawCharge(Effect fx, AnchorWorld a, VertexConsumer vc, Matrix4f mat,
                                   P cam, double age) {
        // R1925：开枪瞬间沿枪身重播淡蓝蓄能流光；R1932 加宽提亮（0.58s 内衰减）。
        double u = Math.max(0.0D, Math.min(1.0D, age / CHARGE_FIRE_TIME));
        double strength = 1.58D * (1.0D - smooth01((float) u));
        if (strength <= 0.01D) {
            return;
        }
        P origin = sub(a.muzzle, scale(a.fwd, 130.735D * SCALE));
        double[] qz = {-124.0D, -104.0D, -84.0D, -64.0D, -44.0D, -24.0D, -4.0D, 16.0D};
        double[] qy = {3.6D, 3.6D, 3.6D, 3.6D, 3.6D, 3.6D, 3.6D, 3.6D};
        P prev = gunPoint(origin, a, -4.0D, qy[0], qz[0]);
        for (int i = 1; i < qz.length; i++) {
            P next = gunPoint(origin, a, -4.0D, qy[i], qz[i]);
            double pulse = 0.55D + 0.45D * Math.sin(age * 28.0D + i * 0.7D);
            drawBeam(vc, mat, cam, prev, next, 0.115D, 0.44F, 0.76F, 1.0F,
                    (float) (0.26D * strength * pulse));
            drawBeam(vc, mat, cam, prev, next, 0.078D, 0.54F, 0.82F, 1.0F,
                    (float) (0.58D * strength * pulse));
            drawBeam(vc, mat, cam, prev, next, 0.030D, 0.96F, 1.0F, 1.0F,
                    (float) (0.96D * strength * pulse));
            prev = next;
        }
        // Travelling bright pulses along the gun body.
        for (int k = 0; k < 2; k++) {
            double pu = (u * 1.15D - k * 0.45D) % 1.0D;
            pu = ((pu % 1.0D) + 1.0D) % 1.0D;
            double pv = Math.min(1.0D, pu + 0.075D);
            P p0 = gunPoint(origin, a, -4.0D, 3.6D, -124.0D + 140.0D * pu);
            P p1 = gunPoint(origin, a, -4.0D, 3.6D, -124.0D + 140.0D * pv);
            drawBeam(vc, mat, cam, p0, p1, 0.036D, 1.0F, 1.0F, 1.0F,
                    (float) (0.98D * strength));
        }
    }

    /** R1932：枪口几何焰——前向长芒、侧向星芒、双层扩张环与径向短射线；不挡视野，只强化开火瞬间。 */
    private static void drawMuzzleFlare(AnchorWorld a, float age, int seed, VertexConsumer vc,
                                        Matrix4f mat, P cam) {
        if (age < 0.0F || age > MUZZLE_TIME * 0.92F) {
            return;
        }
        double phase = Math.max(0.0D, Math.min(1.0D, age / (MUZZLE_TIME * 0.92D)));
        double fade = Math.pow(1.0D - phase, 1.35D);
        double ease = 1.0D - Math.pow(1.0D - phase, 2.2D);
        if (fade <= 0.01D) {
            return;
        }
        P m = a.muzzle;
        P fwd = a.fwd;
        P right = a.right;
        P up = a.up;
        // 前向主焰：外层冰蓝体积束 + 内核亮白细束。
        double fwdLen = 0.85D + 1.85D * ease;
        P fwdTip = add(m, scale(fwd, fwdLen));
        drawBeam(vc, mat, cam, m, fwdTip, 0.26D * (1.0D - 0.5D * phase),
                0.52F, 0.82F, 1.0F, (float) (0.42D * fade));
        drawBeam(vc, mat, cam, m, fwdTip, 0.085D * (1.0D - 0.35D * phase),
                0.96F, 0.99F, 1.0F, (float) (0.95D * fade));
        // 侧向/斜向星芒。
        for (int k = 0; k < 6; k++) {
            double ang = k * (Math.PI / 3.0D) + (seed & 7) * 0.13D + phase * 0.35D;
            P radial = norm(add(scale(right, Math.cos(ang)), scale(up, Math.sin(ang))),
                    right);
            double len = (k % 2 == 0 ? 0.92D : 0.62D) * (0.45D + 0.75D * ease);
            P tip = add(m, add(scale(radial, len), scale(fwd, 0.18D + 0.22D * ease)));
            drawBeam(vc, mat, cam, m, tip, 0.032D * (1.0D - 0.5D * phase),
                    0.80F, 0.94F, 1.0F, (float) (0.78D * fade));
            drawBeam(vc, mat, cam, m, tip, 0.014D * (1.0D - 0.4D * phase),
                    1.0F, 1.0F, 1.0F, (float) (0.90D * fade));
        }
        // 枪口双层扩张冲击环（垂直于枪管）。
        for (int layer = 0; layer < 2; layer++) {
            double lp = Math.max(0.0D, Math.min(1.0D, phase * (layer == 0 ? 1.0D : 1.15D) - layer * 0.12D));
            if (lp <= 0.0D) {
                continue;
            }
            double radius = (layer == 0 ? 0.20D + 0.55D * ease : 0.12D + 0.34D * ease);
            double lfade = Math.pow(1.0D - lp, 1.4D) * (layer == 0 ? 1.0D : 0.72D);
            double phaseOff = phase * 0.8D + layer * 0.6D;
            int segs = 24;
            P prev = null;
            for (int i = 0; i <= segs; i++) {
                double ang = phaseOff + i * (Math.PI * 2.0D / segs);
                P pt = add(m, add(scale(fwd, 0.10D + 0.22D * lp * layer),
                        add(scale(right, Math.cos(ang) * radius), scale(up, Math.sin(ang) * radius))));
                if (prev != null) {
                    drawBeam(vc, mat, cam, prev, pt, layer == 0 ? 0.036D : 0.024D,
                            0.72F, 0.90F, 1.0F, (float) (0.78D * lfade));
                    drawBeam(vc, mat, cam, prev, pt, layer == 0 ? 0.014D : 0.009D,
                            1.0F, 1.0F, 1.0F, (float) (0.92D * lfade));
                }
                prev = pt;
            }
        }
        // 枪口中心星芒。
        drawStarGlint(vc, mat, cam, add(m, scale(fwd, 0.16D)),
                0.34D * (0.62D + 0.55D * ease), age * 9.0D + seed * 0.2D,
                (float) (0.96D * fade), 1.0F, 0.98F, 1.0F);
    }

    private static P gunPoint(P origin, AnchorWorld a, double qx, double qy, double qz) {
        return add(origin, add(scale(a.right, qx * SCALE),
                add(scale(a.up, qy * SCALE), scale(a.fwd, -qz * SCALE))));
    }

    /** R1927：枪体能量环/枪管流光/法阵光晕；R1930：红外线渲染整体取消，只保留枪体特效。 */
    private static void drawAimLasers(ClientLevel level, VertexConsumer vc, Matrix4f mat,
                                      P cam, long now) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
        long millis = now;
        for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
            int id = angel.m_19879_();
            if (AngelStateNetworking.gunTargetOf(id) <= 0) {
                continue;
            }
            AnchorWorld a = liveAnchor(id, level, cam, now);
            if (a == null) {
                continue;
            }
            boolean reloading = AngelStateNetworking.frostwingReloadOf(id);
            long lastShot = AngelStateNetworking.lastShotAtMsOf(id);
            boolean shotFlash = lastShot > 0L && millis - lastShot < 620L;
            if (!LOGGED_FIRST_AIM) {
                LOGGED_FIRST_AIM = true;
                com.maidsmart.tool.PromaidLog.log("霜翼特效",
                        "客户端开始渲染枪体特效 id=" + id + " reloading=" + reloading
                                + " shotFlash=" + shotFlash + " target=" + AngelStateNetworking.gunTargetOf(id));
            }
            // R1927：枪体瞄准/换弹/开火瞬间特效（目标锁定期间常驻，换弹与开火瞬间增强）。
            drawGunEnergy(a, id, millis, reloading, shotFlash, vc, mat, cam);
        }
    }

    /** R1927：枪体能量环/枪管流光/星屑；R1928 按预览比例放大法阵环并增强亮度。 */
    private static void drawGunEnergy(AnchorWorld a, int id, long millis, boolean reloading,
                                      boolean shotFlash, VertexConsumer vc, Matrix4f mat, P cam) {
        double t = millis / 1000.0D;
        double pulse = 0.78D + 0.22D * Math.sin(t * 7.5D + id * 0.9D);
        double strength = shotFlash ? 1.95D : (reloading ? 1.32D : 0.92D);
        P origin = sub(a.muzzle, scale(a.fwd, 130.735D * SCALE));
        // 沿枪管/机匣的淡蓝流光与白芯脉冲。
        P spineA = gunPoint(origin, a, -4.0D, 3.6D, 16.0D);
        P spineB = gunPoint(origin, a, -4.0D, 3.6D, -116.0D);
        drawBeam(vc, mat, cam, spineA, spineB, 0.145D, 0.44F, 0.76F, 1.0F,
                (float) (0.34D * strength * pulse));
        drawBeam(vc, mat, cam, spineA, spineB, 0.052D, 0.94F, 0.99F, 1.0F,
                (float) (0.92D * strength * pulse));
        for (int k = 0; k < 2; k++) {
            double pu = ((t * (0.55D + k * 0.17D) + id * 0.07D + k * 0.37D) % 1.0D + 1.0D) % 1.0D;
            double pv = Math.min(1.0D, pu + 0.075D);
            P p0 = gunPoint(origin, a, -4.0D, 3.6D, 16.0D - 132.0D * pu);
            P p1 = gunPoint(origin, a, -4.0D, 3.6D, 16.0D - 132.0D * pv);
            drawBeam(vc, mat, cam, p0, p1, 0.062D, 0.84F, 0.95F, 1.0F,
                    (float) (0.72D * strength));
            drawBeam(vc, mat, cam, p0, p1, 0.025D, 1.0F, 1.0F, 1.0F,
                    (float) (1.0D * strength));
        }
        // 绕枪身的法阵能量环（枪机 → 枪管，半径约 0.45~0.76 格，与预览比例一致）。
        double[] ringZ = {-52.0D, -70.0D, -88.0D};
        double[] ringR = {54.0D, 41.0D, 62.0D};
        double[] ringSpin = {1.85D, -1.45D, 1.15D};
        for (int ring = 0; ring < ringZ.length; ring++) {
            double radius = ringR[ring] * (1.0D + 0.04D * Math.sin(t * 4.2D + ring * 1.3D));
            double spin = t * ringSpin[ring] + ring * 1.05D + id * 0.23D;
            int segs = 28;
            P prev = null;
            double ringStrength = strength * (ring == 0 ? 1.0D : (ring == 1 ? 0.78D : 0.62D));
            for (int i = 0; i <= segs; i++) {
                double ang = spin + 2.0D * Math.PI * i / segs;
                P p = gunPoint(origin, a, Math.cos(ang) * radius, Math.sin(ang) * radius, ringZ[ring]);
                if (prev != null) {
                    double spark = 0.65D + 0.35D * Math.sin(ang * 3.0D - t * 6.0D + ring);
                    drawBeam(vc, mat, cam, prev, p, 0.085D, 0.46F, 0.78F, 1.0F,
                            (float) (0.48D * ringStrength * pulse * spark));
                    drawBeam(vc, mat, cam, prev, p, 0.033D, 0.97F, 1.0F, 1.0F,
                            (float) (1.0D * ringStrength * pulse * spark));
                }
                prev = p;
            }
        }
        // 环绕法阵的 8 枚星屑节点 + 刻度短线。
        int nodes = 10;
        for (int k = 0; k < nodes; k++) {
            double ang = t * 1.65D + id * 0.2D + k * (2.0D * Math.PI / nodes);
            double r = 51.0D + 1.6D * Math.sin(t * 3.0D + k * 1.4D);
            P np = gunPoint(origin, a, Math.cos(ang) * r, Math.sin(ang) * r,
                    -70.0D + 3.0D * Math.sin(t * 2.1D + k));
            double nr = 0.25D + 0.075D * Math.sin(t * 6.5D + k);
            drawStarGlint(vc, mat, cam, np, nr, t * 1.8D + k,
                    (float) (1.0D * strength * pulse), 1.0F, 1.0F, 1.0F);
            P tickA = gunPoint(origin, a, Math.cos(ang) * (r - 7.0D),
                    Math.sin(ang) * (r - 7.0D), -70.0D);
            P tickB = gunPoint(origin, a, Math.cos(ang + 0.12D) * (r - 14.0D),
                    Math.sin(ang + 0.12D) * (r - 14.0D), -70.0D);
            drawBeam(vc, mat, cam, tickA, tickB, 0.020D, 0.84F, 0.96F, 1.0F,
                    (float) (0.68D * strength * pulse));
        }
        // 沿枪身流动的 6 枚星屑。
        for (int k = 0; k < 8; k++) {
            double u = ((t * 0.42D + k / 8.0D + id * 0.11D) % 1.0D + 1.0D) % 1.0D;
            double qz = 14.0D - 108.0D * u;
            double ang = k * 2.4D + t * 2.2D;
            double rad = 14.0D + 3.5D * Math.sin(t * 3.0D + k);
            P sp = gunPoint(origin, a, Math.cos(ang) * rad, Math.sin(ang) * rad, qz);
            double tw = 0.55D + 0.45D * Math.sin(t * 9.0D + k * 1.7D);
            drawStarGlint(vc, mat, cam, sp, 0.120D + 0.048D * tw, t * 2.4D + k,
                    (float) (0.95D * strength * tw), 0.86F, 0.95F, 1.0F);
        }
    }

    /** R1928：枪体柔和蓝白光晕（精灵通道），与法阵环/流光叠加。 */
    private static void drawGunGlow(ClientLevel level, VertexConsumer vc, PoseStack poseStack,
                                    Matrix4f mat, P cam, long now) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
        double[] uvGlow = cell(7, 1);
        double t = now / 1000.0D;
        for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
            int id = angel.m_19879_();
            if (AngelStateNetworking.gunTargetOf(id) <= 0) {
                continue;
            }
            AnchorWorld a = liveAnchor(id, level, cam, now);
            if (a == null) {
                continue;
            }
            boolean reloading = AngelStateNetworking.frostwingReloadOf(id);
            long lastShot = AngelStateNetworking.lastShotAtMsOf(id);
            boolean shotFlash = lastShot > 0L && now - lastShot < 620L;
            double pulse = 0.76D + 0.24D * Math.sin(t * 7.5D + id * 0.9D);
            double strength = shotFlash ? 1.78D : (reloading ? 1.28D : 0.86D);
            P origin = sub(a.muzzle, scale(a.fwd, 130.735D * SCALE));
            P center = gunPoint(origin, a, -4.0D, 0.0D, -52.0D);
            P barrel = gunPoint(origin, a, -4.0D, 0.0D, -92.0D);
            drawBillboard(vc, poseStack, mat, cam, center, 1.26D,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                    0.44F, 0.72F, 1.0F, (float) (0.30D * strength * pulse));
            drawBillboard(vc, poseStack, mat, cam, barrel, 0.96D,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                    0.62F, 0.84F, 1.0F, (float) (0.38D * strength * pulse));
            drawBillboard(vc, poseStack, mat, cam, a.muzzle, 0.50D,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                    0.80F, 0.94F, 1.0F, (float) (0.62D * strength * pulse));
            if (shotFlash) {
                drawBillboard(vc, poseStack, mat, cam, a.muzzle, 0.92D,
                        uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                        0.72F, 0.90F, 1.0F, (float) (0.46D * strength * pulse));
            }
        }
    }

    private static void drawStreaks(AnchorWorld a, VertexConsumer vc, Matrix4f mat, P cam,
                                    float age, int seed) {
        if (age < 0.0F || age > STREAK_TIME) {
            return;
        }
        float fadeIn = smooth01(age / 0.035F);
        float fadeOut = 1.0F - smooth01((age - 0.28F) / 0.52F);
        float fade = fadeIn * fadeOut;
        if (fade <= 0.01F) {
            return;
        }
        P origin = sub(a.muzzle, scale(a.fwd, 130.735D * SCALE));
        int nlines = 10;
        int segs = 16;
        for (int k = 0; k < nlines; k++) {
            double delay = k * 0.016D;
            double prog = Math.max(0.0D, Math.min(1.0D, (age - delay) / 0.18D));
            if (prog <= 0.01D) {
                continue;
            }
            double side = (k % 2 == 0) ? -1.0D : 1.0D;
            int rank = k / 2;
            double spread = 2.30D * (new double[] {0.045D, 0.085D, 0.130D, 0.165D}[Math.min(rank, 3)])
                    * (k < 8 ? 1.0D : 0.64D);
            double bow = 1.85D * 0.018D * side * (0.7D + 0.15D * rank);
            P prev = null;
            for (int i = 0; i <= segs; i++) {
                double sLoc = prog * i / segs;
                double u = Math.max(0.0D, Math.min(1.0D, 1.0D - 0.99D * sLoc));
                P base = add(a.muzzle, scale(a.fwd, -u * 1.85D));
                double fan = Math.sin(Math.min(1.0D, sLoc * 1.25D) * Math.PI * 0.5D);
                double off = side * spread * fan + bow * Math.sin(Math.PI * Math.min(1.0D, sLoc * 0.85D));
                P pt = add(add(base, scale(a.right, off)), scale(a.up, off * 0.35D));
                float edgeTap = sLoc > 0.86D ? (float) (1.0D - smooth01((sLoc - 0.86D) / 0.14D)) : 1.0F;
                float wprof = (float) ((0.55D + 0.80D * Math.pow(Math.sin(Math.PI * Math.min(1.0D, sLoc)), 0.75D)) * edgeTap);
                float alpha = (float) ((1.0D - 0.25D * sLoc) * edgeTap * fade * (0.86D + 0.09D * (k % 3)));
                if (prev != null) {
                    drawScreenRibbon(vc, mat, cam, prev, pt, 0.032D * wprof,
                            0.72F, 0.90F, 1.0F, alpha * 0.62F, alpha * 0.62F);
                    drawScreenRibbon(vc, mat, cam, prev, pt, 0.015D * wprof,
                            1.0F, 1.0F, 1.0F, alpha, alpha);
                }
                prev = pt;
            }
        }
    }

    /** R1925：屏幕朝向的四芒星/星芒，用于「贯穿星辰」弹道与命中爆点。 */
    private static void drawStarGlint(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      double radius, double rot, float alpha,
                                      float r, float g, float b) {
        if (alpha <= 0.01F || radius <= 0.01D) {
            return;
        }
        P toCam = norm(sub(cam, center), new P(0, 0, 1));
        P right = norm(cross(new P(0, 1, 0), toCam), new P(1, 0, 0));
        P up = norm(cross(toCam, right), new P(0, 1, 0));
        double cr = Math.cos(rot), sr = Math.sin(rot);
        P u = add(scale(right, cr), scale(up, sr));
        P v = add(scale(right, -sr), scale(up, cr));
        P[] axes = {u, v, scale(u, -1.0D), scale(v, -1.0D)};
        double[] lens = {radius, radius * 0.78D, radius, radius * 0.78D};
        for (int k = 0; k < 4; k++) {
            P tip = add(center, scale(axes[k], lens[k]));
            P mid = add(center, scale(axes[k], lens[k] * 0.42D));
            double wOuter = radius * 0.13D;
            double wCore = radius * 0.045D;
            drawScreenRibbon(vc, mat, cam, center, mid, wOuter,
                    0.55F, 0.78F, 1.0F, alpha * 0.48F, alpha * 0.28F);
            drawScreenRibbon(vc, mat, cam, mid, tip, wOuter * 0.20D,
                    0.55F, 0.78F, 1.0F, alpha * 0.28F, 0.0F);
            drawScreenRibbon(vc, mat, cam, center, mid, wCore,
                    r, g, b, alpha, alpha * 0.62F);
            drawScreenRibbon(vc, mat, cam, mid, tip, wCore * 0.18D,
                    r, g, b, alpha * 0.62F, 0.0F);
        }
        double cw = radius * 0.055D;
        drawScreenRibbon(vc, mat, cam, add(center, scale(u, -cw)), add(center, scale(u, cw)),
                cw, 1.0F, 1.0F, 1.0F, alpha, alpha);
        drawScreenRibbon(vc, mat, cam, add(center, scale(v, -cw)), add(center, scale(v, cw)),
                cw, 1.0F, 1.0F, 1.0F, alpha, alpha);
    }

    private static void drawBulletTrail(P tail, P head, VertexConsumer vc, Matrix4f mat,
                                        P cam, float fireAge, float travel, int seed) {
        P delta = sub(head, tail);
        double total = len(delta);
        if (total < 0.03D) {
            return;
        }
        float postAge = Math.max(0.0F, fireAge - travel);
        // R1931：按参考图收紧成细长自然的彗星尾——亮白核心 + 淡冰蓝外晕，整体以纯白为主。
        // R1933：命中后先保持 0.18s 再淡出，总滞留 3.18s；不靠加粗彗核，而是增加星芒/细边/脉冲层次。
        float fade = 1.0F - smooth01(Math.max(0.0F, postAge - TRAIL_HOLD) / TRAIL_TIME);
        if (fade <= 0.01F) {
            return;
        }
        P dir = scale(delta, 1.0D / total);
        P side = cross(dir, new P(0.0D, 1.0D, 0.0D));
        if (len(side) < 1.0E-4D) {
            side = new P(1.0D, 0.0D, 0.0D);
        } else {
            side = norm(side, new P(1.0D, 0.0D, 0.0D));
        }
        P up = norm(cross(side, dir), new P(0.0D, 1.0D, 0.0D));

        // 1) 彗核：极淡冰蓝体积晕 + 白蓝切空间双细边 + 近白中带 + 纯白细芯，保持细长不臃肿。
        int segs = 28;
        P prev = null;
        P prevEdgeA = null;
        P prevEdgeB = null;
        float prevA0 = 0.0F;
        float prevA1 = 0.0F;
        float prevA2 = 0.0F;
        float prevHalo = 0.0F;
        float prevEdge = 0.0F;
        for (int i = 0; i <= segs; i++) {
            double s = i / (double) segs;
            double along = total * s;
            double wob = Math.sin(along * 2.3D - fireAge * 13.0D + seed * 0.37D)
                    * 0.020D * Math.sin(Math.PI * s);
            double wob2 = Math.cos(along * 1.8D - fireAge * 9.0D + seed * 0.21D)
                    * 0.010D * Math.sin(Math.PI * s);
            P p = add(lerp(tail, head, s), add(scale(side, wob), scale(up, wob2)));
            double pulse = 0.78D + 0.22D * Math.sin(along * 3.6D - fireAge * 27.0D + seed * 0.7D);
            double tailTaper = 0.04D + 0.96D * smooth01((s - 0.012D) / 0.50D);
            double headBoost = 0.72D + 0.28D * smooth01((s - 0.32D) / 0.68D);
            float a0 = (float) (0.38D * fade * pulse * tailTaper * headBoost);
            float a1 = (float) (0.92D * fade * (0.86D + 0.14D * pulse) * tailTaper * headBoost);
            float a2 = (float) (fade * (0.92D + 0.08D * pulse) * tailTaper * headBoost);
            float haloA = (float) (0.125D * fade * (0.65D + 0.35D * pulse) * tailTaper * headBoost);
            double edgeEnv = Math.sin(Math.PI * Math.max(0.0D, Math.min(1.0D, s)))
                    * (0.45D + 0.55D * smooth01((s - 0.05D) / 0.70D));
            double edgeOff = 0.085D * edgeEnv
                    * 1.12D * (0.86D + 0.14D * Math.sin(along * 2.2D - fireAge * 10.0D + seed * 0.29D));
            P edgeA = add(p, scale(side, edgeOff));
            P edgeB = add(p, scale(side, -edgeOff));
            float edgeA1 = (float) (0.62D * fade * pulse * tailTaper * headBoost * edgeEnv);
            if (prev != null) {
                double pm = (i - 0.5D) / segs;
                double body = 0.22D + 1.02D * smooth01((pm - 0.02D) / 0.56D);
                double bulge = 1.0D + 0.34D * Math.pow(pm, 2.2D);
                double taperMid = body * bulge;
                // 极淡冰蓝外晕：低透明度铺出体积感，几乎不加粗视觉核心。
                drawScreenRibbon(vc, mat, cam, prev, p, 0.235D * taperMid, 0.28F, 0.58F, 1.0F,
                        prevHalo, haloA);
                drawScreenRibbon(vc, mat, cam, prev, p, 0.112D * taperMid, 0.48F, 0.76F, 1.0F,
                        prevA0, a0);
                drawScreenRibbon(vc, mat, cam, prev, p, 0.060D * taperMid, 0.90F, 0.96F, 1.0F,
                        prevA1, a1);
                drawScreenRibbon(vc, mat, cam, prev, p, 0.030D * taperMid, 1.0F, 1.0F, 1.0F,
                        prevA2, a2);
                // 切空间双细边：比白芯更细的冰蓝亮线，形成“划破空间”的锐利轮廓。
                if (prevEdgeA != null && prevEdgeB != null) {
                    drawScreenRibbon(vc, mat, cam, prevEdgeA, edgeA, 0.013D,
                            0.30F, 0.62F, 1.0F, prevEdge, edgeA1);
                    drawScreenRibbon(vc, mat, cam, prevEdgeB, edgeB, 0.013D,
                            0.30F, 0.62F, 1.0F, prevEdge, edgeA1);
                }
            }
            prev = p;
            prevEdgeA = edgeA;
            prevEdgeB = edgeB;
            prevA0 = a0;
            prevA1 = a1;
            prevA2 = a2;
            prevHalo = haloA;
            prevEdge = edgeA1;
        }

        // 1b) 切空间弧线：三条环绕主轴、向两侧拉开又收束的细弧光，制造划破空间的纵深。
        for (int arc = 0; arc < 3; arc++) {
            Rng arng = new Rng(seed * 43 + arc * 67 + 13);
            double phi = arng.next() * Math.PI * 2.0D + arc * 2.094D;
            P lat = add(scale(side, Math.cos(phi)), scale(up, Math.sin(phi)));
            double ampMax = 0.16D + 0.07D * arc + 0.05D * arng.next();
            double arcTurns = 1.0D + arc * 0.35D + 0.4D * arng.next();
            double arcPhase = fireAge * (1.2D + 0.35D * arc) + arc * 1.7D;
            int asegs = 24;
            P aprev = null;
            double aprevA0 = 0.0D;
            double aprevA1 = 0.0D;
            for (int i = 0; i <= asegs; i++) {
                double s = i / (double) asegs;
                double env = Math.pow(Math.sin(Math.PI * s), 0.62D);
                double bend = Math.sin(s * Math.PI * 2.0D * arcTurns + arcPhase) * 0.45D
                        + 0.55D * Math.sin(s * Math.PI + 0.4D * arc);
                double off = ampMax * env * bend;
                P ap = add(lerp(tail, head, s), scale(lat, off));
                double aPulse = 0.62D + 0.38D * Math.sin(s * 10.0D - fireAge * 12.0D + arc * 2.1D);
                double aa0 = fade * env * aPulse * 0.38D;
                double aa1 = fade * env * aPulse * 0.82D;
                if (aprev != null) {
                    drawScreenRibbon(vc, mat, cam, aprev, ap, 0.018D * (0.35D + 0.65D * env),
                            0.36F, 0.68F, 1.0F, (float) aprevA0, (float) aa0);
                    drawScreenRibbon(vc, mat, cam, aprev, ap, 0.007D * (0.35D + 0.65D * env),
                            1.0F, 1.0F, 1.0F, (float) aprevA1, (float) aa1);
                }
                if (i > 0 && i < asegs && (i % 8) == 0 && aa1 > 0.02D) {
                    drawStarGlint(vc, mat, cam, ap, 0.055D + 0.025D * arng.next(),
                            fireAge * 2.2D + arc * 1.3D + i, (float) (aa1 * 0.65D),
                            0.58F, 0.80F, 1.0F);
                }
                aprev = ap;
                aprevA0 = aa0;
                aprevA1 = aa1;
            }
        }

        // 2) 头部：大范围冷蓝星晕 + 白蓝双层四芒星 + 前向细光枪 + 双细冲击环 + 长短交错放射星线。
        double headPulse = 0.82D + 0.18D * Math.sin(fireAge * 30.0D + seed * 0.4D);
        drawStarGlint(vc, mat, cam, head, 1.18D, fireAge * 6.6D + seed * 0.31D,
                (float) (fade * headPulse * 0.20D), 0.38F, 0.64F, 1.0F);
        drawStarGlint(vc, mat, cam, head, 0.82D, fireAge * 9.0D + seed * 0.31D,
                (float) (fade * headPulse * 0.40D), 0.54F, 0.78F, 1.0F);
        drawBeam(vc, mat, cam, add(head, scale(side, -0.20D)), add(head, scale(side, 0.20D)),
                0.20D, 0.58F, 0.80F, 1.0F, (float) (0.22D * fade * headPulse));
        drawBeam(vc, mat, cam, add(head, scale(up, -0.20D)), add(head, scale(up, 0.20D)),
                0.20D, 1.0F, 1.0F, 1.0F, (float) (0.50D * fade * headPulse));
        drawStarGlint(vc, mat, cam, head, 0.62D, fireAge * 9.0D + seed * 0.31D,
                (float) (fade * headPulse), 1.0F, 1.0F, 1.0F);
        // 前向细光枪：沿弹道方向伸出的一根极细白蓝光矛，强调贯穿感。
        P lanceBack = add(head, scale(dir, -0.72D));
        P lanceFront = add(head, scale(dir, 1.02D + 0.12D * headPulse));
        drawBeam(vc, mat, cam, lanceBack, lanceFront, 0.070D, 0.38F, 0.68F, 1.0F,
                (float) (0.22D * fade * headPulse));
        drawBeam(vc, mat, cam, lanceBack, lanceFront, 0.026D, 0.92F, 0.97F, 1.0F,
                (float) (0.56D * fade * headPulse));
        drawBeam(vc, mat, cam, head, lanceFront, 0.010D, 1.0F, 1.0F, 1.0F,
                (float) (0.92D * fade * headPulse));
        drawStarGlint(vc, mat, cam, lanceFront, 0.22D, headPulse * 4.0D + seed,
                (float) (fade * headPulse * 0.72D), 1.0F, 1.0F, 1.0F);
        // 头部双细冲击环：一横一纵，细线不遮挡视野。
        for (int hri = 0; hri < 2; hri++) {
            double ringR = (0.34D + 0.060D * hri)
                    * (0.92D + 0.10D * Math.sin(fireAge * 17.0D + hri * 1.7D));
            P rAxis = hri == 0 ? dir : norm(add(dir, scale(up, 0.55D)), dir);
            P re1 = norm(cross(rAxis, hri == 0 ? up : side), side);
            P re2 = norm(cross(rAxis, re1), up);
            double rPh = fireAge * (hri == 0 ? 5.2D : -4.4D) + hri * 1.1D;
            P rpPrev = null;
            for (int ri = 0; ri <= 18; ri++) {
                double ang = rPh + 2.0D * Math.PI * (ri % 18) / 18.0D;
                P rp = add(head, add(scale(re1, Math.cos(ang) * ringR),
                        scale(re2, Math.sin(ang) * ringR)));
                if (rpPrev != null) {
                    drawBeam(vc, mat, cam, rpPrev, rp, 0.022D, 0.42F, 0.72F, 1.0F,
                            (float) (fade * headPulse * 0.38D));
                    drawBeam(vc, mat, cam, rpPrev, rp, 0.009D, 1.0F, 1.0F, 1.0F,
                            (float) (fade * headPulse * 0.92D));
                }
                rpPrev = rp;
            }
        }
        for (int k = 0; k < 12; k++) {
            Rng rng = new Rng(seed * 53 + k * 29 + 3);
            double ra = rng.next() * Math.PI * 2.0D + fireAge * 0.7D;
            double lenR = (k % 3 == 0 ? 0.36D : 0.18D) + 0.22D * rng.next();
            P rdir = add(scale(side, Math.cos(ra)), scale(up, Math.sin(ra) * 0.86D));
            P r0 = add(head, scale(rdir, 0.08D + 0.04D * rng.next()));
            P r1 = add(head, scale(rdir, 0.08D + lenR));
            float ra1 = (float) (fade * headPulse * (0.35D + 0.35D * rng.next()));
            drawBeam(vc, mat, cam, r0, r1, 0.020D, 0.72F, 0.88F, 1.0F, ra1 * 0.34F);
            drawBeam(vc, mat, cam, r0, r1, 0.009D, 1.0F, 1.0F, 1.0F, ra1);
        }

        // 3) 五条细长能量丝：贴着弹道向后收束并互相缠绕，白/淡冰蓝交替。
        int wispCount = 5;
        for (int w = 0; w < wispCount; w++) {
            Rng rng = new Rng(seed * 61 + w * 37 + 5);
            double phase = rng.next() * Math.PI * 2.0D + w * 1.17D;
            double turns = 2.0D + 1.6D * rng.next();
            double ampBase = 0.10D + 0.15D * rng.next();
            double speed = 4.2D + 1.8D * rng.next();
            double sign = (w % 2 == 0) ? 1.0D : -1.0D;
            int wsegs = 28;
            P wprev = null;
            double prevWa0 = 0.0D;
            double prevWa1 = 0.0D;
            for (int i = 0; i <= wsegs; i++) {
                double s = i / (double) wsegs;
                double env = Math.sin(Math.PI * s);
                double amp = (ampBase + 0.010D * w) * env * (0.35D + 0.65D * s);
                double ang = phase + s * turns * Math.PI * 2.0D + fireAge * speed * sign;
                double ang2 = ang + Math.PI * 0.5D;
                P off = add(scale(side, Math.cos(ang) * amp
                                * (0.82D + 0.18D * Math.sin(s * 13.0D + fireAge * 8.0D + w))),
                        scale(up, Math.sin(ang2) * amp * 0.70D));
                P wp = add(lerp(tail, head, s), off);
                double wPulse = 0.58D + 0.42D * Math.sin(s * 9.0D - fireAge * 16.0D + w * 1.7D);
                double envA = (0.22D + 0.78D * s) * wPulse;
                double wa0 = fade * envA * 0.48D;
                double wa1 = fade * envA * 0.97D;
                if (wprev != null) {
                    drawScreenRibbon(vc, mat, cam, wprev, wp, 0.050D * (0.40D + 0.60D * s),
                            0.36F, 0.68F, 1.0F, (float) prevWa0, (float) wa0);
                    drawScreenRibbon(vc, mat, cam, wprev, wp, 0.022D * (0.40D + 0.60D * s),
                            1.0F, 1.0F, 1.0F, (float) prevWa1, (float) wa1);
                }
                if (i > 0 && i < wsegs && (i % 9) == 0 && wa1 > 0.02D) {
                    drawStarGlint(vc, mat, cam, wp, 0.060D + 0.025D * rng.next(),
                            fireAge * 2.6D + w * 1.1D + i, (float) (wa1 * 0.68D),
                            0.58F, 0.80F, 1.0F);
                }
                if (i == wsegs && wa1 > 0.02D) {
                    drawStarGlint(vc, mat, cam, wp, 0.075D + 0.030D * rng.next(),
                            fireAge * 2.0D + w * 1.3D, (float) (wa1 * 0.80D), 1.0F, 1.0F, 1.0F);
                }
                wprev = wp;
                prevWa0 = wa0;
                prevWa1 = wa1;
            }
        }

        // 4) 七道细白椭圆光环（带小星芒节点），套在尾迹上随尾迹轻微扩张/后移。
        for (int li = 0; li < 7; li++) {
            Rng rng = new Rng(seed * 71 + li * 41 + 17);
            double base = 0.10D + 0.125D * li + 0.07D * (rng.next() - 0.5D);
            double sLoop = Math.max(0.07D, Math.min(0.94D, base - postAge * (0.09D + 0.04D * li)));
            P center = lerp(tail, head, sLoop);
            double radius = (0.14D + 0.046D * li + 0.10D * postAge)
                    * (0.94D + 0.10D * Math.sin(fireAge * 7.0D + li * 1.9D));
            double tilt = 0.35D + 0.18D * li + 0.25D * Math.sin(fireAge * 2.4D + li * 1.1D);
            double phase = fireAge * (li % 2 == 0 ? 1.6D : -1.4D) + li * 0.8D;
            P loopAxis = norm(add(dir, add(scale(side, 0.36D * Math.sin(tilt)),
                    scale(up, 0.36D * Math.cos(tilt)))), dir);
            P e1 = norm(cross(loopAxis, up), side);
            P e2 = norm(cross(loopAxis, e1), up);
            float loopA = (float) (fade * (0.60D + 0.040D * li)
                    * (0.72D + 0.28D * Math.sin(fireAge * 8.0D + li)));
            int lsegs = 20;
            P lprev = null;
            for (int i = 0; i <= lsegs; i++) {
                double ang = phase + 2.0D * Math.PI * i / lsegs;
                P lp = add(center, add(scale(e1, Math.cos(ang) * radius),
                        scale(e2, Math.sin(ang) * radius * 0.86D)));
                if (lprev != null) {
                    drawBeam(vc, mat, cam, lprev, lp, 0.017D, 0.38F, 0.70F, 1.0F, loopA * 0.40F);
                    drawBeam(vc, mat, cam, lprev, lp, 0.009D, 1.0F, 1.0F, 1.0F, loopA);
                }
                lprev = lp;
            }
            if (lprev != null && (li % 2) == 0) {
                P loopStar = add(center, scale(e2, radius * 0.86D));
                drawStarGlint(vc, mat, cam, loopStar, 0.070D + 0.025D * li,
                        fireAge * 2.8D + li * 1.3D, loopA * 0.80F, 1.0F, 1.0F, 1.0F);
            }
        }

        // 5) 飞散细白划痕：贴近尾迹向后拖曳的锐利短线，取代旧版粗碎片。
        int shardCount = 34;
        for (int k = 0; k < shardCount; k++) {
            Rng rng = new Rng(seed * 83 + k * 47 + 7);
            double base = 0.06D + 0.88D * rng.next();
            double drift = postAge > 0.0F ? postAge * (0.28D + 0.42D * rng.next()) : 0.0D;
            double spos = Math.max(0.0D, Math.min(1.0D, base - drift));
            double offAng = rng.next() * Math.PI * 2.0D;
            double offR = (0.05D + 0.15D * rng.next())
                    * (0.30D + 0.90D * Math.sqrt(spos)) * (0.65D + Math.min(1.1D, postAge * 1.4D));
            P center = add(lerp(tail, head, spos),
                    add(scale(side, Math.cos(offAng) * offR), scale(up, Math.sin(offAng) * offR)));
            P outDir = norm(add(scale(side, Math.cos(offAng) * 0.45D),
                    scale(up, Math.sin(offAng) * 0.45D)), dir);
            double lenS = 0.18D + 0.34D * rng.next();
            double tw = 0.56D + 0.44D * Math.sin(fireAge * 27.0D + k * 1.7D + seed * 0.23D);
            float sa = (float) (fade * (0.55D + 0.45D * tw) * (0.62D + 0.30D * rng.next()));
            P p0 = add(center, scale(outDir, -lenS * 0.30D));
            P p1 = add(center, add(scale(dir, lenS), scale(outDir, lenS * 0.35D)));
            drawBeam(vc, mat, cam, p0, p1, 0.028D, 0.38F, 0.70F, 1.0F, sa * 0.36F);
            drawBeam(vc, mat, cam, p0, p1, 0.011D, 1.0F, 1.0F, 1.0F, sa * 0.98F);
            if ((k % 3) == 0) {
                drawStarGlint(vc, mat, cam, p1, 0.05D + 0.04D * rng.next(),
                        fireAge * 2.6D + k * 1.1D, sa * 0.72F, 1.0F, 1.0F, 1.0F);
            }
        }


        // 8b) 空间速度线：沿弹道向后滑过的细长锐利白蓝线，强化“贯穿/划破空间”的速度感。
        int speedCount = 12;
        for (int k = 0; k < speedCount; k++) {
            Rng rng = new Rng(seed * 127 + k * 59 + 17);
            double base = 0.08D + 0.84D * rng.next();
            double slide = fireAge * (0.22D + 0.08D * rng.next()) + postAge * 0.30D;
            double sHead = 1.0D - ((1.0D - base + slide) % 1.0D);
            sHead = clamp(sHead, 0.02D, 0.98D);
            double sTail = Math.max(0.0D, sHead - (0.07D + 0.07D * rng.next()));
            double a = rng.next() * Math.PI * 2.0D;
            double rr = 0.10D + 0.30D * rng.next();
            double rr2 = rr * (1.0D + 0.35D * Math.sin(fireAge * 3.0D + k));
            P lat = add(scale(side, Math.cos(a)), scale(up, Math.sin(a) * 0.85D));
            P slTail = add(lerp(tail, head, sTail), scale(lat, rr));
            P slHead = add(lerp(tail, head, sHead), scale(lat, rr2));
            double ends = Math.sin(Math.PI * Math.max(0.0D, Math.min(1.0D, sHead)));
            float sAlpha = (float) (fade * (0.35D + 0.45D * rng.next())
                    * (0.65D + 0.35D * Math.sin(fireAge * 19.0D + k * 1.7D)) * ends);
            if (sAlpha <= 0.01F) {
                continue;
            }
            drawScreenRibbon(vc, mat, cam, slTail, slHead, 0.024D,
                    0.36F, 0.68F, 1.0F, sAlpha * 0.35F, sAlpha * 0.15F);
            drawScreenRibbon(vc, mat, cam, slTail, slHead, 0.009D,
                    1.0F, 1.0F, 1.0F, sAlpha, sAlpha * 0.35F);
        }

        // 6) 弹道星芒节点：6 枚大星 + 10 枚小星，冷蓝外晕 + 白芯双层星芒，构成贯穿星辰的星链。
        int starCount = 16;
        for (int k = 0; k < starCount; k++) {
            Rng rng = new Rng(seed * 67 + k * 43 + 21);
            double base = 0.06D + 0.90D * ((k + 0.5D) / starCount)
                    + (rng.next() - 0.5D) * 0.04D;
            base = clamp(base, 0.04D, 0.97D);
            double drift = postAge > 0.0F ? postAge * (0.16D + 0.20D * rng.next()) : 0.0D;
            double spos = Math.max(0.0D, Math.min(1.0D, base - drift));
            double offAng = rng.next() * Math.PI * 2.0D;
            double off = (0.035D + 0.11D * rng.next())
                    * (0.35D + Math.min(1.0D, postAge * 1.4D));
            P sp = add(lerp(tail, head, spos),
                    add(scale(side, Math.cos(offAng) * off), scale(up, Math.sin(offAng) * off)));
            double tw = 0.50D + 0.50D * Math.sin(fireAge * 23.0D + k * 1.9D + seed * 0.37D);
            float sa = (float) (fade * (0.45D + 0.55D * tw) * (0.58D + 0.34D * rng.next()));
            boolean major = (k % 3) == 0;
            double srad = major ? 0.26D + 0.14D * rng.next() : 0.10D + 0.085D * rng.next();
            double srot = rng.next() * Math.PI * 2.0D + fireAge * (major ? 1.5D : 2.2D);
            drawStarGlint(vc, mat, cam, sp, srad * 2.20D, srot,
                    sa * 0.44F, 0.36F, 0.66F, 1.0F);
            drawStarGlint(vc, mat, cam, sp, srad, srot,
                    sa, 1.0F, 1.0F, 1.0F);
            if (major) {
                drawStarGlint(vc, mat, cam, sp, srad * 3.40D, -srot * 0.6D,
                        sa * 0.18F, 0.50F, 0.76F, 1.0F);
            }
        }

        // 7) 飞行能量脉冲：三枚沿尾迹流动的短亮段 + 白蓝星核，让尾迹有“贯穿星河”的流动感。
        for (int k = 0; k < 3; k++) {
            Rng rng = new Rng(seed * 101 + k * 53 + 31);
            double cyc = (fireAge * (0.36D + 0.09D * k) + k * 0.337D + rng.next() * 0.16D) % 1.0D;
            if (cyc < 0.0D) {
                cyc += 1.0D;
            }
            double sPulse = 0.06D + 0.88D * cyc;
            double pulseHalf = 0.055D + 0.025D * rng.next();
            double pStrength = fade * (0.58D + 0.34D * rng.next());
            int psegs = 8;
            P pPrev = null;
            double pPrevA = 0.0D;
            for (int i = 0; i <= psegs; i++) {
                double f = i / (double) psegs;
                double s = Math.max(0.0D, Math.min(1.0D, sPulse + (f - 0.5D) * 2.0D * pulseHalf));
                P pp = lerp(tail, head, s);
                double edge = Math.sin(Math.PI * f);
                double pa = pStrength * edge;
                if (pPrev != null) {
                    drawScreenRibbon(vc, mat, cam, pPrev, pp, 0.062D * (0.45D + 0.55D * edge),
                            0.38F, 0.70F, 1.0F, (float) (pPrevA * 0.42D), (float) (pa * 0.42D));
                    drawScreenRibbon(vc, mat, cam, pPrev, pp, 0.025D * (0.45D + 0.55D * edge),
                            1.0F, 1.0F, 1.0F, (float) pPrevA, (float) pa);
                }
                pPrev = pp;
                pPrevA = pa;
            }
            P pc = lerp(tail, head, Math.max(0.0D, Math.min(1.0D, sPulse)));
            drawStarGlint(vc, mat, cam, pc, 0.23D + 0.08D * rng.next(),
                    fireAge * 3.4D + k * 1.7D, (float) (fade * 0.88D), 1.0F, 1.0F, 1.0F);
            drawStarGlint(vc, mat, cam, pc, 0.40D, -fireAge * 2.1D + k,
                    (float) (fade * 0.34D), 0.42F, 0.72F, 1.0F);
        }

        // 8) 细小冰蓝星尘：沿尾迹缓慢外散的小十字星。
        int dustCount = 14;
        for (int k = 0; k < dustCount; k++) {
            Rng rng = new Rng(seed * 113 + k * 31 + 11);
            double base = 0.06D + 0.88D * rng.next();
            double drift = postAge > 0.0F ? postAge * (0.24D + 0.34D * rng.next()) : 0.0D;
            double sPos = Math.max(0.0D, Math.min(1.0D, base - drift));
            double a = rng.next() * Math.PI * 2.0D;
            double rr = (0.09D + 0.20D * rng.next())
                    * (0.55D + Math.min(1.0D, postAge * 1.7D));
            P dp = add(lerp(tail, head, sPos),
                    add(scale(side, Math.cos(a) * rr), scale(up, Math.sin(a) * rr)));
            double tw = 0.5D + 0.5D * Math.sin(fireAge * 31.0D + k * 2.3D + seed);
            float da = (float) (fade * (0.30D + 0.60D * tw) * (0.50D + 0.35D * rng.next()));
            drawStarGlint(vc, mat, cam, dp, 0.055D + 0.045D * rng.next(), a + fireAge,
                    da, 0.58F, 0.80F, 1.0F);
        }
    }

    private static void drawBullet(P pos, P dir, VertexConsumer vc, Matrix4f mat, P cam) {
        P right = norm(cross(new P(0, 1, 0), dir), new P(1, 0, 0));
        P up = norm(cross(dir, right), new P(0, 1, 0));
        int sides = 8;
        double[] ts = {0.0D, 0.22D, 0.48D, 0.72D, 0.88D, 1.0D};
        double[] rs = {0.026D, 0.040D, 0.042D, 0.040D, 0.030D, 0.0D};
        double[] ax = {-0.16D, -0.07D, 0.02D, 0.10D, 0.16D, 0.22D};
        P light = norm(new P(-0.35D, 0.75D, -0.55D), new P(0, 1, 0));
        for (int k = 0; k < sides; k++) {
            double a0 = 2.0D * Math.PI * k / sides;
            double a1 = 2.0D * Math.PI * (k + 1) / sides;
            for (int s = 0; s < ts.length - 1; s++) {
                P n0 = add(scale(right, Math.cos(a0)), scale(up, Math.sin(a0)));
                P n1 = add(scale(right, Math.cos(a1)), scale(up, Math.sin(a1)));
                P p00 = bulletPoint(pos, dir, right, up, ax[s], rs[s], n0);
                P p10 = bulletPoint(pos, dir, right, up, ax[s], rs[s], n1);
                P p01 = bulletPoint(pos, dir, right, up, ax[s + 1], rs[s + 1], n0);
                P p11 = bulletPoint(pos, dir, right, up, ax[s + 1], rs[s + 1], n1);
                P nm = norm(add(n0, n1), new P(0, 0, 1));
                double ndl = Math.max(0.0D, dot(nm, light));
                float shade = (float) (0.72D + 0.28D * ndl);
                float r = 0.97F * shade;
                float g = 0.985F * shade;
                float b = 1.0F * shade;
                if (nm.y < -0.15D) {
                    r *= 0.82F;
                    g *= 0.88F;
                    b *= 0.95F;
                }
                emitColor(vc, mat, p00, r, g, b, 1.0F);
                emitColor(vc, mat, p10, r, g, b, 1.0F);
                emitColor(vc, mat, p11, r, g, b, 1.0F);
                emitColor(vc, mat, p01, r, g, b, 1.0F);
                // second winding so it reads from either side without cull dependence
                emitColor(vc, mat, p01, r, g, b, 1.0F);
                emitColor(vc, mat, p11, r, g, b, 1.0F);
                emitColor(vc, mat, p10, r, g, b, 1.0F);
                emitColor(vc, mat, p00, r, g, b, 1.0F);
            }
        }
    }

    private static P bulletPoint(P pos, P dir, P right, P up, double along, double radius, P n) {
        return add(add(pos, scale(dir, along)),
                add(scale(right, n.x * radius), scale(up, n.y * radius)));
    }

    // ------------------------------------------------------------------ 3D lotus

    private static final double[][] RINGS = {
            // count, bias, closedTilt, openTilt, closedCurl, openCurl, L, W, baseR, baseY, cup, alpha, yawOff, blueTint
            {8, 0.00, 9.0, 84.0, -6.0, 18.0, 0.98, 0.47, 0.040, 0.015, 0.66, 0.55, 0.00, 0.19},
            {7, 0.045, 6.0, 64.0, -8.0, 8.0, 0.88, 0.41, 0.036, 0.042, 0.74, 0.58, 0.24, 0.23},
            {6, 0.11, 2.0, 44.0, -9.0, -4.0, 0.75, 0.34, 0.032, 0.070, 0.82, 0.61, 0.53, 0.27},
            {5, 0.19, -2.0, 24.0, -10.0, -12.0, 0.57, 0.27, 0.026, 0.098, 0.88, 0.64, 0.82, 0.31},
            {4, 0.27, -6.0, 8.0, -10.0, -16.0, 0.39, 0.19, 0.021, 0.122, 0.94, 0.68, 1.10, 0.35},
    };

    private static void drawImpactBurst(P center, int seed, P shotDir, VertexConsumer vc,
                                        Matrix4f mat, P cam, float age) {
        if (age < 0.0F || age > RAY_TIME) {
            return;
        }
        float starLife = 0.55F;
        if (age < starLife) {
            double su = age / (double) starLife;
            double sr = 0.95D * (1.0D - 0.42D * su);
            float sa = (float) (1.0D - smooth01((float) ((su - 0.45D) / 0.55D)));
            drawStarGlint(vc, mat, cam, center, sr, 0.25D + seed * 0.17D + age * 1.8D,
                    sa, 1.0F, 1.0F, 1.0F);
        }
        Rng rng = new Rng(seed * 37 + 11);
        // 两道 3D 扩散冲击环：一道垂直于弹道，一道倾斜，保证不同视角都能看到扩散波。
        drawShockRing(center, norm(shotDir, new P(0.0D, 0.0D, 1.0D)), 0.0F, 0.95F,
                2.20D, 0.085D, vc, mat, cam, age, 1.0F);
        P tiltNormal = norm(new P(0.45D + 0.45D * rng.next(), 0.75D,
                -0.30D + 0.60D * rng.next()), new P(0.0D, 1.0D, 0.0D));
        drawShockRing(center, tiltNormal, 0.05F, 1.10F, 1.55D, 0.060D,
                vc, mat, cam, age, 0.85F);
        P tiltNormal2 = norm(new P(-0.35D + 0.70D * rng.next(), -0.40D,
                0.45D + 0.50D * rng.next()), new P(1.0D, 0.0D, 0.0D));
        drawShockRing(center, tiltNormal2, 0.10F, 1.25F, 1.85D, 0.050D,
                vc, mat, cam, age, 0.72F);

        // 32 道白芯淡蓝晕的放射光束，像烟花一样从命中点向球面炸开。
        int rays = 32;
        for (int k = 0; k < rays; k++) {
            Rng rr = new Rng(seed * 131 + k * 17 + 5);
            double z = 1.0D - 2.0D * ((k + 0.5D) / rays) + (rr.next() - 0.5D) * 0.12D;
            z = clamp(z, -1.0D, 1.0D);
            double phi = k * 2.399963229728653D + rr.next() * 0.36D;
            double rxy = Math.sqrt(Math.max(0.0D, 1.0D - z * z));
            P dir = norm(new P(Math.cos(phi) * rxy, z, Math.sin(phi) * rxy),
                    new P(0.0D, 1.0D, 0.0D));
            boolean major = (k % 3) == 0;
            double delay = rr.next() * 0.045D;
            double life = major ? 0.95D + 0.30D * rr.next() : 0.62D + 0.30D * rr.next();
            double maxLen = major ? 2.00D + 1.30D * rr.next() : 0.95D + 0.95D * rr.next();
            double rAge = age - delay;
            if (rAge < 0.0D || rAge > life) {
                continue;
            }
            double u = rAge / life;
            double easeOut = 1.0D - Math.pow(1.0D - u, 3.0D);
            double headDist = 0.12D + maxLen * easeOut;
            double tailLen = (major ? 0.95D : 0.52D) * (0.30D + 0.70D * easeOut);
            double tailDist = Math.max(0.0D, headDist - tailLen);
            double sag = 0.26D * u * u;
            P d = add(dir, new P(0.0D, -sag, 0.0D));
            P head = add(center, scale(d, headDist));
            P tail = add(center, scale(d, tailDist));
            float fadeIn = smooth01((float) (rAge / 0.025D));
            float fadeOut = 1.0F - smooth01((float) ((u - 0.62D) / 0.38D));
            float alpha = fadeIn * fadeOut;
            if (alpha <= 0.01F) {
                continue;
            }
            float w = (float) ((major ? 0.054D : 0.038D) * (1.0D - 0.35D * u));
            drawScreenRibbon(vc, mat, cam, tail, head, w, 0.58F, 0.82F, 1.0F,
                    alpha * 0.22F, alpha * 0.34F);
            drawScreenRibbon(vc, mat, cam, tail, head, w * 0.36F, 1.0F, 1.0F, 1.0F,
                    alpha * 0.62F, alpha * 0.96F);
        }

        // R1927：错峰升起的白蓝光柱，补足落点层次；R1928 扩为 8 道并加高加粗、延长余韵。
        int pillars = 8;
        for (int k = 0; k < pillars; k++) {
            Rng pr = new Rng(seed * 151 + k * 59 + 9);
            double pAng = pr.next() * Math.PI * 2.0D;
            double pRad = 0.30D + 0.85D * pr.next();
            double pDelay = 0.03D + 0.07D * pr.next();
            double pLife = 0.95D + 0.40D * pr.next();
            double pAge = age - pDelay;
            if (pAge < 0.0D || pAge > pLife) {
                continue;
            }
            double pu = pAge / pLife;
            double ease = 1.0D - Math.pow(1.0D - pu, 2.0D);
            double height = (0.72D + 1.58D * pr.next()) * (0.25D + 0.75D * ease);
            P base = add(center, new P(Math.cos(pAng) * pRad, -0.18D, Math.sin(pAng) * pRad));
            P top = add(base, new P(0.0D, height, 0.0D));
            float pa = (float) (smooth01((float) (pAge / 0.06D))
                    * (1.0D - (double) smooth01((float) ((pu - 0.46D) / 0.54D))));
            if (pa <= 0.01F) {
                continue;
            }
            double taper = 1.0D - 0.42D * pu;
            drawBeam(vc, mat, cam, base, top, 0.095D * taper, 0.52F, 0.80F, 1.0F, pa * 0.30F);
            drawBeam(vc, mat, cam, base, top, 0.034D * taper, 0.95F, 0.99F, 1.0F, pa * 0.74F);
            drawStarGlint(vc, mat, cam, top, 0.14D + 0.08D * (1.0D - pu), pAge * 5.0D + k,
                    pa * 0.75F, 1.0F, 1.0F, 1.0F);
        }
    }

    private static void drawShockRing(P center, P normal, float delay, float life,
                                      double maxRadius, double width,
                                      VertexConsumer vc, Matrix4f mat, P cam,
                                      float age, float strength) {
        float rAge = age - delay;
        if (rAge < 0.0F || rAge > life) {
            return;
        }
        double u = rAge / (double) life;
        double ease = 1.0D - Math.pow(1.0D - u, 2.4D);
        double radius = 0.18D + maxRadius * ease;
        float alpha = strength * (1.0F - smooth01((float) ((u - 0.32D) / 0.68D)));
        if (alpha <= 0.01F) {
            return;
        }
        P uAxis = norm(cross(normal, new P(0.0D, 1.0D, 0.0D)), new P(1.0D, 0.0D, 0.0D));
        P vAxis = norm(cross(normal, uAxis), new P(0.0D, 0.0D, 1.0D));
        int segs = 36;
        P prev = null;
        double wScale = 1.0D - 0.45D * u;
        for (int i = 0; i <= segs; i++) {
            double ang = 2.0D * Math.PI * i / segs;
            P pt = add(center, add(scale(uAxis, Math.cos(ang) * radius),
                    scale(vAxis, Math.sin(ang) * radius)));
            if (prev != null) {
                drawScreenRibbon(vc, mat, cam, prev, pt, width * wScale,
                        0.58F, 0.82F, 1.0F, alpha * 0.30F, alpha * 0.30F);
                drawScreenRibbon(vc, mat, cam, prev, pt, width * 0.36D * wScale,
                        1.0F, 1.0F, 1.0F, alpha * 0.88F, alpha * 0.88F);
            }
            prev = pt;
        }
    }

    private static void drawLotusCluster(P center, int seed, P shotDir, VertexConsumer vc,
                                          Matrix4f mat, P cam, float age) {
        // R1931：每朵白莲拉开中心间距并错开高度/倾斜/大小，避免叠在一起糊成一片；
        // 盛开更慢更分明（主花先开，其余依次舒展）。
        // R1934：每枪白莲数量由 3~5 改为 1~3 朵；仍按主花→副花错开绽放。
        // R1938：基础尺寸 ×1.25（LOTUS_SCALE 0.70→0.875），单花大小区间/高度差/倾斜/延迟拉开，
        // 花心间距进一步扩大，形成错落有致的花簇。
        Rng rng = new Rng(seed * 97 + 13);
        int variants = 1 + (int) Math.floor(rng.next() * 3.0D);
        P baseCenter = add(center, new P(0.0D, -0.52D, 0.0D));
        double baseAng = rng.next() * Math.PI * 2.0D;
        for (int v = 0; v < variants; v++) {
            float delay = v == 0 ? 0.0F
                    : 0.24F + (v - 1) * 0.22F + (float) rng.next() * 0.10F;
            float localAge = age - delay;
            if (localAge < 0.0F) {
                continue;
            }
            float size;
            if (v == 0) {
                size = 1.02F + 0.28F * (float) rng.next();
            } else if (v == 1) {
                size = 0.50F + 0.30F * (float) rng.next();
            } else if (v == 2) {
                size = 0.72F + 0.34F * (float) rng.next();
            } else if (v == 3) {
                size = 0.46F + 0.30F * (float) rng.next();
            } else {
                size = 0.66F + 0.30F * (float) rng.next();
            }
            double ang = baseAng + v * 2.399963229728653D + (rng.next() - 0.5D) * 0.56D;
            double offR = v == 0 ? 0.04D + 0.06D * rng.next()
                    : (0.78D + 0.80D * rng.next()) * (0.95D + 0.35D * size);
            double offY = -0.04D * size + (rng.next() - 0.5D) * 0.70D * size;
            P offset = new P(Math.cos(ang) * offR, offY, Math.sin(ang) * offR);
            double yaw = rng.next() * Math.PI * 2.0D;
            double tiltX = (rng.next() - 0.5D) * 1.90D;
            double tiltZ = (rng.next() - 0.5D) * 1.90D;
            double emerge = 0.16D + 0.84D * smooth01(localAge / (LOTUS_BLOOM * 0.92F));
            P pos = add(baseCenter, scale(offset, emerge));
            drawSingleLotus(pos, seed * 131 + v * 977 + 3,
                    vc, mat, cam, localAge, size, yaw, tiltX, tiltZ, v);
        }
    }

    private static void drawSingleLotus(P center, int seed, VertexConsumer vc, Matrix4f mat,
                                        P cam, float age, float sizeScale,
                                        double yaw, double tiltX, double tiltZ, int variant) {
        float total = LOTUS_BLOOM + LOTUS_HOLD + LOTUS_FADE;
        if (age < 0.0F || age >= total) {
            return;
        }
        float fade = age <= LOTUS_BLOOM + LOTUS_HOLD ? 1.0F
                : 1.0F - smooth01((age - LOTUS_BLOOM - LOTUS_HOLD) / LOTUS_FADE);
        float appear = smooth01(age / 0.16F);
        float open = smooth01(age / LOTUS_BLOOM);
        if (fade * appear <= 0.01F) {
            return;
        }
        float grow = 0.06F + 0.94F * smooth01(age / (LOTUS_BLOOM * 0.86F));
        float lotusScale = LOTUS_SCALE * sizeScale * grow;
        float globalAlpha = fade * appear;
        List<Petal> petals = new ArrayList<>(30);
        P light = norm(new P(-0.46D, 0.82D, 0.79D), new P(0, 1, 0));
        int petalId = 0;
        int ringCount = (variant == 1 || variant == 3) ? 4 : RINGS.length;
        for (int ri = 0; ri < ringCount; ri++) {
            double[] ring = RINGS[ri];
            Rng ringRng = new Rng(seed * 59 + ri * 193 + 11);
            int count = Math.max(4, (int) Math.round(ring[0] + ringRng.next() * 2.4D - 1.2D));
            if (variant == 3) {
                count = Math.max(4, count - 1);
            } else if (variant == 2) {
                count += 1;
            }
            double bias = ring[1];
            double closedTilt = ring[2];
            double openTilt = ring[3] * (variant == 1 ? 0.78D : (variant == 2 ? 1.08D : (variant == 3 ? 0.90D : 1.0D)));
            double closedCurl = ring[4];
            double openCurl = ring[5] * (variant == 1 ? 0.82D : (variant == 2 ? 1.10D : (variant == 3 ? 0.92D : 1.0D)));
            double lmax = ring[6] * (0.90D + 0.20D * ringRng.next());
            double wmax = ring[7] * (0.88D + 0.22D * ringRng.next())
                    * (variant == 1 ? 0.88D : (variant == 2 ? 1.10D : (variant == 3 ? 0.80D : 1.0D)));
            double baseR = ring[8];
            double baseY = ring[9];
            double cupBase = ring[10];
            double ringAlpha = ring[11] * (0.86D + 0.10D * ringRng.next());
            double yawOff = ring[12] + ringRng.next() * 0.5D;
            double blueTint = ring[13] * (variant == 2 ? 1.12D : (variant == 1 ? 1.20D : (variant == 3 ? 1.05D : 1.0D)));
            double opening = smooth01((open - bias) / Math.max(0.28D, 0.82D - bias * 0.45D));
            for (int k = 0; k < count; k++) {
                int sid = seed * 131 + petalId * 17 + 7;
                Rng rng = new Rng(sid);
                double theta = yawOff + 2.0D * Math.PI * k / count + (rng.next() - 0.5D) * 0.16D;
                double tilt = closedTilt + (openTilt - closedTilt) * opening
                        + (rng.next() - 0.5D) * 8.0D;
                double curl = closedCurl + (openCurl - closedCurl) * opening
                        + (rng.next() - 0.5D) * 5.0D;
                double growPetal = 0.48D + 0.52D * smooth01(opening);
                double L = lmax * growPetal * (0.94D + 0.12D * rng.next());
                double W = wmax * (0.84D + 0.18D * opening) * (0.92D + 0.16D * rng.next());
                double cup = cupBase * (1.14D - 0.26D * opening) * (0.92D + 0.16D * rng.next());
                double petBright = 0.96D + 0.08D * rng.next();
                double petBlue = blueTint * (0.88D + 0.24D * rng.next());
                double br = baseR * (0.50D + 0.50D * opening);
                P radial = new P(Math.cos(theta), 0.0D, Math.sin(theta));
                P lateral = new P(-Math.sin(theta), 0.0D, Math.cos(theta));
                P up = new P(0.0D, 1.0D, 0.0D);
                P base = add(scale(radial, br), scale(up, baseY));
                int nu = 9;
                int nv = 5;
                double[] cx = new double[nu];
                double[] cy = new double[nu];
                double[] cz = new double[nu];
                cx[0] = base.x; cy[0] = base.y; cz[0] = base.z;
                for (int i = 1; i < nu; i++) {
                    double s = (i - 1.0D) / (nu - 1.0D);
                    double a = Math.toRadians(tilt + curl * Math.pow(s, 1.35D));
                    P d = add(scale(radial, Math.sin(a)), scale(up, Math.cos(a)));
                    cx[i] = cx[i - 1] + d.x * (L / (nu - 1));
                    cy[i] = cy[i - 1] + d.y * (L / (nu - 1));
                    cz[i] = cz[i - 1] + d.z * (L / (nu - 1));
                }
                float[][] xyz = new float[nu * nv][3];
                float[][] rgba = new float[nu * nv][4];
                P tx = new P(cx[nu - 1] - cx[0], cy[nu - 1] - cy[0], cz[nu - 1] - cz[0]);
                P pn = norm(cross(lateral, tx), up);
                P viewDir = norm(sub(cam, center), new P(0, 0, 1));
                boolean back = dot(pn, viewDir) < 0.0D;
                P nf = back ? scale(pn, -1.0D) : pn;
                double ndotl = Math.abs(dot(nf, light));
                double diff = 0.56D + 0.44D * ndotl;
                double ndotv = Math.abs(dot(pn, viewDir));
                double fres = Math.pow(1.0D - ndotv, 2.0D);
                for (int i = 0; i < nu; i++) {
                    double s = i / (double) (nu - 1);
                    double wprof = Math.sin(Math.PI * Math.pow(s, 0.82D));
                    wprof = Math.pow(Math.max(0.0D, wprof), 0.58D);
                    wprof *= 0.62D + 0.38D * smoothstep(0.0D, 0.30D, s);
                    if (i == 0 || i == nu - 1) {
                        wprof = 0.0D;
                    }
                    double wid = W * wprof;
                    P cen = new P(cx[i], cy[i], cz[i]);
                    double latOff = 0.06D * W * Math.sin(s * Math.PI) * (rng.next() - 0.5D);
                    for (int j = 0; j < nv; j++) {
                        double tLoc = -1.0D + 2.0D * j / (nv - 1.0D);
                        double edgeLift = cup * tLoc * tLoc * wid * 0.72D;
                        P pp = add(add(cen, scale(lateral, tLoc * wid + latOff)), scale(pn, edgeLift));
                        P wp = add(center, scale(orientLotus(pp, yaw, tiltX, tiltZ), lotusScale));
                        int idx = i * nv + j;
                        xyz[idx][0] = (float) wp.x;
                        xyz[idx][1] = (float) wp.y;
                        xyz[idx][2] = (float) wp.z;
                        // R1927：保留当前花瓣几何/时序，仅降低不透明度；花体纯白，
                        // 蓝色只从花瓣侧缘与尖端向花心方向做淡渐变。
                        // R1929：花体改为纯白(1,1,1)，蓝色收紧到花瓣最外缘，避免花体泛灰/泛蓝。
                        // R1930：亮白花体（纯白 1,1,1 + 受光透明度塑形 + 白色花心柔光），蓝边只留最外缘一圈。
                        double bright = 1.000D;
                        double edgeLat = smoothstep(0.74D, 1.0D, Math.abs(tLoc));
                        double edgeTip = smoothstep(0.84D, 1.0D, s);
                        double blueAmt = Math.min(0.78D, 0.72D * edgeLat + 0.60D * edgeTip);
                        blueAmt *= 0.88D + 0.24D * clamp(blueTint / 0.35D, 0.0D, 1.0D);
                        blueAmt = Math.min(0.80D, blueAmt);
                        double whiteR = 1.000D * bright;
                        double whiteG = 1.000D * bright;
                        double whiteB = 1.000D * bright;
                        double blueR = 0.340D;
                        double blueG = 0.660D;
                        double blueB = 1.000D;
                        double cr = whiteR * (1.0D - blueAmt) + blueR * blueAmt;
                        double cg = whiteG * (1.0D - blueAmt) + blueG * blueAmt;
                        double cb = whiteB * (1.0D - blueAmt) + blueB * blueAmt;
                        double edge = Math.max(edgeLat, edgeTip);
                        // R1934：花瓣改为近乎实心（不透明度 0.97~1.0），仅在出现/枯萎阶段整体淡入淡出。
                        double ringOpacity = 0.975D + 0.025D
                                * clamp((ringAlpha - 0.47D) / 0.28D, 0.0D, 1.0D);
                        double lit = 0.985D + 0.015D * diff;
                        double a = ringOpacity * (1.0D - 0.015D * s)
                                * (0.982D + 0.018D * (1.0D - Math.abs(tLoc)));
                        a = a * (1.0D - 0.018D * edge) + 0.018D * edge;
                        a = Math.min(1.0D, a * (back ? 0.975D : 1.0D)
                                * (1.0D + 0.015D * fres) * lit);
                        a *= globalAlpha;
                        rgba[idx][0] = (float) Math.max(0.0D, Math.min(1.0D, cr));
                        rgba[idx][1] = (float) Math.max(0.0D, Math.min(1.0D, cg));
                        rgba[idx][2] = (float) Math.max(0.0D, Math.min(1.0D, cb));
                        rgba[idx][3] = (float) Math.max(0.0D, Math.min(1.0D, a));
                    }
                }
                double d2 = lenSq(sub(center, cam));
                petals.add(new Petal(xyz, rgba, d2));
                petalId++;
            }
        }
        petals.sort((a, b) -> Double.compare(b.dist, a.dist));
        int nu = 9;
        int nv = 5;
        for (Petal petal : petals) {
            for (int i = 0; i < nu - 1; i++) {
                for (int j = 0; j < nv - 1; j++) {
                    int a = i * nv + j;
                    int b = (i + 1) * nv + j;
                    int c = (i + 1) * nv + j + 1;
                    int d = i * nv + j + 1;
                    emitColor4(vc, mat, petal, a, b, c, d);
                }
            }
        }
        // R1930：花心亮白柔光，强化“亮白色、纯洁无瑕”的发光观感。
        double glow = globalAlpha * (0.55D + 0.45D * open);
        if (glow > 0.01D) {
            drawStarGlint(vc, mat, cam, center, 0.26D * sizeScale * (0.55D + 0.45D * open),
                    0.6D + seed * 0.13D, (float) (0.62D * glow), 1.0F, 1.0F, 1.0F);
        }
    }

    private static P orientLotus(P v, double yaw, double tiltX, double tiltZ) {
        double cy = Math.cos(yaw), sy = Math.sin(yaw);
        double x = v.x * cy + v.z * sy;
        double z = -v.x * sy + v.z * cy;
        double y = v.y;
        double cx = Math.cos(tiltX), sx = Math.sin(tiltX);
        double y2 = y * cx - z * sx;
        double z2 = y * sx + z * cx;
        double cz = Math.cos(tiltZ), sz = Math.sin(tiltZ);
        return new P(x * cz - y2 * sz, x * sz + y2 * cz, z2);
    }

    private static void emitColor4(VertexConsumer vc, Matrix4f mat, Petal p, int a, int b, int c, int d) {
        emitColorRGBA(vc, mat, p.xyz[a][0], p.xyz[a][1], p.xyz[a][2], p.rgba[a][0], p.rgba[a][1], p.rgba[a][2], p.rgba[a][3]);
        emitColorRGBA(vc, mat, p.xyz[b][0], p.xyz[b][1], p.xyz[b][2], p.rgba[b][0], p.rgba[b][1], p.rgba[b][2], p.rgba[b][3]);
        emitColorRGBA(vc, mat, p.xyz[c][0], p.xyz[c][1], p.xyz[c][2], p.rgba[c][0], p.rgba[c][1], p.rgba[c][2], p.rgba[c][3]);
        emitColorRGBA(vc, mat, p.xyz[d][0], p.xyz[d][1], p.xyz[d][2], p.rgba[d][0], p.rgba[d][1], p.rgba[d][2], p.rgba[d][3]);
    }

    /** R1931：镜片破碎范围外扩——碎片从白莲外侧环带迸出，扩散到 3~6 格的最外层，与白莲/命中特效拉开层次。 */
    private static void drawImpactGlassShards(P center, int seed, P shotDir, VertexConsumer vc,
                                              Matrix4f mat, P cam, float age) {
        if (age < 0.0F || age >= GLASS_LIFE) {
            return;
        }
        P up = new P(0.0D, 1.0D, 0.0D);
        // 裂纹闪光：命中瞬间从中心迸出的短促白蓝裂纹与星芒，强化“镜片碎裂”读感。
        float crack = 1.0F - smooth01(age / 0.26F);
        if (crack > 0.01F) {
            drawStarGlint(vc, mat, cam, center, 0.42D + 0.55D * age, 0.4D + seed * 0.17D,
                    crack * 0.95F, 1.0F, 1.0F, 1.0F);
            for (int k = 0; k < 10; k++) {
                Rng cr = new Rng(seed * 199 + k * 71 + 17);
                double a = cr.next() * Math.PI * 2.0D;
                double tilt = (cr.next() - 0.5D) * 1.4D;
                double len = (0.55D + 0.75D * cr.next()) * (0.25D + 0.75D * smooth01(age / 0.08F));
                P dir = norm(new P(Math.cos(a), Math.sin(a) * Math.sin(tilt),
                        Math.sin(a) * Math.cos(tilt)), up);
                P c0 = new P(center.x + Math.cos(a) * 0.10D, center.y - 0.36D,
                        center.z + Math.sin(a) * 0.10D);
                P c1 = add(c0, scale(dir, len));
                drawBeam(vc, mat, cam, c0, c1, 0.020D, 0.58F, 0.82F, 1.0F, crack * 0.42F);
                drawBeam(vc, mat, cam, c0, c1, 0.008D, 1.0F, 1.0F, 1.0F, crack * 0.95F);
            }
        }
        float fadeStart = GLASS_LIFE - GLASS_FADE;
        float fade = age <= fadeStart ? 1.0F : 1.0F - smooth01((age - fadeStart) / GLASS_FADE);
        if (fade <= 0.01F) {
            return;
        }
        int total = 54;
        for (int k = 0; k < total; k++) {
            Rng rng = new Rng(seed * 211 + k * 67 + 13);
            boolean baseChip = k >= 34; // 34 枚外层环绕镜片 + 20 枚底部外圈碎镜
            double ang = rng.next() * Math.PI * 2.0D;
            double spawnRad;
            double spawnY;
            double size;
            double speed;
            double drag;
            double rise;
            if (!baseChip) {
                spawnRad = 1.45D + 0.85D * rng.next();
                spawnY = -0.42D + 0.85D * rng.next();
                size = 0.17D + 0.19D * rng.next();
                speed = 4.4D + 3.0D * rng.next();
                drag = 1.7D + 0.6D * rng.next();
                rise = 0.10D + 0.24D * rng.next();
            } else {
                spawnRad = 1.35D + 0.75D * rng.next();
                spawnY = -0.72D + 0.30D * rng.next();
                size = 0.10D + 0.12D * rng.next();
                speed = 2.6D + 2.4D * rng.next();
                drag = 1.9D + 0.7D * rng.next();
                rise = 0.04D + 0.12D * rng.next();
            }
            double delay = 0.03D * rng.next();
            double cAge = age - (float) delay;
            if (cAge < 0.0D) {
                continue;
            }
            double uTime = cAge;
            double travel = (speed / drag) * (1.0D - Math.exp(-drag * uTime));
            double outAng = ang + (rng.next() - 0.5D) * 0.5D;
            double dirY = (rng.next() - 0.5D) * 0.22D;
            double drop = (baseChip ? 0.16D : 0.06D) * uTime * uTime;
            P spawn = new P(center.x + Math.cos(ang) * spawnRad,
                    center.y + spawnY, center.z + Math.sin(ang) * spawnRad);
            P dir = norm(new P(Math.cos(outAng), dirY + rise * 0.25D, Math.sin(outAng)), up);
            P p = new P(spawn.x + dir.x * travel, spawn.y + dir.y * travel + 0.10D * uTime - drop,
                    spawn.z + dir.z * travel);
            double appear = smooth01(cAge / 0.055D);
            if (appear <= 0.01D) {
                continue;
            }
            // 碎片朝向：绕随机轴翻飞，初段快、后段减速。
            P spinAxis = norm(new P(rng.next() - 0.5D, rng.next() - 0.5D, rng.next() - 0.5D), up);
            double spinSpeed = 2.6D + 5.6D * rng.next();
            double spin = rng.next() * Math.PI * 2.0D
                    + spinSpeed * (1.0D - Math.exp(-1.6D * uTime)) / 1.6D * 2.2D;
            P hint = norm(cross(spinAxis, new P(rng.next() - 0.5D, 1.0D, rng.next() - 0.5D)),
                    new P(1.0D, 0.0D, 0.0D));
            P e2 = norm(cross(spinAxis, hint), new P(0.0D, 0.0D, 1.0D));
            double cs = Math.cos(spin);
            double sn = Math.sin(spin);
            P u = add(add(scale(hint, cs), scale(cross(spinAxis, hint), sn)),
                    scale(spinAxis, dot(spinAxis, hint) * (1.0D - cs)));
            P w = add(add(scale(e2, cs), scale(cross(spinAxis, e2), sn)),
                    scale(spinAxis, dot(spinAxis, e2) * (1.0D - cs)));
            P nrm = norm(cross(u, w), spinAxis);
            double sc = size * appear * (0.80D + 0.35D * Math.min(1.0D, cAge / 0.18D));
            double alpha = fade * (baseChip ? 0.78D : 0.88D);
            // 锐利玻璃片轮廓：三角或四角不规则镜片；尖端更白，另一侧半透明冰蓝。
            boolean tri = rng.next() < 0.45D;
            double jag = 0.75D + 0.5D * rng.next();
            P[] corners;
            if (tri) {
                corners = new P[] {
                        add(p, add(scale(u, -0.58D * sc), scale(w, -0.34D * sc))),
                        add(p, add(scale(u, 0.62D * sc), scale(w, -0.10D * sc))),
                        add(p, add(scale(u, 0.04D * sc), scale(w, 0.64D * jag * sc))),
                        add(p, add(scale(u, 0.04D * sc), scale(w, 0.64D * jag * sc)))
                };
            } else {
                corners = new P[] {
                        add(p, add(scale(u, -0.56D * sc), scale(w, -0.36D * sc))),
                        add(p, add(scale(u, 0.55D * sc), scale(w, -0.48D * sc))),
                        add(p, add(scale(u, 0.64D * sc), scale(w, 0.22D * sc))),
                        add(p, add(scale(u, -0.22D * sc), scale(w, 0.52D * jag * sc)))
                };
            }
            float aWhite = (float) Math.min(0.96D, alpha);
            float aBlue = (float) Math.min(0.62D, alpha * 0.55D);
            emitColor(vc, mat, corners[0], 0.62F, 0.82F, 1.0F, aBlue);
            emitColor(vc, mat, corners[1], 1.0F, 1.0F, 1.0F, aWhite);
            emitColor(vc, mat, corners[2], 0.94F, 0.98F, 1.0F, aWhite * 0.90F);
            emitColor(vc, mat, corners[3], 0.58F, 0.78F, 1.0F, aBlue);
            // 镜面高光三角面（略亮白），强化反光玻璃质感。
            P hi = add(p, scale(nrm, 0.004D));
            emitColor(vc, mat, corners[1], 1.0F, 1.0F, 1.0F, aWhite * 0.85F);
            emitColor(vc, mat, corners[2], 1.0F, 1.0F, 1.0F, aWhite * 0.85F);
            emitColor(vc, mat, hi, 0.86F, 0.94F, 1.0F, (float) (alpha * 0.30D));
            emitColor(vc, mat, hi, 0.86F, 0.94F, 1.0F, (float) (alpha * 0.30D));
            // 锐利亮边 + 少量星芒，模拟镜片边缘反光。
            drawBeam(vc, mat, cam, corners[1], corners[2],
                    Math.max(0.005D, 0.014D * sc / 0.18D), 0.92F, 0.97F, 1.0F,
                    (float) (alpha * 0.85D));
            if ((k % 4) == 0) {
                double tw = 0.55D + 0.45D * Math.sin(cAge * 11.0D + k * 1.3D);
                drawStarGlint(vc, mat, cam, corners[1], 0.05D + 0.06D * sc / 0.20D,
                        cAge * 2.6D + k, (float) (alpha * 0.80D * tw), 1.0F, 1.0F, 1.0F);
            }
        }
    }

    // ------------------------------------------------------------------ sprite pass

    private static void drawSprites(Effect fx, ClientLevel level, VertexConsumer vc,
                                    PoseStack poseStack, Matrix4f mat, P cam, long now) {
        double t = (now - fx.startMs) / 1000.0D;
        if (t < FIRE_DELAY) {
            return;
        }
        // R1930：弹道用开火瞬间快照；枪口焰逐帧跟随枪身，飞行中开火也能在枪口看到。
        AnchorWorld fire = shotAnchor(fx, level, cam, now);
        AnchorWorld gun = liveAnchor(fx.entityId, level, cam, now);
        if (gun == null) {
            gun = fire;
        }
        double fireAge = t - FIRE_DELAY;

        // R1930：取消红外/红镜片闪光，仅保留枪口白蓝焰光与冲击环。
        // Muzzle burst + shock ring.
        if (fireAge >= 0.0D && fireAge < MUZZLE_TIME) {
            double phase = fireAge / MUZZLE_TIME;
            int frame = Math.min(6, (int) (phase * 6.999D));
            double fa = phase < 0.70D ? 1.0D : Math.max(0.0D, 1.0D - (phase - 0.70D) / 0.16D);
            double sa = phase < 0.64D ? 0.98D : Math.max(0.0D, 0.98D * (1.0D - (phase - 0.64D) / 0.22D));
            double[] uvB = cell(frame, 0);
            drawMuzzleBurst(vc, poseStack, mat, cam, gun.muzzle, gun.fwd,
                    uvB[0], uvB[1], uvB[2], uvB[3], 0.64D + 0.86D * phase, (float) fa);
            double[] uvS = cell(frame, 1);
            drawBillboard(vc, poseStack, mat, cam, gun.muzzle, 0.50D + 1.02D * phase,
                    uvS[0], uvS[1], uvS[2], uvS[3], 1.0F, 1.0F, 1.0F, (float) sa);
            if (phase > 0.10D) {
                double p2 = Math.max(0.0D, Math.min(1.0D, (phase - 0.10D) / 0.90D));
                int f2 = Math.min(6, (int) (p2 * 6.999D));
                double[] uvS2 = cell(f2, 1);
                drawBillboard(vc, poseStack, mat, cam, gun.muzzle, 0.42D + 0.98D * p2,
                        uvS2[0], uvS2[1], uvS2[2], uvS2[3],
                        0.84F, 0.95F, 1.0F, (float) (sa * 0.62D));
            }
            double[] uvGlow = cell(7, 1);
            drawBillboard(vc, poseStack, mat, cam, gun.muzzle, 0.38D + 0.60D * phase,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3], 1.0F, 1.0F, 1.0F,
                    (float) (fa * 0.95D));
            double[] uvStar = cell(7, 0);
            drawBillboard(vc, poseStack, mat, cam, gun.muzzle, 0.34D + 0.52D * phase,
                    uvStar[0], uvStar[1], uvStar[2], uvStar[3], 1.0F, 1.0F, 1.0F,
                    (float) (fa * 0.90D));
        }

        int count = fx.impacts.length / 3;
        for (int i = 0; i < count; i++) {
            P impact = new P(fx.impacts[i * 3], fx.impacts[i * 3 + 1], fx.impacts[i * 3 + 2]);
            double dist = len(sub(impact, fire.muzzle));
            double travel = travelTime(dist);
            double impactAge = fireAge - travel;
            if (fireAge < travel) {
                double u = Math.max(0.0D, Math.min(1.0D, fireAge / travel));
                P pos = lerp(fire.muzzle, impact, u);
                double[] uvGlow = cell(7, 1);
                drawBillboard(vc, poseStack, mat, cam, pos, 0.24D,
                        uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3], 1.0F, 1.0F, 1.0F, 0.78F);
                double[] uvCore = cell(7, 0);
                drawBillboard(vc, poseStack, mat, cam, pos, 0.11D,
                        uvCore[0], uvCore[1], uvCore[2], uvCore[3], 1.0F, 1.0F, 1.0F, 0.98F);
            }
            if (impactAge >= 0.0D) {
                drawImpactSprites(fx, i, impact, vc, poseStack, mat, cam, (float) impactAge);
            }
        }
    }

    private static void drawImpactSprites(Effect fx, int hitIndex, P impact, VertexConsumer vc,
                                          PoseStack poseStack, Matrix4f mat, P cam, float age) {
        double[] uvGlow = cell(7, 1);
        double[] uvGlint = cell(7, 0);

        // R1921：命中烟花反馈——白蓝爆闪、扩散冲击环、长滞留柔光核心、蓝色雾晕、火花与蝴蝶。
        if (age < 2.30F) {
            double fade = 1.0D - smooth01(age / 2.30F);
            double grow = 0.72D + 0.38D * Math.min(1.0D, age / 0.28D);
            drawBillboard(vc, poseStack, mat, cam, impact, 0.52D + 0.54D * grow,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3], 0.82F, 0.93F, 1.0F,
                    (float) (0.46D * fade));
        }
        // R1928：扩散的蓝色雾晕，托住白莲/岩晶并延长落点余韵。
        if (age < 2.80F) {
            double nf = 1.0D - smooth01(age / 2.80F);
            double growN = Math.min(1.0D, age / 0.55D);
            drawBillboard(vc, poseStack, mat, cam, impact, 1.15D + 0.80D * growN,
                    uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3], 0.42F, 0.64F, 1.0F,
                    (float) (0.20D * nf));
        }
        // 巨型白蓝爆闪：burst_0..6 逐帧放大并快速淡出。
        if (age < IMPACT_BURST_TIME) {
            double phase = age / (double) IMPACT_BURST_TIME;
            int frame = Math.min(6, (int) (phase * 6.999D));
            double growU = Math.min(1.0D, age / 0.22D);
            double ease = 1.0D - Math.pow(1.0D - growU, 3.0D);
            double fAlpha = phase < 0.70D ? 1.0D : Math.max(0.0D, 1.0D - (phase - 0.70D) / 0.25D);
            double[] uvB = cell(frame, 0);
            drawBillboard(vc, poseStack, mat, cam, impact, 0.58D + 0.96D * ease,
                    uvB[0], uvB[1], uvB[2], uvB[3], 1.0F, 0.995F, 1.0F,
                    (float) (fAlpha * 0.96D));
            if (age > 0.035D) {
                double p2 = Math.min(1.0D, (age - 0.035D) / (IMPACT_BURST_TIME + 0.08D));
                int f2 = Math.min(6, (int) (p2 * 6.999D));
                double[] uvB2 = cell(f2, 0);
                double e2 = 1.0D - Math.pow(1.0D - p2, 2.6D);
                double a2 = Math.max(0.0D, 1.0D - smooth01((float) p2));
                drawBillboard(vc, poseStack, mat, cam, impact, 0.76D + 1.18D * e2,
                        uvB2[0], uvB2[1], uvB2[2], uvB2[3], 0.70F, 0.86F, 1.0F,
                        (float) (a2 * 0.62D));
            }
        }
        // 冲击环：shock_0..6 两层错峰扩散。
        if (age < SHOCK_TIME) {
            double phase = age / (double) SHOCK_TIME;
            int frame = Math.min(6, (int) (phase * 6.999D));
            double ease = 1.0D - Math.pow(1.0D - phase, 2.5D);
            double a = Math.max(0.0D, 1.0D - smooth01((float) ((phase - 0.22D) / 0.78D)));
            double[] uvS = cell(frame, 1);
            drawBillboard(vc, poseStack, mat, cam, impact, 0.56D + 1.55D * ease,
                    uvS[0], uvS[1], uvS[2], uvS[3], 1.0F, 1.0F, 1.0F,
                    (float) (a * 0.96D));
            if (age > 0.065D) {
                double p2 = Math.min(1.0D, (age - 0.065D) / (SHOCK_TIME + 0.10D));
                int f2 = Math.min(6, (int) (p2 * 6.999D));
                double e2 = 1.0D - Math.pow(1.0D - p2, 2.3D);
                double a2 = Math.max(0.0D, 1.0D - smooth01((float) ((p2 - 0.18D) / 0.82D)));
                double[] uvS2 = cell(f2, 1);
                drawBillboard(vc, poseStack, mat, cam, impact, 0.48D + 1.12D * e2,
                        uvS2[0], uvS2[1], uvS2[2], uvS2[3], 0.82F, 0.93F, 1.0F,
                        (float) (a2 * 0.72D));
            }
        }
        // 中心白闪。
        if (age < 0.20F) {
            double phase = age / 0.20D;
            float a = (float) (1.0D - smooth01(phase));
            double size = 0.42D + 0.78D * Math.min(1.0D, age / 0.07D);
            drawBillboard(vc, poseStack, mat, cam, impact, size,
                    uvGlint[0], uvGlint[1], uvGlint[2], uvGlint[3], 1.0F, 1.0F, 1.0F, a);
        }
        // 火花粒子：36 个确定性球面方向，带阻尼、下坠与闪烁。R1928 延长滞留。
        if (age < SPARK_TIME + 0.85F) {
            int n = 36;
            for (int k = 0; k < n; k++) {
                Rng rng = new Rng(fx.seed * 71 + hitIndex * 137 + k * 29 + 11);
                double z = 1.0D - 2.0D * ((k + 0.5D) / n) + (rng.next() - 0.5D) * 0.15D;
                z = clamp(z, -1.0D, 1.0D);
                double phi = k * 2.399963229728653D + rng.next() * 0.40D;
                double rxy = Math.sqrt(Math.max(0.0D, 1.0D - z * z));
                P dir = norm(new P(Math.cos(phi) * rxy, z, Math.sin(phi) * rxy),
                        new P(0.0D, 1.0D, 0.0D));
                double speed = 2.2D + 4.4D * rng.next();
                double life = 0.78D + 0.80D * rng.next();
                double size = 0.048D + 0.060D * rng.next();
                double delay = rng.next() * 0.06D;
                double sAge = age - delay;
                if (sAge < 0.0D || sAge > life) {
                    continue;
                }
                double u = sAge / life;
                double drag = 3.0D;
                double dist = speed * (1.0D - Math.exp(-drag * sAge)) / drag;
                double drop = 1.6D * sAge * sAge;
                P p = new P(impact.x + dir.x * dist,
                        impact.y + dir.y * dist - drop,
                        impact.z + dir.z * dist);
                double twinkle = 0.55D + 0.45D * Math.sin(sAge * 32.0D + k * 1.7D);
                double alpha = Math.min(1.0D, sAge / 0.03D)
                        * (1.0D - smooth01((float) ((u - 0.52D) / 0.48D))) * twinkle;
                double sz = size * (0.45D + 0.55D * Math.min(1.0D, sAge / 0.12D));
                drawBillboard(vc, poseStack, mat, cam, p, sz * 2.0D,
                        uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                        0.62F, 0.84F, 1.0F, (float) (alpha * 0.46D));
                drawBillboard(vc, poseStack, mat, cam, p, sz,
                        uvGlint[0], uvGlint[1], uvGlint[2], uvGlint[3],
                        1.0F, 1.0F, 1.0F, (float) alpha);
            }
        }
        // Butterflies（R1928：12 只并延长滞留）。
        if (age >= 0.0F) {
            int n = 12;
            for (int k = 0; k < n; k++) {
                Rng rng = new Rng(fx.seed * 53 + hitIndex * 131 + k * 19 + 3);
                double angle = rng.next() * Math.PI * 2.0D;
                double speed = 1.00D + 0.85D * rng.next();
                double life = 1.10D + 0.62D * rng.next();
                double size = 0.15D + 0.10D * rng.next();
                boolean pearl = (k % 3) == 0;
                double flap = 4.8D + 2.0D * rng.next();
                double off = rng.next() * 4.0D;
                double phase = rng.next() * 6.2831853D;
                double delay = rng.next() * 0.14D;
                double bAge = age - delay;
                if (bAge < 0.0D || bAge > life) {
                    continue;
                }
                double u = bAge / life;
                double ease = 1.0D - Math.pow(1.0D - u, 2.7D);
                double dist = speed * life * 0.98D * ease;
                double dx = Math.cos(angle) * dist;
                double dz = Math.sin(angle) * dist;
                double dy = 0.44D * ease * (0.35D + 0.65D * Math.abs(Math.sin(angle)))
                        + 0.12D * u + 0.10D * Math.sin(bAge * 9.0D + phase);
                double wob = Math.sin(bAge * 9.0D + phase) * 0.10D * (0.3D + u);
                P p = new P(impact.x + dx + Math.cos(angle + 1.57D) * wob,
                        impact.y + dy,
                        impact.z + dz + Math.sin(angle + 1.57D) * wob);
                int seq = new int[] {0, 1, 2, 1}[(int) (((bAge * flap * 4.0D + off) % 4.0D + 4.0D) % 4.0D) % 4];
                double[] uv = cell(pearl ? 3 + seq : seq, 2);
                double alpha = Math.min(1.0D, bAge / 0.12D)
                        * (1.0D - Math.max(0.0D, (u - 0.72D) / 0.28D));
                double scale = size * (0.42D + 0.58D * Math.min(1.0D, bAge / 0.18D));
                drawBillboard(vc, poseStack, mat, cam, p, scale,
                        uv[0], uv[1], uv[2], uv[3], 1.0F, 1.0F, 1.0F, (float) (alpha * 0.98D));
            }
        }
    }


    // ------------------------------------------------------------------ R1923 target reticle + brief red glow

    private static List<Integer> aimingAngels(ClientLevel level, P cam) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
        List<Integer> ids = new ArrayList<>();
        for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
            int id = angel.m_19879_();
            int targetId = AngelStateNetworking.gunTargetOf(id);
            if (targetId <= 0) continue;
            net.minecraft.world.entity.Entity target = level.m_6815_(targetId);
            if (target != null && target.m_6084_() && !target.m_213877_()) ids.add(id);
        }
        return ids;
    }

    private static void drawMuzzleB(AngelVfxPaint.Paint paint, AnchorWorld gun, double age) {
        AngelVfxFrostB.muzzle(paint,
                new AngelVfxPaint.V(gun.muzzle.x, gun.muzzle.y, gun.muzzle.z),
                new AngelVfxPaint.V(gun.fwd.x, gun.fwd.y, gun.fwd.z),
                new AngelVfxPaint.V(gun.right.x, gun.right.y, gun.right.z),
                new AngelVfxPaint.V(gun.up.x, gun.up.y, gun.up.z), age);
    }

    private static void drawTargetMarkers(Minecraft mc, ClientLevel level, PoseStack pose,
                                          MultiBufferSource.BufferSource buffers,
                                          Matrix4f mat, P cam, long now) {
        try {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                    cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
            long prune = now - 3000L;
            TARGET_LAST_SEEN.entrySet().removeIf(e -> e.getValue() < prune);
            List<double[]> views = new ArrayList<>();
            for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
                int angelId = angel.m_19879_();
                int targetId = AngelStateNetworking.gunTargetOf(angelId);
                if (targetId <= 0) {
                    continue;
                }
                net.minecraft.world.entity.Entity target = level.m_6815_(targetId);
                if (target == null || !target.m_6084_() || target.m_213877_()) {
                    continue;
                }
                if (mc.f_91066_.m_92176_() == net.minecraft.client.CameraType.FIRST_PERSON
                        && mc.f_91074_ != null && targetId == mc.f_91074_.m_19879_()) {
                    continue;
                }
                long key = (((long) angelId) << 32) ^ (targetId & 0xFFFFFFFFL);
                Long since = TARGET_SINCE.get(key);
                Long last = TARGET_LAST_SEEN.put(key, now);
                if (since == null || last == null || now - last > 700L) {
                    since = now;
                    TARGET_SINCE.put(key, since);
                }
                double age = (now - since) / 1000.0D;
                double cx = target.m_20185_();
                double cy = target.m_20186_() + target.m_20206_() * 0.62D;
                double cz = target.m_20189_();
                double half = Math.max(0.55D,
                        Math.max(target.m_20205_(), target.m_20206_() * 0.58D) * 0.98D);
                double glowIn = smooth01(age / 0.12D);
                double pulse = 0.70D + 0.24D * Math.sin(age * 8.0D);
                float glow = (float) (glowIn * pulse);
                views.add(new double[] {cx, cy, cz, half, glow});
            }
            if (views.isEmpty()) {
                return;
            }
            double[] uvGlow = cell(7, 1);
            VertexConsumer glowVc = buffers.m_6299_(RenderType.m_234338_(FX_TEX));
            for (double[] v : views) {
                float glow = (float) v[4];
                if (glow <= 0.01F) {
                    continue;
                }
                P c = new P(v[0], v[1], v[2]);
                double half = v[3];
                drawBillboard(glowVc, pose, mat, cam, c, half * 1.65D,
                        uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                        1.0F, 0.16F, 0.12F, 0.62F * glow);
                drawBillboard(glowVc, pose, mat, cam, c, half * 1.22D,
                        uvGlow[0], uvGlow[1], uvGlow[2], uvGlow[3],
                        1.0F, 0.40F, 0.28F, 0.35F * glow);
            }
            buffers.m_109912_(RenderType.m_234338_(FX_TEX));
            VertexConsumer reticleVc = buffers.m_6299_(RenderType.m_234338_(TARGET_TEX));
            for (double[] v : views) {
                P c = new P(v[0], v[1], v[2]);
                double half = v[3];
                float glow = (float) v[4];
                drawBillboard(reticleVc, pose, mat, cam, c, half,
                        0.0D, 0.0D, 1.0D, 1.0D,
                        1.0F, 0.86F, 0.86F, 0.94F);
                if (glow > 0.01F) {
                    drawBillboard(reticleVc, pose, mat, cam, c, half * (1.0D + 0.10D * glow),
                            0.0D, 0.0D, 1.0D, 1.0D,
                            1.0F, 0.35F, 0.25F, 0.52F * glow);
                }
            }
            buffers.m_109912_(RenderType.m_234338_(TARGET_TEX));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwingFxClient.targetMarkers", t);
        }
    }



    // ------------------------------------------------------------------ R1925 revive orbit weapon

    private static boolean hasReviveOrbit(ClientLevel level, P cam) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
        for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
            if (angel.isReviving() && angel.getPhase().index() >= 5) {
                return true;
            }
        }
        return false;
    }

    private static void drawReviveOrbitWeapon(ClientLevel level, PoseStack pose,
                                              MultiBufferSource.BufferSource buffers,
                                              P cam, long now) {
        try {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    cam.x - 160.0D, cam.y - 96.0D, cam.z - 160.0D,
                    cam.x + 160.0D, cam.y + 96.0D, cam.z + 160.0D);
            boolean any = false;
            for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class, box)) {
                if (!angel.isReviving() || angel.getPhase().index() < 5) {
                    continue;
                }
                // R1938：用状态包下发的真实主环件数/专武槽位，并以接收时刻外推复活刻数，
                // 让绕体枪与周围物品同环同步、平滑浮出/收回（旧版初始 p=0 缩放为 0 看不见）。
                int rawTicks = AngelStateNetworking.reviveTicksOf(angel.m_19879_(), 0);
                int mainCount = AngelStateNetworking.orbitMainCountOf(angel.m_19879_());
                int weaponIndex = AngelStateNetworking.orbitWeaponIndexOf(angel.m_19879_());
                if (rawTicks <= 0 || mainCount <= 0 || weaponIndex < 0) {
                    continue;
                }
                long seenMs = AngelStateNetworking.reviveSeenMsOf(angel.m_19879_());
                double elapsedTicks = seenMs > 0L ? Math.max(0.0D, (now - seenMs) / 50.0D) : 0.0D;
                float ticks = (float) Math.max(0.0D, Math.min(AngelRules.REVIVE_TICKS,
                        rawTicks - elapsedTicks));
                float p = Math.max(0.0F, Math.min(1.0F,
                        1.0F - ticks / (float) AngelRules.REVIVE_TICKS));
                double emerge = smooth01(p / 0.18F);
                double gather = smooth01((p - 0.80F) / 0.20F);
                double orbitRadius = Math.min(8.0D, 2.50D + mainCount * 0.085D);
                double radius = (0.05D + (orbitRadius - 0.05D) * emerge) * (1.0D - gather);
                double spin = p * Math.PI * 4.0D;
                double angle = spin + weaponIndex * (Math.PI * 2.0D / Math.max(1, mainCount));
                double y = angel.m_20186_() + 1.05D
                        + Math.sin(p * Math.PI * 2.0D + weaponIndex * 0.35D)
                        * 0.18D * (1.0D - gather) + gather * 0.20D;
                double x = angel.m_20185_() + Math.cos(angle) * radius;
                double z = angel.m_20189_() + Math.sin(angle) * radius;
                double scale = 0.68D * emerge * (1.0D - gather * 0.45D);
                if (scale <= 0.02D) {
                    continue;
                }
                pose.m_85836_();
                pose.m_85837_(x, y, z);
                pose.m_252781_(new Quaternionf().rotationY((float) (Math.PI - angle)));
                pose.m_252781_(new Quaternionf().rotationZ((float) (
                        0.28D * Math.sin(p * Math.PI * 2.0D + 0.7D))));
                pose.m_85841_((float) scale, (float) scale, (float) scale);
                AngelFrostwingRenderer.render(angel, pose, buffers, 0xF000F0, 0.0F);
                AngelFrostwingRenderer.renderOutline(angel, pose, buffers, 0xF000F0, 0.0F);
                pose.m_85849_();
                any = true;
            }
            if (any) {
                // R2063：先画黄色描边轮廓，再画正常枪身覆盖内部，只留下外圈黄边。
                buffers.m_109912_(AngelFrostwingOutlineLayer.type());
                buffers.m_109912_(RenderType.m_110473_(AngelFrostwingRenderer.TEXTURE));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelFrostwingFxClient.reviveOrbitWeapon", t);
        }
    }

    // ------------------------------------------------------------------ low-level draw helpers

    private static void drawMuzzleBurst(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                        P cam, P center, P fwd,
                                        double u0, double v0, double u1, double v1,
                                        double halfSize, float alpha) {
        if (alpha <= 0.001F) {
            return;
        }
        P toCam = norm(sub(cam, center), new P(0, 0, 1));
        P fProj = sub(fwd, scale(toCam, dot(fwd, toCam)));
        if (len(fProj) < 0.02D) {
            fProj = norm(cross(toCam, new P(0, 1, 0)), new P(1, 0, 0));
        } else {
            fProj = norm(fProj, new P(0, 0, 1));
        }
        // image left (-U) points along muzzle forward direction
        P right = scale(fProj, -halfSize);
        P up = scale(norm(cross(toCam, fProj), new P(0, 1, 0)), halfSize);
        texQuad(vc, poseStack, mat, center, right, up, u0, v0, u1, v1,
                1.0F, 1.0F, 1.0F, alpha, toCam);
    }

    private static void drawBillboard(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                      P cam, P center, double halfSize,
                                      double u0, double v0, double u1, double v1,
                                      float r, float g, float b, float alpha) {
        if (alpha <= 0.001F || halfSize <= 0.0D) {
            return;
        }
        P toCam = norm(sub(cam, center), new P(0, 0, 1));
        P right = cross(new P(0, 1, 0), toCam);
        if (len(right) < 1.0E-4D) {
            right = cross(new P(1, 0, 0), toCam);
        }
        right = scale(norm(right, new P(1, 0, 0)), halfSize);
        P up = scale(norm(cross(toCam, right), new P(0, 1, 0)), halfSize);
        texQuad(vc, poseStack, mat, center, right, up, u0, v0, u1, v1, r, g, b, alpha, toCam);
    }

    private static void texQuad(VertexConsumer vc, PoseStack poseStack, Matrix4f mat, P c,
                                P right, P up, double u0, double v0, double u1, double v1,
                                float r, float g, float b, float alpha, P normal) {
        double insetU = (u1 - u0) * 0.002D;
        double insetV = (v1 - v0) * 0.002D;
        double a0 = u0 + insetU, a1 = u1 - insetU;
        double b0 = v0 + insetV, b1 = v1 - insetV;
        emitTex(vc, poseStack, mat, c.x - right.x - up.x, c.y - right.y - up.y, c.z - right.z - up.z,
                r, g, b, alpha, a0, b1, normal);
        emitTex(vc, poseStack, mat, c.x + right.x - up.x, c.y + right.y - up.y, c.z + right.z - up.z,
                r, g, b, alpha, a1, b1, normal);
        emitTex(vc, poseStack, mat, c.x + right.x + up.x, c.y + right.y + up.y, c.z + right.z + up.z,
                r, g, b, alpha, a1, b0, normal);
        emitTex(vc, poseStack, mat, c.x - right.x + up.x, c.y - right.y + up.y, c.z - right.z + up.z,
                r, g, b, alpha, a0, b0, normal);
    }

    private static void drawBeam(VertexConsumer vc, Matrix4f mat, P cam, P a, P b,
                                 double halfWidth, float r, float g, float bl, float alpha) {
        if (alpha <= 0.001F) {
            return;
        }
        P dir = sub(b, a);
        double l = len(dir);
        if (l < 1.0E-4D) {
            return;
        }
        P mid = lerp(a, b, 0.5D);
        P toCam = norm(sub(cam, mid), new P(0, 0, 1));
        P perp = cross(dir, toCam);
        if (len(perp) < 1.0E-5D) {
            perp = new P(0, 1, 0);
        }
        perp = scale(norm(perp, new P(0, 1, 0)), halfWidth);
        emitColor(vc, mat, new P(a.x - perp.x, a.y - perp.y, a.z - perp.z), r, g, bl, alpha);
        emitColor(vc, mat, new P(b.x - perp.x, b.y - perp.y, b.z - perp.z), r, g, bl, alpha);
        emitColor(vc, mat, new P(b.x + perp.x, b.y + perp.y, b.z + perp.z), r, g, bl, alpha);
        emitColor(vc, mat, new P(a.x + perp.x, a.y + perp.y, a.z + perp.z), r, g, bl, alpha);
    }

    private static void drawScreenRibbon(VertexConsumer vc, Matrix4f mat, P cam, P a, P b,
                                         double halfWidth, float r, float g, float bl,
                                         float alphaA, float alphaB) {
        P dir = sub(b, a);
        double l = len(dir);
        if (l < 1.0E-6D) {
            return;
        }
        P mid = lerp(a, b, 0.5D);
        P view = sub(mid, cam);
        P perp = cross(dir, view);
        if (len(perp) < 1.0E-6D) {
            perp = new P(0, halfWidth, 0);
        } else {
            perp = scale(norm(perp, new P(0, 1, 0)), halfWidth);
        }
        emitColor(vc, mat, new P(a.x + perp.x, a.y + perp.y, a.z + perp.z), r, g, bl, alphaA);
        emitColor(vc, mat, new P(a.x - perp.x, a.y - perp.y, a.z - perp.z), r, g, bl, alphaA);
        emitColor(vc, mat, new P(b.x - perp.x, b.y - perp.y, b.z - perp.z), r, g, bl, alphaB);
        emitColor(vc, mat, new P(b.x + perp.x, b.y + perp.y, b.z + perp.z), r, g, bl, alphaB);
    }

    private static void emitColor(VertexConsumer vc, Matrix4f mat, P p, float r, float g, float b, float a) {
        emitColorRGBA(vc, mat, (float) p.x, (float) p.y, (float) p.z, r, g, b, a);
    }

    private static void emitColorRGBA(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                                      float r, float g, float b, float a) {
        vc.m_252986_(mat, x, y, z).m_85950_(r, g, b, a).m_5752_();
    }

    private static void emitTex(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                double x, double y, double z,
                                float r, float g, float b, float a,
                                double u, double v, P normal) {
        vc.m_252986_(mat, (float) x, (float) y, (float) z)
                .m_85950_(r, g, b, a)
                .m_7421_((float) u, (float) v)
                .m_86008_(OverlayTexture.f_118083_)
                .m_85969_(0xF000F0)
                .m_252939_(poseStack.m_85850_().m_252943_(),
                        (float) normal.x, (float) normal.y, (float) normal.z)
                .m_5752_();
    }

    // ------------------------------------------------------------------ math / misc

    private static double[] cell(int col, int row) {
        return new double[] {col / 8.0D, row / 4.0D, (col + 1) / 8.0D, (row + 1) / 4.0D};
    }

    private static P smoothAim(int id, P want) {
        long now = System.nanoTime();
        double[] old = AIM_SMOOTH.get(id);
        if (old == null || now - (long) old[3] > 1_000_000_000L) {
            AIM_SMOOTH.put(id, new double[] {want.x, want.y, want.z, now});
            return want;
        }
        double dt = Math.min(0.10D, Math.max(0.0D, (now - (long) old[3]) / 1.0E9D));
        double k = 1.0D - Math.exp(-dt * 16.0D);
        P out = norm(new P(old[0] + (want.x - old[0]) * k,
                old[1] + (want.y - old[1]) * k,
                old[2] + (want.z - old[2]) * k), want);
        AIM_SMOOTH.put(id, new double[] {out.x, out.y, out.z, now});
        if (AIM_SMOOTH.size() > 128) {
            AIM_SMOOTH.clear();
            AIM_SMOOTH.put(id, new double[] {out.x, out.y, out.z, now});
        }
        return out;
    }

    private static double travelTime(double dist) {
        return Math.max(TRAVEL_MIN, Math.min(TRAVEL_MAX, dist / BULLET_SPEED));
    }

    private static float smooth01(double x) {
        double v = Math.max(0.0D, Math.min(1.0D, x));
        return (float) (v * v * (3.0D - 2.0D * v));
    }

    private static float smoothstep(double a, double b, double x) {
        double t = Math.max(0.0D, Math.min(1.0D, (x - a) / Math.max(1.0E-9D, b - a)));
        return (float) (t * t * (3.0D - 2.0D * t));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static final class P {
        final double x, y, z;
        P(double x, double y, double z) {
            this.x = x; this.y = y; this.z = z;
        }
    }

    private static P add(P a, P b) { return new P(a.x + b.x, a.y + b.y, a.z + b.z); }
    private static P sub(P a, P b) { return new P(a.x - b.x, a.y - b.y, a.z - b.z); }
    private static P scale(P a, double s) { return new P(a.x * s, a.y * s, a.z * s); }
    private static P lerp(P a, P b, double t) {
        return new P(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
    }
    private static double dot(P a, P b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    private static double lenSq(P a) { return a.x * a.x + a.y * a.y + a.z * a.z; }
    private static double len(P a) { return Math.sqrt(lenSq(a)); }
    private static P norm(P a, P fallback) {
        double l = len(a);
        if (l < 1.0E-9D) {
            return fallback;
        }
        return new P(a.x / l, a.y / l, a.z / l);
    }
    private static P cross(P a, P b) {
        return new P(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x);
    }

    private static final class Rng {
        private long state;
        Rng(long seed) {
            this.state = seed * 6364136223846793005L + 1442695040888963407L;
        }
        double next() {
            state = state * 6364136223846793005L + 1442695040888963407L;
            long x = (state >>> 11) & 0x1FFFFFFFFFFFFFL;
            return x / (double) 0x20000000000000L;
        }
    }
}
