package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import com.maidsmart.tool.MaidExtraContainer;
import com.maidsmart.tool.MaidScope;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * R1225【女仆保养】：让「经验修补」与等价交换的「修复护符」在女仆身上也生效。
 * <p>
 * 【经验修补的真实现状】女仆框架 自己有一份 {@code 女仆基类.pickupXPOrb}：女仆碰到经验球时用球里的值修一件
 * <b>随机</b>的附魔装备，剩下的才进她自己的经验条（{@code DATA_EXPERIENCE}）。所以问题不是"完全没有"，
 * 而是①只有捡球那一刻、②只修一件随机装备、③<b>攒在经验条里的经验永远不参与修补</b>。本类补的正是第③条：
 * 每 20 tick 从她自己的经验条取经验（每次上限见 {@code mendingRate}），1 点经验修 2 点耐久。
 * <p>
 * 【修复护符】等价交换 {@code RepairTalisman.inventoryTick} 第一道闸是 {@code entity instanceof Player}，
 * 女仆背包里的护符连 tick 都轮不到。这里按护符节奏扫她的手 / 背包 / 饰品栏 / 额外容器（精妙背包、旅行者背包），
 * 每次每件 -1 耐久，与玩家身上 {@code repairAllItems} 同口径。
 * <p>
 * 【边界】只认 女仆框架 的 {@code getOwner()} 与 {@link MaidScope}；不碰 饰品栏外模 里的物品（改耐久不保证同步）；
 * 两棵树镜像，只有映射名不同。
 */
public final class MaidRepairSupport {

    /** 等价交换修复护符的注册名（不硬依赖 等价交换外模：只比 id，没装也安全） */
    private static final String TALISMAN_ID = "projecte:repair_talisman";

    /** 经验修补的检查节奏（tick）；原版经验修补也是"随时到随时修"，这里按 1 秒一次收敛成本 */
    private static final int MENDING_TICKS = 20;

    private static final EquipmentSlot[] ARMOR = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** 已经记过一次日志的女仆（日志去重，丢了无所谓） */
    private static final Set<UUID> NOTED = new HashSet<>();
    private static final int NOTE_CAP = 128;

    /** 额外容器护符探测的缓存：{过期 tick, 0/1}（容器内容不会每秒变，别每秒去动第三方背包） */
    private static final java.util.Map<UUID, long[]> EXTRA = new java.util.HashMap<>();
    private static final int EXTRA_CACHE_CAP = 128;
    private static final long EXTRA_CACHE_TICKS = 100L;

    /** 经验修补的 Holder（1.21 起附魔是数据驱动，拿 Holder 才能问等级；解析失败就只试一次） */
    private static Holder<Enchantment> mendingHolder;

    /** 事件总线要一个实例（{@code ProMaidExtension} 构造器里注册） */
    public MaidRepairSupport() {
    }

    /** 主人拾取经验 → 只有「分给女仆的经验」> 0 时才从主人这份里补给附近的女仆 */
    @SubscribeEvent
    public void onXpChange(PlayerXpEvent.XpChange event) {
        try {
            if (!MaidSmartConfig.MISC_MAID_MENDING.get()) {
                return;
            }
            int share = MaidSmartConfig.MISC_MAID_MENDING_SHARE.get();
            if (share <= 0) {
                return; // 默认：完全不碰主人的经验，女仆只用自己那条经验条
            }
            Player player = event.getEntity();
            if (player == null || player.level() == null || player.level().isClientSide()) {
                return;
            }
            int amount = event.getAmount();
            if (amount <= 0) {
                return;
            }
            int budget = (int) Math.round(amount * share / 100.0);
            if (budget <= 0) {
                return;
            }
            double radius = MaidSmartConfig.MISC_MAID_MENDING_RADIUS.get();
            int used = 0;
            for (EntityMaid maid : nearbyOwned(player, radius)) {
                if (used >= budget) {
                    break;
                }
                used += repairMending(maid, budget - used);
            }
            if (used > 0) {
                event.setAmount(amount - used);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidRepairSupport", ignored);
        }
    }

    /** 女仆每 tick 一次：先按 1 秒节奏花她自己的经验，再按配置间隔走护符 */
    @SubscribeEvent
    public void onMaidTick(MaidTickEvent event) {
        try {
            EntityMaid maid = event.getMaid();
            if (maid == null || maid.level() == null || maid.level().isClientSide()) {
                return;
            }
            if (!maid.isAlive() || !MaidScope.owned(maid) || maid.isSleeping()) {
                return; // R2056：睡眠中不跑经验修补/修复护符
            }
            int tick = maid.tickCount + maid.getId();
            if (Math.floorMod(tick, MENDING_TICKS) == 0) {
                mendingTick(maid);
            }
            if (!MaidSmartConfig.MISC_MAID_REPAIR_TALISMAN.get()) {
                return;
            }
            int period = Math.max(1, MaidSmartConfig.MISC_MAID_REPAIR_TALISMAN_TICKS.get());
            if (Math.floorMod(tick, period) != 0) {
                return;
            }
            if (!hasTalisman(maid)) {
                return;
            }
            if (repairEquipped(maid)) {
                note(maid, "修复护符",
                        " 身上（含额外容器）有 projecte:repair_talisman → 开始按 " + period + " tick 修补她的物品");
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidRepairSupport", ignored);
        }
    }

    /* ==================== 经验修补 ==================== */

    /** 从她自己的经验条取经验修装备；只有真的修掉了才写回经验条 */
    private static void mendingTick(EntityMaid maid) {
        if (!MaidSmartConfig.MISC_MAID_MENDING.get()) {
            return;
        }
        int bar = maid.getExperience();
        if (bar <= 0) {
            return;
        }
        int budget = Math.min(bar, Math.max(1, MaidSmartConfig.MISC_MAID_MENDING_RATE.get()));
        int used = repairMending(maid, budget);
        if (used <= 0) {
            return;
        }
        maid.setExperience(bar - used);
        note(maid, "经验修补", " 从她自己的经验条取经验修装备（每 20 tick 最多 " + budget + " 点）");
    }

    /** 半径内、主人自己名下、还活着的女仆 */
    private static List<EntityMaid> nearbyOwned(Player player, double radius) {
        List<EntityMaid> out = new ArrayList<>();
        double r2 = radius * radius;
        for (EntityMaid maid : player.level().getEntitiesOfClass(
                EntityMaid.class, player.getBoundingBox().inflate(radius))) {
            if (maid == null || !maid.isAlive() || !MaidScope.owned(maid)
                    || maid.isSleeping()) {
                continue; // R2056：睡眠中的女仆不参与经验修补分摊
            }
            if (maid.getOwner() != player || maid.distanceToSqr(player) > r2) {
                continue;
            }
            out.add(maid);
        }
        return out;
    }

    /**
     * 用 {@code budget} 点经验修她装备栏里带经验修补的东西（主手 → 副手 → 四甲 → 饰品栏）。
     *
     * @return 实际消耗掉的经验点数（每 2 点耐久 1 点经验，不足 2 点按 1 算）
     */
    private static int repairMending(EntityMaid maid, int budget) {
        Holder<Enchantment> mending = mendingHolder(maid);
        if (mending == null) {
            return 0;
        }
        int left = budget;
        left = repairSlot(maid.getMainHandItem(), left, mending);
        left = repairSlot(maid.getOffhandItem(), left, mending);
        for (EquipmentSlot slot : ARMOR) {
            left = repairSlot(maid.getItemBySlot(slot), left, mending);
        }
        // 女仆框架 原版的经验修补把饰品栏也算进去（armor + hands + maidBauble），这里对齐
        net.neoforged.neoforge.items.ItemStackHandler bauble = maid.getMaidBauble();
        for (int i = 0; i < bauble.getSlots() && left > 0; i++) {
            ItemStack stack = bauble.getStackInSlot(i);
            int before = left;
            left = repairSlot(stack, left, mending);
            if (left != before) {
                bauble.setStackInSlot(i, stack);
            }
        }
        return budget - left;
    }

    /** 单件：带经验修补且掉过耐久，就用剩余预算修它；返回剩余预算 */
    private static int repairSlot(ItemStack stack, int left, Holder<Enchantment> mending) {
        if (left <= 0 || stack == null || stack.isEmpty() || stack.getDamageValue() <= 0) {
            return left;
        }
        if (EnchantmentHelper.getItemEnchantmentLevel(mending, stack) <= 0) {
            return left;
        }
        int damage = stack.getDamageValue();
        int repair = Math.min(damage, left * 2);
        stack.setDamageValue(damage - repair);
        return left - (repair + 1) / 2;
    }

    /** 1.21 的附魔是 Holder：取一次就缓存（取不到就永远按"没有经验修补"处理） */
    private static Holder<Enchantment> mendingHolder(EntityMaid maid) {
        if (mendingHolder != null) {
            return mendingHolder;
        }
        try {
            mendingHolder = maid.level().registryAccess()
                    .registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.MENDING);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidRepairSupport", ignored);
        }
        return mendingHolder;
    }

    /* ==================== 修复护符 ==================== */

    /** 手 / 背包 / 饰品栏 / 额外容器里有没有修复护符（只比 id，不碰 等价交换外模 的类） */
    private static boolean hasTalisman(EntityMaid maid) {
        if (isTalisman(maid.getMainHandItem()) || isTalisman(maid.getOffhandItem())) {
            return true;
        }
        for (int i = 0; i < maid.getMaidInv().getSlots(); i++) {
            if (isTalisman(maid.getMaidInv().getStackInSlot(i))) {
                return true;
            }
        }
        for (int i = 0; i < maid.getMaidBauble().getSlots(); i++) {
            if (isTalisman(maid.getMaidBauble().getStackInSlot(i))) {
                return true;
            }
        }
        // 额外容器：装在饰品栏里的精妙背包 / 旅行者背包（女仆框架 的额外容器 API，取一件放回一件、净零）
        return extraHasTalisman(maid);
    }

    /**
     * 额外容器里的护符：{@code MaidExtraContainer.contains} 要 extract+insert 各一次，
     * 所以按女仆缓存 5 秒（容器内容不会每秒变），避免每秒去动一次第三方背包。
     */
    private static boolean extraHasTalisman(EntityMaid maid) {
        UUID id = maid.getUUID();
        long now = maid.tickCount;
        synchronized (EXTRA) {
            long[] c = EXTRA.get(id);
            if (c != null && c[0] > now) {
                return c[1] != 0L;
            }
        }
        boolean hit = MaidExtraContainer.contains(maid, MaidRepairSupport::isTalisman);
        synchronized (EXTRA) {
            if (EXTRA.size() > EXTRA_CACHE_CAP) {
                EXTRA.clear();
            }
            EXTRA.put(id, new long[]{now + EXTRA_CACHE_TICKS, hit ? 1L : 0L});
        }
        return hit;
    }

    private static boolean isTalisman(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && TALISMAN_ID.equals(id.toString());
    }

    /** 每次每件 1 点耐久（与 等价交换外模 的 repairAllItems 同口径）；返回这一轮是否真的修到了东西 */
    private static boolean repairEquipped(EntityMaid maid) {
        boolean any = false;
        any |= bump(maid.getMainHandItem());
        any |= bump(maid.getOffhandItem());
        for (EquipmentSlot slot : ARMOR) {
            any |= bump(maid.getItemBySlot(slot));
        }
        any |= repairHandler(maid.getMaidBauble());
        if (MaidSmartConfig.MISC_MAID_REPAIR_TALISMAN_BACKPACK.get()) {
            any |= repairHandler(maid.getMaidInv());
        }
        return any;
    }

    /** 修一个 {@code ItemStackHandler} 里的所有可修物品（写回一次以触发它的变更同步） */
    private static boolean repairHandler(net.neoforged.neoforge.items.ItemStackHandler handler) {
        boolean any = false;
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (!bump(stack)) {
                continue;
            }
            handler.setStackInSlot(i, stack);
            any = true;
        }
        return any;
    }

    /** 耐久 -1（可修且已掉耐久才动）；返回是否真的改了 */
    private static boolean bump(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return false;
        }
        int damage = stack.getDamageValue();
        if (damage <= 0) {
            return false;
        }
        stack.setDamageValue(damage - 1);
        return true;
    }

    /* ==================== 日志 ==================== */

    private static void note(EntityMaid maid, String tag, String tail) {
        try {
            UUID id = maid.getUUID();
            synchronized (NOTED) {
                if (!NOTED.add(id)) {
                    return;
                }
                if (NOTED.size() > NOTE_CAP) {
                    NOTED.clear();
                    NOTED.add(id);
                }
            }
            PromaidLog.log("女仆保养", tag + PromaidLog.nameOf(maid) + tail);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidRepairSupport", ignored);
        }
    }
}
