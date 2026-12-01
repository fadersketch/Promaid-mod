package com.maidsmart.angel;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * R1408：把「别的模组替天使喂食」的右击交互抢回来。
 *
 * <p>喂食类外模的 {@code 喂食入口} 会在 {@code EntityInteract} 里往她空手塞一份食物
 * 副本、调 {@code startUsingItem}，再取消事件——玩家的"递吃的"被它截胡，她还一直做进食动作。
 * 这里挂在 LOWEST + receiveCanceled：被取消时先收回副本（{@code reclaimStolenFeed}），
 * 再手动把交互交回她自己的 {@code mobInteract}（对话 / 递吃的 / 递花 / 三次挑战）。
 * 事件没被取消就什么都不做；普通女仆不受影响。
 * R1588：天使自己的喂食链路（{@code isFeedingBite()}）取消的事件不回收、不再转交。
 */
public final class AngelFeedGuard {

    private AngelFeedGuard() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof EntityBulletAngel angel)) {
            return;
        }
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (!event.isCanceled()) {
            return;
        }
        if (angel.isFeedingBite()) {
            // R1588：这次取消来自天使自己的喂食链路（食物已进她手、进食动作已开始）——
            // 不回收、不再交回 mobInteract，否则动作当场被打断、还会二次结算。
            return;
        }
        angel.reclaimStolenFeed();
        // R1529：战斗期间喂食链路整体不触发——只收回她嘴里的食物，不再把交互交给她
        if (!angel.getPhase().combat()) {
            angel.mobInteract(event.getEntity(), event.getHand());
        }
    }
}
