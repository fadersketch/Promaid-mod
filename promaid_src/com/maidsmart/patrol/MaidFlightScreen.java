package com.maidsmart.patrol;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 手持巡逻航图**右击自己的女仆**打开的面板：这只女仆能不能飞、书里的目标点、以及"中键临时目标"。
 *
 * <p>与 {@link PatrolChartScreen} 分工：那边编辑"书"（轨道/目标点），这边只发"这一只此刻往哪飞"
 * 的指令。能不能飞与原因全部由服务端在开屏包里算好（{@code flyBlockedReason}），界面只显示，
 * 点了之后服务端还会再判一遍（界面永远不是可信来源）。
 *
 * <p>右击解除：点「中键设置临时目标」后界面关闭、进入世界里的绿色瞄准态；此时**右键** =
 * 退出瞄准 + 解除她这一趟飞行指令（服务端 {@code cancelAim}）。
 */
public class MaidFlightScreen extends Screen {

    private static final int PER_PAGE = 6;

    private final String maidId;
    private final String maidName;
    private final boolean canFly;
    private final String reason;
    private final boolean offHand;
    private final PatrolBook book;
    private final String playerDim;
    private int page;

    public MaidFlightScreen(String maidId, String maidName, boolean canFly, String reason,
                            boolean offHand, CompoundTag bookTag, String playerDim) {
        super(Component.m_237113_("飞行指令 · " + maidName));
        this.maidId = maidId == null ? "" : maidId;
        this.maidName = maidName == null ? "" : maidName;
        this.canFly = canFly;
        this.reason = reason == null ? "" : reason;
        this.offHand = offHand;
        this.book = PatrolBook.loadBare(bookTag);
        this.playerDim = playerDim == null ? "" : playerDim;
    }

    /** 服务端开屏包 → 客户端开界面（{@code Screen} 只在客户端专类里开） */
    public static void accept(String maidId, String maidName, boolean canFly, String reason,
                              boolean offHand, CompoundTag bookTag, String playerDim) {
        try {
            Minecraft mc = Minecraft.m_91087_();
            if (mc == null) {
                return;
            }
            mc.m_91152_(new MaidFlightScreen(maidId, maidName, canFly, reason, offHand,
                    bookTag, playerDim));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidFlightScreen", ignored);
        }
    }

    @Override
    protected void m_7856_() {
        int cx = this.f_96543_ / 2;
        addButton("§7关闭", cx - 50, this.f_96544_ - 30, 100, 20, b -> this.m_7379_());
        if (canFly) {
            addButton("§9◎ 用中键设置临时目标", cx - 90, this.f_96544_ - 56, 180, 20,
                    b -> tempAim());
        }
        List<PatrolTarget> list = book.targets();
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        int from = page * PER_PAGE;
        int y = 66;
        for (int i = 0; i < PER_PAGE && from + i < list.size(); i++) {
            PatrolTarget t = list.get(from + i);
            boolean sameDim = t.dimension().isEmpty() || t.dimension().equals(playerDim);
            final boolean ok = sameDim;
            Button btn = addButton((ok ? "§a✈ " : "§8✈ ") + label(t), cx - 150, y + i * 22,
                    300, 20, b -> fly(t, ok));
            btn.f_93623_ = canFly && sameDim;
        }
        if (pages > 1) {
            addButton("§7◀", cx - 150, this.f_96544_ - 80, 24, 18, b -> {
                page = Math.max(0, page - 1);
                rebuild();
            });
            addButton("§7▶", cx + 126, this.f_96544_ - 80, 24, 18, b -> {
                page = Math.min(pages - 1, page + 1);
                rebuild();
            });
        }
    }

    private void rebuild() {
        this.m_169413_(); // clearWidgets
        this.m_7856_();
    }

    private String label(PatrolTarget t) {
        return t.displayName() + " §7(" + (int) Math.floor(t.x()) + ", "
                + (int) Math.floor(t.y()) + ", " + (int) Math.floor(t.z()) + ")";
    }

    private void fly(PatrolTarget t, boolean sameDim) {
        if (!canFly || !sameDim) {
            return;
        }
        PatrolNetworking.CHANNEL.sendToServer(new PatrolNetworking.FlyMaidToTargetPacket(
                maidId, t.id(), offHand));
        this.m_7379_();
    }

    /** 进入"中键锁方块"的临时目标态（绑定这只女仆）；右键 = 退出并解除飞行指令 */
    private void tempAim() {
        PatrolNetworking.CHANNEL.sendToServer(new PatrolNetworking.TempTargetPacket(
                offHand, PatrolNetworking.TempTargetPacket.OP_START,
                PatrolNetworking.TempTargetPacket.MODE_TEMP, maidId, 0, 0, 0));
        PatrolTempTargetClient.setAimMode(PatrolMarking.TEMP_TARGET_MODE);
        PatrolTempTargetClient.setAiming(true);
        this.m_7379_();
    }

    private Button addButton(String label, int x, int y, int w, int h, Button.OnPress onPress) {
        Button b = Button.m_253074_(Component.m_237113_(label), onPress)
                .m_252987_(x, y, w, h).m_253136_();
        this.m_142416_(b);
        return b;
    }

    @Override
    public void m_88315_(GuiGraphics g, int mx, int my, float pt) {
        this.m_280039_(g);
        super.m_88315_(g, mx, my, pt);
        int cx = this.f_96543_ / 2;
        g.m_280137_(this.f_96547_, "§b女仆飞行指令 · §f" + maidName, cx, 12, 0xFFFFFF);
        g.m_280137_(this.f_96547_,
                canFly ? "§a✦ 满足飞行条件（扫帚 / 载具 / 鞘翅任一）"
                        : "§c✖ 不能飞：" + reason,
                cx, 34, 0xFFFFFF);
        g.m_280137_(this.f_96547_, "§7选目标点让她飞过去；或用中键对着方块放临时目标",
                cx, 50, 0xAAAAAA);
        if (book.targets().isEmpty()) {
            g.m_280137_(this.f_96547_, "§7这本航图里还没有目标点（回航图·目标点页添加）",
                    cx, 84, 0xAAAAAA);
        }
        int pages = Math.max(1, (book.targets().size() + PER_PAGE - 1) / PER_PAGE);
        if (pages > 1) {
            g.m_280137_(this.f_96547_, "§7第 " + (page + 1) + "/" + pages + " 页",
                    cx, this.f_96544_ - 75, 0xAAAAAA);
        }
        g.m_280137_(this.f_96547_, "§8右键 = 解除临时目标与飞行指令",
                cx, this.f_96544_ - 14, 0x888888);
    }
}
