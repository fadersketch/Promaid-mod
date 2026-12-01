package com.maidsmart.patrol;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 巡逻航图「设置临时目标」的客户端半边：瞄准态 + 绿色光柱/方块/菱形 + 中键锁方块。
 *
 * <p>收集方式与指标石同一个手势：长射线（{@link com.maidsmart.build.IndexStoneService#LOCK_RANGE}）
 * 找视线指向的方块，**全绿**地画出来（信标同款光柱 + 方块泛光 + 菱形），**鼠标中键**锁定；
 * 锁定后服务端落成**唯一一个**金色临时目标点并立刻起飞，且**不退出瞄准态**——
 * 可以接着按中键换一个，直到玩家自己右键。**只认主手**那本航图，切走物品时什么都不做。
 *
 * <p>**右键 = 退出本模式**（不是锁定）：收起标记态并吞掉这一下，不会顺手打开界面。
 */
@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class PatrolTempTargetClient {

    /** 与指标石同一条长射线 */
    private static final double PICK_RANGE = com.maidsmart.build.IndexStoneService.LOCK_RANGE;

    /** 与信标一致的光柱高度（原版信标光束 1024 格） */
    private static final double BEAM_HEIGHT = 1024.0;

    /**
     * 填充用的渲染类型：{@code RenderType.debugQuads()}（POSITION_COLOR + QUADS + 半透明 +
     * 不剔除 + 正常深度测试）。与航迹预览的 ribbon 同一套，是这份代码里已经验证过能显示的
     * 路径；瞄准光柱与方块泛光都走它。
     */
    private static final net.minecraft.client.renderer.RenderType FILL =
            net.minecraft.client.renderer.RenderType.m_269166_();

    private static boolean registered = false;
    /** 正在瞄准方块（服务端标记态 " #temp " 的本地镜像） */
    private static volatile boolean aiming = false;
    /** 锁定的产物：临时目标（金色、立刻起飞）还是书里的目标点（红色菱形） */
    private static volatile String aimMode = PatrolMarking.TEMP_TARGET_MODE;

    private PatrolTempTargetClient() {
    }

    public static void ensureRegistered() {
        if (!registered) {
            registered = true;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(PatrolTempTargetClient.class);
        }
    }

    /** 服务端标记态（S2C）→ 本地瞄准态 */
    public static void setAiming(boolean on) {
        aiming = on;
    }

    /** 瞄准态产物（{@code "#temp"} / {@code "#targetblock"}）——只影响提示文字 */
    public static void setAimMode(String mode) {
        aimMode = mode == null ? "" : mode;
    }

    private static boolean bookMode() {
        return PatrolMarking.BLOCK_TARGET_MODE.equals(aimMode);
    }

    public static boolean aiming() {
        return aiming;
    }

    /** S2C：临时目标状态 → 交给预览渲染（蓝菱形/蓝光束/头顶字） */
    public static void acceptTarget(boolean active, int x, int y, int z, String dim) {
        PatrolPreviewClient.setTempTarget(active, x + 0.5, y + 0.5, z + 0.5, dim);
    }

    // ==================== 输入：中键锁方块 / 右键退出 ====================

    /**
     * 中键（由 {@code PatrolMarkerClient} 在"拿航图中键"那一下转过来）：锁定准星方块。
     *
     * <p>与普通目标点的收集手势保持一致——中键就是"打一个点"，只是这里打的是**方块**；
     * 没瞄到方块只提示、保持瞄准态。锁完**不退出**瞄准态：可以接着按中键换一个
     * （临时目标永远只有 1 个），想收手由玩家自己右键。
     */
    public static void lockAtCrosshair(Minecraft mc) {
        if (mc == null || mc.f_91074_ == null || mc.f_91073_ == null) {
            return;
        }
        BlockPos p = pickBlock(mc);
        if (p == null) {
            actionBar(mc, "§7对准一个方块再按中键（绿框）");
            return;
        }
        PatrolNetworking.CHANNEL.sendToServer(new PatrolNetworking.TempTargetPacket(
                false, PatrolNetworking.TempTargetPacket.OP_LOCK,
                p.m_123341_(), p.m_123342_(), p.m_123343_()));
        actionBar(mc, bookMode()
                ? "§c目标点已记录（红色）——可继续按中键放，§e右键§c退出"
                : "§6临时目标已设置（金色）——可继续按中键换一个，§e右键§6退出");
    }

    /**
     * 右键 = **退出**这个模式（不是锁定）：收起标记态、吞掉这一下（不顺手打开界面），
     * 玩家想回航图再右键一次即可。**只认主手那本航图**——切到别的东西时右键照常
     * （吃药/放方块），模式保留，切回来继续。
     */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onInteraction(net.minecraftforge.client.event.InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || !aiming) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91074_ == null || mc.f_91073_ == null) {
            return;
        }
        if (!PatrolChartKit.isChart(mc.f_91074_.m_21205_())) {
            return;
        }
        aiming = false;
        PatrolNetworking.CHANNEL.sendToServer(new PatrolNetworking.TempTargetPacket(
                false, PatrolNetworking.TempTargetPacket.OP_CANCEL, 0, 0, 0));
        event.setCanceled(true);
        actionBar(mc, bookMode()
                ? "§7已退出放置目标点（再右键航图回界面）"
                : "§7已退出临时目标设置（再右键航图回界面）");
    }

    /** 长射线命中的非空气方块；未命中/空气 → null */
    private static BlockPos pickBlock(Minecraft mc) {
        try {
            Entity cam = mc.m_91288_() != null ? mc.m_91288_() : mc.f_91074_;
            HitResult hit = cam.m_19907_(PICK_RANGE, mc.m_91296_(), false);
            if (hit instanceof BlockHitResult bhr && bhr.m_6662_() == HitResult.Type.BLOCK) {
                BlockPos p = bhr.m_82425_();
                if (!mc.f_91073_.m_8055_(p).m_60795_()) {
                    return p;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTargetClient", ignored);
        }
        return null;
    }

    // ==================== 渲染：绿色追踪框 ====================

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onRender(net.minecraftforge.client.event.RenderLevelStageEvent event) {
        // R1538：同 PatrolPreviewClient——航图目标点渲染不再被性能优化模组全局停画吃掉。

        if (event.getStage()
                != net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            return;
        }
        if (!aiming) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91074_ == null || mc.f_91073_ == null) {
            return;
        }
        // 只认主手：切到别的东西时绿框/光柱/菱形都不画（状态保留，切回来继续）
        if (!PatrolChartKit.isChart(mc.f_91074_.m_21205_())) {
            return;
        }
        BlockPos p = pickBlock(mc);
        if (p == null) {
            return;
        }
        Vec3 camera = event.getCamera().m_90583_().m_82548_();
        PoseStack pose = event.getPoseStack();
        pose.m_85836_();
        try {
            // 瞄准态 = **全绿**：1024 格光柱 + 方块泛光 + 方块线框 + 菱形。锁定后由预览层画成金色。
            // 注意：这里的 pose 是**相机相对**的（camera 是取负后的相机坐标），所以光柱与泛光
            // 也必须先加 camera；直接写世界坐标会画到几百格外去（表现就是"光柱没了"）。
            drawBeam(pose, camera, p, 0.25f, 1.0f, 0.35f);
            drawGlowBox(pose, camera, p, 0.25f, 1.0f, 0.35f, 0.10f);
            drawBox(pose, mc, camera, p.m_123341_(), p.m_123342_(), p.m_123343_(),
                    0.25f, 1.0f, 0.35f, 0.30f);
            drawDiamond(pose, mc, camera,
                    p.m_123341_() + 0.5, p.m_123342_() + 0.5, p.m_123343_() + 0.5,
                    0.62, 0.25f, 1.0f, 0.35f);
        } finally {
            pose.m_85849_();
        }
    }

    /** 信标同款光柱（1024 格），内外两层（外淡内亮）。坐标是相机相对的：世界坐标 + camera */
    private static void drawBeam(PoseStack pose, Vec3 camera, BlockPos p,
                                  float r, float g, float b) {
        double cx = p.m_123341_() + 0.5 + camera.f_82479_;
        double cz = p.m_123343_() + 0.5 + camera.f_82481_;
        double y0 = p.m_123342_() + 1.0 + camera.f_82480_;
        double y1 = y0 + BEAM_HEIGHT;
        FillSource src = new FillSource();
        try {
            VertexConsumer vc = src.m_6299_(FILL);
            glowColumn(pose, vc, cx, y0, cz, 0.90, y1, r, g, b, 0.20f);
            glowColumn(pose, vc, cx, y0, cz, 0.34, y1, r, g, b, 0.55f);
        } finally {
            src.m_109912_(FILL);
        }
    }

    /** 一层方形光柱（只画四个侧面，不封顶） */
    private static void glowColumn(PoseStack pose, VertexConsumer vc,
                                   double cx, double y0, double cz, double half, double y1,
                                   float r, float g, float b, float a) {
        double x0 = cx - half, x1 = cx + half, z0 = cz - half, z1 = cz + half;
        glowQuad(pose, vc, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        glowQuad(pose, vc, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        glowQuad(pose, vc, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        glowQuad(pose, vc, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
    }

    /** 方块外层的泛光（比方块略大一点，避免和实心面 z-fighting）；坐标同样是相机相对的 */
    private static void drawGlowBox(PoseStack pose, Vec3 camera, BlockPos p,
                                    float r, float g, float b, float a) {
        double x0 = p.m_123341_() - 0.02 + camera.f_82479_;
        double y0 = p.m_123342_() - 0.02 + camera.f_82480_;
        double z0 = p.m_123343_() - 0.02 + camera.f_82481_;
        double x1 = x0 + 1.04, y1 = y0 + 1.04, z1 = z0 + 1.04;
        FillSource src = new FillSource();
        try {
            VertexConsumer vc = src.m_6299_(FILL);
            glowQuad(pose, vc, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, a);
            glowQuad(pose, vc, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1, r, g, b, a);
            glowQuad(pose, vc, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a);
            glowQuad(pose, vc, x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1, r, g, b, a);
            glowQuad(pose, vc, x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0, r, g, b, a);
            glowQuad(pose, vc, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, a);
        } finally {
            src.m_109912_(FILL);
        }
    }

    private static void glowQuad(PoseStack pose, VertexConsumer vc,
                                 double ax, double ay, double az,
                                 double bx, double by, double bz,
                                 double cx, double cy, double cz,
                                 double dx, double dy, double dz,
                                 float r, float g, float b, float a) {
        org.joml.Matrix4f mat = pose.m_85850_().m_252922_();
        vc.m_252986_(mat, (float) ax, (float) ay, (float) az).m_85950_(r, g, b, a).m_5752_();
        vc.m_252986_(mat, (float) bx, (float) by, (float) bz).m_85950_(r, g, b, a).m_5752_();
        vc.m_252986_(mat, (float) cx, (float) cy, (float) cz).m_85950_(r, g, b, a).m_5752_();
        vc.m_252986_(mat, (float) dx, (float) dy, (float) dz).m_85950_(r, g, b, a).m_5752_();
    }

    /** 菱形（八面体线框，12 条棱）——与锁定后的金色目标同一个形状，只是这里画成绿色 */
    private static void drawDiamond(PoseStack pose, Minecraft mc, Vec3 camera,
                                    double cx, double cy, double cz, double h,
                                    float r, float g, float b) {
        VertexConsumer buf = mc.m_91269_().m_110104_()
                .m_6299_(net.minecraft.client.renderer.RenderType.f_110371_);
        Vec3 top = camera.m_82520_(cx, cy + h, cz);
        Vec3 bot = camera.m_82520_(cx, cy - h, cz);
        Vec3[] eq = {
                camera.m_82520_(cx + h, cy, cz), camera.m_82520_(cx, cy, cz + h),
                camera.m_82520_(cx - h, cy, cz), camera.m_82520_(cx, cy, cz - h)
        };
        for (int i = 0; i < 4; i++) {
            com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(
                    pose, buf, top, eq[i], r, g, b);
            com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(
                    pose, buf, bot, eq[i], r, g, b);
            com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(
                    pose, buf, eq[i], eq[(i + 1) % 4], r, g, b);
        }
    }

    /** 一个方块的线框 + 半透明填充（与 IndexStonePreviewClient.drawBox 同一套） */
    private static void drawBox(PoseStack pose, Minecraft mc, Vec3 camera, int bx, int by, int bz,
                                float r, float g, float b, float a) {
        VertexConsumer edge = mc.m_91269_().m_110104_()
                .m_6299_(net.minecraft.client.renderer.RenderType.f_110371_);
        drawBoxEdges(pose, edge, camera, bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0,
                Math.min(1.0f, r * 1.5f), Math.min(1.0f, g * 1.5f), Math.min(1.0f, b * 1.4f));
        FillSource src = new FillSource();
        AABB box = new AABB(bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0).m_82383_(camera);
        net.minecraft.client.renderer.debug.DebugRenderer.m_269311_(pose, src, box, r, g, b, a);
        src.m_109912_(net.minecraft.client.renderer.RenderType.m_269313_());
    }

    private static void drawBoxEdges(PoseStack pose, VertexConsumer buf, Vec3 camera,
                                     double x0, double y0, double z0,
                                     double x1, double y1, double z1,
                                     float r, float g, float b) {
        Vec3 c0 = camera.m_82520_(x0, y0, z0);
        Vec3 c1 = camera.m_82520_(x1, y0, z0);
        Vec3 c2 = camera.m_82520_(x1, y0, z1);
        Vec3 c3 = camera.m_82520_(x0, y0, z1);
        Vec3 c4 = camera.m_82520_(x0, y1, z0);
        Vec3 c5 = camera.m_82520_(x1, y1, z0);
        Vec3 c6 = camera.m_82520_(x1, y1, z1);
        Vec3 c7 = camera.m_82520_(x0, y1, z1);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c0, c1, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c1, c2, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c2, c3, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c3, c0, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c4, c5, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c5, c6, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c6, c7, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c7, c4, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c0, c4, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c1, c5, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c2, c6, r, g, b);
        com.github.tartaricacid.touhoulittlemaid.util.RenderHelper.renderLine(pose, buf, c3, c7, r, g, b);
    }

    private static void actionBar(Minecraft mc, String text) {
        try {
            mc.f_91074_.m_5661_(net.minecraft.network.chat.Component.m_237113_(text), true);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolTempTargetClient", ignored);
        }
    }

    /** 填充用的独立 BufferSource（与 IndexStonePreviewClient 同款，避免和主 buffer 抢模式） */
    private static final class FillSource
            extends net.minecraft.client.renderer.MultiBufferSource.BufferSource {
        FillSource() {
            super(new com.mojang.blaze3d.vertex.BufferBuilder(4096), new java.util.HashMap<>());
        }
    }
}
