package com.maidsmart.client;

import com.maidsmart.angel.AngelStateNetworking;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * R1941：天使圣咏（maid_smart:angelic）十二式的客户端几何渲染。
 *
 * <p>只消费 {@link AngelStateNetworking.FxPacket} 的稀疏事件（字段心跳 / 弹道 / 一次性冲击），
 * 在 {@code AFTER_ENTITIES} 阶段与霜翼共用珠白材质，加载失败时使用图集与顶点色。
 * 纯白花体 + 淡蓝边缘的白莲（01/03/04/08/12）、镜片与棱晶（02/06/09/10/11）、
 * 星图/星座/星环（05/07/09）、多层白芯蓝晕光柱与星屑点缀。
 * 不新增实体、粒子或存档。
 */
@OnlyIn(Dist.CLIENT)
public final class AngelSpellFxClient {

    private static final long FIELD_TTL_MS = 1400L;
    private static final double VIEW_LIMIT_SQR = 170.0D * 170.0D;
    private static final int MAX_FIELD = 40;
    private static final int MAX_PROJ = 96;
    private static final int MAX_IMPACT = 384; // R2070：容纳密集三叉戟白莲小路
    /** R1950：精灵层整体亮度系数（原亮度约 40%）。 */
    private static final float SPRITE_BRIGHTNESS = 0.40F;
    /** R1968：几何/精灵各自独立缓冲源，避免 1.20.1 共享 builder 在切换格式时互相覆盖。 */
    private static GeomBufferSource geomSrc;
    private static SpriteBufferSource spriteSrc;

    private static final float WR = 1.00F, WG = 1.00F, WB = 1.00F;
    private static final float BR = 0.56F, BG = 0.82F, BB = 1.00F;
    /** R1951：冰白/淡蓝高光（取代旧金色 LR/LG/LB，整套法术严格蓝白无金）。 */
    private static final float LR = 0.80F, LG = 0.92F, LB = 1.00F;
    /** R1960：万莲华海莲种种皮/拖尾——与落地白莲花瓣同色系的冰白淡蓝（替代过饱和蓝 BR）。 */
    private static final float SR = 0.80F, SG = 0.92F, SB = 1.00F;
    private static final float UR = 0.38F, UG = 0.68F, UB = 1.00F;
    /** R1966：切磋大招落点红色警告圈。 */
    private static final float WARN_R = 1.00F, WARN_G = 0.18F, WARN_B = 0.14F;
    private static final float WARN_HOT_R = 1.00F, WARN_HOT_G = 0.46F, WARN_HOT_B = 0.32F;

    private static final float LOTUS_BLOOM = 0.56F;
    private static final float LOTUS_HOLD = 2.05F;
    private static final float LOTUS_FADE = 1.00F;
    private static final float LOTUS_SCALE = 0.78F;

    private static final ResourceLocation FX_TEX =
            new ResourceLocation("maid_smart", "textures/entity/frostwing_fx.png");
    private static final double[] UV_GLOW = cell(7, 1);
    private static final double[] UV_GLINT = cell(7, 0);
    private static VertexConsumer ACTIVE_SPRITES;
    private static PoseStack ACTIVE_POSE;

    /**
     * 白莲花瓣环参数（与 AngelFrostwingFxClient / R1940 预览同一套）：
     * count, bias, closedTilt, openTilt, closedCurl, openCurl,
     * L, W, baseR, baseY, cup, alpha, yawOff, blueTint
     */
    private static final double[][] RINGS = {
            {8, 0.00, 9.0, 84.0, -6.0, 18.0, 0.98, 0.47, 0.040, 0.015, 0.66, 0.55, 0.00, 0.19},
            {7, 0.045, 6.0, 64.0, -8.0, 8.0, 0.88, 0.41, 0.036, 0.042, 0.74, 0.58, 0.24, 0.23},
            {6, 0.11, 2.0, 44.0, -9.0, -4.0, 0.75, 0.34, 0.032, 0.070, 0.82, 0.61, 0.53, 0.27},
            {5, 0.19, -2.0, 24.0, -10.0, -12.0, 0.57, 0.27, 0.026, 0.098, 0.88, 0.64, 0.82, 0.31},
            {4, 0.27, -6.0, 8.0, -10.0, -16.0, 0.39, 0.19, 0.021, 0.122, 0.94, 0.68, 1.10, 0.35},
    };

    private static final Map<Integer, FieldFx> FIELDS = new HashMap<>();
    private static final Map<Integer, ProjFx> PROJS = new HashMap<>();
    private static final List<ImpactFx> IMPACTS = new ArrayList<>();
    private static ResourceKey<Level> lastDimension;

    private AngelSpellFxClient() {
    }

    private static final class FieldFx {
        final int id;
        int type, flags, seed, followId;
        double x, y, z, a, b, c;
        long lastSeen;
        long bornMs;

        FieldFx(int id, int type, double x, double y, double z, double a, double b, double c,
                int flags, int seed, int followId, long now) {
            this.id = id;
            this.type = type;
            this.x = x; this.y = y; this.z = z;
            this.a = a; this.b = b; this.c = c;
            this.flags = flags; this.seed = seed; this.followId = followId;
            this.lastSeen = now;
            this.bornMs = type == AngelStateNetworking.FX_FIELD_ANGEL_ORBIT
                    ? now : now - (long) (b * 50.0D);
        }

        void update(int type, double x, double y, double z, double a, double b, double c,
                    int flags, int seed, int followId, long now) {
            this.type = type;
            this.x = x; this.y = y; this.z = z;
            this.a = a; this.b = b; this.c = c;
            this.flags = flags; this.seed = seed; this.followId = followId;
            this.lastSeen = now;
            if (type != AngelStateNetworking.FX_FIELD_ANGEL_ORBIT) {
                this.bornMs = now - (long) (b * 50.0D);
            }
        }
    }

    private static final class ProjFx {
        final int id;
        final double sx, sy, sz, ex, ey, ez;
        final int flight, style, seed;
        final long startMs;

        ProjFx(int id, double sx, double sy, double sz, double ex, double ey, double ez,
               int flight, int style, int seed, long startMs) {
            this.id = id;
            this.sx = sx; this.sy = sy; this.sz = sz;
            this.ex = ex; this.ey = ey; this.ez = ez;
            this.flight = Math.max(1, flight);
            this.style = style; this.seed = seed; this.startMs = startMs;
        }
    }

    private static final class ImpactFx {
        final int id;
        final double x, y, z, radius;
        final int style, seed, followId;
        final double durationSec, fadeStartSec;
        final long startMs;

        ImpactFx(int id, double x, double y, double z, double radius, int style, int seed,
                 int followId, double durationSec, double fadeStartSec, long startMs) {
            this.id = id;
            this.x = x; this.y = y; this.z = z;
            this.radius = Math.max(0.3D, radius);
            this.style = style; this.seed = seed; this.followId = followId;
            this.durationSec = durationSec; this.fadeStartSec = fadeStartSec;
            this.startMs = startMs;
        }
    }

    // ------------------------------------------------------------------ event

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        ClientLevel level = mc.f_91073_;
        if (level == null || mc.f_91074_ == null) {
            clearAll();
            lastDimension = null;
            return;
        }
        // R2031：法术特效自身已按光影环境回退到核心 RenderType，不再受通用叠加层开关拦截。
        if (lastDimension == null || !lastDimension.equals(level.m_46472_())) {
            clearAll();
            lastDimension = level.m_46472_();
        }
        long now = System.currentTimeMillis();
        float partialTick = event.getPartialTick();
        for (AngelStateNetworking.ClientFx fx : AngelStateNetworking.drainFx()) {
            applyEvent(fx, now);
        }
        prune(now);
        if (FIELDS.isEmpty() && PROJS.isEmpty() && IMPACTS.isEmpty()) {
            return;
        }
        Vec3 camVec = event.getCamera().m_90583_();
        P cam = new P(camVec.f_82479_, camVec.f_82480_, camVec.f_82481_);
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            pose.m_85837_(-cam.x, -cam.y, -cam.z);
            if (geomSrc == null) {
                geomSrc = new GeomBufferSource();
            }
            if (spriteSrc == null) {
                spriteSrc = new SpriteBufferSource();
            }
            Matrix4f mat = pose.m_85850_().m_252922_();
            RenderType layer = AngelHymnLayer.type();
            VertexConsumer geom = geomSrc.m_6299_(layer);
            AngelVfxPaint.Paint paint = new AngelVfxPaint.Paint(geom, mat,
                    new AngelVfxPaint.V(cam.x, cam.y, cam.z), now / 1000.0D);
            for (FieldFx f : FIELDS.values()) {
                drawFieldB(f, paint, now, partialTick);
            }
            for (ProjFx p : PROJS.values()) {
                drawProjB(p, paint, now);
            }
            for (ImpactFx i : IMPACTS) {
                drawImpactB(i, paint, now, partialTick);
            }
            paint.flushLight();
            geomSrc.m_109912_(layer);
            // Switching shared builders before the geometry is complete invalidates the consumer.
            if (!paint.pearl) {
                RenderType atlas = RenderType.m_234338_(FX_TEX);
                paint.flushSprites(spriteSrc.m_6299_(atlas), pose);
                spriteSrc.m_109912_(atlas);
            }
        } finally {
            ACTIVE_SPRITES = null;
            ACTIVE_POSE = null;
            pose.m_85849_();
        }
    }

    private static boolean isAngelField(Object type) {
        return false;
    }

    private static void applyEvent(AngelStateNetworking.ClientFx e, long now) {
        switch (e.kind) {
            case AngelStateNetworking.FX_FIELD -> {
                int type = e.flags & AngelStateNetworking.FX_FIELD_MASK;
                if (type < AngelStateNetworking.FX_FIELD_ANGEL_GARDEN
                        || type > AngelStateNetworking.FX_FIELD_ANGEL_ULTIMATE_WARN) {
                    return;
                }
                FieldFx f = FIELDS.get(e.id);
                if (f == null) {
                    if (FIELDS.size() >= MAX_FIELD) {
                        FIELDS.entrySet().stream()
                                .min((a, b) -> Long.compare(a.getValue().lastSeen,
                                        b.getValue().lastSeen))
                                .map(Map.Entry::getKey).ifPresent(FIELDS::remove);
                    }
                    FIELDS.put(e.id, new FieldFx(e.id, type, e.x, e.y, e.z,
                            e.a, e.b, e.c, e.flags, e.seed, e.life, now));
                } else {
                    f.update(type, e.x, e.y, e.z, e.a, e.b, e.c, e.flags, e.seed, e.life, now);
                }
            }
            case AngelStateNetworking.FX_END -> {
                FIELDS.remove(e.id);
                PROJS.remove(e.id);
                IMPACTS.removeIf(i -> i.id == e.id);
            }
            case AngelStateNetworking.FX_PROJ -> {
                if (PROJS.size() >= MAX_PROJ) {
                    PROJS.entrySet().stream()
                            .min((a, b) -> Long.compare(a.getValue().startMs,
                                    b.getValue().startMs))
                            .map(Map.Entry::getKey).ifPresent(PROJS::remove);
                }
                PROJS.put(e.id, new ProjFx(e.id, e.x, e.y, e.z, e.a, e.b, e.c,
                        e.life, e.flags, e.seed, now));
            }
            case AngelStateNetworking.FX_IMPACT -> {
                if (e.flags == AngelStateNetworking.FX_STYLE_ANGEL_SHIELD) {
                    double sx = e.x, sy = e.y, sz = e.z;
                    int sf = e.life;
                    IMPACTS.removeIf(old ->
                            old.style == AngelStateNetworking.FX_STYLE_ANGEL_SHIELD
                                    && ((sf > 0 && old.followId == sf)
                                    || (old.x - sx) * (old.x - sx)
                                    + (old.y - sy) * (old.y - sy)
                                    + (old.z - sz) * (old.z - sz) <= 16.0D));
                }
                if (IMPACTS.size() >= MAX_IMPACT) {
                    IMPACTS.remove(0);
                }
                IMPACTS.add(new ImpactFx(e.id, e.x, e.y, e.z, e.a, e.flags, e.seed,
                        e.life, e.b, e.c, now));
            }
            default -> {
            }
        }
    }

    private static void prune(long now) {
        FIELDS.entrySet().removeIf(en -> now - en.getValue().lastSeen > FIELD_TTL_MS);
        PROJS.entrySet().removeIf(en ->
                (now - en.getValue().startMs) / 1000.0D
                        > en.getValue().flight * 0.05D + 0.55D);
        Iterator<ImpactFx> it = IMPACTS.iterator();
        while (it.hasNext()) {
            ImpactFx i = it.next();
            if ((now - i.startMs) / 1000.0D > impactDuration(i)) {
                it.remove();
            }
        }
    }

    private static void clearAll() {
        FIELDS.clear();
        PROJS.clear();
        IMPACTS.clear();
    }

    private static double impactDuration(ImpactFx i) {
        return i.durationSec > 0.05D ? i.durationSec : impactDuration(i.style);
    }

    private static double impactDuration(int style) {
        return switch (style) {
            case AngelStateNetworking.FX_STYLE_ANGEL_LOTUS -> 3.6D;
            case AngelStateNetworking.FX_STYLE_ANGEL_SEA_LOTUS -> 3.6D;
            case AngelStateNetworking.FX_STYLE_ANGEL_SEA_TRAP -> 28.2D;
            case AngelStateNetworking.FX_STYLE_ANGEL_ARROW_LOTUS -> 1.8D;
            case AngelStateNetworking.FX_STYLE_ANGEL_TRIDENT_LOTUS -> 2.4D;
            case AngelStateNetworking.FX_STYLE_ANGEL_SHIELD -> 5.0D;
            case AngelStateNetworking.FX_STYLE_ANGEL_GARDEN_LOTUS -> 2.8D;
            case AngelStateNetworking.FX_STYLE_ANGEL_VERDICT -> 3.4D;
            case AngelStateNetworking.FX_STYLE_ANGEL_PILLAR -> 2.8D;
            case AngelStateNetworking.FX_STYLE_ANGEL_LANCE -> 2.2D;
            case AngelStateNetworking.FX_STYLE_ANGEL_STARFALL -> 1.5D;
            case AngelStateNetworking.FX_STYLE_ANGEL_SHARD_BURST -> 1.35D;
            case AngelStateNetworking.FX_STYLE_ANGEL_VOLLEY -> 1.5D;
            default -> 0.7D;
        };
    }

    // ------------------------------------------------------------------ R2018 B 版绘制入口

    /** R2074：按实体插值位置平滑跟随；找不到实体时退回服务端同步坐标。 */
    private static double[] followPos(int followId, float partialTick, double bbFactor) {
        if (followId <= 0) {
            return null;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null) {
            return null;
        }
        net.minecraft.world.entity.Entity e = mc.f_91073_.m_6815_(followId);
        if (!(e instanceof net.minecraft.world.entity.LivingEntity le)) {
            return null;
        }
        Vec3 p = le.m_20318_(partialTick);
        return new double[]{p.f_82479_, p.f_82480_ + le.m_20206_() * bbFactor, p.f_82481_};
    }

    private static AngelVfxPaint.V casterFromFields(float partialTick) {
        FieldFx best = null;
        for (FieldFx f : FIELDS.values()) {
            if ((f.flags & AngelStateNetworking.FX_FIELD_MASK)
                    != AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_CHARGE) {
                continue;
            }
            if (best == null || f.lastSeen > best.lastSeen) {
                best = f;
            }
        }
        if (best == null) {
            return null;
        }
        double[] p = followPos(best.followId, partialTick, 0.0D);
        return p != null ? new AngelVfxPaint.V(p[0], p[1], p[2])
                : new AngelVfxPaint.V(best.x, best.y - 0.85D, best.z);
    }

    private static void drawFieldB(FieldFx f, AngelVfxPaint.Paint paint, long now,
                                   float partialTick) {
        double fx = f.x, fy = f.y, fz = f.z;
        double[] followed = followPos(f.followId, partialTick, 0.0D);
        if (followed != null) {
            fx = followed[0];
            fy = followed[1] + 0.85D;
            fz = followed[2];
        }
        double dx = fx - paint.eye.x, dy = fy - paint.eye.y, dz = fz - paint.eye.z;
        if (dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR) {
            return;
        }
        double age = Math.max(0.0D, (now - f.bornMs) / 1000.0D);
        AngelVfxPaint.V caster = f.type == AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_CHARGE
                ? new AngelVfxPaint.V(fx, fy - 0.85D, fz) : casterFromFields(partialTick);
        AngelVfxSpellB.renderField(paint, f.type, f.flags, f.seed,
                fx, fy, fz, f.a, f.b, f.c, age, now / 1000.0D, caster);
    }

    private static void drawProjB(ProjFx p, AngelVfxPaint.Paint paint, long now) {
        double dx = p.ex - paint.eye.x, dy = p.ey - paint.eye.y, dz = p.ez - paint.eye.z;
        if (p.style != AngelStateNetworking.FX_PROJ_ANGEL_LANCE
                && dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR * 1.3D) {
            return;
        }
        double age = Math.max(0.0D, (now - p.startMs) / 1000.0D);
        AngelVfxSpellB.renderProj(paint, p.style, p.seed,
                p.sx, p.sy, p.sz, p.ex, p.ey, p.ez, p.flight, age, now / 1000.0D);
    }

    private static void drawImpactB(ImpactFx i, AngelVfxPaint.Paint paint, long now,
                                     float partialTick) {
        double ix = i.x, iy = i.y, iz = i.z;
        double[] followed = followPos(i.followId, partialTick, 0.55D);
        if (followed != null) {
            ix = followed[0];
            iy = followed[1];
            iz = followed[2];
        }
        double dx = ix - paint.eye.x, dy = iy - paint.eye.y, dz = iz - paint.eye.z;
        if (dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR) {
            return;
        }
        double age = Math.max(0.0D, (now - i.startMs) / 1000.0D);
        AngelVfxSpellB.renderImpact(paint, i.style, i.seed,
                ix, iy, iz, i.radius, age, now / 1000.0D,
                i.durationSec, i.fadeStartSec);
    }

    // ------------------------------------------------------------------ fields

    private static double envelope(double age, double life, double fadeIn, double fadeOut) {
        double a = age <= 0.0D ? 0.0D : Math.min(1.0D, age / Math.max(0.001D, fadeIn));
        double b = Math.min(1.0D, Math.max(0.0D, (life - age) / Math.max(0.001D, fadeOut)));
        return smooth01(a) * smooth01(b);
    }

    private static void drawField(FieldFx f, VertexConsumer vc, Matrix4f mat, P cam, long now) {
        double dx = f.x - cam.x, dy = f.y - cam.y, dz = f.z - cam.z;
        if (dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR) {
            return;
        }
        double time = now / 1000.0D + f.seed * 0.013D;
        double r = Math.max(0.5D, f.a);
        double gy = f.y - 0.85D;
        double age = Math.max(0.0D, (now - f.bornMs) / 1000.0D);
        switch (f.type) {
            case AngelStateNetworking.FX_FIELD_ANGEL_SEA_SKY -> {
                // R1958：万莲华海——只保留高空主白莲与本体的星环/星屑；
                // 花瓣/莲种与落地白莲完全由服务端 FX_PROJ_ANGEL_PETAL / FX_STYLE_ANGEL_SEA_LOTUS 绘制，
                // 不再画 84 条贯穿场地的装饰光线（之前会被看成花朵之间的连线）。
                double skyH = Math.max(4.0D, f.a);
                double skyY = gy + skyH;
                double life = Math.max(1.0D, f.c * 0.05D);
                double areaA = smooth01(age / 0.35D)
                        * (1.0D - smooth01((age - Math.max(2.0D, life - 1.3D)) / 1.0D));
                if (areaA <= 0.004D) {
                    return;
                }
                P sky = new P(f.x, skyY, f.z);
                drawShockRing(vc, mat, cam, sky, new P(0.0D, 1.0D, 0.0D),
                        3.6D, 0.085D, 40, BR, BG, BB,
                        (float) (0.52D * areaA), time * 0.65D);
                drawShockRing(vc, mat, cam, sky, new P(0.0D, 1.0D, 0.0D),
                        2.4D, 0.045D, 32, WR, WG, WB,
                        (float) (0.44D * areaA), -time * 0.9D);
                drawSoftSprite(mat, cam, sky, 6.4D, UV_GLOW,
                        0.78F, 0.92F, 1.0F, (float) (0.62D * areaA));
                drawSoftSprite(mat, cam, sky, 3.0D, UV_GLINT,
                        0.92F, 0.98F, 1.0F, (float) (0.50D * areaA));
                double la = Math.min(Math.max(age - 0.10D, 0.0D),
                        LOTUS_BLOOM + LOTUS_HOLD - 0.08D);
                drawLotus(vc, mat, cam, new P(f.x, skyY - 0.18D, f.z), la,
                        1.55D, time * 0.16D, 0.14D, 0.08D, 2,
                        (float) (0.98D * areaA), f.seed);
                for (int k = 0; k < 12; k++) {
                    Rng sr = new Rng(f.seed * 41L + k * 73L + 7L);
                    double sa = k * 2.399963229728653D + time * 0.25D;
                    double srr = 2.6D + (k % 4) * 0.85D + sr.next() * 1.0D;
                    double sy = skyY + (sr.next() - 0.5D) * 2.4D;
                    drawStarGlint(vc, mat, cam,
                            new P(f.x + Math.cos(sa) * srr, sy, f.z + Math.sin(sa) * srr),
                            0.24D + 0.12D * sr.next(), time * 2.6D + k,
                            (float) (0.68D * areaA), k % 3 == 0 ? WR : LR,
                            k % 3 == 0 ? WG : LG, k % 3 == 0 ? WB : LB);
                }
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_RAIN -> {
                // R1950：星镜追踪雨——无地面领域圈，只保留天空流星雨背景；
                // 40 枚追踪流星由服务端 FX_PROJ_ANGEL_METEOR / FX_STYLE_ANGEL_STARFALL 绘制。
                double life = Math.max(0.5D, f.c * 0.05D);
                double areaA = smooth01(age / 0.25D)
                        * (1.0D - smooth01((age - Math.max(3.0D, life - 1.2D)) / 0.95D));
                if (areaA <= 0.004D) {
                    return;
                }
                for (int k = 0; k < 60; k++) {
                    Rng hr = new Rng(f.seed * 59L + 4802L + k * 97L);
                    double ang = k * 2.399963229728653D + 0.2D + (hr.next() - 0.5D) * 0.6D;
                    double fr = Math.sqrt((((k * 5) % 17) + 0.5D) / 17.0D);
                    double rr = r * fr * (0.85D + 0.15D * hr.next());
                    double cycle = 0.62D + hr.next() * 0.55D;
                    double phase = hr.next() * cycle;
                    double u = ((age + phase) % cycle) / cycle;
                    double uu = u * u;
                    double skyY = gy + 22.0D + (k % 5) * 3.2D;
                    double ex = f.x + Math.cos(ang) * rr;
                    double ez = f.z + Math.sin(ang) * rr;
                    double fx = ex + Math.sin(u * 4.0D + k * 1.1D) * 0.55D * (1.0D - u);
                    double fy = skyY + (gy + 0.45D - skyY) * uu;
                    double fz = ez + Math.cos(u * 3.2D + k * 0.7D) * 0.45D * (1.0D - u);
                    double fa = smooth01(u / 0.10D)
                            * (1.0D - smooth01((u - 0.82D) / 0.18D)) * areaA;
                    if (fa <= 0.01D) {
                        continue;
                    }
                    P head = new P(fx, fy, fz);
                    double tailLen = 2.2D + 1.8D * hr.next();
                    P tail = new P(fx - Math.sin(u * 4.0D + k) * 0.35D,
                            fy + tailLen, fz - Math.cos(u * 3.2D + k * 0.7D) * 0.28D);
                    drawBeam(vc, mat, cam, tail, head, 0.075D, BR, BG, BB,
                            (float) (0.30D * fa));
                    drawBeam(vc, mat, cam, tail, head, 0.028D, WR, WG, WB,
                            (float) (0.62D * fa));
                    if (k % 3 == 0) {
                        P uAx = new P(Math.cos(ang + time), 0.35D, Math.sin(ang + time));
                        P vAx = new P(-Math.sin(ang + time), 0.65D, Math.cos(ang + time));
                        P nAx = norm(cross(uAx, vAx), new P(0, 1, 0));
                        drawShard(vc, mat, cam, head, uAx, vAx, nAx,
                                0.16D + 0.10D * hr.next(),
                                (float) (0.70D * fa), f.seed + k * 13);
                    }
                    drawStarGlint(vc, mat, cam, head, 0.18D + 0.10D * hr.next(),
                            time * 4.0D + k, (float) (0.72D * fa), WR, WG, WB);
                }
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_ORBIT -> {
                // R1943：与 3D 预览同步——7 秒内错时凝现 48 片大小/位置分散的镜片，
                // 每片向区域内随机落点射出 2–3 道粗细不一的短促光束后消散。
                double scale = r / 33.0D;
                double sealFade = smooth01(age / 0.40D)
                        * (1.0D - smooth01((age - 5.5D) / 1.5D));
                if (sealFade > 0.004D) {
                    drawGroundMirrorSeal(vc, mat, f.x, gy, f.z, r, time * 0.26D,
                            (float) (0.90D * sealFade), f.seed);
                    drawGroundStarSeal(vc, mat, f.x, gy + 0.004D, f.z, r * 1.04D,
                            -time * 0.8D, (float) (0.76D * sealFade), f.seed + 3);
                    for (int k = 0; k < 2; k++) {
                        double d0 = k == 0 ? 0.02D : 0.24D;
                        double dl = k == 0 ? 1.45D : 1.55D;
                        double maxR = r * (k == 0 ? 1.45D : 1.28D);
                        double u = clamp01((age - d0) / dl);
                        if (u > 0.0D && u < 1.0D) {
                            double rr = maxR * easeOutCubic(u);
                            float ra = smooth01(u / 0.08D)
                                    * (1.0F - smooth01((u - 0.15D) / 0.85D));
                            drawGroundRing(vc, mat, f.x, gy + 0.03D, f.z, rr, 0.055D, 44,
                                    k == 0 ? WR : BR, k == 0 ? WG : BG, k == 0 ? WB : BB,
                                    (float) (sealFade * ra * (k == 0 ? 0.60D : 0.46D)), time);
                        }
                    }
                    for (int k = 0; k < 14; k++) {
                        Rng dr = new Rng(f.seed * 31L + 14 + k * 53L);
                        double da = k * 2.399963D + 0.4D + time * 0.12D;
                        double drr = r * (0.42D + (k % 4) * 0.15D);
                        double dustY = gy + (8.0D + (k % 5) * 8.0D) * scale
                                + 0.30D * Math.sin(time * 1.1D + k * 0.73D);
                        P dp = new P(f.x + Math.cos(da) * drr, dustY, f.z + Math.sin(da) * drr);
                        float daa = (float) (sealFade * 0.55D
                                * (0.7D + 0.3D * Math.sin(time * 3.0D + k * 0.73D)));
                        if (k % 3 == 0) {
                            drawStarGlint(vc, mat, cam, dp,
                                    (0.18D + (k % 3) * 0.05D) * (0.8D + 0.25D * dr.next()),
                                    time * 3.0D + k, daa, WR, WG, WB);
                        } else {
                            drawStarGlint(vc, mat, cam, dp, 0.16D + 0.04D * (k % 3),
                                    -time * 2.0D + k, daa * 0.8F, BR, BG, BB);
                        }
                    }
                }
                int count = 48;
                for (int i = 0; i < count; i++) {
                    double spawn = 0.15D + 5.40D * i / (count - 1.0D);
                    double ma = age - spawn;
                    if (ma < 0.0D) {
                        continue;
                    }
                    Rng rng = new Rng(f.seed * 97L + 7000L + i * 97L);
                    double baseAng = i * 2.399963229728653D + 0.35D
                            + (rng.next() - 0.5D) * 0.16D;
                    double ringFrac = (((i * 7) % 16) + 0.5D) / 16.0D;
                    double baseR = r * Math.sqrt(Math.max(0.01D,
                            ringFrac + (rng.next() - 0.5D) * 0.035D)) * 0.98D;
                    double baseY = gy + (43.0D + rng.next() * 19.0D) * scale;
                    double targetAng = i * 2.399963229728653D + 1.9D
                            + (rng.next() - 0.5D) * 0.5D;
                    double targetR = r * Math.sqrt((((i * 3) % 12) + 0.5D) / 12.0D) * 0.95D;
                    P target0 = new P(f.x + Math.cos(targetAng) * targetR, gy + 0.05D,
                            f.z + Math.sin(targetAng) * targetR);
                    double fireDelay = 0.10D + rng.next() * 0.08D;
                    double beamDur = 0.18D + rng.next() * 0.10D;
                    double hold = fireDelay + beamDur;
                    double fadeDur = 0.18D + rng.next() * 0.08D;
                    double mlife = hold + fadeDur;
                    if (ma >= mlife) {
                        continue;
                    }
                    int beamCount = i % 5 == 0 ? 3 : 2;
                    double[] beamTgtAng = new double[beamCount];
                    double[] beamTgtR = new double[beamCount];
                    double[] beamDurMul = new double[beamCount];
                    double[] beamThick = new double[beamCount];
                    for (int j = 0; j < beamCount; j++) {
                        if (j == 0) {
                            beamTgtAng[j] = targetAng;
                            beamTgtR[j] = targetR;
                        } else {
                            beamTgtAng[j] = targetAng + j * 2.1D
                                    + (rng.next() - 0.5D) * 0.45D;
                            beamTgtR[j] = r * Math.sqrt(((((i * 3) + j * 5) % 12) + 0.5D)
                                    / 12.0D) * 0.95D;
                        }
                        double thickness = rng.next();
                        double beamRadius = thickness < 0.36D ? 0.18D + rng.next() * 0.14D
                                : thickness < 0.72D ? 0.42D + rng.next() * 0.24D
                                : 0.85D + rng.next() * 0.40D;
                        beamThick[j] = Math.max(0.022D, beamRadius * scale);
                        beamDurMul[j] = j == 0 ? 1.0D : 0.82D;
                    }
                    double sizeRoll = rng.next();
                    double mirrorScale = sizeRoll < 0.34D ? 0.62D + rng.next() * 0.20D
                            : sizeRoll < 0.70D ? 0.94D + rng.next() * 0.24D
                            : 1.34D + rng.next() * 0.36D;
                    double spin = (rng.next() - 0.5D) * 0.5D;
                    double driftAng = (rng.next() - 0.5D) * 0.25D;
                    double driftY = (rng.next() - 0.5D) * 2.0D * scale;
                    double phase = rng.next() * Math.PI * 2.0D;
                    double appear = smooth01(ma / 0.13D);
                    double fadeOut = 1.0D - smooth01((ma - hold) / fadeDur);
                    double alpha = appear * fadeOut;
                    if (alpha <= 0.005D) {
                        continue;
                    }
                    double ang = baseAng + driftAng * ma;
                    P mirror = new P(
                            f.x + Math.cos(ang) * baseR,
                            baseY + driftY * (ma / mlife) + 0.12D * Math.sin(ma * 5.0D + phase),
                            f.z + Math.sin(ang) * baseR);
                    double sizePop = 0.55D + 0.45D * easeOutCubic(Math.min(1.0D, ma / 0.16D));
                    double mscale = sizePop * (0.85D + 0.15D * fadeOut);
                    P normal = norm(sub(target0, mirror), new P(0.0D, -1.0D, 0.0D));
                    P right = norm(cross(new P(0.0D, 1.0D, 0.0D), normal),
                            new P(1.0D, 0.0D, 0.0D));
                    P up = norm(cross(normal, right), new P(0.0D, 0.0D, 1.0D));
                    double sp = spin + ma * 0.6D;
                    double cs = Math.cos(sp), sn = Math.sin(sp);
                    P rr = add(scale(right, cs), scale(up, sn));
                    P uu = add(scale(right, -sn), scale(up, cs));
                    drawMirrorPanel(vc, mat, cam, mirror, rr, uu, normal,
                            5.0D * mirrorScale * scale * mscale,
                            7.4D * mirrorScale * scale * mscale,
                            (float) alpha, time, f.seed + i * 31);
                    double starBase = (2.6D + (i % 5) * 0.2D) * scale * 0.8D;
                    drawStarGlint(vc, mat, cam, mirror,
                            Math.max(0.06D, starBase) * (0.85D + 0.25D * Math.sin(ma * 9.0D + phase)),
                            time * 3.0D + i, (float) (0.66D * alpha), WR, WG, WB);
                    drawStarGlint(vc, mat, cam, mirror,
                            Math.max(0.10D, 6.5D * scale * 0.5D),
                            -time * 1.3D + i, (float) (0.15D * alpha), BR, BG, BB);
                    for (int j = 0; j < beamCount; j++) {
                        double fireAge = ma - fireDelay;
                        double bdur = beamDur * beamDurMul[j];
                        if (fireAge < 0.0D || fireAge >= bdur + 0.30D) {
                            continue;
                        }
                        P tgt = new P(f.x + Math.cos(beamTgtAng[j]) * beamTgtR[j], gy + 0.05D,
                                f.z + Math.sin(beamTgtAng[j]) * beamTgtR[j]);
                        double beamAlpha = 0.0D;
                        if (fireAge < bdur) {
                            double u = fireAge / bdur;
                            beamAlpha = smooth01(u / 0.12D)
                                    * (1.0D - smooth01((u - 0.55D) / 0.45D));
                        }
                        if (beamAlpha > 0.003D) {
                            P src = add(mirror, scale(normal, 0.05D));
                            float ba = (float) (alpha * beamAlpha);
                            double th = beamThick[j];
                            drawBeam(vc, mat, cam, src, tgt, th * 2.1D, BR, BG, BB, ba * 0.24F);
                            drawBeam(vc, mat, cam, src, tgt, th * 1.05D, 0.66F, 0.86F, 1.0F,
                                    ba * 0.56F);
                            drawBeam(vc, mat, cam, src, tgt, th * 0.46D, WR, WG, WB, ba * 0.94F);
                        }
                        double iu = clamp01(fireAge / (bdur + 0.32D));
                        if (iu > 0.0D && iu < 1.0D) {
                            double irr = r * 0.34D * (0.25D + 0.75D * easeOutCubic(iu));
                            drawGroundRing(vc, mat, tgt.x, gy + 0.04D, tgt.z, irr,
                                    0.035D, 22, WR, WG, WB,
                                    (float) (alpha * (1.0F - smooth01(iu)) * 0.55D), time + j);
                        }
                        double imp = fireAge >= 0.0D && fireAge < bdur
                                ? smooth01(fireAge / 0.06D)
                                * (1.0D - smooth01((fireAge - 0.12D)
                                / Math.max(0.08D, bdur - 0.05D)))
                                : 0.0D;
                        if (imp > 0.01D) {
                            double isz = (3.6D + (i % 4) * 0.2D) * scale * 0.8D;
                            drawStarGlint(vc, mat, cam, new P(tgt.x, gy + 0.12D, tgt.z),
                                    Math.max(0.08D, isz) * (0.7D + 0.5D * imp),
                                    time * 4.0D + i + j,
                                    (float) (0.78D * alpha * imp), WR, WG, WB);
                        }
                    }
                }
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_WARN -> {
                // R1943：星莲终审前段——大范围领域展开，约 2 秒内错时凝现 30 片大小不一的
                // 镜片并持续射出短促光束；所有镜片消散后场结束，由 FX_STYLE_ANGEL_VERDICT 接天罚巨束。
                double life = Math.max(0.5D, f.c * 0.05D);
                double scale = r / 86.0D;
                double domainA = smooth01(age / 0.35D)
                        * (1.0D - smooth01((age - (life - 0.18D)) / 0.18D));
                if (domainA > 0.004D) {
                    drawGroundLotusSeal(vc, mat, f.x, gy, f.z, r, time * 0.30D,
                            (float) (0.95D * domainA), true, f.seed);
                    drawGroundStarSeal(vc, mat, f.x, gy + 0.004D, f.z, r * 1.04D,
                            -time * 0.8D, (float) (0.78D * domainA), f.seed + 5);
                    drawGroundMirrorSeal(vc, mat, f.x, gy + 0.008D, f.z, r * 1.06D,
                            time * 0.55D, (float) (0.66D * domainA), f.seed + 9);
                    for (int k = 0; k < 2; k++) {
                        double d0 = k == 0 ? 0.04D : 0.28D;
                        double dl = k == 0 ? 1.5D : 1.6D;
                        double maxR = r * (k == 0 ? 1.35D : 1.15D);
                        double u = clamp01((age - d0) / dl);
                        if (u > 0.0D && u < 1.0D) {
                            double rr = maxR * easeOutCubic(u);
                            float ra = smooth01(u / 0.08D)
                                    * (1.0F - smooth01((u - 0.15D) / 0.85D));
                            drawGroundRing(vc, mat, f.x, gy + 0.04D, f.z, rr, 0.06D, 52,
                                    k == 0 ? WR : BR, k == 0 ? WG : BG, k == 0 ? WB : BB,
                                    (float) (domainA * ra * (k == 0 ? 0.62D : 0.46D)), time);
                        }
                    }
                    for (int k = 0; k < 24; k++) {
                        double da = k * 2.399963D + 0.4D + time * 0.10D;
                        double drr = r * (0.35D + (k % 5) * 0.14D);
                        double dustY = gy + (10.0D + (k % 5) * 10.0D) * scale
                                + 0.34D * Math.sin(time * 1.1D + k * 0.73D);
                        P dp = new P(f.x + Math.cos(da) * drr, dustY, f.z + Math.sin(da) * drr);
                        float daa = (float) (domainA * 0.55D
                                * (0.7D + 0.3D * Math.sin(time * 3.0D + k * 0.73D)));
                        boolean white = k % 3 == 0;
                        drawStarGlint(vc, mat, cam, dp, 0.14D + 0.05D * (k % 3),
                                time * 3.0D + k, white ? daa : daa * 0.8F,
                                white ? WR : BR, white ? WG : BG, white ? WB : BB);
                    }
                }
                int count = 30;
                double spawnStart = 0.30D;
                double spawnEnd = 1.58D;
                for (int i = 0; i < count; i++) {
                    double spawn = spawnStart + (spawnEnd - spawnStart) * i / (count - 1.0D);
                    double ma = age - spawn;
                    if (ma < 0.0D) {
                        continue;
                    }
                    Rng rng = new Rng(f.seed * 131L + 9000L + i * 131L);
                    double baseAng = i * 2.399963229728653D + 0.7D
                            + (rng.next() - 0.5D) * 0.18D;
                    double ringFrac = (((i * 7) % 16) + 0.5D) / 16.0D;
                    double baseR = r * Math.sqrt(Math.max(0.01D,
                            ringFrac + (rng.next() - 0.5D) * 0.04D)) * 0.94D;
                    double baseY = gy + (60.0D + rng.next() * 30.0D) * scale;
                    double fireDelay = 0.07D + rng.next() * 0.05D;
                    double beamDur = 0.14D + rng.next() * 0.07D;
                    double hold = fireDelay + beamDur;
                    double fadeDur = 0.11D + rng.next() * 0.05D;
                    double mlife = hold + fadeDur;
                    if (ma >= mlife) {
                        continue;
                    }
                    int beamCount = i % 4 == 0 ? 3 : 2;
                    double[] beamTgtAng = new double[beamCount];
                    double[] beamTgtR = new double[beamCount];
                    double[] beamThick = new double[beamCount];
                    double[] beamDurMul = new double[beamCount];
                    for (int j = 0; j < beamCount; j++) {
                        beamTgtAng[j] = i * 2.399963229728653D + 1.2D + j * 2.2D
                                + (rng.next() - 0.5D) * 0.4D;
                        beamTgtR[j] = r * Math.sqrt(((((i * 3) + j * 5) % 14) + 0.5D)
                                / 14.0D) * 0.94D;
                        double thickness = rng.next();
                        double beamRadius = thickness < 0.38D ? 0.18D + rng.next() * 0.14D
                                : thickness < 0.74D ? 0.42D + rng.next() * 0.24D
                                : 0.85D + rng.next() * 0.38D;
                        beamThick[j] = Math.max(0.022D, beamRadius * scale);
                        beamDurMul[j] = j == 0 ? 1.0D : 0.82D;
                    }
                    double sizeRoll = rng.next();
                    double mirrorScale = sizeRoll < 0.34D ? 0.45D + rng.next() * 0.20D
                            : sizeRoll < 0.72D ? 0.85D + rng.next() * 0.28D
                            : 1.35D + rng.next() * 0.55D;
                    double spin = (rng.next() - 0.5D) * 0.5D;
                    double driftAng = (rng.next() - 0.5D) * 0.18D;
                    double driftY = (rng.next() - 0.5D) * 2.4D * scale;
                    double phase = rng.next() * Math.PI * 2.0D;
                    double appear = smooth01(ma / 0.10D);
                    double fadeOut = 1.0D - smooth01((ma - hold) / fadeDur);
                    double alpha = appear * fadeOut;
                    if (alpha <= 0.005D) {
                        continue;
                    }
                    double ang = baseAng + driftAng * ma;
                    P mirror = new P(
                            f.x + Math.cos(ang) * baseR,
                            baseY + driftY * (ma / mlife) + 0.14D * Math.sin(ma * 5.0D + phase),
                            f.z + Math.sin(ang) * baseR);
                    double sizePop = 0.50D + 0.50D * easeOutCubic(Math.min(1.0D, ma / 0.12D));
                    double mscale = sizePop * (0.85D + 0.15D * fadeOut);
                    P aim = new P(f.x + Math.cos(beamTgtAng[0]) * beamTgtR[0], gy + 0.05D,
                            f.z + Math.sin(beamTgtAng[0]) * beamTgtR[0]);
                    P normal = norm(sub(aim, mirror), new P(0.0D, -1.0D, 0.0D));
                    P right = norm(cross(new P(0.0D, 1.0D, 0.0D), normal),
                            new P(1.0D, 0.0D, 0.0D));
                    P up = norm(cross(normal, right), new P(0.0D, 0.0D, 1.0D));
                    double sp = spin + ma * 0.6D;
                    double cs = Math.cos(sp), sn = Math.sin(sp);
                    P rr = add(scale(right, cs), scale(up, sn));
                    P uu = add(scale(right, -sn), scale(up, cs));
                    drawMirrorPanel(vc, mat, cam, mirror, rr, uu, normal,
                            6.2D * mirrorScale * scale * mscale,
                            9.0D * mirrorScale * scale * mscale,
                            (float) alpha, time, f.seed + i * 37);
                    double starBase = (2.8D + (i % 5) * 0.2D) * scale * 0.8D;
                    drawStarGlint(vc, mat, cam, mirror,
                            Math.max(0.06D, starBase) * (0.85D + 0.25D * Math.sin(ma * 9.0D + phase)),
                            time * 3.0D + i, (float) (0.66D * alpha), WR, WG, WB);
                    drawStarGlint(vc, mat, cam, mirror,
                            Math.max(0.10D, 7.0D * scale * 0.5D),
                            -time * 1.3D + i, (float) (0.15D * alpha), BR, BG, BB);
                    for (int j = 0; j < beamCount; j++) {
                        double fireAge = ma - fireDelay;
                        double bdur = beamDur * beamDurMul[j];
                        if (fireAge < 0.0D || fireAge >= bdur + 0.28D) {
                            continue;
                        }
                        P tgt = new P(f.x + Math.cos(beamTgtAng[j]) * beamTgtR[j], gy + 0.05D,
                                f.z + Math.sin(beamTgtAng[j]) * beamTgtR[j]);
                        double beamAlpha = 0.0D;
                        if (fireAge < bdur) {
                            double u = fireAge / bdur;
                            beamAlpha = smooth01(u / 0.12D)
                                    * (1.0D - smooth01((u - 0.55D) / 0.45D));
                        }
                        if (beamAlpha > 0.003D) {
                            P src = add(mirror, scale(normal, 0.05D));
                            float ba = (float) (alpha * beamAlpha);
                            double th = beamThick[j];
                            drawBeam(vc, mat, cam, src, tgt, th * 2.1D, BR, BG, BB, ba * 0.24F);
                            drawBeam(vc, mat, cam, src, tgt, th * 1.05D, 0.66F, 0.86F, 1.0F,
                                    ba * 0.56F);
                            drawBeam(vc, mat, cam, src, tgt, th * 0.46D, WR, WG, WB, ba * 0.94F);
                        }
                        double iu = clamp01(fireAge / (bdur + 0.28D));
                        if (iu > 0.0D && iu < 1.0D) {
                            double irr = r * 0.30D * (0.25D + 0.75D * easeOutCubic(iu));
                            drawGroundRing(vc, mat, tgt.x, gy + 0.04D, tgt.z, irr,
                                    0.035D, 22, WR, WG, WB,
                                    (float) (alpha * (1.0F - smooth01(iu)) * 0.55D), time + j);
                        }
                        double imp = fireAge >= 0.0D && fireAge < bdur
                                ? smooth01(fireAge / 0.05D)
                                * (1.0D - smooth01((fireAge - 0.10D)
                                / Math.max(0.07D, bdur - 0.04D)))
                                : 0.0D;
                        if (imp > 0.01D) {
                            double isz = (3.8D + (i % 4) * 0.2D) * scale * 0.8D;
                            drawStarGlint(vc, mat, cam, new P(tgt.x, gy + 0.12D, tgt.z),
                                    Math.max(0.08D, isz) * (0.7D + 0.55D * imp),
                                    time * 4.0D + i + j,
                                    (float) (0.78D * alpha * imp), WR, WG, WB);
                        }
                    }
                }
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_CHARGE -> {
                // R1950：星莲终审 3 秒蓄力（施术者处）：双镜环旋转、镜片星屑向星核汇聚、
                // 细光柱与星核增幅；不绘制白莲。
                double life = Math.max(0.5D, f.c * 0.05D);
                double chargeA = smooth01(age / 0.28D)
                        * (1.0D - smooth01((age - (life - 0.25D)) / 0.25D));
                if (chargeA <= 0.004D) {
                    return;
                }
                double prog = clamp01(age / Math.max(0.1D, life));
                double cy = gy + 1.72D;
                P center = new P(f.x, cy, f.z);
                for (int k = 0; k < 2; k++) {
                    double a = time * (k == 0 ? 0.9D : -0.7D) + k * 1.57D;
                    P n = new P(Math.cos(a), 0.18D * Math.sin(time * 1.3D + k), Math.sin(a));
                    double rr = 1.55D + 0.16D * Math.sin(time * 2.1D + k) + 0.25D * prog;
                    drawShockRing(vc, mat, cam, center, n,
                            rr * (k == 0 ? 2.0D : 1.56D), 0.055D, 42,
                            k == 0 ? WR : BR, k == 0 ? WG : BG, k == 0 ? WB : BB,
                            (float) (0.72D * chargeA), time * (k == 0 ? 1.2D : -1.4D));
                    drawShockRing(vc, mat, cam, center, n,
                            rr * (k == 0 ? 2.50D : 2.04D), 0.035D, 36,
                            BR, BG, BB, (float) (0.46D * chargeA), -time * 1.0D + k);
                }
                for (int k = 0; k < 16; k++) {
                    Rng cr = new Rng(f.seed * 37L + k * 53L + 11L);
                    double ang = k * 0.72D + time * (0.45D + (k % 3) * 0.14D);
                    double cycle = 1.1D + cr.next() * 0.5D;
                    double u = ((age * 0.85D + cr.next() * cycle) % cycle) / cycle;
                    double in = 1.0D - u;
                    double rr = 0.35D + 2.8D * in;
                    double yy = cy + Math.sin(k * 1.7D + time * 1.1D) * 0.95D * in
                            + 0.35D * Math.sin(time * 2.6D + k);
                    P p = new P(f.x + Math.cos(ang) * rr, yy, f.z + Math.sin(ang) * rr);
                    P radial = new P(Math.cos(ang), 0.0D, Math.sin(ang));
                    P tangent = new P(-Math.sin(ang), 0.0D, Math.cos(ang));
                    P up = new P(0.0D, 1.0D, 0.0D);
                    if (k % 3 == 0) {
                        drawShard(vc, mat, cam, p, tangent, up, radial,
                                0.20D + 0.06D * cr.next(),
                                (float) (0.76D * chargeA * (0.35D + 0.65D * u)),
                                f.seed + k * 17);
                    } else {
                        drawStarGlint(vc, mat, cam, p, 0.14D + 0.08D * cr.next(),
                                time * 3.4D + k,
                                (float) (0.62D * chargeA * (0.25D + 0.75D * u)),
                                k % 4 == 0 ? LR : WR, k % 4 == 0 ? LG : WG,
                                k % 4 == 0 ? LB : WB);
                    }
                }
                double core = 0.42D + 0.38D * Math.pow(prog, 1.15D);
                drawStarGlint(vc, mat, cam, center,
                        core * (0.88D + 0.12D * Math.sin(time * 5.0D)),
                        time * 3.6D, (float) (0.86D * chargeA), WR, WG, WB);
                drawStarGlint(vc, mat, cam, center, core * 0.52D,
                        -time * 4.4D, (float) (0.80D * chargeA), LR, LG, LB);
                drawPillar(vc, mat, cam, new P(f.x, gy + 0.05D, f.z),
                        1.4D + 2.6D * prog, 0.06D + 0.05D * prog,
                        (float) (0.42D * chargeA), time);
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_ULTIMATE_WARN -> {
                // R1966：切磋大招 10 秒蓄力期间的落点红色警告圈。
                double appear = smooth01(age / 0.22D);
                double pulse = 0.5D + 0.5D * Math.sin(time * 5.0D);
                float warnA = (float) (appear * (0.64D + 0.20D * pulse));
                float hotA = (float) (appear * (0.34D + 0.30D * pulse));
                drawGroundRing(vc, mat, f.x, gy + 0.035D, f.z, r,
                        Math.max(0.09D, r * 0.006D), 64,
                        WARN_R, WARN_G, WARN_B, warnA, time * 0.35D);
                drawDashedGroundRing(vc, mat, f.x, gy + 0.042D, f.z, r * 0.84D,
                        Math.max(0.055D, r * 0.004D), 36,
                        WARN_R, WARN_G, WARN_B, warnA * 0.82F, -time * 0.55D);
                double cycle = 1.35D;
                double cu = (age % cycle) / cycle;
                double cr = r * (1.24D - 0.24D * easeOutCubic(cu));
                drawGroundRing(vc, mat, f.x, gy + 0.048D, f.z, cr,
                        Math.max(0.055D, r * 0.0045D), 48,
                        WARN_HOT_R, WARN_HOT_G, WARN_HOT_B,
                        (float) ((1.0D - cu) * 0.72D * appear), time * 1.2D);
                for (int i = 0; i < 8; i++) {
                    double ang = i * Math.PI / 4.0D + time * 0.18D;
                    double r0 = r * 0.90D;
                    double r1 = r * 1.035D;
                    drawFlatBeam(vc, mat,
                            new P(f.x + Math.cos(ang) * r0, gy + 0.050D,
                                    f.z + Math.sin(ang) * r0),
                            new P(f.x + Math.cos(ang) * r1, gy + 0.050D,
                                    f.z + Math.sin(ang) * r1),
                            Math.max(0.035D, r * 0.0035D),
                            WARN_HOT_R, WARN_HOT_G, WARN_HOT_B, hotA);
                }
                drawSoftSprite(mat, cam, new P(f.x, gy + 0.18D, f.z),
                        Math.max(0.9D, r * 0.075D), UV_GLOW,
                        WARN_R, WARN_G, WARN_B,
                        (float) (0.34D * appear * (0.65D + 0.35D * pulse)));
                drawStarGlint(vc, mat, cam, new P(f.x, gy + 0.22D, f.z),
                        Math.max(0.35D, r * 0.022D), time * 2.4D,
                        (float) (0.55D * appear), WARN_HOT_R, WARN_HOT_G, WARN_HOT_B);
            }
            case AngelStateNetworking.FX_FIELD_ANGEL_PILLAR_WARN -> {
                double delay = Math.max(0.2D, f.c * 0.05D);
                double prog = clamp01(age / delay);
                drawGroundLotusSeal(vc, mat, f.x, gy, f.z, r, time * 0.45D,
                        0.95F, true, f.seed);
                double inner = r * (1.0D - 0.86D * prog);
                drawGroundRing(vc, mat, f.x, gy + 0.04D, f.z, Math.max(0.12D, inner),
                        0.045D, 32, WR, WG, WB, (float) (0.50D + 0.25D * prog), time * 1.4D);
                drawPillar(vc, mat, cam, new P(f.x, gy + 0.05D, f.z),
                        1.3D + 1.8D * prog, 0.10D + 0.04D * prog, 0.56F, time);
                drawStarGlint(vc, mat, cam, new P(f.x, gy + 0.45D, f.z),
                        0.35D + 0.22D * prog, time * 3.0D, 0.74F, WR, WG, WB);
            }
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------ projectiles

    /** R1961：与服务器 AngelSpellSchool.seaSeedPoint 同式的万莲华海种子抛洒曲线。 */
    private static P seaSeedPoint(P start, P end, double u, int seed) {
        double dx = end.x - start.x;
        double dz = end.z - start.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double side = (seed & 1) == 0 ? 1.0D : -1.0D;
        double bend = side * (0.08D * horiz + 1.2D + ((seed >>> 2) & 3) * 0.7D);
        double px = horiz > 1.0E-4D ? -dz / horiz : Math.cos(seed * 0.7D);
        double pz = horiz > 1.0E-4D ? dx / horiz : Math.sin(seed * 0.7D);
        double lift = -0.4D + ((seed >>> 4) & 3) * 0.7D;
        double cx = start.x + dx * 0.62D + px * bend;
        double cy = start.y + lift;
        double cz = start.z + dz * 0.62D + pz * bend;
        double om = 1.0D - u;
        double a = om * om;
        double b = 2.0D * om * u;
        double c = u * u;
        return new P(a * start.x + b * cx + c * end.x,
                a * start.y + b * cy + c * end.y,
                a * start.z + b * cz + c * end.z);
    }

    private static void drawProj(ProjFx p, VertexConsumer vc, Matrix4f mat, P cam, long now) {
        double dx = p.ex - cam.x, dy = p.ey - cam.y, dz = p.ez - cam.z;
        // R1954：镜光贯空射程无限，末端可能远在视野外，但光束本身可能正从镜头旁经过，不能按末端点整段剔除。
        if (p.style != AngelStateNetworking.FX_PROJ_ANGEL_LANCE
                && dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR * 1.3D) {
            return;
        }
        double age = (now - p.startMs) / 1000.0D;
        double flightSec = p.flight * 0.05D;
        double t = clamp01(age / flightSec);
        double fade = age > flightSec ? Math.max(0.0D, 1.0D - (age - flightSec) / 0.42D) : 1.0D;
        P start = new P(p.sx, p.sy, p.sz);
        P end = new P(p.ex, p.ey, p.ez);
        P dir = norm(sub(end, start), new P(0, 0, 1));
        P head = lerp(start, end, t);
        double time = now / 1000.0D;
        switch (p.style) {
            case AngelStateNetworking.FX_PROJ_ANGEL_LOTUS -> {
                // R1951：白莲绽放——大颗移动白莲，白蓝柔光包裹 + 星屑拖尾
                P side = norm(cross(dir, new P(0, 1, 0)), new P(1, 0, 0));
                P up = norm(cross(side, dir), new P(0, 1, 0));
                P tail = lerp(start, head, Math.max(0.0D, t - 0.42D));
                drawBeam(vc, mat, cam, tail, head, 0.24D, BR, BG, BB,
                        (float) (0.22D * fade));
                drawBeam(vc, mat, cam, tail, head, 0.085D, 0.78F, 0.92F, 1.0F,
                        (float) (0.52D * fade));
                drawBeam(vc, mat, cam, tail, head, 0.030D, WR, WG, WB,
                        (float) (0.82D * fade));
                drawSoftSprite(mat, cam, head, 2.85D, UV_GLOW,
                        0.78F, 0.92F, 1.0F, (float) (0.62D * fade));
                drawSoftSprite(mat, cam, head, 2.15D, UV_GLINT,
                        0.86F, 0.95F, 1.0F, (float) (0.46D * fade));
                double la = Math.min(Math.max(age, 0.0D),
                        LOTUS_BLOOM + LOTUS_HOLD - 0.08D);
                double spin = time * 2.6D + p.seed;
                drawLotus(vc, mat, cam, head, la, 1.70D, spin,
                        0.15D * Math.sin(time * 2.0D), 0.09D, 0,
                        (float) (0.98D * fade), p.seed);
                for (int k = 0; k < 7; k++) {
                    double u = Math.max(0.0D, t - k * 0.055D);
                    P q = lerp(start, head, u);
                    double off = Math.sin(u * Math.PI * 3.0D + time * 5.0D + k) * 0.22D;
                    P qq = add(q, add(scale(side, off), scale(up, off * 0.55D)));
                    drawStarGlint(vc, mat, cam, qq, 0.20D - 0.018D * k,
                            time * 4.0D + k + p.seed,
                            (float) ((0.62D - 0.06D * k) * fade),
                            k % 2 == 0 ? WR : LR, k % 2 == 0 ? WG : LG,
                            k % 2 == 0 ? WB : LB);
                }
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_PETAL -> {
                // R1961：万莲华海抛洒的莲种——沿与服务器一致的随机抛洒曲线 + 缩小种子 + 冰白淡蓝短拖尾。
                P seedPos = seaSeedPoint(start, end, t, p.seed);
                P tailPos = seaSeedPoint(start, end, Math.max(0.0D, t - 0.12D), p.seed);
                drawBeam(vc, mat, cam, tailPos, seedPos, 0.025D, SR, SG, SB,
                        (float) (0.16D * fade));
                for (int k = 1; k <= 4; k++) {
                    double u = Math.max(0.0D, t - 0.028D * k);
                    P q = seaSeedPoint(start, end, u, p.seed);
                    drawSoftSprite(mat, cam, q, 0.17D - 0.025D * k, UV_GLOW,
                            SR, SG, SB, (float) ((0.34D - 0.055D * k) * fade));
                }
                drawSeed(vc, mat, cam, seedPos, 0.32D,
                        time * 1.9D + p.seed * 1.7D,
                        (float) (0.96D * fade), p.seed);
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_LANCE -> {
                // R1953：镜光贯空只绘制一道单向长激光（蓝晕/白芯/纯白芯三层直光束），无环/星芒/碎片。
                drawBeam(vc, mat, cam, start, head, 0.18D, BR, BG, BB, (float) (0.32D * fade));
                drawBeam(vc, mat, cam, start, head, 0.075D, WR, WG, WB, (float) (0.82D * fade));
                drawBeam(vc, mat, cam, start, head, 0.028D, 1.0F, 1.0F, 1.0F, (float) (0.96D * fade));
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_SHARD -> {
                P side = norm(cross(dir, new P(0, 1, 0)), new P(1, 0, 0));
                P up = norm(cross(side, dir), new P(0, 1, 0));
                double spin = time * 9.0D + p.seed;
                P uAx = add(scale(side, Math.cos(spin)), scale(up, Math.sin(spin)));
                P vAx = add(scale(side, -Math.sin(spin)), scale(up, Math.cos(spin)));
                P nAx = norm(cross(uAx, vAx), dir);
                P tail = lerp(start, head, Math.max(0.0D, t - 0.30D));
                drawBeam(vc, mat, cam, tail, head, 0.090D, BR, BG, BB, (float) (0.48D * fade));
                drawBeam(vc, mat, cam, tail, head, 0.034D, WR, WG, WB, (float) (0.80D * fade));
                for (int k = 0; k < 4; k++) {
                    double u = Math.max(0.0D, t - k * 0.06D);
                    P q = lerp(start, head, u);
                    drawStarGlint(vc, mat, cam, q, 0.18D + 0.05D * k,
                            time * 3.0D + k + p.seed, (float) ((0.62D - 0.10D * k) * fade),
                            k % 2 == 0 ? WR : BR, k % 2 == 0 ? WG : BG,
                            k % 2 == 0 ? WB : BB);
                }
                drawShard(vc, mat, cam, head, uAx, vAx, nAx, 0.78D,
                        (float) (0.92D * fade), p.seed);
                drawStarGlint(vc, mat, cam, head, 0.44D, spin * 0.7D,
                        (float) (0.76D * fade), WR, WG, WB);
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_SEED -> {
                // R1961：主白莲射出的大莲种——缩小种子本体 + 冰白淡蓝短柔拖尾。
                P tail = lerp(start, head, Math.max(0.0D, t - 0.14D));
                drawBeam(vc, mat, cam, tail, head, 0.035D, SR, SG, SB,
                        (float) (0.18D * fade));
                for (int k = 1; k <= 5; k++) {
                    double u = Math.max(0.0D, t - 0.032D * k);
                    P q = lerp(start, head, u);
                    double wob = Math.sin(u * Math.PI * 2.0D + time * 6.0D + p.seed) * 0.05D;
                    q = add(q, new P(wob, wob * 0.4D, wob * 0.6D));
                    drawSoftSprite(mat, cam, q, 0.19D - 0.028D * k, UV_GLOW,
                            SR, SG, SB, (float) ((0.34D - 0.05D * k) * fade));
                }
                drawSeed(vc, mat, cam, head, 0.42D,
                        time * 2.1D + p.seed * 1.3D,
                        (float) (0.98D * fade), p.seed);
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_METEOR -> {
                // R1958：星镜追踪雨流星——可见镜片本体（镜面朝向镜头、沿速度长轴倾斜），
                // 不再用侧立镜片 + 长针尾画成一条线。
                P dirN = norm(dir, new P(0.0D, -1.0D, 0.0D));
                P toCam = norm(sub(cam, head), new P(0.0D, 0.0D, 1.0D));
                P side = cross(dirN, toCam);
                if (len(side) < 1.0E-4D) {
                    side = cross(dirN, new P(1.0D, 0.0D, 0.0D));
                }
                if (len(side) < 1.0E-4D) {
                    side = new P(1.0D, 0.0D, 0.0D);
                }
                side = norm(side, new P(1.0D, 0.0D, 0.0D));
                P normal = norm(cross(side, dirN), toCam);
                double tilt = 0.32D * Math.sin(time * 3.4D + p.seed * 0.7D);
                P tiltRight = add(scale(side, Math.cos(tilt)), scale(normal, Math.sin(tilt)));
                P tail = lerp(start, head, Math.max(0.0D, t - 0.10D));
                drawBeam(vc, mat, cam, tail, head, 0.055D, BR, BG, BB,
                        (float) (0.22D * fade));
                for (int k = 1; k <= 3; k++) {
                    double u = Math.max(0.0D, t - 0.05D * k);
                    P q = lerp(start, head, u);
                    drawSoftSprite(mat, cam, q, 0.36D - 0.07D * k, UV_GLOW,
                            BR, BG, BB, (float) ((0.30D - 0.07D * k) * fade));
                }
                drawMirrorPanel(vc, mat, cam, head, tiltRight, dirN, normal,
                        0.44D, 0.74D, (float) (0.96D * fade), time, p.seed);
            }
            case AngelStateNetworking.FX_PROJ_ANGEL_STAR -> {
                P tail = lerp(start, head, Math.max(0.0D, t - 0.35D));
                drawBeam(vc, mat, cam, tail, head, 0.055D, BR, BG, BB, (float) (0.40D * fade));
                drawBeam(vc, mat, cam, tail, head, 0.020D, WR, WG, WB, (float) (0.74D * fade));
                drawStarGlint(vc, mat, cam, head, 0.42D, time * 5.0D + p.seed,
                        (float) (0.88D * fade), WR, WG, WB);
                drawStarGlint(vc, mat, cam, head, 0.22D, -time * 6.0D,
                        (float) (0.64D * fade), BR, BG, BB);
            }
            default -> drawStarGlint(vc, mat, cam, head, 0.28D, time * 4.0D,
                    (float) (0.65D * fade), WR, WG, WB);
        }
    }

    // ------------------------------------------------------------------ impacts

    private static void drawImpact(ImpactFx i, VertexConsumer vc, Matrix4f mat, P cam, long now) {
        double dx = i.x - cam.x, dy = i.y - cam.y, dz = i.z - cam.z;
        if (dx * dx + dy * dy + dz * dz > VIEW_LIMIT_SQR) {
            return;
        }
        double dur = impactDuration(i);
        double age = (now - i.startMs) / 1000.0D;
        if (age < 0.0D || age >= dur) {
            return;
        }
        double t = age / dur;
        boolean trapStyle = i.style == AngelStateNetworking.FX_STYLE_ANGEL_SEA_TRAP;
        boolean shieldStyle = i.style == AngelStateNetworking.FX_STYLE_ANGEL_SHIELD;
        // R2079：地面小莲使用服务端下发的实际到期/开始淡出时间，照普通莲花平滑淡出；
        // 旧实现忽略包内 duration/fadeStart，按固定 0.8 秒淡出，导致到期前突然消失。
        double trapFadeStart = trapStyle
                ? (i.fadeStartSec > 0.05D
                ? Math.min(i.fadeStartSec, dur)
                : Math.max(0.0D, dur - 0.8D))
                : Math.max(0.0D, dur - 0.8D);
        double trapFadeDur = Math.max(0.05D, dur - trapFadeStart);
        double fade = trapStyle
                ? 1.0D - smooth01((age - trapFadeStart) / trapFadeDur)
                : shieldStyle
                ? 1.0D - smooth01((age - (dur - 0.75D)) / 0.75D)
                : 1.0D - smooth01(t);
        double ease = 1.0D - Math.pow(1.0D - t, 2.2D);
        double rad = i.radius;
        double gy = i.y - 0.85D;
        double time = age;
        P c = new P(i.x, i.y, i.z);
        boolean arrowLotus = i.style == AngelStateNetworking.FX_STYLE_ANGEL_ARROW_LOTUS
                || i.style == AngelStateNetworking.FX_STYLE_ANGEL_TRIDENT_LOTUS;
        if (!arrowLotus) {
            drawSoftSprite(mat, cam, c, rad * (0.40D + 0.175D * ease), UV_GLOW,
                    0.58F, 0.82F, 1.0F, (float) (0.18D * fade));
            if (age < 0.62D) {
                int frame = Math.min(6, (int) (age / 0.62D * 6.999D));
                float fa = (float) (1.0D - smooth01(age / 0.62D));
                drawSoftSprite(mat, cam, c, rad * (0.26D + 0.19D * ease),
                        cell(frame, 0), 1.0F, 1.0F, 1.0F, fa * 0.44F);
            }
            if (age < 1.15D) {
                int frame = Math.min(6, (int) (age / 1.15D * 6.999D));
                float sa = (float) (1.0D - smooth01(age / 1.15D));
                drawSoftSprite(mat, cam, c, rad * (0.36D + 0.36D * ease),
                        cell(frame, 1), 0.86F, 0.95F, 1.0F, sa * 0.31F);
            }
        }
        switch (i.style) {
            case AngelStateNetworking.FX_STYLE_ANGEL_LOTUS -> {
                // R1952：命中/到达后不再生成莲花；只保留星阵、冲击环、碎镜、星屑与光柱。
                drawGroundStarSeal(vc, mat, i.x, gy, i.z, rad, time * 0.35D,
                        (float) (0.86D * (1.0D - smooth01(age / 2.4D))), i.seed);
                drawShockRing(vc, mat, cam, c, new P(0.25D, 1.0D, 0.15D), rad * 1.1D, 0.05D, 30,
                        WR, WG, WB, (float) (0.56D * fade), time);
                drawShockRing(vc, mat, cam, c, new P(-0.6D, 0.45D, 0.7D), rad * 0.95D, 0.04D, 28,
                        BR, BG, BB, (float) (0.44D * fade), -time * 0.8D);
                drawShockRing(vc, mat, cam, c, new P(0.4D, -0.35D, 1.0D), rad * 0.85D, 0.035D, 26,
                        LR, LG, LB, (float) (0.34D * fade), time * 1.2D);
                drawShardBurst(vc, mat, cam, c, i.seed, age, dur, 30, rad * 1.25D,
                        (float) fade);
                drawStarBurst(vc, mat, cam, c, i.seed + 17, age, dur, 24, rad * 1.35D,
                        (float) (0.76D * fade), time);
                drawMiniPillars(vc, mat, cam, i.x, gy, i.z, rad, i.seed, time,
                        (float) (0.64D * fade), 6, 1.0D);
                drawPillar(vc, mat, cam, new P(i.x, gy + 0.05D, i.z),
                        2.2D + 2.4D * ease, 0.10D * (float) fade + 0.03D,
                        (float) (0.42D * fade), time);
                drawStarGlint(vc, mat, cam, c, rad * 0.42D * (0.7D + 0.4D * ease),
                        time * 3.0D + i.seed, (float) (0.78D * fade), WR, WG, WB);
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_PILLAR -> {
                drawGroundLotusSeal(vc, mat, i.x, gy, i.z, rad, time * 0.35D,
                        (float) (0.95D * (1.0D - smooth01(age / 2.4D))), true, i.seed);
                double h = 2.5D + 8.5D * ease;
                drawPillar(vc, mat, cam, new P(i.x, gy + 0.05D, i.z), h,
                        0.22D * (float) fade + 0.06D, (float) (0.86D * fade), time);
                drawLotusCluster(vc, mat, cam, new P(i.x, gy + 1.0D + 1.4D * ease, i.z),
                        age, i.seed, rad * 0.78D, 4, 0.85D,
                        (float) (0.98D * (1.0D - smooth01((age - 2.2D) / 0.55D))));
                drawShockRing(vc, mat, cam, new P(i.x, gy + 0.15D, i.z),
                        new P(0.1D, 1.0D, 0.05D), rad * 1.15D, 0.06D, 34,
                        WR, WG, WB, (float) (0.56D * fade), time);
                drawShardBurst(vc, mat, cam, new P(i.x, gy + 1.2D, i.z), i.seed, age, dur,
                        26, rad * 1.25D, (float) fade);
                drawStarBurst(vc, mat, cam, new P(i.x, gy + 1.4D, i.z), i.seed + 9, age,
                        dur, 20, rad * 1.3D, (float) (0.72D * fade), time);
                drawStarGlint(vc, mat, cam, new P(i.x, gy + h * 0.65D, i.z),
                        rad * 0.36D * fade, time * 3.0D, (float) (0.72D * fade), WR, WG, WB);
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_LANCE -> {
                drawGroundMirrorSeal(vc, mat, i.x, gy, i.z, rad * 0.9D, time * 0.6D,
                        (float) (0.82D * fade), i.seed);
                drawStarGlint(vc, mat, cam, c, rad * 0.85D * (0.6D + 0.5D * ease),
                        time * 5.0D + i.seed, (float) (0.86D * fade), WR, WG, WB);
                for (int k = 0; k < 5; k++) {
                    P n = new P(Math.cos(k * 1.3D + 0.3D), 0.25D + 0.2D * Math.sin(k * 2.1D),
                            Math.sin(k * 1.3D + 0.3D));
                    drawShockRing(vc, mat, cam, c, n, rad * (0.35D + 0.75D * ease),
                            0.045D, 24, k % 2 == 0 ? WR : BR,
                            k % 2 == 0 ? WG : BG, k % 2 == 0 ? WB : BB,
                            (float) (0.48D * fade * (1.0D - k * 0.12D)), time * 2.0D + k);
                }
                drawShardBurst(vc, mat, cam, c, i.seed, age, dur, 20, rad * 1.35D,
                        (float) fade);
                drawStarBurst(vc, mat, cam, c, i.seed + 19, age, dur, 18, rad * 1.4D,
                        (float) (0.72D * fade), time);
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_VERDICT -> {
                // R1943：镜片尽散后的天罚巨束——贯穿领域的巨大白芯蓝晕光柱、
                // 落点冲击环、64 碎镜与 46 星芒爆发。
                double s = rad / 86.0D;
                double skyY = gy + 270.0D * s;
                double flash = smooth01(age / 0.03D)
                        * (1.0D - smooth01((age - 0.10D) / 0.75D));
                drawGroundLotusSeal(vc, mat, i.x, gy, i.z, rad, time * 0.30D,
                        (float) (0.98D * (1.0D - smooth01(age / 3.0D))), true, i.seed);
                drawGroundStarSeal(vc, mat, i.x, gy + 0.005D, i.z, rad * 1.04D,
                        -time * 0.9D,
                        (float) (0.82D * (1.0D - smooth01(age / 3.1D))), i.seed + 5);
                drawGroundMirrorSeal(vc, mat, i.x, gy + 0.01D, i.z, rad * 1.06D,
                        time * 0.55D,
                        (float) (0.68D * (1.0D - smooth01(age / 3.2D))), i.seed + 9);
                double ringU1 = clamp01(age / 1.25D);
                double ringU2 = clamp01((age - 0.04D) / 1.30D);
                double ringU3 = clamp01((age - 0.08D) / 1.35D);
                if (ringU1 > 0.0D && ringU1 < 1.0D) {
                    P c1 = new P(i.x, gy + 0.18D, i.z);
                    P n1 = new P(0.0D, 1.0D, 0.0D);
                    double rr = rad * 1.40D * easeOutCubic(ringU1);
                    float a1 = (float) (0.86D * (1.0D - smooth01(ringU1)));
                    drawShockRing(vc, mat, cam, c1, n1, rr, 0.10D, 48, WR, WG, WB, a1, time);
                    drawShockRing(vc, mat, cam, c1, n1, rr * 0.92D, 0.055D, 40,
                            BR, BG, BB, a1 * 0.7F, -time * 1.3D);
                    drawGroundRing(vc, mat, i.x, gy + 0.06D, i.z, rr * 1.10D,
                            0.065D, 52, BR, BG, BB, a1 * 0.62F, time * 1.2D);
                }
                if (ringU2 > 0.0D && ringU2 < 1.0D) {
                    P c2 = new P(i.x, gy + 1.0D + 8.0D * s, i.z);
                    P n2 = new P(0.2D, 1.0D, 0.1D);
                    double rr = rad * 1.16D * easeOutCubic(ringU2);
                    float a2 = (float) (0.72D * (1.0D - smooth01(ringU2)));
                    drawShockRing(vc, mat, cam, c2, n2, rr, 0.075D, 44, BR, BG, BB, a2, time);
                }
                if (ringU3 > 0.0D && ringU3 < 1.0D) {
                    P c3 = new P(i.x, gy + 3.0D + 16.0D * s, i.z);
                    P n3 = new P(-0.25D, 0.7D, 0.6D);
                    double rr = rad * 1.05D * easeOutCubic(ringU3);
                    float a3 = (float) (0.64D * (1.0D - smooth01(ringU3)));
                    drawShockRing(vc, mat, cam, c3, n3, rr, 0.06D, 40, WR, WG, WB, a3, time);
                }
                if (flash > 0.004D) {
                    P sky = new P(i.x, skyY, i.z);
                    P ground = new P(i.x, gy + 0.10D, i.z);
                    double core = Math.max(0.10D, 14.0D * s);
                    drawBeam(vc, mat, cam, sky, ground, core * 3.4D, BR, BG, BB,
                            (float) (flash * 0.20D));
                    drawBeam(vc, mat, cam, sky, ground, core * 1.85D, 0.58F, 0.80F, 1.0F,
                            (float) (flash * 0.46D));
                    drawBeam(vc, mat, cam, sky, ground, core * 0.82D, WR, WG, WB,
                            (float) (flash * 0.96D));
                    drawBeam(vc, mat, cam, sky, ground, core * 0.34D, 1.0F, 1.0F, 1.0F,
                            (float) (flash * 0.98D));
                    drawStarGlint(vc, mat, cam, sky, Math.max(0.8D, 60.0D * s * 0.55D),
                            time * 1.6D, (float) (flash * 0.68D), WR, WG, WB);
                    drawStarGlint(vc, mat, cam, new P(i.x, gy + 4.0D * s, i.z),
                            Math.max(1.2D, 130.0D * s * 0.42D),
                            -time * 2.2D, (float) (flash * 0.92D), WR, WG, WB);
                    drawStarGlint(vc, mat, cam, new P(i.x, gy + 2.0D, i.z),
                            Math.max(0.7D, rad * 0.30D),
                            time * 3.1D, (float) (flash * 0.82D), BR, BG, BB);
                }
                double burstLife = 2.6D;
                if (age < burstLife) {
                    float burstA = (float) (1.0D - smooth01(age / burstLife));
                    drawShardBurst(vc, mat, cam, new P(i.x, gy + 1.0D + 12.0D * s, i.z),
                            i.seed, age, 2.8D, 64, rad * 1.45D, burstA);
                    drawStarBurst(vc, mat, cam, new P(i.x, gy + 1.2D + 14.0D * s, i.z),
                            i.seed + 17, age, 2.9D, 46, rad * 1.55D,
                            burstA * 0.78F, time);
                }
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_SEA_LOTUS,
                 AngelStateNetworking.FX_STYLE_ANGEL_SEA_TRAP -> {
                // R1950：万莲华海白莲盛开（主莲 rad≈2.6 / 小莲 rad≈1.15–1.25）：
                // 轻量 LOD 白莲 + 花瓣脉冲环（R1958：4 格）+ 命中碎镜/星芒。
                // R1971：落地陷阱白莲延长保持段并显示柔光地环/星芒，踩中/到期由服务端 FX_END 移除。
                boolean trap = i.style == AngelStateNetworking.FX_STYLE_ANGEL_SEA_TRAP;
                boolean main = rad >= 1.8D;
                // R1965：服务端落地白莲大小逐朵随机，下限放宽让小莲真正显小。
                double sizeScale = Math.max(0.66D, rad / 1.35D);
                double holdEnd = trap ? trapFadeStart : LOTUS_BLOOM + LOTUS_HOLD;
                double fadeDur = trap ? trapFadeDur : LOTUS_FADE;
                float laAlpha = (float) (1.0D
                        - smooth01((age - holdEnd) / fadeDur));
                if (laAlpha > 0.01F) {
                    drawLotusLite(vc, mat, cam, new P(i.x, i.y - 0.18D, i.z),
                            age, sizeScale, i.seed * 0.37D, i.seed % 4, laAlpha, i.seed,
                            holdEnd, fadeDur);
                }
                if (trap) {
                    double live = 1.0D - smooth01((age - holdEnd) / fadeDur);
                    drawGroundRing(vc, mat, i.x, gy + 0.04D, i.z, rad * 0.82D,
                            0.035D, 20, BR, BG, BB,
                            (float) (0.28D * live * (0.72D + 0.28D
                                    * Math.sin(time * 2.4D + i.seed))),
                            time * 0.8D + i.seed);
                    drawStarGlint(vc, mat, cam, c,
                            rad * 0.34D * (0.82D + 0.18D
                                    * Math.sin(time * 2.6D + i.seed)),
                            time * 2.2D + i.seed, (float) (0.44D * live), WR, WG, WB);
                } else {
                    if (main) {
                        drawGroundLotusSeal(vc, mat, i.x, gy, i.z, rad * 0.95D, time * 0.35D,
                                (float) (0.72D * (1.0D - smooth01(age / 2.9D))), false, i.seed);
                    } else {
                        drawGroundRing(vc, mat, i.x, gy + 0.04D, i.z, rad * 0.72D,
                                0.035D, 18, BR, BG, BB,
                                (float) (0.38D * (1.0D - smooth01(age / 2.2D))),
                                time * 0.8D + i.seed);
                    }
                    double pulseU = clamp01((age - 0.42D) / 0.50D);
                    if (pulseU > 0.0D && pulseU < 1.0D) {
                        double pr = 4.0D * (0.22D + 0.78D * easeOutCubic(pulseU));
                        float pa = (float) (0.52D * (1.0D - smooth01(pulseU)));
                        drawGroundRing(vc, mat, i.x, gy + 0.07D, i.z, pr, 0.045D, 30,
                                WR, WG, WB, pa, time * 1.4D);
                        drawGroundRing(vc, mat, i.x, gy + 0.075D, i.z, pr * 0.72D, 0.028D, 24,
                                BR, BG, BB, pa * 0.75F, -time * 1.8D);
                    }
                    float seaFade = (float) (1.0D - smooth01(age / dur));
                    drawShardBurst(vc, mat, cam, new P(i.x, i.y + 0.15D, i.z), i.seed, age, dur,
                            main ? 14 : 7, rad * (1.0D + 0.40D * ease), seaFade * 0.72F);
                    drawStarBurst(vc, mat, cam, new P(i.x, i.y + 0.25D, i.z), i.seed + 9,
                            age, dur, main ? 10 : 5, rad * (1.0D + 0.45D * ease),
                            seaFade * 0.52F, time);
                    drawStarGlint(vc, mat, cam, c, rad * 0.34D * (0.65D + 0.35D * ease),
                            time * 3.0D + i.seed, (float) (0.58D * seaFade), WR, WG, WB);
                }
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_ARROW_LOTUS -> {
                // R1972：箭矢命中敌人或方块的落点白莲：短时保持后淡出，不做大范围爆闪。
                double sizeScale = Math.max(0.44D, Math.min(0.80D, rad));
                double holdEnd = 1.05D;
                double fadeDur = 0.70D;
                float la = (float) (1.0D - smooth01((age - holdEnd) / fadeDur));
                if (la > 0.01F) {
                    drawSoftSprite(mat, cam, c, sizeScale * 1.35D, UV_GLOW,
                            BR, BG, BB, (float) (0.28D * la));
                    drawLotusLite(vc, mat, cam, new P(i.x, i.y, i.z),
                            age, sizeScale, i.seed * 0.37D, i.seed % 4,
                            la, i.seed, holdEnd, fadeDur);
                }
                double flashU = clamp01(age / 0.30D);
                if (flashU > 0.0D && flashU < 1.0D) {
                    float flash = (float) (1.0D - smooth01(flashU));
                    drawShockRing(vc, mat, cam, c, new P(0.12D, 1.0D, 0.08D),
                            sizeScale * 1.15D, 0.020D, 14, WR, WG, WB,
                            flash * 0.42F, time * 3.0D + i.seed);
                    drawStarGlint(vc, mat, cam, c, sizeScale * 0.34D,
                            time * 3.4D + i.seed, flash * 0.72F, WR, WG, WB);
                }
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_TRIDENT_LOTUS -> {
                // R2070：沿三叉戟突进路径铺开的不规则白莲，大小交错、柔和淡出。
                double sizeScale = Math.max(0.30D, Math.min(1.10D, rad));
                double holdEnd = 1.40D;
                double fadeDur = 0.85D;
                float la = (float) (1.0D - smooth01((age - holdEnd) / fadeDur));
                if (la > 0.01F) {
                    drawSoftSprite(mat, cam, c, sizeScale * 1.25D, UV_GLOW,
                            BR, BG, BB, (float) (0.20D * la));
                    drawLotusLite(vc, mat, cam, new P(i.x, i.y, i.z),
                            age, sizeScale, i.seed * 0.37D, i.seed % 4,
                            la, i.seed, holdEnd, fadeDur);
                }
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_VOLLEY,
                 AngelStateNetworking.FX_STYLE_ANGEL_SHARD_BURST,
                 AngelStateNetworking.FX_STYLE_ANGEL_STARFALL -> {
                drawGroundRing(vc, mat, i.x, gy, i.z, rad * (0.5D + 0.85D * ease),
                        0.045D, 24, BR, BG, BB, (float) (0.42D * fade), time * 2.2D);
                drawShardBurst(vc, mat, cam, c, i.seed, age, dur, 14,
                        rad * (1.0D + 0.45D * ease), (float) fade);
                drawStarBurst(vc, mat, cam, c, i.seed + 11, age, dur, 10,
                        rad * (1.0D + 0.5D * ease), (float) (0.68D * fade), time);
                drawStarGlint(vc, mat, cam, c, rad * 0.48D * (0.6D + 0.5D * ease),
                        time * 4.0D + i.seed, (float) (0.76D * fade), WR, WG, WB);
                if (i.style == AngelStateNetworking.FX_STYLE_ANGEL_STARFALL) {
                    P up = new P(0.0D, 1.0D, 0.0D);
                    drawBeam(vc, mat, cam, add(c, scale(up, 2.4D)), c, 0.045D,
                            BR, BG, BB, (float) (0.34D * fade));
                    drawBeam(vc, mat, cam, add(c, scale(up, 1.8D)), c, 0.018D,
                            WR, WG, WB, (float) (0.68D * fade));
                }
            }
            case AngelStateNetworking.FX_STYLE_ANGEL_SHIELD -> {
                // R2072：单发限伤触发 5 秒抗性 V 时的蓝白护盾罩/环层提醒。
                double shieldR = Math.max(1.25D, rad);
                double pulse = 0.90D + 0.10D * Math.sin(time * 8.0D);
                drawSoftSprite(mat, cam, c, shieldR * (1.15D + 0.22D * ease), UV_GLOW,
                        0.58F, 0.84F, 1.0F, (float) (0.46D * fade));
                drawSoftSprite(mat, cam, c, shieldR * 0.78D * pulse, UV_GLOW,
                        0.88F, 0.96F, 1.0F, (float) (0.34D * fade));
                drawShockRing(vc, mat, cam, c, new P(0.0D, 1.0D, 0.0D),
                        shieldR * (1.20D + 0.25D * ease), 0.065D, 36,
                        WR, WG, WB, (float) (0.64D * fade), time * 2.0D + i.seed);
                drawShockRing(vc, mat, cam, c, new P(0.0D, 1.0D, 0.0D),
                        shieldR * (0.98D + 0.20D * ease), 0.045D, 32,
                        BR, BG, BB, (float) (0.50D * fade), -time * 1.6D);
                drawShockRing(vc, mat, cam, c, new P(0.28D, 0.94D, 0.36D),
                        shieldR * (1.08D + 0.12D * ease), 0.050D, 28,
                        LR, LG, LB, (float) (0.46D * fade), time * 1.5D);
                drawShockRing(vc, mat, cam, c, new P(-0.42D, 0.84D, -0.30D),
                        shieldR * (1.02D + 0.10D * ease), 0.045D, 28,
                        WR, WG, WB, (float) (0.38D * fade), -time * 1.2D);
                drawStarGlint(vc, mat, cam, c, shieldR * 0.52D * pulse,
                        time * 2.4D + i.seed, (float) (0.70D * fade), WR, WG, WB);
                drawStarGlint(vc, mat, cam, c, shieldR * 0.30D * (1.0D + 0.15D * pulse),
                        -time * 3.0D, (float) (0.60D * fade), BR, BG, BB);
            }
            default -> {
                drawGroundRing(vc, mat, i.x, gy, i.z, rad * (0.5D + 0.7D * ease), 0.05D, 26,
                        WR, WG, WB, (float) (0.40D * fade), time * 1.5D);
                drawStarGlint(vc, mat, cam, c, rad * 0.5D * ease, time * 3.0D,
                        (float) (0.55D * fade), WR, WG, WB);
            }
        }
    }

    // ------------------------------------------------------------------ lotus

    private static void drawLotusCluster(VertexConsumer vc, Matrix4f mat, P cam,
                                         P center, double age, int seed, double radius,
                                         int count, double mainScale, float alphaMul) {
        if (alphaMul <= 0.01F) {
            return;
        }
        Rng rng = new Rng(seed * 97 + 13);
        double spread = Math.max(0.72D, Math.min(1.35D, radius * 0.30D));
        for (int v = 0; v < count; v++) {
            double size = v == 0 ? mainScale : (0.56D + 0.26D * rng.next()) * mainScale;
            double ang = rng.next() * Math.PI * 2.0D;
            double offR = v == 0 ? (0.04D + 0.10D * rng.next())
                    : (0.78D + 0.95D * rng.next()) * spread * (0.72D + 0.28D * size);
            double offY = v == 0 ? 0.0D : (rng.next() - 0.5D) * 0.55D * spread;
            double delay = v == 0 ? 0.0D : 0.15D + v * 0.11D + rng.next() * 0.08D;
            double la = age - delay;
            if (la < 0.0D) {
                continue;
            }
            P pos = new P(center.x + Math.cos(ang) * offR,
                    center.y + offY + 0.10D * Math.sin(la * 1.5D + v),
                    center.z + Math.sin(ang) * offR);
            drawLotus(vc, mat, cam, pos, la, size, rng.next() * Math.PI * 2.0D,
                    (rng.next() - 0.5D) * 0.55D, (rng.next() - 0.5D) * 0.55D,
                    v % 4, alphaMul, seed * 131 + v * 977 + 3);
        }
    }

    private static void drawLotus(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                  double age, double sizeScale, double yaw, double tiltX,
                                  double tiltZ, int variant, float alphaMul, int seed) {
        float total = LOTUS_BLOOM + LOTUS_HOLD + LOTUS_FADE;
        if (age < 0.0D || age >= total || alphaMul <= 0.01F) {
            return;
        }
        double fade = age <= LOTUS_BLOOM + LOTUS_HOLD ? 1.0D
                : 1.0D - smooth01((age - LOTUS_BLOOM - LOTUS_HOLD) / LOTUS_FADE);
        double appear = smooth01(age / 0.16D);
        double open = smooth01(age / LOTUS_BLOOM);
        if (fade * appear <= 0.01D) {
            return;
        }
        double grow = 0.06D + 0.94D * smooth01(age / (LOTUS_BLOOM * 0.86D));
        double lotusScale = LOTUS_SCALE * sizeScale * grow;
        double globalAlpha = fade * appear * alphaMul;
        drawSoftSprite(mat, cam, center, sizeScale * 2.25D, UV_GLOW,
                0.78F, 0.92F, 1.0F, (float) Math.min(1.0D, globalAlpha * 0.36D));
        drawSoftSprite(mat, cam, center, sizeScale * 0.95D, UV_GLOW,
                0.90F, 0.97F, 1.0F, (float) Math.min(1.0D, globalAlpha * 0.46D));
        P up = new P(0.0D, 1.0D, 0.0D);
        P light = norm(new P(-0.46D, 0.82D, 0.79D), up);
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
            double openTilt = ring[3]
                    * (variant == 1 ? 0.78D : (variant == 2 ? 1.08D : (variant == 3 ? 0.90D : 1.0D)));
            double closedCurl = ring[4];
            double openCurl = ring[5]
                    * (variant == 1 ? 0.82D : (variant == 2 ? 1.10D : (variant == 3 ? 0.92D : 1.0D)));
            double lmax = ring[6] * (0.90D + 0.20D * ringRng.next());
            double wmax = ring[7] * (0.88D + 0.22D * ringRng.next())
                    * (variant == 1 ? 0.88D : (variant == 2 ? 1.10D : (variant == 3 ? 0.80D : 1.0D)));
            double baseR = ring[8];
            double baseY = ring[9];
            double cupBase = ring[10];
            double ringAlpha = ring[11] * (0.86D + 0.10D * ringRng.next());
            double yawOff = ring[12] + ringRng.next() * 0.5D;
            double blueTint = ring[13]
                    * (variant == 2 ? 1.12D : (variant == 1 ? 1.20D : (variant == 3 ? 1.05D : 1.0D)));
            double opening = smooth01((open - bias) / Math.max(0.28D, 0.82D - bias * 0.45D));
            for (int k = 0; k < count; k++) {
                int sid = seed * 131 + petalId * 17 + 7;
                Rng rng = new Rng(sid);
                double theta = yawOff + 2.0D * Math.PI * k / count
                        + (rng.next() - 0.5D) * 0.16D;
                double tilt = closedTilt + (openTilt - closedTilt) * opening
                        + (rng.next() - 0.5D) * 8.0D;
                double curl = closedCurl + (openCurl - closedCurl) * opening
                        + (rng.next() - 0.5D) * 5.0D;
                double growPetal = 0.48D + 0.52D * smooth01(opening);
                double L = lmax * growPetal * (0.94D + 0.12D * rng.next());
                double W = wmax * (0.84D + 0.18D * opening) * (0.92D + 0.16D * rng.next());
                double cup = cupBase * (1.14D - 0.26D * opening) * (0.92D + 0.16D * rng.next());
                double br = baseR * (0.50D + 0.50D * opening);
                P radial = new P(Math.cos(theta), 0.0D, Math.sin(theta));
                P lateral = new P(-Math.sin(theta), 0.0D, Math.cos(theta));
                P base = add(scale(radial, br), scale(up, baseY));
                int nu = 14;
                int nv = 8;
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
                    double wprof = Math.pow(Math.max(0.0D,
                            Math.sin(Math.PI * Math.pow(s, 0.82D))), 0.58D);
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
                        P pp = add(add(cen, scale(lateral, tLoc * wid + latOff)),
                                scale(pn, edgeLift));
                        P wp = add(center, scale(orientLotus(pp, yaw, tiltX, tiltZ), lotusScale));
                        int idx = i * nv + j;
                        xyz[idx][0] = (float) wp.x;
                        xyz[idx][1] = (float) wp.y;
                        xyz[idx][2] = (float) wp.z;
                        double edgeLat = smoothstep(0.76D, 1.0D, Math.abs(tLoc));
                        double edgeTip = smoothstep(0.84D, 1.0D, s);
                        double blueAmt = Math.min(0.60D,
                                0.38D * edgeLat + 0.50D * edgeTip
                                        + 0.02D * Math.abs(tLoc));
                        blueAmt *= 0.88D + 0.24D * clamp01(blueTint / 0.35D);
                        blueAmt = Math.min(0.62D, blueAmt);
                        double shade = 0.96D + 0.04D * (1.0D - Math.abs(tLoc))
                                * (0.7D + 0.3D * Math.sin(s * Math.PI));
                        shade *= 0.88D + 0.12D * diff;
                        double cr = shade * (1.0D - blueAmt) + 0.42D * blueAmt;
                        double cg = shade * (1.0D - blueAmt) + 0.74D * blueAmt;
                        double cb = shade * (1.0D - blueAmt) + 1.00D * blueAmt;
                        double edge = Math.max(edgeLat, edgeTip);
                        double ringOpacity = 0.975D + 0.025D
                                * clamp01((ringAlpha - 0.47D) / 0.28D);
                        double lit = 0.985D + 0.015D * diff;
                        double a = ringOpacity * (1.0D - 0.015D * s)
                                * (0.982D + 0.018D * (1.0D - Math.abs(tLoc)));
                        a = a * (1.0D - 0.018D * edge) + 0.018D * edge;
                        a = Math.min(1.0D, a * (back ? 0.975D : 1.0D)
                                * (1.0D + 0.015D * fres) * lit);
                        a *= globalAlpha;
                        rgba[idx][0] = (float) clamp01(cr);
                        rgba[idx][1] = (float) clamp01(cg);
                        rgba[idx][2] = (float) clamp01(cb);
                        rgba[idx][3] = (float) clamp01(a);
                    }
                }
                for (int i = 0; i < nu - 1; i++) {
                    for (int j = 0; j < nv - 1; j++) {
                        int a = i * nv + j;
                        int b = (i + 1) * nv + j;
                        int c = (i + 1) * nv + j + 1;
                        int d = i * nv + j + 1;
                        emitColorRGBA(vc, mat, xyz[a][0], xyz[a][1], xyz[a][2],
                                rgba[a][0], rgba[a][1], rgba[a][2], rgba[a][3]);
                        emitColorRGBA(vc, mat, xyz[b][0], xyz[b][1], xyz[b][2],
                                rgba[b][0], rgba[b][1], rgba[b][2], rgba[b][3]);
                        emitColorRGBA(vc, mat, xyz[c][0], xyz[c][1], xyz[c][2],
                                rgba[c][0], rgba[c][1], rgba[c][2], rgba[c][3]);
                        emitColorRGBA(vc, mat, xyz[d][0], xyz[d][1], xyz[d][2],
                                rgba[d][0], rgba[d][1], rgba[d][2], rgba[d][3]);
                    }
                }
                petalId++;
            }
        }
        double glow = globalAlpha * (0.55D + 0.45D * open);
        if (glow > 0.01D) {
            drawStarGlint(vc, mat, cam, center, 0.28D * sizeScale * (0.55D + 0.45D * open),
                    0.6D + seed * 0.13D, (float) (0.66D * glow), 1.0F, 1.0F, 1.0F);
            drawStarGlint(vc, mat, cam, center, 0.17D * sizeScale * (0.55D + 0.45D * open),
                    -0.4D + seed * 0.17D, (float) (0.58D * glow), LR, LG, LB);
            Rng sr = new Rng(seed * 19 + 5);
            for (int k = 0; k < 10; k++) {
                double a = k * (Math.PI * 2.0D / 10.0D) + sr.next() * 0.22D;
                double rr = (0.12D + 0.08D * sr.next()) * sizeScale * (0.5D + 0.5D * open);
                P p = new P(center.x + Math.cos(a) * rr,
                        center.y + 0.08D * sizeScale, center.z + Math.sin(a) * rr);
                drawStarGlint(vc, mat, cam, p, 0.10D * sizeScale, age * 2.5D + k,
                        (float) (0.55D * glow), k % 3 == 0 ? LR : WR,
                        k % 3 == 0 ? LG : WG, k % 3 == 0 ? LB : WB);
            }
        }
    }

    private static void drawLotusLite(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      double age, double sizeScale, double yaw,
                                      int variant, float alphaMul, int seed) {
        drawLotusLite(vc, mat, cam, center, age, sizeScale, yaw, variant, alphaMul, seed,
                LOTUS_BLOOM + LOTUS_HOLD, LOTUS_FADE);
    }

    private static void drawLotusLite(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      double age, double sizeScale, double yaw,
                                      int variant, float alphaMul, int seed,
                                      double holdEnd, double fadeDur) {
        double total = holdEnd + fadeDur;
        if (age < 0.0D || age >= total || alphaMul <= 0.01F) {
            return;
        }
        double fade = age <= holdEnd ? 1.0D
                : 1.0D - smooth01((age - holdEnd) / Math.max(0.01D, fadeDur));
        double appear = smooth01(age / 0.16D);
        double open = smooth01(age / LOTUS_BLOOM);
        if (fade * appear <= 0.01D) {
            return;
        }
        double grow = 0.08D + 0.92D * smooth01(age / (LOTUS_BLOOM * 0.86D));
        double sc = LOTUS_SCALE * sizeScale * grow;
        double ga = fade * appear * alphaMul;
        P up = new P(0.0D, 1.0D, 0.0D);
        drawSoftSprite(mat, cam, center, sizeScale * 1.35D, UV_GLOW,
                BR, BG, BB, (float) Math.min(1.0D, ga * 0.42D));
        int[] counts = {7, 6, 5, 4};
        double[] tilts = {82.0D, 64.0D, 44.0D, 24.0D};
        double[] lens = {0.94D, 0.80D, 0.66D, 0.50D};
        double[] widths = {0.44D, 0.38D, 0.30D, 0.22D};
        double[] baseRs = {0.035D, 0.043D, 0.052D, 0.062D};
        double[] baseYs = {0.02D, 0.045D, 0.075D, 0.105D};
        double[] tints = {0.20D, 0.25D, 0.30D, 0.35D};
        int nu = 8;
        int nv = 4;
        for (int ri = 0; ri < 4; ri++) {
            int count = counts[ri] + ((variant & 1) == 0 ? 0 : 1);
            double openTilt = tilts[ri] * ((variant & 2) == 0 ? 1.0D : 0.92D);
            for (int k = 0; k < count; k++) {
                double theta = yaw + k * Math.PI * 2.0D / count;
                double tilt = openTilt * (0.25D + 0.75D * open);
                double curl = -6.0D * (1.0D - open);
                double L = lens[ri] * (0.45D + 0.55D * open);
                double W = widths[ri] * (0.82D + 0.18D * open);
                double br = baseRs[ri] * (0.5D + 0.5D * open);
                P radial = new P(Math.cos(theta), 0.0D, Math.sin(theta));
                P lateral = new P(-Math.sin(theta), 0.0D, Math.cos(theta));
                P base = add(scale(radial, br), scale(up, baseYs[ri]));
                double[] cx = new double[nu];
                double[] cy = new double[nu];
                double[] cz = new double[nu];
                cx[0] = base.x;
                cy[0] = base.y;
                cz[0] = base.z;
                for (int i = 1; i < nu; i++) {
                    double s = (i - 1.0D) / (nu - 1.0D);
                    double a = Math.toRadians(tilt + curl * Math.pow(s, 1.35D));
                    P d = add(scale(radial, Math.sin(a)), scale(up, Math.cos(a)));
                    double step = L / (nu - 1);
                    cx[i] = cx[i - 1] + d.x * step;
                    cy[i] = cy[i - 1] + d.y * step;
                    cz[i] = cz[i - 1] + d.z * step;
                }
                float[][] xyz = new float[nu * nv][3];
                float[][] rgba = new float[nu * nv][4];
                for (int i = 0; i < nu; i++) {
                    double s = i / (double) (nu - 1);
                    double wprof = Math.pow(Math.max(0.0D,
                            Math.sin(Math.PI * Math.pow(s, 0.78D))), 0.52D);
                    wprof *= 0.62D + 0.38D * smoothstep(0.0D, 0.30D, s);
                    if (i == 0 || i == nu - 1) {
                        wprof = 0.0D;
                    }
                    double wid = W * wprof;
                    P cen = new P(cx[i], cy[i], cz[i]);
                    for (int j = 0; j < nv; j++) {
                        double tLoc = -1.0D + 2.0D * j / (nv - 1.0D);
                        double edgeLift = 0.5D * tLoc * tLoc * wid * wid * 0.72D;
                        P pp = add(add(cen, scale(lateral, tLoc * wid)),
                                scale(up, edgeLift));
                        P wp = add(center, scale(orientLotus(pp, yaw, 0.0D, 0.0D), sc));
                        int idx = i * nv + j;
                        xyz[idx][0] = (float) wp.x;
                        xyz[idx][1] = (float) wp.y;
                        xyz[idx][2] = (float) wp.z;
                        double edgeLat = smoothstep(0.76D, 1.0D, Math.abs(tLoc));
                        double edgeTip = smoothstep(0.84D, 1.0D, s);
                        double blueAmt = Math.min(0.60D,
                                0.38D * edgeLat + 0.50D * edgeTip + 0.02D * Math.abs(tLoc));
                        blueAmt *= 0.88D + 0.24D * clamp01(tints[ri] / 0.35D);
                        blueAmt = Math.min(0.62D, blueAmt);
                        double shade = 0.96D + 0.04D * (1.0D - Math.abs(tLoc))
                                * (0.7D + 0.3D * Math.sin(s * Math.PI));
                        double cr = shade * (1.0D - blueAmt) + 0.42D * blueAmt;
                        double cg = shade * (1.0D - blueAmt) + 0.74D * blueAmt;
                        double cb = shade * (1.0D - blueAmt) + 1.00D * blueAmt;
                        rgba[idx][0] = (float) clamp01(cr);
                        rgba[idx][1] = (float) clamp01(cg);
                        rgba[idx][2] = (float) clamp01(cb);
                        rgba[idx][3] = (float) (ga * 0.96D);
                    }
                }
                for (int i = 0; i < nu - 1; i++) {
                    for (int j = 0; j < nv - 1; j++) {
                        int a = i * nv + j;
                        int b = (i + 1) * nv + j;
                        int c = (i + 1) * nv + j + 1;
                        int d = i * nv + j + 1;
                        emitColorRGBA(vc, mat, xyz[a][0], xyz[a][1], xyz[a][2],
                                rgba[a][0], rgba[a][1], rgba[a][2], rgba[a][3]);
                        emitColorRGBA(vc, mat, xyz[b][0], xyz[b][1], xyz[b][2],
                                rgba[b][0], rgba[b][1], rgba[b][2], rgba[b][3]);
                        emitColorRGBA(vc, mat, xyz[c][0], xyz[c][1], xyz[c][2],
                                rgba[c][0], rgba[c][1], rgba[c][2], rgba[c][3]);
                        emitColorRGBA(vc, mat, xyz[d][0], xyz[d][1], xyz[d][2],
                                rgba[d][0], rgba[d][1], rgba[d][2], rgba[d][3]);
                    }
                }
            }
        }
        double glow = ga * (0.55D + 0.45D * open);
        if (glow > 0.01D) {
            drawStarGlint(vc, mat, cam, center,
                    0.25D * sizeScale * (0.55D + 0.45D * open),
                    0.6D + seed * 0.13D, (float) (0.66D * glow),
                    1.0F, 1.0F, 1.0F);
            drawStarGlint(vc, mat, cam, center,
                    0.15D * sizeScale * (0.55D + 0.45D * open),
                    -0.4D + seed * 0.17D, (float) (0.56D * glow), LR, LG, LB);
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

    // ------------------------------------------------------------------ seals

    private static void drawGroundLotusSeal(VertexConsumer vc, Matrix4f mat,
                                            double cx, double gy, double cz, double radius,
                                            double phase, float alpha, boolean petals, int seed) {
        if (alpha <= 0.004F || radius <= 0.1D) {
            return;
        }
        drawGroundRing(vc, mat, cx, gy, cz, radius, radius * 0.018D + 0.025D, 48,
                BR, BG, BB, alpha * 0.72F, phase);
        drawGroundRing(vc, mat, cx, gy + 0.005D, cz, radius * 0.74D,
                radius * 0.014D + 0.02D, 40, WR, WG, WB, alpha * 0.52F, -phase * 1.2D);
        drawGroundRing(vc, mat, cx, gy + 0.008D, cz, radius * 0.44D,
                radius * 0.012D + 0.016D, 32, BR, BG, BB, alpha * 0.46F, phase * 1.5D);
        drawGroundRing(vc, mat, cx, gy + 0.010D, cz, radius * 0.20D,
                radius * 0.014D + 0.018D, 26, WR, WG, WB, alpha * 0.58F, -phase * 1.8D);
        drawDashedGroundRing(vc, mat, cx, gy + 0.012D, cz, radius * 0.86D,
                radius * 0.008D + 0.012D, 24, BR, BG, BB, alpha * 0.52F, phase * 0.8D);
        for (int p = 0; p < 6; p++) {
            double a = p * Math.PI / 3.0D + Math.PI / 6.0D;
            double ca = Math.cos(a), sa = Math.sin(a);
            P base = new P(cx + ca * radius * 0.20D, gy + 0.006D, cz + sa * radius * 0.20D);
            P midL = new P(cx + ca * radius * 0.56D - sa * radius * 0.13D,
                    gy + 0.006D, cz + sa * radius * 0.56D + ca * radius * 0.13D);
            P tip = new P(cx + ca * radius * 0.86D, gy + 0.006D,
                    cz + sa * radius * 0.86D);
            P midR = new P(cx + ca * radius * 0.56D + sa * radius * 0.13D,
                    gy + 0.006D, cz + sa * radius * 0.56D - ca * radius * 0.13D);
            emitQuad(vc, mat, base, midL, tip, midR, 0.68F, 0.86F, 1.0F, alpha * 0.085F);
            emitQuad(vc, mat, midR, tip, midL, base, 0.68F, 0.86F, 1.0F, alpha * 0.085F);
        }
        for (int i = 0; i < 24; i++) {
            double a = i * (Math.PI * 2.0D / 24.0D);
            double r0 = radius * 0.95D;
            double r1 = radius * (i % 3 == 0 ? 1.075D : 1.035D);
            drawFlatBeam(vc, mat,
                    new P(cx + Math.cos(a) * r0, gy + 0.012D, cz + Math.sin(a) * r0),
                    new P(cx + Math.cos(a) * r1, gy + 0.012D, cz + Math.sin(a) * r1),
                    0.016D + radius * 0.005D, BR, BG, BB,
                    alpha * (i % 3 == 0 ? 0.72F : 0.38F));
        }
        if (petals) {
            for (int p = 0; p < 6; p++) {
                double ang = p * Math.PI / 3.0D + Math.PI / 6.0D;
                P prev = null;
                for (int i = 0; i <= 14; i++) {
                    double u = i / 14.0D;
                    double rr = radius * (0.16D + 0.70D * u);
                    double ww = Math.sin(Math.PI * u) * radius * 0.12D;
                    double side = (i <= 7) ? 1.0D : -1.0D;
                    double uu = i <= 7 ? u : (1.0D - u);
                    double r2 = radius * (0.16D + 0.70D * uu);
                    double w2 = Math.sin(Math.PI * uu) * radius * 0.12D;
                    double x = cx + r2 * Math.cos(ang) + side * w2 * Math.sin(ang);
                    double z = cz + r2 * Math.sin(ang) - side * w2 * Math.cos(ang);
                    P cur = new P(x, gy + 0.014D, z);
                    if (prev != null) {
                        drawFlatBeam(vc, mat, prev, cur, 0.014D + radius * 0.004D,
                                WR, WG, WB, alpha * 0.50F);
                    }
                    prev = cur;
                }
            }
            for (int p = 0; p < 6; p++) {
                double a = p * Math.PI / 3.0D + Math.PI / 6.0D;
                P tp = new P(cx + Math.cos(a) * radius * 0.88D, gy + 0.12D,
                        cz + Math.sin(a) * radius * 0.88D);
                drawStarGlint(vc, mat, camOf(cx, gy, cz), tp,
                        0.13D + radius * 0.038D, phase + p * 1.1D,
                        alpha * 0.72F, WR, WG, WB);
                double a2 = a + Math.PI / 3.0D;
                P mid = new P(cx + Math.cos(a2) * radius * 0.64D, gy + 0.10D,
                        cz + Math.sin(a2) * radius * 0.64D);
                drawStarGlint(vc, mat, camOf(cx, gy, cz), mid,
                        0.09D + radius * 0.024D, -phase + p * 1.4D,
                        alpha * 0.60F, BR, BG, BB);
            }
            drawStarGlint(vc, mat, camOf(cx, gy, cz),
                    new P(cx, gy + 0.16D, cz), 0.14D + radius * 0.05D,
                    phase * 1.3D, alpha * 0.62F, LR, LG, LB);
        }
    }

    private static void drawGroundStarSeal(VertexConsumer vc, Matrix4f mat,
                                           double cx, double gy, double cz, double radius,
                                           double phase, float alpha, int seed) {
        if (alpha <= 0.004F || radius <= 0.1D) {
            return;
        }
        drawGroundRing(vc, mat, cx, gy, cz, radius, radius * 0.018D + 0.022D, 44,
                BR, BG, BB, alpha * 0.68F, phase);
        drawGroundRing(vc, mat, cx, gy + 0.004D, cz, radius * 0.76D,
                radius * 0.013D + 0.018D, 36, WR, WG, WB, alpha * 0.46F, -phase * 1.2D);
        drawGroundRing(vc, mat, cx, gy + 0.007D, cz, radius * 0.38D,
                radius * 0.012D + 0.016D, 30, BR, BG, BB, alpha * 0.44F, phase * 1.4D);
        drawGroundRing(vc, mat, cx, gy + 0.010D, cz, radius * 0.18D,
                radius * 0.013D + 0.016D, 24, WR, WG, WB, alpha * 0.56F, -phase * 1.7D);
        drawDashedGroundRing(vc, mat, cx, gy + 0.012D, cz, radius * 0.87D,
                radius * 0.008D + 0.012D, 30, BR, BG, BB, alpha * 0.50F, -phase * 0.7D);
        for (int i = 0; i < 12; i++) {
            double a = i * (Math.PI * 2.0D / 12.0D) + phase * 0.3D;
            double r0 = radius * 0.94D;
            double r1 = radius * (i % 3 == 0 ? 1.085D : 1.04D);
            drawFlatBeam(vc, mat,
                    new P(cx + Math.cos(a) * r0, gy + 0.012D, cz + Math.sin(a) * r0),
                    new P(cx + Math.cos(a) * r1, gy + 0.012D, cz + Math.sin(a) * r1),
                    0.015D + radius * 0.004D, BR, BG, BB,
                    alpha * (i % 3 == 0 ? 0.70F : 0.36F));
        }
        P[] outer = new P[5];
        P[] inner = new P[5];
        for (int i = 0; i < 5; i++) {
            double ao = i * (Math.PI * 2.0D / 5.0D) + 0.3D + phase * 0.15D;
            double ai = ao + Math.PI / 5.0D;
            outer[i] = new P(cx + Math.cos(ao) * radius * 0.88D, gy + 0.014D,
                    cz + Math.sin(ao) * radius * 0.88D);
            inner[i] = new P(cx + Math.cos(ai) * radius * 0.44D, gy + 0.014D,
                    cz + Math.sin(ai) * radius * 0.44D);
        }
        for (int i = 0; i < 5; i++) {
            drawFlatBeam(vc, mat, outer[i], inner[(i + 2) % 5], 0.02D + radius * 0.005D,
                    WR, WG, WB, alpha * 0.56F);
            drawStarGlint(vc, mat, camOf(cx, gy, cz), outer[i],
                    0.10D + radius * 0.038D, phase + i,
                    alpha * 0.70F, WR, WG, WB);
            drawStarGlint(vc, mat, camOf(cx, gy, cz), inner[i],
                    0.08D + radius * 0.026D, -phase + i * 1.3D,
                    alpha * 0.62F, BR, BG, BB);
        }
    }

    private static void drawGroundMirrorSeal(VertexConsumer vc, Matrix4f mat,
                                             double cx, double gy, double cz, double radius,
                                             double phase, float alpha, int seed) {
        if (alpha <= 0.004F || radius <= 0.1D) {
            return;
        }
        drawGroundRing(vc, mat, cx, gy, cz, radius, radius * 0.018D + 0.022D, 44,
                BR, BG, BB, alpha * 0.70F, phase);
        drawGroundRing(vc, mat, cx, gy + 0.004D, cz, radius * 0.76D,
                radius * 0.013D + 0.018D, 36, WR, WG, WB, alpha * 0.48F, -phase * 1.2D);
        drawGroundRing(vc, mat, cx, gy + 0.007D, cz, radius * 0.44D,
                radius * 0.012D + 0.016D, 30, BR, BG, BB, alpha * 0.42F, phase * 1.4D);
        drawGroundRing(vc, mat, cx, gy + 0.010D, cz, radius * 0.20D,
                radius * 0.012D + 0.016D, 24, WR, WG, WB, alpha * 0.56F, -phase * 1.7D);
        drawDashedGroundRing(vc, mat, cx, gy + 0.012D, cz, radius * 0.86D,
                radius * 0.008D + 0.012D, 24, BR, BG, BB, alpha * 0.50F, phase * 0.7D);
        for (int i = 0; i < 12; i++) {
            double sa = i * (Math.PI * 2.0D / 12.0D) + phase * 0.2D;
            P sp0 = new P(cx + Math.cos(sa) * radius * 0.24D, gy + 0.014D,
                    cz + Math.sin(sa) * radius * 0.24D);
            P sp1 = new P(cx + Math.cos(sa) * radius * 0.70D, gy + 0.014D,
                    cz + Math.sin(sa) * radius * 0.70D);
            drawFlatBeam(vc, mat, sp0, sp1, 0.012D + radius * 0.003D,
                    BR, BG, BB, alpha * 0.34F);
        }
        drawStarGlint(vc, mat, camOf(cx, gy, cz), new P(cx, gy + 0.16D, cz),
                0.12D + radius * 0.04D, phase * 1.3D, alpha * 0.60F, LR, LG, LB);
        for (int i = 0; i < 6; i++) {
            double a0 = i * (Math.PI * 2.0D / 6.0D) + 0.15D + phase * 0.4D;
            double a1 = a0 + Math.PI * 2.0D / 6.0D * 0.64D;
            P prev = null;
            for (int s = 0; s <= 8; s++) {
                double a = a0 + (a1 - a0) * s / 8.0D;
                P p = new P(cx + Math.cos(a) * radius * 0.89D, gy + 0.012D,
                        cz + Math.sin(a) * radius * 0.89D);
                if (prev != null) {
                    drawFlatBeam(vc, mat, prev, p, 0.022D + radius * 0.005D,
                            BR, BG, BB, alpha * 0.62F);
                }
                prev = p;
            }
        }
        for (int i = 0; i < 24; i++) {
            double a = i * (Math.PI * 2.0D / 24.0D);
            double r0 = radius * 0.95D;
            double r1 = radius * (i % 3 == 0 ? 1.08D : 1.04D);
            drawFlatBeam(vc, mat,
                    new P(cx + Math.cos(a) * r0, gy + 0.012D, cz + Math.sin(a) * r0),
                    new P(cx + Math.cos(a) * r1, gy + 0.012D, cz + Math.sin(a) * r1),
                    0.015D + radius * 0.004D, BR, BG, BB,
                    alpha * (i % 3 == 0 ? 0.72F : 0.38F));
        }
    }

    private static void drawOrbitRing(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      double radius, double halfWidth, int segments,
                                      float r, float g, float b, float alpha,
                                      double phase, boolean vertical) {
        if (alpha <= 0.004F) {
            return;
        }
        P prev = null;
        for (int i = 0; i <= segments; i++) {
            double a = phase + i * (Math.PI * 2.0D / segments);
            P p = vertical
                    ? new P(center.x + Math.cos(a) * radius, center.y + Math.sin(a) * radius,
                            center.z)
                    : new P(center.x + Math.cos(a) * radius, center.y,
                            center.z + Math.sin(a) * radius);
            if (prev != null) {
                drawScreenRibbon(vc, mat, cam, prev, p, halfWidth, r, g, b, alpha, alpha);
            }
            prev = p;
        }
    }

    // ------------------------------------------------------------------ primitives

    private static void drawShardBurst(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                       int seed, double age, double dur, int count,
                                       double maxDist, float alpha) {
        if (alpha <= 0.01F) {
            return;
        }
        double life = Math.max(0.35D, dur * 0.72D);
        for (int k = 0; k < count; k++) {
            Rng rng = new Rng(seed * 211 + k * 67 + 13);
            double z = 1.0D - 2.0D * ((k + 0.5D) / count) + (rng.next() - 0.5D) * 0.18D;
            z = Math.max(-1.0D, Math.min(1.0D, z));
            double phi = k * 2.399963229728653D + rng.next() * 0.4D;
            double rxy = Math.sqrt(Math.max(0.0D, 1.0D - z * z));
            P dir = norm(new P(Math.cos(phi) * rxy, z, Math.sin(phi) * rxy),
                    new P(0.0D, 1.0D, 0.0D));
            double delay = rng.next() * 0.07D;
            double a = age - delay;
            if (a < 0.0D || a > life) {
                continue;
            }
            double u = a / life;
            double dist = 0.18D + maxDist * (0.20D + 0.80D * rng.next())
                    * (1.0D - Math.pow(1.0D - u, 2.6D));
            double drop = 0.16D * u * u * (1.0D + rng.next());
            P p = add(center, scale(dir, dist));
            p = new P(p.x, p.y - drop, p.z);
            double size = (0.10D + 0.16D * rng.next()) * (0.85D + 0.25D * u);
            P spinAxis = norm(new P(rng.next() - 0.5D, rng.next() - 0.5D,
                    rng.next() - 0.5D), new P(0.0D, 1.0D, 0.0D));
            double spin = rng.next() * Math.PI * 2.0D + a * (2.5D + 3.5D * rng.next());
            P hint = norm(cross(spinAxis, new P(rng.next() - 0.5D, 1.0D,
                    rng.next() - 0.5D)), new P(1.0D, 0.0D, 0.0D));
            P e2 = norm(cross(spinAxis, hint), new P(0.0D, 0.0D, 1.0D));
            double cs = Math.cos(spin);
            double sn = Math.sin(spin);
            P uAx = add(add(scale(hint, cs), scale(cross(spinAxis, hint), sn)),
                    scale(spinAxis, dot(spinAxis, hint) * (1.0D - cs)));
            P vAx = add(add(scale(e2, cs), scale(cross(spinAxis, e2), sn)),
                    scale(spinAxis, dot(spinAxis, e2) * (1.0D - cs)));
            P nAx = norm(cross(uAx, vAx), spinAxis);
            float fa = alpha * (float) (1.0D - smooth01((u - 0.45D) / 0.55D));
            drawShard(vc, mat, cam, p, uAx, vAx, nAx, size, fa, seed + k * 31);
        }
    }

    private static void drawStarBurst(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      int seed, double age, double dur, int count,
                                      double maxDist, float alpha, double time) {
        if (alpha <= 0.01F) {
            return;
        }
        double life = Math.max(0.3D, dur * 0.62D);
        for (int k = 0; k < count; k++) {
            Rng rng = new Rng(seed * 131 + k * 37 + 5);
            double z = 1.0D - 2.0D * ((k + 0.5D) / count);
            double phi = k * 2.399963229728653D + rng.next() * 0.5D;
            double rxy = Math.sqrt(Math.max(0.0D, 1.0D - z * z));
            P dir = norm(new P(Math.cos(phi) * rxy, z, Math.sin(phi) * rxy),
                    new P(0.0D, 1.0D, 0.0D));
            double delay = rng.next() * 0.05D;
            double a = age - delay;
            if (a < 0.0D || a > life) {
                continue;
            }
            double u = a / life;
            double dist = 0.12D + maxDist * (0.15D + 0.85D * rng.next())
                    * (1.0D - Math.pow(1.0D - u, 2.8D));
            P p = add(center, scale(dir, dist));
            float fa = alpha * (float) (1.0D - smooth01((u - 0.35D) / 0.65D));
            double size = 0.14D + 0.20D * rng.next() * (1.0D - 0.35D * u);
            drawStarGlint(vc, mat, cam, p, size, time * 2.0D + k * 1.3D,
                    fa * 0.80F, k % 4 == 0 ? LR : WR, k % 4 == 0 ? LG : WG,
                    k % 4 == 0 ? LB : WB);
            if (k % 5 == 0) {
                drawStarGlint(vc, mat, cam, p, size * 0.5D, -time * 3.0D + k,
                        fa * 0.62F, BR, BG, BB);
            }
        }
    }

    private static void drawMiniPillars(VertexConsumer vc, Matrix4f mat, P cam,
                                        double x, double gy, double z, double radius,
                                        int seed, double time, float alpha,
                                        int count, double heightMul) {
        if (alpha <= 0.01F) {
            return;
        }
        for (int k = 0; k < count; k++) {
            Rng rng = new Rng(seed * 151 + k * 59 + 9);
            double ang = rng.next() * Math.PI * 2.0D;
            double rr = radius * (0.30D + 0.62D * rng.next());
            double h = (0.85D + 1.55D * rng.next()) * heightMul;
            double y = gy + 0.05D;
            double x0 = x + Math.cos(ang) * rr;
            double z0 = z + Math.sin(ang) * rr;
            float pulse = (float) (0.78D + 0.22D * Math.sin(time * 3.2D + k * 1.4D));
            drawBeam(vc, mat, cam, new P(x0, y, z0), new P(x0, y + h, z0),
                    0.08D, BR, BG, BB, alpha * 0.28F * pulse);
            drawBeam(vc, mat, cam, new P(x0, y, z0), new P(x0, y + h, z0),
                    0.026D, WR, WG, WB, alpha * 0.70F * pulse);
            drawStarGlint(vc, mat, cam, new P(x0, y + h, z0),
                    0.16D + 0.08D * rng.next(), time * 4.0D + k,
                    alpha * 0.72F * pulse, WR, WG, WB);
        }
    }

    private static void drawPillar(VertexConsumer vc, Matrix4f mat, P cam, P base,
                                   double height, double halfWidth, float alpha,
                                   double time) {
        if (alpha <= 0.01F || height <= 0.05D) {
            return;
        }
        P top = new P(base.x, base.y + height, base.z);
        float pulse = (float) (0.86D + 0.14D * Math.sin(time * 8.0D));
        drawBeam(vc, mat, cam, base, top, halfWidth * 2.2D, BR, BG, BB,
                alpha * 0.20F * pulse);
        drawBeam(vc, mat, cam, base, top, halfWidth, 0.86F, 0.95F, 1.0F,
                alpha * 0.44F * pulse);
        drawBeam(vc, mat, cam, base, top, halfWidth * 0.34D, WR, WG, WB,
                alpha * 0.92F * pulse);
        drawStarGlint(vc, mat, cam, top, halfWidth * 3.2D,
                time * 2.5D, alpha * 0.76F, WR, WG, WB);
    }

    /**
     * R1960：万莲华海花种/莲种——圆顶尖尾的椭圆种子本体（冰白内芯 + 与白莲同色系淡蓝种皮），
     * 带种脊高光、种脐与柔光；不再像对称菱形/花瓣，也不用长条光束画成针尖。
     */
    private static void drawSeed(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                 double size, double spin, float alpha, int seed) {
        if (alpha <= 0.01F || size <= 0.01D) {
            return;
        }
        P toCam = norm(sub(cam, center), new P(0.0D, 0.0D, 1.0D));
        P right = norm(cross(new P(0.0D, 1.0D, 0.0D), toCam), new P(1.0D, 0.0D, 0.0D));
        P up = norm(cross(toCam, right), new P(0.0D, 1.0D, 0.0D));
        double cs = Math.cos(spin);
        double sn = Math.sin(spin);
        P u = add(scale(up, cs), scale(right, sn));
        P v = add(scale(right, cs), scale(up, -sn));
        double h = size * 0.96D;
        double w = size * 0.56D;
        P top = add(center, scale(u, h * 0.94D));
        P ur = add(center, add(scale(v, w * 0.56D), scale(u, h * 0.70D)));
        P mr = add(center, add(scale(v, w * 0.98D), scale(u, h * 0.06D)));
        P lr = add(center, add(scale(v, w * 0.54D), scale(u, -h * 0.60D)));
        P tip = add(center, scale(u, -h * 1.06D));
        P ll = add(center, add(scale(v, -w * 0.54D), scale(u, -h * 0.60D)));
        P ml = add(center, add(scale(v, -w * 0.98D), scale(u, h * 0.06D)));
        P ul = add(center, add(scale(v, -w * 0.56D), scale(u, h * 0.70D)));
        P[] outline = {top, ur, mr, lr, tip, ll, ml, ul};
        float aCoat = Math.min(0.90F, alpha * 0.92F);
        for (int i = 0; i < outline.length; i++) {
            emitTri(vc, mat, center, outline[i], outline[(i + 1) % outline.length],
                    SR, SG, SB, aCoat);
        }
        // 内芯亮白种子体（略偏上、比种皮小一圈）
        P ic = add(center, scale(u, h * 0.06D));
        double ih = h * 0.64D;
        double iw = w * 0.64D;
        P iTop = add(ic, scale(u, ih * 0.94D));
        P iUR = add(ic, add(scale(v, iw * 0.56D), scale(u, ih * 0.70D)));
        P iMR = add(ic, add(scale(v, iw * 0.98D), scale(u, ih * 0.06D)));
        P iLR = add(ic, add(scale(v, iw * 0.54D), scale(u, -ih * 0.60D)));
        P iTip = add(ic, scale(u, -ih * 1.06D));
        P iLL = add(ic, add(scale(v, -iw * 0.54D), scale(u, -ih * 0.60D)));
        P iML = add(ic, add(scale(v, -iw * 0.98D), scale(u, ih * 0.06D)));
        P iUL = add(ic, add(scale(v, -iw * 0.56D), scale(u, ih * 0.70D)));
        P[] inner = {iTop, iUR, iMR, iLR, iTip, iLL, iML, iUL};
        float aW = Math.min(0.96F, alpha);
        for (int i = 0; i < inner.length; i++) {
            emitTri(vc, mat, ic, inner[i], inner[(i + 1) % inner.length],
                    WR, WG, WB, aW);
        }
        // 种脊高光与种脐（让形状读作种子而不是光点）
        P hiA = add(center, add(scale(v, w * 0.34D), scale(u, h * 0.42D)));
        P hiB = add(center, add(scale(v, w * 0.16D), scale(u, h * 0.02D)));
        drawScreenRibbon(vc, mat, cam, hiA, hiB, Math.max(0.007D, size * 0.042D),
                1.0F, 1.0F, 1.0F, alpha * 0.82F, alpha * 0.34F);
        P dot = add(center, add(scale(u, -h * 0.70D), scale(v, w * 0.06D)));
        drawSoftSprite(mat, cam, dot, Math.max(0.045D, size * 0.20D), UV_GLINT,
                SR, SG, SB, alpha * 0.54F);
        drawSoftSprite(mat, cam, center, size * 1.25D, UV_GLOW,
                SR, SG, SB, Math.min(0.34F, alpha * 0.34F));
    }

    private static void drawShard(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                  P u, P v, P n, double size, float alpha, int seed) {
        if (alpha <= 0.01F || size <= 0.01D) {
            return;
        }
        Rng rng = new Rng(seed * 131 + 37);
        double jag = 0.75D + 0.5D * rng.next();
        P p0 = add(center, add(scale(u, 0.72D * size), scale(v, -0.30D * size)));
        P p1 = add(center, add(scale(u, 0.16D * size), scale(v, 0.62D * size)));
        P p2 = add(center, add(scale(u, -0.68D * size), scale(v, 0.24D * size)));
        P p3 = add(center, add(scale(u, -0.24D * size), scale(v, -0.56D * jag * size)));
        float aW = Math.min(0.96F, alpha);
        float aB = Math.min(0.66F, alpha * 0.58F);
        emitColor(vc, mat, p0, 0.60F, 0.80F, 1.0F, aB);
        emitColor(vc, mat, p1, 1.0F, 1.0F, 1.0F, aW);
        emitColor(vc, mat, p2, 0.94F, 0.98F, 1.0F, aW * 0.90F);
        emitColor(vc, mat, p3, 0.58F, 0.78F, 1.0F, aB);
        P hi = add(p1, scale(n, 0.01D));
        emitColor(vc, mat, p1, 1.0F, 1.0F, 1.0F, aW * 0.82F);
        emitColor(vc, mat, p2, 1.0F, 1.0F, 1.0F, aW * 0.82F);
        emitColor(vc, mat, hi, 0.86F, 0.94F, 1.0F, alpha * 0.28F);
        emitColor(vc, mat, p3, 0.86F, 0.94F, 1.0F, alpha * 0.28F);
        drawBeam(vc, mat, cam, p1, p2, Math.max(0.008D, 0.018D * size / 0.20D),
                0.92F, 0.97F, 1.0F, alpha * 0.82F);
        if ((seed & 3) == 0) {
            double tw = 0.55D + 0.45D * Math.sin(alpha * 7.0D + seed);
            drawStarGlint(vc, mat, cam, p1, 0.06D + 0.07D * size / 0.20D,
                    seed * 0.7D, (float) (alpha * 0.74D * tw), 1.0F, 1.0F, 1.0F);
        }
    }

    private static void drawMirrorPanel(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                        P right, P up, P normal, double halfW, double halfH,
                                        float alpha, double time, int seed) {
        if (alpha <= 0.01F || halfW <= 0.02D || halfH <= 0.02D) {
            return;
        }
        drawSoftSprite(mat, cam, center, Math.max(halfW, halfH) * 1.75D,
                UV_GLOW, BR, BG, BB, Math.min(1.0F, alpha * 0.34F));
        double[] ox = {0.0D, 0.66D, 1.0D, 0.50D, -0.42D, -1.0D, -0.60D};
        double[] oy = {1.0D, 0.58D, -0.08D, -0.92D, -0.98D, 0.02D, 0.62D};
        P[] edge = new P[7];
        for (int i = 0; i < 7; i++) {
            edge[i] = add(center, add(scale(right, ox[i] * halfW),
                    scale(up, oy[i] * halfH)));
        }
        P lift = add(center, scale(normal, halfW * 0.03D));
        float aFill = Math.min(0.92F, alpha);
        for (int i = 0; i < 7; i++) {
            P a = edge[i];
            P b = edge[(i + 1) % 7];
            float shade = 0.72F + 0.14F * (i % 3);
            emitQuad(vc, mat, lift, a, b, b,
                    0.58F * shade, 0.80F * shade, 1.0F, aFill * 0.24F);
            emitQuad(vc, mat, b, b, a, lift,
                    0.86F, 0.94F, 1.0F, aFill * 0.10F);
        }
        P shA = add(center, add(scale(right, -0.74D * halfW), scale(up, 0.44D * halfH)));
        P shB = add(center, add(scale(right, 0.58D * halfW), scale(up, -0.64D * halfH)));
        drawBeam(vc, mat, cam, shA, shB, halfW * 0.20D, WR, WG, WB, aFill * 0.26F);
        drawBeam(vc, mat, cam, shA, shB, halfW * 0.055D, 1.0F, 1.0F, 1.0F, aFill * 0.62F);
        P shC = add(center, add(scale(right, 0.04D * halfW), scale(up, 0.52D * halfH)));
        P shD = add(center, add(scale(right, 0.72D * halfW), scale(up, -0.20D * halfH)));
        drawBeam(vc, mat, cam, shC, shD, halfW * 0.10D, BR, BG, BB, aFill * 0.26F);
        for (int i = 0; i < 7; i++) {
            P a = edge[i];
            P b = edge[(i + 1) % 7];
            drawBeam(vc, mat, cam, a, b, halfW * 0.055D, BR, BG, BB, aFill * 0.62F);
            drawBeam(vc, mat, cam, a, b, halfW * 0.022D, WR, WG, WB, aFill * 0.88F);
        }
        drawBeam(vc, mat, cam, edge[0], edge[3], halfW * 0.015D, BR, BG, BB, aFill * 0.34F);
        drawBeam(vc, mat, cam, edge[0], edge[4], halfW * 0.015D, BR, BG, BB, aFill * 0.28F);
        drawStarGlint(vc, mat, cam, edge[0], halfW * 0.42D, time * 2.6D + seed * 0.7D,
                aFill * 0.72F, WR, WG, WB);
        drawStarGlint(vc, mat, cam, center, halfW * 0.34D, -time * 1.9D + seed,
                aFill * 0.34F, BR, BG, BB);
    }

    private static void drawGroundRing(VertexConsumer vc, Matrix4f mat,
                                       double cx, double y, double cz, double radius,
                                       double halfWidth, int segments,
                                       float r, float g, float b, float alpha, double phase) {
        if (alpha <= 0.003F || radius <= 0.01D) {
            return;
        }
        for (int i = 0; i < segments; i++) {
            double a0 = phase + i * (Math.PI * 2.0D / segments);
            double a1 = phase + (i + 1) * (Math.PI * 2.0D / segments);
            double rIn = Math.max(0.02D, radius - halfWidth);
            double rOut = radius + halfWidth;
            P p0 = new P(cx + Math.cos(a0) * rIn, y, cz + Math.sin(a0) * rIn);
            P p1 = new P(cx + Math.cos(a0) * rOut, y, cz + Math.sin(a0) * rOut);
            P p2 = new P(cx + Math.cos(a1) * rOut, y, cz + Math.sin(a1) * rOut);
            P p3 = new P(cx + Math.cos(a1) * rIn, y, cz + Math.sin(a1) * rIn);
            emitQuad(vc, mat, p0, p1, p2, p3, r, g, b, alpha);
            emitQuad(vc, mat, p3, p2, p1, p0, r, g, b, alpha * 0.82F);
        }
    }

    private static void drawDashedGroundRing(VertexConsumer vc, Matrix4f mat,
                                             double cx, double y, double cz, double radius,
                                             double halfWidth, int dashes,
                                             float r, float g, float b, float alpha, double phase) {
        if (alpha <= 0.003F || radius <= 0.01D || dashes <= 0) {
            return;
        }
        double arc = Math.PI * 2.0D / dashes;
        double on = arc * 0.42D;
        for (int k = 0; k < dashes; k++) {
            double a0 = phase + k * arc;
            double a1 = a0 + on;
            double rIn = Math.max(0.02D, radius - halfWidth);
            double rOut = radius + halfWidth;
            P p0 = new P(cx + Math.cos(a0) * rIn, y, cz + Math.sin(a0) * rIn);
            P p1 = new P(cx + Math.cos(a0) * rOut, y, cz + Math.sin(a0) * rOut);
            P p2 = new P(cx + Math.cos(a1) * rOut, y, cz + Math.sin(a1) * rOut);
            P p3 = new P(cx + Math.cos(a1) * rIn, y, cz + Math.sin(a1) * rIn);
            emitQuad(vc, mat, p0, p1, p2, p3, r, g, b, alpha);
            emitQuad(vc, mat, p3, p2, p1, p0, r, g, b, alpha * 0.82F);
        }
    }

    private static void drawFlatBeam(VertexConsumer vc, Matrix4f mat, P a, P b,
                                     double halfWidth, float r, float g, float bl, float alpha) {
        if (alpha <= 0.003F) {
            return;
        }
        P dir = sub(b, a);
        double len = len(dir);
        if (len < 1.0E-5D) {
            return;
        }
        P side = scale(norm(new P(-dir.z, 0.0D, dir.x), new P(1, 0, 0)), halfWidth);
        P p0 = add(a, side);
        P p1 = add(a, scale(side, -1.0D));
        P p2 = add(b, scale(side, -1.0D));
        P p3 = add(b, side);
        emitQuad(vc, mat, p0, p1, p2, p3, r, g, bl, alpha);
        emitQuad(vc, mat, p3, p2, p1, p0, r, g, bl, alpha * 0.82F);
    }

    private static void drawBeam(VertexConsumer vc, Matrix4f mat, P cam, P a, P b,
                                 double halfWidth, float r, float g, float bl, float alpha) {
        if (alpha <= 0.003F) {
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
        emitQuad(vc, mat,
                new P(a.x - perp.x, a.y - perp.y, a.z - perp.z),
                new P(a.x + perp.x, a.y + perp.y, a.z + perp.z),
                new P(b.x + perp.x, b.y + perp.y, b.z + perp.z),
                new P(b.x - perp.x, b.y - perp.y, b.z - perp.z),
                r, g, bl, alpha);
        if (l > 2.5D && halfWidth >= 0.07D && alpha > 0.05F) {
            double gs = Math.max(0.20D, halfWidth * 5.0D);
            float ga = Math.min(1.0F, alpha * 0.55F);
            drawSoftSprite(mat, cam, a, gs, UV_GLOW, BR, BG, BB, ga);
            drawSoftSprite(mat, cam, b, gs, UV_GLOW, BR, BG, BB, ga);
        }
    }

    private static void drawScreenRibbon(VertexConsumer vc, Matrix4f mat, P cam, P a, P b,
                                         double halfWidth, float r, float g, float bl,
                                         float alphaA, float alphaB) {
        if (alphaA <= 0.002F && alphaB <= 0.002F) {
            return;
        }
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

    private static void drawShockRing(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      P normal, double maxRadius, double halfWidth,
                                      int segments, float r, float g, float b,
                                      float alpha, double phase) {
        if (alpha <= 0.01F || maxRadius <= 0.02D) {
            return;
        }
        maxRadius *= 0.5D;
        halfWidth *= 0.5D;
        alpha *= 0.5F;
        P n = norm(normal, new P(0.0D, 1.0D, 0.0D));
        P uAxis = norm(cross(n, new P(0.0D, 1.0D, 0.0D)), new P(1.0D, 0.0D, 0.0D));
        P vAxis = norm(cross(n, uAxis), new P(0.0D, 0.0D, 1.0D));
        P prev = null;
        for (int i = 0; i <= segments; i++) {
            double ang = phase + 2.0D * Math.PI * i / segments;
            P pt = add(center, add(scale(uAxis, Math.cos(ang) * maxRadius),
                    scale(vAxis, Math.sin(ang) * maxRadius)));
            if (prev != null) {
                drawScreenRibbon(vc, mat, cam, prev, pt, halfWidth * 1.9D, r, g, b,
                        alpha * 0.30F, alpha * 0.30F);
                drawScreenRibbon(vc, mat, cam, prev, pt, halfWidth * 0.55D,
                        1.0F, 1.0F, 1.0F, alpha * 0.88F, alpha * 0.88F);
            }
            prev = pt;
        }
    }

    private static void drawStarGlint(VertexConsumer vc, Matrix4f mat, P cam, P center,
                                      double radius, double rot, float alpha,
                                      float r, float g, float b) {
        if (alpha <= 0.004F || radius <= 0.005D) {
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
            double wOuter = radius * 0.14D;
            double wCore = radius * 0.048D;
            drawScreenRibbon(vc, mat, cam, center, mid, wOuter,
                    r * 0.72F, g * 0.86F, 1.0F, alpha * 0.38F, alpha * 0.22F);
            drawScreenRibbon(vc, mat, cam, mid, tip, wOuter * 0.20D,
                    r * 0.72F, g * 0.86F, 1.0F, alpha * 0.22F, 0.0F);
            drawScreenRibbon(vc, mat, cam, center, mid, wCore, r, g, b, alpha, alpha * 0.62F);
            drawScreenRibbon(vc, mat, cam, mid, tip, wCore * 0.18D,
                    r, g, b, alpha * 0.62F, 0.0F);
        }
        double cw = radius * 0.06D;
        drawScreenRibbon(vc, mat, cam, add(center, scale(u, -cw)), add(center, scale(u, cw)),
                cw, 1.0F, 1.0F, 1.0F, alpha, alpha);
        drawScreenRibbon(vc, mat, cam, add(center, scale(v, -cw)), add(center, scale(v, cw)),
                cw, 1.0F, 1.0F, 1.0F, alpha, alpha);
        drawSoftSprite(mat, cam, center, radius * 1.55D, UV_GLINT,
                r, g, b, Math.min(1.0F, alpha * 0.92F));
    }

    private static double[] cell(int col, int row) {
        return new double[] {col / 8.0D, row / 4.0D, (col + 1) / 8.0D, (row + 1) / 4.0D};
    }

    private static void drawSoftSprite(Matrix4f mat, P cam, P center, double halfSize,
                                       double[] uv, float r, float g, float b, float alpha) {
        if (ACTIVE_SPRITES == null || ACTIVE_POSE == null
                || alpha <= 0.004F || halfSize <= 0.01D) {
            return;
        }
        alpha *= SPRITE_BRIGHTNESS;
        if (alpha <= 0.004F) {
            return;
        }
        P toCam = norm(sub(cam, center), new P(0, 0, 1));
        P right = cross(new P(0, 1, 0), toCam);
        if (len(right) < 1.0E-4D) {
            right = cross(new P(1, 0, 0), toCam);
        }
        right = scale(norm(right, new P(1, 0, 0)), halfSize);
        P up = scale(norm(cross(toCam, right), new P(0, 1, 0)), halfSize);
        texSpriteQuad(ACTIVE_SPRITES, ACTIVE_POSE, mat, center, right, up,
                uv[0], uv[1], uv[2], uv[3], r, g, b, alpha, toCam);
    }

    private static void texSpriteQuad(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                      P c, P right, P up, double u0, double v0,
                                      double u1, double v1, float r, float g, float b,
                                      float alpha, P normal) {
        double insetU = (u1 - u0) * 0.002D;
        double insetV = (v1 - v0) * 0.002D;
        double a0 = u0 + insetU, a1 = u1 - insetU;
        double b0 = v0 + insetV, b1 = v1 - insetV;
        emitSpriteTex(vc, poseStack, mat,
                c.x - right.x - up.x, c.y - right.y - up.y, c.z - right.z - up.z,
                r, g, b, alpha, a0, b1, normal);
        emitSpriteTex(vc, poseStack, mat,
                c.x + right.x - up.x, c.y + right.y - up.y, c.z + right.z - up.z,
                r, g, b, alpha, a1, b1, normal);
        emitSpriteTex(vc, poseStack, mat,
                c.x + right.x + up.x, c.y + right.y + up.y, c.z + right.z + up.z,
                r, g, b, alpha, a1, b0, normal);
        emitSpriteTex(vc, poseStack, mat,
                c.x - right.x + up.x, c.y - right.y + up.y, c.z - right.z + up.z,
                r, g, b, alpha, a0, b0, normal);
    }

    private static void emitSpriteTex(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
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

    private static void emitTri(VertexConsumer vc, Matrix4f mat, P a, P b, P c,
                                float r, float g, float bl, float alpha) {
        emitQuad(vc, mat, a, b, c, c, r, g, bl, alpha);
    }

    private static void emitQuad(VertexConsumer vc, Matrix4f mat, P a, P b, P c, P d,
                                 float r, float g, float bl, float alpha) {
        emitColor(vc, mat, a, r, g, bl, alpha);
        emitColor(vc, mat, b, r, g, bl, alpha);
        emitColor(vc, mat, c, r, g, bl, alpha);
        emitColor(vc, mat, d, r, g, bl, alpha);
    }

    private static void emitColor(VertexConsumer vc, Matrix4f mat, P p,
                                  float r, float g, float b, float a) {
        vc.m_252986_(mat, (float) p.x, (float) p.y, (float) p.z).m_85950_(r, g, b, a).m_5752_();
    }

    private static void emitColorRGBA(VertexConsumer vc, Matrix4f mat,
                                      float x, float y, float z,
                                      float r, float g, float b, float a) {
        vc.m_252986_(mat, x, y, z).m_85950_(r, g, b, a).m_5752_();
    }

    private static float smooth01(double x) {
        double v = Math.max(0.0D, Math.min(1.0D, x));
        return (float) (v * v * (3.0D - 2.0D * v));
    }

    private static double easeOutCubic(double x) {
        double v = Math.max(0.0D, Math.min(1.0D, x));
        return 1.0D - (1.0D - v) * (1.0D - v) * (1.0D - v);
    }

    private static double clamp01(double x) {
        return Math.max(0.0D, Math.min(1.0D, x));
    }

    private static double smoothstep(double a, double b, double x) {
        if (a == b) {
            return x < a ? 0.0D : 1.0D;
        }
        double t = clamp01((x - a) / (b - a));
        return t * t * (3.0D - 2.0D * t);
    }

    private static P camOf(double x, double y, double z) {
        return new P(x, y + 3.0D, z + 3.0D);
    }

    private static final class P {
        final double x, y, z;

        P(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private static P add(P a, P b) { return new P(a.x + b.x, a.y + b.y, a.z + b.z); }
    private static P sub(P a, P b) { return new P(a.x - b.x, a.y - b.y, a.z - b.z); }
    private static P scale(P a, double s) { return new P(a.x * s, a.y * s, a.z * s); }

    private static P lerp(P a, P b, double t) {
        return new P(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
    }

    private static double len(P a) { return Math.sqrt(a.x * a.x + a.y * a.y + a.z * a.z); }

    private static double lenSq(P a) { return a.x * a.x + a.y * a.y + a.z * a.z; }

    private static double dot(P a, P b) { return a.x * b.x + a.y * b.y + a.z * b.z; }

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

    /** 确定性随机（同 FrostwingFX 的 LCG）。 */
    private static final class Rng {
        private long state;

        Rng(long seed) {
            this.state = seed * 6364136223846793005L + 1442695040888963407L;
        }

        static Rng of(int seed) {
            return new Rng(seed);
        }

        double next() {
            this.state = this.state * 6364136223846793005L + 1442695040888963407L;
            return ((this.state >>> 11) & 0x1FFFFFFFFFFFFFL) / (double) 0x20000000000000L;
        }
    }

    private static final class GeomBufferSource extends MultiBufferSource.BufferSource {
        GeomBufferSource() {
            super(new BufferBuilder(262144), new HashMap<>());
        }
    }

    private static final class SpriteBufferSource extends MultiBufferSource.BufferSource {
        SpriteBufferSource() {
            super(new BufferBuilder(65536), new HashMap<>());
        }
    }
}
