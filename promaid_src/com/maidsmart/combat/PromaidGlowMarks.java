package com.maidsmart.combat;

/**
 * R1380：本模组**自己打上去的发光**名单——发光描边要不要染金的唯一判据。
 *
 * <p>【为什么要有这张表】{@code MaidGlowGoldMixin} 改的是 {@code Entity.getTeamColor()}，
 * 原版描边的颜色**只有这一个来源**；判据若写成"任何发光的女仆"就会连别的来源一起染：
 * 光灵箭射中、别的模组的透视/标记、本模组给友军的临时高亮……那些都该是原版白边。
 *
 * <p>【谁能进这张表】只有**本模组物品**主动打上去的那几道光标：武装拴绳的待起飞标记、
 * 骑乘指挥棒的选中/绑定标记。服务端 {@link PromaidGlowNetworking} 在打标记/撤标记时
 * 把 id 广播给正在追踪她的客户端，写在这里；{@code MaidGlowGoldMixin} 只查这一张表。
 *
 * <p>客户端单线程访问（网络包都进 {@code enqueueWork} 的主线程），所以不加锁。
 * 换世界 / 断线时由 {@code PromaidGlowClient} 清空——实体 id 是按存档会话分配的，
 * 留着会被新实体误认。
 */
public final class PromaidGlowMarks {

    private static final it.unimi.dsi.fastutil.ints.IntSet MARKED =
            new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    private PromaidGlowMarks() {
    }

    public static void mark(int entityId) {
        MARKED.add(entityId);
    }

    public static void unmark(int entityId) {
        MARKED.remove(entityId);
    }

    public static boolean isMarked(int entityId) {
        return MARKED.contains(entityId);
    }

    public static void clear() {
        MARKED.clear();
    }
}
