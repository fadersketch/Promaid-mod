package com.maidsmart.client;

import static com.maidsmart.client.AngelVfxPaint.*;

/**
 * R2018：Codex R2008「霜翼开枪」预览的客户端绘制。
 *
 * <p>枪口蓄光/焰光、固定弹道、命中白莲簇与冲击环全部按预览公式重画；
 * 枪体模型与持枪动画仍由现有渲染器负责，不新增实体或粒子。
 */
final class AngelVfxFrostB {

    private static final double PI = Math.PI;
    private static final double TAU = Math.PI * 2.0D;

    private AngelVfxFrostB() {
    }

    // The sampled muzzle already includes the rifle animation. Never apply recoil twice.
    static void muzzle(Paint paint, V m, V d, V v, V w, double t) {
        double charge = env(t + 1.05D, 0.31D, 0.97D, 1.09D);
        if (t >= 0.66D) return;
        double pulse = (1.0D - ss(0.0D, 0.12D, t)) * ss(-0.64D, -0.05D, t);

        if (t < 0.07D) {
            for (int j = 0; j < 3; j++) {
                final double fj = j * 2.094D + t * 4.6D;
                final int jj = j;
                final double pp = pulse;
                PathFn path = u -> gunPoint(m, d, v, w,
                        -1.58D * (1.0D - u) + 0.018D, fj + 2.6D * u,
                        0.065D + (0.05D + 0.15D * (1.0D - pp)) * Math.sin(PI * u));
                paint.ribbon(path, 36, u -> 0.022D * Math.sin(PI * u), u -> ICE,
                        u -> charge * 0.66D, false);
                double a = mod(t * 1.57D + jj / 3.0D);
                paint.star(gunPoint(m, d, v, w, -1.58D * (1.0D - a) + 0.018D,
                        fj + 2.6D * a, 0.065D + (0.05D + 0.15D * (1.0D - pulse))
                                * Math.sin(PI * a)),
                        0.115D, WHITE, charge * Math.sin(a * PI), fj, 1.37D);
            }
            for (int j = 0; j < 24; j++) {
                double u = mod(t * 1.39D + rnd(j));
                double a = j * 2.4D + 0.67D * u;
                double b = 1.0D - u;
                V p = gunPoint(m, d, v, w, -b * (0.5D + rnd(j + 8.0D)), a, b * 0.56D + 0.03D);
                V q = gunPoint(m, d, v, w, -b * (0.5D + rnd(j + 8.0D)) - 0.12D,
                        a, b * 0.6D + 0.078D);
                paint.seg(p, q, 0.006D, WHITE, charge * Math.sin(u * PI) * 0.86D, 0.0D);
            }
            paint.glow(m, 0.38D, ICE, pulse * 0.4D);
            paint.star(m, 0.38D, WHITE, pulse, 0.23D, 1.33D);
        }
        if (t < 0.0D) {
            return;
        }
        double f = env(t + 0.012D, 0.023D, 0.052D, 0.226D);
        double expand = eo(t / 0.18D);
        if (t < 0.66D) {
            double lance = 0.1D + 1.39D * (1.0D - ss(0.028D, 0.171D, t));
            paint.seg(m, m.aff(d, lance), 0.086D, WHITE, f, 0.003D);
            paint.seg(m, m.aff(d, lance * 0.75D), 0.028D, WHITE, f, 0.002D);
            paint.glow(m, 0.49D, ICE, 0.38D * f);
            paint.flare(m.aff(d, 0.12D), 0.37D, WHITE, 0.63D * f, 0.08D);
            for (int j = 0; j < 9; j++) {
                final double a = j * TAU / 9.0D + 0.17D;
                final double b = j % 3 == 0 ? 1.0D : 0.64D;
                final double rot = a + 0.16D * t;
                final double ex = expand;
                PathFn bend = u -> gunPoint(m, d, v, w,
                        0.013D + b * (0.22D + 0.43D * ex) * u,
                        rot + 0.31D * u,
                        b * (0.12D + 0.31D * ex) * u * (1.37D - 0.46D * u));
                paint.ribbon(bend, 14,
                        u -> 0.067D * b * Math.pow(Math.sin(PI * u), 0.81D),
                        u -> lerp(WHITE, ICE, u), u -> f * 0.62D, false);
            }
            for (int j = 0; j < 3; j++) {
                double a = j * TAU / 3.0D + 1.55D * t;
                double r = 0.103D + 0.47D * eo(t / 0.39D);
                V p = m.aff(d, 0.26D + 0.53D * eo(t / 0.5D));
                paint.arc(p, v, w, r, a, 1.74D, 0.016D, ICE,
                        env(t, 0.028D, 0.101D, 0.36D));
                paint.arc(p, v, w, r * 1.1D, a + 0.17D, 1.36D, 0.005D, WHITE,
                        env(t, 0.03D, 0.108D, 0.37D));
            }
            for (int j = 0; j < 7; j++) {
                final int jj = j;
                double u = sat((t - 0.009D * (j % 3)) / 0.56D);
                double r = 0.11D + (0.46D + 0.46D * rnd(16.0D + j)) * eo(u);
                double a = j * 2.4D + u * 0.5D;
                V tip = gunPoint(m, d, v, w, 0.2D + 0.45D * eo(u), a, r);
                V out = spin(v, w, a);
                V axis = d.mul(-1.0D).add(out.mul(0.84D)).unit(Y);
                V fw = paint.fw(tip);
                V l = cross(axis, fw).unit(X);
                double b = env(u, 0.12D, 0.33D, 0.98D);
                if (b > 0.01D) {
                    AngelVfxPaint.petal(paint, tip, axis, l, cross(axis, l),
                            0.34D * eo(u * 2.0D), 0.042D, 1.16D, 0.82D, u * 1.4D,
                            j + 17.0D, 0.86D * b, WHITE, 1);
                }
                final double fa = a;
                final double uu = u;
                PathFn path = x -> gunPoint(m, d, v, w,
                        0.16D + x * 0.57D, fa - 0.46D * x,
                        0.09D + (0.45D + 0.32D * rnd(jj + 16.0D)) * eo(uu) * Math.sin(x * PI));
                paint.ribbon(path, 22, x -> 0.009D * Math.sin(x * PI), x -> WHITE,
                        x -> 0.57D * b, false);
            }
            for (int j = 0; j < 30; j++) {
                int k = j + 512;
                double u = sat(t / (0.21D + 0.38D * rnd(k)));
                double a = 2.4D * j + 0.41D * u;
                double spread = 0.27D + 0.8D * rnd(k + 8.0D);
                double vel = 0.2D + 1.53D * rnd(k + 31.0D);
                final double fa = a;
                final double fs = spread;
                final double fv = vel;
                PathFn path = x -> gunPoint(m, d, v, w, fv * eo(x), fa, fs * eo(x))
                        .aff(Y, -0.31D * x * x);
                double b = env(u, 0.08D, 0.26D, 1.0D);
                paint.seg(path.at(u), path.at(Math.max(0.0D, u - 0.08D)),
                        0.007D, WHITE, b, 0.001D);
                if (j % 5 == 0) {
                    paint.star(path.at(u), 0.093D, ICE, b, 0.8D * u, 1.35D);
                }
            }
        }

    }

    static void render(Paint paint, V fireMuzzle, V fireFwd, V fireSide, V fireUp,
                       V hitPoint, int seed, double t) {
        V start = fireMuzzle;
        V dir = fireFwd.unit(new V(0.0D, 0.0D, -1.0D));
        double dist = hitPoint.sub(start).len();
        double flight = dist / 1800.0D;
        double delta = t - flight;
        double k = flight > 1.0E-6D ? sat(t / flight) : 1.0D;
        V head = lerp(start, hitPoint, k);
        V tail = lerp(start, head, ss(0.2D, 2.95D, t) * 0.77D);
        double hold = 1.0D - ss(0.18D, 3.0D, t);
        double thickness = 1.0D - 0.84D * ss(0.08D, 1.36D, t);
        paint.seg(tail, head, 0.082D * thickness, SKY, 0.59D * hold, 0.048D * thickness);
        paint.seg(tail, head, 0.025D * thickness, WHITE, hold, 0.013D * thickness);
        for (int j = 0; j < 2; j++) {
            final int jj = j;
            PathFn q = u -> lerp(tail, head, u)
                    .aff(spin(fireSide, fireUp, PI * jj + u * 12.0D + 4.0D * t),
                            (0.04D + 0.12D * ss(0.0D, 0.56D, t)) * Math.sin(u * PI));
            paint.ribbon(q, 58, u -> 0.013D * Math.sin(PI * u), u -> ICE,
                    u -> hold * 0.58D, false);
        }
        for (int j = 0; j < 70; j++) {
            double u = rnd(j + 38.0D);
            double a = j * 2.4D + t;
            double r = 0.04D + (0.06D + t * 0.27D) * rnd(j + 124.0D);
            V p = lerp(tail, head, u).aff(spin(fireUp, fireSide, a), r);
            paint.star(p, 0.075D + 0.08D * rnd(j + 912.0D), WHITE,
                    hold * 0.91D * Math.pow(Math.max(0.0D, Math.sin(j + t * 3.0D)), 4.0D),
                    0.14D, 1.4D);
        }
        if (delta < 0.0D) {
            paint.flare(head, 0.46D, WHITE, 1.0D, 0.0D);
            return;
        }
        double h = delta;
        V imp = hitPoint;
        double b = env(h + 0.01D, 0.018D, 0.07D, 0.38D);
        paint.flare(imp, 1.39D, WHITE, b, 0.0D);
        paint.glow(imp, 2.1D, ICE, 0.42D * b);
        V ground = imp.aff(Y, -1.05D);
        surge(paint, ground, 2.8D, h, 0.57D, WHITE, 0.82D);
        embers(paint, imp, h, 1.04D, 2.52D, 71, 55.0D, 0.87D, 1);
        scatter(paint, imp, h - 0.07D, 1.64D, 1.89D, 28, 23.0D, 1.0D);
        for (int j = 0; j < 14; j++) {
            double a = j * TAU / 14.0D + 0.18D;
            double r = eo(h / 0.41D) * (1.21D + 0.65D * rnd(j));
            V q = circle(imp, fireSide, fireUp, a, r).aff(dir, 0.32D * rnd(j + 17.0D));
            paint.seg(lerp(imp, q, ss(0.025D, 0.35D, h)), q, 0.024D, ICE,
                    env(h, 0.043D, 0.099D, 0.43D), 0.001D);
        }
        double[][] rel = {
                {-0.13D, -0.79D, 0.03D},
                {0.97D, -0.84D, 0.91D},
                {-1.08D, -0.80D, -0.99D}
        };
        double[] sizes = {1.27D, 0.68D, 0.83D};
        double[] delays = {0.0D, 0.288D, 0.515D};
        V[] axes = {
                new V(-0.16D, 1.0D, 0.1D).unit(Y),
                new V(0.28D, 1.0D, 0.31D).unit(Y),
                new V(-0.3D, 1.0D, -0.06D).unit(Y)
        };
        for (int idx = 0; idx < 3; idx++) {
            double u = h - delays[idx];
            if (u < 0.0D) {
                continue;
            }
            V loc = imp.add(new V(rel[idx][0], rel[idx][1], rel[idx][2]));
            lotus(paint, loc, sizes[idx], u, 72.0D + idx,
                    1.0D - ss(1.41D, 2.03D, u), KIND_FULL, axes[idx]);
        }
    }

    static void renderExtraImpact(Paint paint, V imp, int seed, double h) {
        if (h < 0.0D) {
            return;
        }
        double b = env(h + 0.01D, 0.018D, 0.07D, 0.38D);
        paint.flare(imp, 1.1D, WHITE, b * 0.8D, 0.0D);
        embers(paint, imp, h, 1.04D, 1.9D, 28, seed * 0.37D, 0.7D, 1);
    }

    private static V gunPoint(V muzzle, V fwd, V side, V up,
                              double back, double angle, double radius) {
        return circle(muzzle.aff(fwd, back), side, up, angle, radius);
    }

    private static void lotus(Paint paint, V p, double radius, double t, double seed,
                              double alpha, int kind, V normal) {
        AngelVfxPaint.lotus(paint, p, radius, t, seed, alpha, kind, normal);
    }
}
