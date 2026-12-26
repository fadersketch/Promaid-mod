package com.maidsmart.angel;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * R2078：阿瓦契尔 TaCZ 枪包落地器（NeoForge 1.21.1 镜像）。
 *
 * <p>TaCZ 的 {@code GunPackLoader} 只扫描 {@code 游戏目录/tacz} 下的文件夹与 zip，
 * jar 内资源不在扫描范围，因此每次启动把内置枪包覆盖复制到
 * {@code 游戏目录/tacz/promaid_avachiel/}。枪包只注册 {@code avachiel:avachiel}
 * 狙击枪的数据 / 姿势 / 开镜；模型替换与开火效果由 Promaid 自己接管。
 */
public final class AvachielPackInstaller {

    private static final String PACK_RESOURCE_ROOT =
            "/assets/maid_smart/tacz_pack/promaid_avachiel/";
    /** 与 promaid_src_neo/assets/maid_smart/tacz_pack/promaid_avachiel 下的实际文件一一对应。 */
    private static final String[] PACK_FILES = {
            "gunpack.meta.json",
            "assets/avachiel/display/attachments/scope_avachiel_display.json",
            "assets/avachiel/display/guns/avachiel_display.json",
            "assets/avachiel/gunpack_info.json",
            "assets/avachiel/lang/en_us.json",
            "assets/avachiel/lang/zh_cn.json",
            "assets/avachiel/tacz_sounds/avachiel/shoot.ogg",
            "assets/avachiel/tacz_sounds/avachiel/shoot_3p.ogg",
            "assets/avachiel/textures/gun/hud/avachiel.png",
            "assets/avachiel/textures/gun/slot/avachiel.png",
            "assets/avachiel/textures/pack.png",
            "data/avachiel/data/attachments/scope_avachiel_data.json",
            "data/avachiel/data/guns/avachiel_data.json",
            "data/avachiel/index/attachments/scope_avachiel.json",
            "data/avachiel/index/guns/avachiel.json",
            "data/avachiel/recipes/gun/avachiel.json",
            "compat_1_21_1/data/avachiel/recipe/gun/avachiel.json",
    };

    /** R2083：旧版本写入过的废弃路径，安装时清理，避免 1.21.1 转换器看到新旧配方并存。 */
    private static final String[] LEGACY_FILES = {
            "data/avachiel/recipe/gun/avachiel.json",
            "assets/avachiel/geo_models/gun/avachiel_geo.json",
            "assets/avachiel/geo_models/attachment/scope_avachiel_geo.json",
            "assets/avachiel/geo_models/attachment/lod/scope_avachiel.json",
            "assets/avachiel/textures/gun/uv/avachiel.png",
            "assets/avachiel/textures/attachment/uv/scope_avachiel.png",
            "assets/avachiel/textures/attachment/lod/scope_avachiel.png",
    };

    private AvachielPackInstaller() {
    }

    public static void install() {
        try {
            Path target = net.neoforged.fml.loading.FMLPaths.GAMEDIR.get()
                    .resolve("tacz").resolve("promaid_avachiel");
            int cleaned = 0;
            for (String legacy : LEGACY_FILES) {
                try {
                    if (Files.deleteIfExists(target.resolve(legacy))) {
                        cleaned++;
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AvachielPackInstaller.cleanup", t);
                }
            }
            int written = 0;
            for (String rel : PACK_FILES) {
                Path out = target.resolve(rel);
                try (InputStream in = AvachielPackInstaller.class
                        .getResourceAsStream(PACK_RESOURCE_ROOT + rel)) {
                    if (in == null) {
                        continue;
                    }
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    written++;
                }
            }
            com.maidsmart.tool.PromaidLog.log("枪包",
                    "阿瓦契尔 TaCZ 枪包已就位（" + written + "/" + PACK_FILES.length
                            + " 个文件，清理旧文件 " + cleaned + " 个）：" + target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AvachielPackInstaller", t);
        }
    }
}
