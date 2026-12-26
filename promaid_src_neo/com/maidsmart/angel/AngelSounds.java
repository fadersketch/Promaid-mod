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

    /** R1921：霜翼狙击开火的内置 AWM 枪声（近距可变距离音效）。 */
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_SHOT =
            register("angel_frostwing_awm");

    /** R1922：霜翼 AWM 拉栓各阶段音效。 */
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_LEAVE = register("angel_frostwing_bolt_leave");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_TOUCH = register("angel_frostwing_bolt_touch");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_LIFT = register("angel_frostwing_bolt_lift");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_BACK = register("angel_frostwing_bolt_back");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_PUSH = register("angel_frostwing_bolt_push");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_LOCK = register("angel_frostwing_bolt_lock");
    public static final DeferredHolder<SoundEvent, SoundEvent> FROSTWING_BOLT_RETURN = register("angel_frostwing_bolt_return");

    private AngelSounds() {
    }

    private static DeferredHolder<SoundEvent, SoundEvent> register(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath("maid_smart", name)));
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

    public static void register(IEventBus modBus) {
        SOUNDS.register(modBus);
    }
}
