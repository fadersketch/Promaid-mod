package com.maidsmart.client;

import com.maidsmart.combat.AngelSpearItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * R2052：专武长矛客户端逐拍逻辑——受击反馈计时与“蓄力时可起跑”。
 */
@Mod.EventBusSubscriber(modid = "promaid", value = Dist.CLIENT)
public final class AngelSpearClientEvents {

    private static final int SPRINT_TAP_WINDOW = 7;
    private static int sprintTapTimer;
    private static boolean wasPressingForward;

    private AngelSpearClientEvents() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.m_91087_();
        LocalPlayer player = mc.f_91074_;
        if (player == null) {
            resetSprint();
            return;
        }
        AngelSpearAnimations.tickHitFeedback();
        boolean usingSpear = isUsingSpear(player);
        boolean pressingForward = player.f_108618_.f_108567_ >= 0.8F;
        if (usingSpear) {
            boolean sprintKeyDown = mc.f_91066_.f_92091_.m_90857_();
            if (pressingForward && canStartSprinting(player)) {
                if (sprintKeyDown) {
                    player.m_6858_(true);
                    sprintTapTimer = 0;
                } else if (!wasPressingForward) {
                    if (sprintTapTimer > 0) {
                        player.m_6858_(true);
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

    private static boolean isUsingSpear(LocalPlayer player) {
        ItemStack use = player.m_21211_();
        return player.m_6117_() && !use.m_41619_() && use.m_41720_() instanceof AngelSpearItem;
    }

    private static boolean canStartSprinting(LocalPlayer player) {
        return !player.m_20142_() && !player.m_6047_() && !player.m_20159_()
                && !player.m_21023_(MobEffects.f_19610_)
                && ((float) player.m_36324_().m_38702_() > 6.0F
                || player.m_150110_().f_35936_);
    }

    private static void resetSprint() {
        sprintTapTimer = 0;
        wasPressingForward = false;
    }
}
