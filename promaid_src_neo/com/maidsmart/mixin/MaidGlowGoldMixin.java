package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 【金色标记（只认本模组物品）】：本模组的光标 = **金边**，其余发光一律原版白边。
 *
 * <p>【着色点】原版描边颜色只有 {@code LevelRenderer} 的
 * {@code outline.setColor(entity.getTeamColor())} 一个来源（两版同构），改这一处就是口径唯一。
 *
 * <p>【R1380 收窄判据】此前的判据是"任何发光的女仆"，于是光灵箭、别的模组的标记、友军临时高亮
 * 也都被染金（"到处都是金边"）。现在只认 {@link com.maidsmart.combat.PromaidGlowMarks} 这张由
 * {@code PromaidGlowNetworking} 同步下来的名单——只有本模组物品打的光才进名单（武装拴绳、
 * 骑乘指挥棒），名单外一律放行 = 原版白边。
 *
 * <p>【R1510】天使与她的浮游炮改用红色描边（不受金边开关影响）。
 *
 * <p>【开关】{@code misc.goldOutline}（默认开）：关掉 = 完全按原版取色，名单与物品逻辑不变。
 */
@Mixin(Entity.class)
public abstract class MaidGlowGoldMixin {

    /** 金色描边（比原版 {@code ChatFormatting.GOLD} 的 0xFFAA00 更亮一档，暗处也认得出） */
    private static final int PROMAID_GOLD = 0xFFD700;
    /** R1510：天使 / 浮游炮的红色描边 */
    private static final int PROMAID_ANGEL_RED = 0xFF3B30;
    /** R1511：非玩家挑战（被怪触发）时的白色描边 */
    private static final int PROMAID_WHITE = 0xFFFFFF;
    /** R1510：浮游炮展示实体的持久标签（生成时写入） */
    private static final String FUNNEL_TAG = "PromaidAngelFunnel";
    /** R1512：浮游炮主人实体 id（用于查「是不是玩家挑战」） */
    private static final String FUNNEL_OWNER_ID_TAG = "PromaidAngelFunnelOwnerId";

    @Inject(method = "getTeamColor()I", at = @At("HEAD"), cancellable = true)
    private void promaid$goldOutlineForMarkedMaid(CallbackInfoReturnable<Integer> cir) {
        try {
            if (!((Object) this instanceof Entity entity) || !entity.isCurrentlyGlowing()) {
                return;
            }
            if (entity instanceof com.maidsmart.angel.EntityBulletAngel) {
                // R1512：只有玩家挑战打红色；被怪触发白描边
                cir.setReturnValue(com.maidsmart.angel.AngelStateNetworking.duelOf(entity.getId())
                        ? PROMAID_ANGEL_RED : PROMAID_WHITE);
                return;
            }
            if (entity instanceof net.minecraft.world.entity.Display.ItemDisplay item) {
                net.minecraft.world.item.ItemStack shown = item.getSlot(0).get();
                net.minecraft.world.item.component.CustomData data =
                        shown.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
                if (data != null && data.copyTag().getBoolean(FUNNEL_TAG)) {
                    int owner = data.copyTag().getInt(FUNNEL_OWNER_ID_TAG);
                    cir.setReturnValue(com.maidsmart.angel.AngelStateNetworking.duelOf(owner)
                            ? PROMAID_ANGEL_RED : PROMAID_WHITE);
                    return;
                }
            }
            if (!(entity instanceof EntityMaid maid)) {
                return;
            }
            if (!com.maidsmart.config.MaidSmartConfig.MISC_GOLD_OUTLINE.get()) {
                return;
            }
            if (!com.maidsmart.combat.PromaidGlowMarks.isMarked(maid.getId())) {
                return;
            }
            cir.setReturnValue(PROMAID_GOLD);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidGlowGoldMixin", ignored);
        }
    }
}
