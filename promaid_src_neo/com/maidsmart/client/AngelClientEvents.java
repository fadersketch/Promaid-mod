package com.maidsmart.client;

import com.maidsmart.angel.AngelRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * R1313：枪弹天使的客户端渲染器注册（MOD 总线，客户端专属）。
 * 独立成类是为了让服务端永不加载任何客户端类型。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AngelClientEvents {
    private AngelClientEvents() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AngelRegistry.BULLET_ANGEL.get(), AngelRenderer::new);
        // R1455：金色闪电（原版折线渲染 + 顶点染金；雷声由 Mixin 静音）
        event.registerEntityRenderer(AngelRegistry.GOLD_LIGHTNING.get(), AngelLightningRenderer::new);
        // R1672：幻化风灵（沉睡 / 苏醒 / 追击的 bedrock 模型）
        event.registerEntityRenderer(AngelRegistry.WIND_SPIRIT.get(),
                AngelRenderer.SpiritRenderer::new);
        // R2052：专武弓自定义箭矢（隐藏物品模型渲染）
        event.registerEntityRenderer(AngelRegistry.ANGEL_ARROW.get(),
                AngelArrowRenderer::new);
    }
}
