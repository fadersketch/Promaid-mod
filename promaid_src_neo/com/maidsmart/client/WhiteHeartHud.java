package com.maidsmart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * R1879：切磋白心的客户端 HUD（NeoForge 镜像）。
 *
 * <p>白心不是原版 absorption，原版 HUD 不会画它；这里按原版血条的槽位排布，把白心画在
 * 红心/黄心之后的槽位——没有金苹果吸收时，看起来就和「黄心变白」一样。金苹果/其它模组的
 * 吸收心仍是原版黄色，只有切磋补给的白心用这张自定义白色贴图。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT)
public final class WhiteHeartHud {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            "maid_smart", "textures/gui/white_hearts.png");
    /** 贴图布局：满心 0、半心 9、空心 18，均为 9×9。 */
    private static final int TEX_W = 27;
    private static final int TEX_H = 9;
    private static final int HEART = 9;
    private static final int STEP_X = 8;

    private static float amount;

    private WhiteHeartHud() {
    }

    /** 服务端推来的最新白心点数（1 颗心 = 2 点）。 */
    public static void set(float value) {
        amount = Math.max(0.0F, value);
    }

    @SubscribeEvent
    public static void onLoggingOut(
            net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        amount = 0.0F;
    }

    @SubscribeEvent
    public static void onRender(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        if (amount <= 0.0F) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) {
            return;
        }
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        GuiGraphics gg = event.getGuiGraphics();

        int healthHalf = (int) Math.ceil(mc.player.getMaxHealth() / 2.0F);
        int absorbHalf = (int) Math.ceil(mc.player.getAbsorptionAmount() / 2.0F);
        int baseTotal = healthHalf + absorbHalf;
        int baseRows = Math.max(1, (baseTotal + 9) / 10);
        int stepY = Math.max(10 - (baseRows - 2), 3);
        int baseX = width / 2 - 91;
        int baseY = height - 39 - (baseRows - 1) * stepY;

        int armor = mc.player.getArmorValue();
        int whiteHalf = (int) Math.ceil(amount / 2.0F);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        try {
            for (int heart = 0; heart < whiteHalf; heart++) {
                int slot = baseTotal + heart;
                int x = baseX + (slot % 10) * STEP_X;
                int row = slot / 10;
                int y = baseY - row * stepY;
                if (row >= baseRows && armor > 0) {
                    y -= 10; // 额外白心行让开护甲条
                }
                gg.blit(TEXTURE, x, y, 18.0F, 0.0F, HEART, HEART, TEX_W, TEX_H);
                float left = amount - heart * 2.0F;
                if (left >= 2.0F) {
                    gg.blit(TEXTURE, x, y, 0.0F, 0.0F, HEART, HEART, TEX_W, TEX_H);
                } else if (left > 0.0F) {
                    gg.blit(TEXTURE, x, y, 9.0F, 0.0F, HEART, HEART, TEX_W, TEX_H);
                }
            }
        } finally {
            com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        }
    }
}
