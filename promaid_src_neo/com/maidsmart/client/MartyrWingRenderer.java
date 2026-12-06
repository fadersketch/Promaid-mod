package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.resource.GeckoLibCache;
import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * R1844：殉道之羽的玩家羽翼——直接复用枪弹天使的三对翼骨、贴图与复活的展翼数学。
 *
 * <p>模型是 {@code bullet_angel_wings.geo.json}（从天使 geo 过滤出的三对翼骨），
 * 展开角度照搬 {@code AngelAnimatable.applyWingRoot/applyWingPair/foldWing}：
 * 主翼 72°/55°，上副翼放大 1.12，下副翼放大 1.72；展开完成后按 {@code wing_flap}
 * 的 15°/65° 做一秒一拍。渲染走 女仆框架 的 {@link IGeoRenderer}，不是自建几何。
 */
public final class MartyrWingRenderer {

    private static final float MODEL_SCALE = 0.70F;
    private static final float LIFT = 0.35F;
    /** R1848：翼根整体往玩家背后挪，别让主翼从胸口长出来。 */
    private static final float BACK = 0.45F;
    private static final float ROOT_UNFOLD = 72.0F;
    private static final float OUTER_UNFOLD = 55.0F;
    /** 翼骨渲染一旦在实机抛异常就只记一次并停用，避免每帧刷屏或拖垮客户端。 */
    private static boolean failed;

    private MartyrWingRenderer() {
    }

    public static void render(PoseStack pose, Vec3 pos, float yaw, float partial,
                              float unfold, int ritualTicks, float alpha,
                              MultiBufferSource.BufferSource buffers) {
        if (failed) {
            return;
        }
        try {
            renderWings(pose, pos, yaw, partial, unfold, ritualTicks, alpha, buffers);
        } catch (Throwable t) {
            failed = true;
            com.maidsmart.diag.Diag.swallow("MartyrWingRenderer", t);
        }
    }

    private static void renderWings(PoseStack pose, Vec3 pos, float yaw, float partial,
                                    float unfold, int ritualTicks, float alpha,
                                    MultiBufferSource.BufferSource buffers) {
        GeoModel geo = GeckoLibCache.getInstance().getGeoModels().get(AngelGeoAssets.WINGS_MODEL);
        if (geo == null) {
            AngelGeoAssets.ensureLoaded();
            geo = GeckoLibCache.getInstance().getGeoModels().get(AngelGeoAssets.WINGS_MODEL);
        }
        if (geo == null || alpha <= 0.01F) {
            return;
        }
        AnimatedGeoModel model = new AnimatedGeoModel(geo);
        float flap = ((ritualTicks + partial) / 20.0F) % 1.0F;
        pair(model, "wings", "", 1.00F, ease(unfold), flap);
        // R1847：只展开主翼一对；副翼保持隐藏，不再三对一起长出来
        pair(model, "wings_b", "_b", 1.12F, 0.0F, flap);
        pair(model, "wings_c", "_c", 1.72F, 0.0F, flap);

        ResourceLocation texture = AngelGeoAssets.TEXTURE;
        RenderType type = RenderType.entityTranslucent(texture);
        VertexConsumer vc = buffers.getBuffer(type);
        pose.pushPose();
        try {
            pose.translate(pos.x + backX(yaw), pos.y, pos.z + backZ(yaw));
            pose.mulPose(Axis.YP.rotationDegrees(-yaw));
            pose.scale(MODEL_SCALE, MODEL_SCALE, MODEL_SCALE);
            pose.translate(0.0F, LIFT, 0.0F);
            WingGeoRenderer renderer = new WingGeoRenderer(buffers);
            renderer.render(model, null, partial, type, pose, buffers, vc,
                    0xF000F0, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, alpha);
        } finally {
            pose.popPose();
        }
        buffers.endBatch(type);
    }

    /**
     * 一对翼：根骨缩放 + 四根翼骨显隐/折叠；{@code progress >= 1} 后改用 wing_flap 的摆动。
     */
    private static void pair(AnimatedGeoModel model, String rootName, String suffix, float scale,
                             float progress, float flap) {
        AnimatedGeoBone root = model.bones().get(rootName);
        if (root != null) {
            root.setHidden(false, false);
            root.setScale(scale, scale, scale);
        }
        if (progress <= 0.001F) {
            visible(model, rootName, false);
            visible(model, "ysmGlowrightwing" + suffix, false);
            visible(model, "ysmGlowwingro" + suffix, false);
            visible(model, "ysmGlowleftwing" + suffix, false);
            visible(model, "ysmGlowwingro2" + suffix, false);
            return;
        }
        visible(model, "ysmGlowrightwing" + suffix, true);
        visible(model, "ysmGlowwingro" + suffix, true);
        visible(model, "ysmGlowleftwing" + suffix, true);
        visible(model, "ysmGlowwingro2" + suffix, true);
        if (progress < 1.0F) {
            fold(model, "ysmGlowrightwing" + suffix, -1, ROOT_UNFOLD, progress);
            fold(model, "ysmGlowwingro" + suffix, -1, OUTER_UNFOLD, progress);
            fold(model, "ysmGlowleftwing" + suffix, 1, ROOT_UNFOLD, progress);
            fold(model, "ysmGlowwingro2" + suffix, 1, OUTER_UNFOLD, progress);
            return;
        }
        flap(model, "ysmGlowrightwing" + suffix, 1, 15.0F * rootPulse(flap));
        flap(model, "ysmGlowwingro" + suffix, 1, 65.0F * outerPulse(flap));
        flap(model, "ysmGlowleftwing" + suffix, -1, 15.0F * rootPulse(flap));
        flap(model, "ysmGlowwingro2" + suffix, -1, 65.0F * outerPulse(flap));
    }

    private static void visible(AnimatedGeoModel model, String name, boolean visible) {
        AnimatedGeoBone bone = model.bones().get(name);
        if (bone == null) {
            return;
        }
        bone.setHidden(!visible, !visible);
        float s = visible ? 1.0F : 0.0F;
        bone.setScale(s, s, s);
    }

    /** 照搬 AngelAnimatable.foldWing：绕 Y 轴把一侧翼折到背后，展开进度 0→1。 */
    private static void fold(AnimatedGeoModel model, String name, int side,
                             float degrees, float progress) {
        AnimatedGeoBone bone = model.bones().get(name);
        if (bone == null) {
            return;
        }
        float fold = (float) Math.toRadians(degrees) * (1.0F - progress) * side;
        bone.setRotationY(bone.getRotationY() + fold);
    }

    private static void flap(AnimatedGeoModel model, String name, int side, float degrees) {
        AnimatedGeoBone bone = model.bones().get(name);
        if (bone != null) {
            bone.setRotationY(bone.getRotationY() + (float) Math.toRadians(degrees) * side);
        }
    }

    /** wing_flap 的根翼关键帧：0 → 0.25 升到 1，保持到 0.5，再落回 0。 */
    private static float rootPulse(float f) {
        if (f < 0.25F) {
            return ease(f / 0.25F);
        }
        if (f < 0.5F) {
            return 1.0F;
        }
        if (f < 0.75F) {
            return 1.0F - ease((f - 0.5F) / 0.25F);
        }
        return 0.0F;
    }

    /** wing_flap 的外翼关键帧：0 → 0.5 升到 1，再落回 0。 */
    private static float outerPulse(float f) {
        return f < 0.5F ? ease(f / 0.5F) : 1.0F - ease((f - 0.5F) / 0.5F);
    }

    /** 玩家朝向的单位向量是 (-sin, cos)，背后就是 (sin, -cos)。 */
    private static float backX(float yaw) {
        return (float) Math.sin(Math.toRadians(yaw)) * BACK;
    }

    private static float backZ(float yaw) {
        return -(float) Math.cos(Math.toRadians(yaw)) * BACK;
    }

    private static float clamp(float v) {
        return Math.max(0.0F, Math.min(1.0F, v));
    }

    private static float ease(float v) {
        float t = clamp(v);
        return t * t * (3.0F - 2.0F * t);
    }

    /** IGeoRenderer 只用到缓冲源与贴图；顶点光照固定满亮，夜里也看得见白翼。 */
    private static final class WingGeoRenderer implements IGeoRenderer<EntityBulletAngel> {
        private final MultiBufferSource buffers;

        private WingGeoRenderer(MultiBufferSource buffers) {
            this.buffers = buffers;
        }

        @Override
        public MultiBufferSource getCurrentRTB() {
            return this.buffers;
        }

        @Override
        public ResourceLocation getTextureLocation(EntityBulletAngel entity) {
            return AngelGeoAssets.TEXTURE;
        }
    }
}
