package com.maidsmart.dialogue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 【R1179】自定义对话·深度自定义面板（客户端）。
 *
 * <p>列出本模组全部系统文本（i18n 词条表 + 运行时出现过的对话），搜索后逐条重写：
 * 左边是原文，右边输入框写"你要显示成什么"；留空 = 恢复原样。保存后立刻生效
 * （{@link com.maidsmart.i18n.PromaidI18n} 的显示出口每次都会查这张表），并落盘到
 * {@code config/promaid-dialogue.json}。
 *
 * <p>【为什么输入框只建 6 个、不随翻页重建】重建控件会丢焦点：搜索框每敲一个字都得
 * 重新 init 的话，输入光标一下就没了。这里固定 6 行控件，翻页/搜索只换文本与显隐，
 * 翻页前先把当前页的输入收进内存表。
 *
 * <p>【布局按窗口高度自适应】标题、搜索框、两行说明、列表、页脚、按钮各占固定区域；
 * 行高按剩余高度收缩（不小于 17）；原文按像素宽度截断，绝不压进右边输入框。
 */
public class CustomDialogueScreen extends Screen {

    private static final int PER_PAGE = 6;

    private final Screen parent;
    private final List<String> all = CustomDialogue.catalogue();
    private final EditBox[] boxes = new EditBox[PER_PAGE];
    private final String[] rowKeys = new String[PER_PAGE];

    private int page = 0;
    private int listLeft;
    private int listTop;
    private int listWidth;
    private int labelWidth;
    private int rowH = 24;
    private int descY;
    private int footerY;
    private int titleY;
    private EditBox search;
    private String query = "";

    public CustomDialogueScreen(Screen parent) {
        super(Component.m_237113_("自定义对话"));
        this.parent = parent;
    }

    @Override
    protected void m_7856_() {
        this.m_169413_(); // clearWidgets
        int cx = this.f_96543_ / 2;
        this.listWidth = Math.min(680, this.f_96543_ - 40);
        this.listLeft = cx - this.listWidth / 2;
        this.labelWidth = Math.max(110, Math.min(this.listWidth - 88, (int) (this.listWidth * 0.56)));

        boolean compact = this.f_96544_ < 300;
        int searchY = compact ? 26 : 34;
        this.descY = compact ? 50 : 60;
        this.titleY = compact ? 8 : 10;
        int listTopBase = compact ? 78 : 92;
        this.footerY = this.f_96544_ - (compact ? 50 : 60);
        int buttonsY = this.f_96544_ - (compact ? 24 : 30);

        int avail = this.footerY - 10 - listTopBase;
        this.rowH = Math.max(17, Math.min(26, avail / PER_PAGE));
        this.listTop = listTopBase;
        if (this.listTop + this.rowH * PER_PAGE > this.footerY - 6) {
            this.listTop = Math.max(64, this.footerY - 6 - this.rowH * PER_PAGE);
        }

        this.search = new EditBox(this.f_96547_, this.listLeft, searchY,
                Math.max(80, this.listWidth - 110), 18, Component.m_237113_("搜索"));
        this.search.m_94199_(120);
        // 先写值、后挂 responder：setValue 会回调 responder
        this.search.m_94144_(this.query);
        this.search.m_94151_(s -> {
            this.harvest();
            this.query = s == null ? "" : s;
            this.page = 0;
            this.refreshRows();
        });
        this.m_142416_(this.search);

        this.m_142416_(Button.m_253074_(Component.m_237113_("保存"), b -> {
            this.harvest();
            CustomDialogue.save();
            this.refreshRows();
        }).m_252987_(this.listLeft + this.listWidth - 100, searchY, 100, 18).m_253136_());
        this.m_142416_(Button.m_253074_(Component.m_237113_("上一页"), b -> {
            if (this.page > 0) {
                this.harvest();
                this.page--;
                this.refreshRows();
            }
        }).m_252987_(cx - 130, buttonsY, 80, 20).m_253136_());
        this.m_142416_(Button.m_253074_(Component.m_237113_("下一页"), b -> {
            if ((this.page + 1) * PER_PAGE < this.filtered().size()) {
                this.harvest();
                this.page++;
                this.refreshRows();
            }
        }).m_252987_(cx + 50, buttonsY, 80, 20).m_253136_());
        this.m_142416_(Button.m_253074_(Component.m_237113_("返回"), b -> {
            this.harvest();
            CustomDialogue.save();
            Minecraft.m_91087_().m_91152_(this.parent);
        }).m_252987_(cx - 40, buttonsY, 80, 20).m_253136_());

        for (int i = 0; i < PER_PAGE; i++) {
            int boxY = this.listTop + i * this.rowH + (this.rowH - 16) / 2;
            EditBox box = new EditBox(this.f_96547_, this.listLeft + this.labelWidth + 8, boxY,
                    Math.max(60, this.listWidth - this.labelWidth - 8), 16,
                    Component.m_237113_("替换为…"));
            box.m_94199_(200);
            this.boxes[i] = box;
            this.m_142416_(box);
        }
        this.refreshRows();
    }

    private List<String> filtered() {
        return CustomDialogue.filter(this.all, this.query);
    }

    /** 把当前页输入框里的内容先收进内存表（翻页/搜索/保存前调用）。 */
    private void harvest() {
        for (int i = 0; i < PER_PAGE; i++) {
            if (this.rowKeys[i] != null) {
                CustomDialogue.setOverride(this.rowKeys[i], this.boxes[i].m_94155_());
            }
        }
    }

    /** 换页/搜索后只换文本与显隐，不重建控件（不丢焦点）。 */
    private void refreshRows() {
        List<String> list = this.filtered();
        int from = this.page * PER_PAGE;
        for (int i = 0; i < PER_PAGE; i++) {
            boolean used = from + i < list.size();
            this.rowKeys[i] = used ? list.get(from + i) : null;
            this.boxes[i].f_93624_ = used; // visible
            this.boxes[i].f_93623_ = used; // active
            if (used) {
                String cur = CustomDialogue.overrideFor(this.rowKeys[i]);
                this.boxes[i].m_94144_(cur == null ? "" : cur);
            } else {
                this.boxes[i].m_94144_("");
            }
        }
    }

    @Override
    public void m_88315_(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.m_280039_(g); // renderBackground（1.20.1 的 Screen.render 不会自动画背景）
        super.m_88315_(g, mouseX, mouseY, partialTick);
        int cx = this.f_96543_ / 2;
        String title = "自定义对话（女仆气泡）";
        g.m_280488_(this.f_96547_, "\u00a7e" + title,
                cx - this.f_96547_.m_92895_(title) / 2, this.titleY, 0xFFFFFF);

        List<String> list = this.filtered();
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        g.m_280488_(this.f_96547_, "\u00a77共 " + list.size() + " 条气泡　第 "
                + (this.page + 1) + " / " + pages + " 页", this.listLeft, this.descY, 0xAAAAAA);
        g.m_280488_(this.f_96547_, "\u00a77左边原文 → 右边写显示内容（留空 = 原样）",
                this.listLeft, this.descY + 12, 0xAAAAAA);

        for (int i = 0; i < PER_PAGE; i++) {
            if (this.rowKeys[i] == null) {
                continue;
            }
            boolean custom = CustomDialogue.overrideFor(this.rowKeys[i]) != null;
            String tag = custom ? "\u00a7a● " : "\u00a78○ ";
            int textY = this.listTop + i * this.rowH + (this.rowH - 9) / 2;
            g.m_280488_(this.f_96547_, tag + trim(this.rowKeys[i], this.labelWidth - 8),
                    this.listLeft, textY, 0xFFFFFF);
        }

        g.m_280488_(this.f_96547_, "\u00a77已重写 " + CustomDialogue.overrideCount() + " 条",
                this.listLeft, this.footerY, 0xAAAAAA);
        g.m_280488_(this.f_96547_, "\u00a77config/promaid-dialogue.json",
                this.listLeft, this.footerY + 11, 0xAAAAAA);
    }

    /** 原文按像素宽度截断，绝不压进右边输入框。 */
    private String trim(String s, int maxWidth) {
        if (s == null) {
            return "";
        }
        String t = s.replace('\n', ' ');
        if (maxWidth <= 0 || this.f_96547_.m_92895_(t) <= maxWidth) {
            return t;
        }
        String ell = "…";
        int cut = t.length();
        while (cut > 0 && this.f_96547_.m_92895_(t.substring(0, cut) + ell) > maxWidth) {
            cut--;
        }
        return t.substring(0, cut) + ell;
    }
}
