package com.maidsmart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * R1424：第 4 段 BGM 的**歌词 arc**——画在屏幕下方、和 hatmod 歌词同一基线（底部往上 194 像素）。
 *
 * <p>表在 {@link AngelArcLyrics}（原曲 QRC − 头部偏置）。三行同框：上一句往上飘并淡出、
 * 下一句从下面浮上来、当前句亮白金；正文没进（或唱完收尾）就退回曲名条。
 * BGM 停了整条收，无淡入淡出。逐字扫色由 {@link AngelArcLyrics#cue(int)} 驱动。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AngelArcHud {

    private static final String TITLE = "♪ シスターに懺悔を（棍圣／FANK_CA_ remix）";
    /** R1433：已唱字改成亮暖白，外加一层金色辉光，远处也更醒目。 */
    private static final int TEXT = 0xFFFFF7D6;
    private static final int GLOW = 0xAAFFC21E;
    private static final int DIM_PREV = 0xC2C8D6;
    private static final int DIM_NEXT = 0xC2C8D6;
    /** 一句歌词的显示窗口尾巴：唱完再留 1 秒就收 */
    private static final int LINE_TAIL = 20;
    /** 换行滑动的时长（刻） */
    private static final int LINE_TRANSITION = 6;
    /** R1794：音频起播延迟补偿（刻）——字幕等声音约 0.2 秒，避免 arc 比歌快。 */
    private static final float ARC_START_LATENCY_TICKS = 4.0F;
    private static final int LINE_HEIGHT = 12;
    /** R1802：和 hatmod 歌词同一基线：屏幕底部往上 194 像素。 */
    private static final int LINE_BOTTOM_OFFSET = 194;

    private AngelArcHud() {
    }

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGH)
    public static void onRenderGui(RenderGuiLayerEvent.Post event) {
        if (!VanillaGuiLayers.SAVING_INDICATOR.equals(event.getName())
                || !AngelBgm.isPlaying()) {
            return;
        }
        GuiGraphics graphics = event.getGuiGraphics();
        Font font = Minecraft.getInstance().font;
        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int lineY = Minecraft.getInstance().getWindow().getGuiScaledHeight() - LINE_BOTTOM_OFFSET;
        float age = AngelBgm.playTicks()
                + event.getPartialTick().getGameTimeDeltaPartialTick(true)
                - ARC_START_LATENCY_TICKS;
        int index = AngelArcLyrics.currentIndex((int) age);
        if (index < 0) {
            drawTitle(font, graphics, lineY);
            return;
        }
        int start = AngelArcLyrics.tickAt(index);
        int end = AngelArcLyrics.endTick(index);
        if (age > end + LINE_TAIL) {
            // 本段唱完、下一句还没进：退回曲名条
            drawTitle(font, graphics, lineY);
            return;
        }
        float slide = Math.min(1.0F, Math.max(0.0F, (age - start) / (float) LINE_TRANSITION));
        String current = AngelArcLyrics.textAt(index);
        String prev = index > 0 ? AngelArcLyrics.textAt(index - 1) : null;
        String next = index + 1 < AngelArcLyrics.count() ? AngelArcLyrics.textAt(index + 1) : null;
        int cx = screenW / 2;
        int prevY = lineY - Math.round(LINE_HEIGHT * slide);
        int nextY = lineY + Math.round(LINE_HEIGHT * (2.0F - slide));
        int rowY = lineY + Math.round(LINE_HEIGHT * (1.0F - slide));
        int w = font.width(current);
        int left = cx - w / 2;
        // R1802：不再铺黑底，和 hatmod 一样只靠字本身的阴影压背景。
        if (prev != null && 1.0F - slide > 0.02F) {
            graphics.drawString(font, prev, cx - font.width(prev) / 2, prevY,
                    alpha(0x30, 1.0F - slide) << 24 | DIM_PREV, true);
        }
        if (next != null) {
            graphics.drawString(font, next, cx - font.width(next) / 2, nextY,
                    alpha(0x30, slide) << 24 | DIM_NEXT, true);
        }
        // R1427：arc 逐字填充——按逐字时长算出当前字填了几成，用剪裁框切出连续扫色
        graphics.drawString(font, current, left, rowY,
                alpha(0x9A, slide) << 24 | DIM_PREV, true);
        float sung = sungProgress(current, AngelArcLyrics.cue(index),
                AngelArcLyrics.tickAt(index), age);
        if (sung > 0.0F) {
            drawLit(font, graphics, current, left, rowY, sung);
        }
    }

    /** arc 扫色：按逐字时刻算出「唱到第几个字」，当前字给 0~1 的填充比例。 */
    private static float sungProgress(String text, int[] cue, int lineStart, float age) {
        int count = Math.min(text.length(), cue.length);
        float sung = 0.0F;
        for (int c = 0; c < count; c++) {
            float start = lineStart + (cue[c] >>> 8) - AngelArcLyrics.CUE_BIAS;
            float dur = Math.max(1, cue[c] & 0xFF);
            if (age < start) {
                break;
            }
            float fill = Math.min(1.0F, (age - start) / dur);
            sung = c + fill;
            if (fill < 1.0F) {
                break;
            }
        }
        return sung;
    }

    /** 把亮色字画到「第 sung 个字填了一半」的位置：剪裁框按字宽切出逐帧填充。 */
    private static void drawLit(Font font, GuiGraphics graphics, String text,
                                int left, int rowY, float sung) {
        int full = (int) sung;
        float frac = sung - full;
        int litWidth = font.width(text.substring(0, full));
        if (frac > 0.0F && full < text.length()) {
            int nextWidth = font.width(text.substring(0, full + 1));
            litWidth += Math.round((nextWidth - litWidth) * frac);
        }
        if (litWidth <= 0) {
            return;
        }
        // 剪裁框左右各放 1 像素，避免逐字边缘被切
        graphics.enableScissor(left - 1, rowY - 3, left + litWidth + 2, rowY + 11);
        graphics.drawString(font, text, left + 1, rowY + 1, GLOW, false);
        graphics.drawString(font, text, left, rowY, TEXT, true);
        graphics.disableScissor();
    }

    private static void drawTitle(Font font, GuiGraphics graphics, int lineY) {
        int width = font.width(TITLE);
        int x = (Minecraft.getInstance().getWindow().getGuiScaledWidth() - width) / 2;
        graphics.drawString(font, TITLE, x, lineY, TEXT, true);
    }

    private static int alpha(int base, float factor) {
        return (int) (base * Math.max(0.0F, Math.min(1.0F, factor)));
    }
}
