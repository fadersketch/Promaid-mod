package com.maidsmart.combat;

import com.maidsmart.angel.AngelAddonSupport;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * 「长矛核心」（长矛外模）软兼容（1.20.1 镜像）。
 *
 * <p>长矛外模 不在编译类路径上，本类只用原版 API + 注册名/标签；未安装时判据恒 false。
 * 反编译实证：{@code 长矛类.onUseTick(Level, LivingEntity, ...)} 对任意 LivingEntity
 * 生效，自己按速度条件扫实体、结算伤害/击退/音效，所以女仆只需
 * {@code startUsingItem(InteractionHand.MAIN_HAND)}，伤害公式一个字都不用抄。
 */
public final class SpearCoreCompat {

    private static final String SPEAR_NS = "spearcore";
    private static final String SPEAR_SUFFIX = "_spear";
    private static final TagKey<Item> SPEAR_TAG =
            ItemTags.create(new ResourceLocation(SPEAR_NS, "spear"));
    /** {@code 蓄力时长} 的反射缓存（按物品类；只服务端线程调用） */
    private static Class<?> damageEndClass;
    private static java.lang.reflect.Method damageEndMethod;
    /** {@code 开窗延迟} 的反射缓存（R1263：强行开窗用） */
    private static Class<?> delayClass;
    private static java.lang.reflect.Method delayMethod;
    /** {@code 伤害倍率} 的反射缓存（按物品类；只服务端线程调用） */
    private static Class<?> multiplierClass;
    private static float multiplierValue;
    /** {@code LivingEntity.useItemRemaining}（SRG f_20936_）——按住满蓄力用 */
    private static java.lang.reflect.Field useItemRemaining;

    private SpearCoreCompat() {
    }

    /** 注册表里的第一件长矛，用作「长矛战斗」任务图标；没装长矛核心 → 内置替代长矛 */
    private static boolean iconProbed = false;
    private static ItemStack iconCache = ItemStack.f_41583_;
    private static boolean nativeProbed = false;
    private static ItemStack nativeCache = ItemStack.f_41583_;

    private static ItemStack scanNativeSpear() {
        try {
            int best = -1;
            ItemStack bestStack = ItemStack.f_41583_;
            for (Item item : ForgeRegistries.ITEMS.getValues()) {
                ItemStack stack = new ItemStack(item);
                if (AngelAddonSupport.isFallbackSpear(stack) || AngelAddonSupport.isCustomAngelSpear(stack)
                        || !isSpear(stack)) {
                    continue;
                }
                int tier = spearTier(ForgeRegistries.ITEMS.getKey(item));
                if (tier > best) {
                    best = tier;
                    bestStack = stack;
                }
            }
            return bestStack;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat.scanNative", ignored);
            return ItemStack.f_41583_;
        }
    }

    /** R2015：是否真的装了任何原生长矛（不含内置替代品）。 */
    public static boolean hasNativeSpear() {
        if (!nativeProbed) {
            nativeCache = scanNativeSpear();
            nativeProbed = true;
        }
        return !nativeCache.m_41619_();
    }

    /** R2015：是否为内置替代长矛。 */
    public static boolean isFallbackSpear(ItemStack stack) {
        return AngelAddonSupport.isFallbackSpear(stack);
    }

    public static ItemStack iconStack() {
        if (iconProbed) {
            return iconCache;
        }
        if (!nativeProbed) {
            nativeCache = scanNativeSpear();
            nativeProbed = true;
        }
        if (!nativeCache.m_41619_()) {
            iconCache = nativeCache.m_41777_();
        } else {
            Item fallback = ForgeRegistries.ITEMS.getValue(
                    new ResourceLocation("maid_smart", AngelAddonSupport.FALLBACK_SPEAR_PATH));
            iconCache = fallback == null ? ItemStack.f_41583_ : new ItemStack(fallback);
        }
        iconProbed = true;
        return iconCache;
    }

    /** 材质档次：下界合金 > 钻石 > 金 > 铁 > 石 > 木；未知按铁档（R1325：别再随手抓一把木矛） */
    private static int spearTier(ResourceLocation id) {
        String path = id == null ? "" : id.m_135815_();
        if (path.contains("netherite")) {
            return 6;
        }
        if (path.contains("diamond")) {
            return 5;
        }
        if (path.contains("gold")) {
            return 4;
        }
        if (path.contains("iron")) {
            return 3;
        }
        if (path.contains("stone")) {
            return 2;
        }
        if (path.contains("wood")) {
            return 1;
        }
        return 3;
    }

    /**
     * 【R1279】这把矛「自己真正扫得到」的距离（格）：{@code 最大射程() × 生物系数()}，
     * 读不到退回 3.2。只用来判断"窗口能不能收了"——开窗距离是她的基础手长（7 格，
     * 见 {@link MaidReach}），矛本身的判定距离比手长短，所以那段路窗口必须续着。
     */
    private static final double FALLBACK_REACH = 3.2D;
    private static Class<?> reachClass;
    private static java.lang.reflect.Method reachMax;
    private static java.lang.reflect.Method reachFactor;

    public static double reach(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return FALLBACK_REACH;
        }
        try {
            Item item = stack.m_41720_();
            if (item.getClass() != reachClass) {
                reachClass = item.getClass();
                reachMax = probe(item, "getMaxRange");
                reachFactor = probe(item, "getMobFactor");
            }
            if (reachMax == null) {
                return FALLBACK_REACH;
            }
            double r = (float) reachMax.invoke(item);
            if (reachFactor != null) {
                r *= (float) reachFactor.invoke(item);
            }
            return r > 1.0D && r < 16.0D ? r : FALLBACK_REACH;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return FALLBACK_REACH;
        }
    }

    private static java.lang.reflect.Method probe(Item item, String name) {
        try {
            return item.getClass().getMethod(name);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return null;
        }
    }

    /** 注册名 {@code 长矛外模:*_spear} → 标签 {@code 长矛外模:spear} → 类名兜底。 */
    public static boolean isSpear(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        if (AngelAddonSupport.isFallbackSpear(stack) || AngelAddonSupport.isCustomAngelSpear(stack)) {
            return true;
        }
        try {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
            if (id != null && SPEAR_NS.equals(id.m_135827_())
                    && (id.m_135815_().endsWith(SPEAR_SUFFIX) || "spear".equals(id.m_135815_()))) {
                return true;
            }
            if (stack.m_204117_(SPEAR_TAG)) {
                return true;
            }
            String cls = stack.m_41720_().getClass().getName();
            return cls.contains("spearcore.item.") && cls.contains("Spear");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 女仆此刻是否正在主手蓄力长矛（含长矛模组自己开始的蓄力）。 */
    public static boolean isCharging(LivingEntity maid) {
        try {
            return maid != null && maid.m_6117_()
                    && maid.m_7655_() == InteractionHand.MAIN_HAND
                    && isSpear(maid.m_21211_());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 开始/维持主手长矛蓄力，并补播一次它自己的使用音效；正在吃喝时不抢。 */
    public static boolean startCharge(LivingEntity maid) {
        if (maid == null || !isSpear(maid.m_21205_())) {
            return false;
        }
        try {
            if (maid.m_6117_()) {
                return isCharging(maid);
            }
            // 1.20.1 SRG：m_6672_ = startUsingItem（m_6674_ 是 swing，只挥手臂不举矛）
            maid.m_6672_(InteractionHand.MAIN_HAND);
            boolean ok = isCharging(maid);
            if (ok) {
                playUseSound(maid, maid.m_21205_());
            }
            return ok;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 战斗链续矛：主手是矛且当前没有别的使用动作时才举矛；吃喝时不抢。 */
    public static boolean claimCharge(LivingEntity maid) {
        if (maid == null || !isSpear(maid.m_21205_())) {
            return false;
        }
        try {
            if (maid.m_6117_() && !isCharging(maid)) {
                return false;
            }
            return isCharging(maid) || startCharge(maid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /**
     * 动画闸用：正在使用的那件物品才是长矛才算蓄力。
     * <p>R1459：旧判据把「主手是矛」也算进去——她在长矛段副手举盾时
     * {@code isUsingItem()} 为 true（用的是盾），主手恰好是矛，于是挥臂层被永久按掉，
     * 模型看起来就是「举着矛不动」。现在只认 {@code getUseItem()}；仅在客户端
     * useItem 栈未同步（空栈）时才回落到主手。
     */
    public static boolean isChargingForAnimation(LivingEntity maid) {
        try {
            if (maid == null || !maid.m_6117_()) {
                return false;
            }
            ItemStack use = maid.m_21211_();
            return use.m_41619_() ? isSpear(maid.m_21205_()) : isSpear(use);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 动画/诊断：这一次蓄力已经过了多少 tick（没在蓄力 → -1）。 */
    public static int useTicks(LivingEntity maid) {
        try {
            return isCharging(maid) ? maid.m_21252_() : -1;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return -1;
        }
    }

    /** 动画闸：当前是否正好处在 长矛外模 的伤害结算拍。 */
    public static boolean isDamageSwingFrame(LivingEntity maid) {
        try {
            if (maid == null || !isCharging(maid)) {
                return false;
            }
            Item item = maid.m_21211_().m_41720_();
            java.lang.reflect.Method method = damageEndMethod(item);
            if (method == null) {
                return false;
            }
            int end = (Integer) method.invoke(item);
            int used = maid.m_21252_();
            return end > 0 && used >= end - 2 && used <= end;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 把"正在使用的那份引用"与主手槽对齐：手里已不是它就立刻收矛。 */
    public static void guardStaleUse(LivingEntity maid) {
        try {
            if (maid != null && maid.m_6117_()
                    && isSpear(maid.m_21211_())
                    && maid.m_21211_() != maid.m_21205_()) {
                maid.m_5810_();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
        }
    }

    /**
     * 把正在蓄力的长矛钉在伤害窗口最后一 tick：长矛外模 的
     * {@code getSpearChargeProgress()} 按 {@code useTicks / damageEndTick} 计算，停在末尾即恒为 1.0。
     */
    public static void holdMaxCharge(LivingEntity maid) {
        try {
            if (maid == null || !isCharging(maid)) {
                return;
            }
            ItemStack stack = maid.m_21211_();
            Item item = stack.m_41720_();
            java.lang.reflect.Method method = damageEndMethod(item);
            if (method == null) {
                return;
            }
            int end = (Integer) method.invoke(item);
            int duration = stack.m_41779_();
            int useTicks = end - 1;
            if (duration <= 0 || useTicks <= 0) {
                return;
            }
            int remaining = duration - useTicks;
            if (remaining <= 0 || remaining > duration) {
                return;
            }
            java.lang.reflect.Field f = useItemRemainingField();
            if (f != null) {
                f.setInt(maid, remaining);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
        }
    }

    /**
     * 【R1263】把蓄力直接推到伤害窗口的第一拍——"到了 3.2 格就强行开窗"。
     * <p>长矛外模 的窗口是 {@code usedTicks} 落在 {@code [delayTicks, delayTicks+damageSec*20]}；
     * 把剩余使用时间改成 {@code duration - delayTicks}，等于跳过等待、窗口当场打开。
     * 不是长矛蓄力、或反射拿不到 {@code 开窗延迟} 时返回 false（调用方回退到自然蓄满）。
     */
    public static boolean openDamageWindow(LivingEntity maid) {
        try {
            if (!isCharging(maid)) {
                return false;
            }
            ItemStack stack = maid.m_21211_();
            Item item = stack.m_41720_();
            java.lang.reflect.Method method = delayMethod(item);
            if (method == null) {
                return false;
            }
            int delay = (Integer) method.invoke(item);
            int duration = stack.m_41779_();
            if (delay <= 0 || duration <= delay) {
                return false;
            }
            java.lang.reflect.Field f = useItemRemainingField();
            if (f == null) {
                return false;
            }
            f.setInt(maid, duration - delay);
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return false;
        }
    }

    /** 长矛外模 的 {@code 开窗延迟()}：蓄力窗口打开的那一拍（按物品类缓存）。 */
    private static java.lang.reflect.Method delayMethod(Item item) {
        try {
            Class<?> type = item.getClass();
            if (type == delayClass) {
                return delayMethod;
            }
            java.lang.reflect.Method method = type.getMethod("getDelayTicks");
            delayClass = type;
            delayMethod = method;
            return method;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            delayClass = item.getClass();
            delayMethod = null;
            return null;
        }
    }

    private static java.lang.reflect.Field useItemRemainingField() {
        try {
            if (useItemRemaining == null) {
                java.lang.reflect.Field f = net.minecraft.world.entity.LivingEntity.class
                        .getDeclaredField("f_20936_");
                f.setAccessible(true);
                useItemRemaining = f;
            }
            return useItemRemaining;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return null;
        }
    }

    private static java.lang.reflect.Method damageEndMethod(Item item) {
        try {
            Class<?> type = item.getClass();
            if (type == damageEndClass) {
                return damageEndMethod;
            }
            java.lang.reflect.Method method = type.getMethod("computeDamageUseDuration");
            damageEndClass = type;
            damageEndMethod = method;
            return method;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            damageEndClass = item.getClass();
            damageEndMethod = null;
            return null;
        }
    }

    /** 长矛"移动越快伤害越高"的增伤：与 长矛外模 {@code onUseTick} 同一口径。 */
    public static float speedDamageBonus(LivingEntity maid, net.minecraft.world.entity.LivingEntity victim,
                                         ItemStack stack) {
        try {
            if (maid == null || victim == null || !isSpear(stack)) {
                return 0.0f;
            }
            net.minecraft.world.phys.Vec3 look = maid.m_20154_();
            net.minecraft.world.phys.Vec3 mine = maid.m_20184_().m_82490_(20.0);
            if (maid.m_20096_()) {
                mine = new net.minecraft.world.phys.Vec3(mine.f_82479_, 0.0, mine.f_82481_);
            }
            net.minecraft.world.phys.Vec3 theirs = victim.m_20184_().m_82490_(20.0);
            if (victim.m_20096_()) {
                theirs = new net.minecraft.world.phys.Vec3(theirs.f_82479_, 0.0, theirs.f_82481_);
            }
            double relative = Math.max(0.0, look.m_82526_(mine) - look.m_82526_(theirs));
            if (relative <= 0.0) {
                return 0.0f;
            }
            float multiplier = AngelAddonSupport.isFallbackSpear(stack)
                    ? 0.5F : damageMultiplier(stack.m_41720_());
            return (float) Math.floor(relative * multiplier);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            return 0.0f;
        }
    }

    private static float damageMultiplier(Item item) {
        try {
            if (item.getClass() == multiplierClass) {
                return multiplierValue;
            }
            java.lang.reflect.Method method = item.getClass().getMethod("getDamageMultiplier");
            float value = (Float) method.invoke(item);
            multiplierClass = item.getClass();
            multiplierValue = value;
            return value;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
            multiplierClass = item.getClass();
            multiplierValue = 0.0f;
            return 0.0f;
        }
    }

    /** 只结束「主手长矛蓄力」，不碰吃东西/喝药等其它使用状态。 */
    public static void stopCharge(LivingEntity maid) {
        try {
            if (isCharging(maid)) {
                maid.m_5810_();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
        }
    }

    /** 长矛模组在服务端注册的使用音效（木矛有单独一套，其余用通用音效）。 */
    private static void playUseSound(LivingEntity maid, ItemStack stack) {
        try {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
            String path = id != null && id.m_135815_().startsWith("wooden")
                    ? "item.spear_wood.use" : "item.spear.use";
            SoundEvent sound = ForgeRegistries.SOUND_EVENTS.getValue(
                    new ResourceLocation(SPEAR_NS, path));
            if (sound != null) {
                maid.m_9236_().m_5594_(null, maid.m_20183_(),
                        sound, SoundSource.PLAYERS, 1.0f, 1.0f);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearCoreCompat", ignored);
        }
    }
}
