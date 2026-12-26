package com.maidsmart.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** One pass for pearl surfaces and additive light. No framebuffer capture or depth writes. */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AngelHymnLayer extends RenderStateShard {
    private AngelHymnLayer() { super("angel_hymn", () -> {}, () -> {}); }

    private static ShaderInstance shader;
    private static final VertexFormat FORMAT = DefaultVertexFormat.POSITION_TEX_COLOR;
    private static final TransparencyStateShard PREMULT = new TransparencyStateShard("angel_light", () -> {
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
    }, () -> {
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
    });

    private static final RenderType LAYER = RenderType.create("angel_hymn", FORMAT,
            VertexFormat.Mode.QUADS, 262144, false, false,
            RenderType.CompositeState.builder()
                    .setShaderState(new ShaderStateShard(() -> shader))
                    .setTransparencyState(PREMULT)
                    .setCullState(NO_CULL)
                    .setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false));

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) {
        shader = null;
        try {
            // R2024：使用原版 1.21.1 的 String 构造签名，避免引用 NeoForge 补丁专属重载。
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    "maid_smart:angel_hymn", FORMAT),
                    loaded -> shader = loaded);
        } catch (java.io.IOException | RuntimeException ex) {
            com.maidsmart.diag.Diag.swallow("AngelHymnLayer.register: vertex fallback", ex);
        }
    }

    /**
     * R2031：光影模组在场时强制走核心 RenderType + 图集精灵回退路径。
     * <p>R2025 的 pearl 自定义核心 shader 在 Iris / Oculus 光影包下会被管线替换掉，
     * 导致法术与霜翼特效整体看不见；回退到 R1928 已验证可用的 debugQuads/图集通路。
     */
    static boolean ready() {
        return shader != null
                && !com.maidsmart.compat.SodiumIrisGuard.shaderPackLoaded();
    }

    static RenderType type() {
        return ready() ? LAYER : RenderType.debugQuads();
    }
}
