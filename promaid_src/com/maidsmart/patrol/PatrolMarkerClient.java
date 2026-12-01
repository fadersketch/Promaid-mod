package com.maidsmart.patrol;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * <p>──
 * 「Shift加中键，还是以玩家当前所在的位置作为标记的点，这个操作太反人类了。应该改成直接拿着此物品
 * 进行中键的时候就算记一个标记。」+「如果你没有点击这个开始标记这个方式，那么你使用中键是没有
 * 任何用处的。也就是说，你只是一开始就把巡逻航图拿在手上中键是没用的。」
 * <p>── 【早期内部.2 关键修复】为什么不能靠 {@code InteractionKeyMappingTriggered} ──
 * 中键（取方块）那个事件是 NeoForge 挂在 {@code Minecraft.pickBlock()} **里面**的，而
 * {@code pickBlock()} 第一行就是（javap 反编译实证）：
 * <pre>
 *   if (hitResult == null || hitResult.getType() == HitResult.Type.MISS) return;   ← 事件根本没机会发
 *   if (ClientHooks.onClickInput(2, options.keyPickItem, MAIN_HAND).isCanceled()) return;
 * </pre>
 * 也就是说：**准星指着空气/天空时按中键，事件压根不触发**——玩家"开着创造模式飞在空中按中键"
 * 正是这种情况（实测日志：站在地上看着方块按那一次成功记下了标记，天上怎么按都没有任何反应）。 所以手势改成**自己取按键**：在 {@code ClientTickEvent.Pre}（早于本拍的 {@code handleKeybinds()}， 见 javap：tick() 里 fireClientTickPre 在偏移 10、handleKeybinds 在 366）里 {@code consumeClick()} 掉中键——拿航图时这一下就完全是我们的，原版取方块不会发生； 没拿航图时一个字节都不碰，原版照旧。 <p>⇒ 两条规矩：<b>① 拿着航图中键＝标记手势</b>（不用潜行，空中地面都行）； <b>② 必须先"开始标记"</b>，否则只回一句提示。落点永远是服务端按玩家自己的位置取的 （客户端发的包里没有坐标，见 {@code PatrolNetworking.MarkPatrolPointPacket}）。 
 */
public final class PatrolMarkerClient {

    /** "还没开始标记"这条提示最多多久说一次（毫秒）——免得玩家连按中键刷屏 */
    private static final long HINT_COOLDOWN = 1500L;
    private static long lastHint;

    private PatrolMarkerClient() {
    }

    /** 由 {@code PromaidClientSetup} 在客户端分支注册 */
    public static void register() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                PatrolMarkerClient::onClientTickPre);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                PatrolMarkerClient::onScreenClick);
    }

    /**
     * 每拍开始（早于原版 {@code handleKeybinds()}）自己取一次中键。见类注释里为什么不能等事件。
     * 1.20.1（Forge）没有 NeoForge 的 ClientTickEvent.Pre，改判 {@code TickEvent.Phase.START}。
     */
    private static void onClientTickPre(
            net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.START) {
            return;
        }
        try {
            Minecraft mc = Minecraft.m_91087_();
            if (mc.f_91074_ == null || mc.f_91080_ != null) {
                return;
            }
            // 没拿巡逻航图：一个字节都不动，中键照旧是原版取方块
            if (!holdingChart(mc)) {
                return;
            }
            boolean pressed = false;
            while (mc.f_91066_.f_92097_.m_90859_()) {
                pressed = true;
            }
            if (!pressed) {
                return;
            }
            // 拿了航图 → 中键这一下归我们（原版取方块不会再发生）
            logPick(mc);
            // 临时目标模式：中键锁的是准星方块（与普通目标点同一个手势）
            if (PatrolTempTargetClient.aiming()) {
                PatrolTempTargetClient.lockAtCrosshair(mc);
                return;
            }
            if (!PatrolPreviewClient.marking()) {
                hintThrottled(mc, "\u00a77中键打标记要先在航图的轨道管理里点「\u00a7a开始标记\u00a77」");
                return;
            }
            PatrolNetworking.CHANNEL.sendToServer(
                    new PatrolNetworking.MarkPatrolPointPacket());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolMarkerClient", ignored);
        }
    }

    /** 每次中键（手持航图那一下）留一行痕：日志搜「巡逻航图」，用来判断"手势到底有没有被识别" */
    private static void logPick(Minecraft mc) {
        try {
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "client 中键被识别 marking="
                    + PatrolPreviewClient.marking()
                    + " onGround=" + mc.f_91074_.m_20096_()
                    + " riding=" + (mc.f_91074_.m_20202_() == null ? "否" : "是")
                    + " 手上=" + (PatrolChartKit.isChart(mc.f_91074_.m_21205_()) ? "主手" : "副手"));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolMarkerClient", ignored);
        }
    }

    /** 节流版动作栏提示（同一条最多 {@link #HINT_COOLDOWN} 毫秒一次，免得连按刷屏） */
    private static void hintThrottled(Minecraft mc, String text) {
        long now = System.currentTimeMillis();
        if (now - lastHint > HINT_COOLDOWN) {
            lastHint = now;
            mc.f_91074_.m_5661_(Component.m_237113_(text), true);
        }
    }


    /**
     * R1638：Xaero 世界地图取点——地图上看得到的地方都能打点（不再受准星距离限制）。
     * 纯反射读 {@code GuiMap} 的鼠标方块字段（可选依赖，探一次缓存；没装就整段静默）。
     * 手势与准星锁定同一个：在「临时目标 / 开始标记」态下，对着地图按鼠标中键＝在该格打点。
     */
    public static void onScreenClick(
            net.minecraftforge.client.event.ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 2) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91074_ == null || mc.f_91073_ == null || event.getScreen() == null) {
            return;
        }
        if (!(PatrolTempTargetClient.aiming() || PatrolPreviewClient.marking())
                || !holdingChart(mc)) {
            return;
        }
        if (!probeXaeroMap() || !xaeroMapClass.isInstance(event.getScreen())) {
            return;
        }
        try {
            int bx = xaeroX.getInt(event.getScreen());
            int by = xaeroY.getInt(event.getScreen());
            int bz = xaeroZ.getInt(event.getScreen());
            Object dim = xaeroDim.get(event.getScreen());
            if (dim != null && !dim.equals(mc.f_91073_.m_46472_())) {
                actionBar(mc, "\u00a7c地图看的是别的维度——切回你所在的维度再取点");
                event.setCanceled(true);
                return;
            }
            if (by < -128 || by > 512) {
                actionBar(mc, "\u00a77这一格还没有高度数据——在地图上挪一格再按中键");
                event.setCanceled(true);
                return;
            }
            PatrolNetworking.CHANNEL.sendToServer(new PatrolNetworking.TempTargetPacket(
                    false, PatrolNetworking.TempTargetPacket.OP_LOCK_MAP, bx, by, bz));
            actionBar(mc, "\u00a7a已从地图取点 (" + bx + ", " + by + ", " + bz + ")");
            event.setCanceled(true);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("PatrolMarkerClient.mapPick", ignored);
        }
    }

    /** 动作栏提示（不节流：地图取点每次都要有明确反馈）。 */
    private static void actionBar(Minecraft mc, String text) {
        try {
            mc.f_91074_.m_5661_(Component.m_237113_(text), true);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolMarkerClient", ignored);
        }
    }

    // ---------------------------------------------------------------- R1638：Xaero 反射（可选依赖）
    /** Xaero 世界地图屏幕类；null = 没装/版本对不上（探一次就定）。 */
    private static Class<?> xaeroMapClass;
    private static java.lang.reflect.Field xaeroX;
    private static java.lang.reflect.Field xaeroY;
    private static java.lang.reflect.Field xaeroZ;
    private static java.lang.reflect.Field xaeroDim;
    private static boolean xaeroProbed;

    /**
     * 探针：Xaero 在渲染地图时把鼠标所在的方块写进这几个字段（javap 实证：
     * {@code mouseBlockPosX/Y/Z} 由相机坐标换算、{@code mouseBlockDim} 取当前查看维度，
     * Y 是地图高度图里的地表高度、无数据时是 32767）。只读不写。
     */
    private static boolean probeXaeroMap() {
        if (xaeroProbed) {
            return xaeroMapClass != null;
        }
        xaeroProbed = true;
        try {
            Class<?> c = Class.forName("xaero.map.gui.GuiMap");
            xaeroX = xaeroField(c, "mouseBlockPosX");
            xaeroY = xaeroField(c, "mouseBlockPosY");
            xaeroZ = xaeroField(c, "mouseBlockPosZ");
            xaeroDim = xaeroField(c, "mouseBlockDim");
            xaeroMapClass = c;
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "Xaero 世界地图取点已就绪");
        } catch (Throwable t) {
            xaeroMapClass = null;
            com.maidsmart.diag.Diag.swallow("PatrolMarkerClient.xaero", t);
        }
        return xaeroMapClass != null;
    }

    private static java.lang.reflect.Field xaeroField(Class<?> c, String name) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static boolean holdingChart(Minecraft mc) {
        try {
            // 【只认主手】打标要的是"此刻手上这件东西"：副手拿着航图不算，切走就当作暂时放下
            return PatrolChartKit.isChart(mc.f_91074_.m_21205_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolMarkerClient", ignored);
            return false;
        }
    }
}
