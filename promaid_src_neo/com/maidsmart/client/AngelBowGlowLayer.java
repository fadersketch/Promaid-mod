package com.maidsmart.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** R2059：专武弓蓄力幽蓝白光叠加层（加色混合，覆盖在弓模型本体上）。 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AngelBowGlowLayer extends RenderStateShard {
    private AngelBowGlowLayer() { super("angel_bow_glow", () -> {}, () -> {}); }

    private static ShaderInstance shader;
    private static final VertexFormat FORMAT = DefaultVertexFormat.NEW_ENTITY;
    private static final TransparencyStateShard ADDITIVE =
            new TransparencyStateShard("angel_bow_glow_add", () -> {
                RenderSystem.enableBlend();
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE);
            }, () -> {
                RenderSystem.disableBlend();
                RenderSystem.defaultBlendFunc();
            });

    private static final RenderType LAYER = RenderType.create("angel_bow_glow", FORMAT,
            VertexFormat.Mode.QUADS, 262144, false, false,
            RenderType.CompositeState.builder()
                    .setTextureState(new TextureStateShard(TextureAtlas.LOCATION_BLOCKS, false, false))
                    .setShaderState(new ShaderStateShard(() -> shader))
                    .setTransparencyState(ADDITIVE)
                    .setCullState(NO_CULL)
                    .setLightmapState(NO_LIGHTMAP)
                    .setOverlayState(NO_OVERLAY)
                    .setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false));

    /** R2065：光影 mod 在场/着色器未就绪时的原版全亮半透明回退层（不再返回 null 让整层消失）。 */
    private static final RenderType FALLBACK =
            RenderType.entityTranslucentEmissive(TextureAtlas.LOCATION_BLOCKS);

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) {
        shader = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    "maid_smart:angel_bow_glow", FORMAT),
                    loaded -> shader = loaded);
        } catch (java.io.IOException | RuntimeException ex) {
            com.maidsmart.diag.Diag.swallow("AngelBowGlowLayer.register", ex);
        }
    }

    static RenderType type() {
        if (shader == null || com.maidsmart.compat.SodiumIrisGuard.shaderPackLoaded()) {
            return FALLBACK;
        }
        return LAYER;
    }
}
