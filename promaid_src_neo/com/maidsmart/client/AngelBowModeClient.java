package com.maidsmart.client;

import com.maidsmart.combat.AngelWeaponModes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * R2053：专武弓模式切换的客户端表现计时。
 *
 * <p>客户端直接观察玩家手持弓的连射标记变化（短按右击客户端也会走
 * {@code releaseUsing}），变化后播放约 0.5 秒的第一/第三人称抬弓翻转动画；
 * 不需要新增网络包。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AngelBowModeClient {

    public static final int DURATION_TICKS = 10;

    private static final Map<UUID, String> LAST_MAIN = new HashMap<>();
    private static final Map<UUID, String> LAST_OFF = new HashMap<>();
    private static final Map<UUID, Long> SWITCH_START = new HashMap<>();
    private static long clientTick;

    private AngelBowModeClient() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ++clientTick;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            LAST_MAIN.clear();
            LAST_OFF.clear();
            SWITCH_START.clear();
            return;
        }
        SWITCH_START.entrySet().removeIf(e -> clientTick - e.getValue() >= DURATION_TICKS);
        Set<UUID> seen = new HashSet<>();
        updatePlayer(mc.player, seen);
        for (AbstractClientPlayer player : mc.level.players()) {
            if (player != mc.player) {
                updatePlayer(player, seen);
            }
        }
        LAST_MAIN.keySet().removeIf(id -> !seen.contains(id));
        LAST_OFF.keySet().removeIf(id -> !seen.contains(id));
    }

    private static void updatePlayer(Player player, Set<UUID> seen) {
        UUID id = player.getUUID();
        seen.add(id);
        updateHand(id, player.getMainHandItem(), LAST_MAIN);
        updateHand(id, player.getOffhandItem(), LAST_OFF);
    }

    private static void updateHand(UUID id, ItemStack stack, Map<UUID, String> last) {
        String signature = AngelWeaponModes.modeSignature(stack);
        if (signature != null) {
            String previous = last.put(id, signature);
            if (previous != null && !previous.equals(signature)) {
                SWITCH_START.put(id, clientTick);
            }
        } else {
            last.remove(id);
        }
    }

    /** 返回 0~1 的切换动画进度；没有动画时返回 -1。 */
    public static float progress(net.minecraft.world.entity.Entity entity, float partialTick) {
        if (entity == null) {
            return -1.0F;
        }
        Long start = SWITCH_START.get(entity.getUUID());
        if (start == null) {
            return -1.0F;
        }
        float progress = (clientTick - start + partialTick) / (float) DURATION_TICKS;
        return progress < 0.0F || progress >= 1.0F ? -1.0F : progress;
    }
}
