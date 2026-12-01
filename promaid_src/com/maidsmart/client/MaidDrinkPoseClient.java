package com.maidsmart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 【R1377】把"正在喝"的客户端旗标打上 / 撤掉。
 *
 * <p>只在客户端改 {@code LivingEntity} 的两份本地状态：同步数据里的「正在使用 / 用的是副手」
 * 两位，以及 {@code useItem} / {@code useItemRemaining} 两个字段。女仆框架 的动画选择器
 * （{@code AnimationManager} 的 use 分支）与天使自己的 {@code usePredicate} 读的就是它们
 * ——旗标一上，{@code use_offhand:drink} 就自己播出来。
 *
 * <p>为什么不走服务端：服务端一 {@code isUsingItem()}，女仆框架 会把这一拍当成"她真的在用副手"
 * （受到弹射物时不再举盾、弩 / 三叉戟任务让位、{@code m_142106_} 每拍核对），而效果其实早已
 * 结算完——那些副作用全是假的。所以这里只碰客户端，服务端一个字都不知道。
 */
public final class MaidDrinkPoseClient {

    /** {@code LivingEntity} 同步旗标位：1 = 正在使用物品，2 = 用的是副手 */
    private static final int FLAG_USING = 1;
    private static final int FLAG_OFFHAND = 2;

    /**
     * 把"使用时长"钉死在这个数上。客户端每拍 {@code updateUsingItem} 只减一，
     * 永远到不了 0 → 不会二次 {@code finishUsingItem}（效果不会加两遍）。
     */
    private static final int PIN_REMAINING = 72000;

    private static Field useItem;
    private static Field useRemaining;
    private static Method setFlag;

    private MaidDrinkPoseClient() {
    }

    /** 收到服务端的起止包：给这一只打上 / 撤掉「正在喝」 */
    public static void apply(int entityId, ItemStack stack, boolean start) {
        try {
            if (Minecraft.m_91087_().f_91073_ == null) {
                return;
            }
            Entity entity = Minecraft.m_91087_().f_91073_.m_6815_(entityId);
            if (!(entity instanceof LivingEntity living)) {
                return;
            }
            if (!start) {
                clear(living);
                return;
            }
            apply(living, stack);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    /**
     * R1462：客户端 {@code stopUsingItem()} 只清 useItem/useItemRemaining，不清同步旗标两位；
     * 只调它，{@code isUsingItem()/getUsedItemHand()} 会永久停在副手。这里直接清四位。
     */
    public static void clear(LivingEntity living) {
        if (living == null) {
            return;
        }
        try {
            resolve();
            living.m_5810_();
            useItem.set(living, ItemStack.f_41583_);
            useRemaining.setInt(living, 0);
            setFlag.invoke(living, FLAG_USING, false);
            setFlag.invoke(living, FLAG_OFFHAND, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidDrinkPose", ignored);
        }
    }

    private static void resolve() throws Exception {
        if (useItem != null) {
            return;
        }
        useItem = LivingEntity.class.getDeclaredField("f_20935_");
        useItem.setAccessible(true);
        useRemaining = LivingEntity.class.getDeclaredField("f_20936_");
        useRemaining.setAccessible(true);
        setFlag = LivingEntity.class.getDeclaredMethod("m_21155_", int.class, boolean.class);
        setFlag.setAccessible(true);
    }

    private static void apply(LivingEntity living, ItemStack stack) throws Exception {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        resolve();
        ItemStack display = stack.m_41777_();
        display.m_41764_(1);
        // 先填 useItem 再打旗标：旗标一变会触发 onSyncedDataUpdated，那里"useItem 为空才补"
        // ——先填好，它就不会拿这一刻副手上的旧东西顶掉我们这瓶。
        useItem.set(living, display);
        useRemaining.setInt(living, PIN_REMAINING);
        setFlag.invoke(living, FLAG_USING, true);
        setFlag.invoke(living, FLAG_OFFHAND, true);
    }
}
