package com.maidsmart.angel;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 枪弹天使第 4 段起的专属 BGM 声音事件（NeoForge 1.21.1）。
 *
 * <p>音频本体是 {@code assets/maid_smart/sounds/bgm_bullet_angel.ogg}，
 * 由 {@code assets/maid_smart/sounds.json} 登记（{@code stream:false}，循环由客户端实例负责）。
 */
public final class AngelSounds {

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(net.minecraft.core.registries.Registries.SOUND_EVENT, "maid_smart");

    /** 第 4 段（鞘翅阶段）起播放的战斗 BGM。 */
    public static final DeferredHolder<SoundEvent, SoundEvent> BGM =
            register("bgm_bullet_angel");

    private AngelSounds() {
    }

    private static DeferredHolder<SoundEvent, SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath("maid_smart", name)));
    }

    public static SoundEvent bgm() {
        return BGM.get();
    }

    public static void register(IEventBus modBus) {
        SOUNDS.register(modBus);
    }
}
