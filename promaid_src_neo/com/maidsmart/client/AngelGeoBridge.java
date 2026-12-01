package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.api.entity.IMaid;
import com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.MaidModelInfo;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeoLayerRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoEntity;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.IGeoEntityRenderer;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.animated.ILocationModel;
import com.maidsmart.angel.EntityBulletAngel;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;

/**
 * R1323：把 女仆框架 的「手持物品」图层接到天使身上。
 *
 * <p>{@code 渲染基类} 自己不画手持物（反编译确认：render 里没有任何
 * Item / Hand 调用），只有 {@code GeckoLayerMaidHeld} 会按右手/左手定位骨把主副手物品画出来。
 * 那一层要求渲染器实现 {@code 渲染接口}，而后者又要一个 {@code IGeoEntity}（女仆专用）。
 * 这里做一层最小桥：只把 {@code getGeoModel()} 接到天使自己的动画实例上，其余女仆字段空实现——
 * 手持图层本身从不读它们（反编译确认零处 getMaid / getRenderer 调用）。
 */
public final class AngelGeoBridge implements IGeoEntityRenderer<EntityBulletAngel> {
    private final AngelRenderer renderer;
    private final BridgeEntity geoEntity = new BridgeEntity();

    public AngelGeoBridge(AngelRenderer renderer, EntityRendererProvider.Context context) {
        this.renderer = renderer;
        // R1374：副手盾牌只在真的举盾时画，其余物品照旧
        renderer.addLayer(new AngelHeldLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public IGeoEntity getGeoEntity(EntityBulletAngel entity) {
        this.geoEntity.bind(entity);
        return this.geoEntity;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void addGeoLayerRenderer(GeoLayerRenderer<?, ?> layer) {
        this.renderer.addLayer((GeoLayerRenderer) layer);
    }

    /** 模型本身仍由 AngelRenderer 正常渲染；这一层只借 getGeoEntity 给手持图层用 */
    @Override
    public void geoRender(EntityBulletAngel entity, float yaw, float partialTicks,
                          PoseStack pose, MultiBufferSource buffers, int light) {
    }

    /** 只回答 getGeoModel()：位置模型 = 天使当前动画模型（含 RightHandLocator / LeftHandLocator） */
    private static final class BridgeEntity implements IGeoEntity {
        private EntityBulletAngel entity;

        void bind(EntityBulletAngel angel) {
            this.entity = angel;
        }

        @Override
        public IMaid getMaid() {
            return null;
        }

        @Override
        public MaidModelInfo getMaidInfo() {
            return null;
        }

        @Override
        public ILocationModel getGeoModel() {
            return this.entity == null ? null : AngelAnimatable.of(this.entity).getCurrentModel();
        }

        @Override
        public void setMaidInfo(MaidModelInfo info) {
        }

        @Override
        public void setYsmModel(String model, String texture) {
        }

        @Override
        public void updateRoamingVars(Object2FloatOpenHashMap<String> vars) {
        }
    }
}
