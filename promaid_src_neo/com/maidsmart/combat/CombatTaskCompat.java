package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.FunctionCallSwitchResult;
import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 战斗任务兼容层（参考 tlm_beyond_space 的 CombatTaskCompatibility）——两个问题同根：战斗任务的
 * 【武器契约不完整 + 切换前不预检】。
 *
 * ① {@code ef_tlm:fight_mode_task}（战斗动画外模联动）**没有覆写 {@code isWeapon(maid, stack)}**——
 * {@code 攻击任务接口} 默认实现恒 false → 该任务的武器永远进不了战斗候选池、永不被自动装备（"切换武器
 * 时不用模组武器"）。它只暴露 {@code isWeaponCap(ItemStack)} 与 {@code hasCapWeapon(maid)}，这里用
 * 反射调 {@code isWeaponCap} 补上判定。
 * ② 切任务前不做【预检+自动装备】——女仆框架 {@code onFunctionCallSwitch} 默认实现：主手有匹配武器 →
 * NO_CHANGE；没有 → {@code TaskEquipUtil.tryEquipFromBackpack} 自动装备 → OK；装不上 →
 * MISSING_REQUIRED_ITEM。预检失败就不切入，不会把女仆卡在打不出伤害的战斗任务上（模组武器被拿走后的
 * 永久"战斗中"死锁 = 主动战斗再也不触发）。
 */
public final class CombatTaskCompat {
    public static final ResourceLocation EPIC_FIGHT_TASK =
            ResourceLocation.parse("ef_tlm:fight_mode_task");
    private static final String EPIC_WEAPON_CHECK_METHOD = "isWeaponCap";
    private static final Map<Class<?>, Optional<Method>> EPIC_WEAPON_CHECKS =
            new ConcurrentHashMap<>();

    private CombatTaskCompat() {
    }

    /* ==================== 【R1184】战斗动画外模系武器：识别与出鞘 ==================== */

    /**
     * 鞘形态的注册名后缀。战斗动画外模生态（战斗动画外模 Nightfall 的阎魔刀等）把"收在鞘里"的
     * 那件做成一个**普通 Item**（{@code SheathItem extends Item}，javap 实证：没有
     * ATTACK_DAMAGE 属性），拔出来的本体是另一个注册项（{@code yamato_dmc} 等，
     * {@code WeaponItem extends SwordItem}）。玩家靠**按键**出鞘，女仆没有按键——所以
     * 她手上那件永远只是"一把没有攻击力的装饰品"。
     */
    private static final String SHEATH_SUFFIX = "_in_sheath";

    /** item → 是不是 战斗动画外模 登记过 capability 的武器（按物品缓存，反射只跑一次/物品） */
    private static final Map<net.minecraft.world.item.Item, Boolean> EPIC_WEAPON_CACHE =
            new ConcurrentHashMap<>();

    /** 战斗动画外模 反射句柄（探测一次；没装/版本不符 → 全部走"未装"分支，行为与旧版一致） */
    private static volatile boolean epicProbed = false;
    private static volatile java.lang.reflect.Method epicGetItemCapability;

    /** 出鞘日志节流：maid UUID → 上次日志 gameTime */
    private static final Map<java.util.UUID, Long> SHEATH_LOG = new ConcurrentHashMap<>();

    private static boolean probeEpicFight() {
        if (epicProbed) {
            return epicGetItemCapability != null;
        }
        synchronized (CombatTaskCompat.class) {
            if (epicProbed) {
                return epicGetItemCapability != null;
            }
            try {
                Class<?> caps = Class.forName("yesman.epicfight.world.capabilities.EpicFightCapabilities");
                epicGetItemCapability = caps.getMethod("getItemCapability", ItemStack.class);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("CombatTaskCompat", ignored);
                epicGetItemCapability = null;
            }
            epicProbed = true;
        }
        return epicGetItemCapability != null;
    }

    /** 这件物品在 战斗动画外模 的 item capability 里有没有登记（登记过 = 它认这件是武器/装备） */
    public static boolean isEpicFightWeapon(ItemStack stack) {
        try {
            if (stack == null || stack.isEmpty()) {
                return false;
            }
            Boolean cached = EPIC_WEAPON_CACHE.get(stack.getItem());
            if (cached != null) {
                return cached;
            }
            boolean result = false;
            if (probeEpicFight()) {
                Object opt = epicGetItemCapability.invoke(null, stack);
                // getItemCapability 对没登记的物品就是空 Optional（CapabilityItem.EMPTY 那份
                // 只出现在 getItemStackCapability 的兜底里），所以 isPresent 就够。
                result = opt instanceof java.util.Optional<?> o && o.isPresent();
            }
            EPIC_WEAPON_CACHE.put(stack.getItem(), result);
            return result;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t);
            return false;
        }
    }

    /** 鞘形态 → 拔出来的本体（1:1 替换语义，只算形状不复制）。不是鞘 / 本体没注册 → 空栈 */
    public static ItemStack drawnForm(ItemStack sheath) {
        try {
            if (sheath == null || sheath.isEmpty()) {
                return ItemStack.EMPTY;
            }
            net.minecraft.resources.ResourceLocation id =
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(sheath.getItem());
            String path = id.getPath();
            if (!path.endsWith(SHEATH_SUFFIX)) {
                return ItemStack.EMPTY;
            }
            net.minecraft.resources.ResourceLocation drawnId =
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(id.getNamespace(),
                            path.substring(0, path.length() - SHEATH_SUFFIX.length()));
            java.util.Optional<net.minecraft.world.item.Item> drawn =
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(drawnId);
            if (drawn.isEmpty() || drawn.get() == sheath.getItem()) {
                return ItemStack.EMPTY;
            }
            return new ItemStack(drawn.get(), Math.max(1, sheath.getCount()));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t);
            return ItemStack.EMPTY;
        }
    }

    /**
     * 手里是鞘形态就当场拔出来（原栈被替换，不复制、不丢数量）。返回是否换过。
     * 调用点只有"要切进/已在近战任务"的几处——纯装饰用的鞘不会被无故换掉。
     */
    public static boolean drawSheathInHand(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            ItemStack drawn = drawnForm(maid.getMainHandItem());
            if (drawn.isEmpty()) {
                return false;
            }
            maid.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, drawn);
            long now = maid.level().getGameTime();
            Long last = SHEATH_LOG.get(maid.getUUID());
            if (last == null || now - last > 100L) {
                SHEATH_LOG.put(maid.getUUID(), now);
                com.maidsmart.tool.PromaidLog.log("战斗任务兼容",
                        com.maidsmart.tool.PromaidLog.nameOf(maid)
                                + " 手里是鞘形态 → 已出鞘（女仆没有按键，出鞘由本模组代劳）");
            }
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t);
            return false;
        }
    }

    /** 兼容的武器判定：ef_tlm 走 isWeaponCap 反射，其余走任务自己的 isWeapon */
    public static boolean isWeapon(EntityMaid maid, IMaidTask task, ItemStack stack) {
        if (task == null || stack == null || stack.isEmpty()) {
            return false;
        }
        if (isEpicFightTask(task)) {
            if (invokeEpicWeaponCheck(task, stack)) {
                return true;
            }
            // 【R1186】鞘形态（_in_sheath）：战斗动画外模 的 isWeaponCap 认不出这个普通 Item，
            // 但它认拔出来的本体——让 ef 任务也认鞘，换上前由 drawSheathInHand 出鞘。
            ItemStack drawn = drawnForm(stack);
            return !drawn.isEmpty() && invokeEpicWeaponCheck(task, drawn);
        }
        if (!(task instanceof IAttackTask attackTask)) {
            return false;
        }
        boolean own;
        try {
            own = attackTask.isWeapon(maid, stack);
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t); own = false;
        }
        if (own) {
            return true;
        }
        // 【R1184】近战池补口：战斗动画外模系武器（战斗动画外模 / 夜幕 的阎魔刀等）在**鞘形态**下
        // 只是一个普通 Item——没有 ATTACK_DAMAGE 属性，女仆框架 的 攻击任务.isWeapon
        //（javap 实证：只查 getAttributeModifiers(MAINHAND).containsKey(ATTACK_DAMAGE)）
        // 恒 false → 近战池为空 → 只剩权威血量的法术任务可选（"给她阎魔刀后切到远程法术"）。
        // 只对**近战类**任务开口（远程/枪械任务不认），判据两档：
        //   ① 物品在 战斗动画外模 的 item capability 里登记过（拔出来的本体）；
        //   ② 注册名以 _in_sheath 结尾且本体已注册（鞘形态，见 drawnForm）。
        try {
            return !AutoCombatPools.isRangedTask(task)
                    && (isEpicFightWeapon(stack) || !drawnForm(stack).isEmpty());
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t); return false;
        }
    }

    /** 切任务前预检 + 自动装备（参考 tlm_beyond_space TaskSwitchService.prepareAndSwitch）：
     *  非 ef_tlm 走 女仆框架 官方 onFunctionCallSwitch（默认实现 = 主手无武器则从背包装备，
     *  装不上返回 MISSING_REQUIRED_ITEM）；ef_tlm 的 isWeapon 恒 false 走不了官方路径，
     *  按 isWeaponCap 判定 + tryEquipFromBackpack 装备。 */
    public static FunctionCallSwitchResult prepareSwitch(EntityMaid maid, IMaidTask task) {
        if (task == null) {
            return FunctionCallSwitchResult.MISSING_REQUIRED_ITEM;
        }
        // 【R1184】先出鞘：她手里若还是鞘形态，这一下换成本体，后面的预检/候选池才看得到
        // 真正的武器（鞘形态没有 ATTACK_DAMAGE，见 SHEATH_SUFFIX 那段说明）。
        drawSheathInHand(maid);
        // 候选池认武器时已经把额外容器（精妙背包/旅行者背包）算进来，这里必须同口径
        // 把那件搬进她自己的背包——女仆框架 的换装只扫背包，不搬就会"池里认了、预检装不上"。
        // 法术任务除外：它的 isWeapon 恒 true，搬进来只会是无关物品。
        if (!com.maidsmart.combat.MaidSpellCompat.isSpellTask(task)) {
            com.maidsmart.tool.MaidExtraContainer.pull(maid,
                    s -> isWeapon(maid, task, s), -1);
        }
        if (isEpicFightTask(task)) {
            if (isWeapon(maid, task, maid.getMainHandItem())) {
                drawSheathInHand(maid);
                return FunctionCallSwitchResult.NO_CHANGE;
            }
            boolean equipped = com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil
                    .tryEquipFromBackpack(maid, s -> isWeapon(maid, task, s));
            if (equipped) {
                drawSheathInHand(maid);
            }
            return equipped ? FunctionCallSwitchResult.OK : FunctionCallSwitchResult.MISSING_REQUIRED_ITEM;
        }
        try {
            FunctionCallSwitchResult result = task.onFunctionCallSwitch(maid);
            if (result == FunctionCallSwitchResult.OK
                    || result == FunctionCallSwitchResult.NO_CHANGE) {
                // 官方换装可能刚把背包里的鞘换上主手 → 同一步里换成本体
                drawSheathInHand(maid);
            }
            return result;
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t); return FunctionCallSwitchResult.MISSING_REQUIRED_ITEM;
        }
    }

    /**
     * 【R1186】手里（或主手为空时的背包里）有战斗动画外模**专属战斗形态**的武器时，返回
     * {@code ef_tlm:fight_mode_task}；否则 null——判据用 ef_tlm 自己的 {@code isWeaponCap}
     * （与 {@link #isWeapon} 同源），ef_tlm 没装就查不到任务、返回 null。主手正拿着弓时
     * 不会被抢走换成大剑；分类表里写"不参与"时不切（玩家点名优先）。
     */
    public static IMaidTask epicFightTaskFor(EntityMaid maid) {
        try {
            if (maid == null) {
                return null;
            }
            IMaidTask task = epicTask();
            if (task == null) {
                return null;
            }
            // 玩家在「战斗模式分类表」里把 ef_tlm 写成"不参与" → 尊重玩家，不自动切过去
            if (CombatModeTable.blocksAutoSwitch(task.getUid().toString())) {
                return null;
            }
            // 与候选池同口径：isHidden 的任务不进候选（联动模组自己会按条件隐藏）
            try {
                if (task.isHidden(maid)) {
                    return null;
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("CombatTaskCompat", ignored);
            }
            ItemStack main = maid.getMainHandItem();
            if (!main.isEmpty()) {
                return isWeapon(maid, task, main) ? task : null;
            }
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isWeapon(maid, task, inv.getStackInSlot(i))) {
                    return task;
                }
            }
            // 【R1186】额外容器（精妙背包 / 旅行者背包）也算"她拿得到"——与
            // AutoCombatPools.hasUsableItem 同口径；真正换手时 prepareSwitch 会先 pull 进背包。
            if (com.maidsmart.tool.MaidExtraContainer.contains(maid, s -> isWeapon(maid, task, s))) {
                return task;
            }
            return null;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t);
            return null;
        }
    }

    /** 任务表里按 UID 找 ef_tlm；找到一次就缓存（任务实例是单例） */
    private static volatile IMaidTask cachedEpicTask = null;
    private static volatile boolean epicTaskLooked = false;

    private static IMaidTask epicTask() {
        if (epicTaskLooked) {
            return cachedEpicTask;
        }
        synchronized (CombatTaskCompat.class) {
            if (epicTaskLooked) {
                return cachedEpicTask;
            }
            try {
                for (IMaidTask t : com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager.getTaskIndex()) {
                    if (t != null && t.getUid() != null && EPIC_FIGHT_TASK.equals(t.getUid())) {
                        cachedEpicTask = t;
                        break;
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("CombatTaskCompat", ignored);
            }
            epicTaskLooked = true;
            return cachedEpicTask;
        }
    }

    private static boolean isEpicFightTask(IMaidTask task) {
        try {
            return task != null && EPIC_FIGHT_TASK.equals(task.getUid());
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t); return false;
        }
    }

    private static boolean invokeEpicWeaponCheck(IMaidTask task, ItemStack stack) {
        Class<?> taskClass = task.getClass();
        Optional<Method> method = EPIC_WEAPON_CHECKS.computeIfAbsent(taskClass,
                CombatTaskCompat::findEpicWeaponCheck);
        if (method.isEmpty()) {
            return false;
        }
        try {
            Object result = method.get().invoke(task, stack);
            return result instanceof Boolean b && b;
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("CombatTaskCompat", t); return false;
        }
    }

    private static Optional<Method> findEpicWeaponCheck(Class<?> taskClass) {
        try {
            Method method = taskClass.getMethod(EPIC_WEAPON_CHECK_METHOD, ItemStack.class);
            Class<?> returnType = method.getReturnType();
            if (returnType != boolean.class && returnType != Boolean.class) {
                return Optional.empty();
            }
            return Optional.of(method);
        } catch (NoSuchMethodException | SecurityException e) {
            return Optional.empty();
        }
    }
}
