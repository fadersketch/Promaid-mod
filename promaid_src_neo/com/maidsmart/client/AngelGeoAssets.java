package com.maidsmart.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import com.github.tartaricacid.touhoulittlemaid.api.event.client.DefaultGeckoAnimationEvent;
import com.github.tartaricacid.touhoulittlemaid.client.resource.GeckoModelLoader;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.file.AnimationFile;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.resource.GeckoLibCache;
import com.maidsmart.diag.Diag;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * R1315：把枪弹天使的 geo、贴图、动画挂进 女仆框架 的模型缓存。
 *
 * <p>女仆框架 每次资源重载都会清空 geo 缓存，所以两条路都留着：① 重载末尾的
 * {@link DefaultGeckoAnimationEvent} 补一次；② 渲染前 {@link #ensureLoaded()} 兜底
 * （缓存里没有就现登记，顺便把 geo/动画的字节数打进日志，出问题时一眼看得出是哪一步没成）。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT)
public final class AngelGeoAssets {
    public static final ResourceLocation MODEL =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "bullet_angel");
    /** R1844：只含三对翼骨的同款模型，殉道之羽的玩家羽翼直接渲染它。 */
    public static final ResourceLocation WINGS_MODEL =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "bullet_angel_wings");
    public static final ResourceLocation ANIMATION =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "bullet_angel.animation");
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "textures/entity/bullet_angel.png");
    /** R1672：幻化风灵（沉睡 / 苏醒 / 追击三段动画）。 */
    public static final ResourceLocation SPIRIT_MODEL =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "wind_spirit");
    public static final ResourceLocation SPIRIT_ANIMATION =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "wind_spirit.animation");
    public static final ResourceLocation SPIRIT_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "textures/entity/wind_spirit.png");

    private static boolean logged;

    private AngelGeoAssets() {
    }

    @SubscribeEvent
    public static void onDefaultGeckoAnimation(DefaultGeckoAnimationEvent event) {
        reload();
    }

    /** 渲染前兜底：缓存里没有模型就现注册一次。 */
    public static void ensureLoaded() {
        if (GeckoLibCache.getInstance().getGeoModels().containsKey(MODEL)
                && GeckoLibCache.getInstance().getGeoModels().containsKey(WINGS_MODEL)
                && GeckoLibCache.getInstance().getGeoModels().containsKey(SPIRIT_MODEL)) {
            return;
        }
        reload();
    }

    /** 资源重载后重新塞模型与动画（女仆框架 已把自己的缓存清空）。 */
    public static void reload() {
        int geoBytes = -1;
        int animBytes = -1;
        try (InputStream geo = open("geo/bullet_angel.geo.json")) {
            if (geo != null) {
                byte[] raw = geo.readAllBytes();
                geoBytes = raw.length;
                GeckoModelLoader.registerGeo(MODEL, new ByteArrayInputStream(raw));
            }
        } catch (Exception e) {
            Diag.swallow("AngelGeoAssets.geo", e);
        }
        try (InputStream wings = open("geo/bullet_angel_wings.geo.json")) {
            if (wings != null) {
                GeckoModelLoader.registerGeo(WINGS_MODEL, new ByteArrayInputStream(wings.readAllBytes()));
            }
        } catch (Exception e) {
            Diag.swallow("AngelGeoAssets.wingsGeo", e);
        }
        try (InputStream anim = open("animation/bullet_angel.animation.json")) {
            if (anim != null) {
                byte[] raw = anim.readAllBytes();
                animBytes = raw.length;
                AnimationFile file = new AnimationFile();
                GeckoModelLoader.mergeAnimationFile(new ByteArrayInputStream(raw), file);
                GeckoModelLoader.registerMaidAnimations(ANIMATION, file);
            }
        } catch (Exception e) {
            Diag.swallow("AngelGeoAssets.animation", e);
        }
        boolean present = GeckoLibCache.getInstance().getGeoModels().containsKey(MODEL);
        boolean texture = exists("textures/entity/bullet_angel.png");
        // R1672：幻化风灵的 geo / 动画同样塞进缓存（缺文件只记日志，不影响天使本体）
        try (InputStream geo = open("geo/wind_spirit.geo.json")) {
            if (geo != null) {
                GeckoModelLoader.registerGeo(SPIRIT_MODEL, new ByteArrayInputStream(geo.readAllBytes()));
            }
        } catch (Exception e) {
            Diag.swallow("AngelGeoAssets.spiritGeo", e);
        }
        try (InputStream anim = open("animation/wind_spirit.animation.json")) {
            if (anim != null) {
                AnimationFile file = new AnimationFile();
                GeckoModelLoader.mergeAnimationFile(new ByteArrayInputStream(anim.readAllBytes()), file);
                GeckoModelLoader.registerMaidAnimations(SPIRIT_ANIMATION, file);
            }
        } catch (Exception e) {
            Diag.swallow("AngelGeoAssets.spiritAnim", e);
        }
        boolean spirit = GeckoLibCache.getInstance().getGeoModels().containsKey(SPIRIT_MODEL);
        if (!logged || !present) {
            logged = true;
            PromaidLog.log("枪弹天使", "geo=" + (present ? "OK" : "缺失")
                    + " geoBytes=" + geoBytes + " animBytes=" + animBytes
                    + " 贴图=" + (texture ? "OK" : "缺失")
                    + " 风灵geo=" + (spirit ? "OK" : "缺失"));
        }
    }

    private static boolean exists(String path) {
        try (InputStream in = open(path)) {
            return in != null;
        } catch (IOException e) {
            Diag.swallow("AngelGeoAssets.exists." + path, e);
            return false;
        }
    }

    private static InputStream open(String path) {
        try {
            return Minecraft.getInstance().getResourceManager()
                    .open(ResourceLocation.fromNamespaceAndPath("maid_smart", path));
        } catch (IOException e) {
            Diag.swallow("AngelGeoAssets.open." + path, e);
            return null;
        }
    }
}
