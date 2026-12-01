package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 玩家对女仆伤害策略（面板 {@code combat.playerDamageMode}）——女仆框架 原版 {@code 女仆基类.hurt}：
 * 玩家（且是该女仆主人）攻击时 {@code amount = clamp(amount / 5.0f, 0.0f, 2.0f)}——伤害 ÷5 封顶 2 点：
 * 原版剑 7 点 ÷5 ≈ 1.4 再被护甲减伤 ≈ 0（"看起来打不到"）；高伤武器（如更好的战斗模组剑 8~12 点）÷5 后仍
 * 能打满 2 点 + 击退反馈（"能打到"）。
 *
 * 模式：0 = 跟随 女仆框架 原版（÷5 封顶 2）；1 = 玩家伤害完全免疫（任何玩家，含陌生人/弓弩投掷物——HEAD 直接
 * return false）；2 = 无限制（解除 ÷5 压制）；3 = 有上限（单次伤害 = 女仆最大生命 ×
 * {@code playerDamageMaidCap}，默认 10%）；4 = 仅受到一点伤害（单次上限 1 点——被打有反馈但不疼）。
 *
 * 实现：HEAD 注入处理"完全免疫"；{@code @Redirect} 拦截 女仆框架 的 {@code clamp} 压制调用（{@code hurt} 内唯一
 * 一处）——mode 2/3/4 时把已 ÷5 的值还原再封顶。
 */
@Mixin(value = EntityMaid.class, priority = 500)
public abstract class MaidPlayerDamageMixin {

    private static final ThreadLocal<Boolean> OWNER_HIT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final java.util.Map<java.util.UUID, Long> HIT_LOG = new java.util.HashMap<>();

    @Inject(method = "m_6469_", at = @At("HEAD"), cancellable = true)
    private void maidsmart$playerDamageHead(DamageSource source, float amount,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (!com.maidsmart.tool.MaidScope.owned((EntityMaid) (Object) this)) {
            OWNER_HIT.set(Boolean.FALSE);
            return; // 早期内部六百：无主女仆不干预
        }
        Entity attacker = source.m_7639_();
        if (!(attacker instanceof Player)) {
            OWNER_HIT.set(Boolean.FALSE);
            return; // 非玩家攻击（怪物/环境/女仆互殴等）不管
        }
        EntityMaid self = (EntityMaid) (Object) this;
        // 【R1224】只对"攻击者自己的女仆"生效：别人的女仆、队友打她，一律回原版。
        boolean owner = attacker == self.m_269323_();
        OWNER_HIT.set(owner);
        notePlayerHit(self, (Player) attacker, amount);
        if (owner && MaidSmartConfig.PLAYER_DAMAGE_MODE.get() == 1) {
            cir.setReturnValue(false); // 完全免疫：不掉血、不受伤动画、不击退
        }
    }

    /**
     * 【R1223】玩家打女仆的限频留痕（10 秒/只）：下回再报"打不中"，这一行能直接指认
     * 是模式免疫、建造护盾、举盾格挡还是无敌帧——不必再靠猜。
     */
    private static void notePlayerHit(EntityMaid maid, Player player, float amount) {
        try {
            long now = maid.m_9236_().m_46467_();
            Long last = HIT_LOG.get(maid.m_20148_());
            if (last != null && now - last < 200L) {
                return;
            }
            HIT_LOG.put(maid.m_20148_(), now);
            org.slf4j.LoggerFactory.getLogger("promaid").info(
                    "player-hit-maid: maid={} isOwner={} mode={} building={} usingItem={} invuln={} amount={}",
                    com.maidsmart.tool.PromaidLog.nameOf(maid), player == maid.m_269323_(),
                    MaidSmartConfig.PLAYER_DAMAGE_MODE.get(),
                    com.maidsmart.combat.BuildShieldGuard.isBuilding(maid),
                    maid.m_6117_(), maid.f_19802_, amount);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidPlayerDamageMixin", ignored);
        }
    }

    /** 拦截 女仆框架 的伤害压制 `Mth.m_14036_(amount/5, 0, 2)`——value 已是 ÷5 后的值 */
    @Redirect(method = "m_6469_",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;m_14036_(FFF)F"), require = 0)
    private float maidsmart$unclampPlayerDamage(float value, float min, float max) {
        if (!com.maidsmart.tool.MaidScope.owned((EntityMaid) (Object) this)) {
            return Mth.m_14036_(value, min, max); // 早期内部六百：无主女仆走原版压制
        }
        int mode = MaidSmartConfig.PLAYER_DAMAGE_MODE.get();
        // 【R1224】不是主人打自己的女仆（队友 / 外人）→ 一律原版压制
        if (mode == 0 || !Boolean.TRUE.equals(OWNER_HIT.get())) {
            return Mth.m_14036_(value, min, max);
        }
        float original = value * 5.0f; // 还原 ÷5 前的原始伤害
        if (mode == 2) {
            return original; // 无限制
        }
        if (mode == 4) {
            return Math.min(original, 1.0f); // 早期内部：仅受到一点伤害（单次上限 1 点）
        }
        // mode 3：单次伤害上限 = 最大生命 × 比例
        float cap = (float) (((EntityMaid) (Object) this).m_21233_()
                * MaidSmartConfig.PLAYER_DAMAGE_MAID_CAP.get());
        return Math.min(original, cap);
    }
}
