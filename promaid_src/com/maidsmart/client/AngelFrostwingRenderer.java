package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class AngelFrostwingRenderer {
    public static final ResourceLocation TEXTURE =
            new ResourceLocation("maid_smart", "textures/entity/frostwing.png");
    private static final ResourceLocation MESH =
            new ResourceLocation("maid_smart", "models/entity/frostwing_mesh.bin");
    public static final float SCALE = 0.21F / 16.0F;
    private static final float[] VERTEX_OFFSETS = {0.0F, 0.035F, 0.055F};

    private static volatile float[] mesh;
    private static volatile boolean loaded;
    private static volatile boolean failed;

    private AngelFrostwingRenderer() {
    }

    private static float[] mesh() {
        if (loaded) {
            return mesh;
        }
        synchronized (AngelFrostwingRenderer.class) {
            if (loaded || failed) {
                return mesh;
            }
            try (InputStream in = Minecraft.m_91087_().m_91098_().m_215595_(MESH)) {
                byte[] raw = in.readAllBytes();
                if (raw.length < 8 || !"FWS1".equals(
                        new String(raw, 0, 4, StandardCharsets.US_ASCII))) {
                    failed = true;
                    return null;
                }
                ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                buf.position(4);
                int quads = buf.getInt();
                int floats = quads * 23;
                if (quads <= 0 || floats > 8_000_000 || buf.remaining() < floats * 4) {
                    failed = true;
                    return null;
                }
                float[] data = new float[floats];
                for (int i = 0; i < floats; i++) {
                    data[i] = buf.getFloat();
                }
                mesh = data;
                loaded = true;
                return data;
            } catch (Throwable t) {
                failed = true;
                com.maidsmart.diag.Diag.swallow("AngelFrostwingRenderer.mesh", t);
                return null;
            }
        }
    }

    public static void render(EntityBulletAngel angel, PoseStack poseStack,
                              MultiBufferSource buffers, int light, float partialTick) {
        float[] data = mesh();
        if (data == null) {
            return;
        }
        VertexConsumer vc = buffers.m_6299_(RenderType.m_110473_(TEXTURE));
        PoseStack.Pose pose = poseStack.m_85850_();
        Matrix4f mat = pose.m_252922_();
        float recoil = 0.0F;
        if (com.maidsmart.angel.AngelFrostwing.isFiring(angel)) {
            int phase = (int) ((angel.f_19797_ + partialTick) * 1.5F) % VERTEX_OFFSETS.length;
            recoil = VERTEX_OFFSETS[phase];
        }
        int length = data.length;
        for (int q = 0; q + 23 <= length; q += 23) {
            float nx = data[q + 20];
            float ny = data[q + 21];
            float nz = data[q + 22];
            for (int v = 0; v < 4; v++) {
                int o = q + v * 5;
                float x = data[o] * SCALE;
                float y = data[o + 1] * SCALE;
                float z = data[o + 2] * SCALE + recoil;
                vc.m_252986_(mat, x, y, z)
                        .m_85950_(1.0F, 1.0F, 1.0F, 1.0F)
                        .m_7421_(data[o + 3], data[o + 4])
                        .m_86008_(OverlayTexture.f_118083_)
                        .m_85969_(light)
                        .m_252939_(pose.m_252943_(), nx, ny, nz)
                        .m_5752_();
            }
        }
    }

    /** R2078：网格是否可用；供 TaCZ 枪身替换判断是否需要保留方块模型作回退。 */
    public static boolean isReady() {
        return mesh() != null;
    }

    /** R2078：以给定枪身姿态绘制阿瓦契尔原版网格（无 Boss 专属后坐，供 TaCZ 枪身替换）。 */
    public static boolean renderStatic(PoseStack poseStack, MultiBufferSource buffers,
                                       int light, int overlay,
                                       float red, float green, float blue, float alpha) {
        float[] data = mesh();
        if (data == null) {
            return false;
        }
        VertexConsumer vc = buffers.m_6299_(RenderType.m_110473_(TEXTURE));
        PoseStack.Pose pose = poseStack.m_85850_();
        Matrix4f mat = pose.m_252922_();
        int length = data.length;
        for (int q = 0; q + 23 <= length; q += 23) {
            float nx = data[q + 20];
            float ny = data[q + 21];
            float nz = data[q + 22];
            for (int v = 0; v < 4; v++) {
                int o = q + v * 5;
                float x = data[o] * SCALE;
                float y = data[o + 1] * SCALE;
                float z = data[o + 2] * SCALE;
                vc.m_252986_(mat, x, y, z)
                        .m_85950_(red, green, blue, alpha)
                        .m_7421_(data[o + 3], data[o + 4])
                        .m_86008_(overlay)
                        .m_85969_(light)
                        .m_252939_(pose.m_252943_(), nx, ny, nz)
                        .m_5752_();
            }
        }
        return true;
    }

    /** R2072：绘制双层放大外壳的发光描边（先画外壳再画枪身）。 */
    public static void renderOutline(EntityBulletAngel angel, PoseStack poseStack,
                                     MultiBufferSource buffers, int light, float partialTick) {
        RenderType type = AngelFrostwingOutlineLayer.type();
        float[] data = mesh();
        if (type == null || data == null) {
            return;
        }
        VertexConsumer vc = buffers.m_6299_(type);
        float recoil = 0.0F;
        if (com.maidsmart.angel.AngelFrostwing.isFiring(angel)) {
            int phase = (int) ((angel.f_19797_ + partialTick) * 1.5F) % VERTEX_OFFSETS.length;
            recoil = VERTEX_OFFSETS[phase];
        }
        float[][] shells = {
                {1.14F, 1.0F, 0.72F, 0.20F, 0.36F},
                {1.07F, 1.0F, 0.86F, 0.30F, 0.94F}
        };
        for (float[] shell : shells) {
            poseStack.m_85836_();
            poseStack.m_85841_(shell[0], shell[0], shell[0]);
            try {
                PoseStack.Pose pose = poseStack.m_85850_();
                Matrix4f mat = pose.m_252922_();
                int length = data.length;
                for (int q = 0; q + 23 <= length; q += 23) {
                    float nx = data[q + 20];
                    float ny = data[q + 21];
                    float nz = data[q + 22];
                    for (int v = 0; v < 4; v++) {
                        int o = q + v * 5;
                        float x = data[o] * SCALE;
                        float y = data[o + 1] * SCALE;
                        float z = data[o + 2] * SCALE + recoil;
                        vc.m_252986_(mat, x, y, z)
                                .m_85950_(shell[1], shell[2], shell[3], shell[4])
                                .m_7421_(data[o + 3], data[o + 4])
                                .m_86008_(OverlayTexture.f_118083_)
                                .m_85969_(0xF000F0)
                                .m_252939_(pose.m_252943_(), nx, ny, nz)
                                .m_5752_();
                    }
                }
            } finally {
                poseStack.m_85849_();
            }
        }
    }
}
