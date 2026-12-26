package com.maidsmart.combat;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * R2043：内置移植武器的玩家侧事件口径。
 *
 * <p>长矛左键不走原版挥砍，而是由本事件取消后执行直线戳刺；重锤在 1.20.1 缺少
 * {@code Item.getAttackDamageBonus}，所以下落三段加成在受击事件里补算。
 * 女仆/天使的同类结算仍由 {@link MaidMaceSmashBehavior} 与内置长矛兼容层驱动。
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class AngelWeaponEvents {

    private AngelWeaponEvents() {
    }

    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player == null || player.m_9236_().f_46443_) {
            return;
        }
        ItemStack stack = player.m_21205_();
        if (!(stack.m_41720_() instanceof AngelSpearItem spear)) {
            return;
        }
        event.setCanceled(true);
        if (!spear.canPlayerPerformStab(player)) {
            return;
        }
        spear.performStabAttack(player, stack, EquipmentSlot.MAINHAND, true);
        player.m_36334_();
    }

    /** R2052：玩家蓄力/持矛冲锋时同步 ×1.25 移速修正。 */
    @SubscribeEvent
    public static void onPlayerTick(net.minecraftforge.event.TickEvent.PlayerTickEvent event) {
        if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
            AngelSpearItem.updateChargeSpeed(event.player);
            AngelTridentItem.tickPlayerTrail(event.player);
            AngelWeaponModes.updateMaceAttackSpeed(event.player);
        }
    }

    /** R2052：手持专武重锤的玩家与攻击模式手持重锤的女仆免疫坠落伤害。 */

    @SubscribeEvent
    public static void onLivingFall(net.minecraftforge.event.entity.living.LivingFallEvent event) {
        if (event.getEntity() != null && AngelMaceItem.preventsFallDamage(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onMaceHurt(LivingHurtEvent event) {
        if (event.isCanceled() || event.getAmount() <= 0.0F
                || AngelWeaponModes.isAoeInProgress()) {
            return;
        }
        net.minecraft.world.damagesource.DamageSource source = event.getSource();
        net.minecraft.world.entity.Entity cause = source.m_7639_() != null
                ? source.m_7639_() : source.m_7640_();
        if (!(cause instanceof net.minecraft.world.entity.LivingEntity attacker)
                || source.m_7640_() != attacker) {
            return;
        }
        ItemStack weapon = attacker.m_21205_();
        if (!(weapon.m_41720_() instanceof AngelMaceItem)) {
            return;
        }
        float amount = event.getAmount();
        if (attacker instanceof Player player && AngelMaceItem.canSmashAttack(player)) {
            float fall = player.f_19789_;
            amount += AngelMaceItem.fallBonus(fall);
            amount += AngelWeaponEnchants.maceDensityBonus(weapon, fall);
        }
        // R2063：1.20.1 无原版破甲，按实际等级（至少内置 IV）统一折算。
        amount = AngelWeaponEnchants.applyBreachEffective(amount, event.getEntity(), weapon);
        event.setAmount(amount);
    }

    /** R2063：专武命中敌人后随机生成白莲特效（玩家/女仆/天使/专武箭矢统一走伤害事件）。 */
    @SubscribeEvent
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event.isCanceled() || event.getAmount() <= 0.0F) {
            return;
        }
        AngelWeaponHitEffects.handleDamage(event.getEntity(), event.getSource(), event.getAmount());
    }
}
