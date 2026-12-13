package com.maidsmart.angel;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.RecordItem;

/**
 * R1881：击败枪弹天使后 50% 掉落的唱片。
 *
 * <p>曲目与第 4 段战斗 BGM 同一首（{@code maid_smart:bgm_bullet_angel}），
 * 放进唱片机即可播放，使用方式与原版唱片一致。
 */
public final class AngelBgmDiscItem extends RecordItem {

    /** 音源 159.63 秒 ≈ 3193 刻。 */
    private static final int LENGTH_TICKS = 3193;

    public AngelBgmDiscItem() {
        // RecordItem 构造时要拿一个已注册 SoundEvent 的 delegate；声音注册与物品注册
        // 谁先跑没有保证，先用一个原版已注册音效占位，真正播放走下面的 getSound()。
        super(15, placeholderSound(),
                new Item.Properties().m_41503_(1).m_41497_(Rarity.RARE),
                LENGTH_TICKS);
    }

    private static SoundEvent placeholderSound() {
        try {
            SoundEvent own = AngelSounds.BGM.get();
            if (own != null) {
                return own;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBgmDiscItem.sound", ignored);
        }
        return SoundEvents.f_11852_;
    }

    @Override
    public SoundEvent m_43051_() {
        return AngelSounds.bgm();
    }
}
