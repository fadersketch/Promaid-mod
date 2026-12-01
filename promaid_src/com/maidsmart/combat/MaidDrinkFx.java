package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 女仆自己喝药水时的「持续喝」表现（R1281）。
 * <p>
 * 原版玩家喝药是 32 拍（1.6 秒）的持续动作：瓶子一直举着，每 4 拍播一次
 * {@code entity.generic.drink}。以前我们只在喝下那一刻播一声、瓶子亮 12 拍，
 * 观感是"啪一下就喝完了"。这里把音效按原版节奏摊到整段动作上，瓶子由
 * {@link BombPose} 按同一个拍数举着（展示件只发客户端，服务端槽位不动）。
 * <p>
 * 每 tick 由常驻 core 行为 {@code MaidToolAutoEquipBehavior} 驱动（与 BombPose 同一处）；
 * 记录最多存活 48 拍，任务被强杀/女仆被收走都不会留下空转。
 */
public final class MaidDrinkFx {

    /** 原版 {@code LivingEntity.updateUsingItem} 的节奏：每 4 拍一声 */
    private static final int SOUND_EVERY = 4;
    /** 每只女仆：{剩余拍数, 距离下一声的拍数} */
    private static final Map<UUID, int[]> ACTIVE = new HashMap<>();

    private MaidDrinkFx() {
    }

    /** 开始一段"持续喝"：立刻播第一声，之后每 4 拍一次，直到 ticks 走完。 */
    public static void start(EntityMaid maid, int ticks) {
        if (maid == null) {
            return;
        }
        try {
            if (ACTIVE.size() > 64) {
                ACTIVE.clear();
            }
            ACTIVE.put(maid.m_20148_(), new int[]{Math.max(8, ticks), SOUND_EVERY});
            playDrink(maid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidDrinkFx", ignored);
        }
    }

    /** 每 tick 一次：到点补一声喝下音，走完就丢记录（无记录时零开销）。 */
    public static void tick(EntityMaid maid) {
        if (ACTIVE.isEmpty() || maid == null) {
            return;
        }
        UUID id = maid.m_20148_();
        int[] st = ACTIVE.get(id);
        if (st == null) {
            return;
        }
        if (--st[0] <= 0) {
            ACTIVE.remove(id);
            return;
        }
        if (--st[1] <= 0) {
            st[1] = SOUND_EVERY;
            playDrink(maid);
        }
    }

    /** 原版音量/音高：0.5 与 0.9~1.0 随机（与 {@code LivingEntity.updateUsingItem} 一致）。 */
    private static void playDrink(EntityMaid maid) {
        try {
            net.minecraft.sounds.SoundEvent snd = net.minecraftforge.registries.ForgeRegistries.SOUND_EVENTS
                    .getValue(new net.minecraft.resources.ResourceLocation("minecraft:entity.generic.drink"));
            if (snd == null) {
                return;
            }
            maid.m_9236_().m_5594_(null, maid.m_20183_(), snd,
                    net.minecraft.sounds.SoundSource.NEUTRAL, 0.5f,
                    0.9f + maid.m_9236_().m_213780_().m_188501_() * 0.1f);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidDrinkFx", ignored);
        }
    }
}
