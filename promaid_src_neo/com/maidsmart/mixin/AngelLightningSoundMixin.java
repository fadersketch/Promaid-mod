package com.maidsmart.mixin;

import com.maidsmart.angel.AngelLightningBolt;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.LightningBolt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * R1455：金色闪电静音——原版 {@link LightningBolt#tick()} 在 life == 2 的客户端分支
 * 会连播两次本地声音（雷声 + 落地声）。这里只改 {@code playLocalSound} 的 SoundEvent 实参，
 * 把 {@link AngelLightningBolt} 的两处都换成无定义的静音事件；折线渲染与闪光不受影响。
 *
 * 不用 {@code @Redirect}：原版热点方法上的 Redirect 会和别的模组抢同一条指令，护栏禁止。
 * 两处调用用 ordinal 区分，全部 {@code require = 0}——没命中最多是重新听见雷声，不会崩。
 */
@Mixin(LightningBolt.class)
public abstract class AngelLightningSoundMixin {

    /** 未在 sounds.json 注册的静音事件：SoundManager 查不到条目，直接 no-op。 */
    @Unique
    private static final SoundEvent PROMAID_SILENT =
            SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("promaid", "silent_lightning"));

    @ModifyArg(method = "tick", require = 0, index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;"
                    + "Lnet/minecraft/sounds/SoundSource;FFZ)V",
            ordinal = 0))
    private SoundEvent promaid$silenceThunder(SoundEvent sound) {
        return (Object) this instanceof AngelLightningBolt ? PROMAID_SILENT : sound;
    }

    @ModifyArg(method = "tick", require = 0, index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;"
                    + "Lnet/minecraft/sounds/SoundSource;FFZ)V",
            ordinal = 1))
    private SoundEvent promaid$silenceImpact(SoundEvent sound) {
        return (Object) this instanceof AngelLightningBolt ? PROMAID_SILENT : sound;
    }
}
