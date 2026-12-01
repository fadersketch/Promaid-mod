package com.maidsmart.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 【R1377】把"正在喝"的客户端旗标打上 / 撤掉（NeoForge 镜像）。
 *
 * <p>只在客户端改 {@code LivingEntity} 的两份本地状态：同步数据里的「正在使用 / 用的是副手」
 * 两位，以及 {@code useItem} / {@code useItemRemaining}。女仆框架 的动画选择器与天使自己的
 * {@code usePredicate} 读的就是它们——旗标一上，{@code use_offhand:drink} 就自己播出来。
 *
 * <p>服务端不进入使用态：否则 女仆框架 会把这一拍当成她真的在用副手（受弹射物时不再举盾、
 * 弩 / 三叉戟任务让位），而那些副作用全是假的——效果其实早已结算完。
 */
public final class MaidDrinkPoseClient {

    /** {@code LivingEntity} 同步旗标位：1 = 正在使用物品，2 = 用的是副手 */
    private static final int FLAG_USING = 1;
    private static final int FLAG_OFFHAND = 2;

    /** 把"使用时长"钉死：客户端每拍只减一，永远到不了 0 → 不会二次 finishUsingItem */
    private static final int PIN_REMAINING = 72000;

    private static Field useItem;
    private static Field useRemaining;
    private static Method setFlag;

    private MaidDrinkPoseClient() {
    }

    /** 收到服务端的起止包：给这一只打上 / 撤掉「正在喝」 */
    public static void apply(int entityId, ItemStack stack, boolean start) {
        try {
            if (Minecraft.getInstance().level == null) {
                return;
            }
            Entity entity = Minecraft.getInstance().level.getEntity(entityId);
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
     * R1492：{@code stopUsingItem()} 只清 useItem，不清「正在使用 / 用副手」两位同步旗标；
     * 只调它，{@code isUsingItem()} 会一直停在副手，副手动画反复循环。这里四位一起清。
     */
    public static void clear(LivingEntity living) {
        if (living == null) {
            return;
        }
        try {
            resolve();
            living.stopUsingItem();
            useItem.set(living, ItemStack.EMPTY);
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
        useItem = LivingEntity.class.getDeclaredField("useItem");
        useItem.setAccessible(true);
        useRemaining = LivingEntity.class.getDeclaredField("useItemRemaining");
        useRemaining.setAccessible(true);
        setFlag = LivingEntity.class.getDeclaredMethod("setLivingEntityFlag",
                int.class, boolean.class);
        setFlag.setAccessible(true);
    }

    private static void apply(LivingEntity living, ItemStack stack) throws Exception {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        resolve();
        ItemStack display = stack.copy();
        display.setCount(1);
        // 先填 useItem 再打旗标：旗标一变会触发 onSyncedDataUpdated，那里"useItem 为空才补"
        // ——先填好，它就不会拿这一刻副手上的旧东西顶掉我们这瓶。
        useItem.set(living, display);
        useRemaining.setInt(living, PIN_REMAINING);
        setFlag.invoke(living, FLAG_USING, true);
        setFlag.invoke(living, FLAG_OFFHAND, true);
    }
}
