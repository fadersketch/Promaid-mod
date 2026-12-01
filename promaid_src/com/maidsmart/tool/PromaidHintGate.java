package com.maidsmart.tool;

/**
 * 【R1109】"气泡与系统消息"总开关的判定：关掉时只静默**本模组自己发**的聊天系统消息，
 * 原版与别的模组的消息一律不动。
 *
 * <p>【R1387】判定收紧为「sendSystemMessage 的直接调用帧是不是本模组」：旧版扫全栈，
 * 我们的 tick / 兼容层包着别家代码时会把别家的消息误吞（实机：1.20.1 整包静音）。
 * 天使台词（com.maidsmart.angel.*）是 Boss 的台词，永远不算「提示」。
 * 开关开着（默认）时连栈都不取。
 */
public final class PromaidHintGate {

    private PromaidHintGate() {
    }

    /** 是否应当吞掉这一条系统消息 */
    public static boolean shouldSuppress() {
        try {
            if (com.maidsmart.config.MaidSmartConfig.MISC_PROMAID_HINTS.get()) {
                return false;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidHintGate", ignored);
            return false;
        }
        return fromThisMod();
    }

    /** 直接调用者是不是本模组（R1387 起只看**直接调用帧**，见方法内说明） */
    private static boolean fromThisMod() {
        try {
            for (StackTraceElement e : new Throwable().getStackTrace()) {
                String cls = e.getClassName();
                if (cls.equals("com.maidsmart.tool.PromaidHintGate")
                        || e.getMethodName().startsWith("promaid$")) {
                    continue; // 闸门自己与 mixin handler 的帧
                }
                if (cls.startsWith("com.maidsmart.angel.")) {
                    return false; // 天使台词是 Boss 的台词，不算「提示」——提示开关不吞
                }
                return cls.startsWith("com.maidsmart.");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidHintGate", ignored);
        }
        return false;
    }
}
