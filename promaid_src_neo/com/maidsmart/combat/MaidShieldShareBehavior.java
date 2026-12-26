package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;

/**
 * 共享盾牌（被动，玩家贴身辅助）——core 行为，非工作状态。
 *
 * 主人手里举着一面耐久见底的盾时，从女仆背包取一面**更好的盾换到同一只手**，
 * 快坏的那面换进女仆背包（她刚腾出一格，必然放得下；放不下整单还原）。
 * - 主人没拿盾不补（不往不玩盾的人手里塞）；
 * - 触发阈值读 combat.shieldShareMinDurability（默认 1 点），撑到快报废才换；
 * - 候选不设耐久下限，只要求比主人手里这面好；
 * - 背包里没有就请额外容器（精妙背包 / 旅行者背包）递一面过来；
 * - 只换到同一只手，绝不往背包另塞——旧逻辑就是这样越塞越多；
 * - 主人正在用那只手（多半在格挡）时跳过，不打断动作。
 * 总开关：combat.shieldShareEnable（默认开）。
 */
public class MaidShieldShareBehavior extends Behavior<EntityMaid> {

    /** 换盾冷却（tick，5 秒）——按【主人】计而不是按女仆计，多只女仆不会各给一次 */
    private static final int SHARE_COOLDOWN = 100;
    /** 主人 UUID → 上次换盾的 gameTime（跨女仆共享，避免三只女仆一人塞一个） */
    private static final java.util.Map<java.util.UUID, Long> LAST_SHARE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public MaidShieldShareBehavior() {
        super(java.util.Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        // R1636：天使不做支援（与喂食链同一条闸）
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false;
        }
        return com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_ENABLE.get();
    }

    /**
     * 原版 canStillUse 默认返回 false——不重写的话 tryStart 之后下一 tick 就被
     * tickOrStop 停掉，tick() 永远不执行。总开关一并在这里问：关掉即刻停。
     */
    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false;
        }
        return com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_ENABLE.get();
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return; } // R2056：睡眠中不执行被动技能
        if (!(maid.getOwner() instanceof ServerPlayer owner)) {
            return;
        }
        if (!owner.isAlive()) {
            return;
        }
        if (maid.position().distanceTo(owner.position())
                > com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_DIST.get()) {
            return; // 主人不在身边不管
        }
        // 冷却按主人算：三只女仆同时看着同一个主人，只有第一只会动手
        Long last = LAST_SHARE.get(owner.getUUID());
        if (last != null && gameTime - last
                < com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_COOLDOWN.get()) {
            return;
        }
        InteractionHand hand = shieldHand(owner);
        if (hand == null) {
            return; // 主人没拿盾 → 不补
        }
        ItemStack held = owner.getItemInHand(hand);
        int maxDura = held.getMaxDamage();
        if (maxDura <= 0) {
            return; // 无耐久概念的盾（部分模组盾）不在本功能范围内
        }
        float heldLeft = (maxDura - held.getDamageValue()) / (float) maxDura;
        // 剩余耐久（点）读配置：默认 1 —— 撑到只剩最后一点才换，之前一直用手里这面
        int leftPoints = maxDura - held.getDamageValue();
        if (leftPoints > com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_MIN_DURA.get()) {
            return; // 还能再撑一阵
        }
        // 正在用那只手的物品（多半在格挡）→ 跳过，换盾会打断动作
        if (!owner.getUseItem().isEmpty() && owner.getUsedItemHand() == hand) {
            return;
        }
        // R1824：她自己的主手/副手也认——盾拿在手上时同样可以换给主人
        net.neoforged.neoforge.items.IItemHandler inv =
                com.maidsmart.tool.MaidExtraContainer.mainHandAndBackpack(maid);
        int bestSlot = bestShieldSlot(inv, heldLeft);
        if (bestSlot < 0) {
            // 【R1191】她的盾可能在精妙背包 / 旅行者背包里——请 女仆框架 的额外容器系统
            // 把"比手里这面好"的那一面搬进她自己的背包，再重扫一次。
            final float floor = heldLeft;
            if (com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_EXTRA.get()
                    && com.maidsmart.tool.MaidExtraContainer.pull(maid,
                    s -> shieldRatio(s) > floor + 1e-4f, 1)) {
                bestSlot = bestShieldSlot(inv, heldLeft);
            }
        }
        if (bestSlot < 0) {
            return; // 女仆（连额外容器里）都没有更好的盾
        }
        float bestLeft = shieldRatio(inv.getStackInSlot(bestSlot));
        // 只让一只女仆动手：同一主人身边能救急的女仆里，谁的候选盾最好就谁来；
        // 平手按实体 id 小的先（判据全是同一份数据，不会互相谦让到没人动手）
        if (!isChosenMaid(level, maid, owner, bestLeft)) {
            return;
        }
        // 真正交换：好盾进主人那只手，快坏的那面进女仆背包（刚腾出的那格一定放得下）
        ItemStack toGive = inv.extractItem(bestSlot, 1, false);
        if (toGive.isEmpty()) {
            return;
        }
        ItemStack leftover = inv.insertItem(bestSlot, held.copy(), false);
        if (!leftover.isEmpty()) {
            inv.insertItem(bestSlot, toGive, false); // 放不下就整单还原，什么都不做
            return;
        }
        owner.setItemInHand(hand, toGive);
        com.maidsmart.tool.PromaidLog.log("盾牌", "换盾：主人手持 "
                + String.format("%.0f%%", heldLeft * 100) + " → 女仆提供 "
                + String.format("%.0f%%", bestLeft * 100) + "，坏的那面收进女仆背包");
        if (com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_BUBBLE.get()) {
            maid.getChatBubbleManager().addTextChatBubble("主人这面盾快碎了，换我这面！");
        }
        LAST_SHARE.put(owner.getUUID(), gameTime);
        com.maidsmart.PromaidAdvancements.award(owner, "shield_swap");
    }

    /**
     * 本女仆是不是这一轮的「被选中的那一只」：附近同主、且在共享距离内的女仆里，
     * 谁的候选盾剩余耐久更高就谁来；数值相同按实体 id 小的先。
     * 判据全部来自同一份世界数据，所以最多只有一只能通过，不会互相让到没人动手。
     */
    private static boolean isChosenMaid(ServerLevel level, EntityMaid me, ServerPlayer owner,
                                        float myBest) {
        java.util.List<EntityMaid> rivals;
        try {
            rivals = level.getEntitiesOfClass(EntityMaid.class, owner.getBoundingBox().inflate(16.0));
        } catch (Exception ignored) {
            com.maidsmart.diag.Diag.swallow("MaidShieldShareBehavior", ignored);
            return true; // 查询失败就按原样让她动手，别把功能卡死
        }
        for (EntityMaid other : rivals) {
            if (other == me || !other.isAlive() || other.getOwner() != owner) {
                continue;
            }
            if (other.position().distanceTo(owner.position())
                    > com.maidsmart.config.MaidSmartConfig.SHIELD_SHARE_DIST.get()) {
                continue;
            }
            float theirs = bestShieldLeft(other);
            if (theirs > myBest + 1e-4f) {
                return false; // 她有更好的盾，这一轮让她给
            }
            if (Math.abs(theirs - myBest) <= 1e-4f && other.getId() < me.getId()) {
                return false; // 平手：id 小的那只来
            }
        }
        return true;
    }

    /** 盾的剩余耐久比例；不是盾 / 无耐久概念 → -1 */
    private static float shieldRatio(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof ShieldItem)) {
            return -1f;
        }
        int max = stack.getMaxDamage();
        if (max <= 0) {
            return -1f;
        }
        return (max - stack.getDamageValue()) / (float) max;
    }

    /** 背包里剩余比例最高、且高于 floor 的盾所在的槽位；没有 → -1 */
    private static int bestShieldSlot(net.neoforged.neoforge.items.IItemHandler inv, float floor) {
        int bestSlot = -1;
        float best = floor;
        if (inv == null) {
            return -1;
        }
        for (int i = 0; i < inv.getSlots(); i++) {
            float left = shieldRatio(inv.getStackInSlot(i));
            if (left <= 0f || left <= best) {
                continue;
            }
            best = left;
            bestSlot = i;
        }
        return bestSlot;
    }

    /** 这只女仆背包里能拿出的最好的盾（比例，没有 → -1）；额外容器不在这里算 */
    private static float bestShieldLeft(EntityMaid maid) {
        try {
            // R1824：手上（主/副手）的盾同样计入「谁有更好的盾」的评比
            net.neoforged.neoforge.items.IItemHandler inv =
                    com.maidsmart.tool.MaidExtraContainer.mainHandAndBackpack(maid);
            int slot = bestShieldSlot(inv, -1f);
            return slot < 0 ? -1f : shieldRatio(inv.getStackInSlot(slot));
        } catch (Exception ignored) {
            com.maidsmart.diag.Diag.swallow("MaidShieldShareBehavior", ignored);
            return -1f;
        }
    }

    /** 主人哪只手举着盾（主手优先）；都没拿 → null */
    private static InteractionHand shieldHand(ServerPlayer owner) {
        if (owner.getMainHandItem().getItem() instanceof ShieldItem) {
            return InteractionHand.MAIN_HAND;
        }
        if (owner.getOffhandItem().getItem() instanceof ShieldItem) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }
}
