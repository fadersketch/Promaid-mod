package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.geckolayer.GeckoLayerMaidHeld;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeoLayerRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoEntityRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.ILocationModel;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;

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

    @Override
    protected void renderArmWithItem(T livingEntity, ItemStack itemStack, ILocationModel geoModel,
                                     ItemDisplayContext displayContext, HumanoidArm arm,
                                     PoseStack poseStack, MultiBufferSource bufferSource, int light) {
        // R1383：亮相 / 换段 / 退场期间她身上的东西正在被整体换掉，画出来就是穿帮
        if (livingEntity instanceof com.maidsmart.angel.EntityBulletAngel angel
                && AngelAnimatable.of(angel).holdItemsHidden()) {
            return;
        }
        // R1403：盾牌常驻副手时一律不画（换手/临时装备时会"忽然冒出"）。
        // R1767：真的在举盾（正在使用副手盾）时画出来——不然"她用过盾牌"根本看不见。
        if (itemStack.getItem() instanceof ShieldItem) {
            boolean usingShield = livingEntity.isUsingItem()
                    && livingEntity.getUsedItemHand()
                    == net.minecraft.world.InteractionHand.OFF_HAND;
            if (!usingShield) {
                return;
            }
        }
        super.renderArmWithItem(livingEntity, itemStack, geoModel, displayContext, arm,
                poseStack, bufferSource, light);
    }
}
