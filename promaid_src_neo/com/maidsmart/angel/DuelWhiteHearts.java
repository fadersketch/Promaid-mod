package com.maidsmart.angel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * R1879：切磋白心——独立于原版 absorption 的自定义血量层（NeoForge 镜像）。
 *
 * <p>参考 hatmod 的绿心骨架：数值只存在服务端，每变一次推给本人；受击时先扣这一层，
 * 扣不完才轮到原版黄心/红心。和白心（绿心）不同，白心**不会随时间衰减**，只在被伤害
 * 消耗或切磋结束时清零。
 *
 * <p>白心存在期间视为「霸体」：不受到击退、不被附着火焰。打碎白心的那一击按命中前
 * 的状态判定，因此同样吃霸体——这一击可以扣光白心，但不能把玩家打退或点燃。
 *
 * <p>1.21.1 的 {@code LivingDamageEvent.Pre} 已经是护甲/抗性/保护之后、原版吸收之前，
 * 所以这里直接扣白心，不需要像 1.20.1 那样手动折算护甲。
 */
public final class DuelWhiteHearts {

    /** 一颗心 2 点。 */
    private static final float POINTS_PER_HEART = 2.0F;
    /** 破层那一击的霸体宽限：本拍与下一拍仍灭火焰/挡击退。 */
    private static final long SUPER_ARMOR_GRACE_TICKS = 2L;

    /** 玩家 -> 当前白心点数。只属于切磋补给，不写入玩家 NBT。 */
    private static final Map<UUID, Float> WHITE = new ConcurrentHashMap<>();
    /** 玩家 -> 霸体宽限截止的游戏时间（含破层那一击）。 */
    private static final Map<UUID, Long> SUPER_ARMOR_UNTIL = new ConcurrentHashMap<>();

    public DuelWhiteHearts() {
    }

    /** 当前白心点数。 */
    public static float amount(Player player) {
        if (player == null) {
            return 0.0F;
        }
        Float value = WHITE.get(player.getUUID());
        return value == null ? 0.0F : value;
    }

    /** 切磋补给：补到本轮额定值，不叠加；已经满额时不重复发。 */
    public static void grant(Player player, float target, int phase) {
        if (!(player instanceof ServerPlayer server) || server.level().isClientSide()
                || !AngelTuning.duelAbsorbEnable()) {
            return;
        }
        if (target <= 0.0F) {
            if (amount(server) > 0.0F) {
                clear(server);
            }
            return;
        }
        float own = amount(server);
        if (own >= target - 0.05F) {
            if (own > target + 0.05F) {
                // R1881：上一场/上一段遗留超过本轮额度——压回额定值，否则低段位会显示超过本轮额度。
                set(server, target);
                com.maidsmart.tool.PromaidLog.log("切磋白心",
                        "第 " + phase + " 段压回 " + target + " 点（"
                                + (target / POINTS_PER_HEART) + " 颗；原 " + own + " 点）");
            } else {
                // R1880：满额也每轮同步一次，客户端丢包/重登后不会停在旧值。
                DuelWhiteHeartsNetworking.send(server, own);
            }
            return;
        }
        set(server, target);
        // R1881：带上段位，实机可直接核对 1~4 段 5 点、5~9 段 10 点。
        com.maidsmart.tool.PromaidLog.log("切磋白心",
                "第 " + phase + " 段补到 " + target + " 点（"
                        + (target / POINTS_PER_HEART) + " 颗）");
    }

    /** 切磋结束：拿走全部白心；金苹果/夺器的原版 absorption 原样保留。 */
    public static void clear(Player player) {
        if (!(player instanceof ServerPlayer server) || server.level().isClientSide()) {
            return;
        }
        float had = amount(player);
        forget(server);
        DuelWhiteHeartsNetworking.send(server, 0.0F);
        if (had > 0.0F) {
            com.maidsmart.tool.PromaidLog.log("切磋白心", "收场清零 " + had + " 点");
        }
    }

    /** 只清服务端状态，不再发包（掉线/服务器停止）。 */
    private static void forget(Player player) {
        if (player == null) {
            return;
        }
        WHITE.remove(player.getUUID());
        SUPER_ARMOR_UNTIL.remove(player.getUUID());
    }

    private static void set(ServerPlayer player, float value) {
        if (value <= 0.0F) {
            forget(player);
            DuelWhiteHeartsNetworking.send(player, 0.0F);
            return;
        }
        WHITE.put(player.getUUID(), value);
        DuelWhiteHeartsNetworking.send(player, value);
    }

    /** R1925：白心次数盾——每次天使攻击只扣 1 颗（2 点），返回本次是否扣到了白心。 */
    public static boolean absorbOneHeart(Player player) {
        if (!(player instanceof ServerPlayer server) || server.level().isClientSide()) {
            return false;
        }
        float white = amount(server);
        if (white <= 0.0F) {
            return false;
        }
        set(server, Math.max(0.0F, white - POINTS_PER_HEART));
        SUPER_ARMOR_UNTIL.put(server.getUUID(),
                server.level().getGameTime() + SUPER_ARMOR_GRACE_TICKS);
        return true;
    }

    /** 用白心挡这一击；{@code damage} 已是护甲后、原版吸收前的数值。 */
    private static float absorb(ServerPlayer player, float damage) {
        float white = amount(player);
        if (white <= 0.0F || damage <= 0.0F) {
            return damage;
        }
        float absorbed = Math.min(white, damage);
        set(player, white - absorbed);
        return Math.max(0.0F, damage - absorbed);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLivingDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        float before = amount(player);
        if (before <= 0.0F || event.getNewDamage() <= 0.0F) {
            return;
        }
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return; // /kill、虚空等必死伤害不吃白心
        }
        long now = player.level().getGameTime();
        // R1925：天使来源的攻击改为次数盾——每次命中固定扣 1 颗（2 点），不伤生命。
        if (AngelRules.isAngelDamageSource(event.getSource())) {
            SUPER_ARMOR_UNTIL.put(player.getUUID(), now + SUPER_ARMOR_GRACE_TICKS);
            set(player, Math.max(0.0F, before - POINTS_PER_HEART));
            event.setNewDamage(0.0F);
            return;
        }
        // 命中前就有白心：这一击即使把白心打光，也保留霸体。
        SUPER_ARMOR_UNTIL.put(player.getUUID(), now + SUPER_ARMOR_GRACE_TICKS);
        float remaining = absorb(player, event.getNewDamage());
        if (remaining < event.getNewDamage()) {
            event.setNewDamage(remaining);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onKnockBack(LivingKnockBackEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        long now = player.level().getGameTime();
        Long until = SUPER_ARMOR_UNTIL.get(player.getUUID());
        if (amount(player) > 0.0F || (until != null && until >= now)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        long now = player.level().getGameTime();
        Long until = SUPER_ARMOR_UNTIL.get(player.getUUID());
        boolean grace = until != null && until >= now;
        if (amount(player) > 0.0F || grace) {
            if (player.getRemainingFireTicks() > 0) {
                player.clearFire(); // 白心存在时不会被火焰附着
            }
        }
        if (until != null && until < now) {
            SUPER_ARMOR_UNTIL.remove(player.getUUID());
        }
        // 总开关在切磋中途关掉：不再补给，并把存量清掉。
        if (!AngelTuning.duelAbsorbEnable() && amount(player) > 0.0F) {
            clear(player);
        }
    }

    @SubscribeEvent
    public void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            // 重登先同步一次（通常是 0），清掉客户端可能残留的旧 HUD。
            DuelWhiteHeartsNetworking.send(player, amount(player));
        }
    }

    @SubscribeEvent
    public void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        forget(event.getEntity());
    }

    @SubscribeEvent
    public void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        forget(event.getEntity());
        if (event.getEntity() instanceof ServerPlayer player) {
            DuelWhiteHeartsNetworking.send(player, 0.0F);
        }
    }

    @SubscribeEvent
    public void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
            DuelWhiteHeartsNetworking.send(player, 0.0F);
        }
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        WHITE.clear();
        SUPER_ARMOR_UNTIL.clear();
    }
}
