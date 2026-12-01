package com.maidsmart.angel;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * R1408 / R1438：把「别的模组替天使喂食」的右击交互抢回来。
 *
 * <p>喂食类外模的 {@code 喂食入口} 会在 {@code EntityInteract} 里往她空手塞一份食物
 * 副本、调 {@code startUsingItem}，再取消事件——玩家的"递吃的"被它截胡，食品还被扣掉，
 * 她还一直做进食动作。这里分两步：
 * <ol>
 *   <li>HIGHEST 先记下玩家那只手里的食物快照；</li>
 *   <li>LOWEST + receiveCanceled 清掉她手里的副本、按快照把玩家的食物补回去，
 *       再把交互交回 {@link EntityBulletAngel#m_6071_}（对话 / 递吃的 / 递花 / 三次挑战）。</li>
 * </ol>
 * 事件没被取消就什么都不做；普通女仆不受影响。
 * R1588：天使自己的喂食链路（{@code isFeedingBite()}）取消的事件不回收、不再转交。
 */
public final class AngelFeedGuard {

    /** 本次交互前玩家手里那份食物（只在一次事件分发内有效）。 */
    private static ItemStack savedFood = ItemStack.f_41583_;
    private static InteractionHand savedHand = InteractionHand.MAIN_HAND;

    private AngelFeedGuard() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void captureEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof EntityBulletAngel)) {
            return;
        }
        savedHand = event.getHand();
        savedFood = event.getEntity().m_21120_(savedHand).m_41777_();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof EntityBulletAngel angel)) {
            return;
        }
        Player player = event.getEntity();
        if (player.m_9236_().f_46443_) {
            return;
        }
        if (!event.isCanceled()) {
            return;
        }
        if (angel.isFeedingBite()) {
            // R1588：这次取消来自天使自己的喂食链路（食物已进她手、进食动作已开始）——
            // 不回收、不退款、不再交回 mobInteract，否则动作当场被打断、还会二次结算。
            savedFood = ItemStack.f_41583_;
            return;
        }
        angel.reclaimStolenFeed();
        // R1438：喂食模组把玩家手里的食物扣掉了——按快照补回，否则她这边根本看不到食物
        ItemStack now = player.m_21120_(savedHand);
        if (!savedFood.m_41619_()
                && (now.m_41619_() || now.m_41613_() < savedFood.m_41613_())) {
            player.m_21008_(savedHand, savedFood.m_41777_());
        }
        savedFood = ItemStack.f_41583_;
        // R1529：战斗期间喂食链路整体不触发——只把食物还回去，不再把交互交给她
        if (!angel.getPhase().combat()) {
            angel.m_6071_(player, savedHand);
        }
    }
}
