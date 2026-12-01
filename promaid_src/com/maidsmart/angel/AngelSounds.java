package com.maidsmart.angel;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * 枪弹天使第 4 段起的专属 BGM 声音事件。
 *
 * <p>音频本体是 {@code assets/maid_smart/sounds/bgm_bullet_angel.ogg}，
 * 由 {@code assets/maid_smart/sounds.json} 登记（{@code stream:false}，循环由客户端实例负责）。
 * 注册方式与 {@code DaYunSounds} 同源：可变距离音效 + {@code DeferredRegister}。
 */
public final class AngelSounds {

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, "maid_smart");

    /** 第 4 段（鞘翅阶段）起播放的战斗 BGM。 */
    public static final RegistryObject<SoundEvent> BGM = register("bgm_bullet_angel");

    private AngelSounds() {
    }

    private static RegistryObject<SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.m_262824_(
                new ResourceLocation("maid_smart", name)));
    }

    public static SoundEvent bgm() {
        return BGM.get();
    }

    public static void register(net.minecraftforge.eventbus.api.IEventBus bus) {
        SOUNDS.register(bus);
    }
}
