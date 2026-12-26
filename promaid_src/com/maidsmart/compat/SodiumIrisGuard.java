package com.maidsmart.compat;

/**
 * 【R1266】性能优化模组 系 / 光影系在场时，本模组的世界空间叠加层一律停画。
 * <p>粉丝反馈：巡逻航图的"空气标记"会和 BW 手杖的创造空气预设、Create 撞在一起，空气方块被
 * 画错，Iris / 性能优化模组 直接报错到近似坏档。根因不是标记数据，而是我们在
 * {@code RenderLevelStageEvent} 里自建的顶点批次（{@code debugQuads / debugFilledBox}、
 * 以及共用 BufferSource 上的 {@code endBatch}）——那套东西假设了原版渲染管线，
 * 换了 性能优化模组 的区块渲染器或 Iris 的着色器程序就没有对应的 program，画出来的就是"错误的空气方块"。
 * <p>宁可少画一层叠加（标记/预览），也不能让人坏档。GUI、命令、巡逻本身全不受影响。
 * <p>R1538：巡逻航图（轨道 / 标记 / 目标点）改为**豁免**——它只走核心 RenderType，
 * 玩家明确要求"航图必须看得见"；其余世界叠加层仍按本条停画。
 */
public final class SodiumIrisGuard {

    private static Boolean blocked;
    private static Boolean shaderPack;
    private static boolean logged;

    private SodiumIrisGuard() {
    }

    /** true = 这个环境里有性能优化模组 / 光影（叠加层按下面的分类决定停不停）。 */
    public static boolean worldOverlayBlocked() {
        if (blocked == null) {
            blocked = detect();
        }
        return blocked;
    }

    /**
     * R1712：核心 RenderType（LINES / DEBUG_QUADS / leash）的叠加层在光影环境下是否还画。
     * <p>这几层只是线框和薄片，Iris / Sodium 的管线本来就有对应程序（巡逻航图 R1538 起一直这么画，
     * 没有出过问题）；真正会画错的只有实心填充层。默认按配置开，配置关掉就回到 R1266 的一刀切。
     */
    public static boolean coreOverlayBlocked() {
        if (!worldOverlayBlocked()) {
            return false;
        }
        return !com.maidsmart.config.MaidSmartConfig.MISC_OVERLAY_UNDER_SHADERS.get();
    }

    /**
     * R2031：Iris / Oculus 光影模组在场时，本模组自定义核心 shader（maid_smart:angel_hymn）
     * 的顶点批次在光影包下可能被替换而不显示；天使法术与霜翼特效改为回退到核心
     * RenderType（debugQuads + 图集精灵）。只探测模组是否加载，不读写第三方模组内部状态。
     */
    public static boolean shaderPackLoaded() {
        if (shaderPack == null) {
            try {
                var mods = net.minecraftforge.fml.ModList.get();
                shaderPack = mods.isLoaded("iris") || mods.isLoaded("oculus");
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("SodiumIrisGuard", ignored);
                shaderPack = false;
            }
        }
        return shaderPack;
    }

    /** R1479：建造/索引石预览的实心填充是否停画。
     *  线框仍走 RenderType.LINES；只把 debugFilledBox 这一层降级，
     *  避免 R1266 记录的自建顶点/共用 endBatch 与光影管线冲突。 */
    public static boolean fillOverlayBlocked() {
        return worldOverlayBlocked();
    }

    private static boolean detect() {
        try {
            var mods = net.minecraftforge.fml.ModList.get();
            boolean hit = mods.isLoaded("sodium") || mods.isLoaded("embeddium")
                    || mods.isLoaded("rubidium") || mods.isLoaded("iris")
                    || mods.isLoaded("oculus");
            if (hit && !logged) {
                logged = true;
                com.maidsmart.tool.PromaidLog.log("兼容",
                        "检测到 Sodium/Embeddium/Iris：线框类叠加层（天使轨迹、浮游炮红线、"
                                + "放置描边、飞行轨迹）按「光影下仍显示叠加层」开关决定；"
                                + "实心填充（投弹落点高亮、建造/索引石预览填充）一律停画；"
                                + "GUI、命令与女仆行为不受影响");
            }
            return hit;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SodiumIrisGuard", ignored);
            return false;
        }
    }
}
