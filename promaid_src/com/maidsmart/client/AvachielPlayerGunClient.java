package com.maidsmart.client;

import com.maidsmart.angel.AvachielPlayerGun;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/**
 * R2078：玩家手持阿瓦契尔的客户端渲染桥。
 *
 * <p>TaCZ 的 Bedrock 模型在 {@code BedrockModel.render} 里绘制枪身方块；这里在
 * 渲染 avachiel:avachiel 时用 Promaid 原版 {@code frostwing_mesh.bin} 替换枪身，
 * 仍沿用 TaCZ 计算好的第一人称 / 第三人称 / 地面姿态与动画。普通方块由
 * {@code BedrockPart.compile} 的混入在本轮渲染期间抑制，手部等功能节点照常绘制。
 * 网格在 {@code BedrockPart.translateAndRotateAndScale("gun_pos")} 返回时绘制，
 * 直接复用 TaCZ 的骨骼矩阵，不再反射第三方模型节点。第一人称同时采样枪口锚点，
 * 供玩家开火特效跟随枪身。
 */
@OnlyIn(Dist.CLIENT)
public final class AvachielPlayerGunClient {
    private static final String GUN_MODEL_CLASS =
            "com.tacz.guns.client.model.BedrockGunModel";

    private static final ThreadLocal<Integer> MODEL_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> MODEL_AVACHIEL = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> HIDE_CUBES = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<RenderCtx> CTX = new ThreadLocal<>();

    /**
     * 相对 gun_pos 节点的偏移（单位：方块）。
     *
     * <p>FWS1 原始网格的瞄具光轴在 raw (x=10.56, y=0)，后镜片平面在 raw z=-43；
     * TaCZ 的 scope_view 相对 gun_pos 为 (0, 10.69471, 15.1) JSON 单位，镜片在
     * scope_view 前方 6.9375 JSON 单位的眼距处。先绕 Z 轴 -90°（抵消 FWS1 网格
     * 自带的 +90° 横滚与 TaCZ 枪模局部空间的 180° Z 翻转），再平移使两者重合。
     */
    private static final float[] OFFSET = {0.0F, -0.529819375F, 0.96453125F};
    /** FWS1 网格在游戏内需绕 Z 轴转 -90° 才与 TaCZ 枪模姿态一致。 */
    private static final float YAW_FIX_DEGREES = -90.0F;
    /** R2091：玩家手持比例放大；原网格在玩家视角偏小。 */
    private static final float MESH_SCALE = 1.25F;
    /** R2091：TaCZ 开镜进度阈值；达到后隐藏霜翼枪身并交还 TaCZ 瞄具/镜片渲染。 */
    private static final float SCOPE_SWITCH_PROGRESS = 0.05F;
    private static volatile float AIMING_PROGRESS;

    private AvachielPlayerGunClient() {
    }

    private static final class RenderCtx {
        final ItemDisplayContext context;
        final int light;
        final int overlay;
        final float red;
        final float green;
        final float blue;
        final float alpha;
        MultiBufferSource buffers;

        RenderCtx(ItemDisplayContext context, int light, int overlay,
                  float red, float green, float blue, float alpha,
                  MultiBufferSource buffers) {
            this.context = context;
            this.light = light;
            this.overlay = overlay;
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.alpha = alpha;
            this.buffers = buffers;
        }
    }

    /** BedrockGunModel.render 进入时记录当前枪械是否为 avachiel:avachiel。 */
    public static void enterGunModel(ItemStack stack) {
        try {
            int depth = MODEL_DEPTH.get();
            if (depth == 0) {
                MODEL_AVACHIEL.set(AvachielPlayerGun.isAvachiel(stack));
            }
            MODEL_DEPTH.set(depth + 1);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.enterGunModel", t);
        }
    }

    /** BedrockGunModel.render 返回时清理线程内状态。 */
    public static void exitGunModel() {
        try {
            int depth = MODEL_DEPTH.get();
            if (depth <= 1) {
                MODEL_DEPTH.set(0);
                MODEL_AVACHIEL.set(false);
                DEPTH.set(0);
                HIDE_CUBES.set(false);
                CTX.remove();
            } else {
                MODEL_DEPTH.set(depth - 1);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.exitGunModel", t);
        }
    }

    public static boolean isRenderingAvachielGun() {
        return MODEL_DEPTH.get() > 0 && Boolean.TRUE.equals(MODEL_AVACHIEL.get());
    }

    /** 只接管 BedrockGunModel；配件模型 BedrockAttachmentModel 继承同一 render，必须排除。 */
    public static boolean isGunModel(Object model) {
        return model != null && GUN_MODEL_CLASS.equals(model.getClass().getName());
    }

    public static boolean hideVanillaGunCubes() {
        return Boolean.TRUE.equals(HIDE_CUBES.get());
    }

    /** R2091：由 TaCZ LocalPlayerAim 混入写入本地玩家开镜进度（0~1）。 */
    public static void setAimingProgress(float progress) {
        try {
            if (Float.isFinite(progress)) {
                AIMING_PROGRESS = Math.max(0.0F, Math.min(1.0F, progress));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.setAimingProgress", t);
        }
    }

    /** R2091：第一人称开镜时让出霜翼枪身，恢复 TaCZ 正常的瞄具/镜片界面。 */
    public static boolean isScoping(ItemDisplayContext ctx) {
        return isRenderingAvachielGun() && isFirstPerson(ctx)
                && AIMING_PROGRESS > SCOPE_SWITCH_PROGRESS;
    }

    /** R2091：本地玩家正手持阿瓦契尔并处于瞄准状态时，补上与天使一致的枪口蓄能特效。 */
    public static boolean isLocalPlayerAimingAvachiel() {
        try {
            Minecraft mc = Minecraft.m_91087_();
            if (mc == null || mc.f_91074_ == null) {
                return false;
            }
            LocalPlayer player = mc.f_91074_;
            return AIMING_PROGRESS > 0.35F && AvachielPlayerGun.isAvachiel(player.m_21205_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.isLocalPlayerAiming", t);
            return false;
        }
    }

    /** BedrockModel.render 进入时调用（由 AvachielTaczRenderMixin 过滤枪模型）。 */
    public static void beginGunRender(Object model, ItemDisplayContext ctx, int light, int overlay,
                                      float red, float green, float blue, float alpha,
                                      MultiBufferSource buffers) {
        try {
            if (!isRenderingAvachielGun() || !isGunModel(model)) {
                return;
            }
            int depth = DEPTH.get();
            if (depth == 0) {
                CTX.set(new RenderCtx(ctx, light, overlay, red, green, blue, alpha, buffers));
                // 网格/贴图加载失败时保留 TaCZ 方块模型作回退，避免整把枪隐形。
                HIDE_CUBES.set(AngelFrostwingRenderer.isReady());
            } else {
                RenderCtx c = CTX.get();
                if (c != null && c.buffers == null && buffers != null) {
                    c.buffers = buffers;
                }
            }
            DEPTH.set(depth + 1);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.beginGunRender", t);
        }
    }

    /** BedrockModel.render 返回时调用。 */
    public static void endGunRender(Object model) {
        try {
            if (!isGunModel(model)) {
                return;
            }
            int depth = DEPTH.get();
            if (depth <= 1) {
                DEPTH.set(0);
                CTX.remove();
                HIDE_CUBES.set(false);
            } else {
                DEPTH.set(depth - 1);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.endGunRender", t);
        }
    }

    /** BedrockPart.translateAndRotateAndScale 返回时调用：在 gun_pos 当前矩阵绘制 Promaid 网格。 */
    public static void drawGunBody(PoseStack poseStack) {
        try {
            if (!Boolean.TRUE.equals(HIDE_CUBES.get()) || poseStack == null) {
                return;
            }
            RenderCtx c = CTX.get();
            if (c == null) {
                return;
            }
            poseStack.m_85836_();
            try {
                poseStack.m_252880_(OFFSET[0], OFFSET[1], OFFSET[2]);
                poseStack.m_252781_(new Quaternionf()
                        .rotationZ((float) Math.toRadians(YAW_FIX_DEGREES)));
                poseStack.m_85841_(MESH_SCALE, MESH_SCALE, MESH_SCALE);
                Minecraft mc = Minecraft.m_91087_();
                LocalPlayer player = mc.f_91074_;
                if (isFirstPerson(c.context) && player != null) {
                    AngelFrostwingFxClient.captureGunAnchor(player.m_19879_(), poseStack,
                            player.m_20185_(), player.m_20186_(), player.m_20189_());
                }
                if (isScoping(c.context)) {
                    // 开镜：TaCZ 正常渲染自带瞄具镜片/遮罩，本类不再画霜翼网格挡住镜内视野。
                    return;
                }
                MultiBufferSource source = c.buffers;
                if (source == null) {
                    source = mc.m_91269_().m_110104_();
                }
                boolean drawn = AngelFrostwingRenderer.renderStatic(poseStack, source,
                        c.light, c.overlay, c.red, c.green, c.blue, c.alpha);
                if (!drawn) {
                    HIDE_CUBES.set(false);
                    return;
                }
                if (source instanceof MultiBufferSource.BufferSource bufferSource) {
                    bufferSource.m_109912_(RenderType.m_110473_(AngelFrostwingRenderer.TEXTURE));
                }
            } finally {
                poseStack.m_85849_();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPlayerGunClient.drawGunBody", t);
        }
    }

    private static boolean isFirstPerson(ItemDisplayContext ctx) {
        return ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
    }
}
