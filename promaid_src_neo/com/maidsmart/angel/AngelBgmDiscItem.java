package com.maidsmart.angel;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.EitherHolder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.JukeboxPlayable;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.item.Rarity;

/**
 * R1881：击败枪弹天使后 50% 掉落的唱片。
 *
 * <p>曲目与第 4 段战斗 BGM 同一首（{@code maid_smart:bgm_bullet_angel}），
 * 数据包里的 {@code jukebox_song/angel_bgm.json} 负责长度与描述；放进唱片机即播放。
 */
public final class AngelBgmDiscItem extends Item {

    public static final ResourceKey<JukeboxSong> SONG = ResourceKey.create(
            Registries.JUKEBOX_SONG,
            ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_bgm"));

    public AngelBgmDiscItem() {
        super(new Item.Properties().stacksTo(1).rarity(Rarity.RARE)
                .component(DataComponents.JUKEBOX_PLAYABLE,
                        new JukeboxPlayable(new EitherHolder<>(SONG), true)));
    }
}
