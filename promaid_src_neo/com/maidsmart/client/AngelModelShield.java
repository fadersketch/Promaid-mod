package com.maidsmart.client;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * R1807：天使模型的客户端动画屏蔽。
 *
 * <p>把女仆模型改成 {@code maid_smart:bullet_angel_maid} 后，可爱互动会在低血时把逃命动作
 * （162~164 等 ≥100 的自定义 ID）写进 {@code EntityMaid.animationId}；天使模型包里没有这些
 * 动作，渲染层会把整套模型吞掉，表现就是「低血建模消失」。这里在客户端每刻把该模型上的
 * 外模自定义 ID 清回 0——坛天使自己的动作由 {@link AngelAnimatable} 独立驱动，不读这个字段。
 */
public final class AngelModelShield {
    private static final String ANGEL_MODEL = "maid_smart:bullet_angel_maid";
    private static final double RANGE = 64.0D;

    private AngelModelShield() {
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return;
        }
        List<EntityMaid> maids = mc.level.getEntitiesOfClass(EntityMaid.class,
                mc.player.getBoundingBox().inflate(RANGE),
                maid -> maid != null && ANGEL_MODEL.equals(maid.getModelId()));
        for (EntityMaid maid : maids) {
            if (maid instanceof EntityBulletAngel || (maid != null && ANGEL_MODEL.equals(maid.getModelId()))) {
                clear(maid);
            }
        }
    }

    private static void clear(EntityMaid maid) {
        if (maid.animationId >= 100) {
            maid.animationId = 0;
            maid.animationRecordTime = System.currentTimeMillis();
            maid.shouldReset = true;
        }
    }
}
