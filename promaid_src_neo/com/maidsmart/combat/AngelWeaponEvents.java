package com.maidsmart.combat;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

/**
 * R2043：内置移植武器的玩家侧事件口径。
 *
 * <p>长矛左键不走原版挥砍，而是由本事件取消后执行直线戳刺；重锤直接继承原版
 * {@code MaceItem}，其玩家侧下落加成与猛击效果由原版自行结算。
 * R2049：未附魔时也按满级破甲折算护甲前伤害。
 */
@EventBusSubscriber(modid = "promaid")
public final class AngelWeaponEvents {

    private AngelWeaponEvents() {
    }

    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player == null || player.level().isClientSide()) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AngelSpearItem spear)) {
            return;
        }
        event.setCanceled(true);
        if (!spear.canPlayerPerformStab(player)) {
            return;
        }
        spear.performStabAttack(player, stack, EquipmentSlot.MAINHAND, true);
        player.resetAttackStrengthTicker();
    }

    /** R2052：玩家蓄力/持矛冲锋时同步 ×1.25 移速修正。 */
    @SubscribeEvent
    public static void onPlayerTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        AngelSpearItem.updateChargeSpeed(event.getEntity());
        AngelTridentItem.tickPlayerTrail(event.getEntity());
        AngelWeaponModes.updateMaceAttackSpeed(event.getEntity());
    }

    /** R2052：手持专武重锤的玩家与攻击模式手持重锤的女仆免疫坠落伤害。 */
    @SubscribeEvent
    public static void onLivingFall(net.neoforged.neoforge.event.entity.living.LivingFallEvent event) {
        if (event.getEntity() != null && AngelMaceItem.preventsFallDamage(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onIncomingMaceDamage(LivingIncomingDamageEvent event) {
        if (event.isCanceled() || event.getAmount() <= 0.0F
                || AngelWeaponModes.isAoeInProgress()) {
            return;
        }
        DamageSource source = event.getSource();
        Entity cause = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
        if (!(cause instanceof LivingEntity attacker) || source.getDirectEntity() != attacker) {
            return;
        }
        ItemStack weapon = attacker.getWeaponItem();
        if (weapon == null || !(weapon.getItem() instanceof AngelMaceItem)) {
            return;
        }
        int actualBreach = AngelWeaponEnchants.level(weapon, "breach");
        event.setAmount(AngelWeaponEnchants.applyBreachToPreArmorDamage(
                event.getAmount(), event.getEntity(), actualBreach,
                AngelWeaponEnchants.MAX_BREACH));
    }

    /** R2063：专武命中敌人后随机生成白莲特效（玩家/女仆/天使/专武箭矢统一走伤害事件）。 */
    @SubscribeEvent
    public static void onLivingDamagePost(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0.0F) {
            return;
        }
        AngelWeaponHitEffects.handleDamage(event.getEntity(), event.getSource(),
                event.getNewDamage());
    }
}
