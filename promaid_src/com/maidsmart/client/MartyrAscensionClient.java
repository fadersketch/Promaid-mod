package com.maidsmart.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * R1844：殉道之羽升空时的客户端演出——背后羽翼先缓缓展开，再慢慢扑棱，同时拖出天使同款白色尾迹。
 *
 * <p>展开期由 {@code slow_falling IX} 标记、升空期由 {@code levitation IX} 标记，两者都只由
 * {@code AngelAltarPortal} 使用，不读服务端状态、不发包。buff 消失后羽翼与尾迹在 1 秒内淡出。
 * 音效只在客户端播末影龙扇翅，别处听不见。
 */
@OnlyIn(Dist.CLIENT)
public final class MartyrAscensionClient {

    private static final int UNFOLD_TICKS = 60;
    private static final int FADE_TICKS = 20;
    private static final int UNFOLD_AMPLIFIER = 9;
    /** R1848：升空到该高度开始虚化，再往上 70 格完全透明（入坛门槛 250）。 */
    private static final double FADE_START_Y = 178.0D;
    private static final double FADE_END_Y = 248.0D;
    private static final int SOUND_UNFOLD_EVERY = 12;
    private static final int SOUND_FLIGHT_EVERY = 18;
    private static final int FEATHERS = 9;
    private static final int MAX_POINTS = 30;
    private static final double MIN_STEP = 0.03D;
    private static final double IDLE_CLEAR_TICKS = 20.0D;

    private static int unfoldTicks;
    private static int ritualTicks;
    private static boolean flying;
    private static int fadeTicks;
    /** R1850：起飞/上升期间显示 Shift 提示。 */
    private static boolean ritualActive;
    /** 重入保护：避免包装缓冲后再次触发 RenderPlayerEvent.Pre 造成递归。 */
    private static boolean fadingPlayer;
    private static final List<Vec3> LEFT = new ArrayList<>();
    private static final List<Vec3> RIGHT = new ArrayList<>();
    private static long leftMove = -1L;
    private static long rightMove = -1L;
    /** R1968：升空尾迹独立缓冲源，避免与羽翼纹理批次共用 builder。 */
    private static TrailBufferSource trailSrc;

    private MartyrAscensionClient() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        LocalPlayer player = mc == null ? null : mc.f_91074_;
        ClientLevel level = mc == null ? null : mc.f_91073_;
        if (player == null || level == null || !player.m_6084_()) {
            reset();
            return;
        }
        MobEffectInstance lev = player.m_21124_(MobEffects.f_19620_);
        MobEffectInstance fold = player.m_21124_(MobEffects.f_19591_);
        boolean lev9 = lev != null && lev.m_19564_() >= UNFOLD_AMPLIFIER;
        boolean fold9 = fold != null && fold.m_19564_() >= UNFOLD_AMPLIFIER;
        // R1874：升空期服务端保留 slow_falling IX 作羽翼标记；3 秒后把它也当作飞行，
        // 不再要求 levitation 一定到客户端（1.21.1 环境里可能被抵消）。
        boolean flight = lev9 || (fold9 && ritualTicks >= UNFOLD_TICKS);
        boolean unfolding = fold9 && !flight;
        ritualActive = flight || unfolding;
        if (!ritualActive) {
            if (fadeTicks > 0) {
                fadeTicks--;
                if (fadeTicks == 0) {
                    reset();
                }
            }
            return;
        }
        ritualTicks++;
        fadeTicks = FADE_TICKS;
        if (flight) {
            // 展开期与升空期之间服务端会换 buff；客户端把展开进度直接补满，避免羽翼回折一下
            flying = true;
            unfoldTicks = UNFOLD_TICKS;
        } else {
            unfoldTicks = Math.min(UNFOLD_TICKS, unfoldTicks + 1);
        }
        long now = level.m_46467_();
        Vec3 p = player.m_20182_();
        if (flying) {
            sample(LEFT, anchor(p, player, 1), now, true);
            sample(RIGHT, anchor(p, player, -1), now, false);
        }
        if (!flying && unfoldTicks > 0 && unfoldTicks % SOUND_UNFOLD_EVERY == 0) {
            playFlap(level, p, 0.65F, 1.02F);
        } else if (flying && ritualTicks >= UNFOLD_TICKS
                && (ritualTicks - UNFOLD_TICKS) % SOUND_FLIGHT_EVERY == 0) {
            float pitch = 0.86F + 0.05F * (float) Math.sin(ritualTicks * 0.63D);
            playFlap(level, p, 0.85F, pitch);
        }
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        LocalPlayer player = mc == null ? null : mc.f_91074_;
        ClientLevel level = mc == null ? null : mc.f_91073_;
        if (player == null || level == null || (unfoldTicks <= 0 && fadeTicks <= 0)) {
            return;
        }
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }
        float partial = event.getPartialTick();
        Vec3 p = new Vec3(
                player.f_19854_ + (player.m_20185_() - player.f_19854_) * partial,
                player.f_19855_ + (player.m_20186_() - player.f_19855_) * partial,
                player.f_19856_ + (player.m_20189_() - player.f_19856_) * partial);
        Vec3 cam = event.getCamera().m_90583_();
        float fade = Math.max(0.0F, fadeTicks / (float) FADE_TICKS) * heightFade(player);
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            pose.m_85837_(-cam.f_82479_, -cam.f_82480_, -cam.f_82481_);
            MultiBufferSource.BufferSource buffers = mc.m_91269_().m_110104_();
            if (trailSrc == null) {
                trailSrc = new TrailBufferSource();
            }
            VertexConsumer glow = trailSrc.m_6299_(RenderType.m_269166_());
            VertexConsumer core = glow;
            Matrix4f mat = pose.m_85850_().m_252922_();
            float unfold = Math.min(1.0F,
                    (unfoldTicks + (flying ? 0.0F : partial)) / (float) UNFOLD_TICKS);
            MartyrWingRenderer.render(pose, p, player.m_146908_(), partial, unfold, ritualTicks, fade, buffers);
            drawTrails(glow, core, mat, cam, level, fade);
            trailSrc.m_109912_(RenderType.m_269166_());
        } finally {
            pose.m_85849_();
        }
    }

    private static void drawTrails(VertexConsumer glow, VertexConsumer core, Matrix4f mat,
                                   Vec3 cam, ClientLevel level, float fade) {
        long now = level.m_46467_();
        drawTrail(glow, core, mat, cam, LEFT, leftMove, now, fade);
        drawTrail(glow, core, mat, cam, RIGHT, rightMove, now, fade);
    }

    private static void drawTrail(VertexConsumer glow, VertexConsumer core, Matrix4f mat, Vec3 cam,
                                  List<Vec3> points, long lastMove, long now, float fade) {
        if (points.size() < 2) {
            return;
        }
        float life = 1.0F - Math.min(1.0F, (now - lastMove) / (float) IDLE_CLEAR_TICKS);
        life *= fade;
        if (life <= 0.0F) {
            return;
        }
        int n = points.size();
        for (int i = 1; i < n; i++) {
            float t = i / (float) (n - 1);
            float alpha = 0.88F * t * t * life;
            Vec3 a = points.get(i - 1);
            Vec3 b = points.get(i);
            ribbon(glow, mat, a, b, cam, 0.10F, 0.90F, 0.96F, 1.00F,
                    alpha * 0.34F, alpha * 0.52F);
            ribbon(core, mat, a, b, cam, 0.032F, 1.00F, 1.00F, 1.00F, alpha, alpha);
        }
    }

    private static Vec3 anchor(Vec3 p, LocalPlayer player, int side) {
        double yaw = Math.toRadians(player.m_146908_());
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        double rx = -Math.cos(yaw);
        double rz = -Math.sin(yaw);
        return new Vec3(p.f_82479_ - fx * 0.42D + rx * 0.62D * side,
                p.f_82480_ + 1.28D,
                p.f_82481_ - fz * 0.42D + rz * 0.62D * side);
    }

    private static void sample(List<Vec3> points, Vec3 point, long now, boolean left) {
        long last = left ? leftMove : rightMove;
        if (points.isEmpty()) {
            points.add(point);
            store(left, now);
            return;
        }
        if (now - last > IDLE_CLEAR_TICKS) {
            points.clear();
            points.add(point);
            store(left, now);
            return;
        }
        Vec3 prev = points.get(points.size() - 1);
        double step = prev.m_82554_(point);
        if (step > 8.0D) {
            points.clear();
            points.add(point);
            store(left, now);
            return;
        }
        if (step >= MIN_STEP) {
            points.add(point);
            store(left, now);
            while (points.size() > MAX_POINTS) {
                points.remove(0);
            }
        }
    }

    private static void store(boolean left, long now) {
        if (left) {
            leftMove = now;
        } else {
            rightMove = now;
        }
    }

    private static void playFlap(ClientLevel level, Vec3 p, float volume, float pitch) {
        level.m_7785_(p.f_82479_, p.f_82480_, p.f_82481_, SoundEvents.f_11893_,
                SoundSource.PLAYERS, volume, pitch, false);
    }

    /**
     * R1848：升空阶段按高度线性虚化；178 格以下不虚化，248 格完全透明。
     * 缓降展开期不参与，避免刚起飞就看不见人。
     */
    private static float heightFade(Player player) {
        if (player == null) {
            return 1.0F;
        }
        MobEffectInstance lev = player.m_21124_(MobEffects.f_19620_);
        if (lev == null || lev.m_19564_() < UNFOLD_AMPLIFIER) {
            return 1.0F;
        }
        float t = (float) ((player.m_20186_() - FADE_START_Y)
                / (FADE_END_Y - FADE_START_Y));
        return 1.0F - Math.max(0.0F, Math.min(1.0F, t));
    }

    /** 玩家本体与羽翼一起淡出；用包装缓冲直接压顶点 alpha，避免 shader 颜色被批次覆盖。 */
    @SubscribeEvent
    public static void onRenderPlayerPre(RenderPlayerEvent.Pre event) {
        if (fadingPlayer) {
            return;
        }
        Player player = event.getEntity();
        float alpha = heightFade(player);
        if (alpha >= 0.999F) {
            return;
        }
        event.setCanceled(true);
        if (alpha <= 0.01F || !(player instanceof AbstractClientPlayer client)) {
            return;
        }
        fadingPlayer = true;
        try {
            event.getRenderer().m_7392_(client, client.m_146908_(), event.getPartialTick(),
                    event.getPoseStack(), new AlphaBuffers(event.getMultiBufferSource(), alpha),
                    event.getPackedLight());
        } finally {
            fadingPlayer = false;
        }
    }

    /** R1850：起飞/上升期间在屏幕下方提示按 Shift 终止。 */
    @SubscribeEvent
    public static void onRenderHint(RenderGuiEvent.Post event) {
        if (!ritualActive) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc == null || mc.f_91062_ == null || mc.f_91080_ != null) {
            return;
        }
        String text = Component.m_237110_("hud.maid_smart.martyr_shift").getString();
        GuiGraphics graphics = event.getGuiGraphics();
        int width = mc.m_91268_().m_85445_();
        int height = mc.m_91268_().m_85446_();
        int x = Math.max(4, (width - mc.f_91062_.m_92895_(text)) / 2);
        graphics.m_280056_(mc.f_91062_, text, x, height - 70, 0xFFFF55, true);
    }

    private static final class TrailBufferSource extends MultiBufferSource.BufferSource {
        TrailBufferSource() {
            super(new BufferBuilder(65536), new HashMap<>());
        }
    }

    /** 把顶点 alpha 乘进玩家模型/图层的所有缓冲。 */
    private static final class AlphaBuffers implements MultiBufferSource {
        private final MultiBufferSource delegate;
        private final float alpha;

        private AlphaBuffers(MultiBufferSource delegate, float alpha) {
            this.delegate = delegate;
            this.alpha = alpha;
        }

        @Override
        public VertexConsumer m_6299_(RenderType type) {
            return new AlphaConsumer(delegate.m_6299_(type), this.alpha);
        }
    }

    private static final class AlphaConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final float alpha;

        private AlphaConsumer(VertexConsumer delegate, float alpha) {
            this.delegate = delegate;
            this.alpha = alpha;
        }

        private int scale(int a) {
            return Math.max(0, Math.min(255, Math.round(a * this.alpha)));
        }

        @Override
        public VertexConsumer m_5483_(double x, double y, double z) {
            delegate.m_5483_(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer m_6122_(int r, int g, int b, int a) {
            delegate.m_6122_(r, g, b, scale(a));
            return this;
        }

        @Override
        public VertexConsumer m_7421_(float u, float v) {
            delegate.m_7421_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_7122_(int u, int v) {
            delegate.m_7122_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_7120_(int u, int v) {
            delegate.m_7120_(u, v);
            return this;
        }

        @Override
        public VertexConsumer m_5601_(float x, float y, float z) {
            delegate.m_5601_(x, y, z);
            return this;
        }

        @Override
        public void m_5752_() {
            delegate.m_5752_();
        }

        @Override
        public void m_7404_(int r, int g, int b, int a) {
            delegate.m_7404_(r, g, b, scale(a));
        }

        @Override
        public void m_141991_() {
            delegate.m_141991_();
        }
    }

    private static void reset() {
        unfoldTicks = 0;
        ritualTicks = 0;
        flying = false;
        fadeTicks = 0;
        ritualActive = false;
        LEFT.clear();
        RIGHT.clear();
    }

    private static void ribbon(VertexConsumer vc, Matrix4f mat, Vec3 a, Vec3 b, Vec3 cam,
                               float halfWidth, float r, float g, float bl,
                               float alphaA, float alphaB) {
        double dx = b.f_82479_ - a.f_82479_;
        double dy = b.f_82480_ - a.f_82480_;
        double dz = b.f_82481_ - a.f_82481_;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-6D) {
            return;
        }
        double mx = (a.f_82479_ + b.f_82479_) * 0.5D - cam.f_82479_;
        double my = (a.f_82480_ + b.f_82480_) * 0.5D - cam.f_82480_;
        double mz = (a.f_82481_ + b.f_82481_) * 0.5D - cam.f_82481_;
        double sx = dy * mz - dz * my;
        double sy = dz * mx - dx * mz;
        double sz = dx * my - dy * mx;
        double sl = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1.0E-6D) {
            sx = 0.0D;
            sy = halfWidth;
            sz = 0.0D;
        } else {
            double k = halfWidth / sl;
            sx *= k;
            sy *= k;
            sz *= k;
        }
        vc.m_252986_(mat, (float) (a.f_82479_ + sx), (float) (a.f_82480_ + sy), (float) (a.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (a.f_82479_ - sx), (float) (a.f_82480_ - sy), (float) (a.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaA).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ - sx), (float) (b.f_82480_ - sy), (float) (b.f_82481_ - sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
        vc.m_252986_(mat, (float) (b.f_82479_ + sx), (float) (b.f_82480_ + sy), (float) (b.f_82481_ + sz))
                .m_85950_(r, g, bl, alphaB).m_5752_();
    }
}
