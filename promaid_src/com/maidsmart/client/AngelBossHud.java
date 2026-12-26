package com.maidsmart.client;

import java.util.List;

import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * 枪弹天使的专属血条（R1316 起，R1344 九段化，R1355 还原位置）。
 *
 * <p>底条与进度层都是 256×96 贴图：底条画 256×56，进度层取 (18,33) 起、220×5 的条带，
 * 段位刻度画在底条顶部留白处，段名与血量在条下。
 * <ul>
 *   <li>血量变化：条身自身平滑，**没有任何压暗/黑闪**；</li>
 *   <li>换段：整块 HUD 用透明度做一次淡出淡入（不是黑罩）；</li>
 *   <li>第 4 段起：血条两侧横伸出白色不透明的羽翼（程序化像素画）；</li>
 *   <li>复活期间不再显示「复活中」字样，只保留血条本身。</li>
 * </ul>
 */
public final class AngelBossHud {
    private static final ResourceLocation[] TEX_BASE = {
            barTexture(1), barTexture(2), barTexture(3), barTexture(4),
            barTexture(5), barTexture(6), barTexture(7)};
    private static final ResourceLocation TEX_LAYER =
            new ResourceLocation("maid_smart", "textures/gui/boss_bar/angel_layer.png");
    private static final int TEX_W = 256;
    private static final int TEX_H = 96;
    private static final int BAR_W = 256;
    private static final int BAR_H = 56;
    private static final int TRACK_X = 18;
    private static final int TRACK_Y = 33;
    private static final int TRACK_W = 220;
    private static final int TRACK_H = 5;
    /** 还原上一版的位置基准：与原版 boss 血条同高，往下一格起画（会被下面的叠加逻辑改写） */
    private static final int NAME_DY = 58;
    /** R1505：多只天使同时在场时纵向叠放间距（底图 56 + 名字/点位 ~18） */
    private static final int BAR_PITCH = 78;
    /** R1505：最多同屏的天使血条数 */
    private static final int MAX_BARS = 4;
    /** R1409：底图已整体褪成白银色；每段再叠一次淡色染色（金→白，段与段之间分得开） */
    private static final float[][] PHASE_TINTS = {
            {0.749F, 0.847F, 0.949F}, {0.663F, 0.831F, 0.941F}, {0.663F, 0.902F, 0.863F},
            {0.776F, 0.745F, 0.937F}, {0.847F, 0.682F, 0.918F}, {0.937F, 0.706F, 0.839F},
            {0.902F, 0.651F, 0.831F}, {0.875F, 0.784F, 0.961F}, {1.0F, 0.930F, 0.760F}};
    /** R1420：进度层的横向渐变（左端 → 右端）；终段是金黄 → 白。 */
    private static final float[][] GRAD_START = {
            {0.62F, 0.84F, 1.00F}, {0.45F, 0.86F, 0.98F}, {0.48F, 0.95F, 0.78F},
            {0.66F, 0.60F, 1.00F}, {0.92F, 0.48F, 0.98F}, {1.00F, 0.55F, 0.76F},
            {1.00F, 0.42F, 0.72F}, {0.86F, 0.72F, 1.00F}, {1.00F, 0.72F, 0.18F}};
    private static final float[][] GRAD_END = {
            {0.80F, 0.97F, 1.00F}, {0.72F, 1.00F, 0.96F}, {0.82F, 1.00F, 0.80F},
            {0.88F, 0.80F, 1.00F}, {1.00F, 0.76F, 1.00F}, {1.00F, 0.80F, 0.86F},
            {1.00F, 0.72F, 0.90F}, {1.00F, 0.94F, 1.00F}, {1.00F, 1.00F, 1.00F}};
    /** R1406：每段字体单独一套冷色，故意与血条的暖色底纹错开色相 */
    private static final int[] NAME_COLORS = {
            0xFF9DB8D9, 0xFF8FC9E8, 0xFFA9E6E0, 0xFFC3B8E8, 0xFFD0A8E0,
            0xFFE8A8C8, 0xFFE09AD0, 0xFFD8B8F0, 0xFFFFF3D0};
    private static final int HP_TEXT = 0xFFE6ECF5;
    private static final int LABEL_TEXT = 0xFF9FB0C8;
    private static final int PIP_OFF = 0xFF1B2740;
    /** R1409：段位点从金色改成近白（金色只剩它自己一处也嫌多） */
    private static final int PIP_ON = 0xFFF4F7FF;
    /** R1420：终段点回金黄，和血条的“金黄 → 白”收在同一个主色上 */
    private static final int PIP_FINAL = 0xFFFFD76A;
    private static final int WING_WHITE = 0xFFFFFFFF;
    private static final int WING_SOFT = 0xFFF1F5FF;
    private static final int WING_GOLD = 0xFFFFF3C8;
    private static final int WING_GOLD_SOFT = 0xFFFFD77E;
    private static final int WING_MAX = 208;
    private static final int PHASE_COUNT = 9;
    private static final double SHOW_RANGE_SQR = 72.0D * 72.0D;

    /** R1505：每只天使一份动画状态（换段呼吸 / 掉血残影），血条可多只同时显示 */
    private static final class HudState {
        int lastPhase = -1;
        long phaseAt = -10_000L;
        float lagFrac = 1.0F;
        long lastDrawAt;
        /** R1655：复活进度显示用——最近一次状态包的剩余刻与收到时刻 */
        int reviveTicks = -1;
        long reviveSyncAt;
        /** R1765：战斗冷却条用——最近一次状态包的剩余刻与收到时刻 */
        int restTicks = -1;
        long restSyncAt;
    }

    private static final java.util.Map<java.util.UUID, HudState> STATES = new java.util.HashMap<>();
    private static java.lang.reflect.Field bossEventsField;
    private static boolean bossEventsTried;
    private static boolean registered;
    /** R1899：只在未暂停时前进的渲染时钟——单机暂停时血条复活进度/呼吸/扫光一起停。 */
    private static long uiMillis;
    private static long uiMillisRealAt;

    /**
     * R1899：渲染用毫秒时钟。暂停（单机菜单/死亡界面）期间不累加真实时间，恢复后接着走，
     * 否则复活进度条会在暂停界面里自己涨满。
     */
    private static long nowMillis() {
        long real = System.currentTimeMillis();
        if (uiMillisRealAt == 0L) {
            uiMillisRealAt = real;
            uiMillis = real;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc == null || !mc.m_91104_()) {
            uiMillis += Math.max(0L, real - uiMillisRealAt);
        }
        uiMillisRealAt = real;
        return uiMillis;
    }

    private AngelBossHud() {
    }

    private static ResourceLocation barTexture(int phase) {
        return new ResourceLocation("maid_smart",
                "textures/gui/boss_bar/angel_base_" + phase + ".png");
    }

    public static void ensureRegistered() {
        if (!registered) {
            registered = true;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(AngelBossHud.class);
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOW)
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null || mc.f_91074_ == null || mc.f_91062_ == null) {
            return;
        }
        long now = nowMillis();
        // R1505：范围内所有开战中的天使都显示，按距离排；不再只挑最近的一只
        List<EntityBulletAngel> list = mc.f_91073_.m_45976_(EntityBulletAngel.class,
                mc.f_91074_.m_20191_().m_82400_(72.0D));
        List<EntityBulletAngel> shown = new java.util.ArrayList<>();
        for (EntityBulletAngel angel : list) {
            if (angel.getPhase().index() <= 0 || angel.isDying()) {
                continue;
            }
            if (angel.m_20275_(mc.f_91074_.m_20185_(), mc.f_91074_.m_20186_(),
                    mc.f_91074_.m_20189_()) > SHOW_RANGE_SQR) {
                continue;
            }
            shown.add(angel);
        }
        shown.sort(java.util.Comparator.comparingDouble(a ->
                a.m_20275_(mc.f_91074_.m_20185_(), mc.f_91074_.m_20186_(),
                        mc.f_91074_.m_20189_())));
        if (shown.size() > MAX_BARS) {
            shown.subList(MAX_BARS, shown.size()).clear();
        }
        STATES.keySet().removeIf(id -> shown.stream().noneMatch(a -> a.m_20148_().equals(id)));
        if (shown.isEmpty()) {
            // R1765：战斗冷却条——0 态静默期没有血条可画，也要把冷却画出来
            drawRestBarIfAny(event.getGuiGraphics(), mc.f_91062_,
                    event.getWindow().m_85445_(), mc, list, now);
            // R1773：安全区状态与血条列表无关，不能因为没 Boss 血条就整段不画
            drawZoneStatus(event.getGuiGraphics(), mc.f_91062_,
                    event.getWindow().m_85445_(), event.getWindow().m_85446_(), mc, now);
            return;
        }
        int baseY = vanillaBossBarBottom(mc);
        for (int i = 0; i < shown.size(); i++) {
            EntityBulletAngel angel = shown.get(i);
            HudState state = STATES.computeIfAbsent(angel.m_20148_(), id -> new HudState());
            draw(event.getGuiGraphics(), mc.f_91062_, event.getWindow().m_85445_(),
                    angel, state, baseY + i * BAR_PITCH, now);
        }
        drawRestBarIfAny(event.getGuiGraphics(), mc.f_91062_,
                event.getWindow().m_85445_(), mc, list, now);
        drawZoneStatus(event.getGuiGraphics(), mc.f_91062_,
                event.getWindow().m_85445_(), event.getWindow().m_85446_(), mc, now);
    }

    /** 让位原版 Boss 条——按原版 Boss 血量条的在场条数，把自绘条往下挪。 */
    private static int vanillaBossBarBottom(Minecraft mc) {
        try {
            if (!bossEventsTried) {
                bossEventsTried = true;
                bossEventsField = net.minecraft.client.gui.components.BossHealthOverlay.class
                        .getDeclaredField("f_93699_");
                bossEventsField.setAccessible(true);
            }
            if (bossEventsField != null && mc.f_91065_ != null) {
                Object map = bossEventsField.get(mc.f_91065_.m_93090_());
                int count = map instanceof java.util.Map<?, ?> m ? m.size() : 0;
                return 12 + 19 * count;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBossHud.vanillaOffset", ignored);
        }
        return 12;
    }

    private static void draw(GuiGraphics gg, Font font, int screenW, EntityBulletAngel angel,
                             HudState state, int originY, long now) {
        int phase = angel.getPhase().index();
        float max = angel.m_21233_();
        float health = angel.m_21223_();
        float frac = max <= 0.0F ? 0.0F : Math.max(0.0F, Math.min(1.0F, health / max));
        boolean reviving = angel.isReviving();
        // R1655：复活期间服务器已经把血写满，血条改按「复活剩余刻」从 0 涨到满
        float shownHealth = health;
        if (reviving) {
            frac = reviveFrac(angel, state, now);
            shownHealth = max * frac;
        } else {
            state.reviveTicks = -1;
        }
        int originX = (screenW - BAR_W) / 2;

        // 只有换段才做呼吸；血量变化一律平滑，不再压黑
        if (state.lastPhase != phase) {
            state.phaseAt = now;
        }
        state.lastPhase = phase;
        // R1420：掉血残影——比真实血量慢约半秒退下去，回血时立即跟上
        float dt = Math.max(0L, Math.min(250L, now - state.lastDrawAt)) / 1000.0F;
        state.lastDrawAt = now;
        if (state.lagFrac <= frac) {
            state.lagFrac = frac;
        } else {
            state.lagFrac = Math.max(frac, state.lagFrac - 0.45F * Math.max(dt, 0.016F));
        }
        float alpha = phaseAlpha(state, now);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            if (phase >= 4) {
                drawWings(gg, originX, originY, now, phase);
            }
            // R1409：底图 + 进度层整体按段位染色（转阶段血条颜色跟着变），金/橙暖罩一并撤掉
            float[] tint = PHASE_TINTS[Math.max(0, Math.min(PHASE_COUNT - 1, phase - 1))];
            // R1420：底图也做极缓慢的色调漂移，始终围着本段主色转，不偏色
            float drift0 = (float) Math.sin(now / 3400.0D);
            RenderSystem.setShaderColor(
                    Math.max(0.0F, Math.min(1.0F, tint[0] + 0.030F * drift0)),
                    Math.max(0.0F, Math.min(1.0F, tint[1] - 0.018F * drift0)),
                    Math.max(0.0F, Math.min(1.0F, tint[2] + 0.022F * drift0)), alpha);
            gg.m_280163_(TEX_BASE[Math.max(0, Math.min(6, phase - 1))], originX, originY, 0.0F, 0.0F,
                    BAR_W, BAR_H, TEX_W, TEX_H);
            int filled = Math.round(TRACK_W * frac);
            // R1420：残影 + 横向渐变 + 扫光 + 血量前沿亮边 + 复活时金白脉冲
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
            drawFill(gg, originX, originY, filled, state.lagFrac, phase, alpha, now, reviving);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
            // R1420：换段瞬间的一层金白闪光，让“转阶段”一眼可见
            long flashDt = now - state.phaseAt;
            if (flashDt >= 0L && flashDt < 420L) {
                float flash = 1.0F - flashDt / 420.0F;
                int fc = phase >= 9 ? 0xFFFFE39A : 0xFFFFFFFF;
                gg.m_280509_(originX + TRACK_X, originY + TRACK_Y,
                        originX + TRACK_X + TRACK_W, originY + TRACK_Y + TRACK_H,
                        withAlpha(fc, alpha * 0.40F * flash));
            }

            // R1707：复活期间下一段星形线跟着复活进度填，填满那一刻正好复活完成。
            // 状态包里的段位与实体段位对不上（复活刚结束、包还没到）时不填，避免多亮一颗。
            int netPhase = com.maidsmart.angel.AngelStateNetworking.phaseOf(angel.m_19879_(), phase);
            drawPips(gg, originX, originY, phase, now,
                    reviving && netPhase == phase ? frac : -1.0F);

            // R1392：血条上写「<称呼> <段名>」——1~5 段是薇尔缇娅，6~9 段是枪弹天使
            String base = Component.m_237115_(phase <= 5
                    ? "name.maid_smart.bullet_angel.true_name"
                    : "name.maid_smart.bullet_angel.boss_name").getString();
            String name = base + " " + Component.m_237115_(angel.getPhase().nameKey()).getString();
            gg.m_280056_(font, name, originX + (BAR_W - font.m_92895_(name)) / 2,
                    originY + NAME_DY, nameColor(phase), true);
            String hp = Math.round(shownHealth) + " / " + Math.round(max);
            gg.m_280056_(font, hp, originX + BAR_W - 10 - font.m_92895_(hp),
                    originY + NAME_DY, phase >= 9 ? 0xFFFFF1C8 : HP_TEXT, true);
            if (!reviving && angel.m_5448_() != null) {
                String label = Component.m_237115_("boss.maid_smart.bullet_angel.fighting").getString();
                gg.m_280056_(font, label, originX + 10, originY + NAME_DY, LABEL_TEXT, true);
            }
            // R1779：第 9 段切磋——血条下面给单一倒计时剩余秒数（只有玩家挑战场次）
            int unity = com.maidsmart.angel.AngelStateNetworking.unityDataOf(angel.m_19879_());
            if (phase >= 9 && unity > 0
                    && com.maidsmart.angel.AngelStateNetworking.duelOf(angel.m_19879_())) {
                String cd = Component.m_237110_("hud.maid_smart.angel.unity",
                        (unity + 19) / 20).getString();
                gg.m_280056_(font, cd, originX + (BAR_W - font.m_92895_(cd)) / 2,
                        originY + NAME_DY + 26, 0xFFFFD6D6, true);
            }
        } finally {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        }
    }

    /**
     * R1655：复活进度——按状态包里的剩余刻插值（包每 20 拍一份），8 秒内从 0 涨到 1。
     * 包里的刻数一换就重新对时；没有包（-1）就沿用上一次的余量。
     */
    private static float reviveFrac(EntityBulletAngel angel, HudState state, long now) {
        int ticks = com.maidsmart.angel.AngelStateNetworking.reviveTicksOf(angel.m_19879_(), -1);
        if (ticks < 0) {
            ticks = state.reviveTicks;
        }
        if (ticks < 0) {
            return 0.0F;
        }
        if (ticks != state.reviveTicks) {
            state.reviveTicks = ticks;
            state.reviveSyncAt = now;
        }
        float total = Math.max(1, com.maidsmart.angel.AngelRules.REVIVE_TICKS);
        long elapsed = Math.max(0L, now - state.reviveSyncAt);
        float progress = 1.0F - ticks / total + elapsed / 1000.0F * 20.0F / total;
        return Math.max(0.0F, Math.min(1.0F, progress));
    }

    /**
     * R1420：把进度层拆成若干竖条分别染色，形成左→右渐变；再叠三样“动态”：
     * 掉血残影、周期性扫光、血量前沿的亮边。终段（第 9 段）整体转成金黄 → 白。
     */
    private static void drawFill(GuiGraphics gg, int originX, int originY, int filled,
                                 float lagFrac, int phase, float alpha, long now, boolean reviving) {
        int x0 = originX + TRACK_X;
        int y = originY + TRACK_Y;
        int lagPx = Math.round(TRACK_W * lagFrac);
        if (lagPx > filled) {
            int lagColor = phase >= 9 ? 0xFFFFD76A : 0xFF9FD8FF;
            float pulse = 0.5F + 0.5F * (float) Math.sin(now / 110.0D);
            gg.m_280509_(x0 + filled, y, x0 + lagPx, y + TRACK_H,
                    withAlpha(lagColor, alpha * (0.18F + 0.22F * pulse)));
        }
        if (filled <= 0) {
            return;
        }
        int idx = Math.max(0, Math.min(PHASE_COUNT - 1, phase - 1));
        float[] a = GRAD_START[idx];
        float[] b = GRAD_END[idx];
        int slices = Math.max(8, Math.min(36, filled / 3));
        float shimmer = (now % 2400L) / 2400.0F;
        float pulse = 1.0F + (phase >= 9 ? 0.10F : 0.06F) * (float) Math.sin(now / 250.0D);
        for (int i = 0; i < slices; i++) {
            int sx0 = filled * i / slices;
            int sx1 = filled * (i + 1) / slices;
            if (sx1 <= sx0) {
                continue;
            }
            float t = (i + 0.5F) / slices;
            float r = a[0] + (b[0] - a[0]) * t;
            float g = a[1] + (b[1] - a[1]) * t;
            float bl = a[2] + (b[2] - a[2]) * t;
            float d = Math.abs(t - shimmer);
            d = Math.min(d, 1.0F - d);
            float shine = Math.max(0.0F, 1.0F - d / 0.09F) * (phase >= 9 ? 0.45F : 0.30F);
            r = Math.min(1.0F, r * pulse + shine);
            g = Math.min(1.0F, g * pulse + shine);
            bl = Math.min(1.0F, bl * pulse + shine);
            RenderSystem.setShaderColor(r, g, bl, alpha);
            gg.m_280163_(TEX_LAYER, x0 + sx0, y, TRACK_X + sx0, TRACK_Y,
                    sx1 - sx0, TRACK_H, TEX_W, TEX_H);
        }
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        int edge = phase >= 9 ? 0xFFFFF3C4 : 0xFFEAF6FF;
        gg.m_280509_(x0 + Math.max(0, filled - 2), y, x0 + filled, y + TRACK_H,
                withAlpha(edge, alpha));
        if (reviving) {
            int rc = phase >= 9 ? 0xFFFFD76A : 0xFF7FE4FF;
            float pulse2 = 0.30F + 0.25F * (float) Math.sin(now / 180.0D);
            gg.m_280509_(x0, y, x0 + filled, y + TRACK_H,
                    withAlpha(rc, alpha * pulse2));
        }
    }


    /** R1766：站在保护区里时，实时显示这圈的耐久与本批刷新倒计时。 */
    private static void drawZoneStatus(GuiGraphics gg, Font font, int screenW, int screenH,
                                       Minecraft mc, long now) {
        if (mc.f_91074_ == null || mc.f_91073_ == null) {
            return;
        }
        double px = mc.f_91074_.m_20185_();
        double py = mc.f_91074_.m_20186_();
        double pz = mc.f_91074_.m_20189_();
        double zoneR = com.maidsmart.angel.AngelRules.zoneGlowRadius();
        for (EntityBulletAngel angel : mc.f_91073_.m_45976_(EntityBulletAngel.class,
                mc.f_91074_.m_20191_().m_82400_(128.0D))) {
            double[][] areas = com.maidsmart.angel.AngelStateNetworking.glowAreasOf(angel.m_19879_());
            int[] status = com.maidsmart.angel.AngelStateNetworking.zoneStatusOf(angel.m_19879_());
            if (areas == null || status == null || status.length < 1) {
                continue;
            }
            for (int i = 0; i < areas.length; i++) {
                double[] a = areas[i];
                if (Math.abs(a[3] - zoneR) > 0.5D) {
                    continue;
                }
                double dx = px - a[0];
                double dz = pz - a[2];
                double dy = py - a[1];
                double r = Math.max(1.0D, a[3] - 2.0D);
                if (dx * dx + dz * dz > r * r || dy < -2.5D || dy > 4.0D) {
                    continue;
                }
                int dur = (1 + i < status.length) ? status[1 + i] : -1;
                int refresh = Math.max(0, (Math.max(0, status[0]) + 19) / 20);
                // R1768：第 5 段次数盾显示耐久；第 6 段起时间保护圈——激活后倒计保护剩余，
                // 没激活显示刷新倒计时（两种文本分开）
                int zonePhase = com.maidsmart.angel.AngelStateNetworking.phaseOf(
                        angel.m_19879_(), -1);
                String text;
                if (zonePhase == 5) {
                    text = Component.m_237110_("hud.maid_smart.angel.zone",
                            Math.max(0, dur), refresh).getString();
                } else if (dur >= 0) {
                    text = Component.m_237110_("hud.maid_smart.angel.zone_active",
                            (dur + 19) / 20).getString();
                } else {
                    text = Component.m_237110_("hud.maid_smart.angel.zone_time",
                            refresh).getString();
                }
                int textW = font.m_92895_(text);
                int textX = (screenW - textW) / 2;
                // R1773：抬高到原版经验条/等级数字之上，并加淡底板，避免被底部 HUD 盖住
                int textY = screenH - 52;
                gg.m_280509_(textX - 6, textY - 3, textX + textW + 6, textY + 10, 0x88000000);
                gg.m_280056_(font, text, textX, textY, 0xFFCFF0D8, true);
                return;
            }
        }
    }


    /** R1765：范围内正在冷却（0 态静默期）的天使 → 画一根倒计时条。 */
    private static void drawRestBarIfAny(GuiGraphics gg, Font font, int screenW, Minecraft mc,
                                         List<EntityBulletAngel> list, long now) {
        EntityBulletAngel resting = null;
        double bestD = Double.MAX_VALUE;
        for (EntityBulletAngel a : list) {
            if (a.isDying() || a.m_213877_()
                    || com.maidsmart.angel.AngelStateNetworking.restTicksOf(a.m_19879_()) <= 0) {
                continue;
            }
            double d = a.m_20275_(mc.f_91074_.m_20185_(), mc.f_91074_.m_20186_(),
                    mc.f_91074_.m_20189_());
            if (d < bestD) {
                bestD = d;
                resting = a;
            }
        }
        if (resting == null) {
            return;
        }
        int y = vanillaBossBarBottom(mc);
        drawRestBar(gg, font, screenW, y, resting,
                STATES.computeIfAbsent(resting.m_20148_(), id -> new HudState()), now);
    }

    /** R1765：冷却条——细条 + 剩余秒数；数值按最后一次状态包 + 本地流逝插值。 */
    private static void drawRestBar(GuiGraphics gg, Font font, int screenW, int y,
                                    EntityBulletAngel angel, HudState state, long now) {
        int ticks = com.maidsmart.angel.AngelStateNetworking.restTicksOf(angel.m_19879_());
        if (ticks <= 0) {
            state.restTicks = -1;
            return;
        }
        if (ticks != state.restTicks) {
            state.restTicks = ticks;
            state.restSyncAt = now;
        }
        long elapsed = Math.max(0L, now - state.restSyncAt);
        int remain = Math.max(0, ticks - (int) (elapsed / 50L));
        if (remain <= 0) {
            return;
        }
        int w = 182;
        int x0 = (screenW - w) / 2;
        float frac = Math.max(0.0F, Math.min(1.0F,
                remain / (float) com.maidsmart.angel.AngelRules.COMBAT_REST_TICKS));
        gg.m_280509_(x0, y, x0 + w, y + 3, 0xFF1B2740);
        gg.m_280509_(x0, y, x0 + Math.round(w * frac), y + 3, 0xFF9FD8FF);
        String label = Component.m_237110_("hud.maid_smart.angel.rest",
                (remain + 19) / 20).getString();
        gg.m_280056_(font, label, (screenW - font.m_92895_(label)) / 2, y + 6,
                0xFFE6ECF5, true);
    }

    private static int withAlpha(int color, float alpha) {
        int a = Math.round(((color >>> 24) & 0xFF) * Math.max(0.0F, Math.min(1.0F, alpha)));
        return (a << 24) | (color & 0xFFFFFF);
    }

    /** R1406：段名颜色按段位取（冷色系，与血条暖色底纹分开） */
    private static int nameColor(int phase) {
        int i = Math.max(1, Math.min(PHASE_COUNT, phase)) - 1;
        return NAME_COLORS[i];
    }

    /** 换段呼吸：140ms 隐到 15%，再 340ms 亮回；用的是透明度，不会再出现黑闪 */
    private static float phaseAlpha(HudState state, long now) {
        long dt = now - state.phaseAt;
        if (dt < 0L || dt > 480L) {
            return 1.0F;
        }
        if (dt < 140L) {
            return 1.0F - 0.85F * dt / 140.0F;
        }
        return Math.min(1.0F, 0.15F + 0.85F * (dt - 140.0F) / 340.0F);
    }

    /**
     * 第 4 段起：从条身两端向外上方横伸出的一对白色羽翼（纯白不透明）。
     * 条顶仍在 6 像素，上方没有空间，所以翼面全部展开在条身两侧的水平带里；
     * 窄窗口按可用半宽等比收窄，保证翼尖永远在屏幕内。
     */
    private static void drawWings(GuiGraphics gg, int originX, int originY, long now, int phase) {
        int white = phase >= 9 ? WING_GOLD : WING_WHITE;
        int soft = phase >= 9 ? WING_GOLD_SOFT : WING_SOFT;
        int cx = originX + BAR_W / 2;
        double fit = Math.max(0.25D, Math.min(1.0D, (cx - 4.0D) / WING_MAX));
        int bob = (int) Math.round(Math.sin(now / 420.0D) * (phase >= 9 ? 1.8D : 1.2D));
        int baseY = originY + 30 + bob;
        for (int side = -1; side <= 1; side += 2) {
            // 翼臂：条边 → 外上方的三段折线（内侧被条身盖住，接缝看不见）
            int[] ax = {124, 150, 176, 198};
            int[] ay = {8, -2, -12, -8};
            for (int i = 0; i < 3; i++) {
                wingLine(gg, cx + side * px(ax[i], fit), baseY + ay[i],
                        cx + side * px(ax[i + 1], fit), baseY + ay[i + 1], 3, white);
            }
            // 肩部实心块：让翼根和条身连成一体
            int s1 = cx + side * px(122, fit);
            int s2 = cx + side * px(136, fit);
            gg.m_280509_(Math.min(s1, s2), baseY - 2, Math.max(s1, s2), baseY + 6,
                    soft);
            // 羽片：四层、每层三根，越外层越往外展开并下垂
            for (int row = 0; row < 4; row++) {
                int start = 126 + row * 8;
                int len = 30 + row * 8;
                int y = baseY - 8 + row * 4;
                for (int f = 0; f < 3; f++) {
                    int x1 = cx + side * px(start + f * 6, fit);
                    int x2 = cx + side * px(start + f * 6 + len - f * 6, fit);
                    int yy = y + f * 2;
                    gg.m_280509_(Math.min(x1, x2), yy, Math.max(x1, x2), yy + 2,
                            row % 2 == 0 ? white : soft);
                }
            }
            // 翼尖：最外侧一小段加厚，收住轮廓
            int t1 = cx + side * px(196, fit);
            int t2 = cx + side * px(208, fit);
            gg.m_280509_(Math.min(t1, t2), baseY - 18, Math.max(t1, t2), baseY - 14,
                    white);
        }
    }

    /** 翼展按可用半宽等比缩放后的横向偏移 */
    private static int px(int offset, double fit) {
        return (int) Math.round(offset * fit);
    }

    /** 2px 粗的像素斜线：按步数插值，画成小方块 */
    private static void wingLine(GuiGraphics gg, int x1, int y1, int x2, int y2,
                                 int width, int color) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1));
        if (steps <= 0) {
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int x = x1 + (x2 - x1) * i / steps;
            int y = y1 + (y2 - y1) * i / steps;
            gg.m_280509_(x, y, x + width, y + width, color);
        }
    }

    /**
     * R1524/R1527：段位点是真星形线（astroid）——半宽 6、半高 9，左右窄上下长、四尖内凹。
     * R1707：复活期间下一段的星形线从下往上「长」出来——进度与血条复活进度同一根杆，
     * 复活完成的那一拍正好填满，不再等复活结束才整颗点亮。
     */
    private static void drawPips(GuiGraphics gg, int originX, int originY, int phase, long now,
                                 float nextFill) {
        int step = 13;
        int x = originX + (BAR_W - PHASE_COUNT * step) / 2 + step / 2;
        int yc = originY + NAME_DY + 16;
        float glow = 0.82F + 0.18F * (float) Math.sin(now / 200.0D);
        int next = nextFill > 0.0F ? phase + 1 : -1;
        for (int i = 1; i <= PHASE_COUNT; i++) {
            int onColor = i == PHASE_COUNT ? PIP_FINAL : PIP_ON;
            int color = i <= phase ? onColor : PIP_OFF;
            if (i == phase && phase >= 9) {
                color = withAlpha(PIP_FINAL, glow);
            }
            // R1708：整颗一起由暗变亮（深蓝 → 白），不再从下往上逐行填
            if (i == next) {
                color = blend(PIP_OFF, onColor, nextFill);
            }
            int cx = x + (i - 1) * step;
            // R1528：逐行按 astroid 公式填充——13 行的小号星形线，收窄别再挡住血条
            for (int dy = -6; dy <= 6; dy++) {
                double t = Math.abs(dy) / 6.0D;
                double v = 4.0D * Math.pow(1.0D - Math.pow(t, 2.0D / 3.0D), 1.5D);
                int half = (int) Math.round(v);
                if (half <= 0 && v > 0.08D) {
                    half = 1;
                }
                gg.m_280509_(cx - half, yc + dy, cx + half + 1, yc + dy + 1, color);
            }
            if (i <= phase && i != PHASE_COUNT) {
                // R1549：终段星形线改纯金色——不再叠白色中心点这类别的颜色点缀
                gg.m_280509_(cx - 1, yc - 1, cx + 1, yc + 1, withAlpha(0xFFFFFFFF, 0.55F));
            }
        }
    }

    /** R1707：两色按进度插值——星形线整颗由暗变亮用。 */
    private static int blend(int from, int to, float t) {
        float k = Math.max(0.0F, Math.min(1.0F, t));
        int a = Math.round((((from >>> 24) & 0xFF)
                + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * k));
        int r = Math.round((((from >>> 16) & 0xFF)
                + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * k));
        int g = Math.round((((from >>> 8) & 0xFF)
                + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * k));
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

}
