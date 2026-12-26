package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.geckolayer.GeckoLayerMaidHeld;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeoLayerRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoEntityRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.processor.ILocationBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.AnimatedGeoModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.ILocationModel;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoBone;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.util.RenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;

import java.util.ArrayList;
import java.util.List;

/**
 * R1374：天使的手持物图层——**副手盾牌只在真的举盾时才画**。
 *
 * <p>盾牌是她副手常驻装备（女仆框架 的 {@code MaidUseShieldTask} 要副手有盾才举得起来），
 * 但一直画出来就等于「什么时候都端着一面盾」。这里只拦副手那一件：真的在使用副手物品
 * （{@code isUsingItem} 且用的就是副手）才交给 女仆框架 原图层画，其余时候整件跳过。
 * 只影响渲染，不动物品槽——举盾判定、换盾、伤害结算全都照旧。
 */
public final class AngelHeldLayer<T extends Mob, R extends IGeoEntityRenderer<T>>
        extends GeckoLayerMaidHeld<T, R> {

    private final ItemInHandRenderer itemInHandRenderer;
    public AngelHeldLayer(R rendererIn, ItemInHandRenderer itemInHandRenderer) {
        super(rendererIn, itemInHandRenderer);
        this.itemInHandRenderer = itemInHandRenderer;
    }

    /** 图层被复制（渲染器重建）时保持同一套过滤，别退回 女仆框架 原版 */
    @Override
    public GeoLayerRenderer<T, R> copy(R rendererIn) {
        return new AngelHeldLayer<>(rendererIn, this.itemInHandRenderer);
    }

    /**
     * R1919：霜翼专武优先挂到模型专用挂点 FrostwingLocator（父级 UpperBody，由动画控制枪身朝向与后坐）。
     * 找不到挂点时返回 false，调用方回退原右手定位器。
     */
    private static boolean translateToFrostwing(ILocationModel model, PoseStack poseStack) {
        if (!(model instanceof AnimatedGeoModel animated)) {
            return false;
        }
        AnimatedGeoBone target = animated.bones().get("FrostwingLocator");
        if (target == null) {
            return false;
        }
        List<ILocationBone> chain = new ArrayList<>();
        AnimatedGeoBone cur = target;
        for (int guard = 0; cur != null && guard < 64; guard++) {
            chain.add(cur);
            GeoBone parent = cur.geoBone() == null ? null : cur.geoBone().parent();
            if (parent == null) {
                break;
            }
            cur = animated.bones().get(parent.name());
        }
        java.util.Collections.reverse(chain);
        RenderUtils.prepMatrixForLocator(poseStack, chain);
        return true;
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource bufferSource, int light, T livingEntity,
                       float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel bookAngel
                && AngelAnimatable.of(bookAngel).readingBook()
                && !AngelAnimatable.of(bookAngel).holdItemsHidden()) {
            ILocationModel bookModel = getLocationModel(livingEntity);
            if (bookModel != null) {
                poseStack.pushPose();
                boolean bookLocated = translateToHand(HumanoidArm.RIGHT, poseStack, bookModel);
                if (!bookLocated) {
                    poseStack.translate(0.0D, -0.0625D, -0.1D);
                    poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
                }
                this.itemInHandRenderer.renderItem(livingEntity,
                        new ItemStack(com.maidsmart.ProMaidMod.NAMELESS_CHAPTER.get()),
                        ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, false, poseStack, bufferSource, light);
                poseStack.popPose();
            }
        }
        if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel angel
                && com.maidsmart.angel.AngelFrostwing.isActive(angel)
                && !AngelAnimatable.of(angel).holdItemsHidden()) {
            ILocationModel model = getLocationModel(livingEntity);
            if (model != null) {
                poseStack.pushPose();
                boolean located = translateToFrostwing(model, poseStack);
                if (!located) {
                    located = translateToHand(HumanoidArm.RIGHT, poseStack, model);
                }
                if (!located) {
                    poseStack.translate(0.0D, -0.0625D, -0.1D);
                    poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
                }
                AngelFrostwingFxClient.orientAndCapture(angel, poseStack, partialTicks);
                AngelFrostwingRenderer.render(angel, poseStack, bufferSource, light, partialTicks);
                poseStack.popPose();
            }
        }
        super.render(poseStack, bufferSource, light, livingEntity, limbSwing, limbSwingAmount,
                partialTicks, ageInTicks, netHeadYaw, headPitch);
    }

    @Override
    protected void renderArmWithItem(T livingEntity, ItemStack itemStack, ILocationModel geoModel,
                                     ItemDisplayContext displayContext, HumanoidArm arm,
                                     PoseStack poseStack, MultiBufferSource bufferSource, int light) {
        // R1383：亮相 / 换段 / 退场期间她身上的东西正在被整体换掉，画出来就是穿帮
        if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel angel
                && AngelAnimatable.of(angel).holdItemsHidden()) {
            return;
        }
        if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel angel
                && com.maidsmart.angel.AngelFrostwing.isActive(angel)
                && displayContext == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) {
            return;
        }
        // R1403：盾牌常驻副手时一律不画（换手/临时装备时会"忽然冒出"）。
        // R1767：真的在举盾（正在使用副手盾）时画出来——不然"她用过盾牌"根本看不见。
        if (itemStack.getItem() instanceof ShieldItem) {
            boolean usingShield = livingEntity.isUsingItem()
                    && livingEntity.getUsedItemHand()
                    == net.minecraft.world.InteractionHand.OFF_HAND;
            // R1884：被动格挡不占「使用物品」槽，但盾确实在挡——照样画出来。
            // R1886：口径改为「非切磋：1 段冲锋 / 2 段非激流 / 3~9 段整段；
            // 切磋：1 段冲锋 / 2~3 段不被动举 / 4~9 段整段」。不在被动档时只在原版举盾
            // （usingShield）时画。切磋位走客户端缓存，阶段与旋转标志走同步数据。
            boolean passiveGuard = false;
            if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel guardAngel) {
                boolean duel = com.maidsmart.angel.AngelStateNetworking.duelOf(guardAngel.getId())
                        && com.maidsmart.angel.AngelRules.duelProtection();
                passiveGuard = com.maidsmart.combat.SpearShieldGuard
                        .passiveShieldUp(guardAngel, duel);
            }
            if (!usingShield && !passiveGuard) {
                return;
            }
        }
        super.renderArmWithItem(livingEntity, itemStack, geoModel, displayContext, arm,
                poseStack, bufferSource, light);
    }
}
