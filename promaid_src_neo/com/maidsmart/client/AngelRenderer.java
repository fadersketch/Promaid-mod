package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeoReplacedEntityRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.util.RenderUtils;
import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * R1315：枪弹天使的正式渲染器。
 *
 * <p>直接套 女仆框架 的 {@link 渲染基类}（只要求实现 {@code getAnimatableEntity}）。
 * R1319 起按 旧模型 的体型收小：宽高缩放 0.83（模型 53.6 单位 vs 旧模型 44.4 单位），
 * 阴影半径 0.6；不挂女仆护甲层与鞘翅层。
 */
public final class AngelRenderer extends GeoReplacedEntityRenderer<EntityBulletAngel, AngelAnimatable> {
    /** R1706：头顶光环的骨名——3→4 复活时单独走半透明缓冲，见 {@link #renderHaloFade} */
    private static final String HALO_BONE = "TestHalo";

    private final AngelGeoBridge heldItems;
    // ------------------------------------------------------------------ R1938 body facing while firing
    private static final java.util.Map<Integer, double[]> BODY_AIM = new java.util.concurrent.ConcurrentHashMap<>();

    private static float aimBodyYaw(EntityBulletAngel angel, float fallback) {
        if (!com.maidsmart.angel.AngelFrostwing.isFiring(angel)) {
            BODY_AIM.remove(angel.getId());
            return fallback;
        }
        net.minecraft.world.phys.Vec3 target =
                com.maidsmart.angel.AngelStateNetworking.gunAimTargetOf(angel.getId());
        if (target == null) {
            target = com.maidsmart.angel.AngelStateNetworking.shotAimTargetOf(angel.getId());
        }
        if (target == null) {
            BODY_AIM.remove(angel.getId());
            return fallback;
        }
        double dx = target.x - angel.getX();
        double dz = target.z - angel.getZ();
        if (dx * dx + dz * dz < 1.0E-4D) {
            return fallback;
        }
        float want = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        long now = System.nanoTime();
        double[] st = BODY_AIM.get(angel.getId());
        if (st == null) {
            BODY_AIM.put(angel.getId(), new double[] {want, now});
            return want;
        }
        double dt = Math.min(0.10D, Math.max(0.0D, (now - (long) st[1]) / 1.0E9D));
        double k = 1.0D - Math.exp(-dt * 18.0D);
        double diff = want - st[0];
        while (diff >= 180.0D) {
            diff -= 360.0D;
        }
        while (diff < -180.0D) {
            diff += 360.0D;
        }
        float out = (float) (st[0] + diff * k);
        st[0] = out;
        st[1] = now;
        if (BODY_AIM.size() > 128) {
            BODY_AIM.clear();
            BODY_AIM.put(angel.getId(), st);
        }
        return out;
    }

    @Override
    protected void setupRotations(EntityBulletAngel entity, PoseStack poseStack,
                                  float ageInTicks, float rotationYaw, float partialTicks, float scale) {
        rotationYaw = aimBodyYaw(entity, rotationYaw);
        super.setupRotations(entity, poseStack, ageInTicks, rotationYaw, partialTicks, scale);
    }

    public AngelRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.shadowRadius = 0.6F;
        this.widthScale = 0.70F;
        this.heightScale = 0.70F;
        this.heldItems = new AngelGeoBridge(this, context);
        // R1359：激流三叉戟的旋转圈（原版 SpinAttackEffectLayer 的复刻）也挂到天使渲染器上。
        // 之前只挂在女仆渲染器，天使走的是自己的 渲染基类，所以第 2 段
        // 转起来时没有外围那圈白色斜纹。
        this.heldItems.addGeoLayerRenderer(new LayerMaidSpinAttackGecko(this.heldItems));
        // R1504：身侧浮游炮改用服务端生成的真实物品展示实体，客户端不再画贴图环。
    }

    @Override
    public AngelAnimatable getAnimatableEntity(EntityBulletAngel entity) {
        return AngelAnimatable.of(entity);
    }

    @Override
    public ResourceLocation getTextureLocation(EntityBulletAngel entity) {
        return AngelGeoAssets.TEXTURE;
    }

    /**
     * R1706：只有「3 段被打死 → 4 段复活」这一段里，{@code TestHalo} 的 alpha 从 0 涨到 1。
     * <p>整只模型走的是 {@code entityCutoutNoCull}（alpha 只有 0/1），顶点 alpha 直接被丢掉，
     * 所以这一根骨改走 {@code entityTranslucent} 的独立缓冲：同一个 PoseStack、同一张贴图，
     * 只把 alpha 换成动画侧算好的值。alpha 回到 1 之后仍然交回原路径，外观与常驻光环一致。
     * <p>这里拦在 {@code renderRecursively} 而不是 {@code renderCubesOfBone}：装了 Sodium /
     * Embeddium 时框架会把后者整个短路到它自己的渲染器，光环就会又变成突然出现。
     */
    @Override
    public void renderRecursively(AnimatedGeoBone bone, PoseStack poseStack, VertexConsumer buffer,
                                  int packedLight, int packedOverlay,
                                  float red, float green, float blue, float alpha) {
        if (HALO_BONE.equals(bone.getName()) && this.currentAnimatable instanceof AngelAnimatable angel
                && angel.haloAlpha() < 0.999F) {
            this.renderHaloFade(bone, poseStack, buffer, packedLight, packedOverlay,
                    red, green, blue, alpha, angel.haloAlpha());
            return;
        }
        super.renderRecursively(bone, poseStack, buffer, packedLight, packedOverlay,
                red, green, blue, alpha);
    }

    /** R1706：把光环那一块方块画进半透明缓冲；alpha 太低时整根跳过，省一次空 batch。 */
    private void renderHaloFade(AnimatedGeoBone bone, PoseStack poseStack, VertexConsumer buffer,
                                int packedLight, int packedOverlay,
                                float red, float green, float blue, float alpha, float glow) {
        if (glow <= 0.02F || bone.isHidden() || bone.cubesAreHidden()) {
            return;
        }
        poseStack.pushPose();
        RenderUtils.prepMatrixForBone(poseStack, bone);
        // R1711：光环走自己那条缓冲源。1.21 的 BufferSource 只有一个共享缓冲在写，
        // 模型（entityCutoutNoCull）还在累积时再向同一个源要 entityTranslucent，
        // 会把模型那一批直接 endBatch 掉，后续骨头的顶点写入就是 Not building! 崩溃。
        VertexConsumer fade = haloSource().getBuffer(
                RenderType.entityTranslucent(AngelGeoAssets.TEXTURE));
        super.renderCubesOfBone(bone, poseStack, fade, packedLight, packedOverlay,
                red, green, blue, glow);
        // 这一颗方块画完就刷掉——光环只有一块，没必要留到帧尾，也不会跨帧堆积
        haloSource().endBatch(RenderType.entityTranslucent(AngelGeoAssets.TEXTURE));
        this.renderChildBones(bone, poseStack, buffer, packedLight, packedOverlay,
                red, green, blue, alpha);
        poseStack.popPose();
    }

    /** R1711：光环淡入专用的缓冲源（静态复用，每次画完立即 endBatch）。 */
    private static MultiBufferSource.BufferSource haloSource;

    private static MultiBufferSource.BufferSource haloSource() {
        if (haloSource == null) {
            haloSource = MultiBufferSource.immediate(
                    new com.mojang.blaze3d.vertex.ByteBufferBuilder(1536));
        }
        return haloSource;
    }

    /** R1672：幻化风灵的渲染器——同一套 bedrock 基类，模型整体偏大所以缩到 0.55。 */
    public static final class SpiritRenderer extends GeoReplacedEntityRenderer<
            com.maidsmart.angel.AngelRegistry.WindSpirit,
            com.maidsmart.client.AngelAnimatable.SpiritAnimatable> {
        public SpiritRenderer(EntityRendererProvider.Context context) {
            super(context);
            this.shadowRadius = 0.35F;
            this.widthScale = 0.55F;
            this.heightScale = 0.55F;
        }

        @Override
        public com.maidsmart.client.AngelAnimatable.SpiritAnimatable getAnimatableEntity(
                com.maidsmart.angel.AngelRegistry.WindSpirit entity) {
            return com.maidsmart.client.AngelAnimatable.SpiritAnimatable.of(entity);
        }

        /** R1693 半透明；R1695 改成自发光 translucent——不依赖世界光照，夜里皮肤本身是亮的。 */
        @Override
        public net.minecraft.client.renderer.RenderType getRenderType(
                com.maidsmart.angel.AngelRegistry.WindSpirit animatable, float partialTick,
                com.mojang.blaze3d.vertex.PoseStack poseStack,
                net.minecraft.client.renderer.MultiBufferSource bufferSource,
                com.mojang.blaze3d.vertex.VertexConsumer buffer, int packedLight,
                net.minecraft.resources.ResourceLocation texture) {
            return net.minecraft.client.renderer.RenderType.entityTranslucentEmissive(texture);
        }

        @Override
        public com.github.tartaricacid.touhoulittlemaid.geckolib3.core.util.Color getRenderColor(
                com.maidsmart.angel.AngelRegistry.WindSpirit animatable, float partialTick,
                com.mojang.blaze3d.vertex.PoseStack poseStack,
                net.minecraft.client.renderer.MultiBufferSource bufferSource,
                com.mojang.blaze3d.vertex.VertexConsumer buffer, int packedLight) {
            // R1695：alpha 0.55→0.8——半透明保留，但夜里不再被夜色压暗。
            // R1715：沉睡期按存活进度渐隐（出生 1.0 → 换轮那一刻 0），苏醒后回到 0.95 常亮。
            float alpha = animatable.spiritRenderAlpha(partialTick);
            return com.github.tartaricacid.touhoulittlemaid.geckolib3.core.util.Color
                    .ofRGBA(1.0F, 1.0F, 1.0F, alpha);
        }

        @Override
        public ResourceLocation getTextureLocation(
                com.maidsmart.angel.AngelRegistry.WindSpirit entity) {
            return AngelGeoAssets.SPIRIT_TEXTURE;
        }
    }
}
