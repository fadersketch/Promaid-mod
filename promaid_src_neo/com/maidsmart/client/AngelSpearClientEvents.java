package com.maidsmart.client;

import com.maidsmart.combat.AngelSpearItem;
import com.maidsmart.combat.AngelSpearNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * R2052：专武长矛客户端逐拍逻辑——受击反馈计时、蓄力时可起跑、左键对空戳刺请求。
 */
@EventBusSubscriber(modid = "promaid", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AngelSpearClientEvents {

    private static final int SPRINT_TAP_WINDOW = 7;
    private static int sprintTapTimer;
    private static boolean wasPressingForward;

    private AngelSpearClientEvents() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            resetSprint();
            return;
        }
        AngelSpearAnimations.tickHitFeedback();
        boolean usingSpear = isUsingSpear(player);
        boolean pressingForward = player.input.forwardImpulse >= 0.8F;
        if (usingSpear) {
            boolean sprintKeyDown = mc.options.keySprint.isDown();
            if (pressingForward && canStartSprinting(player)) {
                if (sprintKeyDown) {
                    player.setSprinting(true);
                    sprintTapTimer = 0;
                } else if (!wasPressingForward) {
                    if (sprintTapTimer > 0) {
                        player.setSprinting(true);
                        sprintTapTimer = 0;
                    } else {
                        sprintTapTimer = SPRINT_TAP_WINDOW;
                    }
                }
            }
        } else {
            sprintTapTimer = 0;
        }
        if (sprintTapTimer > 0) {
            --sprintTapTimer;
        }
        wasPressingForward = pressingForward;
    }

    @SubscribeEvent
    public static void onLeftClickEmpty(PlayerInteractEvent.LeftClickEmpty event) {
        LocalPlayer player = event.getEntity() instanceof LocalPlayer local ? local : null;
        if (player == null) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AngelSpearItem)) {
            return;
        }
        AngelSpearNetworking.sendStab();
    }

    private static boolean isUsingSpear(LocalPlayer player) {
        ItemStack use = player.getUseItem();
        return player.isUsingItem() && !use.isEmpty() && use.getItem() instanceof AngelSpearItem;
    }

    private static boolean canStartSprinting(LocalPlayer player) {
        return !player.isSprinting() && !player.isCrouching() && !player.isPassenger()
                && !player.hasEffect(MobEffects.BLINDNESS)
                && ((float) player.getFoodData().getFoodLevel() > 6.0F
                || player.getAbilities().mayfly);
    }

    private static void resetSprint() {
        sprintTapTimer = 0;
        wasPressingForward = false;
    }
}
