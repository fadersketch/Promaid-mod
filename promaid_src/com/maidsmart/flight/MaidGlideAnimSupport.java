package com.maidsmart.flight;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.file.AnimationFile;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.resource.GeckoLibCache;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code elytra_fly} 动画时才生效**，模型没做这条动画就自动退回游泳动作。
 * <p>【为什么必须兜底（玩家实测现场）】
 * <p>根因不在姿势代码，而在**配置与模型不匹配**：玩家的 {@code promaid-common.toml} 里
 * {@code glideElytraAnimation = true}（该开关源码默认 {@code false}），而他的模型包里
 * **一条 {@code elytra_fly} 都没有**（扫遍 63 个动画 json，命中 0；全盘扫描同样为 0）。
 * 于是一条链全错：
 * <ol>
 *   <li>{@code MaidSwimGlideMixin} 因为「开关开着」而**不再顶游泳位**；</li>
 *   <li>{@code elytra_fly} 状态（priority 1）被选中，女仆框架 去模型的动画表里按名字取
 *       ——取不到，模型于是**掉回绑定姿势**（各骨骼零旋转）；</li>
 *   <li>而背后展翅与「跟随俯角的前倾」照旧生效（它们只看 {@code isFlightVisual}，
 *       与这个开关无关），俯冲时前倾可达 70 度。</li>
 * </ol> 三层叠在一起，就是玩家看到的"半立着、又被硬掰了一个俯角、还背着展翅"的破碎姿势。 这也解释了为什么 早期内部八百一十一 改姿势判据毫无作用——他的配置**根本走不进**那一支。 <p>【兜底口径】滑翔动画的二选一从「开关开着就用鞘翅动画」改成 「开关开着 **且这个模型真有这条动画** 才用鞘翅动画，否则用游泳动作」。判据取自 女仆框架 自己的动画表（{@code GeckoLibCache.getAnimations()}），**与 女仆框架 取动画是同一张表、 同一个键**——我们说是"有"，女仆框架 就一定取得出；说"没有"就绝不会去取。 <p>【为什么键取 {@code getModelId()}}】女仆框架 的 {@code GeckoMaidEntity.getAnimationFileLocation()} 就是拿模型 id 去这张表里查 （字节码实证）。模型 id 走 {@code DATA_MODEL_ID} 同步，客户端一定拿得到。 **查不到 = 不是 Gecko 模型**（Bedrock 模型不在 gecko 动画表里），而 {@code elytra_fly} 这个状态本来就只注册在 Gecko 的 {@code AnimationRegister} 上、Bedrock 那条链永远走不到它 ——所以"查不到"时返回"没有"正是我们要的答案，Bedrock 模型也会正确地退回游泳动作。 <p>【为什么不做缓存】查询是「一次 field 读 + 两次 HashMap 查」，比同一个谓词里已有的 工作量小得多；而不缓存就没有"资源包重载后答案过期"的隐患。 <p>【服务端安全】本类引用的是客户端类，所以**每个入口都先看 {@code level().isClientSide()}**， 外加 {@code catch (Throwable)} 双保险——专用服务器上这个分支一次都不会执行， 相关的类也就永远不会被加载（JVM 惰性解析），不会把客户端类拖到服务端。 <p>本类两树各一份：仅 {@code ResourceLocation} 的取法不同（Neo 树 {@code tryParse}， 1.20.1 没有那个方法、照 {@code ToolKit.rl} 的手写解析）。
 */
public final class MaidGlideAnimSupport {

    /** 滑翔专属的模型动画名（女仆框架 的 {@code AnimationRegister} 里没有这一档，由本模组注册）。 */
    private static final String ELYTRA_FLY = "elytra_fly";

    /** 【R1212】命中过动画的（模型 id + 动画名），每个组合只报一次——方便确认模型有没有被认到。 */
    /**
     * 【R1267】注入失败过的模型：骨架对不上就别每帧再试一次。
     * <p>这个判据是从每帧路径（{@code isVisuallySwimming}）问下来的，重试一次就是一次
     * 骨架解析；模型本来就没有这条动画时，重试永远失败。
     */
    private static final Set<String> INJECT_FAILED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final Set<String> HIT_LOGGED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** 【R1219】已报过"模型没有某条战斗动画"的（模型 id + 动画名），每组合一条。 */
    private static final Set<String> MISSING_COMBAT_LOGGED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** 【R1220】mod 内置的战斗动画（随 jar 分发）：模型没做 chongci/fuchong 时补进去。 */
    private static final String COMBAT_ANIM_RESOURCE =
            "/assets/maid_smart/animation/maid_combat.animation.json";
    /** R2056：Boss 7 段飞行射箭（draw/fire）随 jar 分发，winefox / 枪弹天使皮肤模型按需合并。 */
    private static final String FLIGHT_BOW_ANIM_RESOURCE =
            "/assets/maid_smart/animation/maid_flight_bow.animation.json";

    /** 已经尝试过合并的模型 id（成功失败都只试一次）。 */
    private static final Set<String> INJECTED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Set<String> INJECTED_FLIGHT_BOW =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Set<String> INJECT_FLIGHT_BOW_FAILED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** 内置动画是按这套骨架做的：缺任何一根就不补，免得把模型摆成错位姿势。 */
    private static final String[] REQUIRED_BONES = {
            "Root", "UpBody", "Head", "RightArm", "LeftArm", "RightForeArm", "LeftForeArm"
    };

    /** 已经报过"该模型没有 elytra_fly，退回游泳动作"的模型 id（每模型一条，免得刷屏）。 */
    private static final Set<String> LOGGED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private MaidGlideAnimSupport() {
    }

    /**
     * 【R1212】这个女仆的模型里有没有指定名字的动画。
     *
     * <p>与 女仆框架 取动画用的是同一张表、同一个键（{@code GeckoLibCache} + 模型 id）：我们说
     * 「有」，女仆框架 就一定取得出；说「没有」，就绝不会去取（否则选中状态后模型会掉回绑定姿势）。
     * 查不到 = 不是 Gecko 模型，一律视为没有。
     */
    public static boolean hasAnimation(EntityMaid maid, String name) {
        try {
            if (maid == null || name == null || !maid.m_9236_().m_5776_()) {
                return false; // 专用服务器：一次都不碰客户端类
            }
            String modelId = maid.getModelId();
            if (modelId == null || modelId.isEmpty()) {
                return false;
            }
            ResourceLocation key = parse(modelId);
            if (key == null) {
                return false;
            }
            Map<ResourceLocation, AnimationFile> files =
                    GeckoLibCache.getInstance().getAnimations();
            if (files == null) {
                return false;
            }
            AnimationFile file = files.get(key);
            if (file == null) {
                return false; // 不是 Gecko 模型（Bedrock 模型不在这张表里）
            }
            Map<String, ?> anims = file.animations();
            boolean has = anims != null && anims.containsKey(name);
            if (!has && isCombatAnimation(name) && !INJECT_FAILED.contains(modelId)
                    && injectCombatAnimations(key, modelId, file)) {
                Map<String, ?> merged = file.animations();
                has = merged != null && merged.containsKey(name);
            }
            if (!has && isFlightBowAnimation(name)
                    && !INJECT_FLIGHT_BOW_FAILED.contains(modelId)
                    && injectFlightBowAnimations(key, modelId, file)) {
                Map<String, ?> merged = file.animations();
                has = merged != null && merged.containsKey(name);
            }
            if (has) {
                noteHit(modelId, name);
            }
            return has;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        }
    }

    /** 【R1213】这个模型在不在 女仆框架 的动画表里。不在 = 要么没装这个模型包，要么是 YSM 渲染的
     *  （YSM 模型不进 女仆框架 的 GeckoLibCache）。 */
    public static boolean inTlmAnimationTable(EntityMaid maid) {
        try {
            if (maid == null || !maid.m_9236_().m_5776_()) {
                return false;
            }
            String modelId = maid.getModelId();
            if (modelId == null || modelId.isEmpty()) {
                return false;
            }
            ResourceLocation key = parse(modelId);
            if (key == null) {
                return false;
            }
            Map<ResourceLocation, AnimationFile> files =
                    GeckoLibCache.getInstance().getAnimations();
            return files != null && files.get(key) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        }
    }

    /**
     * 这个模型有没有 {@code elytra_fly}（旧入口，保持既有调用点不变）。
     *
     * <p>false 的含义是「用鞘翅动画这条选择对她无效」——调用方应当退回游泳动作。
     */
    public static boolean hasElytraFly(EntityMaid maid) {
        if (hasAnimation(maid, ELYTRA_FLY)) {
            return true;
        }
        try {
            String modelId = maid == null ? null : maid.getModelId();
            if (modelId != null && !modelId.isEmpty()) {
                noteMissing(modelId);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
        }
        return false;
    }

    /**
     * 【R1181】滑翔时该不该套用「游泳」姿态。两套渲染器共用这一份判据：女仆框架 的 Gecko/基岩
     * 模型读 {@code isVisuallySwimming}，YSM 的女仆动画表读 {@code isSwimming()}（见
     * {@code MaidSwimFlagMixin}）——各判一次就会出现「内置皮肤 swim、YSM 皮肤 jump」。
     * 判据：飞行视觉态 + 不在地面；默认游泳；开了鞘翅动画时只有模型真做过 elytra_fly
     * 才让位，否则退回游泳（失败安全，避免绑定姿势）。
     */
    /** 【R1274】重入闸：glideAsSwim 由 isSwimming() 的 mixin 调起，里面再间接问 isSwimming 就会无限递归。 */
    private static final ThreadLocal<Boolean> GLIDE_SWIM_BUSY = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static boolean glideAsSwim(EntityMaid maid) {
        if (Boolean.TRUE.equals(GLIDE_SWIM_BUSY.get())) {
            return false;
        }
        GLIDE_SWIM_BUSY.set(Boolean.TRUE);
        try {
            if (maid == null || !maid.m_9236_().m_5776_()) {
                return false; // 只认客户端：服务端一次都不碰
            }
            if (maid.m_20096_()) {
                return false;
            }
            if (!com.maidsmart.config.MaidSmartConfig.MISC_GLIDE_SWIM.get()) {
                return false; // 关 = 不套游泳姿态，完全按 女仆框架 原版
            }
            if (!com.maidsmart.combat.MaidFlightKit.isFlightVisual(maid)) {
                return false;
            }
            // 【R1212】俯冲那一拍让位给模型自己的 fuchong：不让游泳位先命中（priority 0 的
            // swim 一旦命中，fuchong 永远轮不到）。模型没这条动画时照旧游泳。
            if (com.maidsmart.flight.MaidCombatAnimState.flightBowPoseRequested(maid)) {
                return false; // R2056：飞行射箭姿势独占主层，别让游泳位先命中
            }
            if (com.maidsmart.flight.MaidCombatAnimState.diveAnimActive(maid)) {
                return false;
            }
            // 【R1263】冲锋那一拍同样让位：空袭里拿长矛/激流三叉戟突进时要的是 chongci，
            // 游泳位一旦先命中，冲锋动作永远轮不到。
            if (com.maidsmart.flight.MaidCombatAnimState.chargePoseRequested(maid)) {
                return false;
            }
            // 【R1213】YSM 渲染：模型不在 女仆框架 动画表里时，新状态到不了它——但 YSM 自己有
            // elytra_fly 档，俯冲这一拍同样别顶游泳位。
            if (com.maidsmart.flight.MaidCombatAnimState.ysmDiveYield(maid)) {
                return false;
            }
            if (!com.maidsmart.config.MaidSmartConfig.MISC_GLIDE_ELYTRA_ANIM.get()) {
                return true;
            }
            return !hasElytraFly(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        } finally {
            GLIDE_SWIM_BUSY.set(Boolean.FALSE);
        }
    }


    /** 【R1212】每模型每条动画只报一次：这个模型确实有这条动画，状态会用它。 */
    private static void noteHit(String modelId, String name) {
        if (HIT_LOGGED.add(modelId + '|' + name)) {
            com.maidsmart.tool.PromaidLog.log("战斗动画",
                    "模型 " + modelId + " 命中动画 " + name + " → 对应状态会播它");
        }
    }

    /** 每模型报一次：开关开着但这个模型没做 elytra_fly，已自动退回游泳动作。 */
    private static void noteMissing(String modelId) {
        if (LOGGED.add(modelId)) {
            com.maidsmart.tool.PromaidLog.log("滑翔动画",
                    "模型 " + modelId + " 没有 elytra_fly 动画 → 该模型滑翔时自动退回游泳动作"
                            + "（配置项 glideElytraAnimation 对它不生效；想用鞘翅动画，"
                            + "需要模型包里做出同名动画）");
        }
    }

    /**
     * 【R1220】是不是本模组要补进去的战斗动画。
     *
     * <p>【R1221 只补 chongci】俯冲那一档（fuchong）原本走"游泳（展翅）姿态"，效果是好的；
     * 把这份按 YSM 骨架做的动画补进去之后，女仆框架 模型上反而"姿势没了"。所以内置只补
     * 冲锋这一条——模型自己做了 fuchong 的照旧播它自己的。
     */
    private static boolean isFlightBowAnimation(String name) {
        return com.maidsmart.flight.MaidCombatAnimState.ANIM_FLIGHT_BOW_DRAW.equals(name)
                || com.maidsmart.flight.MaidCombatAnimState.ANIM_FLIGHT_BOW_FIRE.equals(name);
    }

    private static boolean isCombatAnimation(String name) {
        return com.maidsmart.flight.MaidCombatAnimState.ANIM_CHARGE.equals(name)
                || com.maidsmart.flight.MaidCombatAnimState.ANIM_CHARGE_RIDE.equals(name);
    }

    /**
     * 【R1220】把 mod 内置的 chongci / fuchong 合并进这个模型的动画表。
     *
     * <p>合并的是 {@code GeckoLibCache} 里**同一个 AnimationFile 对象**，女仆框架 随后按名字
     * 取动画时就能取到——与模型包自己做了这两条动画的效果完全一致。
     * 骨架对不上（非标准女仆模型）就不补，只留一条日志。
     */
    private static boolean injectCombatAnimations(ResourceLocation key, String modelId,
                                                   AnimationFile file) {
        if (!INJECTED.add(modelId)) {
            return false;
        }
        try {
            Map<ResourceLocation, com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel>
                    geos = GeckoLibCache.getInstance().getGeoModels();
            com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel geo =
                    geos == null ? null : geos.get(key);
            if (geo == null || !hasStandardBones(geo)) {
                noteSkippedInject(modelId);
                return false;
            }
            try (java.io.InputStream in =
                         MaidGlideAnimSupport.class.getResourceAsStream(COMBAT_ANIM_RESOURCE)) {
                if (in == null) {
                    noteInjectFailed(modelId, "jar 里找不到 " + COMBAT_ANIM_RESOURCE);
                    return false;
                }
                com.github.tartaricacid.touhoulittlemaid.client.resource.GeckoModelLoader
                        .mergeAnimationFile(in, file);
            } catch (Throwable failed) {
                noteInjectFailed(modelId, failed.getClass().getSimpleName()
                        + " " + failed.getMessage());
                return false;
            }
            com.maidsmart.tool.PromaidLog.log("战斗动画", "模型 " + modelId
                    + " 没有 chongci/fuchong → 已合并 mod 内置动画，冲锋/俯冲会播它们");
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        }
    }

    /** R2056：把 Boss 7 段飞行射箭两条动画合并进 winefox / 枪弹天使皮肤模型。 */
    private static boolean injectFlightBowAnimations(ResourceLocation key, String modelId,
                                                     AnimationFile file) {
        if (!INJECTED_FLIGHT_BOW.add(modelId)) {
            return false;
        }
        try {
            Map<ResourceLocation, com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel>
                    geos = GeckoLibCache.getInstance().getGeoModels();
            com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel geo =
                    geos == null ? null : geos.get(key);
            if (geo == null || !hasStandardBones(geo)) {
                noteFlightBowInjectFailed(modelId, "骨架不匹配");
                return false;
            }
            try (java.io.InputStream in =
                         MaidGlideAnimSupport.class.getResourceAsStream(FLIGHT_BOW_ANIM_RESOURCE)) {
                if (in == null) {
                    noteFlightBowInjectFailed(modelId, "jar 里找不到 " + FLIGHT_BOW_ANIM_RESOURCE);
                    return false;
                }
                com.github.tartaricacid.touhoulittlemaid.client.resource.GeckoModelLoader
                        .mergeAnimationFile(in, file);
            } catch (Throwable failed) {
                noteFlightBowInjectFailed(modelId, failed.getClass().getSimpleName()
                        + " " + failed.getMessage());
                return false;
            }
            com.maidsmart.tool.PromaidLog.log("战斗动画", "模型 " + modelId
                    + " 没有 flight_bow_draw/fire → 已合并 mod 内置 Boss 7 段飞行射箭动画");
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        }
    }

    private static void noteFlightBowInjectFailed(String modelId, String why) {
        if (!INJECT_FLIGHT_BOW_FAILED.add(modelId)) {
            return;
        }
        com.maidsmart.tool.PromaidLog.log("战斗动画", "模型 " + modelId
                + " 的 Boss 7 段飞行射箭动画合并失败：" + why);
    }

    /** 模型骨架里是否齐备内置动画要动的那些骨头。 */
    private static boolean hasStandardBones(
            com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoModel geo) {
        try {
            Set<String> names = new java.util.HashSet<>();
            for (com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoBone bone
                    : geo.topLevelBones()) {
                collectBoneNames(bone, names);
            }
            for (String bone : REQUIRED_BONES) {
                if (!names.contains(bone)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return false;
        }
    }

    private static void collectBoneNames(
            com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoBone bone,
            Set<String> out) {
        if (bone == null || out.size() > 4096) {
            return;
        }
        out.add(bone.name());
        for (com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoBone child
                : bone.children()) {
            collectBoneNames(child, out);
        }
    }

    /** 每模型一条：内置战斗动画没合进去（缺资源 / 解析失败）。 */
    private static void noteInjectFailed(String modelId, String why) {
        if (!MISSING_COMBAT_LOGGED.add("fail|" + modelId)) {
            return;
        }
        com.maidsmart.tool.PromaidLog.log("战斗动画", "模型 " + modelId
                + " 的内置 chongci/fuchong 合并失败：" + why + "（模型自己的动画不受影响）");
    }

    /** 每模型一条：骨架对不上，不补内置战斗动画。 */
    private static void noteSkippedInject(String modelId) {
        if (!MISSING_COMBAT_LOGGED.add("skip|" + modelId)) {
            return;
        }
        com.maidsmart.tool.PromaidLog.log("战斗动画", "模型 " + modelId
                + " 不是标准女仆骨架 → 不补内置 chongci/fuchong（避免姿势崩）；"
                + "想要这两条动画请在模型包里自己做");
    }

    /**
     * 【R1219】战斗动画（chongci / fuchong）缺失诊断：每（模型, 动画）一条。
     *
     * <p>判据全成立却播不了，唯一的可能是模型里没有这条动画。女仆框架 的做法是
     * 「按模型 id 合并默认动画 + {@code maid_model.json} 的 animation 列表」——
     * 单独丢一个 {@code *.animation.json} 到模型包里不会被读进来，这是最常见的坑。
     */
    public static void noteMissingCombatAnim(EntityMaid maid, String name) {
        try {
            String modelId = maid == null ? null : maid.getModelId();
            if (modelId == null || modelId.isEmpty() || name == null) {
                return;
            }
            if (!MISSING_COMBAT_LOGGED.add(modelId + '|' + name)) {
                return;
            }
            com.maidsmart.tool.PromaidLog.log("战斗动画",
                    "模型 " + modelId + " 没有动画 " + name + " → 该状态不会播。"
                            + "TLM 只按模型 id 合并动画：把 " + name + " 写进该模型自己的 animation 文件，"
                            + "并在 maid_model.json 的 animation 列表里登记那个文件——"
                            + "单独丢一个 *.animation.json 不会被读进来");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
        }
    }

    /**
     * 解析「命名空间:路径」形式的模型 id。
     *
     * <p>【为什么不用 {@code ResourceLocation.tryParse}】1.20.1 的 ResourceLocation
     * **没有** tryParse（javap 实证），照 {@code ToolKit.rl} 的做法手切冒号 + 构造器建，
     * 非法字符由构造器抛异常、这里兜住返回 null。
     */
    private static ResourceLocation parse(String s) {
        try {
            String t = s.trim().toLowerCase(java.util.Locale.ROOT);
            int i = t.indexOf(':');
            if (i <= 0 || i >= t.length() - 1) {
                return null;
            }
            return new ResourceLocation(t.substring(0, i), t.substring(i + 1));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlideAnimSupport", ignored);
            return null;
        }
    }
}
