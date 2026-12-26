package com.maidsmart.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * R2018：Codex R2008 预览（B 版八式与 pearl 白莲）的即时几何绘制基元。
 *
 * <p>八式与霜翼共用珠白材质。资源不可用时用完整 QUADS 与原图集。
 */
@OnlyIn(Dist.CLIENT)
final class AngelVfxPaint {

    private static final double PI = Math.PI;
    private static final double TAU = Math.PI * 2.0D;
    private static final double D = Math.PI / 180.0D;

    static final V X = new V(1.0D, 0.0D, 0.0D);
    static final V Y = new V(0.0D, 1.0D, 0.0D);
    static final V Z = new V(0.0D, 0.0D, 1.0D);

    // R2008 pearl/optics.js. Keep the warning red independent.
    static final C WHITE = new C(1.21D, 1.21D, 1.21D);
    static final C ICE = new C(.79D, .93D, 1.12D);
    static final C SKY = new C(.55D, .70D, .89D);
    static final C BLUE = new C(.36D, .51D, .72D);
    static final C VIOLET = new C(.62D, .70D, .81D);
    static final C IRIS = new C(.78D, .83D, .90D);
    static final C GOLD = new C(1.05D, 1.04D, .98D);
    static final C WARM = new C(1.20D, 1.19D, 1.15D);
    static final C HOT = new C(1.40D, 0.123D, 0.067D);

    static final int KIND_FULL = 0;
    static final int KIND_ROYAL = 1;
    static final int KIND_MINI = 2;
    static final int KIND_FLIGHT = 3;
    static final int KIND_SKY = 4;

    private static final double[] UV_GLOW = {7.0D / 8.0D, 1.0D / 4.0D, 8.0D / 8.0D, 2.0D / 4.0D};
    private static final double[] UV_GLINT = {7.0D / 8.0D, 0.0D, 8.0D / 8.0D, 1.0D / 4.0D};
    private static final float SPRITE_BRIGHT = 0.50F;

    private AngelVfxPaint() {
    }

    // ------------------------------------------------------------------ math

    static final class V {
        final double x, y, z;

        V(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        V add(V o) { return new V(x + o.x, y + o.y, z + o.z); }
        V sub(V o) { return new V(x - o.x, y - o.y, z - o.z); }
        V mul(double k) { return new V(x * k, y * k, z * k); }
        V aff(V d, double k) { return new V(x + d.x * k, y + d.y * k, z + d.z * k); }
        double dot(V o) { return x * o.x + y * o.y + z * o.z; }
        double len() { return Math.sqrt(x * x + y * y + z * z); }
        V cross(V o) {
            return new V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
        }
        V unit(V fallback) {
            double l = len();
            return l < 1.0E-7D ? fallback : mul(1.0D / l);
        }
    }

    static final class C {
        final double r, g, b;

        C(double r, double g, double b) {
            this.r = r; this.g = g; this.b = b;
        }

        C mul(double k) { return new C(r * k, g * k, b * k); }
        C lerp(C o, double k) {
            return new C(r + (o.r - r) * k, g + (o.g - g) * k, b + (o.b - b) * k);
        }
        C add(C o, double k) {
            return new C(r + o.r * k, g + o.g * k, b + o.b * k);
        }
        double luma() { return 0.2126D * r + 0.7152D * g + 0.0722D * b; }
    }

    static V add(V a, V b) { return a.add(b); }
    static V sub(V a, V b) { return a.sub(b); }
    static V mul(V a, double k) { return a.mul(k); }
    static V aff(V a, V b, double k) { return a.aff(b, k); }
    static double dot(V a, V b) { return a.dot(b); }
    static V cross(V a, V b) { return a.cross(b); }
    static V unit(V a, V fallback) { return a.unit(fallback); }
    static V lerp(V a, V b, double k) {
        return new V(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k, a.z + (b.z - a.z) * k);
    }
    static C lerp(C a, C b, double k) { return a.lerp(b, k); }

    static double sat(double t) { return Math.max(0.0D, Math.min(1.0D, t)); }
    static double s(double t) {
        t = sat(t);
        return t * t * (3.0D - 2.0D * t);
    }
    static double ss(double a, double b, double t) { return s((t - a) / (b - a)); }
    static double eo(double t) { return 1.0D - Math.pow(1.0D - sat(t), 3.0D); }
    static double bell(double x, double w) { return Math.exp(-(x * x) / (w * w)); }
    static double env(double t, double attack, double hold, double end) {
        return ss(0.0D, attack, t) * (1.0D - ss(hold, end, t));
    }
    static double smoothstep(double a, double b, double x) {
        if (a == b) {
            return x < a ? 0.0D : 1.0D;
        }
        double t = sat((x - a) / (b - a));
        return t * t * (3.0D - 2.0D * t);
    }
    static double mod(double x, double d) {
        double r = x % d;
        return r < 0.0D ? r + d : r;
    }
    static double mod1(double x) { return mod(x, 1.0D); }
    static double rnd(double i) {
        return mod1(Math.sin(i * 127.1D + 32.72D) * 43758.5453123D);
    }
    static double gauss(double x) { return Math.exp(-(x * x)); }
    static double mod(double x) { return mod1(x); }

    static V polar(double ang, double r, double y) {
        return new V(Math.cos(ang) * r, y, Math.sin(ang) * r);
    }
    static V rad(V p, double ang, double r, double h) {
        return new V(p.x + Math.cos(ang) * r, p.y + h, p.z + Math.sin(ang) * r);
    }
    static V plane(V p, V u, V v, double a, double b) {
        return new V(p.x + u.x * a + v.x * b, p.y + u.y * a + v.y * b, p.z + u.z * a + v.z * b);
    }
    static V circle(V p, V u, V v, double ang, double r) {
        return plane(p, u, v, Math.cos(ang) * r, Math.sin(ang) * r);
    }
    static V spin(V u, V v, double ang) {
        return u.mul(Math.cos(ang)).add(v.mul(Math.sin(ang)));
    }
    static V[] basis(V n) {
        V u = cross(n, Math.abs(n.y) > 0.99D ? Z : Y).unit(X);
        return new V[] {u, cross(n, u).unit(Y)};
    }

    // ------------------------------------------------------------------ paths

    interface PathFn { V at(double u); }
    interface WidthFn { double at(double u); }
    interface ColorFn { C at(double u); }
    interface AlphaFn { double at(double u); }

    // ------------------------------------------------------------------ paint context

    static final class Paint {
        final VertexConsumer geom;
        final Matrix4f mat;
        final V eye;
        final double time;
        private final List<Sprite> sprites = new ArrayList<>();

        Paint(VertexConsumer geom, Matrix4f mat, V eye, double time) {
            this.geom = geom;
            this.mat = mat;
            this.eye = eye;
            this.time = time;
        }

        void emit(V p, C c, double a) {
            emit(p, c.r, c.g, c.b, a);
        }

        final boolean pearl = AngelHymnLayer.ready();

        void emit(V p, double r, double g, double b, double a) {
            // Keep transparent endpoints: dropping one shifts every following quad.
            vertex(p, r, g, b, a, -1, 0);
        }

        void vertex(V p, double r, double g, double b, double a, float u, float v) {
            VertexConsumer out = geom.m_252986_(mat, (float) p.x, (float) p.y, (float) p.z)
                    .m_85950_((float) sat(r), (float) sat(g), (float) sat(b), (float) sat(a));
            if (pearl) out.m_7421_(u, v);
            out.m_5752_();
        }

        void tri(V a, C ca, double aa, V b, C cb, double ab, V c, C cc, double ac) {
            // QUADS indices 012, 230: collapse the second triangle.
            quadC(a, ca, aa, b, cb, ab, c, cc, ac, c, cc, ac);
        }

        void quad(V a, V b, V c, V d, C col, double alpha) {
            emit(a, col, alpha);
            emit(b, col, alpha);
            emit(c, col, alpha);
            emit(d, col, alpha);
        }

        void quadC(V a, C ca, double aa, V b, C cb, double ab,
                   V c, C cc, double ac, V d, C cd, double ad) {
            emit(a, ca, aa);
            emit(b, cb, ab);
            emit(c, cc, ac);
            emit(d, cd, ad);
        }

        V fw(V at) { return at.sub(eye).unit(Z); }

        void seg(V p, V q, double w, C c, double a) {
            seg(p, q, w, c, a, w, a);
        }

        void seg(V p, V q, double w, C c, double a, double endW) {
            seg(p, q, w, c, a, endW, a);
        }

        void seg(V p, V q, double w, C c, double aP, double endW, double aQ) {
            if (Math.max(aP, aQ) < 0.003D || w + endW < 1.0E-5D) {
                return;
            }
            V dir = q.sub(p);
            if (dir.len() < 1.0E-6D) {
                return;
            }
            V side = dir.cross(eye.sub(p)).unit(Y);
            quadC(p.aff(side, -w), c, aP, p.aff(side, w), c, aP,
                    q.aff(side, endW), c, aQ, q.aff(side, -endW), c, aQ);
        }

        void ribbon(PathFn fn, int n, WidthFn w, ColorFn col, AlphaFn alpha, boolean ground) {
            if (n < 1) {
                return;
            }
            V prevP = fn.at(0.0D);
            V prevL = null, prevR = null;
            C prevC = null;
            double prevA = 0.0D;
            for (int j = 0; j <= n; j++) {
                double u = j / (double) n;
                V q = j == 0 ? prevP : fn.at(u);
                V before = j == 0 ? q : prevP;
                V after = j == n ? q : fn.at((j + 1.0D) / n);
                V tangent = after.sub(before);
                V side = tangent.cross(ground ? Y : eye.sub(q)).unit(X);
                double size = w.at(u);
                V left = q.aff(side, -size);
                V right = q.aff(side, size);
                C c = col.at(u);
                double aa = alpha.at(u);
                if (j > 0 && prevL != null) {
                    quadC(prevL, prevC, prevA, prevR, prevC, prevA,
                            right, c, aa, left, c, aa);
                }
                prevL = left;
                prevR = right;
                prevC = c;
                prevA = aa;
                prevP = q;
            }
        }

        void ribbonConst(PathFn fn, int n, double w, C c, double a, boolean ground) {
            ribbon(fn, n, u -> w, u -> c, u -> a, ground);
        }

        void arc(V p, V u, V v, double radius, double start, double len,
                 double w, C c, double a) {
            if (a < 0.002D || radius < 0.001D) {
                return;
            }
            int n = Math.max(8, (int) Math.ceil(Math.abs(len) * 10.0D));
            ribbon(t -> circle(p, u, v, start + t * len, radius), n,
                    t -> w * Math.pow(Math.max(0.0D, Math.sin(PI * t)), 0.56D),
                    t -> c, t -> a, false);
        }

        void groundRing(V p, double radius, double w, C c, double a,
                        double start, double len, boolean taper) {
            if (radius < 0.01D || a < 0.003D) {
                return;
            }
            int n = Math.max(7, (int) Math.ceil(Math.abs(len) * 18.0D));
            ribbon(t -> rad(p, start + t * len, radius, 0.0D), n,
                    taper ? t -> w * Math.sin(PI * t) : t -> w,
                    t -> c, t -> a, true);
        }

        void lineBloom(V a, V b, double w, C c, double q) {
            seg(a, b, w * 1.63D, c, q, w * 1.63D);
            seg(a, b, w * 0.133D, WHITE, q * 0.86D, w * 0.133D);
        }

        void glow(V p, double radius, C c, double a) {
            if (a < 0.002D || radius < 0.01D) {
                return;
            }
            sprites.add(new Sprite(p, radius, c, a, UV_GLOW));
        }

        void disc(V p, double radius, C c, double a) {
            if (a < 0.003D || radius < 0.01D) {
                return;
            }
            int n = 18;
            double inner = 0.48D;
            double midA = a * 0.55D;
            for (int i = 0; i < n; i++) {
                double a0 = TAU * i / n;
                double a1 = TAU * (i + 1) / n;
                V c0 = rad(p, a0, radius * inner, 0.0D);
                V c1 = rad(p, a1, radius * inner, 0.0D);
                V o0 = rad(p, a0, radius, 0.0D);
                V o1 = rad(p, a1, radius, 0.0D);
                tri(p, c, a * 0.82D, c0, c, midA, c1, c, midA);
                tri(c0, c, midA, o0, c, 0.0D, o1, c, 0.0D);
                tri(c0, c, midA, o1, c, 0.0D, c1, c, midA);
            }
        }

        void star(V p, double radius, C c, double a, double ang, double ratio) {
            if (a < 0.003D || radius < 0.005D) {
                return;
            }
            V fw = fw(p);
            V rt = cross(fw, Y).unit(X);
            if (rt.len() < 1.0E-5D) {
                rt = X;
            }
            V up = cross(rt, fw).unit(Y);
            V u = spin(rt, up, ang);
            V v = spin(up, rt, -ang);
            double ratio2 = ratio <= 0.0D ? 0.79D : ratio;
            // Taper both width and opacity to zero at the four tips.
            for (int sign = -1; sign <= 1; sign += 2) {
                seg(p, p.aff(u, sign * radius), radius * .032D, c, a * .85D, 0, 0);
                seg(p, p.aff(v, sign * radius * ratio2), radius * .032D, c, a * .85D, 0, 0);
            }
            sprites.add(new Sprite(p, radius * 1.42D, c, a * 0.86D, UV_GLINT));
        }

        void flare(V p, double radius, C c, double a, double ang) {
            if (a < 0.003D || radius < 0.01D) {
                return;
            }
            glow(p, radius * 0.92D, c, a * 0.41D);
            star(p, radius, c, a * 0.63D, ang, 0.55D);
            glow(p, radius * 0.61D, c, a * 0.48D);
        }

        void flushLight() {
            if (!pearl) return;
            for (Sprite s : sprites) {
                V front = eye.sub(s.p).unit(Z);
                V right = cross(Math.abs(front.y) > .999D ? X : Y, front).unit(X).mul(s.radius);
                V up = cross(front, right).unit(Y).mul(s.radius);
                float mode = s.uv == UV_GLOW ? -3 : -6;
                for (int k = 0; k < 4; k++) {
                    int x = k == 1 || k == 2 ? 1 : -1;
                    int y = k < 2 ? -1 : 1;
                    vertex(s.p.aff(right, x).aff(up, y), s.c.r, s.c.g, s.c.b, s.a, mode + x, y);
                }
            }
            sprites.clear();
        }

        void flushSprites(VertexConsumer spriteConsumer, PoseStack pose) {
            if (spriteConsumer == null || pose == null) {
                sprites.clear();
                return;
            }
            for (Sprite s : sprites) {
                drawSprite(spriteConsumer, pose, s);
            }
            sprites.clear();
        }

        private void drawSprite(VertexConsumer vc, PoseStack pose, Sprite s) {
            float alpha = (float) (sat(s.a) * SPRITE_BRIGHT);
            if (alpha <= 0.004F) {
                return;
            }
            V toCam = eye.sub(s.p).unit(Z);
            V right = cross(Y, toCam);
            if (right.len() < 1.0E-4D) {
                right = cross(X, toCam);
            }
            right = right.unit(X).mul(s.radius);
            V up = cross(toCam, right).unit(Y).mul(s.radius);
            double u0 = s.uv[0], v0 = s.uv[1], u1 = s.uv[2], v1 = s.uv[3];
            double insetU = (u1 - u0) * 0.002D;
            double insetV = (v1 - v0) * 0.002D;
            double a0 = u0 + insetU, a1 = u1 - insetU;
            double b0 = v0 + insetV, b1 = v1 - insetV;
            V[] corners = {
                    s.p.sub(right).sub(up), s.p.add(right).sub(up),
                    s.p.add(right).add(up), s.p.sub(right).add(up)
            };
            double[] us = {a0, a1, a1, a0};
            double[] vs = {b1, b1, b0, b0};
            for (int i = 0; i < 4; i++) {
                V q = corners[i];
                vc.m_252986_(mat, (float) q.x, (float) q.y, (float) q.z)
                        .m_85950_((float) sat(s.c.r), (float) sat(s.c.g),
                                (float) sat(s.c.b), alpha)
                        .m_7421_((float) us[i], (float) vs[i])
                        .m_86008_(OverlayTexture.f_118083_)
                        .m_85969_(0xF000F0)
                        .m_252939_(pose.m_85850_().m_252943_(),
                                (float) toCam.x, (float) toCam.y, (float) toCam.z)
                        .m_5752_();
            }
        }
    }

    private static final class Sprite {
        final V p;
        final double radius, a;
        final C c;
        final double[] uv;

        Sprite(V p, double radius, C c, double a, double[] uv) {
            this.p = p; this.radius = radius; this.c = c; this.a = a; this.uv = uv;
        }
    }

    // ------------------------------------------------------------------ flora / effects

    static V petal(Paint paint, V origin, V out, V side, V normal, double length,
                   double width, double unfold, double bend, double turn, double seed,
                   double alpha, C color, int detail) {
        int n = detail == 2 ? 12 : (detail == 1 ? 8 : 5);
        int m = detail == 2 ? 6 : (detail == 1 ? 4 : 2);
        PearlPetal pearl = new PearlPetal(seed, paint.time);
        double yaw = turn * 0.31D + Math.sin(seed * 4.0D + 0.42D) * 0.119D;
        V root = origin.aff(out, length * 0.032D);
        V[] points = new V[n + 1];
        V[] last = null;
        for (int j = 0; j <= n; j++) {
            double u = j / (double) n;
            double u2 = u * u;
            double curve = unfold + u * bend;
            double profile = Math.pow(Math.max(0.00001D,
                    Math.sin(PI * Math.pow(u, 0.94D))), 0.70D) * (0.74D + 0.43D * u);
            double w = width * profile;
            V mid = plane(root, out, normal, length * u * Math.sin(curve),
                    length * u * Math.cos(curve));
            mid = mid.aff(side, length * yaw * u2);
            V lateral = spin(side, normal, turn * u);
            V cup = normal.mul(Math.sin(curve)).sub(out.mul(Math.cos(curve)));
            V[] row = new V[m + 1];
            for (int k = 0; k <= m; k++) {
                double x = k * 2.0D / m - 1.0D;
                V sidePoint = mid.aff(lateral, x * w);
                row[k] = sidePoint.aff(cup, w * x * x * (0.31D + 0.15D * u));
            }
            if (j > 0) {
                for (int k = 0; k < m; k++) {
                    double ux0 = k / (double) m;
                    double ux1 = (k + 1.0D) / m;
                    double u0 = (j - 1.0D) / n;
                    double u1 = u;
                    V a = last[k];
                    V b = last[k + 1];
                    V c = row[k + 1];
                    V d = row[k];
                    pearl.emit(paint, a, ux0, u0, alpha);
                    pearl.emit(paint, b, ux1, u0, alpha);
                    pearl.emit(paint, c, ux1, u1, alpha);
                    pearl.emit(paint, d, ux0, u1, alpha);
                }
            }
            last = row;
            points[j] = row[0];
        }
        if (detail == 2) {
            double w = length * 0.004D;
            for (int k = 1; k < n; k++) {
                paint.seg(points[k], points[k + 1], w, ICE, alpha * (0.27D + 0.47D * k / n));
            }
        }
        return points[n];
    }

    /** UV is petal-local. RG packs the phase, B drives the travelling highlight. */
    private static final class PearlPetal {
        final double hi, lo, moving;

        PearlPetal(double seed, double time) {
            int phase = (int) Math.round(mod(seed, TAU) * 65535.0D / TAU);
            hi = (phase >>> 8) / 255.0D;
            lo = (phase & 255) / 255.0D;
            moving = .5D + .5D * Math.sin(seed + time * 1.42D);
        }

        void emit(Paint paint, V p, double ux, double uy, double alpha) {
            if (paint.pearl) {
                paint.vertex(p, hi, lo, moving, alpha, (float) ux, (float) uy);
                return;
            }
            double f = smoothstep(0, .86D, uy);
            double rim = .15D * smoothstep(.8D, 1, Math.abs(2 * ux - 1));
            double sheen = .09D * gauss((uy - .4D - .36D * moving) * 7);
            double add = rim + sheen;
            paint.emit(p, .23D + .74D*f + add, .31D + .65D*f + add,
                    .49D + .46D*f + add, alpha);
        }
    }

    static void lotus(Paint paint, V p, double radius, double t, double seed, double alpha,
                      int kind, V n) {
        if (alpha < 0.01D || t < 0.0D || radius < 0.01D) {
            return;
        }
        boolean royal = kind == KIND_ROYAL;
        boolean mini = kind == KIND_MINI;
        boolean flight = kind == KIND_FLIGHT;
        boolean slow = kind == KIND_SKY;
        double speed = royal ? 0.61D : (slow ? 1.04D : (flight ? 0.31D : (mini ? 0.56D : 0.64D)));
        V[] basis = basis(n);
        V U = basis[0], V = basis[1];
        int detail = mini ? 0 : 1;
        double spinA = seed * 1.973D + (0.36D * eo(t / speed) + 0.046D * t)
                * (mod(seed, 2.0D) >= 1.0D ? 1.0D : -1.0D);
        int[] count = royal ? new int[] {12, 10, 8, 6}
                : (mini ? new int[] {7, 6, 4} : new int[] {9, 8, 7, 5});
        List<PetalSpec> order = new ArrayList<>();
        double[] ringLen = {1.0D, 0.82D, 0.655D, 0.48D};
        double[] ringTilt = {0.0D, 21.0D, 42.0D, 63.0D};
        for (int k = 0; k < count.length; k++) {
            double phase = spinA + k * 0.385D;
            for (int j = 0; j < count[k]; j++) {
                double id = seed * 3.0D + j + k * 79.0D;
                double angle = phase + TAU * (j + 0.16D * rnd(id + 85.0D)) / count[k];
                V out = spin(U, V, angle);
                V side = spin(V, U, -angle);
                double delay = (0.115D * k + 0.115D * rnd(id + 2.0D)) * speed;
                double progress = sat((t - delay) / speed);
                double open = s(progress);
                double stretch = 1.0D + 0.075D * bell(progress - 0.79D, 0.18D);
                double f = sat((t - delay) / (speed * 0.27D));
                double len = radius * ringLen[k] * (0.88D + 0.18D * rnd(id + 23.0D))
                        * (0.55D + 0.45D * eo(progress * 1.8D)) * stretch;
                double tilt = (6.0D + (royal ? 86.0D : 88.0D) * open
                        - ringTilt[k] * open + (0.5D - rnd(id + 1.0D)) * 9.0D
                        + 2.6D * Math.sin(t * 2.1D + id) * open) * D;
                double curl = -(0.07D + 0.21D * open + 0.16D * rnd(id + 4.0D));
                V pivot = p.aff(n, k * radius * 0.037D);
                if (f > 0.01D) {
                    double z = pivot.aff(out, 0.55D * len * Math.sin(tilt)).dot(paint.fw(p));
                    order.add(new PetalSpec(out, side, len, k, alpha * s(f), id,
                            tilt, curl, pivot, open, z));
                }
            }
        }
        order.sort((a, b) -> Double.compare(b.z, a.z));
        for (PetalSpec b : order) {
            double g = mini ? 0.38D : (royal ? 0.305D : 0.365D);
            C color = new C(0.78D, 0.95D, 1.04D).lerp(new C(1.0D, 0.91D, 1.02D),
                    rnd(b.id) * 0.56D);
            V tip = petal(paint, b.pivot, b.out, b.side, n, b.len,
                    b.len * g * (0.86D + 0.23D * rnd(b.id)), b.tilt, b.curl,
                    0.42D * (rnd(b.id + 249.0D) - 0.5D) + 0.10D * Math.sin(t * 2.2D + b.id),
                    b.id, b.alpha, color, mini ? 0 : (royal || slow || flight ? 2 : detail));
            if (!mini && b.k < 2) {
                double blink = Math.pow(0.5D + 0.5D * Math.cos(t * 4.3D + b.id * 54.0D), 6.0D);
                paint.star(tip, radius * (0.042D + 0.12D * blink),
                        mod(b.id, 3.0D) >= 1.0D ? ICE : WARM,
                        b.alpha * b.open * (0.2D + 0.77D * blink), 0.12D + b.id * 0.47D, 1.36D);
            }
        }
        double open = s(t / speed);
        V center = p.aff(n, radius * (0.6D - 0.25D * open));
        paint.glow(center, radius * 0.59D, SKY, 0.16D * alpha);
        if (!mini) {
            for (int i = 0; i < 19; i++) {
                double ang = TAU * i / 19.0D + 0.23D * t;
                V tip = circle(p, U, V, ang,
                        radius * (0.11D + 0.09D * rnd(i + seed)) * open)
                        .aff(n, radius * (0.43D + rnd(i * 15.0D + seed) * 0.21D));
                paint.seg(p.aff(n, radius * 0.06D), tip, radius * 0.0046D, GOLD,
                        0.76D * open * alpha, radius * 0.0026D);
                paint.glow(tip, radius * 0.025D, WARM, alpha * 0.84D);
            }
            paint.star(center, radius * 0.25D, GOLD, alpha * 0.38D, 0.0D, 1.36D);
        }
    }

    private static final class PetalSpec {
        final V out, side, pivot;
        final double len, alpha, id, tilt, curl, open, z;
        final int k;

        PetalSpec(V out, V side, double len, int k, double alpha, double id,
                  double tilt, double curl, V pivot, double open, double z) {
            this.out = out; this.side = side; this.len = len; this.k = k;
            this.alpha = alpha; this.id = id; this.tilt = tilt; this.curl = curl;
            this.pivot = pivot; this.open = open; this.z = z;
        }
    }

    static void shard(Paint paint, V p, V axis, V edge, double r, double w, C tint,
                      double alpha, double seed, boolean extra) {
        if (r < 0.005D || alpha < 0.005D) {
            return;
        }
        V R = edge.mul(w);
        V T = axis.mul(r);
        V q = p.aff(T, 1.0D);
        V right = plane(p, R, T, 1.0D, 0.10D + 0.31D * rnd(seed));
        V tip = plane(p, R, T, 0.15D, -0.9D);
        V left = plane(p, R, T, -0.83D, -0.3D + 0.69D * rnd(seed + 2.0D));
        V heart = plane(p, R, T, 0.04D, -0.18D);
        C cLeft = tint.mul(0.61D);
        C cRight = tint.mul(0.89D);
        paint.tri(left, cLeft, alpha, tip, tint, alpha, right, cRight, alpha);
        paint.tri(right, cRight, alpha, q, tint, alpha, left, cLeft, alpha);
        if (extra) {
            V f = axis.cross(edge).unit(Z);
            V b = heart.aff(f, 0.18D * w);
            paint.tri(left, ICE, alpha * 0.39D, q, ICE, alpha * 0.39D,
                    b, ICE, alpha * 0.39D);
            paint.tri(q, ICE, alpha * 0.39D, b, ICE, alpha * 0.39D,
                    left, ICE, alpha * 0.39D);
            paint.seg(q, left, w * 0.049D, WHITE, alpha * 0.91D, w * 0.016D);
            paint.seg(right, tip, w * 0.042D,
                    mod(seed, 3.0D) >= 1.0D ? ICE : WARM, alpha * 0.89D, 0.0D);
            paint.seg(q, b, w * 0.021D, ICE, alpha * 0.76D, w * 0.01D);
        }
    }

    static void mirror(Paint paint, V p, V axis, V edge, double r, C tint, double life,
                       double seed, double sweep) {
        if (life < 0.01D) {
            return;
        }
        V front = edge.cross(axis).unit(Z);
        V F = axis.mul(r);
        V R = edge.mul(0.61D * r);
        double[][] rim = {
                {0.0D, 1.15D}, {0.82D, 0.27D}, {0.8D, -0.37D},
                {0.03D, -1.06D}, {-0.75D, -0.39D}, {-0.94D, 0.21D}
        };
        V[] pts = new V[rim.length];
        for (int i = 0; i < rim.length; i++) {
            pts[i] = plane(p, R, F, rim[i][0], rim[i][1]);
        }
        V origin = p.aff(front, r * 0.137D);
        V facet = origin.aff(R, -0.18D);
        C facetC = WHITE;
        for (int i = 0; i < rim.length; i++) {
            int j = (i + 1) % rim.length;
            V u = pts[i], v = pts[j];
            C c = tint.lerp(new C(0.43D, 0.39D, 0.88D), rnd(i * seed + 24.0D) * 0.8D);
            paint.tri(u, c, life * 0.93D, v, c, life * 0.93D, facet, facetC, life * 0.97D);
            paint.tri(facet, facetC, life * 0.97D, v, c, life * 0.93D, u, c, life * 0.93D);
            paint.seg(u, v, r * 0.018D, ICE, life * 0.9D, r * 0.007D);
            paint.seg(lerp(u, p, 0.13D), lerp(v, p, 0.13D), r * 0.0088D,
                    (i & 1) == 0 ? ICE : WARM, 0.7D * life, r * 0.002D);
        }
        double angle = 0.21D * Math.sin(seed * 4.0D + paint.time * 2.0D);
        V proj = plane(origin, R, F, 0.1D, 0.053D);
        paint.star(proj, r * 0.53D, WARM, 0.49D * life, angle, 1.39D);
        paint.star(pts[0], r * 0.56D, WHITE, (0.46D + 0.42D * sweep) * life,
                angle + 0.24D, 1.52D);
        paint.star(pts[3], r * 0.56D, WHITE, (0.46D + 0.42D * sweep) * life,
                angle + 0.24D, 1.52D);
        double light = ss(0.01D, 0.7D, sweep);
        paint.glow(origin, r * 1.64D, tint, (0.34D + 0.47D * light) * life);
        if (light > 0.02D) {
            paint.flare(proj, r * 0.76D, ICE, (0.13D + 0.28D * light) * life, angle);
        }
    }

    static void embers(Paint paint, V p, double t, double life, double radius, int count,
                       double seed, double intensity, int kind) {
        if (t < 0.0D || t >= life || intensity < 0.005D) {
            return;
        }
        C[] palette = {WHITE, SKY, ICE, WARM, VIOLET, ICE, GOLD};
        for (int j = 0; j < count; j++) {
            double id = seed + j * 17.0D;
            double u = (t / life - 0.105D * rnd(id)) * (1.04D + 0.49D * rnd(id + 1.0D));
            if (u <= 0.0D || u >= 1.0D) {
                continue;
            }
            double a = env(u, 0.055D, 0.26D, 1.0D) * intensity;
            double angle = j * 2.399963D + 6.0D * rnd(id + 2.0D);
            double rad = radius * (0.16D + 0.89D * rnd(id + 3.0D));
            double h = radius * (0.055D + 0.48D * rnd(id + 6.0D))
                    * (kind == 1 ? 1.82D : (kind == 2 ? 0.31D : 1.0D));
            V b = emberPoint(p, angle, rad, h, id, u);
            double tail = Math.max(0.0D,
                    u - (0.117D + 0.13D * rnd(id + 5.0D)) * (1.0D - u));
            V aa = emberPoint(p, angle, rad, h, id, tail);
            double size = radius * (0.006D + 0.027D * Math.pow(rnd(id + 14.0D), 2.0D))
                    * (1.0D - 0.55D * u);
            C c = palette[(int) mod(j + seed, 7.0D)];
            if (j % 5 == 0 && kind != 2) {
                double spin = u * 5.7D + id;
                V axis = new V(Math.cos(spin), Math.sin(spin), 0.32D).unit(Z);
                V edge = new V(Math.sin(spin) * 0.81D, -0.52D * Math.cos(spin), 0.76D).unit(X);
                shard(paint, b, axis, edge, size * 2.3D, size * 1.18D, c, a, id * 0.7D, true);
            } else {
                paint.seg(aa, b, 0.003D * radius, c, 0.0D, size * 0.36D, a * 0.86D);
                if (j % 3 == 1) {
                    paint.star(b, size * 4.1D, c,
                            a * (0.68D + 0.3D * Math.cos(u * 11.0D + id)), 0.3D + u, 1.13D);
                } else {
                    paint.glow(b, size * 2.2D, c, a * 0.89D);
                }
            }
        }
    }

    private static V emberPoint(V p, double angle, double radius, double h, double id, double q) {
        double r = radius * (1.0D - Math.pow(1.0D - q, 2.65D));
        double y = h * q * (3.3D - 3.02D * q) + 0.028D * radius * q;
        return rad(p, angle + 0.17D * q * Math.sin(id), r, y);
    }

    static void scatter(Paint paint, V p, double t, double life, double radius, int count,
                        double seed, double alpha) {
        if (t <= 0.0D || t >= life) {
            return;
        }
        V fw = paint.fw(p);
        for (int j = 0; j < count; j++) {
            double id = seed + j * 11.0D;
            double u = (t / life - 0.16D * rnd(id)) * (1.0D + 0.3D * rnd(id + 3.0D));
            if (u < 0.0D || u >= 1.0D) {
                continue;
            }
            double phi = j * 2.39996D + seed;
            double drift = u * (0.43D + 0.26D * rnd(id + 1.0D));
            double x = phi + drift;
            double d = eo(u) * radius * (0.33D + 0.78D * rnd(id + 17.0D));
            double h = radius * (0.25D + 0.65D * rnd(id + 18.0D)) * (2.8D * u - 2.49D * u * u);
            V q = rad(p, x, d, h);
            double swing = u * 7.05D + phi;
            double size = radius * (0.023D + 0.06D * rnd(id + 16.0D)) * (1.0D - 0.41D * u);
            C fcol = new C(Math.cos(x), Math.sin(swing), Math.cos(swing));
            V f = new V(fcol.r, fcol.g, fcol.b).unit(X);
            V l = cross(f, fw).cross(X).unit(Y);
            V n = cross(f, l).unit(Z);
            double fade = alpha * env(u, 0.065D, 0.36D, 0.94D);
            petal(paint, q, f, l, n, size, size * 0.40D, 1.04D, 0.67D,
                    0.58D * Math.sin(swing), id, fade, new C(0.91D, 0.97D, 1.11D), 0);
            if (j % 3 == 0) {
                paint.glow(q, 0.97D * size, ICE, 0.48D * fade);
            }
        }
    }

    static void surge(Paint paint, V p, double radius, double t, double life, C c, double force) {
        double u = t / life;
        if (u <= 0.0D || u >= 1.0D) {
            return;
        }
        double b = eo(u);
        double rr = radius * b;
        double al = env(u, 0.055D, 0.11D, 1.0D) * force;
        paint.disc(p, rr * 1.27D, c, 0.16D * al);
        for (int j = 0; j < 7; j++) {
            double phase = j * 0.90D + 0.2D * Math.sin(j * 6.0D) + 0.29D * u;
            paint.groundRing(p, rr * (1.0D - 0.05D * rnd(j + 2.0D)),
                    radius * (0.018D - 0.011D * u),
                    j % 3 == 0 ? WHITE : c, al, phase, 0.63D + 0.51D * rnd(j + 1.0D), true);
            paint.groundRing(p, rr * (0.83D + 0.11D * rnd(j)),
                    radius * 0.0035D, (j & 1) == 0 ? ICE : WARM, al * 0.79D,
                    phase - 0.3D, 0.63D, true);
        }
        for (int j = 0; j < 24; j++) {
            V p0 = rad(p, j * 2.4D, radius * b * (0.85D + 0.23D * rnd(j)), 0.02D);
            V p1 = rad(p0, j * 2.4D, radius * 0.09D * (1.0D - u), radius * rnd(j) * 0.05D);
            paint.seg(p0, p1, radius * 0.006D, WHITE, al * 0.85D, 0.0D);
        }
    }

    static void warning(Paint paint, V p, double radius, double t, double life) {
        double a = ss(0.0D, 0.12D, t) * (1.0D - ss(life - 0.05D, life, t));
        if (a < 0.004D) {
            return;
        }
        double pulse = 0.56D + 0.38D * ss(0.35D, 0.99D, t / life);
        double w = Math.max(0.068D, radius * 0.006D);
        C c = new C(1.37D, 0.125D, 0.105D);
        C hot = new C(1.40D, 0.46D, 0.31D);
        paint.groundRing(p, radius, w, c, a * 0.98D, 0.0D, TAU, false);
        paint.groundRing(p, radius, w * 3.2D, hot, a * 0.172D, 0.0D, TAU, false);
        for (int k = 0; k < 12; k++) {
            double angle = TAU * k / 12.0D;
            V pt = rad(p, angle, radius, 0.0D);
            paint.groundRing(p, radius * 0.963D, w * 0.55D,
                    new C(1.3D, 0.48D, 0.31D), a * pulse, angle - 0.17D, 0.34D, true);
            double len = w * (k % 3 == 0 ? 8.0D : 4.0D);
            V v = rad(p, angle, radius - len, 0.015D);
            V v1 = rad(pt, angle + 1.57079632679D, len * 0.47D, 0.0D);
            V v2 = rad(pt, angle - 1.57079632679D, len * 0.47D, 0.0D);
            paint.quad(v, v1, pt, v2, new C(1.4D, 0.31D, 0.22D), a * 0.81D);
        }
    }
}
