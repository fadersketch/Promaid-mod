package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.GeckoEntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.processor.ILocationBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeoLayerRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoEntityRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.util.RenderUtils;
import com.maidsmart.combat.MaidFlightKit;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ElytraModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 【为什么必须单独做一层】女仆渲染器.m_7392_ 在 `mainInfo.isGeckoModel()` 为真时
 * 把渲染交给 Gecko女仆渲染器 并直接 return，Bedrock 的 RenderLayer 链根本不执行。
 * 【用的就是玩家那套模型】`ElytraModel` + `textures/entity/elytra.png`，与原版
 * `ElytraLayer.m_6494_` 同源。真正要解决的不是"换个模型"，而是**挂到哪、缩多少**。
 * 【早期内部四百八十：修「除 旧模型 外都渲染不出鞘翅」】
 * ```
 *   Elytra            17/28   ← 全部是 旧模型 家族
 *   鞘翅挂点     17/28   ← 同上
 *   UpperBody         26/28
 *   Root              28/28
 * ```
 * （foxmaid / hailuo_new_year / sta / 旧模型_hanfu / 旧模型_mini / zhiban_hanfu /
 * zhiban_new_year）全部掉进"硬编码兜底"，而那个兜底是从**原版** ElytraLayer 抄来的 `(-1,-1,1) + translate(0,-1.501,0)`——那是**原版模型空间**的补偿；Gecko 图层栈 根本不在原版模型空间（单位=格、Y 朝上、原点在脚下），于是兜底把翅膀顶到脚下/身体里 → 看不见。这就是"只有 旧模型 能显示"的根。 【现在的锚点策略：永不掉进兜底】按优先级找骨骼，找不到专用挂点就锚到**一定有**的 躯干/根骨骼，再补一段**从真实模型统计出来的平均偏移**（n=17 样本，单位：格）： ``` 鞘翅挂点 / Elytra  → 偏移 (0, 0, 0)              （17/28） UpperBody               → 偏移 (0, +0.4310, +0.2011)  （26/28） Root                    → 偏移 (0, +1.8596, +0.2022)  （28/28，兜底必中） ``` 偏移在**骨骼空间**（Y 朝上）里施加，所以是 +Y。 【早期内部四百九十一：尺寸与位置（用户要求）】 ① 尺寸 = 与玩家**等大**：`k = 1.0 × 0.9375 / modelScale` （0.9375 是原版 `PlayerRenderer.m_7546_`，即"与玩家等大"的系数；四百八十的 0.85 倍已取消）； ② 整体**上移 0.7 格**（四百八十曾是 1.0 格）：在翻转后的空间里 `+Y` 就是世界里向上， 故 `translate(0, +0.7, 0)`（放在 `scale(k)` **之前**，所以是实打实的世界格）。 挂点 `鞘翅挂点` 换算后本就落在肩线上 → 顶端位置只由本上移量决定。
 */
@OnlyIn(Dist.CLIENT)
public class LayerMaidElytraGecko extends GeoLayerRenderer<Mob, IGeoEntityRenderer<Mob>> {

    // 【早期内部七百一十一】贴图不再是固定常量——改由 {@link MaidWingSkins#textureFor} 按胸甲槽
    // 那件鞘翅的物品 id 给出它自己的外观（翅膀外模之翼 / 召唤术外模+ 逐条收录；认不出则回原版
    // textures/entity/elytra.png）。

    /** 原版 `PlayerRenderer.m_7546_` 的值：抵消模型缩放后乘它 = 与玩家鞘翅等大 */
    private static final float VANILLA_PLAYER_SCALE = 0.9375f;
    /** 早期内部四百九十一：尺寸 = 与玩家等大（1.0 倍；四百八十曾是 0.85 倍，用户要求改回） */
    private static final float SIZE_FACTOR = 1.0f;
    /**
     * 早期内部四百九十一：整体上移 0.7 格（用户要求；四百八十曾是 1.0 格）。
     *
     * 挂点骨骼 `鞘翅挂点` 的枢轴（旧模型：y=30.9644px）换算成格后本就落在
     * 肩线上（`LeftArm` 枢轴 29.1、手臂方块顶 30.436px），所以"鞘翅顶端对准肩膀"
     * 完全由本上移量决定——把四百八十的 1.0 格减去用户目视偏高的 0.3 格即得。
     */
    private static final float LIFT_BLOCKS = 0.7f;

    /**
     * 挂点骨骼优先级 + 相对该骨骼的补偿偏移（**格**，骨骼空间 Y 朝上）。
     *
     * 偏移不是拍的：取全部 17 个"同时有 Elytra 与目标骨骼"的模型，
     * 算 `Elytra.pivot - bone.pivot` 的平均值再 /16（px → 格）。
     * 数据见 changelog 早期内部四百八十。
     */
    private static final Anchor[] ANCHORS = {
            new Anchor("ElytraLocator", 0.0f, 0.0f),        // 专用挂点（模型作者约定）
            new Anchor("Elytra", 0.0f, 0.0f),               // 专用挂点（父骨骼）
            new Anchor("UpperBody", 0.4310f, 0.2011f),      // 躯干（26/28 有）
            new Anchor("Root", 1.8596f, 0.2022f),           // 根（28/28 必有，最后兜底）
    };

    /**
     * <p>取的就是 {@link #ANCHORS} 里 {@code Root} 那一档的补偿量——它本来就是
     * "从根骨骼到肩线"的平均偏移（n=17 个模型统计出来的），而 YSM 那边我们**连根骨骼都查不到**
     * （没有 女仆框架 的骨骼表），于是直接把它当成"根在原点"来用：原点在脚下（+Y 朝上），
     * 1.86 格正好落在肩线上，与 Gecko 那一路的落点同一个高度。
     * <p>数不能拍：1.8596 = 17 个模型 {@code Elytra/鞘翅挂点.pivot - Root.pivot} 的平均值
     * /16（px → 格），数据见 changelog 早期内部四百八十。
     */
    private static final float FALLBACK_DY = 1.8596f;
    private static final float FALLBACK_DZ = 0.2022f;
    /** 【早期内部六百八十四】"走了固定挂点这条路"只报一次（免得 YSM 下每帧一行） */
    private static final AtomicBoolean NO_BONE_PATH_LOGGED = new AtomicBoolean(false);

    private static void noteNoBonePath() {
        if (NO_BONE_PATH_LOGGED.compareAndSet(false, true)) {
            com.maidsmart.tool.PromaidLog.log("鞘翅渲染",
                    "当前渲染器不是 TLM 的 Gecko 女仆渲染器（YSM 等）→ 鞘翅挂点改用固定身体偏移"
                            + "（肩线 +" + FALLBACK_DY + " 格），不再跳过整个图层");
        }
    }

    /** 锚定失败只报一次，避免刷日志（也便于实测时确认是否真的没找到骨骼） */
    private static final AtomicBoolean ANCHOR_WARNED = new AtomicBoolean(false);

    /** 【本轮新增·YSM 让位】"因为让位而跳过"只报一次，免得滑翔期间每帧一行 */
    private static final AtomicBoolean YSM_YIELD_LOGGED = new AtomicBoolean(false);

    /**
     * 本轮新增·YSM 让位：开关 + 只报一次日志。开关读取失败按「开」（与其它配置项同款兜底）。
     */
    private static boolean ysmYield() {
        try {
            if (!com.maidsmart.config.MaidSmartConfig.COMBAT_WING_YSM_YIELD.get()) {
                return false;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LayerMaidElytraGecko", ignored);
            // 配置还没装载（极少）时按默认处理
        }
        if (YSM_YIELD_LOGGED.compareAndSet(false, true)) {
            com.maidsmart.tool.PromaidLog.log("鞘翅渲染",
                    "当前是 YSM 模型渲染器且她正在滑翔 → 鞘翅图层让位给 YSM 模型自身的翅膀"
                            + "（站着/走路时仍由本模组绘制；可在配置里关掉「鞘翅外观·YSM 让位」）");
        }
        return true;
    }

    /** 【R1613】"模型自带翅膀 → 整层让位"只报一次（每模型一条，免得每帧刷屏）。 */
    private static final java.util.Set<String> OWN_WINGS_LOGGED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 【R1613】这只女仆的 Gecko 模型自己带翅膀吗——扫骨骼表，骨骼名（不分大小写）含
     * {@code wing} 就算自带：枪弹天使 {@code bullet_angel_maid}（wings/ysmGlow*wing*
     * 三对光翼骨）与圣女酒狐 {@code winefox_saint} 都命中；{@code Elytra}/
     * {@code ElytraLocator} 是本模组的鞘翅挂点骨（名字里没有 wing）、没有翅膀骨的
     * 普通酒狐 {@code winefox} 都不会误伤。每帧扫一遍（百余条 contains，可忽略）。
     */
    private boolean modelHasOwnWings(Mob mob, EntityMaid maid) {
        try {
            var loc = getLocationModel(mob);
            if (!(loc instanceof AnimatedGeoModel model)) {
                return false;
            }
            for (String name : model.bones().keySet()) {
                if (name != null && name.toLowerCase().contains("wing")) {
                    if (OWN_WINGS_LOGGED.add(String.valueOf(maid.getModelId()))) {
                        com.maidsmart.tool.PromaidLog.log("鞘翅渲染",
                                "模型 " + maid.getModelId() + " 自带翅膀（骨骼 " + name
                                        + "）→ 鞘翅图层整层让位");
                    }
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LayerMaidElytraGecko", ignored);
            return false;
        }
    }

    private record Anchor(String bone, float dy, float dz) {
    }

    private final ElytraModel<Mob> elytraModel;

    @SuppressWarnings("unchecked")
    public LayerMaidElytraGecko(IGeoEntityRenderer<?> renderer, EntityRendererProvider.Context context) {
        super((IGeoEntityRenderer<Mob>) renderer);
        this.elytraModel = new ElytraModel<>(context.m_174023_(ModelLayers.f_171141_));
    }

    private LayerMaidElytraGecko(IGeoEntityRenderer<Mob> renderer, ElytraModel<Mob> model) {
        super(renderer);
        this.elytraModel = model;
    }

    @Override
    public GeoLayerRenderer<Mob, IGeoEntityRenderer<Mob>> copy(IGeoEntityRenderer<Mob> renderer) {
        return new LayerMaidElytraGecko(renderer, this.elytraModel);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int light, Mob mob,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        // 早期内部五百四十八【YSM 兼容】：装了「是，史蒂夫模型」时，女仆框架 会把女仆交给
        // YSM 的渲染器（`女仆渲染器.initYsmModelRenderer`：ysmMaidRenderer =
        // 渲染接口<Mob>），并把既有 geo 图层逐个 `copy` 到它上面。
        // 【旧写法为什么直接黑屏进不去游戏】本层原先把 R 写死成 Gecko女仆渲染器<Mob>，
        // 而 GeoLayerRenderer<T, R extends 渲染接口<T>> 的 copy(R) 在泛型擦除后
        // 生成的桥接方法会 checkcast Gecko女仆渲染器；YSM 那个渲染器只实现了
        // 渲染接口（继承的是 YSM 自己的类），于是 copy 抛 ClassCastException
        // → EntityRenderers.createEntityRenderers 整体中断 → Minecraft.abortResourcePackRecovery （资源重载被中止、实体渲染器没建起来）→ 黑屏。现在 R 放宽为公共上界 渲染接口<Mob>，桥接方法不再强转。 【为什么在 YSM 下曾经直接跳过 —— 早期内部六百八十四 起不再跳过】 本层的挂点逻辑原先依赖 Gecko 骨骼表（AnimatedGeoModel.bones() 里的 鞘翅挂点/Elytra/UpperBody/Root），而 YSM 的女仆模型不是 女仆框架 那套骨骼表，硬查只会 落空 → 五百四十八 当时干脆整层跳过（"宁可不画，也不把翅膀堆在原点"）。 现在改成**两档**：Gecko 渲染器照旧走骨骼挂点；其它渲染器（YSM 等）走**固定身体偏移** （见 FALLBACK_* 与 anchorToBackBone）。依据是 早期内部六百八十三 的实证：YSM 的女仆渲染器 调图层的那一段与 女仆框架 的 渲染基类 **同构**——push → setupRotations → translate(0, 0.01, 0) → 画模型 → 图层循环 → pop。也就是说这一层拿到的 poseStack 与 Gecko 那边是**同一套空间**（格、Y 朝上、原点在脚下），那圈激流特效就是这么画对的 （玩家实测已确认），翅膀自然也能用同一套坐标落在同一个地方。
        boolean geckoRenderer = getRenderer() instanceof GeckoEntityMaidRenderer;
        if (!(mob instanceof EntityMaid maid)) {
            return;
        }
        // 【本轮新增·YSM 让位】非 Gecko 渲染器 = 女仆框架 把这只女仆交给了 YSM 的渲染器
        // （`女仆渲染器.initYsmModelRenderer` 那条路；女仆框架 在 YSM 模型下走
        // ysmMaidRenderer.geoRender 并 return，**不会**执行 Bedrock 那条链）。这一档只在
        // **滑翔**时让位：YSM 内置模型里只有 `21_saint`（翅膀骨显隐挂 `ysm.has_elytra`）与
        // `09_hailuo`（`Elytra` 骨平时 scale:0）会在滑翔时露出自己的翅膀，站着/走路时它们背上
        // 没有翅膀——那一档照旧由我们画（不然 YSM 模型下站着就没翅膀了）。开关见
        // COMBAT_WING_YSM_YIELD；关闭 = 旧行为（滑翔时也照画，两对叠在一起）。
        if (!geckoRenderer && MaidFlightKit.isGliding(maid) && ysmYield()) {
            return;
        }
        // 【R1613】模型自带翅膀让位：Gecko 模型的骨骼表里有 wing 骨 = 模型作者自己画了翅膀
        // （枪弹天使 bullet_angel_maid 的 wings/ysmGlow*wing* 三对光翼、圣女酒狐
        // winefox_saint 的光翼对）——我们那只原版鞘翅不再叠上去，站着/滑翔都不画；
        // Elytra/ElytraLocator 是本模组约定的鞘翅挂点骨（名字不含 wing），普通模型
        // （含没有翅膀的普通酒狐 winefox）不会被误伤。YSM 模型那一档走上面的 ysmYield。
        if (geckoRenderer && modelHasOwnWings(mob, maid)) {
            return;
        }
        if (maid.m_20145_() || (!MaidWingSkins.enabled() && !MaidFlightKit.isFlightVisual(maid))) {
            // 【早期内部七百一十一】闸门从「飞行任务 或 正在滑翔」放宽为「胸甲槽穿着可渲染的鞘翅」
            // ——：她站着/走路时背上也有一对**折叠**的翅膀
            // （张合仍由滑翔位决定，见下方 forceSpread）。与 Bedrock 那层同一口径；
            // 开关关闭时退回旧判据。
            return;
        }
        ItemStack chest = maid.m_6844_(EquipmentSlot.CHEST);
        if (!MaidFlightKit.isWingRenderable(chest, maid)) {
            return;
        }
        // 【本轮修订】能滑翔就会画翅膀（含护甲型滑翔装备，见 MaidFlightKit.isWingRenderable 的说明）；
        // 但"外观是不是那件装备自己的"要三段式解析查（MaidWingSkins）。**原版鞘翅不在留痕范围内**；
        // 只有"模组滑翔装备但查不到自有贴图"才留一行痕（40 tick 节流），免得日后把这句"外观是原版的"
        // 误当成渲染故障。
        if (MaidFlightKit.isElytraLike(chest, maid)
                && !MaidWingSkins.isVanillaElytra(chest)
                && !MaidWingSkins.hasOwnTexture(chest, maid)) {
            MaidFlightKit.noteWingVanillaFallback(maid, chest);
        }
        // 早期内部五百零四：绑定 女仆框架 的「显示背部物品」（女仆配置页那一项，
        // `gui.女仆框架.maid_config.show_back_item`）——鞘翅画在女仆背上，
        // 属于"背部物品"，玩家关掉这一项时就不该再看到翅膀。女仆框架 自己的
        // LayerMaidBackItem / GeckoLayerMaidBackItem 就是在这个条件下绘制的。
        // 取值：女仆基类.getConfigManager().isShowBackItem()（同步实体数据
        // BACK_ITEM_SHOW，默认 true → 与旧行为一致）。javap 实证两树 API 同名同签名。
        if (!maid.getConfigManager().isShowBackItem()) {
            return;
        }

        float modelScale = 1.0f;
        try {
            modelScale = getGeoEntity(mob).getMaidInfo().getRenderEntityScale();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LayerMaidElytraGecko", ignored);
        }
        if (modelScale <= 0.0f) {
            modelScale = 1.0f;
        }

        // 【早期内部八百三十四】渲染护栏：本层吞异常，若模型渲染中途抛异常会把它的 push 留在栈上
        int guardDepth = com.maidsmart.client.MaidRenderGuard.depthOf(poseStack);
        poseStack.m_85836_();
        try {
            // ① 锚到"背部挂点"（两种渲染器两条路，见 render 里的说明）：
            //    Gecko 渲染器 → 骨骼（含通用兜底骨骼 + 统计补偿偏移），坐标系 = 格、Y 朝上；
            //    其它（YSM）→ 固定身体偏移（没有骨骼表可查，用 480 那批统计出来的肩线位置）。
            if (geckoRenderer) {
                anchorToBackBone(poseStack, mob);
            } else {
                poseStack.m_252880_(0.0f, FALLBACK_DY, FALLBACK_DZ);
                noteNoBonePath();
            }
            // ② 骨骼空间（Y 朝上、X 已镜像）→ 原版 ElytraModel 期望的"Y 朝下、X 镜像"
            poseStack.m_85841_(-1.0f, -1.0f, 1.0f);
            // ③ 用户要求：整体上移 0.7 格（四百八十曾是 1.0 格）。
            //    【为什么是 -Y】此刻已在 ElytraModel 的局部空间里，该空间 Y 朝下
            //    （原版模型约定：-Y 才向上），所以"向上" = -Y。
            //    【为什么除以 modelScale】本层所处的矩阵已被实体缩放（render_entity_scale）
            //    乘过，translate 在最内层施加会被该缩放放大，除以它才是实打实的世界格。
            //    放在 scale(k) 之前 → 不受鞘翅自身尺寸影响。
            //    早期内部四百八十三：与 1.21.1 对齐（旧版此处误写 +Y 且未除缩放 →
            //    方向相反、位移量还随模型缩放漂移）。
            poseStack.m_252880_(0.0f, -LIFT_BLOCKS / modelScale, 0.0f);
            // ④ 尺寸 = 与玩家等大（抵消模型缩放，再对齐玩家缩放）
            float k = SIZE_FACTOR * VANILLA_PLAYER_SCALE / modelScale;
            poseStack.m_85841_(k, k, k);
            // ⑤ 原版 ElytraLayer 的背后微调
            poseStack.m_252880_(0.0f, 0.0f, 0.125f);

            this.elytraModel.m_6973_(mob, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            // 展翅：飞行任务或正在滑翔、且离地就张开（不只认滑翔中，避免同步间隙露出折叠态）
            ElytraSpread.forceSpread(this.elytraModel,
                    MaidFlightKit.isFlightVisual(maid) && !maid.m_20096_());
            // 早期内部五百零七【改回按附魔判定】：`m_115184_` 的第 4 参就是原版的
            // "hasFoil"（字节码实证：为 true 时复合一层 armor_entity_glint 光泽层）。
            // 早期内部五百零四曾固定传 true（常亮），反馈指出那不对（"不管附没附魔都渲染出了
            // 附魔的样子"）→ 现在传 `chest.m_41790_()`（= ItemStack.hasFoil），
            // 与原版 ElytraLayer 完全同款：只有真附魔过的鞘翅才有光泽。
            // equip() 只把鞘翅原样搬进 CHEST 槽，不改写 NBT，判定不会被污染。
            var vc = ItemRenderer.m_115184_(buffer,
                    RenderType.m_110431_(MaidWingSkins.textureFor(chest, maid)), false, chest.m_41790_());
            this.elytraModel.m_7695_(poseStack, vc, light, OverlayTexture.f_118083_,
                    1.0f, 1.0f, 1.0f, 1.0f);
        } catch (Throwable t) {
            com.maidsmart.client.MaidRenderGuard.noteSwallowed("鞘翅图层（Gecko/YSM）", t);
        } finally {
            poseStack.m_85849_();
            com.maidsmart.client.MaidRenderGuard.restore(poseStack, guardDepth);
        }
    }

    /**
     * 把 poseStack 锚到"背部挂点"：按 {@link #ANCHORS} 优先级找骨骼，用
     * `prepMatrixForLocator` 沿祖先链定位（含躯干动画），再补该骨骼到 Elytra 挂点的
     * 平均偏移（骨骼空间，Y 朝上）。
     * 与 女仆框架 `AnimatedGeoModel.getLocatorHierarchy` 内部同款（该方法 private，
     * 这里按 `geoBone().parent()` 自己回溯，得到"根 → 目标"的顺序）。
     * @return true = 找到并已应用
     */
    private boolean anchorToBackBone(PoseStack poseStack, Mob mob) {
        try {
            var loc = getLocationModel(mob);
            if (!(loc instanceof AnimatedGeoModel model)) {
                return false;
            }
            var bones = model.bones();
            for (Anchor anchor : ANCHORS) {
                AnimatedGeoBone target = bones.get(anchor.bone());
                if (target == null) {
                    continue;
                }
                List<ILocationBone> chain = new ArrayList<>();
                AnimatedGeoBone cur = target;
                for (int guard = 0; cur != null && guard < 64; guard++) {
                    chain.add(cur);
                    GeoBone parent = cur.geoBone() == null ? null : cur.geoBone().parent();
                    if (parent == null) {
                        break;
                    }
                    cur = bones.get(parent.name());
                }
                java.util.Collections.reverse(chain);
                RenderUtils.prepMatrixForLocator(poseStack, chain);
                // 补偿偏移（骨骼空间 Y 朝上：+dy = 向上）
                if (anchor.dy() != 0.0f || anchor.dz() != 0.0f) {
                    poseStack.m_252880_(0.0f, anchor.dy(), anchor.dz());
                }
                return true;
            }
            if (ANCHOR_WARNED.compareAndSet(false, true)) {
                com.maidsmart.tool.PromaidLog.log("鞘翅挂点",
                        "模型没有 ElytraLocator/Elytra/UpperBody/Root 任一骨骼，鞘翅位置退回原点");
            }
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LayerMaidElytraGecko", ignored);
            return false;
        }
    }
}
