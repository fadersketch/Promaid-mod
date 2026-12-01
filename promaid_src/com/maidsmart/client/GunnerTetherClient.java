package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * 【画什么】"她的二号位枪手"从女仆腰部（脚底 +0.75）到玩家手部（脚底 + 身高×0.85）之间的一根绳。
 * 状态来自服务端 S2C（{@link com.maidsmart.combat.GunnerTetherNetworking} → {@link #onSync}），
 * 客户端自己不判断"这是不是拴绳挂的"。
 */
@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class GunnerTetherClient {

    private static boolean registered = false;
    /** 跳过阈值：两端离得比这还远 = 状态已过期（等解除包），不再硬画。
     *  【早期内部六百七十六】旧值 64.0 = 8 格，把"牵绳档她跟在后面走"也一起挡了（见类注释）→ 64 格。 */
    private static final double STALE_STATE_SQR = 4096.0;

    /* ---------------- 原版拴绳的几何常数（见类注释） ---------------- */

    /** 整根绳分多少段：原版 {@code MobRenderer.f_174302_} = 24 */
    private static final int ROPE_STEPS = 24;
    /** 丝带宽度（格）：原版两版都是 0.025 */
    private static final float ROPE_WIDTH = 0.025f;
    /** 绳色（早期内部六百七十五：白）。原版写死的是 (0.5, 0.4, 0.3) */
    private static final float ROPE_R = 1.0f;
    private static final float ROPE_G = 1.0f;
    private static final float ROPE_B = 1.0f;
    /** 原版那层"隔一段暗一档"的编织明暗：暗档 */
    private static final float ROPE_SHADE_DARK = 0.7f;
    /** 【早期内部六百七十六】水平投影短于这个（格）就按"直上直下"处理：改用三片围绳轴的带子 */
    private static final float ROPE_MIN_HORIZONTAL = 0.15f;
    /** 【早期内部六百七十六】拖曳弯曲：她的水平位移 × 这个系数 = 中段被拽出去的格数 */
    private static final float ROPE_DRAG_K = 1.0f;
    /** 拖曳弯曲上限（格）：再快也不让它比绳长还夸张 */
    private static final float ROPE_DRAG_MAX = 0.8f;
    /** 拖曳弯曲的帧间平滑（0~1，越小越"软"） */
    private static final float ROPE_DRAG_SMOOTH = 0.25f;
    /**
     * 【早期内部六百七十七】牵绳档的"绳长"（格）：原版拴绳闭区间那个余量
     * （{@code PathfinderMob} 里 {@code float $$5 = 2.0f}——被拴的生物走到离持有者 2 格处就算到位）。
     * 用来判"这根绳此刻是绷紧的还是松的"：<b>绷紧 = 直线</b>（拉扯感就来自那个"绷直"），
     * 松弛了才允许中段被拖出弧度。悬挂档的绳长就是悬挂距离本身（{@code hangFor}）。
     */
    private static final double ROPE_LEASH_REST = 2.0;

    /** 每根绳子的拖曳偏移（女仆实体 id → {x,z}）；她不在挂载表里就清掉 */
    private static final Map<Integer, float[]> DRAG = new HashMap<>();

    private GunnerTetherClient() {
    }

    public static void ensureRegistered() {
        if (!registered) {
            registered = true;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(GunnerTetherClient.class);
        }
    }

    /* ---------------- 服务端状态入口（由 GunnerTetherNetworking 调用） ---------------- */

    /** 相位同步（{@code state} 见 {@code GunnerTetherManager.ST_*}；riderId &lt; 0 = 没挂） */
    public static void onSync(int maidId, int riderId, int state) {
        ensureRegistered();
        if (riderId < 0) {
            com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.remove(maidId);
            com.maidsmart.combat.GunnerTetherManager.SYNCED_LEASH.remove(maidId);
        } else {
            com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.put(maidId, riderId);
            if (state == com.maidsmart.combat.GunnerTetherManager.ST_LEASH) {
                com.maidsmart.combat.GunnerTetherManager.SYNCED_LEASH.add(maidId);
            } else {
                com.maidsmart.combat.GunnerTetherManager.SYNCED_LEASH.remove(maidId);
            }
        }
    }

    public static void clear() {
        com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.clear();
        com.maidsmart.combat.GunnerTetherManager.SYNCED_LEASH.clear();
        DRAG.clear();
    }

    /* ---------------- 事件 ---------------- */

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onLoggingOut(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onRender(net.minecraftforge.client.event.RenderLevelStageEvent event) {
        if (com.maidsmart.compat.SodiumIrisGuard.coreOverlayBlocked()) {
            return;
        }

        if (com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.isEmpty()) {
            return;
        }
        if (event.getStage() != net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TETHER_ENABLE.get()) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null) {
            return;
        }
        Vec3 camera = event.getCamera().m_90583_();
        PoseStack pose = event.getPoseStack();
        float pt = event.getPartialTick();
        try {
            MultiBufferSource buffers = mc.m_91269_().m_110104_();
            for (Map.Entry<Integer, Integer> e : com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.entrySet()) {
                Entity maid = mc.f_91073_.m_6815_(e.getKey());
                Entity rider = mc.f_91073_.m_6815_(e.getValue());
                if (!(maid instanceof EntityMaid) || !(rider instanceof Player)) {
                    continue;
                }
                // 【早期内部六百七十三 / 六百七十四】牵绳档玩家不是乘客（那正是最该看到绳子的时候）；
                //  悬挂档必须是乘客（不是 = 原版乘客同步已断，等下一次相位包修正）。
                //  判据来自服务端相位，不猜；解绑/翻档都会重发包，所以不会留残影，
                //  下面那道过期判据本身也把过期状态挡在外面。
                boolean leash = com.maidsmart.combat.GunnerTetherManager.SYNCED_LEASH.contains(e.getKey());
                if (!leash && !maid.m_20363_(rider)) {
                    continue;
                }
                // 【早期内部.4】过期判据量到**锚点**（她骑着载具时锚点是那台载具）——与绳子实际两端一致
                net.minecraft.world.entity.Entity anchor =
                        com.maidsmart.combat.GunnerTetherManager.anchorOf((EntityMaid) maid);
                if (anchor == null) {
                    anchor = maid;
                }
                if (anchor.m_20238_(rider.m_20182_()) > STALE_STATE_SQR) {
                    continue;
                }
                drawRope(pose, buffers, camera, (EntityMaid) maid, rider, pt, leash);
            }
            // 已经不在挂载表里的拖曳状态一并清掉（别按实体 id 一直囤）
            // 【早期内部.4】DRAG 现在按**锚点 id** 记账（见 dragFor），所以两个 id 都留着：
            //  锚点可能是女仆本人、也可能是她骑的载具。
            if (DRAG.size() > com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.size() * 2) {
                DRAG.keySet().removeIf(id -> {
                    if (com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.containsKey(id)) {
                        return false; // 她自己就是锚点
                    }
                    net.minecraft.world.entity.Entity e2 =
                            mc.f_91073_ == null ? null : mc.f_91073_.m_6815_(id);
                    return !(e2 instanceof EntityMaid m2)
                            || !com.maidsmart.combat.GunnerTetherManager.SYNCED_PAIRS.containsKey(m2.m_19879_());
                });
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("GunnerTetherClient", ignored);
        }
    }

    /* ---------------- 绳子几何（照原版拴绳：24 段 × 两趟三角带） ---------------- */

    /**
     * 她的腰 → 他的手，画一根原版拴绳同款的丝带（几何与配色见类注释）。
     * <p>坐标系：这个阶段（AFTER_TRANSLUCENT_BLOCKS）的 PoseStack 原点是**相机**，所以先把
     * 原点平移到绳子的起点（相对相机），顶点坐标就写成相对起点的差值——与旧版把两端都减掉
     * 相机位置是同一件事，只是这样能做原版那套"以起点为原点"的几何。
     * <p>【早期内部六百七十六】两端都按帧插值（{@code Mth.lerp(partialTick, xo, getX())}，同原版），
     * 宽度方向与拖曳弯曲见类注释那三条根因。 <p>【早期内部六百七十七】拖曳弯曲加了"绷紧度"这一层：<b>绷紧的绳子是直线</b>（玩家要的拉扯感 就是"绳子绷直了在拽她"），只有松弛时中段才被拖出弧度；拖曳的来源也从"她的绝对速度"改成 "她相对这位玩家的速度"——两个人一起飞的时候绳子不该弯（旧版那一条是物理上错的）。
     */
    private static void drawRope(PoseStack pose, MultiBufferSource buffers, Vec3 camera,
                                EntityMaid maid, Entity rider, float pt, boolean leash) {
        // 【早期内部.4】绳子的"她那一端"挂在**锚点**上：她骑着载具时锚点是那台载具。
        net.minecraft.world.entity.Entity anchor =
                com.maidsmart.combat.GunnerTetherManager.anchorOf(maid);
        if (anchor == null) {
            anchor = maid;
        }
        double ax = lerp(anchor.f_19854_, anchor.m_20185_(), pt);
        double ay = lerp(anchor.f_19855_, anchor.m_20186_(), pt);
        double az = lerp(anchor.f_19856_, anchor.m_20189_(), pt);
        // 锚点是载具时，绳子系在**载具身上**（它的中心就够）
        double top = anchor == maid ? 0.75 : anchor.m_20206_() * 0.5;
        Vec3 a = new Vec3(ax, ay + top, az);
        Vec3 b = new Vec3(lerp(rider.f_19854_, rider.m_20185_(), pt),
                lerp(rider.f_19855_, rider.m_20186_(), pt) + rider.m_20192_() * 0.85,
                lerp(rider.f_19856_, rider.m_20189_(), pt));
        float dx = (float) (b.f_82479_ - a.f_82479_);
        float dy = (float) (b.f_82480_ - a.f_82480_);
        float dz = (float) (b.f_82481_ - a.f_82481_);
        // 两端锚点的实际距离（格）：直接由三个差值算，不依赖任何版本的 Vec3.distanceTo 名字
        float dist = (float) Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
        float[] drag = dragFor(anchor, rider, leash, dist, maid);
        pose.m_85836_();
        try {
            pose.m_85837_(a.f_82479_ - camera.f_82479_, a.f_82480_ - camera.f_82480_,
                    a.f_82481_ - camera.f_82481_);
            VertexConsumer vc = buffers.m_6299_(RenderType.m_110475_());
            Matrix4f mat = pose.m_85850_().m_252922_();
            int blockA = brightness(anchor, a, true);
            int blockB = brightness(rider, b, true);
            int skyA = brightness(anchor, a, false);
            int skyB = brightness(rider, b, false);
            // 宽度方向：水平投影够长 → 原版口径（其垂线，单位向量）；近 vertical → 三片围绳轴一圈
            double hl = Math.sqrt((double) dx * dx + (double) dz * dz);
            boolean upright = hl < (double) ROPE_MIN_HORIZONTAL;
            int planes = upright ? 3 : 1;
            float baseX = upright ? 1.0f : (float) (dz / hl);
            float baseZ = upright ? 0.0f : (float) (dx / hl);
            float half = ROPE_WIDTH / 2.0f;
            for (int p = 0; p < planes; p++) {
                double ang = (Math.PI / 3.0) * p;
                float cs = (float) Math.cos(ang);
                float sn = (float) Math.sin(ang);
                float ox = (baseX * cs - baseZ * sn) * half;
                float oz = (baseX * sn + baseZ * cs) * half;
                for (int i = 0; i <= ROPE_STEPS; i++) {
                    addVertexPair(vc, mat, dx, dy, dz, blockA, blockB, skyA, skyB,
                            ROPE_WIDTH, ROPE_WIDTH, ox, oz, drag, i, false);
                }
                for (int i = ROPE_STEPS; i >= 0; i--) {
                    addVertexPair(vc, mat, dx, dy, dz, blockA, blockB, skyA, skyB,
                            ROPE_WIDTH, 0.0f, ox, oz, drag, i, true);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("GunnerTetherClient", ignored);
        } finally {
            pose.m_85849_();
        }
    }

    /**
     * 原版 {@code MobRenderer.m_174307_} 的逐字搬运（只改了颜色、加了拖曳弯曲）：
     * 第 {@code step} 段的一对顶点。
     *
     * @param h1 第一趟 = 丝带厚（0.025），第二趟 = 0
     * @param h2 第一趟 = 丝带厚（0.025），第二趟 = 0.025（两趟错开半格厚 → 扭着的那条丝带）
     * @param drag 拖曳偏移 {x,z}：按 {@code 4f(1-f)} 包络叠在中段上，两端严格为 0
     */
    private static void addVertexPair(VertexConsumer vc, Matrix4f mat, float dx, float dy, float dz,
                                      int blockA, int blockB, int skyA, int skyB,
                                      float h1, float h2, float ox, float oz, float[] drag,
                                      int step, boolean second) {
        float f = (float) step / (float) ROPE_STEPS;
        int light = LightTexture.m_109885_(lerpInt(f, blockA, blockB), lerpInt(f, skyA, skyB));
        float shade = step % 2 == (second ? 1 : 0) ? ROPE_SHADE_DARK : 1.0f;
        float r = ROPE_R * shade;
        float g = ROPE_G * shade;
        float bl = ROPE_B * shade;
        float bow = 4.0f * f * (1.0f - f);
        float x = dx * f + drag[0] * bow;
        // 原版那条"绷着的绳"：两端之间不是直线，往上够是 f²、往下垂是 1-(1-f)²
        float y = dy > 0.0f ? dy * f * f : dy - dy * (1.0f - f) * (1.0f - f);
        float z = dz * f + drag[1] * bow;
        // 原版两个顶点的竖直错开顺序：v1 = y + h2、v2 = y + h1 - h2（早期内部六百七十六 对着反编译源码核过）
        vc.m_252986_(mat, x - ox, y + h2, z + oz).m_85950_(r, g, bl, 1.0f).m_85969_(light).m_5752_();
        vc.m_252986_(mat, x + ox, y + h1 - h2, z - oz).m_85950_(r, g, bl, 1.0f).m_85969_(light).m_5752_();
    }

    /**
     * <p>【六百七十六】目标值 = 她的水平位移 × {@link #ROPE_DRAG_K}：她朝哪边走，绳子中段就被拖到
     * 反方向去（同"绳被拽着走"）。她悬停时目标归零，绳子靠平滑自己收直。
     * <p>【六百七十七 两处修正】
     * <ol>
     *   <li><b>改用相对速度</b>（她 − 这位玩家）：两个人一起飞的时候相对速度为 0，
     *       绳子不该弯。旧版用她的绝对速度，于是"你俩并排飞"也会把绳子拽弯——物理上是错的。</li> <li><b>乘上"松弛度"</b>：绳长 {@code rest} 见 {@link #ROPE_LEASH_REST}（牵绳档 2 格、 悬挂档 = 悬挂距离）。两端实际距离 ≥ 绳长 = <b>绷紧 → 直线</b>（玩家要的拉扯感就是 "绷直"），只有距离短于绳长（绳松了）才按剩多少松弛给多少弧度。</li> </ol> @param dist 两端锚点的实际距离（格，已按帧插值的两个点）
     */
    private static float[] dragFor(Entity anchor, Entity rider, boolean leash, float dist,
                                   EntityMaid maid) {
        int id = anchor.m_19879_();
        float[] cur = DRAG.get(id);
        if (cur == null) {
            cur = new float[] {0.0f, 0.0f};
            DRAG.put(id, cur);
        }
        double rest = leash ? ROPE_LEASH_REST
                : Math.max(0.1, com.maidsmart.combat.GunnerTetherManager.hangFor(maid));
        float slack = (float) clamp((rest - dist) / rest, 0.0, 1.0); // 1 = 完全松弛、0 = 绷紧
        float k = ROPE_DRAG_K * slack;
        float vx = (float) ((anchor.f_19854_ - anchor.m_20185_()) - (rider.f_19854_ - rider.m_20185_()));
        float vz = (float) ((anchor.f_19856_ - anchor.m_20189_()) - (rider.f_19856_ - rider.m_20189_()));
        float tx = clamp(vx * k, ROPE_DRAG_MAX);
        float tz = clamp(vz * k, ROPE_DRAG_MAX);
        cur[0] += (tx - cur[0]) * ROPE_DRAG_SMOOTH;
        cur[1] += (tz - cur[1]) * ROPE_DRAG_SMOOTH;
        return cur;
    }

    private static float clamp(float v, float lim) {
        return v > lim ? lim : (v < -lim ? -lim : v);
    }

    /** 把 v 夹进 [lo, hi]（早期内部六百七十七：松弛度那一处用） */
    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** 原版 {@code Mth.lerp(partialTick, o, now)}（按帧插值：绳子的两端要跟渲染位置对得上） */
    private static double lerp(double from, double to, float pt) {
        return Mth.m_14139_((double) pt, from, to);
    }

    /** 某个世界坐标处的光照（block=true 取方块光、false 取天空光）——同原版拴绳两端各取一份 */
    private static int brightness(Entity entity, Vec3 p, boolean block) {
        try {
            net.minecraft.world.level.Level lvl = entity.m_9236_();
            BlockPos pos = new BlockPos((int) Math.floor(p.f_82479_), (int) Math.floor(p.f_82480_),
                    (int) Math.floor(p.f_82481_));
            return lvl.m_45517_(block ? LightLayer.BLOCK : LightLayer.SKY, pos);
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("GunnerTetherClient", t); return 15;
        }
    }

    /** 原版 {@code Mth.lerp(f, a, b)} 的整数版（光照插值用） */
    private static int lerpInt(float f, int a, int b) {
        return (int) (a + (b - a) * f);
    }
}
