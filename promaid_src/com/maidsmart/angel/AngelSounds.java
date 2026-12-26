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
 * R1950：法术音效已全部切换为 Iron's Spells {@code SoundRegistry}，旧自制法术音效已移除。
 */
public final class AngelSounds {

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, "maid_smart");

    /** 第 4 段（鞘翅阶段）起播放的战斗 BGM。 */
    public static final RegistryObject<SoundEvent> BGM = register("bgm_bullet_angel");

    /** R1921：霜翼狙击开火的内置 AWM 枪声（近距可变距离音效）。 */
    public static final RegistryObject<SoundEvent> FROSTWING_SHOT = register("angel_frostwing_awm");

    /** R1922：霜翼 AWM 拉栓各阶段音效。 */
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_LEAVE = register("angel_frostwing_bolt_leave");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_TOUCH = register("angel_frostwing_bolt_touch");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_LIFT = register("angel_frostwing_bolt_lift");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_BACK = register("angel_frostwing_bolt_back");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_PUSH = register("angel_frostwing_bolt_push");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_LOCK = register("angel_frostwing_bolt_lock");
    public static final RegistryObject<SoundEvent> FROSTWING_BOLT_RETURN = register("angel_frostwing_bolt_return");

    private AngelSounds() {
    }

    private static RegistryObject<SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.m_262824_(
                new ResourceLocation("maid_smart", name)));
    }

    public static SoundEvent bgm() {
        return BGM.get();
    }

    /** R1921：霜翼狙击开火 AWM 枪声。 */
    public static SoundEvent frostwingShot() {
        return FROSTWING_SHOT.get();
    }

    public static SoundEvent frostwingBoltLeave() {
        return FROSTWING_BOLT_LEAVE.get();
    }

    public static SoundEvent frostwingBoltTouch() {
        return FROSTWING_BOLT_TOUCH.get();
    }

    public static SoundEvent frostwingBoltLift() {
        return FROSTWING_BOLT_LIFT.get();
    }

    public static SoundEvent frostwingBoltBack() {
        return FROSTWING_BOLT_BACK.get();
    }

    public static SoundEvent frostwingBoltPush() {
        return FROSTWING_BOLT_PUSH.get();
    }

    public static SoundEvent frostwingBoltLock() {
        return FROSTWING_BOLT_LOCK.get();
    }

    public static SoundEvent frostwingBoltReturn() {
        return FROSTWING_BOLT_RETURN.get();
    }

    public static void register(net.minecraftforge.eventbus.api.IEventBus bus) {
        SOUNDS.register(bus);
    }
}
