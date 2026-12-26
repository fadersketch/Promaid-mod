package com.maidsmart.combat;

import com.maidsmart.angel.AngelRules;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * R2106：守望之盾 · 萨赫利尔的携带守望模式（仅限玩家）。
 *
 * <p>玩家物品栏携带任意一面处于守望模式的 {@link AngelShieldItem} 时，正面来袭的伤害按原版
 * 举盾规则代挡：{@code bypasses_shield} 不挡、穿透箭不挡、只挡正面；手动举盾时交给原版/既有
 * 天使切磋格挡链处理，避免重复结算。</p>
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class AngelShieldGuard {

    private AngelShieldGuard() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        try {
            if (event.isCanceled() || !(event.getEntity() instanceof Player player)) {
                return;
            }
            if (player.m_9236_() == null || player.m_9236_().f_46443_
                    || event.getAmount() <= 0.0F) {
                return;
            }
            if (AngelRules.tryBlockWithCarriedShield(player, event.getSource(), event.getAmount())) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelShieldGuard", ignored);
        }
    }
}
