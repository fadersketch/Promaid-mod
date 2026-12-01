package com.maidsmart.angel;

/**
 * R1386：本模组自己的上骑放行条。
 *
 * <p>枪弹天使对外来的一切「把她按到什么东西上」的机制一律 return false（船 / 坐垫 /
 * 别家扫帚 / 强制上台的方块实体……），但本模组自己的机制（骑乘指挥棒配对、
 * 钓鱼坐垫、携载传送的落座还原）要照常工作——这些入口在 {@code startRiding} 之前
 * {@code begin()}，{@code finally} 里 {@code end()}，窗口内放行。
 */
public final class AngelRidePermit {

    private static int permit;

    private AngelRidePermit() {
    }

    /** 开一张放行条（紧贴 startRiding 之前调用） */
    public static void begin() {
        permit++;
    }

    /** 关掉放行条（finally 里调用，与 begin 严格配对） */
    public static void end() {
        if (permit > 0) {
            permit--;
        }
    }

    /** 当前是否在本模组自己的放行窗口内 */
    public static boolean isAllowed() {
        return permit > 0;
    }
}
