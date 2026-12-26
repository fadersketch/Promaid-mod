package com.maidsmart.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;

/** R2059：专武弓蓄力幽蓝白光叠加层（加色混合，覆盖在弓模型本体上）。 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AngelBowGlowLayer extends RenderStateShard {
    private AngelBowGlowLayer() { super("angel_bow_glow", () -> {}, () -> {}); }

    private static ShaderInstance shader;
    private static final VertexFormat FORMAT = DefaultVertexFormat.f_85812_;
    private static final TransparencyStateShard ADDITIVE =
            new TransparencyStateShard("angel_bow_glow_add", () -> {
                RenderSystem.enableBlend();
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE);
            }, () -> {
                RenderSystem.disableBlend();
                RenderSystem.defaultBlendFunc();
            });

    private static final RenderType LAYER = RenderType.m_173215_("angel_bow_glow", FORMAT,
            VertexFormat.Mode.QUADS, 262144, false, false,
            RenderType.CompositeState.m_110628_()
                    .m_173290_(new TextureStateShard(TextureAtlas.f_118259_, false, false))
                    .m_173292_(new ShaderStateShard(() -> shader))
                    .m_110685_(ADDITIVE)
                    .m_110661_(f_110110_)
                    .m_110671_(new LightmapStateShard(false))
                    .m_110677_(new OverlayStateShard(false))
                    .m_110687_(f_110115_)
                    .m_110691_(false));

    /** R2065：光影 mod 在场/着色器未就绪时的原版全亮半透明回退层（不再返回 null 让整层消失）。 */
    private static final RenderType FALLBACK =
            RenderType.m_234338_(TextureAtlas.f_118259_);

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
