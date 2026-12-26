package com.maidsmart.client;

import com.maidsmart.combat.AngelBowItem;
import com.maidsmart.combat.AngelWeaponEnchants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * R2072/R2074：专武手持幽蓝白柔光雾。
 * 不再用世界空间估算的胸口/手部锚点，而是在 ItemInHandRenderer.renderItem 期间
 * 直接从武器实际渲染矩阵取中心，随第一/第三人称与 Gecko 持握姿态精确贴合武器；
 * 亮度压低，避免糊成一片白。
 */
@OnlyIn(Dist.CLIENT)
public final class AngelBowGlowClient {
    private static final ResourceLocation FX_TEX =
            new ResourceLocation("maid_smart", "textures/entity/frostwing_fx.png");
    private static final double GU0 = 7.0D / 8.0D + 0.002D, GV0 = 1.0D / 4.0D + 0.002D;
    private static final double GU1 = 8.0D / 8.0D - 0.002D, GV1 = 2.0D / 4.0D - 0.002D;
    private static final double SU0 = 7.0D / 8.0D + 0.002D, SV0 = 0.0D / 4.0D + 0.002D;
    private static final double SU1 = 8.0D / 8.0D - 0.002D, SV1 = 1.0D / 4.0D - 0.002D;
    private static final float SPRITE_BRIGHTNESS = 0.62F;
    private static final double[] FALLBACK_CENTER = {0.5D, 0.5D, 0.5D};
    private static final Map<Integer, Long> REMOTE_START_MS = new HashMap<>();
    private static final ThreadLocal<HandContext> ACTIVE = new ThreadLocal<>();

    private AngelBowGlowClient() {
    }

    private static final class HandContext {
        final LivingEntity entity;
        final ItemStack stack;
        final boolean leftHand;
        final MultiBufferSource buffers;
        boolean emitted;

        HandContext(LivingEntity entity, ItemStack stack, boolean leftHand,
                    MultiBufferSource buffers) {
            this.entity = entity;
            this.stack = stack;
            this.leftHand = leftHand;
            this.buffers = buffers;
        }
    }

    private static final class V {
        final double x, y, z;
        V(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    }

    private static V v(Vec3 vec) { return new V(vec.f_82479_, vec.f_82480_, vec.f_82481_); }
    private static V add(V a, V b) { return new V(a.x + b.x, a.y + b.y, a.z + b.z); }
    private static V sub(V a, V b) { return new V(a.x - b.x, a.y - b.y, a.z - b.z); }
    private static V scale(V a, double s) { return new V(a.x * s, a.y * s, a.z * s); }
    private static double len(V a) { return Math.sqrt(a.x * a.x + a.y * a.y + a.z * a.z); }
    private static V norm(V a, V fallback) {
        double l = len(a);
        return l < 1.0E-5D ? fallback : new V(a.x / l, a.y / l, a.z / l);
    }

    /** 兼容旧 Mixin 签名；R2072 起不再用物品四边形叠色。 */
    public static void push(LivingEntity entity, ItemStack stack,
                            net.minecraft.world.item.ItemDisplayContext context,
                            boolean leftHand, MultiBufferSource buffer) {
    }

    public static void pop() {
    }

    public static void renderQuads(PoseStack poseStack, List<BakedQuad> quads, ItemStack stack) {
    }

    /** ItemInHandRenderer.renderItem 开始时记录实体/武器/渲染缓冲。 */
    public static void beginHandRender(LivingEntity entity, ItemStack stack, boolean leftHand,
                                       MultiBufferSource buffers) {
        if (entity == null || stack == null || stack.m_41619_() || buffers == null
                || !AngelWeaponEnchants.isAngelWeapon(stack)) {
            ACTIVE.remove();
            return;
        }
        ACTIVE.set(new HandContext(entity, stack, leftHand, buffers));
    }

    public static void endHandRender() {
        ACTIVE.remove();
    }

    /** 在 ItemRenderer.renderQuadList 内（已持有武器最终矩阵）绘制一次武器光雾。 */
    public static void renderMist(PoseStack poseStack, List<BakedQuad> quads, ItemStack stack) {
        if (stack == null || stack.m_41619_() || !AngelWeaponEnchants.isAngelWeapon(stack)) {
            return;
        }
        HandContext ctx = ACTIVE.get();
        if (ctx != null && ctx.emitted) {
            return;
        }
        // R2075：第三人称 / Gecko 持握不走 ItemInHandRenderer.renderItem，无上下文时改用世界缓冲源。
        MultiBufferSource.BufferSource worldBuffers = null;
        MultiBufferSource buffers = ctx != null && ctx.buffers != null ? ctx.buffers : null;
        if (buffers == null) {
            Minecraft mc = Minecraft.m_91087_();
            if (mc != null && mc.m_91269_() != null) {
                worldBuffers = mc.m_91269_().m_110104_();
                buffers = worldBuffers;
            }
        }
        if (buffers == null) {
            return;
        }
        if (ctx != null) {
            ctx.emitted = true;
        }
        try {
            PoseStack.Pose lastPose = poseStack.m_85850_();
            Matrix4f mat = lastPose.m_252922_();
            if (Math.abs(mat.determinant()) < 1.0E-8D) {
                return;
            }
            Matrix4f inv = new Matrix4f(mat).invert();
            double[] center = modelCenter(quads);
            double[] viewCenter = mulPoint(mat, center[0], center[1], center[2]);
            V centerV = new V(viewCenter[0], viewCenter[1], viewCenter[2]);
            V toCam = norm(new V(-centerV.x, -centerV.y, -centerV.z),
                    new V(0.0D, 0.0D, 1.0D));
            double[] n = mulDir(inv, toCam.x, toCam.y, toCam.z);
            V normalLocal = norm(new V(n[0], n[1], n[2]), new V(0.0D, 0.0D, 1.0D));
            double now = System.currentTimeMillis() / 1000.0D;
            float progress = ctx != null && ctx.entity != null
                    ? progress(ctx.entity, ctx.stack, ctx.leftHand) : 0.78F;
            int seedId = ctx != null && ctx.entity != null
                    ? ctx.entity.m_19879_() : stack.m_41720_().hashCode();
            boolean left = ctx != null && ctx.leftHand;
            RenderType layer = RenderType.m_234338_(FX_TEX);
            VertexConsumer vc = buffers.m_6299_(layer);
            drawMist(vc, poseStack, mat, inv, centerV, toCam, normalLocal,
                    progress, now, seedId, left);
            if (worldBuffers != null) {
                worldBuffers.m_109912_(layer);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelBowGlowClient.renderMist", t);
        }
    }

    private static double[] modelCenter(List<BakedQuad> quads) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        boolean any = false;
        if (quads != null) {
            for (BakedQuad quad : quads) {
                int[] data = quad.m_111303_();
                if (data == null || data.length < 12 || data.length % 4 != 0) {
                    continue;
                }
                int stride = data.length / 4;
                if (stride < 3) {
                    continue;
                }
                for (int i = 0; i < 4; i++) {
                    int o = i * stride;
                    float x = Float.intBitsToFloat(data[o]);
                    float y = Float.intBitsToFloat(data[o + 1]);
                    float z = Float.intBitsToFloat(data[o + 2]);
                    if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                            || Math.abs(x) > 64.0F || Math.abs(y) > 64.0F
                            || Math.abs(z) > 64.0F) {
                        continue;
                    }
                    minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                    minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
                    any = true;
                }
            }
        }
        if (!any) {
            return FALLBACK_CENTER;
        }
        return new double[]{(minX + maxX) * 0.5D, (minY + maxY) * 0.5D,
                (minZ + maxZ) * 0.5D};
    }

    private static double[] mulPoint(Matrix4f m, double x, double y, double z) {
        return new double[]{
                m.m00() * x + m.m10() * y + m.m20() * z + m.m30(),
                m.m01() * x + m.m11() * y + m.m21() * z + m.m31(),
                m.m02() * x + m.m12() * y + m.m22() * z + m.m32()};
    }

    private static double[] mulDir(Matrix4f m, double x, double y, double z) {
        return new double[]{
                m.m00() * x + m.m10() * y + m.m20() * z,
                m.m01() * x + m.m11() * y + m.m21() * z,
                m.m02() * x + m.m12() * y + m.m22() * z};
    }

    private static float progress(LivingEntity entity, ItemStack stack, boolean leftHand) {
        if (entity == null || stack == null || stack.m_41619_()
                || !AngelWeaponEnchants.isAngelWeapon(stack)) {
            return 0.0F;
        }
        if (entity instanceof com.maidsmart.angel.EntityBulletAngel) {
            return 1.0F;
        }
        float switchProgress = AngelBowModeClient.progress(entity, 0.0F);
        if (switchProgress >= 0.0F) {
            return 0.65F + 0.35F * (float) Math.sin(Math.PI * switchProgress);
        }
        float baseline = 0.58F;
        if (!(stack.m_41720_() instanceof AngelBowItem)) {
            return baseline;
        }
        if (!entity.m_6117_()) {
            REMOTE_START_MS.remove(entity.m_19879_());
            return baseline;
        }
        InteractionHand used = entity.m_7655_();
        boolean rightHand = !leftHand;
        boolean matchesHand = (rightHand && used == InteractionHand.MAIN_HAND)
                || (!rightHand && used == InteractionHand.OFF_HAND);
        if (!matchesHand) {
            return baseline;
        }
        Minecraft mc = Minecraft.m_91087_();
        int ticks;
        if (entity == mc.f_91074_) {
            ItemStack use = entity.m_21211_();
            if (use.m_41619_() || !(use.m_41720_() instanceof AngelBowItem)) {
                return baseline;
            }
            ticks = entity.m_21252_();
        } else {
            long now = System.currentTimeMillis();
            long start = REMOTE_START_MS.computeIfAbsent(entity.m_19879_(), k -> now);
            ticks = (int) ((now - start) / 50L);
        }
        return Math.max(baseline, Math.min(1.0F,
                ticks / (float) AngelBowItem.CHARGE_TICKS));
    }

    private static void drawMist(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                 Matrix4f inv, V centerView, V toCam, V normalLocal,
                                 float progress, double now, int entityId, boolean left) {
        float p = Math.max(0.0F, Math.min(1.0F, progress));
        float glow = 0.50F + 0.50F * p;
        drawSoftSprite(vc, poseStack, mat, inv, centerView, toCam, normalLocal,
                (0.30D + 0.08D * p) * glow, GU0, GV0, GU1, GV1,
                0.48F, 0.76F, 1.0F, 0.22F + 0.13F * p);
        drawSoftSprite(vc, poseStack, mat, inv, centerView, toCam, normalLocal,
                (0.16D + 0.05D * p) * glow, SU0, SV0, SU1, SV1,
                0.85F, 0.95F, 1.0F, 0.16F + 0.10F * p);
        for (int k = 0; k < 5; k++) {
            double phase = now * 1.25D + entityId * 0.37D + k * 1.37D
                    + (left ? 1.7D : 0.0D);
            double ox = Math.cos(phase * 1.10D + k * 0.9D) * (0.09D + 0.020D * k);
            double oy = Math.sin(phase * 1.40D + k * 0.7D) * (0.10D + 0.012D * k)
                    + (k - 2) * 0.025D;
            double oz = Math.sin(phase * 0.90D + k * 1.3D) * (0.09D + 0.016D * k);
            V center = add(centerView, new V(ox, oy, oz));
            double half = (0.16D + 0.032D * k) * (0.82D + 0.28D * p);
            float alpha = (float) ((0.13D + 0.10D * p)
                    * (0.72D + 0.28D * Math.sin(phase * 2.1D + k * 0.8D)));
            boolean white = (k & 1) == 0;
            drawSoftSprite(vc, poseStack, mat, inv, center, toCam, normalLocal,
                    half, GU0, GV0, GU1, GV1,
                    white ? 0.55F : 0.80F, white ? 0.82F : 0.92F, 1.0F,
                    Math.max(0.0F, alpha));
        }
        drawSoftSprite(vc, poseStack, mat, inv, centerView, toCam, normalLocal,
                0.10D * glow, SU0, SV0, SU1, SV1, 1.0F, 1.0F, 1.0F,
                0.20F + 0.12F * p);
    }

    private static void drawSoftSprite(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                       Matrix4f inv, V centerView, V toCam, V normalLocal,
                                       double halfSize, double u0, double v0,
                                       double u1, double v1, float r, float g, float b,
                                       float alpha) {
        if (alpha <= 0.004F || halfSize <= 0.01D) {
            return;
        }
        alpha *= SPRITE_BRIGHTNESS;
        if (alpha <= 0.004F) {
            return;
        }
        double[] rightV = {halfSize, 0.0D, 0.0D};
        double[] upV = {0.0D, halfSize * 0.82D, 0.0D};
        double[] c = {centerView.x, centerView.y, centerView.z};
        emitQuad(vc, poseStack, mat, inv, c, rightV, upV, r, g, b, alpha,
                u0, v0, u1, v1, normalLocal);
    }

    private static void emitQuad(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                                 Matrix4f inv, double[] c, double[] rightV, double[] upV,
                                 float r, float g, float b, float alpha,
                                 double u0, double v0, double u1, double v1,
                                 V normalLocal) {
        double[] p0 = mulPoint(inv, c[0] - rightV[0] - upV[0],
                c[1] - rightV[1] - upV[1], c[2] - rightV[2] - upV[2]);
        double[] p1 = mulPoint(inv, c[0] + rightV[0] - upV[0],
                c[1] + rightV[1] - upV[1], c[2] + rightV[2] - upV[2]);
        double[] p2 = mulPoint(inv, c[0] + rightV[0] + upV[0],
                c[1] + rightV[1] + upV[1], c[2] + rightV[2] + upV[2]);
        double[] p3 = mulPoint(inv, c[0] - rightV[0] + upV[0],
                c[1] - rightV[1] + upV[1], c[2] - rightV[2] + upV[2]);
        emit(vc, poseStack, mat, p0, r, g, b, alpha, u0, v1, normalLocal);
        emit(vc, poseStack, mat, p1, r, g, b, alpha, u1, v1, normalLocal);
        emit(vc, poseStack, mat, p2, r, g, b, alpha, u1, v0, normalLocal);
        emit(vc, poseStack, mat, p3, r, g, b, alpha, u0, v0, normalLocal);
    }

    private static void emit(VertexConsumer vc, PoseStack poseStack, Matrix4f mat,
                             double[] p, float r, float g, float b, float a,
                             double u, double v, V normal) {
        vc.m_252986_(mat, (float) p[0], (float) p[1], (float) p[2])
                .m_85950_(r, g, b, a)
                .m_7421_((float) u, (float) v)
                .m_86008_(OverlayTexture.f_118083_)
                .m_85969_(0xF000F0)
                .m_252939_(poseStack.m_85850_().m_252943_(),
                        (float) normal.x, (float) normal.y, (float) normal.z)
                .m_5752_();
    }
}
