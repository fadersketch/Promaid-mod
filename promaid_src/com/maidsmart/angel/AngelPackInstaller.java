package com.maidsmart.angel;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * R1409：模型包落地器。
 *
 * <p>模型包 → {@code 游戏目录/tlm_custom_pack/promaid_angel-1.0.0/}：女仆框架 的
 * {@code CustomPackLoader} 只扫描游戏目录下的 tlm_custom_pack 文件夹（javap 实证），
 * jar 里自带的资源它不看，所以每次启动覆盖复制（模组更新自动跟进）。
 */
public final class AngelPackInstaller {

    private static final String PACK_RESOURCE_ROOT =
            "/assets/maid_smart/tlm_custom_pack/promaid_angel-1.0.0/";
    private static final String[] PACK_FILES = {
            "pack.mcmeta",
            "assets/maid_smart/maid_model.json",
            "assets/maid_smart/lang/en_us.lang",
            "assets/maid_smart/lang/zh_cn.lang",
            "assets/maid_smart/models/entity/bullet_angel_maid.json",
            "assets/maid_smart/animation/bullet_angel_maid.gear.animation.json",
            "assets/maid_smart/textures/entity/bullet_angel_maid.png",
            "assets/maid_smart/textures/maid_icon.png",
    };

    private AngelPackInstaller() {
    }

    public static void install() {
        installPack();
    }

    private static void installPack() {
        try {
            Path target = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get()
                    .resolve("tlm_custom_pack").resolve("promaid_angel-1.0.0");
            int written = 0;
            for (String rel : PACK_FILES) {
                Path out = target.resolve(rel);
                try (InputStream in = AngelPackInstaller.class.getResourceAsStream(PACK_RESOURCE_ROOT + rel)) {
                    if (in == null) {
                        continue;
                    }
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    written++;
                }
            }
            com.maidsmart.tool.PromaidLog.log("模型包",
                    "枪弹天使皮肤包已就位（" + written + " 个文件）：" + target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelPackInstaller", t);
        }
    }
}
