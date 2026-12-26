package com.maidsmart.client;

import static com.maidsmart.client.AngelVfxPaint.*;

import java.util.ArrayList;
import java.util.List;

/**
 * R2018：Codex R2008「白莲复调（pearl）」八式预览的客户端绘制。
 *
 * <p>只负责按现有的字段 / 弹道 / 冲击事件重画八式；所有形状、时序与 pearl
 * 调色都来自预览脚本，不读取服务端额外状态，也不修改结算。
 */
final class AngelVfxSpellB {

    private static final double PI = Math.PI;
    private static final double TAU = Math.PI * 2.0D;
    private static final double D = Math.PI / 180.0D;

    private static final double[] WIND = {1.0D, 1.0D, 1.0D, 1.0D, 10.0D, 1.0D, 10.0D, 1.0D};
    private static final boolean[] ULT = {false, false, false, false, true, false, true, false};
    private static final boolean[] AREA = {true, false, true, true, true, false, true, true};

    private AngelVfxSpellB() {
    }

    private static final class MRng {
        private long state;

        MRng(long seed) {
            this.state = seed;
            next();
        }

        double next() {
            this.state = this.state * 6364136223846793005L + 1442695040888963407L;
            return ((this.state >>> 11) & 0x1FFFFFFFFFFFFFL) / 9007199254740992.0D;
        }
    }

    // ------------------------------------------------------------------ fields

    static void renderField(Paint paint, int type, int flags, int seed,
                            double x, double y, double z,
                            double a, double b, double c, double ageSec, double timeSec,
                            V caster) {
        double gy = y - 0.85D;
        V G = new V(x, gy + 0.05D, z);
        V C = new V(x, gy + 0.85D, z);
        switch (type) {
            case 12 -> {
                int kind = (flags >>> 8) & 0xF;
                if (kind < 0 || kind >= 8) {
                    kind = 0;
                }
                double lifeSec = Math.max(0.05D, c * 0.05D);
                if (lifeSec < 0.2D) {
                    lifeSec = WIND[kind];
                }
                double tRel = ageSec - lifeSec;
                if (tRel < 0.10D) {
                    guide(paint, kind, new V(x, gy, z), ageSec, tRel);
                }
            }
            case 11 -> {
                int kind = (flags >>> 8) & 0xF;
                if (kind < 0 || kind >= 8) {
                    kind = 2;
                }
                double lifeSec = Math.max(0.05D, c * 0.05D);
                double radius = Math.max(0.5D, a);
                if (kind == 2 && lifeSec <= 0.62D) {
                    pillarPre(paint, G, C, radius, ageSec, seed);
                } else if (!ULT[kind]) {
                    double u = sat(ageSec / Math.max(0.05D, lifeSec));
                    earlyCueAt(paint, kind, G, C, radius, u, caster);
                }
            }
            case 14 -> {
                double lifeSec = Math.max(0.05D, c * 0.05D);
                warning(paint, G, Math.max(0.5D, a), ageSec, lifeSec);
            }
            case 7 -> {
                double lifeSec = Math.max(0.5D, c * 0.05D);
                meteorSkyfall(paint, G, gy, Math.max(1.0D, a), ageSec, lifeSec, seed);
            }
            case 8 -> {
                domain(paint, G, gy, Math.max(1.0D, a), ageSec, false, seed);
            }
            case 10 -> {
                domain(paint, G, gy, Math.max(1.0D, a), ageSec, true, seed);
            }
            case 13 -> {
                V sky = new V(x, gy + Math.max(1.0D, a), z);
                seaSky(paint, sky, G, gy, ageSec, seed, c);
            }
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------ projectiles

    static void renderProj(Paint paint, int style, int seed,
                           double sx, double sy, double sz,
                           double ex, double ey, double ez,
                           int flightTicks, double ageSec, double timeSec) {
        V start = new V(sx, sy, sz);
        V end = new V(ex, ey, ez);
        double flightSec = Math.max(0.05D, flightTicks * 0.05D);
        switch (style) {
            case 26 -> bloomFlight(paint, start, end, seed, flightSec, ageSec, timeSec);
            case 21 -> volleyBlade(paint, start, end, seed, flightSec, ageSec, timeSec);
            case 25 -> meteorFlight(paint, start, end, seed, flightSec, ageSec, timeSec);
            case 20 -> lensLance(paint, start, end, ageSec, timeSec);
            case 22 -> seaMainSeed(paint, start, end, ageSec);
            case 27 -> seaPetal(paint, start, end, seed, flightSec, ageSec);
            case 24 -> {
                V head = lerp(start, end, sat(ageSec / flightSec));
                V tail = lerp(start, head, Math.max(0.0D, sat(ageSec / flightSec) - 0.35D));
                paint.seg(tail, head, 0.055D, SKY, 0.40D, 0.02D);
                paint.star(head, 0.42D, WHITE, 0.88D, timeSec * 5.0D + seed, 1.35D);
            }
            default -> {
                V head = lerp(start, end, sat(ageSec / flightSec));
                paint.star(head, 0.28D, WHITE, 0.65D, timeSec * 4.0D, 1.35D);
            }
        }
    }

    private static void bloomFlight(Paint paint, V start, V end, int seed,
                                    double flightSec, double ageSec, double timeSec) {
        double pt = sat(ageSec / flightSec);
        if (pt >= 1.0D) {
            return;
        }
        double t = pt * 0.70D;
        V dir = end.sub(start).unit(new V(1.0D, 0.0D, 0.0D));
        V head = lerp(start, end, pt);
        V[] basis = basis(dir);
        V U = basis[0], V = basis[1];
        double h = 28.0D * t;
        double q = ss(0.0D, 0.063D, t);
        V line0 = head.aff(dir, -Math.min(t * 28.0D, 10.6D));
        double thickness = 1.14D * ss(0.01D, 0.24D, t);
        for (int j = 0; j < 5; j++) {
            final int jj = j;
            PathFn path = z -> circle(line0.aff(dir, Math.min(t * 28.0D, 10.6D) * z),
                    U, V, 1.257D * jj + z * 4.6D + t * 5.1D,
                    (0.18D + 0.89D * z + 0.21D * Math.sin(t * 12.0D + z * 3.0D)) * thickness);
            paint.ribbon(path, 36, x -> x * (0.09D + 0.16D * x),
                    x -> (jj % 2 != 0 ? BLUE : VIOLET).lerp(ICE, x),
                    x -> x * q * 0.88D, false);
            if ((j & 1) == 0) {
                paint.ribbon(path, 33, x -> 0.016D * x,
                        x -> jj == 2 ? WARM : WHITE, x -> x * q * 0.75D, false);
            }
        }
        V lineEnd = head.aff(dir, -Math.min(t * 28.0D, 10.6D));
        paint.seg(lineEnd, head, 0.012D, SKY, 0.0D, 0.60D, 0.98D);
        for (int j = 0; j < 26; j++) {
            double z = mod(0.78D * j - t * 1.8D);
            V c = circle(head.aff(dir, -Math.min(t * 28.0D, 10.6D) * (1.0D - z)), U, V,
                    j * 2.4D + z * 4.6D, 1.23D * rnd(j + 129.0D) * q);
            paint.star(c, 0.17D + 0.16D * rnd(j), j % 5 != 0 ? ICE : WARM,
                    z * q, 0.45D, 1.44D);
        }
        double lotusRadius = (1.04D + 0.52D * eo(t / 0.32D))
                * (1.0D - 0.19D * ss(0.61D, 0.7D, t));
        lotus(paint, head, lotusRadius, t + 0.04D, 6.0D, 1.0D, KIND_FLIGHT,
                new V(-0.19D, 1.0D, 0.43D).unit(Y));
        paint.glow(head, 2.2D, SKY, 0.37D);
        paint.disc(new V(head.x, head.y - 0.81D + 0.04D, head.z), 3.8D, SKY, 0.39D);
        paint.star(head.aff(dir, 0.97D), 1.36D, WHITE, 0.81D, 0.22D, 1.35D);
    }

    private static void volleyBlade(Paint paint, V start, V end, int seed,
                                    double flightSec, double ageSec, double timeSec) {
        double u = ageSec / 2.5D;
        double a = 1.0D - ss(0.98D, 1.13D, u);
        if (ageSec > 2.5D) {
            a *= Math.max(0.0D, 1.0D - (ageSec - 2.5D) / 0.42D);
        }
        if (a <= 0.004D || u > 1.15D) {
            return;
        }
        final double aa = a;
        double id = seed;
        V dir = end.sub(start).unit(new V(0.0D, 0.0D, 1.0D));
        V q = lerp(start, end, sat(u));
        V side = cross(Y, dir).unit(X);
        V rise = cross(dir, side).unit(Y);
        double angle = id * 1.63D + 0.78D * Math.sin(5.0D * ageSec + id);
        V lateral = spin(side, rise, angle);
        double len = Math.min(6.85D, ageSec * 9.6D);
        for (int j = 0; j < 3; j++) {
            final int jj = j;
            PathFn path = x -> circle(q.aff(dir, -(1.0D - x) * len), side, rise,
                    angle + (1.0D - x) * 2.73D + jj * 2.1D,
                    (0.28D + 0.21D * (1.0D - x)) * ss(0.02D, 0.15D, ageSec));
            paint.ribbon(path, 24, x -> x * (jj == 0 ? 0.187D : 0.058D),
                    x -> jj == 2 ? IRIS : ICE, x -> x * 0.83D * aa, false);
        }
        for (int k = 0; k < 8; k++) {
            double z = mod(ageSec * 1.83D + 0.77D * k + id * 0.35D);
            V y = circle(q.aff(dir, -len * z), side, rise, angle + k * 1.2D, 0.45D * z + 0.27D);
            paint.star(y, 0.22D + 0.19D * rnd(id + k), k == 2 ? WARM : ICE,
                    a * (1.0D - z), 0.23D, 1.18D);
        }
        V n = dir.mul(0.89D).add(Y.mul(0.35D)).unit(Y);
        V fw = paint.fw(q);
        V wing = cross(n, fw).unit(lateral);
        V wingUnit = wing.unit(lateral);
        V spinWing = spin(wingUnit, cross(n, wingUnit).unit(Y),
                0.59D * Math.sin(ageSec * 6.0D + id));
        shard(paint, q, n, spinWing, 1.19D, 0.51D, ICE, a, id + 0.9D, true);
        paint.seg(q.aff(n, -0.88D), q.aff(n, 1.19D), 0.018D, WHITE, a, 0.039D);
        paint.star(q.aff(n, 1.1D), 0.54D, WHITE, 0.93D * a, 0.28D, 1.44D);
        paint.glow(q, 1.84D, SKY, 0.42D * a);
        paint.disc(new V(q.x, q.y - 0.81D + 0.036D, q.z), 1.93D, SKY, 0.27D * a);
    }

    private static void meteorFlight(Paint paint, V start, V end, int seed,
                                     double flightSec, double ageSec, double timeSec) {
        double k = ageSec / flightSec;
        if (k <= 0.0D || k >= 1.0D) {
            return;
        }
        double id = mod(seed, 997.0D);
        V p = lerp(start, end, sat(k));
        V dir = end.sub(start).unit(new V(0.0D, -1.0D, 0.0D));
        double a = ss(0.0D, 0.05D, k);
        V fw = paint.fw(p);
        V camRt = cross(fw, Y).unit(X);
        V orient = spin(camRt, fw, 0.78D * Math.sin(ageSec * 6.0D + id));
        V from = lerp(start, end, Math.max(0.0D, k - 0.46D));
        double bend = Math.sin(id * 4.7D) * 1.29D;
        PathFn tail = z -> lerp(from, p, z)
                .aff(camRt, Math.sin(z * 3.2D + id * 0.54D) * bend * (1.0D - z) * 0.72D);
        C hue = mod(id, 7.0D) < 1.0D ? IRIS : (mod(id, 2.0D) >= 1.0D ? SKY : ICE);
        paint.ribbon(tail, 24, z -> 0.032D + 0.52D * z, z -> hue, z -> z * a, false);
        for (int side = -1; side <= 1; side += 2) {
            final int ss = side;
            PathFn arc = z -> tail.at(z).aff(orient,
                    ss * (0.48D + 0.38D * Math.sin(6.0D * z + id)) * Math.sin(PI * z));
            paint.ribbon(arc, 26, z -> 0.049D * Math.sin(z * PI),
                    z -> mod(id, 3.0D) < 1.0D ? IRIS : ICE, z -> a * 0.69D * z, false);
        }
        paint.seg(from, p, 0.004D, ICE, 0.0D, 0.165D, a);
        for (int j = 0; j < 6; j++) {
            double v = mod(0.61D * j - ageSec * 2.12D);
            V spark = tail.at(v).add(new V(Math.cos(j * 2.4D), 0.0D, Math.sin(j * 2.4D))
                    .mul(0.32D + 0.66D * rnd(j + id)));
            paint.star(spark, 0.18D + 0.14D * rnd(id + j + 716.0D),
                    j % 4 != 0 ? ICE : WARM, Math.sin(PI * v) * 0.74D, 0.0D, 1.7D);
        }
        shard(paint, p, dir, orient, 1.09D, 0.52D, hue, a, id + 0.48D, true);
        paint.flare(p, 0.92D, ICE, 0.72D * a, 0.43D);
        V g = new V(end.x, end.y - 0.79D, end.z);
        paint.disc(g, 2.21D, hue, ss(0.54D, 1.0D, k) * 0.57D);
        if (k > 0.54D) {
            for (int j = 0; j < 3; j++) {
                paint.groundRing(g, 0.47D + 1.77D * (1.0D - k), 0.049D, ICE,
                        ss(0.56D, 0.81D, k), j * 2.094D + 2.0D * k, 1.04D, true);
            }
        }
    }

    private static void lensLance(Paint paint, V p, V q, double ageSec, double timeSec) {
        double t = ageSec;
        V dir = q.sub(p).unit(new V(1.0D, 0.0D, 0.0D));
        V g = new V(q.x, q.y - 0.80D, q.z);
        double impact = env(t + 0.012D, 0.036D, 0.06D, 0.37D);
        double alpha = env(t + 0.034D, 0.04D, 0.18D, 0.81D);
        double thick = 0.27D + 0.66D * bell(t - 0.058D, 0.087D);
        if (t < 0.85D) {
            paint.lineBloom(p, q, thick, ICE, alpha);
            paint.seg(p, q, 0.07D, WHITE, alpha, 0.09D);
            V fw = paint.fw(p);
            V n = cross(dir, fw).unit(X);
            for (int j = 0; j < 8; j++) {
                double k = mod(0.39D * j + t * 3.3D);
                double h = (j % 2 == 0) ? 1.0D : -1.0D;
                double b0 = h * (0.34D + 0.53D * rnd(j + 71.0D)) * alpha;
                V a = lerp(p, q, k * 0.76D).aff(n, b0);
                V b = lerp(p, q, Math.min(1.0D, k * 0.76D + 0.19D)).aff(n, b0 * 0.9D);
                paint.seg(a, b, 0.002D, j == 1 ? GOLD : SKY,
                        0.12D * alpha, 0.035D, alpha * 0.87D);
            }
            paint.glow(p, 1.88D, SKY, 0.51D * alpha);
            paint.disc(g, 4.74D, SKY, alpha * 0.56D);
        }
        paint.flare(p, 2.27D, ICE, impact * 0.92D, -0.05D);
        paint.flare(q, 2.91D, ICE, impact, -0.02D);
        embers(paint, q, t, 0.87D, 3.49D, 36, 54.0D, 1.12D, 0);
        V cpos = lerp(p, q, 0.75D);
        embers(paint, cpos, t, 1.18D, 2.3D, 23, 37.0D, 0.9D, 0);
        paint.star(cpos, 2.16D, WHITE, impact, 0.08D, 1.65D);
    }

    private static void seaMainSeed(Paint paint, V start, V end, double ageSec) {
        double t = ageSec;
        if (t > 0.9D) {
            return;
        }
        V q = lerp(start, end, sat(t / 0.70D));
        V dir = end.sub(start).unit(new V(0.0D, 1.0D, 0.0D));
        double a = 1.0D - ss(0.66D, 0.81D, t);
        V tail = lerp(start, q, 0.53D);
        paint.seg(tail, q, 0.017D, SKY, 0.05D, 0.65D, 0.88D * a);
        V fw = paint.fw(q);
        V edge = cross(fw, dir).unit(X);
        shard(paint, q, dir, edge, 0.83D, 0.41D, ICE, a, 23.0D, true);
        paint.flare(q, 1.16D, ICE, 0.84D * a, 0.0D);
    }

    private static void seaPetal(Paint paint, V start, V end, int seed,
                                 double flightSec, double ageSec) {
        double rawK = ageSec / flightSec;
        if (rawK >= 1.0D) {
            return;
        }
        double k = sat(rawK);
        V b = seaSeedPoint(start, end, seed, k);
        double u0 = Math.max(0.0D, k - 0.24D);
        V pPrev = seaSeedPoint(start, end, seed, Math.max(0.0D, k - 0.014D));
        V dir = b.sub(pPrev).unit(end.sub(start).unit(new V(0.0D, -1.0D, 0.0D)));
        final V e0 = start, e1 = end;
        final int sd = seed;
        PathFn path = x -> seaSeedPoint(e0, e1, sd, u0 + (k - u0) * x);
        paint.ribbon(path, 16, x -> 0.023D + 0.14D * x, x -> ICE, x -> x * 0.81D, false);
        V pTail = seaSeedPoint(start, end, seed, Math.max(0.0D, k - 0.09D));
        paint.seg(pTail, b, 0.011D, WHITE, 0.23D, 0.081D);
        V fw = paint.fw(b);
        V edge = cross(dir, fw).unit(X);
        shard(paint, b, dir, edge, 0.36D, 0.17D, mod(seed, 3.0D) >= 1.0D ? ICE : WARM,
                0.9D, seed + 51.0D, true);
        paint.glow(b, 0.61D, ICE, 0.59D);
        paint.star(b, 0.39D, ICE, 0.76D, 0.19D, 1.35D);
        V g = new V(end.x, end.y - 0.79D, end.z);
        paint.disc(g, 1.77D, SKY, ss(0.66D, 1.0D, k) * 0.42D);
    }

    private static V seaSeedPoint(V start, V end, int seed, double u) {
        double dx = end.x - start.x;
        double dz = end.z - start.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double side = (seed & 1) == 0 ? 1.0D : -1.0D;
        double bend = side * (0.08D * horiz + 1.2D + ((seed >>> 2) & 3) * 0.7D);
        double px = horiz > 1.0E-4D ? -dz / horiz : Math.cos(seed * 0.7D);
        double pz = horiz > 1.0E-4D ? dx / horiz : Math.sin(seed * 0.7D);
        double lift = -0.4D + ((seed >>> 4) & 3) * 0.7D;
        V cx = new V(start.x + dx * 0.62D + px * bend, start.y + lift,
                start.z + dz * 0.62D + pz * bend);
        return lerp(lerp(start, cx, u), lerp(cx, end, u), u);
    }

    // ------------------------------------------------------------------ impacts

    static void renderImpact(Paint paint, int style, int seed,
                             double x, double y, double z, double radius,
                             double ageSec, double timeSec,
                             double durationSec, double fadeStartSec) {
        double gy = y - 0.85D;
        V G = new V(x, gy + 0.05D, z);
        V C = new V(x, gy + 0.85D, z);
        switch (style) {
            case 20 -> bloomImpact(paint, G, C, radius, ageSec, timeSec);
            case 22 -> pillarPost(paint, G, C, radius, ageSec, timeSec);
            case 28 -> finalStrike(paint, G, gy, radius, ageSec, timeSec);
            case 29, 21 -> volleyImpact(paint, G, C, radius, ageSec);
            case 32 -> seaBloom(paint, G, C, radius, ageSec, seed);
            case 33 -> seaTrap(paint, G, C, radius, ageSec, seed, timeSec,
                    durationSec, fadeStartSec);
            case 31 -> starfall(paint, G, radius, ageSec, seed);
            case 34, 30 -> lotus(paint, new V(x, gy + 0.18D, z),
                    Math.max(0.7D, radius), ageSec, seed, 1.0D - ss(1.6D, 2.4D, ageSec),
                    KIND_FULL, Y);
            case 35 -> {
                double fade = 1.0D - ss(1.55D, 2.35D, ageSec);
                if (fade > 0.004D) {
                    lotus(paint, new V(x, gy + 0.18D, z), Math.max(0.34D, radius),
                            ageSec, seed, fade, KIND_FULL, Y);
                }
            }
            case 36 -> shieldAura(paint, G, C, radius, ageSec, timeSec, seed);
            default -> {
                double a = env(ageSec, 0.04D, 0.16D, 0.7D);
                paint.flare(C, Math.max(0.8D, radius * 0.7D), ICE, a * 0.8D, 0.0D);
                embers(paint, G, ageSec, 0.8D, Math.max(1.0D, radius * 1.5D), 18, seed, 0.8D, 0);
            }
        }
    }

    /** R2072：限伤抗性 V 期间的蓝白护盾罩，持续 5 秒（与抗性 V 同步，末段淡出）。 */
    private static void shieldAura(Paint paint, V G, V C, double radius,
                                   double age, double timeSec, int seed) {
        double fade = env(age, 0.16D, 4.25D, 5.0D);
        if (fade <= 0.003D) {
            return;
        }
        double s = Math.max(0.9D, radius * 0.85D);
        double pulse = 0.90D + 0.10D * Math.sin(timeSec * 8.0D + seed * 0.17D);
        V mid = C.aff(Y, -0.25D);
        paint.glow(mid, 2.15D * s, BLUE, fade * 0.34D);
        paint.glow(mid, 1.55D * s * pulse, ICE, fade * 0.42D);
        paint.glow(mid.aff(Y, 0.55D), 1.05D * s, WHITE, fade * 0.24D);
        double spin = timeSec * 0.85D + seed * 0.11D;
        paint.arc(mid, X, Z, 1.18D * s, spin, 3.6D, 0.070D * s, ICE, fade * 0.62D);
        paint.arc(mid, X, Z, 0.96D * s, -spin * 0.8D + PI, 2.8D, 0.052D * s,
                WHITE, fade * 0.48D);
        paint.arc(mid, X, Y, 1.08D * s, spin * 0.55D + 0.4D, 2.6D, 0.050D * s,
                SKY, fade * 0.50D);
        paint.arc(mid, Z, Y, 1.08D * s, -spin * 0.55D + 0.4D, 2.6D, 0.050D * s,
                ICE, fade * 0.46D);
        paint.groundRing(G, 1.22D * s, 0.070D * s, SKY, fade * 0.55D, spin, TAU, true);
        for (int j = 0; j < 6; j++) {
            double ang = j * TAU / 6.0D + spin * 0.7D;
            double h = 0.15D * s + (0.35D + 0.35D
                    * Math.sin(timeSec * 1.6D + j * 1.7D + seed)) * 1.15D * s;
            V p = rad(mid, ang, 1.05D * s, h);
            paint.star(p, 0.38D * s, j % 2 == 0 ? WHITE : ICE, fade * 0.52D,
                    timeSec * 1.4D + j * 0.6D, 0.62D);
        }
    }

    private static void bloomImpact(Paint paint, V G, V C, double radius,
                                    double u, double timeSec) {
        double s = Math.max(0.55D, Math.min(1.6D, radius / 7.0D));
        double fade = env(u + 0.031D, 0.041D, 0.1D, 1.17D);
        paint.glow(C, 7.6D * s, SKY, fade * 0.73D);
        paint.flare(C, 6.2D * s, ICE, fade * 0.81D, 0.0D);
        surge(paint, G, 7.0D * s, u, 0.59D, ICE, 1.0D);
        surge(paint, G, 6.5D * s, u - 0.14D, 0.8D, SKY, 0.77D);
        embers(paint, C, u, 1.61D, 7.7D * s, 96, 41.0D, 1.0D, 1);
        scatter(paint, C, u, 2.27D, 6.64D * s, 37, 121.0D, 1.0D);
        for (int j = 0; j < 12; j++) {
            double h = u - 0.017D * j;
            double f = env(h, 0.07D, 0.10D, 0.84D);
            if (f <= 0.0D) {
                continue;
            }
            double a = j * 2.4D;
            V p = rad(G, a, (0.8D + 4.41D * rnd(j + 55.0D)) * eo(h / 0.4D) * s, 0.0D);
            V q = p.aff(polar(a, 0.42D, 1.0D).unit(Y),
                    (0.97D + 4.6D * rnd(j + 33.0D)) * eo(h / 0.18D) * s);
            paint.seg(p, q, 0.14D * f * s, j % 3 != 0 ? SKY : ICE, f, 0.015D * s);
            paint.star(q, 0.57D * s, ICE, f, 0.08D, 1.58D);
        }
        for (int j = 0; j < 4; j++) {
            final int jj = j;
            double al = env(u - 0.021D * j, 0.085D, 0.19D, 1.18D);
            double a = j * TAU * 0.25D;
            PathFn path = z -> rad(C, a + z * 1.44D,
                    6.8D * s * eo(u / 0.77D) * z,
                    5.3D * s * Math.sin(z * 2.69D) * eo(u / 0.66D));
            paint.ribbon(path, 34, z -> 0.19D * s * Math.sin(PI * z),
                    z -> jj % 2 != 0 ? SKY : ICE, z -> al * 0.84D, false);
        }
    }

    private static void volleyImpact(Paint paint, V G, V C, double radius, double h) {
        double s = Math.max(0.6D, Math.min(1.6D, radius / 2.0D));
        embers(paint, C, h, 1.26D, 3.7D * s, 57, 94.0D, 1.0D, 0);
        paint.flare(C, 3.23D * s, ICE, env(h + 0.03D, 0.059D, 0.11D, 0.51D), -0.21D);
        surge(paint, G, 2.1D * s, h, 0.43D, SKY, 1.0D);
    }

    private static void pillarPre(Paint paint, V G, V C, double radius,
                                  double t, int seed) {
        double s = Math.max(0.5D, Math.min(1.5D, radius / 8.0D));
        double k = ss(0.0D, 0.5D, t);
        double r = (0.72D + 5.34D * (1.0D - k)) * s;
        double a = ss(0.0D, 0.12D, t);
        V fw = paint.fw(G);
        V rt = cross(fw, Y).unit(X);
        for (int j = 0; j < 8; j++) {
            double b = j * PI * 0.25D + 0.42D * k;
            V pt = rad(G, b, r, 0.0D);
            V q = rad(G, b + 0.08D, r + 0.62D * (1.0D - k) * s,
                    (0.65D + 1.52D * k) * s);
            paint.seg(pt, q, 0.047D * s, ICE, a * 0.72D, 0.004D * s);
            paint.star(pt, 0.57D * s, ICE, a, 0.14D, 1.3D);
            paint.groundRing(G, r, 0.078D * s, SKY, a, b, 0.69D, true);
            shard(paint, pt, Y, rt, 0.56D * s, 0.18D * s, ICE, a, j + 0.2D, true);
        }
        paint.glow(C, 4.3D * s, SKY, 0.59D * k);
        paint.flare(C, 3.0D * s, WHITE, 0.74D * k, 0.0D);
        paint.disc(G, 7.0D * s, SKY, 0.28D + 0.45D * k);
    }

    private static void pillarPost(Paint paint, V G, V C, double radius,
                                   double u, double timeSec) {
        double s = Math.max(0.5D, Math.min(1.6D, radius / 8.0D));
        double a = env(u + 0.008D, 0.05D, 0.23D, 1.29D);
        double v = eo(u / 0.17D);
        V q = G.aff(Y, (0.25D + 31.0D * v) * s);
        double rad = (1.61D + 0.95D * bell(u - 0.16D, 0.15D))
                * (1.0D - 0.81D * ss(0.32D, 1.37D, u)) * s;
        paint.lineBloom(G, q, rad, SKY, a);
        paint.disc(G, 9.3D * s, SKY, a * 0.84D);
        surge(paint, G, 8.0D * s, u, 0.81D, ICE, 1.0D);
        surge(paint, G, 6.92D * s, u - 0.13D, 0.94D, VIOLET, 0.73D);
        for (int j = 0; j < 9; j++) {
            final int jj = j;
            final double k = u - 0.024D * j;
            final double f = env(k, 0.11D, 0.28D, 1.35D);
            if (f < 0.004D) {
                continue;
            }
            final double b = j * TAU / 9.0D + u * 0.71D;
            final double height = (8.4D + 6.13D * rnd(j + 31.0D)) * eo(k / 0.49D);
            final double rr = (2.2D + 1.52D * rnd(j + 41.0D)) * f;
            final double rise = 4.0D * ss(0.37D, 1.25D, k);
            PathFn path = z -> rad(G, b + z * 2.17D,
                    (rr * (0.36D + 0.71D * Math.sin(z * PI))
                            + 0.64D * Math.sin(z * 7.4D + 0.3D)) * s,
                    (0.24D + z * (height + rise)) * s);
            paint.ribbon(path, 33, x -> 0.27D * s * Math.pow(Math.sin(PI * x), 0.75D),
                    x -> jj % 3 != 0 ? ICE : SKY, x -> f * 0.77D, false);
            paint.ribbon(path, 30, x -> 0.027D * s * Math.sin(PI * x),
                    x -> jj % 3 != 0 ? WHITE : GOLD, x -> f * 0.97D, false);
        }
        for (int j = 0; j < 29; j++) {
            double k = mod(j * 0.738D + u * (0.48D + rnd(111.0D + j)));
            double b = j * 2.4D + 0.2D * u;
            double r = (0.76D + rnd(j + 97.0D) * 3.81D);
            V pos = rad(G, b, r * s, k * 19.0D * s);
            double alpha = env(u - 0.017D * j, 0.09D, 0.29D, 1.76D)
                    * env(k, 0.12D, 0.65D, 1.0D);
            paint.seg(pos.aff(Y, -1.94D * s), pos, 0.002D, SKY, 0.0D,
                    0.032D * s, alpha);
            paint.star(pos, (0.28D + 0.34D * rnd(j + 777.0D)) * s,
                    j % 5 != 0 ? ICE : WARM, alpha, 0.09D, 2.4D);
        }
        lotus(paint, G.aff(Y, 0.19D * s), 3.7D * s, u, 23.0D,
                env(u, 0.19D, 1.24D, 2.75D), KIND_FULL, Y);
        embers(paint, C, u, 1.5D, 6.92D * s, 82, 35.0D, 1.0D, 1);
        scatter(paint, G, u, 2.34D, 7.4D * s, 32, 81.0D, 1.0D);
        paint.flare(G.aff(Y, 0.42D * s), 4.3D * s, ICE, a * 0.69D, 0.0D);
    }

    private static void seaBloom(Paint paint, V G, V C, double radius,
                                 double u, int seed) {
        double f = env(u + 0.06D, 0.12D, 0.25D, 1.47D);
        lotus(paint, G, 2.71D, u + 0.21D, seed, env(u + 0.24D, 0.26D, 0.87D, 2.96D),
                KIND_FULL, Y);
        surge(paint, G, 4.0D, u, 0.71D, ICE, 1.0D);
        scatter(paint, G, u, 1.9D, 4.32D, 25, seed, 1.0D);
        embers(paint, G, u, 1.08D, 4.26D, 46, seed, 1.0D, 1);
        paint.flare(G.aff(Y, 0.77D), 2.04D, ICE, f, 0.0D);
    }

    private static void seaTrap(Paint paint, V G, V C, double radius,
                                double age, int key, double timeSec,
                                double durationSec, double fadeStartSec) {
        // R2075：地面小莲留驻到主莲消失后，再用约 3 秒平滑淡出（与普通白莲一致的柔淡效果）。
        // R2081：服务端下发相对生成时刻的总时长/淡出起点（秒）；保留旧绝对值回退。
        double total = durationSec > 0.05D ? durationSec : 28.2D;
        double fadeStart = durationSec > 0.05D
                ? Math.max(0.0D, Math.min(fadeStartSec, total - 0.05D))
                : 21.2D;
        double a = env(age, 0.18D, fadeStart, total);
        if (a < 0.01D) {
            return;
        }
        double r = Math.max(0.4D, radius);
        double ad = 1.0D + 0.07D * Math.sin(age * 2.24D + key);
        double dist = G.sub(paint.eye).len();
        paint.disc(G, 2.3D * r, SKY, 0.38D * a);
        double m = 1.4D + 0.65D * r;
        for (int j = 0; j < 3; j++) {
            double phi = key + TAU * j / 3.0D + 0.31D * age;
            paint.groundRing(G, m, 0.027D, ICE, a * 0.58D, phi, 1.48D, true);
            paint.star(rad(G, phi, m, 0.065D), 0.19D, ICE, 0.62D * a, 0.21D, 1.31D);
        }
        V normal = new V(0.14D * Math.sin(key), 1.0D, 0.13D * Math.cos(key)).unit(Y);
        lotus(paint, G.aff(Y, 0.10D), r * 0.92D * ad, age, key, a,
                dist < 13.0D ? KIND_FULL : KIND_MINI, normal);
        if (age < 0.75D) {
            embers(paint, G, age, 0.76D, 1.55D, 11, key, 0.9D, 0);
        }
        paint.star(G.aff(Y, r * 0.57D),
                r * (0.29D + 0.12D * Math.sin(4.61D * age + key)),
                ICE, a * 0.92D, 0.12D, 1.32D);
        for (int j = 0; j < 3; j++) {
            double u = mod(age * 0.45D + j * 0.33D);
            V p = rad(G, j * 2.09D + key + u * 0.48D, r * 0.87D, r * (0.36D + 1.21D * u));
            paint.star(p, 0.14D * r, j != 0 ? GOLD : ICE, a * Math.sin(PI * u) * 0.87D,
                    0.55D, 1.41D);
        }
    }

    private static void starfall(Paint paint, V G, double radius, double u, int seed) {
        double s = Math.max(0.65D, Math.min(1.6D, radius / 2.5D));
        double id = mod(seed, 997.0D);
        C hue = mod(id, 7.0D) < 1.0D ? IRIS : (mod(id, 2.0D) >= 1.0D ? SKY : ICE);
        double a = env(u + 0.017D, 0.052D, 0.095D, 0.67D);
        paint.flare(G.aff(Y, 0.31D * s), 2.11D * s, hue, a * 0.85D, 0.24D * Math.cos(id));
        paint.disc(G, 3.1D * s, hue, a * 0.55D);
        embers(paint, G, u, 0.85D, 2.96D * s, 24, id * 7.0D + 2.0D, 0.97D, 1);
        if (u < 0.32D) {
            double spike = env(u, 0.033D, 0.086D, 0.31D);
            double h = eo(u / 0.21D);
            for (int j = 0; j < 3; j++) {
                V tip = rad(G, id + j * 2.094D, h * 0.94D * s,
                        h * (1.8D + 2.2D * rnd(78.0D * id + j)) * s);
                paint.seg(G, tip, 0.26D * s, hue, spike, 0.0D);
                paint.star(tip, 0.33D * s, WHITE, spike * 0.77D, 0.24D, 1.68D);
            }
        }
        if (u < 0.44D) {
            for (int j = 0; j < 4; j++) {
                double angle = j * 1.57D + 2.4D * id + 0.32D * u;
                paint.groundRing(G, 2.5D * s * eo(u / 0.44D), 0.059D * s,
                        j % 2 != 0 ? ICE : hue, a * 0.88D, angle, 1.24D, true);
            }
        }
        for (int j = 0; j < 4; j++) {
            V p = rad(G, 0.83D * j + 1.41D * id, 1.83D * s * eo(u / 0.51D),
                    1.62D * s * Math.sin(PI * sat(u / 0.59D)));
            paint.seg(G, p, 0.06D * s, hue, a * 0.93D, 0.0D);
        }
    }

    private static void meteorSkyfall(Paint paint, V G, double gy, double radius,
                                      double t, double lifeSec, int seed) {
        double skyfall = env(t, 0.40D, 4.8D, 5.58D);
        double s = Math.max(0.5D, radius / 10.0D);
        V base = new V(G.x, gy, G.z);
        for (int i = 0; i < 34; i++) {
            double u = mod(t * (0.53D + 0.31D * rnd(i + 74.0D)) + 0.77D * i);
            double d = i * 2.39996D;
            V p = rad(base, d, (4.5D + 6.0D * rnd(i + 69.0D)) * s,
                    (3.0D + (1.0D - u) * 23.0D) * s);
            double a = skyfall * env(u, 0.38D, 0.49D, 1.0D) * 0.58D;
            V tail = p.add(new V(0.16D * s, (1.24D + 3.4D * rnd(i + 54.0D)) * s,
                    -0.08D * s));
            paint.seg(tail, p, 0.003D * s, SKY, 0.0D, 0.021D * s, a);
            paint.star(p, (0.13D + 0.24D * rnd(i + 36.0D)) * s,
                    i % 5 != 0 ? ICE : WARM, a, 0.12D, 1.39D);
        }
    }

    // ------------------------------------------------------------------ domain

    private static final class Beam {
        final V end;
        final double w, d;

        Beam(V end, double w, double d) {
            this.end = end; this.w = w; this.d = d;
        }
    }

    private static final class Mirror {
        int i;
        Beam[] beams;
        double spawn, delay, fire, span, life, fade, tilt, dr, dy, phase, scale;
        double baseAng, baseR, baseY, swayAmp;
        V at;
        V center;
        double groundY;

        V pos(double u) {
            double ang = baseAng + dr * u;
            double y = baseY + dy * (u / span) + swayAmp * Math.sin(5.0D * u + phase);
            return new V(center.x + Math.cos(ang) * baseR, groundY + y,
                    center.z + Math.sin(ang) * baseR);
        }
    }

    private static List<Mirror> makeMirrors(V G, double gy, double radius, int seed,
                                            boolean verdict) {
        List<Mirror> out = new ArrayList<>();
        int count = verdict ? 30 : 48;
        double kY = radius / (verdict ? 86.0D : 33.0D);
        for (int i = 0; i < count; i++) {
            MRng rng = new MRng(verdict ? seed * 131L + 9000L + i * 131L
                    : seed * 97L + 7000L + i * 97L);
            double h1 = rng.next() - 0.5D;
            Mirror m = new Mirror();
            m.i = i;
            m.center = G;
            m.groundY = gy;
            m.spawn = verdict ? 0.30D + 1.28D * i / (count - 1.0D)
                    : 0.15D + 5.40D * i / (count - 1.0D);
            double base = i * 2.399963229728653D;
            double a = base + (verdict ? 0.7D : 0.35D) + h1 * (verdict ? 0.18D : 0.16D);
            double ringFrac = (((i * 7) % 16) + 0.5D) / 16.0D;
            double rho = radius * Math.sqrt(Math.max(0.01D,
                    ringFrac + h1 * (verdict ? 0.04D : 0.035D))) * (verdict ? 0.94D : 0.98D);
            double y = (verdict ? 60.0D + rng.next() * 30.0D
                    : 43.0D + rng.next() * 19.0D) * kY;
            double b = verdict ? 0.0D : base + 1.9D + (rng.next() - 0.5D) * 0.5D;
            m.delay = verdict ? 0.07D + rng.next() * 0.05D : 0.10D + rng.next() * 0.08D;
            m.life = verdict ? 0.14D + rng.next() * 0.07D : 0.18D + rng.next() * 0.10D;
            m.fade = verdict ? 0.11D + rng.next() * 0.05D : 0.18D + rng.next() * 0.08D;
            m.fire = Math.ceil((m.spawn + m.delay) * 20.0D) / 20.0D;
            m.span = m.delay + m.life + m.fade;
            int num = i % (verdict ? 4 : 5) == 0 ? 3 : 2;
            m.beams = new Beam[num];
            for (int j = 0; j < num; j++) {
                double angle = verdict ? base + 1.2D + j * 2.2D + (rng.next() - 0.5D) * 0.4D
                        : b + (j != 0 ? j * 2.1D + (rng.next() - 0.5D) * 0.45D : 0.0D);
                int n = verdict ? 14 : 12;
                double rr = radius * Math.sqrt((((i * 3 + j * 5) % n) + 0.5D) / n)
                        * (verdict ? 0.94D : 0.95D);
                double z = rng.next();
                double w;
                if (z < (verdict ? 0.38D : 0.36D)) {
                    w = 0.18D + rng.next() * 0.14D;
                } else if (z < (verdict ? 0.74D : 0.72D)) {
                    w = 0.42D + rng.next() * 0.24D;
                } else {
                    w = 0.85D + rng.next() * (verdict ? 0.38D : 0.4D);
                }
                V end = new V(G.x + Math.cos(angle) * rr, gy + 0.05D,
                        G.z + Math.sin(angle) * rr);
                m.beams[j] = new Beam(end, w * kY, m.life * (j != 0 ? 0.82D : 1.0D));
            }
            double z = rng.next();
            double sc;
            if (verdict) {
                sc = z < 0.34D ? 0.45D + rng.next() * 0.2D
                        : z < 0.72D ? 0.85D + rng.next() * 0.28D
                        : 1.35D + rng.next() * 0.55D;
            } else {
                sc = z < 0.34D ? 0.62D + rng.next() * 0.2D
                        : z < 0.70D ? 0.94D + rng.next() * 0.24D
                        : 1.34D + rng.next() * 0.36D;
            }
            m.scale = sc * kY * (verdict ? 9.0D : 7.4D);
            m.tilt = (rng.next() - 0.5D) * 0.5D;
            m.dr = (rng.next() - 0.5D) * (verdict ? 0.18D : 0.25D);
            m.dy = (rng.next() - 0.5D) * (verdict ? 2.4D : 2.0D) * kY;
            m.phase = rng.next() * TAU;
            m.baseAng = a;
            m.baseR = rho;
            m.baseY = y;
            m.swayAmp = verdict ? 0.14D : 0.12D;
            m.at = m.pos(m.delay);
            out.add(m);
        }
        return out;
    }

    private static void domain(Paint paint, V G, double gy, double radius,
                               double t, boolean verdict, int seed) {
        double life = verdict ? 2.2D : 7.0D;
        if (t >= life + 0.05D) {
            return;
        }
        double s = Math.max(0.5D, radius / 24.0D);
        double area = env(t, 0.25D, verdict ? 1.62D : 5.91D, life);
        double attack = env(t, 0.31D, verdict ? 1.63D : 5.82D, life);
        V base = new V(G.x, gy, G.z);
        C hue = verdict ? IRIS : ICE;
        paint.disc(G, 26.0D * s, BLUE, 0.12D * area);
        for (int j = 0; j < 10; j++) {
            double a = TAU * j / 10.0D + (verdict ? -0.13D : 0.087D) * t;
            double pulse = Math.pow(0.5D + 0.5D * Math.cos(4.0D * t + 0.7D * j), 2.0D);
            paint.groundRing(G, 23.97D * s, 0.12D * s, hue, 0.62D * area, a, 0.61D, true);
            paint.groundRing(G, 23.44D * s, 0.037D * s, verdict ? GOLD : ICE,
                    0.79D * area, a + 0.20D, 0.37D, true);
            V p = rad(G, a + 0.28D, 23.95D * s, 0.04D * s);
            paint.star(p, (0.65D + 0.74D * pulse) * s, verdict ? GOLD : WHITE,
                    0.89D * area, 0.0D, 1.18D);
        }
        int waves = verdict ? 2 : 6;
        for (int j = 0; j < waves; j++) {
            double u = t - 0.5D - j;
            if (u < 0.0D || u > 0.75D) {
                continue;
            }
            for (int k = 0; k < 6; k++) {
                paint.groundRing(G, (1.0D + 23.0D * eo(u / 0.75D)) * s, 0.15D * s,
                        ICE, env(u, 0.083D, 0.19D, 0.71D) * 0.75D,
                        k * 1.05D + 0.25D * u, 0.93D, true);
            }
        }
        if (!verdict) {
            for (int j = 0; j < 3; j++) {
                double a = TAU * j / 3.0D + 0.24D * t;
                V c = new V(G.x, gy + 33.56D * s, G.z);
                V U = new V(1.0D, 0.17D, 0.0D).unit(X);
                V Vv = new V(0.0D, 0.29D, 1.0D).unit(Z);
                paint.arc(c, U, Vv, 22.2D * s, a, 1.85D, 0.087D * s, ICE, 0.69D * attack);
                paint.arc(c, U, Vv, 22.9D * s, a + 0.27D, 1.30D, 0.16D * s,
                        SKY, 0.73D * attack);
                V f = circle(c, U, Vv, a + 1.55D, 22.2D * s);
                paint.star(f, 1.73D * s, WARM, 0.86D * attack, 0.0D, 1.3D);
            }
        }
        List<Mirror> arr = makeMirrors(G, gy, radius, seed, verdict);
        for (Mirror m : arr) {
            double u = t - m.spawn;
            double k = t - m.fire;
            if (u < 0.0D || k > 0.86D) {
                continue;
            }
            V pos = m.pos(Math.min(m.delay, u));
            double strike = env(k + 0.036D, 0.051D, 0.077D, m.life + 0.15D);
            double fade = env(u, verdict ? 0.06D : 0.096D,
                    m.delay + m.life * 0.69D, m.span);
            double width = m.scale * (0.39D + 0.61D * eo(u / (verdict ? 0.1D : 0.16D)));
            V norm = m.beams[0].end.sub(pos).unit(Y);
            V lateral = cross(norm, Y).unit(X);
            V along = cross(lateral, norm).unit(Y);
            double tilt = m.tilt + 0.38D * (1.0D - eo(u / 0.11D));
            V U = spin(along, lateral, tilt);
            V Vv = spin(lateral, along, -tilt);
            V fw = paint.fw(pos);
            V camRt = cross(fw, Y).unit(X);
            V camUp = cross(camRt, fw).unit(Y);
            V edge = lerp(camRt, Vv, 0.26D).unit(X);
            V up0 = lerp(camUp, U, 0.24D).unit(Y);
            double spin0 = m.tilt + 0.85D * (1.0D - eo(u / 0.13D))
                    + (verdict ? 0.19D : -0.21D) * u;
            V A = spin(up0, edge, spin0);
            V B = spin(edge, up0, -spin0);
            if (fade > 0.002D) {
                mirror(paint, pos, A, B, width, verdict ? IRIS : ICE, fade, m.i + 1.0D, strike);
                double sweep = ss(0.0D, m.delay + 0.04D, u);
                for (int jj = -1; jj <= 1; jj += 2) {
                    V baseP = pos.aff(B, width * 0.66D * jj);
                    V endP = plane(pos, B, A, jj * width * (1.22D + 0.35D * sweep),
                            0.72D * width);
                    paint.seg(baseP, endP, 0.059D * width, ICE, fade * 0.91D, 0.002D);
                    paint.star(endP, width * 0.27D, WARM, fade * 0.85D, 0.24D, 1.31D);
                }
            }
            if (k < 0.0D) {
                continue;
            }
            for (int j = 0; j < m.beams.length; j++) {
                Beam b = m.beams[j];
                double al = env(k + 0.022D, 0.045D, b.d * 0.43D, b.d + 0.05D);
                double size = b.w * (verdict ? 1.62D : 1.14D)
                        * (0.95D + 0.58D * bell(k - 0.027D, 0.039D));
                if (al > 0.003D) {
                    paint.lineBloom(m.at, b.end, size, j == 0 ? ICE : SKY, al * 0.9D);
                    double uu = eo(k / b.d);
                    V spark = lerp(m.at, b.end, uu);
                    paint.seg(lerp(m.at, spark, 0.68D), spark, 0.002D,
                            j != 0 ? ICE : WHITE, al * 0.52D, size * 0.32D);
                    paint.star(spark, (verdict ? 0.67D : 1.41D) * al, WHITE,
                            al * 0.72D, 0.0D, 1.42D);
                }
                double imp = env(k + 0.02D, 0.046D, 0.083D, 0.38D);
                if (imp > 0.001D) {
                    paint.disc(b.end, 3.25D * s, SKY, imp * 0.64D);
                    paint.flare(b.end.aff(Y, 0.22D * s), 1.76D * s, ICE, imp * 0.89D, 0.026D);
                    for (int w = 0; w < 3; w++) {
                        paint.groundRing(b.end, 2.05D * s * eo(k / 0.34D), 0.081D * s,
                                ICE, imp, w * 2.09D + m.i, 1.64D, true);
                    }
                }
                embers(paint, b.end, k, 0.57D, 2.57D * s, j != 0 ? 7 : 13,
                        m.i * 97.0D + j * 21.0D, 0.86D, 0);
            }
            if (k > 0.091D) {
                embers(paint, m.at, k - 0.091D, 0.64D, width * 1.35D, 9,
                        m.i * 11.0D + 13.0D, 0.87D, 0);
            }
        }
        if (verdict) {
            double k = ss(1.57D, 2.16D, t);
            double q = env(t - 1.52D, 0.32D, 0.51D, 0.68D);
            double r = (21.0D * Math.pow(1.0D - k, 2.0D) + 0.43D) * s;
            for (int j = 0; j < 12; j++) {
                final int jj = j;
                double phi = j * PI / 6.0D + 1.3D * k;
                V f = rad(G, phi, r, 1.8D * (1.0D - k) * s);
                paint.star(f, (1.35D * (1.0D - k) + 0.3D) * s,
                        j % 2 != 0 ? ICE : GOLD, 0.93D * q, phi, 1.23D);
                PathFn path = z -> rad(G, phi - z * 0.42D,
                        r + (1.0D - k) * 11.0D * s * z,
                        (1.8D * (1.0D - k) + z * z * 2.0D) * s);
                paint.ribbon(path, 18, z -> 0.085D * s * (1.0D - z),
                        z -> jj % 2 != 0 ? SKY : ICE, z -> q * 0.85D, false);
            }
            double aim = ss(1.87D, 2.18D, t);
            paint.seg(new V(G.x, gy + 42.0D * s, G.z), new V(G.x, gy + 0.85D * s, G.z),
                    0.019D, ICE, aim, 0.082D);
            paint.flare(G.aff(Y, 0.85D * s), (2.19D + 0.75D * q) * s, GOLD,
                    aim * 0.88D, 0.0D);
        }
    }

    private static void finalStrike(Paint paint, V G, double gy, double radius,
                                    double u, double timeSec) {
        if (u < 0.0D) {
            return;
        }
        double s = Math.max(0.5D, radius / 24.0D);
        V S = new V(G.x, gy, G.z);
        double core = env(u + 0.024D, 0.058D, 0.156D, 0.84D);
        double after = env(u, 0.15D, 0.38D, 1.64D);
        double crown = env(u, 0.18D, 1.24D, 3.18D);
        double flash = bell(u - 0.05D, 0.081D);
        double height = 75.35D;
        double rise = eo(u / 0.36D);
        paint.disc(G, 28.0D * s, SKY, 0.69D * core + 0.32D * crown);
        surge(paint, G, 24.0D * s, u, 0.76D, WHITE, 1.0D);
        surge(paint, G, 25.4D * s, u - 0.081D, 1.28D, SKY, 0.94D);
        surge(paint, G, 20.0D * s, u - 0.33D, 1.36D, IRIS, 0.78D);
        double width = (8.6D + 4.5D * flash) * (1.0D - 0.83D * ss(0.17D, 0.93D, u));
        V top = new V(G.x, gy + height * s, G.z);
        V bottom = new V(G.x, gy + 0.05D * s, G.z);
        paint.lineBloom(top, bottom, width * s, SKY, 0.96D * core);
        paint.seg(bottom, top, 4.07D * s, SKY, 0.19D * core, 6.32D * s);
        paint.glow(new V(G.x, gy + 5.0D * s, G.z), 17.0D * s, SKY, 0.68D * after);
        for (int j = 0; j < 62; j++) {
            double a = j * 2.4D + 0.33D * u;
            double b = 0.71D + rnd(j + 13.0D) * 7.6D;
            double y = mod(rnd(j + 27.0D) + u * (0.21D + 0.55D * rnd(j + 92.0D)));
            double h = 2.7D + 7.3D * rnd(j + 43.0D);
            V p = new V(G.x + Math.cos(a) * b * s, gy + 52.0D * y * s,
                    G.z + Math.sin(a) * b * s);
            V q = p.aff(Y, h * s);
            double f = after * env(y, 0.093D, 0.56D, 1.0D);
            paint.seg(p, q, 0.015D * s, j % 4 != 0 ? ICE : WARM,
                    f * 0.13D, (0.025D + 0.11D * rnd(j + 73.0D)) * s, f * 0.79D);
            if (j % 3 == 0) {
                paint.star(q, 1.22D * s, ICE, 0.77D * f, 0.09D, 1.49D);
            }
        }
        double grow = 1.0D - 0.053D * ss(1.13D, 2.84D, u);
        lotus(paint, new V(G.x, gy + 0.19D * s, G.z), 18.1D * grow * s,
                u - 0.038D, 83.0D, crown * 0.97D, KIND_ROYAL, Y);
        for (int j = 0; j < 11; j++) {
            final int jj = j;
            double h = u - 0.091D - (j % 4) * 0.037D;
            double f = env(h, 0.23D, 0.51D, 1.94D);
            if (f < 0.004D) {
                continue;
            }
            double a = j * TAU / 11.0D + 0.093D * u;
            double w = 0.37D + 0.43D * rnd(57.0D + j);
            final double aa = a;
            PathFn path = x -> rad(G, aa + 0.85D * x + 0.17D * h,
                    (2.5D + 18.0D * x) * eo(h / 0.61D) * s,
                    (Math.pow(x, 1.6D) * (12.0D + 7.0D * rnd(jj + 729.0D)) * eo(h / 0.92D)
                            + 2.65D * Math.sin(x * PI) + 5.16D * ss(0.61D, 1.84D, h)) * s);
            paint.ribbon(path, 42, x -> w * s * Math.sin(PI * x) * 0.76D,
                    x -> BLUE.lerp(ICE, x), x -> f * 0.84D, false);
            paint.ribbon(path, 32, x -> 0.073D * s * Math.sin(PI * x),
                    x -> jj % 3 != 0 ? ICE : GOLD, x -> f, false);
            paint.star(path.at(0.98D), 1.84D * s, WARM, 0.91D * f, 0.08D, 1.68D);
        }
        for (int j = 0; j < 5; j++) {
            double f = env(u - 0.06D * j, 0.27D, 0.43D, 1.68D);
            V p = new V(G.x, gy + (3.5D + u * 4.0D + j * 3.56D) * s, G.z);
            double a = j * 1.26D + u;
            V U = new V(1.0D, 0.14D * Math.cos(j), 0.0D).unit(X);
            paint.arc(p, U, Z, (10.0D + j * 1.86D) * rise * s, a, 3.66D,
                    0.23D * s, j % 2 != 0 ? IRIS : ICE, f * 0.81D);
            paint.arc(p, U, Z, (10.35D + j * 1.86D) * rise * s, a + 0.26D, 2.82D,
                    0.049D * s, WARM, f * 0.76D);
        }
        embers(paint, new V(G.x, gy + 1.0D, G.z), u, 1.82D, 26.0D * s, 141, 92.0D, 0.97D, 1);
        scatter(paint, new V(G.x, gy + 0.85D, G.z), u - 0.126D, 3.33D,
                22.63D * s, 68, 121.0D, 1.0D);
        V p = new V(G.x, gy + (3.14D + rise * 2.34D) * s, G.z);
        paint.flare(p, 8.38D * s, ICE, core * 0.45D, 0.0D);
        paint.star(p.aff(Y, (1.2D + u * 2.0D) * s), 5.2D * s, WARM, after * 0.58D, 0.07D, 1.67D);
        for (int j = 0; j < 86; j++) {
            double t = u - rnd(j + 1.0D) * 0.6D - 0.51D;
            double f = env(t, 0.22D, 0.72D, 1.83D) * (1.0D - ss(2.87D, 3.36D, u));
            V h = rad(G, j * 2.4D, (1.0D + rnd(j + 71.0D) * 21.0D) * s,
                    (1.61D + t * (1.94D + 7.0D * rnd(j + 125.0D))) * s);
            paint.star(h, (0.32D + 0.44D * rnd(j + 24.0D))
                            * (0.52D + 0.48D * Math.sin(t * 9.0D + j)) * s,
                    j % 4 != 0 ? ICE : GOLD, 0.83D * f, 0.24D, 1.38D);
        }
    }

    private static void seaSky(Paint paint, V sky, V G, double gy,
                               double t, int seed, double lifeTicks) {
        double lifeSec = lifeTicks * 0.05D;
        double a = env(t - 0.43D, 0.49D, 19.34D, 20.77D);
        V up = new V(-0.16D * Math.sin(t * 0.72D), 1.0D,
                0.21D + 0.11D * Math.cos(t * 0.84D)).unit(Y);
        lotus(paint, sky, 5.2D + 0.22D * Math.sin(t * 2.33D), t - 0.44D,
                86.0D, a, KIND_SKY, up);
        double grow = eo((t - 0.45D) / 1.03D);
        for (int j = 0; j < 4; j++) {
            double az = j * 1.57D + 0.31D * t;
            V normal = new V(0.3D * Math.cos(j + 0.4D), 1.0D,
                    0.3D * Math.sin(j + 0.4D)).unit(Y);
            V[] b = basis(normal);
            paint.arc(sky, b[0], b[1], (6.05D + j * 0.23D) * grow, az, 1.43D,
                    0.096D, j % 2 != 0 ? ICE : WARM, a * 0.84D);
            V tip = circle(sky, b[0], b[1], az + 1.39D, 6.18D * grow);
            paint.star(tip, 0.97D, WARM, a * 0.89D, 0.16D, 1.36D);
        }
        paint.glow(sky, 8.6D, SKY, a * 0.32D);
        for (int j = 0; j < 41; j++) {
            double u = mod(0.143D * t + j * 0.391D);
            V pt = rad(sky, 2.399D * j + u, 0.84D + u * 8.3D, -u * u * 6.31D);
            paint.star(pt, 0.36D + 0.29D * rnd(j + 413.0D),
                    j % 5 != 0 ? ICE : WARM, a * env(u, 0.25D, 0.33D, 0.92D),
                    0.21D, 1.49D);
        }
    }

    // ------------------------------------------------------------------ guide / cues

    private static void guide(Paint paint, int i, V avatar, double sec, double t) {
        double wind = WIND[i];
        double a = ss(0.0D, 0.17D, sec) * (1.0D - ss(-0.10D, 0.075D, t));
        if (a < 0.005D) {
            return;
        }
        boolean high = ULT[i];
        boolean v = i == 6;
        double u = sat(1.0D + t / wind);
        double progress = high ? ss(0.1D, 0.95D, u) : u;
        double breathe = Math.sin(2.67D * sec);
        double focus = ss(-0.75D, -0.055D, t);
        double snap = bell(t + 0.079D, 0.05D);
        double radial = 1.0D - 0.76D * focus;
        V c = avatar.add(new V(0.99D + 0.13D * breathe,
                1.58D + 0.11D * Math.sin(sec * 2.0D), 0.22D));
        V back = avatar.add(new V(-0.42D, 1.60D, 0.0D));
        double r = high ? (1.51D + 0.59D * progress + 0.08D * breathe) : 0.88D;
        C theme = v ? GOLD : ICE;
        paint.glow(c, 0.83D + progress * 0.39D, SKY, 0.21D * a);
        if (high) {
            V R = spin(Y, Z, v ? 0.48D : -0.29D);
            V T = spin(Z, Y, v ? -0.48D : 0.29D);
            for (int j = 0; j < 3; j++) {
                double height = 0.95D + (j == 0 ? 0.26D : 0.0D) + 0.15D * progress;
                V A = spin(X, T, 1.4D + 0.11D * Math.sin(sec * 0.7D + j));
                V B = spin(R, X, 0.23D * Math.cos(sec * 0.82D + j));
                double phi = PI * j / 1.5D + sec * (0.3D + 0.47D * progress) + u * u * 3.0D;
                double width = r * (0.035D + 0.029D * progress);
                paint.arc(back, A, B, height * r * radial, phi, 1.75D, width, SKY, 0.88D * a);
                paint.arc(back, A, B, height * r * radial, phi, 1.71D,
                        width * 0.18D, WHITE, a);
                paint.arc(back, A, B, height * r * radial + 0.08D, phi - 0.25D, 1.22D,
                        width * 0.16D, theme, a * 0.87D);
                V pf = circle(back, A, B, phi + 1.68D, height * r * radial);
                paint.star(pf, 0.48D, theme, a * 0.83D, 0.24D, 1.4D);
            }
            int fingers = v ? 8 : 6;
            for (int j = 0; j < fingers; j++) {
                double b = j * TAU / fingers + (v ? -1.0D : 1.0D) * u * (PI * 0.5D + u * 2.6D);
                double peak = ss(0.03D + j * 0.046D, 0.19D + j * 0.046D, u);
                V U = spin(Y, Z, b);
                V Vv = spin(Z, Y, -b);
                V q = back.aff(U, r * (1.24D + 0.058D * Math.sin(sec * 2.0D + j)) * radial);
                V tip = lerp(q, c, focus * 0.96D);
                if (v) {
                    V mid = tip.aff(X, -0.22D);
                    shard(paint, mid, U, Vv, 0.34D, 0.128D, ICE, a * peak, j + 61.0D, true);
                    paint.seg(mid.aff(U, 0.21D), mid.aff(U, 0.56D), 0.012D, GOLD, a * 0.82D * peak, 0.0D);
                    paint.star(mid.aff(U, 0.29D), 0.30D, GOLD, peak * a * 0.87D, b, 1.8D);
                } else {
                    mirror(paint, tip, U, Vv, 0.34D + 0.06D * Math.sin(j + sec * 2.0D),
                            ICE, a * peak, j + 41.0D,
                            0.43D * 0.5D * (1.0D + Math.sin(sec * 2.0D + 0.7D * j)));
                }
            }
            double reveal = ss(1.37D, 3.64D, sec);
            double climax = ss(4.92D, 8.68D, sec);
            double close = 1.0D - ss(-0.66D, -0.04D, t);
            double lift = Math.sin(sec * 1.37D) * 0.11D;
            double aa = reveal * close;
            if (v) {
                for (int side = -1; side <= 1; side += 2) {
                    for (int row = 0; row < 2; row++) {
                        double spread = (row == 1 ? climax : reveal) * close;
                        if (spread < 0.002D) {
                            continue;
                        }
                        V elbow = plane(back, Y, Z, 0.33D - row * 0.38D + lift, 0.39D * side);
                        final int rr = row;
                        final int sd = side;
                        final double sp = spread;
                        for (int j = 0; j < 7; j++) {
                            final int jj = j;
                            final double g = j / 6.0D;
                            double ang = 0.79D - 0.91D * g + lift - row * 0.62D;
                            double dim = (1.0D - 0.38D * g) * (row == 1 ? 0.78D : 1.0D);
                            double l = dim * (1.54D + 0.36D * climax) * spread;
                            V base = elbow.add(new V(-0.22D - 0.32D * g,
                                    (0.31D + 0.37D * g) * spread,
                                    side * spread * (1.02D + 0.57D * g)));
                            PathFn plume = q -> base.add(new V(
                                    -q * (0.51D + rr * 0.09D),
                                    l * q * (Math.sin(ang) + 0.47D * q),
                                    sd * l * q * (Math.cos(ang) + 0.083D * Math.sin(q * PI))));
                            double a0 = a * sp;
                            paint.ribbon(plume, 19,
                                    x -> dim * 0.104D * Math.pow(Math.sin(PI * x), 0.78D),
                                    x -> lerp(SKY, ICE, x), x -> a0 * (0.23D + 0.55D * x), false);
                            paint.ribbon(plume, 15, x -> 0.014D * Math.sin(x * PI),
                                    x -> jj % 3 == 0 ? GOLD : WHITE, x -> a0 * 0.92D, false);
                            paint.star(plume.at(0.94D),
                                    0.13D + 0.11D * Math.pow(0.5D + 0.5D * Math.cos(sec * 3.0D + j), 4.0D),
                                    jj % 3 == 0 ? WARM : ICE, a0 * 0.84D, 0.10D, 1.63D);
                        }
                    }
                }
                for (int j = 0; j < 2; j++) {
                    V pg = back.aff(Y, 0.3D);
                    double ph = j * PI + sec * 0.6D;
                    paint.arc(pg, X, Z, r * 1.46D * radial, ph, 1.9D,
                            r * 0.019D, GOLD, 0.83D * a);
                }
            } else {
                V c0 = back.aff(Y, 0.12D);
                V R0 = new V(0.14D, 1.0D, 0.13D).unit(Y);
                V T0 = new V(-0.13D, -0.11D, 1.0D).unit(Z);
                for (int j = 0; j < 42; j++) {
                    double x = j * TAU / 42.0D;
                    double phi = x + 0.12D * sec + 0.043D * eo(mod(sec * 1.1D));
                    double b = 2.46D + 0.50D * climax + 0.06D * Math.sin(sec + x * 2.0D);
                    V q = circle(c0, T0, R0, phi, b);
                    V g = circle(c0, T0, R0, phi, b + (j % 7 == 0 ? 0.35D : 0.07D));
                    paint.seg(q, g, j % 7 == 0 ? 0.035D : 0.012D,
                            j % 7 == 0 ? WARM : ICE, aa * 0.85D, 0.004D);
                    if (j % 7 == 0) {
                        paint.star(g, 0.26D, WARM, aa * 0.91D, 0.12D, 1.4D);
                        paint.arc(c0, T0, R0, b + 0.06D, phi + 0.03D, 0.79D,
                                0.02D, VIOLET, 0.81D * aa);
                    }
                }
                if (climax > 0.01D) {
                    for (int side = -1; side <= 1; side += 2) {
                        final int sd = side;
                        PathFn curve = q -> rad(back, sd * PI * q + 0.8D + sec * 0.5D,
                                1.33D + 2.21D * q, 0.3D + 1.55D * Math.sin(PI * q) * sd);
                        paint.ribbon(curve, 41, x -> 0.086D * Math.sin(PI * x), x -> SKY,
                                x -> 0.84D * aa * climax, false);
                        paint.ribbon(curve, 41, x -> 0.013D * Math.sin(PI * x), x -> WHITE,
                                x -> 0.93D * aa * climax, false);
                    }
                }
            }
            for (int j = 0; j < 34; j++) {
                double k = mod(sec * (0.21D + 0.15D * rnd(j)) + 0.38D * j);
                double A = j * 2.4D + 0.53D * k;
                V q = rad(back, A, 2.28D + rnd(j + 7.0D), -1.83D + 3.81D * k);
                double heat = Math.sin(PI * k) * aa * (0.34D + 0.56D * climax);
                paint.seg(q, q.aff(Y, 0.31D + 0.54D * rnd(j + 42.0D)), 0.012D,
                        j % 5 != 0 ? ICE : WARM, heat * 0.77D, 0.001D, 0.0D);
                paint.star(q, 0.126D + rnd(j) * 0.12D, j % 5 != 0 ? ICE : GOLD,
                        heat, 0.07D, 1.33D);
            }
        }
        int n = high ? 36 : 19;
        for (int j = 0; j < n; j++) {
            final int jj = j;
            double phase = j * 2.399963D + sec * (0.37D + 0.11D * (j % 3));
            double k = mod(sec * (0.5D + 0.35D * rnd(j + 147.0D)) + 0.79D * j);
            double len = r * (1.0D + 0.64D * rnd(j)) * radial;
            PathFn path = b -> {
                double l = phase - b * (v ? 1.06D : 1.74D);
                double g = 1.0D - b * b;
                return rad(c, l, len * g,
                        (rnd(jj + 39.0D) - 0.5D) * 2.5D * r * g + 0.12D * Math.sin(b * PI));
            };
            V q = path.at(k);
            double alpha = a * env(k, 0.2D, 0.72D, 0.995D);
            if (j % 5 == 0) {
                V dir = c.sub(q).unit(Y);
                V rt = cross(paint.fw(q), Y).unit(X);
                shard(paint, q, dir, rt, 0.122D, 0.074D, ICE, alpha, j + 10.0D, false);
            } else {
                paint.star(q, 0.048D + 0.138D * rnd(j + 84.0D),
                        j % 4 != 0 ? ICE : GOLD, alpha, 0.5D * k, 1.35D);
            }
            if (j % 3 == 0) {
                final double kf = k;
                PathFn rp = z -> path.at(kf * (0.41D + z * 0.59D));
                paint.ribbon(rp, 14, z -> Math.sin(z * PI) * 0.025D,
                        z -> jj % 2 != 0 ? SKY : theme, z -> alpha * 0.81D, false);
            }
        }
        double h = 0.16D + 0.085D * progress + 0.073D * focus + 0.06D * snap;
        V axis = spin(Y, Z, sec * 1.31D);
        V edge = spin(Z, Y, -sec * 1.31D);
        shard(paint, c, axis, edge, h, h * 0.65D, ICE, 0.93D * a, 21.0D, true);
        for (int j = 0; j < 3; j++) {
            double phi = j * TAU / 3.0D + sec * 3.5D;
            paint.arc(c, spin(Y, X, 0.45D), Z, h * 1.45D, phi, 1.6D,
                    h * 0.072D, j == 1 ? theme : ICE, a * 0.97D);
        }
        paint.star(c, h * (3.5D + 1.32D * focus), WHITE,
                a * (0.7D + 0.43D * focus), 0.18D + 0.21D * Math.sin(sec * 3.0D), 0.85D);
        paint.flare(c, 0.83D + 1.6D * snap, theme,
                a * (0.16D + 0.18D * progress + 0.33D * snap), 0.0D);
    }

    private static void earlyCueAt(Paint paint, int kind, V G, V C,
                                   double radius, double u, V caster) {
        if (ULT[kind]) {
            return;
        }
        double a = env(u, 0.23D, 0.78D, 1.0D);
        paint.disc(G, radius * 0.8D, SKY, a * 0.13D);
        int count = kind == 1 ? 5 : 3;
        for (int j = 0; j < count; j++) {
            double rad0 = radius * (0.82D - 0.64D * eo(u));
            double ang = TAU * j / count + u * 2.22D;
            paint.groundRing(G, rad0, radius * 0.012D, ICE, a * 0.72D, ang, 0.99D, true);
            V q = rad(G, ang, rad0, 0.12D);
            paint.star(q, radius * 0.076D, ICE, a * 0.8D, ang, 1.35D);
        }
        if (kind == 1 || kind == 5) {
            V dir = caster == null ? X : C.sub(caster).unit(X);
            V[] b = basis(dir);
            for (int k = 0; k < 4; k++) {
                double ang = k * PI * 0.5D + 0.42D * u;
                paint.arc(C, b[0], b[1], 0.31D + 1.34D * (1.0D - eo(u)),
                        ang, 0.98D, 0.029D, ICE, a);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void warning(Paint paint, V G, double radius, double t, double life) {
        if (life <= 0.02D) {
            return;
        }
        AngelVfxPaint.warning(paint, G, radius, t, life);
    }

    private static void embers(Paint paint, V p, double t, double life, double radius,
                               int count, double seed, double intensity, int kind) {
        AngelVfxPaint.embers(paint, p, t, life, radius, count, seed, intensity, kind);
    }

    private static void scatter(Paint paint, V p, double t, double life, double radius,
                                int count, double seed, double alpha) {
        AngelVfxPaint.scatter(paint, p, t, life, radius, count, seed, alpha);
    }

    private static void surge(Paint paint, V p, double radius, double t, double life,
                              C c, double force) {
        AngelVfxPaint.surge(paint, p, radius, t, life, c, force);
    }

    private static void shard(Paint paint, V p, V axis, V edge, double r, double w, C tint,
                              double alpha, double seed, boolean extra) {
        AngelVfxPaint.shard(paint, p, axis, edge, r, w, tint, alpha, seed, extra);
    }

    private static void mirror(Paint paint, V p, V axis, V edge, double r, C tint,
                               double life, double seed, double sweep) {
        AngelVfxPaint.mirror(paint, p, axis, edge, r, tint, life, seed, sweep);
    }

    private static void lotus(Paint paint, V p, double radius, double t, double seed,
                              double alpha, int kind, V normal) {
        AngelVfxPaint.lotus(paint, p, radius, t, seed, alpha, kind, normal);
    }
}
