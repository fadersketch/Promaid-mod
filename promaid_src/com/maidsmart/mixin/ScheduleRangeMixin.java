package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.SchedulePos;
import net.minecraftforge.common.ForgeConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 早期内部一百八十三（反馈："在排班状态下，增大活动的范围"）：
 * 女仆框架 home 模式（排班必进）的 SchedulePos.restrictTo 用 女仆框架 自带配置
 * MAID_WORK_RANGE / MAID_IDLE_RANGE / MAID_SLEEP_RANGE（默认只有 8~16 格）
 * 收紧女仆活动半径——原版"限制区"机制下女仆出圈会被拉回，排班状态稍微离远
 * 一点就不行。本 mixin 把这三处半径取值改为 max(promaid「排班活动半径」,
 * 女仆框架 设置)——promaid 值是下限（早期内部五百六十二起默认 12，回归 女仆框架 原版量级），
 * 女仆框架 调更大也尊重。
 */
@Mixin(value = SchedulePos.class, priority = 500)
public abstract class ScheduleRangeMixin {
    @Redirect(method = "restrictTo(Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/common/ForgeConfigSpec$IntValue;get()Ljava/lang/Object;"), require = 0)
    private Object maidsmart$scheduleActivityRange(ForgeConfigSpec.IntValue tlmRange) {
        // 早期内部八百三十五：本项可以整条关掉（DIY 预设会关）——关掉就完全用 女仆框架 自己那三个半径
        if (!com.maidsmart.config.MaidSmartConfig.MISC_SCHEDULE_RANGE_FLOOR.get()) {
            return tlmRange.get();
        }
        return Math.max(com.maidsmart.config.MaidSmartConfig.SCHEDULE_ACTIVITY_RANGE.get(),
                tlmRange.get());
    }
}
