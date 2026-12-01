package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.box.CompressionBoxMaidInv;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.wrapper.CombinedInvWrapper;
import net.neoforged.neoforge.items.wrapper.RangedWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/**
 * 「背包里的压缩盒 = 女仆背包的延伸」（早期内部六百一十六；六百一十八补上
 * {@code getAvailableInv} / {@code getAvailableBackpackInv} 两条路）。
 */
@Mixin(value = EntityMaid.class, remap = false)
public abstract class MaidCompressionBoxMixin {

    /** 女仆框架 真正的 36 格背包（子类视图要把它包在里面） */
    @Shadow
    private ItemStackHandler maidInv;

    /** 背包等级（决定她「可用」多少格：6/12/24/36）——出处 女仆基类.getAvailableInv */
    @Shadow
    public abstract com.github.tartaricacid.touhoulittlemaid.api.backpack.IMaidBackpack getMaidBackpackType();

    /** 双手（主/副手）——出处 女仆基类.getAvailableInv 的 handsFirst 分支 */
    @Shadow
    public abstract net.neoforged.neoforge.items.wrapper.EntityHandsInvWrapper getHandsInvWrapper();

    /** 每个女仆一份视图（本身无状态，缓存只是为了别在热路径上反复 new） */
    @Unique
    private CompressionBoxMaidInv promaid$boxInv;

    @Inject(method = "getMaidInv", at = @At("HEAD"), cancellable = true)
    private void promaid$extendBackpackWithBoxes(CallbackInfoReturnable<ItemStackHandler> cir) {
        try {
            CompressionBoxMaidInv ext = promaid$view();
            if (ext == null) {
                return; // 开关关掉 → 原样返回，行为与旧版完全一致
            }
            // 背包里一个压缩盒都没有时，视图等价于原背包（多一层转发，行为不变）
            cir.setReturnValue(ext);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCompressionBoxMixin", ignored);
            // 任何异常都退回原版返回值——背包访问是女仆每个 tick 都在走的路，
            // 这里绝不能把异常抛进她的 AI 调用链
        }
    }

    /** 出处 女仆基类.getAvailableInv(boolean)：截到背包等级 + handsFirst 决定顺序 */
    @Inject(method = "getAvailableInv", at = @At("HEAD"), cancellable = true)
    private void promaid$extendAvailableInv(boolean handsFirst,
                                            CallbackInfoReturnable<CombinedInvWrapper> cir) {
        try {
            IItemHandlerModifiable boxes = promaid$boxes();
            if (boxes == null) {
                return; // 没有盒子：走 女仆框架 原版实现
            }
            IItemHandlerModifiable bag = new RangedWrapper(
                    promaid$view(), 0, getMaidBackpackType().getAvailableMaxContainerIndex());
            IItemHandlerModifiable hands = getHandsInvWrapper();
            IItemHandlerModifiable[] members = handsFirst
                    ? new IItemHandlerModifiable[]{hands, bag}
                    : new IItemHandlerModifiable[]{bag, hands};
            cir.setReturnValue(new com.github.tartaricacid.touhoulittlemaid.inventory.handler
                    .MaidInvWrapper((EntityMaid) (Object) this, promaid$append(members, boxes)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCompressionBoxMixin", ignored);
        }
    }

    /** 出处 女仆基类.getAvailableBackpackInv()：只有背包（不带手）——女仆自己吃饭走这条 */
    @Inject(method = "getAvailableBackpackInv", at = @At("HEAD"), cancellable = true)
    private void promaid$extendAvailableBackpackInv(CallbackInfoReturnable<CombinedInvWrapper> cir) {
        try {
            IItemHandlerModifiable boxes = promaid$boxes();
            if (boxes == null) {
                return;
            }
            IItemHandlerModifiable bag = new RangedWrapper(
                    promaid$view(), 0, getMaidBackpackType().getAvailableMaxContainerIndex());
            cir.setReturnValue(new com.github.tartaricacid.touhoulittlemaid.inventory.handler
                    .MaidInvWrapper((EntityMaid) (Object) this,
                    promaid$append(new IItemHandlerModifiable[]{bag}, boxes)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCompressionBoxMixin", ignored);
        }
    }

    /** 把盒子段接在**最后**（优先级最低：先用自己的背包/手，再动盒子） */
    @Unique
    private static IItemHandlerModifiable[] promaid$append(IItemHandlerModifiable[] members,
                                                           IItemHandlerModifiable boxes) {
        IItemHandlerModifiable[] all = Arrays.copyOf(members, members.length + 1);
        all[members.length] = boxes;
        return all;
    }

    /** 扩展视图（总开关关掉时 null；枪弹天使永远豁免——她的数值不吃玩家配置） */
    @Unique
    private CompressionBoxMaidInv promaid$view() {
        boolean angel = (Object) this instanceof com.maidsmart.angel.EntityBulletAngel;
        if (!angel && !com.maidsmart.config.MaidSmartConfig.COMPRESSION_BOX_MAID_EXTENSION.get()) {
            return null;
        }
        CompressionBoxMaidInv ext = this.promaid$boxInv;
        if (ext == null) {
            ext = new CompressionBoxMaidInv((EntityMaid) (Object) this, this.maidInv);
            this.promaid$boxInv = ext;
        }
        return ext;
    }

    /** 只含盒子那几格的段（背包里没有盒子 → null） */
    @Unique
    private IItemHandlerModifiable promaid$boxes() {
        CompressionBoxMaidInv view = promaid$view();
        return view == null ? null : view.boxRange();
    }
}
